"""Smoke checks for the running local instance. Prints no credentials."""

import argparse
import json
from pathlib import Path
from secrets import token_urlsafe
from urllib.parse import urlencode
from urllib.request import Request, urlopen
from uuid import uuid4


def read(base, path, headers=None, data=None, method=None):
    request = Request(base + path, headers=headers or {}, method=method)
    if data is not None:
        request.add_header("Content-Type", "application/json")
        request.data = json.dumps(data).encode()
    with urlopen(request, timeout=10) as response:
        return json.load(response)


def expect(reply):
    assert reply["code"] == 0, f'Code {reply["code"]}: {reply.get("msg")}'
    return reply["data"]


def login(admin_url, password):
    base = admin_url.rstrip("/") + "/admin-api"
    query = urlencode({"name": "展跃智能"})
    tenant = expect(read(base, "/system/tenant/get-id-by-name?" + query))
    assert tenant == 1, f"Unexpected default tenant {tenant}"
    headers = {"tenant-id": str(tenant)}
    auth = expect(read(base, "/system/auth/login", headers, {"username": "admin", "password": password}))
    headers["Authorization"] = "Bearer " + auth["accessToken"]
    info = expect(read(base, "/system/auth/get-permission-info", headers))
    assert info["user"]["id"] == 1
    assert {"系统管理", "基础设施"} <= {menu["name"] for menu in info["menus"]}
    return base, headers, info


def check_catalog(base, headers, info):
    def menu_names(items):
        for item in items:
            yield item["name"]
            yield from menu_names(item.get("children") or [])

    assert {"停车运营", "车场管理", "停车场管理", "设备管理"} <= set(menu_names(info["menus"]))
    token = uuid4().hex[:10]
    project = {"code": "T-" + token, "name": "本地验收停车场", "capacity": 12, "timezone": "Asia/Shanghai", "enabled": True}
    project_id = expect(read(base, "/parking/project/create", headers, project))
    project.update(id=project_id, name="本地验收停车场（已修改）", address="验收地址", latitude=22.5431, longitude=114.0579)
    assert expect(read(base, "/parking/project/update", headers, project, "PUT"))
    record = expect(read(base, f"/parking/project/get?id={project_id}", headers))
    assert len(record["code"]) == 4 and record["code"].isdigit()
    assert record["name"] == project["name"]
    assert record["address"] == project["address"]
    assert float(record["latitude"]) == project["latitude"] and float(record["longitude"]) == project["longitude"]
    page = expect(read(base, "/parking/project/page?" + urlencode({"name": project["name"]}), headers))
    assert page["total"] >= 1 and any(item["id"] == project_id for item in page["list"])
    area = {"capacity": 12, "areaKind": "OUTER", "code": "A", "name": "验收区域", "projectId": project_id, "enabled": True}
    area["id"] = expect(read(base, "/parking/area/create", headers, area))
    area["name"] += "（已修改）"
    assert expect(read(base, "/parking/area/update", headers, area, "PUT"))
    assert expect(read(base, f'/parking/area/get?id={area["id"]}', headers))["name"] == area["name"]
    lane = {"code": "01", "name": "验收出口", "projectId": project_id, "areaId": area["id"], "direction": "EXIT", "enabled": True}
    lane["id"] = expect(read(base, "/parking/lane/create", headers, lane))
    lane["code"] = "02"
    lane["name"] += "（已修改）"
    assert expect(read(base, "/parking/lane/update", headers, lane, "PUT"))
    assert expect(read(base, f'/parking/lane/get?id={lane["id"]}', headers))["name"] == lane["name"]
    device = {"code": "DS-" + token, "name": "验收相机", "projectId": project_id, "laneId": lane["id"], "brand": "SIMULATOR",
              "protocolVersion": "1.0", "position": "PRIMARY", "clientId": "client-" + token, "enabled": True}
    device["id"] = expect(read(base, "/parking/device/create", headers, device))
    device["code"] = "NEW-" + token
    device["model"] = "MR-TEST"
    assert expect(read(base, "/parking/device/update", headers, device, "PUT"))
    details = expect(read(base, f'/parking/device/get?id={device["id"]}', headers))
    assert details["code"] == device["code"]
    assert "password" not in details and details["model"] == "MR-TEST"
    print("Catalog create, update, detail, pagination and device response: PASS")

    other_project = dict(project, name="本地权限验收车场", code="U-" + token)
    other_project.pop("id")
    other_id = expect(read(base, "/parking/project/create", headers, other_project))
    username, password = "park" + token, token_urlsafe(12)
    user_id = expect(read(base, "/system/user/create", headers, {"username": username, "nickname": "停车验收只读", "password": password}))
    expect(read(base, "/system/permission/assign-user-role", headers, {"userId": user_id, "roleIds": [1500007]}))
    grant = {"userId": user_id, "projectId": project_id, "enabled": True}
    expect(read(base, "/parking/grant/change", headers, grant, "PUT"))
    assert expect(read(base, f"/parking/grant/list?userId={user_id}", headers)) == [project_id]
    restricted = {"tenant-id": "1"}
    auth = expect(read(base, "/system/auth/login", restricted, {"username": username, "password": password}))
    restricted["Authorization"] = "Bearer " + auth["accessToken"]
    assert expect(read(base, f"/parking/project/get?id={project_id}", restricted))["id"] == project_id
    assert read(base, f"/parking/project/get?id={other_id}", restricted)["code"] == 403
    assert read(base, f"/parking/device/page?projectId={other_id}", restricted)["code"] == 403
    assert read(base, "/parking/project/update", restricted, project, "PUT")["code"] == 403
    assert read(base, "/parking/grant/change", restricted, grant, "PUT")["code"] == 403
    expect(read(base, "/parking/grant/change", headers, dict(grant, enabled=False), "PUT"))
    assert expect(read(base, "/parking/project/page", restricted))["total"] == 0
    print("Explicit project grant, denied access, denied update and immediate revocation: PASS")


def main():
    parser = argparse.ArgumentParser()
    parser.add_argument("--admin-url", default="http://127.0.0.1:48081")
    parser.add_argument("--backend-url", default="http://127.0.0.1:48080")
    parser.add_argument("--stage", choices=("a", "b"), default="a")
    args = parser.parse_args()
    password = (Path(__file__).resolve().parents[2] / ".runtime/admin-password.txt").read_text().strip()
    assert read(args.backend_url, "/actuator/health")["status"] == "UP"
    base, headers, info = login(args.admin_url, password)
    print("Backend health, tenant resolution, proxy, login and root menus: PASS")
    if args.stage == "b":
        check_catalog(base, headers, info)


if __name__ == "__main__":
    main()
