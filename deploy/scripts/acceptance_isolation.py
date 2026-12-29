"""Verify local MQTT scope, image access, and tenant request boundaries."""
import base64
import json
from secrets import token_urlsafe
from threading import Event
from urllib.request import Request, urlopen
from uuid import uuid4

from acceptance import expect, login, read
from acceptance_mqtt import Camera, ROOT, SERIALS, settings, wait_for
from simulator import envelope


PNG = base64.b64decode("iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAQAAAC1HAwCAAAAC0lEQVR42mP8/x8AAwMCAO+lMZkAAAAASUVORK5CYII=")


def images(base, headers, project):
    boundary = "mrqa" + uuid4().hex
    content = (f"--{boundary}\r\nContent-Disposition: form-data; name=\"file\"; filename=\"sample.png\"\r\n"
               "Content-Type: image/png\r\n\r\n").encode() + PNG + f"\r\n--{boundary}--\r\n".encode()
    upload = Request(base + f"/parking/image/upload?projectId={project}", data=content,
                     headers=dict(headers, **{"Content-Type": f"multipart/form-data; boundary={boundary}"}))
    with urlopen(upload, timeout=8) as response:
        image_id = expect(json.load(response))
    with urlopen(Request(base + f"/parking/image/get?projectId={project}&id={image_id}", headers=headers), timeout=8) as response:
        assert response.headers.get_content_type() == "image/png" and response.read() == PNG
    tenant_mismatch = read(base, f"/parking/project/get?id={project}", dict(headers, **{"tenant-id": "121"}))
    assert tenant_mismatch["code"] != 0


def mqtt_acl(base, headers, demo, entry, exit_camera):
    device_rows = expect(read(base, f"/parking/device/page?projectId={demo}", headers))["list"]
    device = next(row for row in device_rows if row["code"] == SERIALS["out"])
    wait_for(lambda: expect(read(base, f'/parking/device/get?id={device["id"]}', headers))["online"],
             "The authorized destination camera was not marked online")
    leaked_command = Event()
    target = f"parking/{SERIALS['out']}/down/capture"
    entry.client.message_callback_add(target, lambda *_: leaked_command.set())
    entry.client.subscribe(target, qos=1)
    event_id = uuid4().hex
    bad_topic = f"parking/{SERIALS['out']}/up/heartbeat"
    entry.client.publish(bad_topic, json.dumps(envelope(SERIALS["out"], "HEARTBEAT", {}, event_id=event_id)),
                         qos=1).wait_for_publish(timeout=2)
    command = expect(read(base, "/parking/device/command/send", headers, {
        "deviceId": device["id"], "type": "CAPTURE", "reason": "虚拟设备 ACL 验收"
    }))
    wait_for(lambda: any(item["commandId"] == command and item["status"] == "EXECUTED" for item in
                         expect(read(base, f'/parking/device/command/recent?deviceId={device["id"]}', headers))),
             "Authorized recipient did not execute the command")
    assert not leaked_command.wait(0.8), "Another device received the control command"
    logs = expect(read(base, f'/parking/device/message/page?deviceId={device["id"]}', headers))["list"]
    assert not any(event_id in (row.get("rawPayload") or "") for row in logs), "Cross-device publication arrived"


def gate_authorization(base, headers, project):
    username, password = "finqa" + uuid4().hex[:10], token_urlsafe(12)
    user = expect(read(base, "/system/user/create", headers,
                       {"username": username, "nickname": "财务权限验收", "password": password}))
    expect(read(base, "/system/permission/assign-user-role", headers, {"userId": user, "roleIds": [1500004]}))
    expect(read(base, "/parking/grant/change", headers, {"userId": user, "projectId": project, "enabled": True}, "PUT"))
    finance = {"tenant-id": "1"}
    auth = expect(read(base, "/system/auth/login", finance, {"username": username, "password": password}))
    finance["Authorization"] = "Bearer " + auth["accessToken"]
    assert expect(read(base, f"/parking/project/get?id={project}", finance))["id"] == project
    devices = expect(read(base, f"/parking/device/page?projectId={project}", headers))["list"]
    target = next(device["id"] for device in devices if device["code"] == SERIALS["out"])
    response = read(base, "/parking/device/command/send", finance,
                    {"deviceId": target, "type": "OPEN_GATE", "reason": "权限校验"})
    assert response["code"] == 403


def main():
    config = settings()
    base, headers, _ = login("http://127.0.0.1:48081", (ROOT / ".runtime/admin-password.txt").read_text().strip())
    demo = next(item["id"] for item in expect(read(base, "/parking/project/options", headers)) if item["name"] == "虚拟联调停车场")
    images(base, headers, demo)
    gate_authorization(base, headers, demo)
    port = int(config["MQTT_PORT"])
    entry = Camera(SERIALS["in"], config["SIM_ENTRY_PASSWORD"], "127.0.0.1", port)
    exit_camera = Camera(SERIALS["out"], config["SIM_EXIT_PASSWORD"], "127.0.0.1", port)
    try:
        for camera in (entry, exit_camera):
            camera.connect()
            assert camera.ready.wait(5)
        mqtt_acl(base, headers, demo, entry, exit_camera)
    finally:
        entry.close()
        exit_camera.close()
    print("Scoped image upload/download, tenant header mismatch, gate permission, device publication and subscription ACL: PASS")


if __name__ == "__main__":
    main()
