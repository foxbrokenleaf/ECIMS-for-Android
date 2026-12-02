#!/usr/bin/env python3
"""ECIMS 移动端 API 的本地 mock 服务（联调 / 演示 / 无 Django 环境时使用）。

只实现 ``ECIMS-移动端API文档.md`` 中 v1 的接口，数据全部在内存里，
重启即恢复初始状态。默认监听 127.0.0.1:8008：

    python tools/mock_api.py --port 8008

配合模拟器时先执行：``adb reverse tcp:8008 tcp:8008``，
然后在 App 的登录页把服务器地址填成 ``127.0.0.1:8008``。
账号密码：任意用户名的密码为 ``123456``（如 admin / 123456）。
"""

from __future__ import annotations

import argparse
import json
import math
import re
import uuid
from datetime import datetime
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
from urllib.parse import parse_qs, urlparse

API_PREFIX = "/api/v1"
TOKEN = "mock-token-1234567890"
EXPIRES_AT = "2027-01-01T22:00:00"
PASSWORD = "123456"

UUID_RE = re.compile(
    r"^[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}$"
)

CATEGORIES = [
    {"id": 1, "name": "电阻", "code": "RES", "parent_id": None,
     "full_path": "电阻", "is_active": True},
    {"id": 2, "name": "贴片电阻", "code": "RES-SMD", "parent_id": 1,
     "full_path": "电阻/贴片电阻", "is_active": True},
    {"id": 3, "name": "电容", "code": "CAP", "parent_id": None,
     "full_path": "电容", "is_active": True},
    {"id": 4, "name": "电解电容", "code": "CAP-ELEC", "parent_id": 3,
     "full_path": "电容/电解电容", "is_active": True},
]

COMPONENTS = [
    {
        "id": 12,
        "uid": "e001a0e7-07c8-400d-863b-22ab15f605ac",
        "name": "贴片电阻 10kΩ",
        "model_number": "RC0603-10K",
        "category_id": 2,
        "manufacturer": "Yageo",
        "description": "通用 0603 贴片电阻，1% 精度。",
        "package": "0603",
        "mount_type": "SMD",
        "mount_type_display": "贴片",
        "value": "10kΩ",
        "tolerance": "1%",
        "voltage_rating": "50V",
        "power_rating": "0.1W",
        "extra_specs": {"温度系数": "±100ppm", "工作温度": "-55℃~+155℃"},
        "stock_quantity": 50,
        "safety_stock": 20,
        "unit": "个",
        "storage_location": "A柜-3层-05格",
        "batch_number": "B2026",
        "reference_price": "0.0100",
        "supplier": "立创商城",
        "is_active": True,
        "created_by": "admin",
        "created_at": "2026-11-01T09:30:00",
        "updated_at": "2026-12-02T21:00:00",
        "datasheet_url": None,
        "image_url": None,
        "records": [
            {"id": 88, "record_type": "OUT", "quantity": -5, "quantity_after": 50,
             "unit_price": "0.0100", "batch_number": "B2026",
             "storage_location": "A柜-3层-05格", "remark": "使用申请 OUT-20261202-0001 审批通过",
             "operator": "engineer", "created_at": "2026-12-02T21:00:00"},
            {"id": 87, "record_type": "IN", "quantity": 100, "quantity_after": 55,
             "unit_price": "0.0100", "batch_number": "B2026",
             "storage_location": "A柜-3层-05格", "remark": "采购入库",
             "operator": "admin", "created_at": "2026-11-20T10:05:00"},
            {"id": 86, "record_type": "OUT", "quantity": -45, "quantity_after": 50,
             "unit_price": "0.0100", "batch_number": "B2026",
             "storage_location": "A柜-3层-05格", "remark": "产线领用",
             "operator": "engineer", "created_at": "2026-11-18T14:22:00"},
        ],
    },
    {
        "id": 13,
        "uid": "b112a0e7-18d9-411e-974c-33bc26a716bd",
        "name": "电解电容 100µF",
        "model_number": "CAP-100UF-25V",
        "category_id": 4,
        "manufacturer": "尼吉康",
        "description": "径向引线电解电容。",
        "package": "径向 D6.3",
        "mount_type": "THT",
        "mount_type_display": "插件",
        "value": "100µF",
        "tolerance": "20%",
        "voltage_rating": "25V",
        "power_rating": "",
        "extra_specs": {"ESR": "0.5Ω", "寿命": "2000 小时"},
        "stock_quantity": 3,
        "safety_stock": 10,
        "unit": "个",
        "storage_location": "B柜-1层-02格",
        "batch_number": "B2025",
        "reference_price": "0.2800",
        "supplier": "得捷电子",
        "is_active": True,
        "created_by": "admin",
        "created_at": "2026-10-12T16:20:00",
        "updated_at": "2026-12-01T09:00:00",
        "datasheet_url": None,
        "image_url": None,
        "records": [
            {"id": 91, "record_type": "OUT", "quantity": -6, "quantity_after": 3,
             "unit_price": "0.2800", "batch_number": "B2025",
             "storage_location": "B柜-1层-02格", "remark": "维修领用",
             "operator": "engineer", "created_at": "2026-12-01T09:00:00"},
            {"id": 90, "record_type": "IN", "quantity": 9, "quantity_after": 9,
             "unit_price": "0.2800", "batch_number": "B2025",
             "storage_location": "B柜-1层-02格", "remark": "采购入库",
             "operator": "admin", "created_at": "2026-11-25T11:30:00"},
        ],
    },
    {
        "id": 14,
        "uid": "c223b0e7-29ea-422f-a85d-44cd37b827ce",
        "name": "STM32F103C8T6 最小系统板",
        "model_number": "STM32F103C8T6-CORE",
        "category_id": 3,
        "manufacturer": "ST",
        "description": "蓝色核心板，含 8MHz 晶振。",
        "package": "模块",
        "mount_type": "OTHER",
        "mount_type_display": "其他",
        "value": "72MHz",
        "tolerance": "",
        "voltage_rating": "3.3V",
        "power_rating": "",
        "extra_specs": {"Flash": "64KB", "SRAM": "20KB"},
        "stock_quantity": 8,
        "safety_stock": 5,
        "unit": "块",
        "storage_location": "C柜-2层-01格",
        "batch_number": "B2026",
        "reference_price": "18.5000",
        "supplier": "立创商城",
        "is_active": True,
        "created_by": "engineer",
        "created_at": "2026-09-05T08:40:00",
        "updated_at": "2026-11-28T17:10:00",
        "datasheet_url": None,
        "image_url": None,
        "records": [
            {"id": 95, "record_type": "ADJUST", "quantity": -2, "quantity_after": 8,
             "unit_price": "18.5000", "batch_number": "B2026",
             "storage_location": "C柜-2层-01格", "remark": "盘点差异",
             "operator": "admin", "created_at": "2026-11-28T17:10:00"},
            {"id": 94, "record_type": "IN", "quantity": 10, "quantity_after": 10,
             "unit_price": "18.5000", "batch_number": "B2026",
             "storage_location": "C柜-2层-01格", "remark": "采购入库",
             "operator": "admin", "created_at": "2026-11-10T10:00:00"},
        ],
    },
]

RECORD_TYPE_LABELS = {"IN": "入库", "OUT": "出库", "ADJUST": "盘点", "RETURN": "退料"}


def category_payload(category_id: int) -> dict:
    category = next((c for c in CATEGORIES if c["id"] == category_id), None)
    return dict(category) if category else {
        "id": 0, "name": "", "code": "", "parent_id": None,
        "full_path": "", "is_active": True,
    }


def component_payload(component: dict, include_records: bool = False) -> dict:
    payload = {key: value for key, value in component.items()
               if key not in ("category_id", "records")}
    payload["category"] = category_payload(component["category_id"])
    payload["is_low_stock"] = component["stock_quantity"] <= component["safety_stock"]
    if include_records:
        payload["stock_records"] = [record_payload(r) for r in component["records"][:20]]
    return payload


def record_payload(record: dict) -> dict:
    payload = dict(record)
    payload["record_type_display"] = RECORD_TYPE_LABELS.get(
        record["record_type"], record["record_type"])
    return payload


def category_subtree_ids(category_id: int) -> set:
    ids = {category_id}
    changed = True
    while changed:
        changed = False
        for category in CATEGORIES:
            if category["parent_id"] in ids and category["id"] not in ids:
                ids.add(category["id"])
                changed = True
    return ids


def normalize_uuid(value: str) -> str:
    return value.replace("-", "").lower()


def matches_keyword(component: dict, keyword: str) -> bool:
    if UUID_RE.match(keyword) or re.match(r"^[0-9a-fA-F]{32}$", keyword):
        return normalize_uuid(component["uid"]) == normalize_uuid(keyword)
    needle = keyword.lower()
    fields = ("name", "model_number", "value", "manufacturer", "package")
    return any(needle in str(component.get(field) or "").lower() for field in fields)


def find_component(component_id: int):
    return next((c for c in COMPONENTS if c["id"] == component_id), None)


def paginate(items: list, query: dict) -> dict:
    try:
        page = max(1, int(query.get("page", ["1"])[0]))
    except (TypeError, ValueError):
        page = 1
    try:
        size = int(query.get("page_size", ["20"])[0])
    except (TypeError, ValueError):
        size = 20
    size = max(1, min(size, 100))
    count = len(items)
    pages = max(1, math.ceil(count / size))
    page = min(page, pages)
    start = (page - 1) * size
    return {
        "count": count,
        "page": page,
        "pages": pages,
        "page_size": size,
        "results": items[start:start + size],
    }


class Handler(BaseHTTPRequestHandler):
    protocol_version = "HTTP/1.1"
    server_version = "ECIMS-Mock/1.0"

    # ---------------------------------------------------------------- 基础
    def log_message(self, fmt, *args):
        print("[mock] " + fmt % args, flush=True)

    def send_json(self, status: int, payload: dict) -> None:
        body = json.dumps(payload, ensure_ascii=False).encode("utf-8")
        self.send_response(status)
        self.send_header("Content-Type", "application/json; charset=utf-8")
        self.send_header("Content-Length", str(len(body)))
        self.end_headers()
        self.wfile.write(body)

    def error(self, status: int, detail: str, code: str = None, **extra) -> None:
        payload = {"detail": detail}
        if code:
            payload["code"] = code
        payload.update(extra)
        self.send_json(status, payload)

    def read_body(self) -> dict:
        length = int(self.headers.get("Content-Length") or 0)
        if length <= 0:
            return {}
        raw = self.rfile.read(length)
        try:
            data = json.loads(raw.decode("utf-8"))
            return data if isinstance(data, dict) else {}
        except (UnicodeDecodeError, json.JSONDecodeError):
            return {}

    def authorized(self) -> bool:
        header = self.headers.get("Authorization") or ""
        parts = header.split(" ", 1)
        if len(parts) != 2:
            return False
        return parts[0].lower() in ("bearer", "token") and parts[1].strip() == TOKEN

    def require_auth(self) -> bool:
        if self.authorized():
            return True
        self.error(401, "未登录或令牌无效，请重新登录。", "unauthorized")
        return False

    # ---------------------------------------------------------------- 路由
    def do_GET(self):
        self.dispatch("GET")

    def do_POST(self):
        self.dispatch("POST")

    def dispatch(self, method: str) -> None:
        parsed = urlparse(self.path)
        path = parsed.path
        query = parse_qs(parsed.query)

        if path == API_PREFIX or path == API_PREFIX + "/":
            if method != "GET":
                return self.method_not_allowed()
            return self.send_json(200, {
                "version": "v1",
                "authentication": {
                    "login": "/api/v1/auth/login/",
                    "logout": "/api/v1/auth/logout/",
                    "me": "/api/v1/auth/me/",
                    "header": "Authorization: Bearer <token>",
                },
                "endpoints": {
                    "categories": "/api/v1/categories/",
                    "components": "/api/v1/components/",
                },
            })

        if path == API_PREFIX + "/auth/login/":
            if method != "POST":
                return self.method_not_allowed()
            return self.login()

        if method == "GET" and path == API_PREFIX + "/categories/":
            if not self.require_auth():
                return
            return self.categories(query)

        if method == "GET" and path == API_PREFIX + "/components/":
            if not self.require_auth():
                return
            return self.components(query)

        if method == "GET" and path == API_PREFIX + "/auth/me/":
            if not self.require_auth():
                return
            return self.send_json(200, {
                "id": 1, "username": "admin", "email": "admin@example.com",
                "is_staff": True, "is_superuser": True,
                "last_login": "2026-12-02T22:00:00",
            })

        if method == "POST" and path == API_PREFIX + "/auth/logout/":
            if not self.require_auth():
                return
            return self.send_json(200, {"detail": "已退出登录。"})

        match = re.match(r"^/api/v1/components/(\d+)/$", path)
        if match:
            if method != "GET":
                return self.method_not_allowed()
            if not self.require_auth():
                return
            component = find_component(int(match.group(1)))
            if component is None:
                return self.error(404, "元件不存在。", "not_found")
            return self.send_json(200, component_payload(component, include_records=True))

        match = re.match(r"^/api/v1/components/uid/([^/]+)/$", path)
        if match:
            if method != "GET":
                return self.method_not_allowed()
            if not self.require_auth():
                return
            raw = match.group(1)
            if not UUID_RE.match(raw):
                return self.error(400, "UID 格式不正确，应为标准 UUID。", "invalid_uid")
            component = next(
                (c for c in COMPONENTS if c["uid"].lower() == raw.lower()), None)
            if component is None:
                return self.error(404, "元件不存在。", "not_found")
            return self.send_json(200, component_payload(component, include_records=True))

        match = re.match(r"^/api/v1/components/(\d+)/stock-records/$", path)
        if match:
            if method != "GET":
                return self.method_not_allowed()
            if not self.require_auth():
                return
            component = find_component(int(match.group(1)))
            if component is None:
                return self.error(404, "元件不存在。", "not_found")
            records = [record_payload(r) for r in component["records"]]
            return self.send_json(200, paginate(records, query))

        match = re.match(r"^/api/v1/components/(\d+)/stock/$", path)
        if match:
            if method != "POST":
                return self.method_not_allowed()
            if not self.require_auth():
                return
            return self.register_stock(int(match.group(1)))

        self.error(404, "接口不存在。", "not_found")

    def method_not_allowed(self) -> None:
        self.send_response(405)
        self.send_header("Allow", "GET, POST")
        body = json.dumps(
            {"detail": "不支持的请求方法。", "code": "method_not_allowed"},
            ensure_ascii=False).encode("utf-8")
        self.send_header("Content-Type", "application/json; charset=utf-8")
        self.send_header("Content-Length", str(len(body)))
        self.end_headers()
        self.wfile.write(body)

    # ---------------------------------------------------------------- 接口
    def login(self) -> None:
        body = self.read_body()
        username = (body.get("username") or "").strip()
        password = body.get("password") or ""
        if not username or not password:
            return self.error(400, "请填写用户名和密码。", "missing_credentials")
        if password != PASSWORD:
            return self.error(401, "用户名或密码错误。", "invalid_credentials")
        self.send_json(200, {
            "token": TOKEN,
            "token_type": "Bearer",
            "expires_at": EXPIRES_AT,
            "user": {
                "id": 1,
                "username": username,
                "email": "admin@example.com",
                "is_staff": True,
                "is_superuser": True,
                "last_login": "2026-12-02T22:00:00",
            },
        })

    def categories(self, query: dict) -> None:
        keyword = (query.get("q", [""])[0] or "").strip()
        results = [dict(c) for c in CATEGORIES if c["is_active"]]
        if keyword:
            results = [c for c in results if keyword in c["name"]]
        self.send_json(200, {"count": len(results), "results": results})

    def components(self, query: dict) -> None:
        items = [c for c in COMPONENTS if c["is_active"]]

        keyword = (query.get("q", [""])[0] or "").strip()
        if keyword:
            items = [c for c in items if matches_keyword(c, keyword)]

        raw_category = (query.get("category", [""])[0] or "").strip()
        if raw_category.isdigit():
            ids = category_subtree_ids(int(raw_category))
            items = [c for c in items if c["category_id"] in ids]

        mount_type = (query.get("mount_type", [""])[0] or "").strip()
        if mount_type in ("SMD", "THT", "OTHER"):
            items = [c for c in items if c["mount_type"] == mount_type]

        if (query.get("low_stock", [""])[0] or "") == "1":
            items = [c for c in items
                     if c["stock_quantity"] <= c["safety_stock"]]

        payloads = [component_payload(c) for c in items]
        self.send_json(200, paginate(payloads, query))

    def register_stock(self, component_id: int) -> None:
        component = find_component(component_id)
        if component is None:
            return self.error(404, "元件不存在。", "not_found")

        body = self.read_body()
        record_type = body.get("record_type")
        if record_type not in RECORD_TYPE_LABELS:
            return self.error(400, "参数校验失败。", "validation_error",
                              errors={"record_type": [
                                  {"message": "类型不正确", "code": "invalid"}]})
        try:
            quantity = int(body.get("quantity"))
        except (TypeError, ValueError):
            return self.error(400, "参数校验失败。", "validation_error",
                              errors={"quantity": [
                                  {"message": "请输入数量", "code": "invalid"}]})
        if quantity == 0:
            return self.error(400, "参数校验失败。", "validation_error",
                              errors={"quantity": [
                                  {"message": "数量不能为 0", "code": "invalid"}]})
        if record_type != "ADJUST" and quantity < 0:
            return self.error(400, "参数校验失败。", "validation_error",
                              errors={"quantity": [
                                  {"message": "入库、出库、退料请填写正数数量",
                                   "code": "invalid"}]})

        unit_price = str(body.get("unit_price") or "0.0000")
        delta = -quantity if record_type == "OUT" else quantity
        new_quantity = component["stock_quantity"] + delta
        if new_quantity < 0:
            return self.error(
                400,
                "库存不足：当前 {} 个，本次变动 {}。".format(
                    component["stock_quantity"], delta),
                "insufficient_stock",
                stock_quantity=component["stock_quantity"],
                delta=delta,
            )

        component["stock_quantity"] = new_quantity
        component["updated_at"] = datetime.now().strftime("%Y-%m-%dT%H:%M:%S")
        next_id = max([r["id"] for c in COMPONENTS for r in c["records"]] + [0]) + 1
        record = {
            "id": next_id,
            "record_type": record_type,
            "quantity": delta,
            "quantity_after": new_quantity,
            "unit_price": unit_price,
            "batch_number": body.get("batch_number") or component["batch_number"],
            "storage_location": body.get("storage_location") or component["storage_location"],
            "remark": body.get("remark") or "",
            "operator": "admin",
            "created_at": component["updated_at"],
        }
        component["records"].insert(0, record)
        self.send_json(201, {
            "detail": "库存变动已登记。",
            "component": component_payload(component),
            "record": record_payload(record),
        })


def main() -> None:
    parser = argparse.ArgumentParser(description="ECIMS v1 API mock server")
    parser.add_argument("--host", default="127.0.0.1")
    parser.add_argument("--port", type=int, default=8008)
    args = parser.parse_args()

    server = ThreadingHTTPServer((args.host, args.port), Handler)
    print("ECIMS mock API: http://{}:{}/api/v1/".format(args.host, args.port))
    print("登录账号：任意用户名 / 密码 {}".format(PASSWORD))
    try:
        server.serve_forever()
    except KeyboardInterrupt:
        pass
    finally:
        server.server_close()


if __name__ == "__main__":
    main()
