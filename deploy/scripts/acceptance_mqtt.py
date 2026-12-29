"""Verify MQTT behavior against the dedicated development stack."""
from argparse import ArgumentParser
import json
from pathlib import Path
import sys
import time
from uuid import uuid4

from acceptance import expect, login, read

ROOT = Path(__file__).resolve().parents[2]
sys.path.insert(0, str(ROOT / "parking-simulator"))
from simulator import Camera, SERIALS, settings  # noqa: E402


def wait_for(check, description, seconds=15):
    until = time.monotonic() + seconds
    while time.monotonic() < until:
        if result := check():
            return result
        time.sleep(0.35)
    raise AssertionError(description)


def check(base, headers, camera, device_id):
    def device():
        return expect(read(base, f"/parking/device/get?id={device_id}", headers))

    def messages():
        return expect(read(base, f"/parking/device/message/page?deviceId={device_id}&pageSize=100", headers))["list"]

    def commands():
        return expect(read(base, f"/parking/device/command/recent?deviceId={device_id}", headers))

    wait_for(lambda: device()["online"], "Device stayed offline")
    camera.publish("HEARTBEAT", {}).wait_for_publish(timeout=2)
    wait_for(lambda: device().get("lastHeartbeat"), "Heartbeat timestamp was not saved")

    token = uuid4().hex[:7].upper()
    plate = "湘A" + token[:5]
    event_id = uuid4().hex
    for _ in range(2):
        camera.publish("PLATE_RECOGNITION", {"plateNo": plate, "accessToken": token},
                       historical=True, event_id=event_id).wait_for_publish(timeout=2)
    recognition = wait_for(lambda: [row for row in messages() if event_id in (row.get("rawPayload") or "")],
                           "Recognition event was not logged")
    assert len(recognition) == 1
    assert token not in recognition[0]["rawPayload"] and "REDACTED" in recognition[0]["rawPayload"]
    assert json.loads(recognition[0]["normalizedPayload"])["historical"]

    command = expect(read(base, "/parking/device/command/send", headers,
                         {"deviceId": device_id, "type": "OPEN_GATE", "reason": "虚拟相机验收"}))
    wait_for(lambda: any(item["commandId"] == command and item["status"] == "EXECUTED" and item["simulated"]
                         for item in commands()), "Expected a simulated execution reply")
    camera.publish("PASSAGE_CONFIRMED", {"plateNo": plate, "commandId": command}).wait_for_publish(timeout=2)
    wait_for(lambda: any(row["eventType"] == "PASSAGE_CONFIRMED" and row.get("plateNo") == plate for row in messages()),
             "Independent passage confirmation was not logged")

    camera.mode = "fail"
    failed = expect(read(base, "/parking/device/command/send", headers,
                         {"deviceId": device_id, "type": "CAPTURE", "reason": "虚拟失败回执验收"}))
    wait_for(lambda: any(item["commandId"] == failed and item["status"] == "FAILED" for item in commands()),
             "Expected a failed execution reply")
    camera.mode = "timeout"
    timed_out = expect(read(base, "/parking/device/command/send", headers,
                            {"deviceId": device_id, "type": "CAPTURE", "reason": "虚拟指令超时验收"}))
    wait_for(lambda: any(item["commandId"] == timed_out and item["status"] == "TIMEOUT" for item in commands()),
             "Expected a command timeout")

    camera.publish("DEVICE_OFFLINE", {}).wait_for_publish(timeout=2)
    wait_for(lambda: not device()["online"], "Device did not go offline")
    print("MQTT online, heartbeat, persisted message, redaction, deduplication, virtual command and passage: PASS")
    print("MQTT failed reply, command timeout and offline: PASS")


def main():
    parser = ArgumentParser()
    parser.add_argument("--admin-url", default="http://127.0.0.1:48081")
    args = parser.parse_args()
    config = settings()
    base, headers, _ = login(args.admin_url, (ROOT / ".runtime/admin-password.txt").read_text().strip())
    projects = expect(read(base, "/parking/project/options", headers))
    project = next(item["id"] for item in projects if item["name"] == "虚拟联调停车场")
    devices = expect(read(base, f"/parking/device/page?projectId={project}", headers))["list"]
    entry = next(item for item in devices if item["code"] == SERIALS["in"])
    camera = Camera(SERIALS["in"], config["SIM_ENTRY_PASSWORD"], "127.0.0.1", int(config["MQTT_PORT"]))
    try:
        camera.connect()
        assert camera.ready.wait(5), "Camera failed to authenticate and subscribe"
        check(base, headers, camera, entry["id"])
    finally:
        camera.close()


if __name__ == "__main__":
    main()
