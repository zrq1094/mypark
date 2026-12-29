"""Benchmark the local API and historical recognition ingestion over MQTT."""
import math
import time
from urllib.parse import urlencode
from uuid import uuid4

from acceptance import expect, login, read
from acceptance_mqtt import Camera, ROOT, SERIALS, settings, wait_for


def main():
    config = settings()
    base, headers, _ = login("http://127.0.0.1:48081", (ROOT / ".runtime/admin-password.txt").read_text().strip())
    demo = next(row for row in expect(read(base, "/parking/project/options", headers)) if row["name"] == "虚拟联调停车场")
    port = int(config["MQTT_PORT"])
    cameras = [Camera(SERIALS["in"], config["SIM_ENTRY_PASSWORD"], "127.0.0.1", port),
               Camera(SERIALS["out"], config["SIM_EXIT_PASSWORD"], "127.0.0.1", port)]

    def tracking(prefix):
        query = urlencode({"projectId": demo["id"], "plate": prefix, "pageSize": 1})
        return expect(read(base, "/parking/passage/page?" + query, headers))["total"]

    def ingest(count, interval):
        prefix = "湘P" + uuid4().hex[:8].upper()
        started = time.monotonic()
        packets = []
        for index in range(count):
            target = started + index * interval
            time.sleep(max(0, target - time.monotonic()))
            plate = prefix + f"{index:03}"
            packets.append(cameras[index % 2].publish("PLATE_RECOGNITION", {"plateNo": plate}, historical=True))
        submitted = time.monotonic() - started
        for packet in packets:
            packet.wait_for_publish(timeout=8)
        wait_for(lambda: tracking(prefix) == count, "The recognition backlog did not drain", 30)
        total = time.monotonic() - started
        print(f"历史识别 {count} 条，发送窗口 {submitted:.3f} 秒，全部可查询耗时 {total:.3f} 秒。")

    for camera in cameras:
        camera.connect()
        assert camera.ready.wait(5)
    try:
        ingest(200, 0.05)
        time.sleep(1.2)
        ingest(100, 0.0)
        for name, path in [
            ("项目分页", "/parking/project/page"),
            ("运营总览", "/parking/dashboard/overview"),
        ]:
            expect(read(base, path, headers))
            timings = []
            for _ in range(40):
                start = time.perf_counter()
                expect(read(base, path, headers))
                timings.append(1000 * (time.perf_counter() - start))
            print(f"{name} 40 次顺序请求，P95 {sorted(timings)[math.ceil(.95 * len(timings)) - 1]:.1f} ms。")
    finally:
        for camera in cameras:
            camera.close()


if __name__ == "__main__":
    main()
