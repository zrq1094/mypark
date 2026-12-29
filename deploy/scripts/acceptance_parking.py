"""Run the virtual entry, billing, payment and passage flow against the local stack."""
from pathlib import Path
from uuid import uuid4

from acceptance import expect, login, read
from acceptance_mqtt import Camera, ROOT, SERIALS, settings, wait_for


def flow(base, headers, entry, exit_camera, project):
    plate = "湘T" + uuid4().hex[:8].upper()
    missing_plate = "湘Z" + uuid4().hex[:8].upper()

    def rows(view, number=None):
        from urllib.parse import urlencode
        params = {"projectId": project, "pageSize": 100}
        if number:
            params["plate"] = number
        return expect(read(base, f"/parking/{view}?" + urlencode(params), headers))["list"]

    def visit_status(number, status, visit_id=None):
        return next((row for row in rows("session/page", number)
                     if row["status"] == status and (visit_id is None or row["id"] == visit_id)), None)

    def decision(number, result):
        return next((row for row in rows("passage/page", number) if row["decision"] == result), None)

    entry.recognize(plate, duplicates=2)
    visit = wait_for(lambda: visit_status(plate, "IN_PARK"), "Temporary vehicle was not confirmed inside")
    assert len(rows("passage/page", plate)) == 2
    entry.recognize(plate)
    wait_for(lambda: decision(plate, "DUPLICATE_ENTRY"), "Duplicate entrance was not blocked")
    exit_camera.recognize(plate)
    order = wait_for(lambda: next((o for o in rows("order/page", plate) if o["status"] == "UNPAID"), None),
                     "Missing unpaid parking order")
    assert order["dueCents"] == 500
    assert visit_status(plate, "PENDING_EXIT")
    assert not visit_status(plate, "EXITED")
    reference = "qa-" + uuid4().hex
    payment = {"projectId": project, "orderId": order["id"], "amountCents": 500, "transactionNo": reference}
    assert read(base, "/parking/payment/mock", headers, dict(payment, amountCents=1))["code"] != 0
    receipt = expect(read(base, "/parking/payment/mock", headers, payment))
    duplicate = expect(read(base, "/parking/payment/mock", headers, payment))
    assert receipt["simulated"] and not receipt["duplicate"] and receipt["commandId"]
    assert duplicate["simulated"] and duplicate["duplicate"] and duplicate["paymentId"] == receipt["paymentId"]
    final = wait_for(lambda: visit_status(plate, "EXITED"), "Vehicle did not confirm actual simulated passage")
    assert final["id"] == visit["id"]
    assert decision(plate, "VEHICLE_EXITED")
    assert sum(transaction["transactionNo"] == reference for transaction in rows("payment/page")) == 1

    entry.recognize("湘A49999")
    wait_for(lambda: decision("湘A49999", "BLACKLIST"), "Blacklist was not enforced")
    exit_camera.recognize(missing_plate)
    wait_for(lambda: decision(missing_plate, "NO_ENTRY"), "No-entry exception was not recorded")
    entry.recognize(missing_plate, historical=True)
    wait_for(lambda: decision(missing_plate, "HISTORY_ONLY"), "Historical event was not saved")
    assert not visit_status(missing_plate, "PENDING_ENTRY")
    for number in ("湘A26888", "湘A36666"):
        entry.recognize(number)
        exempt_visit = wait_for(lambda: visit_status(number, "IN_PARK"), "Exempt vehicle was not allowed entry")
        exit_camera.recognize(number)
        wait_for(lambda: visit_status(number, "EXITED", exempt_visit["id"]), "Exempt vehicle was not allowed exit")
        assert not rows("order/page", number)
    print("Actual simulated entry, duplicate entrance, billing, bad amount rejection, idempotent payment and actual simulated exit: PASS")
    print("Monthly and free vehicles, blacklist, missing entry and historical events: PASS")


def main():
    config = settings()
    base, headers, _ = login("http://127.0.0.1:48081", (ROOT / ".runtime/admin-password.txt").read_text().strip())
    assert expect(read(base, "/parking/payment/mock-enabled", headers))
    project = next(item["id"] for item in expect(read(base, "/parking/project/options", headers)) if item["name"] == "虚拟联调停车场")
    port = int(config["MQTT_PORT"])
    entry = Camera(SERIALS["in"], config["SIM_ENTRY_PASSWORD"], "127.0.0.1", port)
    exit_camera = Camera(SERIALS["out"], config["SIM_EXIT_PASSWORD"], "127.0.0.1", port)
    try:
        for camera in (entry, exit_camera):
            camera.connect()
            assert camera.ready.wait(5), f"Camera {camera.serial} did not connect"
        flow(base, headers, entry, exit_camera, project)
    finally:
        entry.close()
        exit_camera.close()


if __name__ == "__main__":
    main()
