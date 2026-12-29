"""Local MR Parking virtual MQTT cameras."""

import argparse
from datetime import datetime, timedelta, timezone
import json
from pathlib import Path
import random
import re
import secrets
import threading
import time
from uuid import uuid4

import paho.mqtt.client as mqtt


ROOT = Path(__file__).resolve().parents[1]
LOAD_CREDENTIALS = ROOT / "deploy/.runtime/mqtt/bulk.txt"
SERIALS = {"in": "SIM-CAM-001", "out": "SIM-CAM-002"}
TYPES = {
    "HEARTBEAT": "heartbeat",
    "DEVICE_ONLINE": "status",
    "DEVICE_OFFLINE": "status",
    "PLATE_RECOGNITION": "recognition",
    "PASSAGE_CONFIRMED": "passage",
    "COMMAND_REPLY": "reply",
    "GATE_STATUS": "gate",
    "DEVICE_ALARM": "alarm",
}


def settings():
    return {
        key: value.strip("'")
        for key, value in re.findall(r"^([A-Z][A-Z0-9_]*)=(.*)$", (ROOT / ".env").read_text(), re.M)
    }


def envelope(serial, kind, data, historical=False, event_id=None):
    now = datetime.now(timezone.utc) - (timedelta(hours=1) if historical else timedelta(0))
    return {
        "eventId": event_id or uuid4().hex,
        "eventType": kind,
        "brand": "SIMULATOR",
        "deviceSn": serial,
        "occurredAt": now.isoformat(timespec="milliseconds"),
        "historical": historical,
        "data": data,
    }


class Camera:
    def __init__(self, serial, password, host, port, heartbeat=30, auto_passage=True):
        self.serial = serial
        self.host = host
        self.port = port
        self.heartbeat = heartbeat
        self.auto_passage = auto_passage
        self.mode = "normal"
        self.ready = threading.Event()
        self.stopped = threading.Event()
        self.commands = {}
        self.heartbeat_sent = 0
        self.client = mqtt.Client(mqtt.CallbackAPIVersion.VERSION2, client_id=serial,
                                  clean_session=True, protocol=mqtt.MQTTv311)
        self.client.username_pw_set(serial, password)
        self.client.reconnect_delay_set(1, 20)
        self.client.will_set(self.up("status"), json.dumps(envelope(serial, "DEVICE_OFFLINE", {})), qos=1)
        self.client.on_connect = self.on_connect
        self.client.on_disconnect = self.on_disconnect
        self.client.on_subscribe = self.on_subscribe
        self.client.on_message = self.on_message
        self.beat = threading.Thread(target=self.heartbeat_loop, daemon=True)

    def up(self, channel):
        return f"parking/{self.serial}/up/{channel}"

    def on_connect(self, client, userdata, flags, reason, properties):
        if reason.is_failure:
            return
        client.subscribe(f"parking/{self.serial}/down/+", qos=1)

    def on_subscribe(self, client, userdata, mid, reasons, properties):
        if any(code.is_failure for code in reasons):
            return
        self.publish("DEVICE_ONLINE", {})
        self.ready.set()

    def on_disconnect(self, client, userdata, flags, reason, properties):
        self.ready.clear()

    def on_message(self, client, userdata, message):
        try:
            command = json.loads(message.payload)
            command_id = command["commandId"]
            issued_at = datetime.fromisoformat(command["issuedAt"])
            expires_at = issued_at + timedelta(seconds=int(command["expireSeconds"]))
            if message.retain or command["deviceSn"] != self.serial or datetime.now(timezone.utc) > expires_at:
                return
            action, data = command["action"], command["data"]
            if action not in {"OPEN_GATE", "CLOSE_GATE", "CAPTURE", "VOICE", "LED_DISPLAY"}:
                return
        except (KeyError, TypeError, ValueError):
            return
        now = time.monotonic()
        self.commands = {key: value for key, value in self.commands.items() if now - value[0] < 120}
        if command_id in self.commands:
            _, status = self.commands[command_id]
            if status:
                self.reply(command_id, status)
            return
        if self.mode == "timeout":
            self.commands[command_id] = now, None
            return
        self.reply(command_id, "ACKNOWLEDGED")
        status = "FAILED" if self.mode == "fail" else "EXECUTED"
        self.commands[command_id] = now, status
        self.reply(command_id, status)
        if status == "EXECUTED" and action in {"OPEN_GATE", "CLOSE_GATE"}:
            self.publish("GATE_STATUS", {"commandId": command_id, "state": "OPEN" if action == "OPEN_GATE" else "CLOSED",
                                         "simulated": True})
        if status == "EXECUTED" and action == "OPEN_GATE" and self.auto_passage and data.get("plateNo"):
            self.publish("PASSAGE_CONFIRMED", {"plateNo": data["plateNo"], "commandId": command_id, "simulated": True})

    def reply(self, command_id, status):
        return self.publish("COMMAND_REPLY", {"commandId": command_id, "status": status, "simulated": True})

    def connect(self):
        self.client.connect(self.host, self.port, keepalive=20)
        self.client.loop_start()
        if not self.beat.is_alive():
            self.beat.start()

    def unplug(self):
        # Closing the transport causes the Broker to emit this connection's last will.
        self.client.loop_stop()
        connection = self.client.socket()
        if connection is not None:
            connection.close()
        self.ready.clear()

    def reconnect(self):
        self.client.reconnect()
        self.client.loop_start()

    def close(self):
        if self.ready.is_set():
            self.publish("DEVICE_OFFLINE", {}).wait_for_publish(timeout=2)
        self.stopped.set()
        self.client.disconnect()
        self.client.loop_stop()

    def heartbeat_loop(self):
        while not self.stopped.wait(self.heartbeat):
            if self.ready.is_set():
                packet = self.publish("HEARTBEAT", {})
                try:
                    packet.wait_for_publish(timeout=3)
                    if packet.is_published():
                        self.heartbeat_sent += 1
                except RuntimeError:
                    self.ready.clear()

    def publish(self, kind, data, historical=False, event_id=None):
        event = envelope(self.serial, kind, data, historical, event_id)
        return self.client.publish(self.up(TYPES[kind]), json.dumps(event, ensure_ascii=False), qos=1)

    def recognize(self, plate, historical=False, duplicates=1):
        event_id = uuid4().hex
        data = {"plateNo": plate, "plateColor": "BLUE", "confidence": 99, "vehicleType": "SMALL"}
        for _ in range(duplicates):
            self.publish("PLATE_RECOGNITION", data, historical, event_id).wait_for_publish(timeout=2)
        return event_id


def provision(count):
    LOAD_CREDENTIALS.parent.mkdir(parents=True, exist_ok=True)
    present = {}
    if LOAD_CREDENTIALS.exists():
        present = dict(line.split() for line in LOAD_CREDENTIALS.read_text().splitlines() if line.strip())
    credentials = [(f"SIM-LOAD-{index:03}", None) for index in range(1, count + 1)]
    values = [(serial, present.get(serial) or secrets.token_urlsafe(24)) for serial, _ in credentials]
    LOAD_CREDENTIALS.write_text("".join(f"{serial} {password}\n" for serial, password in values), newline="\n")
    LOAD_CREDENTIALS.chmod(0o600)
    return values


def bulk(args):
    credentials = provision(args.bulk) if args.provision else [
        tuple(line.split()) for line in LOAD_CREDENTIALS.read_text().splitlines() if line.strip()
    ][:args.bulk]
    if args.provision:
        print(f"已准备 {len(credentials)} 个独立虚拟身份。重启本地 Mosquitto 后运行 --bulk 验证连接。")
        return
    cameras = [Camera(serial, password, args.host, args.port, args.heartbeat) for serial, password in credentials]
    try:
        started = time.monotonic()
        for camera in cameras:
            camera.connect()
        deadline = started + 20
        for camera in cameras:
            camera.ready.wait(max(0, deadline - time.monotonic()))
        print(f"连接 {sum(camera.ready.is_set() for camera in cameras)}/{len(cameras)} 台，耗时 {time.monotonic() - started:.2f} 秒", flush=True)
        time.sleep(args.duration)
        online = sum(camera.ready.is_set() for camera in cameras)
        heartbeats = sum(camera.heartbeat_sent for camera in cameras)
        print(f"{args.duration} 秒后在线 {online}/{len(cameras)} 台，Broker 确认心跳 {heartbeats} 条", flush=True)
        if online != len(cameras):
            raise RuntimeError("部分批量相机未能保持连接")
    finally:
        for camera in cameras:
            camera.close()


def console(args, config):
    cameras = {
        "in": Camera(SERIALS["in"], config["SIM_ENTRY_PASSWORD"], args.host, args.port, args.heartbeat, not args.manual),
        "out": Camera(SERIALS["out"], config["SIM_EXIT_PASSWORD"], args.host, args.port, args.heartbeat, not args.manual),
    }
    try:
        for camera in cameras.values():
            camera.connect()
            if not camera.ready.wait(5):
                raise RuntimeError(f"{camera.serial} 未能完成 MQTT 登录及订阅")
        print("虚拟相机已连接。命令：in 车牌 / out 车牌 / history in 车牌 / repeat in 车牌 / random 数量")
        print("fail out / timeout out / normal out / offline in / reconnect in / passage in 车牌 指令号 / quit")
        while True:
            parts = input("MR Parking > ").split()
            if not parts:
                continue
            try:
                action, *params = parts
                if action == "quit":
                    return
                if action in cameras:
                    cameras[action].recognize(params[0])
                elif action in {"history", "repeat"}:
                    cameras[params[0]].recognize(params[1], action == "history", 2 if action == "repeat" else 1)
                elif action in {"fail", "timeout", "normal"}:
                    cameras[params[0]].mode = action
                elif action == "passage":
                    cameras[params[0]].publish("PASSAGE_CONFIRMED", {"plateNo": params[1], "commandId": params[2]})
                elif action == "delay":
                    pause, side, plate = params
                    time.sleep(min(300, max(0, float(pause))))
                    cameras[side].recognize(plate)
                elif action == "random":
                    for _ in range(min(100, int(params[0]))):
                        plate = f"湘A{random.randint(10000, 99999)}"
                        cameras["in"].recognize(plate)
                        time.sleep(0.1)
                elif action == "offline":
                    cameras[params[0]].unplug()
                elif action == "reconnect":
                    cameras[params[0]].reconnect()
                else:
                    print("未知命令")
            except (KeyError, IndexError, ValueError) as error:
                print(f"参数有误：{error}")
    finally:
        for camera in cameras.values():
            camera.close()


def main():
    config = settings()
    parser = argparse.ArgumentParser()
    parser.add_argument("--host", default="127.0.0.1")
    parser.add_argument("--port", type=int, default=int(config.get("MQTT_PORT", "1883")))
    parser.add_argument("--heartbeat", type=int, default=30)
    parser.add_argument("--bulk", type=int, choices=range(1, 101), metavar="COUNT")
    parser.add_argument("--provision", action="store_true")
    parser.add_argument("--duration", type=int, default=35)
    parser.add_argument("--manual", action="store_true")
    args = parser.parse_args()
    if args.bulk:
        bulk(args)
    else:
        console(args, config)


if __name__ == "__main__":
    main()
