"""Verify live data and project-scoped WebSocket subscriptions."""
import asyncio
import json
from secrets import token_urlsafe
from urllib.parse import quote
from uuid import uuid4

from websockets.asyncio.client import connect

from acceptance import expect, login, read
from acceptance_mqtt import Camera, ROOT, SERIALS, settings


async def accepted(socket, project_id):
    await socket.send(json.dumps({"type": "parking-subscribe", "content": json.dumps({"projectId": project_id, "debug": False})}))
    response = json.loads(await asyncio.wait_for(socket.recv(), 8))
    assert response["type"] == "parking-subscription"
    return json.loads(response["content"])["accepted"]


async def realtime(base, headers, project, restricted_token, camera):
    admin = headers["Authorization"].split()[1]
    websocket = "ws://127.0.0.1:48081/infra/ws?token="
    async with connect(websocket + quote(admin, safe="")) as allowed, connect(websocket + quote(restricted_token, safe="")) as denied:
        assert await accepted(allowed, project)
        assert not await accepted(denied, project)
        camera.recognize("湘W" + uuid4().hex[:7].upper())
        while True:
            envelope = json.loads(await asyncio.wait_for(allowed.recv(), 10))
            if envelope["type"] == "parking-update":
                notices = json.loads(envelope["content"])
                assert all(item["projectId"] == project and "plateNo" not in item for item in notices)
                break
        try:
            received = await asyncio.wait_for(denied.recv(), 2)
        except TimeoutError:
            received = None
        assert received is None


def main():
    cfg = settings()
    base, headers, _ = login("http://127.0.0.1:48081", (ROOT / ".runtime/admin-password.txt").read_text().strip())
    project = next(item["id"] for item in expect(read(base, "/parking/project/options", headers)) if item["name"] == "虚拟联调停车场")
    totals = expect(read(base, f"/parking/dashboard/overview?projectId={project}", headers))
    assert len(totals["trend"]) == 7
    assert totals["totals"]["realCents"] == 0 and totals["totals"]["mockCents"] >= 500
    assert totals["totals"]["entries"] > 0 and totals["totals"]["exits"] > 0
    lanes = expect(read(base, f"/parking/workbench/lanes?projectId={project}", headers))
    assert {"ENTRY", "EXIT"} == {lane["direction"] for lane in lanes}
    assert any(lane.get("plateNo") and lane.get("entryAt") for lane in lanes)

    username, password = "wsqa" + uuid4().hex[:10], token_urlsafe(12)
    user_id = expect(read(base, "/system/user/create", headers, {"username": username, "nickname": "实时权限验收", "password": password}))
    expect(read(base, "/system/permission/assign-user-role", headers, {"userId": user_id, "roleIds": [1500007]}))
    token = expect(read(base, "/system/auth/login", {"tenant-id": "1"}, {"username": username, "password": password}))["accessToken"]
    camera = Camera(SERIALS["in"], cfg["SIM_ENTRY_PASSWORD"], "127.0.0.1", int(cfg["MQTT_PORT"]))
    try:
        camera.connect()
        assert camera.ready.wait(5)
        asyncio.run(realtime(base, headers, project, token, camera))
    finally:
        camera.close()
    print("Operations metrics, mock/real split, lane workbench and WebSocket project authorization: PASS")


if __name__ == "__main__":
    main()
