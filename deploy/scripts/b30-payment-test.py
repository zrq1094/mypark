"""Local browser console for the B30 MQTT payment integration."""

import base64
import hashlib
import hmac
import json
import os
import re
import secrets
import sqlite3
import ssl
import time
from contextlib import closing
from datetime import datetime
from decimal import Decimal, InvalidOperation
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
from pathlib import Path
from threading import Event
from uuid import uuid4

import paho.mqtt.client as mqtt


HOST = "127.0.0.1"
PORT = 18731
ORIGIN = f"http://{HOST}:{PORT}"
PAGE = Path(__file__).with_suffix(".html")
LEDGER = Path(__file__).resolve().parents[2] / ".runtime" / "b30-payment-notices.sqlite3"
TOKEN_KEY = secrets.token_bytes(32)
PAYMENT_METHODS = {"79001", "79003", "79007", "79009", "79010", "79011"}


def canonical(value):
    if isinstance(value, dict):
        return "&".join(f"{key}={canonical(value[key])}" for key in sorted(value)
                        if value[key] is not None)
    if isinstance(value, list):
        return "&".join(sorted(map(canonical, value)))
    return str(value)


def request(route, data):
    park, app, secret = (os.environ.get("B30_" + key) for key in ("PARK", "APP", "SECRET"))
    if not all((park, app, secret, os.environ.get("B30_HOST"),
                os.environ.get("B30_USER"), os.environ.get("B30_PASSWORD"))):
        raise ValueError("本地测试服务缺少 B30 或 MQTT 连接参数。")
    topic = f"b30/{park}"
    request_id, nonce = uuid4().hex, uuid4().hex[:12]
    timestamp = str(time.time_ns() // 1_000_000)
    digest = hashlib.md5(canonical(data).lower().encode()).hexdigest()
    fields = f"appid={app}&data={digest}&parkkey={park}&timestamp={timestamp}&nonce={nonce}"
    sign = base64.b64encode(hmac.digest(secret.encode(), fields.lower().encode(), "sha256"))
    envelope = dict(ParkKey=park, AppId=app, TimeStamp=timestamp, Nonce=nonce,
                    Sign=sign.decode().lower(), RequestId=request_id, Route=route, Data=data)
    ready, received = Event(), Event()
    state = {}
    client = mqtt.Client(mqtt.CallbackAPIVersion.VERSION2, protocol=mqtt.MQTTv5,
                         client_id="b30-test-" + request_id)
    client.username_pw_set(os.environ["B30_USER"], os.environ["B30_PASSWORD"])
    transport = os.environ.get("B30_TRANSPORT", "tls")
    if transport not in ("tls", "tcp"):
        raise ValueError("B30_TRANSPORT 必须为 tls 或 tcp。")
    port = int(os.environ.get("B30_PORT", "8883" if transport == "tls" else "1883"))
    if not 1 <= port <= 65535:
        raise ValueError("B30_PORT 必须介于 1 和 65535。")
    if transport == "tls":
        client.tls_set_context(ssl.create_default_context())
    client.connect_timeout = 6

    def on_connect(client, _userdata, _flags, reason, _properties):
        if reason.is_failure:
            state["error"] = f"MQTT 连接被拒绝（{reason}）。"
            ready.set()
            return
        client.subscribe(topic + "/response", qos=1)

    def on_subscribe(_client, _userdata, _mid, reasons, _properties):
        if not reasons or any(reason.is_failure for reason in reasons):
            state["error"] = "MQTT 响应主题订阅失败。"
        ready.set()

    def on_publish(_client, _userdata, _mid, reason, _properties):
        if reason.is_failure or reason.value == 16:
            state["error"] = f"MQTT 发布未送达 B30（{reason}）。"
            received.set()

    def on_message(_client, _userdata, message):
        try:
            reply = json.loads(message.payload)
        except (ValueError, UnicodeError):
            return
        if (not message.retain and isinstance(reply, dict)
                and reply.get("ResultId") == request_id and type(reply.get("ResultCode")) is int):
            state["reply"] = reply
            received.set()

    client.on_connect = on_connect
    client.on_subscribe = on_subscribe
    client.on_publish = on_publish
    client.on_message = on_message
    try:
        client.connect(os.environ["B30_HOST"], port, keepalive=20)
        client.loop_start()
        if not ready.wait(6):
            raise TimeoutError("等待 MQTT 响应主题订阅超时。")
        if state.get("error"):
            raise ValueError(state["error"])
        info = client.publish(topic + "/request", json.dumps(envelope, ensure_ascii=False),
                              qos=1, retain=False)
        if info.rc != mqtt.MQTT_ERR_SUCCESS:
            raise ValueError("MQTT 发布失败。")
        if not received.wait(12):
            raise TimeoutError(f"B30 未在 12 秒内返回回执。请求 ID {request_id}。")
        if "reply" in state:
            return state["reply"]
        raise ValueError(state["error"])
    finally:
        client.disconnect()
        client.loop_stop()


def required(body, key, limit=100):
    value = body.get(key)
    if not isinstance(value, str) or not value.strip() or len(value.strip()) > limit:
        raise ValueError(f"请检查 {key}。")
    return value.strip()


def cents(value):
    try:
        amount = Decimal(str(value))
        if not amount.is_finite() or not 0 <= amount <= 999999 or amount*100 % 1:
            raise ValueError()
        return int(amount * 100)
    except (InvalidOperation, ValueError):
        raise ValueError("金额必须为有效的非负数，最多两位小数。") from None


def yuan(value):
    whole, fraction = divmod(value, 100)
    return whole if not fraction else float(f"{whole}.{fraction:02d}")


def quote(lane, order):
    current = request("GetLaneOrder", {"LaneNo": lane})
    if current["ResultCode"] != 200 or (current.get("Data") or {}).get("OrderNo") != order:
        raise ValueError(f"车道当前订单已变化或无法核对（{current.get('ResultMsg', '')}）。请重新查询。")
    reply = request("GetOrderPrice", {"orderNo": order})
    data = reply.get("Data") or {}
    if reply["ResultCode"] != 200 or data.get("OrderNo", order) != order:
        raise ValueError(f"无法核对停车费用（{reply.get('ResultMsg', '')}）。")
    due, paid, discount = (cents(data.get(key)) for key in
                           ("TotalAmountDue", "TotalAmountPaid", "DiscountAmount"))
    if paid != cents(current["Data"].get("ChargeMoney")) or due - discount != paid:
        raise ValueError("车道待缴金额与费用明细不一致，请核对 B30。")
    coupons = []
    for item in data.get("PlateCouponNos") or []:
        number = item.get("No") if isinstance(item, dict) else item
        if not isinstance(number, str) or not number.strip():
            raise ValueError("B30 返回了无法识别的优惠券编号。")
        coupons.append({"No": number})
    return due, paid, discount, coupons


def draft_notice(body):
    lane = required(body, "lane", 32)
    order = required(body, "order")
    number = required(body, "receipt")
    method = required(body, "method")
    if method not in PAYMENT_METHODS:
        raise ValueError("请选择实际收款方式。")
    try:
        paid_at = datetime.fromisoformat(required(body, "paidAt"))
        if paid_at.tzinfo is not None:
            raise ValueError()
    except ValueError:
        raise ValueError("请输入收款时间（北京时间）。") from None
    received = cents(required(body, "received"))
    remarks = body.get("remarks", "")
    if not isinstance(remarks, str) or len(remarks) > 200:
        raise ValueError("备注最多 200 字。")
    due, paid, discount, coupons = quote(lane, order)
    if paid == 0 or received != paid:
        raise ValueError("实际收款金额必须与当前待缴金额一致，且大于零。")
    return dict(OrderNo=order, TotalAmountDue=yuan(due), TotalAmountPaid=yuan(paid),
                DiscountAmount=yuan(discount), PaymentTime=paid_at.strftime("%Y-%m-%d %H:%M:%S"),
                PaymentMethod=method, PaymentOrderNo=number, Remarks=remarks, PlateCouponNos=coupons)


def token(lane, notice):
    data = json.dumps([lane, notice], sort_keys=True, ensure_ascii=False).encode()
    return hmac.digest(TOKEN_KEY, data, "sha256").hex()


def send_notice(body, notice):
    preview = required(body, "preview")
    if not re.fullmatch(r"[0-9a-f]{64}", preview):
        raise ValueError("请重新预览缴费通知。")
    if body.get("confirmed") is not True or not hmac.compare_digest(
            preview, token(required(body, "lane", 32), notice)):
        raise ValueError("缴费数据已变化或未确认，请重新预览。")
    receipt = notice["PaymentOrderNo"]
    park = os.environ.get("B30_PARK", "")
    LEDGER.parent.mkdir(parents=True, exist_ok=True)
    with closing(sqlite3.connect(LEDGER)) as db:
        db.execute("""CREATE TABLE IF NOT EXISTS notice
            (park TEXT, receipt TEXT, parking_order TEXT, result TEXT, PRIMARY KEY (park, receipt))""")
        with db:
            db.execute("BEGIN IMMEDIATE")
            existing = db.execute("SELECT result FROM notice WHERE park=? AND receipt=?",
                                  (park, receipt)).fetchone()
            if existing:
                if existing[0]:
                    raise ValueError("此收款流水已发起通知，B30 回执：" + existing[0])
                raise ValueError("此收款流水的结果待核对，请先在 B30 查缴费记录。")
            unresolved = db.execute(
                "SELECT 1 FROM notice WHERE park=? AND parking_order=? AND (result IS NULL OR result LIKE '200 %')",
                (park, notice["OrderNo"])).fetchone()
            if unresolved:
                raise ValueError("此停车订单已有成功或待核对的通知，请先在 B30 查缴费记录。")
            db.execute("INSERT INTO notice VALUES (?, ?, ?, NULL)", (park, receipt, notice["OrderNo"]))
        try:
            reply = request("PaySuccess", notice)
        except (ValueError, OSError, TimeoutError) as exc:
            raise ValueError(f"缴费通知结果待核对。{exc} 请用原收款流水查 B30 缴费记录。") from exc
        with db:
            db.execute("UPDATE notice SET result=? WHERE park=? AND receipt=?",
                       (f"{reply['ResultCode']} {reply.get('ResultMsg', '')}", park, receipt))
    return reply


class Handler(BaseHTTPRequestHandler):
    def respond(self, status, content, kind="application/json"):
        self.send_response(status)
        self.send_header("Content-Type", kind + "; charset=utf-8")
        self.send_header("Cache-Control", "no-store")
        self.send_header("Content-Length", str(len(content)))
        self.end_headers()
        self.wfile.write(content)

    def respond_json(self, status, data):
        self.respond(status, json.dumps(data, ensure_ascii=False).encode())

    def do_GET(self):
        if self.path == "/" and self.headers.get("Host") == f"{HOST}:{PORT}":
            self.respond(200, PAGE.read_bytes(), "text/html")
        else:
            self.respond_json(404, {"error": "页面不存在。"})

    def do_POST(self):
        if self.headers.get("Origin") != ORIGIN or self.headers.get("Host") != f"{HOST}:{PORT}":
            self.respond_json(403, {"error": "请从本机测试页面发起操作。"})
            return
        try:
            length = int(self.headers.get("Content-Length", "0"))
            if not 0 < length <= 8192:
                raise ValueError("请求长度无效。")
            body = json.loads(self.rfile.read(length))
            if not isinstance(body, dict):
                raise ValueError("请求必须是 JSON 对象。")
            match self.path:
                case "/api/lane":
                    result = request("GetLaneOrder", {"LaneNo": required(body, "lane", 32)})
                case "/api/price":
                    result = request("GetOrderPrice", {"orderNo": required(body, "order")})
                case "/api/preview":
                    notice = draft_notice(body)
                    result = {"notice": notice, "preview": token(required(body, "lane", 32), notice)}
                case "/api/notify":
                    result = send_notice(body, draft_notice(body))
                case _:
                    self.respond_json(404, {"error": "接口不存在。"})
                    return
            self.respond_json(200, result)
        except (ValueError, TimeoutError) as exc:
            self.respond_json(422, {"error": str(exc)})
        except OSError:
            self.respond_json(502, {"error": "连接 MQTT 服务失败，请检查 Broker 地址、端口及网络。"})
        except sqlite3.Error:
            self.respond_json(409, {"error": "缴费记录暂时无法核对，请先查 B30 缴费记录。"})


if __name__ == "__main__":
    with ThreadingHTTPServer((HOST, PORT), Handler) as server:
        print(ORIGIN, flush=True)
        server.serve_forever()
