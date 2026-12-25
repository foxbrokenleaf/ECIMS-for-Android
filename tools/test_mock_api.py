#!/usr/bin/env python3
"""ECIMS mock API 自测脚本（仅使用 Python 标准库）。

用法::

    python tools/test_mock_api.py

脚本会在随机空闲端口拉起 ``tools/mock_api.py`` 子进程，覆盖 App 使用的
v1 接口（登录、概览/用户、品类、元件与库存、申请单、标签模板/预览/
打印/历史/导出、AI 配置与对话、权限与错误格式），断言通过后关闭子进程并打印汇总。
任何断言失败都会以非 0 退出码结束，并输出服务端日志尾部便于排查。
"""

from __future__ import annotations

import csv
import io
import json
import os
import re
import socket
import subprocess
import sys
import tempfile
import time
import urllib.error
import urllib.request
import uuid
import xml.etree.ElementTree as ET
import zipfile
from urllib.parse import quote, unquote, urlsplit

ROOT = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
MOCK_SCRIPT = os.path.join(ROOT, "tools", "mock_api.py")
TOKEN = "mock-token-1234567890"
XLSX_CONTENT_TYPE = (
    "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet"
)

# 仅复用 mock 的最小 xlsx 生成器来构造 .xlsx 导入用例（不会启动服务）
sys.dont_write_bytecode = True
sys.path.insert(0, os.path.join(ROOT, "tools"))
import mock_api  # noqa: E402


class TestFailure(AssertionError):
    pass


def header(headers: dict, name: str):
    for key, value in headers.items():
        if key.lower() == name.lower():
            return value
    return None


class Tester:
    def __init__(self, port: int):
        self.base = "http://127.0.0.1:{}".format(port)
        self.total = 0
        self.passed = 0
        self.group_name = ""

    def group(self, title: str) -> None:
        self.group_name = title
        print("\n== {} ==".format(title))

    def check(self, name: str, condition: bool, detail: str = "") -> None:
        self.total += 1
        if condition:
            self.passed += 1
            print("  [ok]   {}".format(name))
            return
        print("  [FAIL] {}".format(name))
        if detail:
            print("         {}".format(detail))
        raise TestFailure("{} / {}".format(self.group_name, name))

    def request(self, method: str, path: str, body=None, token: str = TOKEN,
                raw: bool = False, headers: dict = None,
                fields: dict = None, files: dict = None,
                text_body: str = None):
        url = self.base + quote(path, safe="/?=&%+:")
        request_headers = dict(headers or {})
        data = None
        if fields is not None or files is not None:
            data, content_type = build_multipart(fields or {}, files or {})
            request_headers["Content-Type"] = content_type
        elif text_body is not None:
            data = text_body.encode("utf-8")
            request_headers["Content-Type"] = "application/json; charset=utf-8"
        elif body is not None:
            data = json.dumps(body, ensure_ascii=False).encode("utf-8")
            request_headers["Content-Type"] = "application/json; charset=utf-8"
        if token:
            request_headers.setdefault("Authorization", "Bearer " + token)

        request = urllib.request.Request(
            url, data=data, headers=request_headers, method=method)
        try:
            with urllib.request.urlopen(request, timeout=15) as response:
                payload = response.read()
                status = response.status
                response_headers = dict(response.headers)
        except urllib.error.HTTPError as exc:
            payload = exc.read()
            status = exc.code
            response_headers = dict(exc.headers)
        if raw:
            return status, response_headers, payload
        try:
            parsed = json.loads(payload.decode("utf-8"))
        except (UnicodeDecodeError, json.JSONDecodeError):
            parsed = None
        return status, response_headers, parsed

    def login(self, username: str, password: str = "123456") -> dict:
        status, _headers, data = self.request(
            "POST", "/api/v1/auth/login/",
            {"username": username, "password": password}, token=None)
        self.check("POST /auth/login/（{}）返回 200".format(username),
                   status == 200, "HTTP {}: {}".format(status, data))
        self.check("登录响应 token 为固定 mock token",
                   isinstance(data, dict) and data.get("token") == TOKEN,
                   repr(data))
        return data


def build_multipart(fields: dict, files: dict):
    boundary = "----ECIMSTestBoundary" + uuid.uuid4().hex
    chunks = []
    for name, value in fields.items():
        chunks.append((
            "--{}\r\n"
            'Content-Disposition: form-data; name="{}"\r\n\r\n'
        ).format(boundary, name).encode("utf-8"))
        chunks.append(str(value).encode("utf-8"))
        chunks.append(b"\r\n")
    for name, (filename, content_type, content) in files.items():
        chunks.append((
            "--{}\r\n"
            'Content-Disposition: form-data; name="{}"; filename="{}"\r\n'
            "Content-Type: {}\r\n\r\n"
        ).format(boundary, name, filename, content_type).encode("utf-8"))
        chunks.append(content)
        chunks.append(b"\r\n")
    chunks.append("--{}--\r\n".format(boundary).encode("utf-8"))
    return b"".join(chunks), "multipart/form-data; boundary=" + boundary


def build_csv(rows) -> bytes:
    """生成带 UTF-8 BOM 的 CSV，用于覆盖导入的 BOM 处理。"""
    buffer = io.StringIO()
    csv.writer(buffer).writerows(rows)
    return buffer.getvalue().encode("utf-8-sig")


def call(test: Tester, method: str, path: str, body=None, **kwargs):
    return test.request(method, path, body, **kwargs)


def expect_json(test: Tester, name: str, result, status: int = 200) -> dict:
    actual, _headers, data = result
    test.check(name, actual == status and isinstance(data, dict),
               "HTTP {}: {}".format(actual, data))
    return data


def expect_error(test: Tester, name: str, result, status: int, code: str) -> dict:
    actual, _headers, data = result
    test.check(
        name,
        actual == status and isinstance(data, dict) and data.get("code") == code,
        "HTTP {}: {}".format(actual, data),
    )
    return data


def expect_errors(test: Tester, name: str, result, field_name: str = None) -> dict:
    data = expect_error(test, name, result, 400, "validation_error")
    errors = data.get("errors")
    test.check("{}：带字段级 errors".format(name),
               isinstance(errors, dict) and bool(errors),
               repr(data))
    if field_name is not None:
        test.check("{}：errors 含 {} 字段".format(name, field_name),
                   field_name in errors, repr(errors))
    return data


def run(t: Tester) -> None:
    # ---------------------------------------------------------------- 认证
    t.group("认证 / 接口索引 / 通用错误")
    index = expect_json(t, "GET /api/v1/ 接口索引",
                        call(t, "GET", "/api/v1/", token=None))
    t.check("索引 version=v1", index.get("version") == "v1", repr(index))
    endpoints = index.get("endpoints", {})
    t.check("索引覆盖用户/申请/标签入口",
           {"dashboard", "users", "requisition_review", "label_print",
            "label_history", "label_export_components"} <= set(endpoints),
           repr(endpoints))
    t.check("索引覆盖 AI 配置与对话入口",
           {"ai_config", "ai_chat"} <= set(endpoints), repr(endpoints))
    t.check("索引覆盖新增的批量接口",
           {"category_bulk_create", "component_import",
            "component_import_template", "component_bulk_delete"}
           <= set(endpoints),
           repr(endpoints))

    expect_error(t, "无 token 访问受保护接口返回 401",
                 call(t, "GET", "/api/v1/components/", token=None),
                 401, "unauthorized")
    expect_error(t, "非法 token 返回 401",
                 call(t, "GET", "/api/v1/auth/me/", token="bad-token"),
                 401, "unauthorized")
    expect_error(t, "登录缺少用户名密码返回 400",
                 call(t, "POST", "/api/v1/auth/login/", {}, token=None),
                 400, "missing_credentials")
    expect_error(t, "登录密码错误返回 401",
                 call(t, "POST", "/api/v1/auth/login/",
                      {"username": "admin", "password": "bad"}, token=None),
                 401, "invalid_credentials")
    expect_error(t, "请求体不是合法 JSON 返回 invalid_json",
                 call(t, "POST", "/api/v1/auth/login/", token=None,
                      text_body="{not-a-json-body"),
                 400, "invalid_json")

    admin_login = t.login("admin")
    t.check("admin 登录返回超级用户",
           admin_login["user"]["is_superuser"] is True
           and admin_login["user"]["is_staff"] is True,
           repr(admin_login["user"]))
    t.check("登录 user payload 含 is_active/date_joined/last_login",
           {"is_active", "date_joined", "last_login"}
           <= set(admin_login["user"]))

    me = expect_json(t, "GET /auth/me/", call(t, "GET", "/api/v1/auth/me/"))
    t.check("me 返回 admin", me.get("username") == "admin", repr(me))

    status, _headers, data = call(
        t, "GET", "/api/v1/auth/me/", token=None,
        headers={"Authorization": "Token " + TOKEN})
    t.check("Authorization: Token 前缀同样可用",
           status == 200 and data.get("username") == "admin",
           "HTTP {}: {}".format(status, data))

    logout = expect_json(t, "POST /auth/logout/",
                         call(t, "POST", "/api/v1/auth/logout/", {}))
    t.check("logout 返回 detail", "detail" in logout, repr(logout))

    # ---------------------------------------------------------------- 概览 / 用户
    t.group("概览 / 用户")
    t.login("mobile")
    dashboard = expect_json(t, "普通用户 GET /dashboard/",
                            call(t, "GET", "/api/v1/dashboard/"))
    t.check("dashboard user_count >= 3",
           dashboard.get("user_count", 0) >= 3, repr(dashboard))
    t.check("普通用户 managed_users 为空数组",
           dashboard.get("managed_users") == [], repr(dashboard))
    expect_error(t, "普通用户 GET /users/ 返回 403",
                 call(t, "GET", "/api/v1/users/"), 403, "forbidden")
    expect_error(t, "普通用户 POST /users/ 返回 403",
                 call(t, "POST", "/api/v1/users/",
                      {"username": "x", "password": "password123"}),
                 403, "forbidden")
    expect_error(t, "普通用户 POST /users/superuser/ 返回 403",
                 call(t, "POST", "/api/v1/users/superuser/",
                      {"username": "x", "password": "password123"}),
                 403, "forbidden")

    t.login("admin")
    dashboard = expect_json(t, "超级用户 GET /dashboard/",
                            call(t, "GET", "/api/v1/dashboard/"))
    managed = dashboard.get("managed_users")
    t.check("超级用户 managed_users 非空且不超过 10 个",
           isinstance(managed, list) and 1 <= len(managed) <= 10, repr(managed))
    t.check("managed_users 是完整 user payload",
           bool(managed) and {"id", "username", "is_staff", "is_superuser",
                              "is_active", "date_joined", "last_login"}
           <= set(managed[0]), repr(managed[0] if managed else None))

    users = expect_json(t, "GET /users/ 分页",
                        call(t, "GET", "/api/v1/users/?page=1&page_size=2"))
    t.check("用户列表分页字段完整",
           {"count", "page", "pages", "page_size", "results"} <= set(users),
           repr(users.keys()))
    t.check("用户列表 page_size=2 生效",
           users["page_size"] == 2 and len(users["results"]) == 2,
           repr(users))
    t.check("用户总数包含内置账号", users["count"] >= 3, repr(users["count"]))

    created_user = expect_json(
        t, "POST /users/ 创建普通用户",
        call(t, "POST", "/api/v1/users/", {
            "username": "api-user",
            "password": "api-pass-123",
            "email": "api-user@example.com",
        }), 201)
    t.check("新用户为普通用户",
           created_user["is_superuser"] is False
           and created_user["is_staff"] is False
           and created_user["is_active"] is True,
           repr(created_user))

    expect_errors(t, "重复用户名返回 validation_error",
                  call(t, "POST", "/api/v1/users/", {
                      "username": "api-user", "password": "api-pass-123"}),
                  "username")
    expect_errors(t, "两次密码不一致返回字段错误",
                  call(t, "POST", "/api/v1/users/", {
                      "username": "api-bad-pass", "password1": "api-pass-123",
                      "password2": "api-pass-456"}), "password2")
    expect_errors(t, "密码过短返回字段错误",
                  call(t, "POST", "/api/v1/users/", {
                      "username": "api-short-pass", "password": "123"}), "password1")
    expect_errors(t, "邮箱格式错误返回字段错误",
                  call(t, "POST", "/api/v1/users/", {
                      "username": "api-bad-email", "password": "api-pass-123",
                      "email": "not-an-email"}), "email")

    created_superuser = expect_json(
        t, "POST /users/superuser/ 创建超级用户",
        call(t, "POST", "/api/v1/users/superuser/", {
            "username": "api-root", "password": "api-pass-123",
        }), 201)
    t.check("新超级用户权限正确",
           created_superuser["is_superuser"] is True
           and created_superuser["is_staff"] is True,
           repr(created_superuser))

    # 新建用户可以用自己设置的密码登录（123456 依然万能可用）
    t.login("api-user", "api-pass-123")
    me = expect_json(t, "新建普通用户登录后 GET /auth/me/",
                     call(t, "GET", "/api/v1/auth/me/"))
    t.check("新建普通用户 me 身份正确", me.get("username") == "api-user")
    t.login("admin")

    # ---------------------------------------------------------------- 品类
    t.group("品类")
    t.login("mobile")
    expect_error(t, "普通用户 POST /categories/create/ 返回 403",
                 call(t, "POST", "/api/v1/categories/create/", {
                     "name": "无权限品类"}), 403, "forbidden")
    expect_error(t, "普通用户 POST /categories/bulk-create/ 返回 403",
                 call(t, "POST", "/api/v1/categories/bulk-create/", {
                     "names": ["无权限子品类"]}), 403, "forbidden")
    t.login("admin")

    categories = expect_json(t, "GET /categories/",
                             call(t, "GET", "/api/v1/categories/"))
    t.check("原有 4 个品类保持不变", categories.get("count") == 4,
           repr(categories.get("count")))
    t.check("品类 payload 字段完整",
           {"id", "name", "code", "parent_id", "full_path", "is_active"}
           <= set(categories["results"][0]), repr(categories["results"][0]))
    t.check("种子品类编码均为 CAT-<32 位大写 HEX>",
           all(re.match(r"^CAT-[0-9A-F]{32}$", item["code"])
               for item in categories["results"]),
           repr([item["code"] for item in categories["results"]]))

    category = expect_json(
        t, "POST /categories/create/（不再传 code）",
        call(t, "POST", "/api/v1/categories/create/", {
            "name": "测试品类", "parent": 1,
            "description": "自测创建的品类",
        }), 201)
    category_id = category["id"]
    category_code = category["code"]
    t.check("新品类 parent/full_path 正确",
           category["parent_id"] == 1
           and category["full_path"] == "电阻/测试品类",
           repr(category))
    t.check("新品类编码由系统生成",
           bool(re.match(r"^CAT-[0-9A-F]{32}$", category_code)),
           repr(category_code))
    with_code = expect_json(
        t, "POST /categories/create/（客户端 code 被忽略）",
        call(t, "POST", "/api/v1/categories/create/", {
            "name": "测试品类（带 code）", "code": "CLIENT-CODE",
            "parent": 1}), 201)
    t.check("客户端传入的 code 被忽略",
           with_code["code"] != "CLIENT-CODE"
           and bool(re.match(r"^CAT-[0-9A-F]{32}$", with_code["code"])),
           repr(with_code["code"]))

    expect_error(t, "同上级下品类重名返回 duplicate_category",
                 call(t, "POST", "/api/v1/categories/create/", {
                     "name": "测试品类", "parent": 1}), 400,
                 "duplicate_category")
    expect_error(t, "品类上级不存在返回 invalid_parent",
                 call(t, "POST", "/api/v1/categories/create/", {
                     "name": "非法上级品类", "parent": 9999}), 400,
                 "invalid_parent")
    expect_error(t, "品类名称为空返回 validation_error",
                 call(t, "POST", "/api/v1/categories/create/", {}),
                 400, "validation_error")

    toplevel = expect_json(
        t, "POST /categories/create/（parent 不传 = 顶级）",
        call(t, "POST", "/api/v1/categories/create/", {
            "name": "顶级测试品类"}), 201)
    t.check("不传 parent 创建为顶级品类",
           toplevel["parent_id"] is None, repr(toplevel))

    category = expect_json(
        t, "PATCH /categories/{id}/edit/ 部分字段",
        call(t, "PATCH",
             "/api/v1/categories/{}/edit/".format(category_id),
             {"name": "测试品类（新）"}))
    t.check("品类改名后 full_path 同步更新",
           category["name"] == "测试品类（新）"
           and category["full_path"] == "电阻/测试品类（新）",
           repr(category))

    category = expect_json(
        t, "PATCH /categories/{id}/edit/ 传入 code 被忽略",
        call(t, "PATCH",
             "/api/v1/categories/{}/edit/".format(category_id),
             {"code": "MANUAL-CODE"}))
    t.check("品类编辑忽略 code",
           category["code"] == category_code, repr(category["code"]))

    child = expect_json(
        t, "POST /categories/create/ 创建子品类",
        call(t, "POST", "/api/v1/categories/create/", {
            "name": "测试子品类", "parent": category_id}), 201)
    child_id = child["id"]
    t.check("子品类 full_path 正确",
           child["full_path"] == "电阻/测试品类（新）/测试子品类",
           repr(child))
    t.check("子品类编码同样由系统生成",
           bool(re.match(r"^CAT-[0-9A-F]{32}$", child["code"])),
           repr(child["code"]))

    expect_error(t, "把下级设为上级返回 invalid_parent",
                 call(t, "PATCH",
                      "/api/v1/categories/{}/edit/".format(category_id),
                      {"parent": child_id}), 400, "invalid_parent")

    category = expect_json(
        t, "PATCH /categories/{id}/edit/ 修改上级",
        call(t, "PATCH", "/api/v1/categories/{}/edit/".format(category_id),
             {"parent": 3}))
    t.check("修改上级后 full_path 正确",
           category["parent_id"] == 3
           and category["full_path"] == "电容/测试品类（新）",
           repr(category))

    detail = expect_json(
        t, "GET /categories/{id}/ 返回子类与元件",
        call(t, "GET", "/api/v1/categories/{}/".format(category_id)))
    t.check("品类详情的 children 含子品类",
           any(item["id"] == child_id for item in detail.get("children", [])),
           repr(detail.get("children")))
    t.check("品类详情返回 components 数组",
           isinstance(detail.get("components"), list), repr(detail.keys()))

    seed_detail = expect_json(
        t, "GET /categories/2/ 返回完整 component_payload",
        call(t, "GET", "/api/v1/categories/2/"))
    seed_component = next(
        (item for item in seed_detail.get("components", [])
         if item.get("id") == 12), None)
    t.check("品类详情中的元件含完整字段",
           seed_component is not None
           and {"id", "uid", "name", "category", "stock_quantity",
                "is_low_stock", "created_by", "reference_price"}
           <= set(seed_component),
           repr(seed_component))

    deleted = expect_json(
        t, "POST /categories/{id}/delete/ 软删除",
        call(t, "POST", "/api/v1/categories/{}/delete/".format(category_id)))
    t.check("停用品类返回 {detail, category} 且 is_active=false",
           "detail" in deleted and deleted["category"]["is_active"] is False,
           repr(deleted))
    listing = expect_json(t, "停用后 GET /categories/ 不含该品类",
                          call(t, "GET", "/api/v1/categories/"))
    t.check("停用品类从启用列表消失",
           all(item["id"] != category_id for item in listing["results"]),
           repr([item["id"] for item in listing["results"]]))
    detail = expect_json(
        t, "停用品类详情仍可访问",
        call(t, "GET", "/api/v1/categories/{}/".format(category_id)))
    t.check("停用品类详情 is_active=false",
           detail["is_active"] is False, repr(detail))
    deleted_child = expect_json(
        t, "DELETE /categories/{id}/delete/ 支持 DELETE 方法",
        call(t, "DELETE", "/api/v1/categories/{}/delete/".format(child_id)))
    t.check("DELETE 停用子品类成功",
           deleted_child["category"]["is_active"] is False,
           repr(deleted_child))

    bulk = expect_json(
        t, "POST /categories/bulk-create/（names 数组）",
        call(t, "POST", "/api/v1/categories/bulk-create/", {
            "parent": 1, "names": ["批量0603", "批量0805", "批量0603"]}))
    t.check("批量新增返回 total/created/skipped/errors",
           bulk.get("total") == 2 and len(bulk.get("created", [])) == 2
           and bulk.get("skipped") == [] and bulk.get("errors") == [],
           repr(bulk))
    t.check("批量新增品类 parent 与 code 正确",
           all(item["parent_id"] == 1
               and re.match(r"^CAT-[0-9A-F]{32}$", item["code"])
               for item in bulk["created"]), repr(bulk["created"]))
    bulk_again = expect_json(
        t, "POST /categories/bulk-create/ 同名跳过",
        call(t, "POST", "/api/v1/categories/bulk-create/", {
            "parent": 1, "names": ["批量0805", "批量1206"]}))
    t.check("同名子品类进入 skipped",
           bulk_again.get("total") == 2
           and [item["name"] for item in bulk_again.get("created", [])]
           == ["批量1206"]
           and bulk_again.get("skipped") == ["批量0805"],
           repr(bulk_again))

    bulk_top = expect_json(
        t, "POST /categories/bulk-create/（name_list 换行字符串）",
        call(t, "POST", "/api/v1/categories/bulk-create/", {
            "name_list": "顶级批量A\n顶级批量B\n顶级批量A"}))
    t.check("name_list 换行字符串可用且 parent 为空=顶级",
           bulk_top.get("total") == 2
           and len(bulk_top.get("created", [])) == 2
           and all(item["parent_id"] is None
                   for item in bulk_top.get("created", [])),
           repr(bulk_top))

    bulk_mixed = expect_json(
        t, "POST /categories/bulk-create/ 超长名称记入 errors",
        call(t, "POST", "/api/v1/categories/bulk-create/", {
            "parent": 3, "names": ["批量有效", "x" * 101]}))
    t.check("超过 100 字符的名称进入 errors",
           bulk_mixed.get("total") == 2
           and len(bulk_mixed.get("created", [])) == 1
           and len(bulk_mixed.get("errors", [])) == 1
           and bulk_mixed["errors"][0]["name"] == "x" * 101,
           repr(bulk_mixed))

    expect_error(t, "批量新增未提供名称返回 no_names",
                 call(t, "POST", "/api/v1/categories/bulk-create/", {
                     "names": []}), 400, "no_names")
    expect_error(t, "批量新增 over 200 个返回 too_many",
                 call(t, "POST", "/api/v1/categories/bulk-create/", {
                     "names": ["批量{}".format(i) for i in range(201)]}),
                 400, "too_many")
    expect_error(t, "批量新增上级不存在返回 invalid_parent",
                 call(t, "POST", "/api/v1/categories/bulk-create/", {
                     "parent": 9999, "names": ["子品类"]}),
                 400, "invalid_parent")

    # ---------------------------------------------------------------- 元件
    t.group("元件与库存")
    t.login("mobile")
    expect_error(t, "普通用户 POST /components/create/ 返回 403",
                 call(t, "POST", "/api/v1/components/create/", {
                     "name": "无权限元件", "model_number": "NO-AUTH",
                     "category": 2}), 403, "forbidden")
    t.login("admin")

    listing = expect_json(t, "GET /components/ 保留原有 3 个元件",
                          call(t, "GET", "/api/v1/components/"))
    t.check("原有 3 个元件仍在", listing.get("count") == 3,
           repr(listing.get("count")))
    t.check("元件列表顺序与原数据一致",
           [item["id"] for item in listing["results"]] == [12, 13, 14],
           repr([item["id"] for item in listing["results"]]))

    found = expect_json(t, "GET /components/?q=RC0603",
                        call(t, "GET", "/api/v1/components/?q=RC0603"))
    t.check("关键词搜索命中 12 号元件",
           found["count"] == 1 and found["results"][0]["id"] == 12,
           repr(found))
    by_category = expect_json(
        t, "GET /components/?category=1（含子孙品类）",
        call(t, "GET", "/api/v1/components/?category=1"))
    t.check("品类树筛选包含贴片电阻",
           any(item["id"] == 12 for item in by_category["results"]),
           repr([item["id"] for item in by_category["results"]]))
    by_mount = expect_json(t, "GET /components/?mount_type=THT",
                           call(t, "GET", "/api/v1/components/?mount_type=THT"))
    t.check("安装方式筛选包含 13 号元件",
           any(item["id"] == 13 for item in by_mount["results"]),
           repr([item["id"] for item in by_mount["results"]]))
    low_stock = expect_json(t, "GET /components/?low_stock=1",
                            call(t, "GET", "/api/v1/components/?low_stock=1"))
    t.check("低库存筛选只返回 13 号元件",
           [item["id"] for item in low_stock["results"]] == [13],
           repr([item["id"] for item in low_stock["results"]]))
    has_stock = expect_json(t, "GET /components/?has_stock=1",
                            call(t, "GET", "/api/v1/components/?has_stock=1"))
    t.check("has_stock=1 返回全部有库存元件",
           has_stock["count"] == 3, repr(has_stock["count"]))

    component = expect_json(
        t, "POST /components/create/（JSON，含初始入库）",
        call(t, "POST", "/api/v1/components/create/", {
            "name": "贴片电阻 4.7kΩ（测试）",
            "model_number": "RC0805-TEST-4K7",
            "category": 2,
            "manufacturer": "ECIMS-Test",
            "description": "自测创建",
            "package": "0805",
            "mount_type": "SMD",
            "value": "4.7kΩ",
            "tolerance": "1%",
            "voltage_rating": "50V",
            "power_rating": "0.1W",
            "extra_specs": {"温度系数": "±50ppm"},
            "safety_stock": 10,
            "unit": "个",
            "storage_location": "T柜-1层",
            "batch_number": "BTEST",
            "reference_price": "0.0200",
            "supplier": "自测供应商",
            "is_active": True,
            "initial_stock": 25,
        }), 201)
    component_id = component["id"]
    t.check("新增元件库存=初始入库数量",
           component["stock_quantity"] == 25, repr(component))
    t.check("新增元件自动生成合法 UID",
           isinstance(component["uid"], str) and len(component["uid"]) == 36,
           repr(component.get("uid")))
    t.check("新增元件返回 created_by / category",
           component["created_by"] == "admin"
           and component["category"]["id"] == 2, repr(component))
    records = component.get("stock_records") or []
    t.check("initial_stock 生成入库流水",
           bool(records) and records[0]["record_type"] == "IN"
           and records[0]["quantity"] == 25
           and records[0]["quantity_after"] == 25
           and records[0]["remark"] == "新增元件初始入库",
           repr(records[:1]))

    detail = expect_json(t, "GET /components/{id}/ 详情含流水",
                         call(t, "GET", "/api/v1/components/{}/".format(
                             component_id)))
    t.check("元件详情返回 stock_records",
           len(detail.get("stock_records") or []) >= 1, repr(detail.keys()))
    by_uid = expect_json(t, "GET /components/uid/{uid}/ 扫码查询",
                         call(t, "GET", "/api/v1/components/uid/{}/".format(
                             component["uid"])))
    t.check("扫码查询命中同一元件", by_uid["id"] == component_id)

    expect_errors(t, "缺失型号新增元件返回 validation_error",
                  call(t, "POST", "/api/v1/components/create/", {
                      "name": "缺少型号", "category": 2}),
                  "model_number")
    expect_errors(t, "型号+制造商重复返回 __all__ 错误",
                  call(t, "POST", "/api/v1/components/create/", {
                      "name": "重复型号", "model_number": "RC0603-10K",
                      "manufacturer": "Yageo", "category": 2}),
                  "__all__")

    datasheet_bytes = b"%PDF-1.4 mock datasheet for ECIMS self-test\n"
    image_bytes = b"\x89PNG\r\n\x1a\nECIMS mock image"
    upload = expect_json(
        t, "POST /components/create/（multipart + 附件）",
        call(t, "POST", "/api/v1/components/create/",
             fields={
                 "name": "电解电容 47µF（附件）",
                 "model_number": "CAP-47UF-TEST",
                 "category": "4",
                 "manufacturer": "ECIMS-Test",
                 "mount_type": "THT",
                 "safety_stock": "5",
                 "unit": "个",
                 "reference_price": "0.3000",
                 "extra_specs": '{"ESR": "1.2Ω"}',
                 "is_active": "true",
                 "initial_stock": "7",
             },
             files={
                 "datasheet": ("cap-47uf.txt", "application/pdf",
                               datasheet_bytes),
                 "image": ("cap.png", "image/png", image_bytes),
             }), 201)
    upload_id = upload["id"]
    t.check("multipart 表单字段生效",
           upload["stock_quantity"] == 7 and upload["category"]["id"] == 4
           and upload["extra_specs"].get("ESR") == "1.2Ω",
           repr(upload))
    t.check("multipart 附件返回绝对地址",
           isinstance(upload.get("datasheet_url"), str)
           and upload["datasheet_url"].startswith("http://")
           and isinstance(upload.get("image_url"), str),
           repr({k: upload.get(k) for k in ("datasheet_url", "image_url")}))

    media_path = urlsplit(upload["datasheet_url"]).path
    status, media_headers, media_body = call(t, "GET", media_path, token=None,
                                             raw=True)
    t.check("上传的数据手册可回读",
           status == 200 and media_body == datasheet_bytes
           and header(media_headers, "Content-Type") == "application/pdf",
           "HTTP {}: {} bytes".format(status, len(media_body or b"")))

    edited = expect_json(
        t, "PATCH /components/{id}/edit/ 部分字段",
        call(t, "PATCH", "/api/v1/components/{}/edit/".format(component_id), {
            "value": "4.7kΩ 1%",
            "safety_stock": 30,
            "uid": "00000000-0000-4000-8000-000000000000",
            "stock_quantity": 999,
        }))
    t.check("编辑只更新提交字段",
           edited["value"] == "4.7kΩ 1%" and edited["safety_stock"] == 30,
           repr(edited))
    t.check("编辑忽略 uid 与 stock_quantity",
           edited["uid"] == component["uid"]
           and edited["stock_quantity"] == 25, repr(edited))
    edited = expect_json(
        t, "POST /components/{id}/edit/ 也支持 POST",
        call(t, "POST", "/api/v1/components/{}/edit/".format(component_id),
             {"supplier": "新供应商"}))
    t.check("POST 编辑生效", edited["supplier"] == "新供应商", repr(edited))
    edited = expect_json(
        t, "PUT /components/{id}/edit/ 也支持 PUT",
        call(t, "PUT", "/api/v1/components/{}/edit/".format(component_id),
             {"name": "贴片电阻 4.7kΩ（改名）"}))
    t.check("PUT 编辑生效",
           edited["name"] == "贴片电阻 4.7kΩ（改名）", repr(edited))

    stock = expect_json(
        t, "POST /components/{id}/stock/ 登记出库",
        call(t, "POST", "/api/v1/components/{}/stock/".format(component_id), {
            "record_type": "OUT", "quantity": 5,
            "remark": "自测出库",
        }), 201)
    t.check("出库流水为负数且库存同步",
           stock["record"]["quantity"] == -5
           and stock["record"]["quantity_after"] == 20
           and stock["component"]["stock_quantity"] == 20, repr(stock))

    insufficient = expect_error(
        t, "库存不足返回 400 insufficient_stock",
        call(t, "POST", "/api/v1/components/{}/stock/".format(component_id), {
            "record_type": "OUT", "quantity": 99999}), 400, "insufficient_stock")
    t.check("库存不足响应带 stock_quantity/delta",
           insufficient.get("stock_quantity") == 20
           and insufficient.get("delta") == -99999, repr(insufficient))

    status, headers, _data = call(
        t, "PUT", "/api/v1/components/{}/stock/".format(component_id), {})
    t.check("库存接口 405 且带 Allow 头",
           status == 405 and header(headers, "Allow") == "POST",
           "HTTP {} Allow={}".format(status, header(headers, "Allow")))

    zero = expect_json(
        t, "POST /components/create/ 创建零库存元件",
        call(t, "POST", "/api/v1/components/create/", {
            "name": "零库存测试元件", "model_number": "ZERO-STOCK-TEST",
            "category": 2, "mount_type": "SMD", "initial_stock": 0}), 201)
    zero_id = zero["id"]
    t.check("零库存元件库存为 0", zero["stock_quantity"] == 0, repr(zero))
    has_stock = expect_json(
        t, "GET /components/?q=ZERO-STOCK-TEST&has_stock=1",
        call(t, "GET", "/api/v1/components/?q=ZERO-STOCK-TEST&has_stock=1"))
    t.check("has_stock=1 过滤掉零库存元件",
           has_stock["count"] == 0, repr(has_stock))
    all_zero = expect_json(t, "GET /components/?q=ZERO-STOCK-TEST 可查到",
                           call(t, "GET",
                                "/api/v1/components/?q=ZERO-STOCK-TEST"))
    t.check("不带 has_stock 时可查到零库存元件",
           all_zero["count"] == 1, repr(all_zero))
    deleted = expect_json(
        t, "POST /components/{id}/delete/ 硬删除",
        call(t, "POST", "/api/v1/components/{}/delete/".format(zero_id)))
    t.check("硬删除返回 {detail,id,model_number}",
           set(deleted) == {"detail", "id", "model_number"}
           and deleted["detail"] == "元件已从数据库删除。"
           and deleted["id"] == zero_id
           and deleted["model_number"] == "ZERO-STOCK-TEST",
           repr(deleted))
    expect_error(t, "硬删除后 GET /components/{id}/ 返回 404",
                 call(t, "GET", "/api/v1/components/{}/".format(zero_id)),
                 404, "not_found")
    listing = expect_json(t, "硬删除后列表不含该元件",
                          call(t, "GET",
                               "/api/v1/components/?q=ZERO-STOCK-TEST"))
    t.check("删除元件从列表消失", listing["count"] == 0, repr(listing))

    protected_delete = expect_error(
        t, "删除被申请单引用的元件返回 409 protected",
        call(t, "POST", "/api/v1/components/12/delete/"), 409, "protected")
    t.check("protected detail 与文档一致",
           protected_delete.get("detail")
           == "元件「RC0603-10K」已被申请单引用，无法删除。",
           repr(protected_delete))
    still_there = expect_json(
        t, "受保护元件仍可访问",
        call(t, "GET", "/api/v1/components/12/"))
    t.check("409 后元件未被删除", still_there["id"] == 12, repr(still_there))

    bulk_a = expect_json(
        t, "创建批量删除测试元件 A",
        call(t, "POST", "/api/v1/components/create/", {
            "name": "批量删除A", "model_number": "BULK-DEL-A",
            "category": 2, "manufacturer": "BulkMfr",
            "initial_stock": 6}), 201)
    bulk_b = expect_json(
        t, "创建批量删除测试元件 B",
        call(t, "POST", "/api/v1/components/create/", {
            "name": "批量删除B", "model_number": "BULK-DEL-B",
            "category": 2, "manufacturer": "BulkMfr"}), 201)
    bulk_deleted = expect_json(
        t, "POST /components/bulk-delete/（ids 含受保护元件）",
        call(t, "POST", "/api/v1/components/bulk-delete/", {
            "ids": [bulk_a["id"], bulk_b["id"], 12, bulk_a["id"]]}))
    t.check("批量删除统计 deleted/protected/requested 正确",
           bulk_deleted.get("deleted") == 2
           and bulk_deleted.get("requested") == 4
           and [item["id"] for item in bulk_deleted.get("protected", [])]
           == [12]
           and bulk_deleted.get("detail") == "已删除 2 个元件。",
           repr(bulk_deleted))
    expect_error(t, "批量删除后元件 A 返回 404",
                 call(t, "GET", "/api/v1/components/{}/".format(
                     bulk_a["id"])), 404, "not_found")
    expect_json(t, "受保护元件 12 未被批量删除",
                call(t, "GET", "/api/v1/components/12/"))

    expect_error(t, "批量删除未提供 ID 返回 no_ids",
                 call(t, "POST", "/api/v1/components/bulk-delete/", {}),
                 400, "no_ids")
    expect_error(t, "批量删除空数组返回 no_ids",
                 call(t, "POST", "/api/v1/components/bulk-delete/", {
                     "component_ids": []}), 400, "no_ids")

    bulk_single = expect_json(
        t, "创建批量删除测试元件 C",
        call(t, "POST", "/api/v1/components/create/", {
            "name": "批量删除C", "model_number": "BULK-DEL-C",
            "category": 2, "manufacturer": "BulkMfr"}), 201)
    bulk_single_result = expect_json(
        t, "DELETE /components/bulk-delete/（单个数字）",
        call(t, "DELETE", "/api/v1/components/bulk-delete/", {
            "ids": bulk_single["id"]}))
    t.check("DELETE 方法 + 单个数字删除成功",
           bulk_single_result.get("deleted") == 1
           and bulk_single_result.get("requested") == 1,
           repr(bulk_single_result))

    bulk_alias = expect_json(
        t, "创建批量删除测试元件 D",
        call(t, "POST", "/api/v1/components/create/", {
            "name": "批量删除D", "model_number": "BULK-DEL-D",
            "category": 2, "manufacturer": "BulkMfr"}), 201)
    bulk_alias_result = expect_json(
        t, "POST /components/bulk-delete/（component_ids 别名）",
        call(t, "POST", "/api/v1/components/bulk-delete/", {
            "component_ids": [bulk_alias["id"]]}))
    t.check("component_ids 别名可用",
           bulk_alias_result.get("deleted") == 1,
           repr(bulk_alias_result))

    expect_error(t, "不存在的元件返回 404",
                 call(t, "GET", "/api/v1/components/999999/"),
                 404, "not_found")
    expect_error(t, "非法 UID 返回 400 invalid_uid",
                 call(t, "GET", "/api/v1/components/uid/not-a-uuid/"),
                 400, "invalid_uid")

    # ---------------------------------------------------------------- 导入
    t.group("元件批量导入 / 导入模板")
    headers = mock_api.IMPORT_HEADERS

    def make_row(**values):
        # kwargs 不能带 "/"，这里把「型号料号」还原成表头「型号/料号」
        if "型号料号" in values:
            values["型号/料号"] = values.pop("型号料号")
        return [values.get(header, "") for header in headers]

    t.login("mobile")
    expect_error(t, "普通用户 POST /components/import/ 返回 403",
                 call(t, "POST", "/api/v1/components/import/",
                      fields={"note": "无权限"}),
                 403, "forbidden")
    expect_error(t, "普通用户 GET /components/import/template/ 返回 403",
                 call(t, "GET", "/api/v1/components/import/template/"),
                 403, "forbidden")
    t.login("admin")

    expect_error(t, "批量导入未上传文件返回 missing_file",
                 call(t, "POST", "/api/v1/components/import/",
                      fields={"note": "没有文件"}),
                 400, "missing_file")
    expect_error(t, "批量导入不支持的扩展名返回 invalid_file",
                 call(t, "POST", "/api/v1/components/import/",
                      files={"file": ("bad.txt", "text/plain", b"a,b\n1,2")}),
                 400, "invalid_file")
    expect_error(t, "批量导入缺少必需表头返回 invalid_file",
                 call(t, "POST", "/api/v1/components/import/",
                      files={"file": (
                          "bad.csv", "text/csv",
                          build_csv([["foo", "bar"], ["1", "2"]]))}),
                 400, "invalid_file")
    expect_error(t, "批量导入没有数据行返回 invalid_file",
                 call(t, "POST", "/api/v1/components/import/",
                      files={"file": (
                          "empty.csv", "text/csv", build_csv([headers]))}),
                 400, "invalid_file")
    many_rows = [headers] + [
        make_row(元件名称="超限{}".format(i), 型号料号="IMP-LIMIT-{}".format(i),
                 品类="电阻")
        for i in range(1001)
    ]
    expect_error(t, "批量导入超过 1000 行返回 invalid_file",
                 call(t, "POST", "/api/v1/components/import/",
                      files={"file": (
                          "many.csv", "text/csv", build_csv(many_rows))}),
                 400, "invalid_file")

    seed_uid = call(t, "GET", "/api/v1/components/12/")[2]["uid"]
    cat4_code = next(item["code"] for item in categories["results"]
                     if item["id"] == 4)
    csv_rows = [
        headers,
        make_row(
            元件名称="导入电阻A", 型号料号="IMP-RES-001",
            品类="电阻/贴片电阻", 制造商="ImportMfr", 单位="个",
            安全库存=5, 初始库存=12, 参考单价="0.0200",
            扩展参数='{"温度系数": "±50ppm"}'),
        make_row(
            元件名称="重复型号", 型号料号="IMP-RES-001",
            品类="电阻/贴片电阻", 制造商="ImportMfr"),
        make_row(
            元件名称="UID重复", 型号料号="IMP-UID-DUP",
            品类="电阻", UID=seed_uid),
        make_row(
            元件名称="品类不存在", 型号料号="IMP-BAD-CAT",
            品类="不存在的品类"),
        make_row(型号料号="IMP-NO-NAME", 品类="电阻"),
        make_row(
            元件名称="导入电容B", 型号料号="IMP-CAP-002",
            品类编码=cat4_code),
    ]
    imported = expect_json(
        t, "POST /components/import/（multipart CSV + BOM）",
        call(t, "POST", "/api/v1/components/import/",
             files={"file": (
                 "components.csv", "text/csv", build_csv(csv_rows))}),
        200)
    t.check("CSV 导入返回 total/created/failed/errors",
           imported.get("total") == 6
           and imported.get("created") == 2
           and imported.get("failed") == 4
           and len(imported.get("errors", [])) == 4
           and imported.get("errors_truncated") is False,
           repr(imported))
    t.check("导入失败行号从 2 开始且按行独立",
           [item["row"] for item in imported["errors"]] == [3, 4, 5, 6],
           repr(imported["errors"]))
    dup_error = imported["errors"][0]
    t.check("型号+制造商重复记入 errors",
           dup_error["model_number"] == "IMP-RES-001"
           and "已存在" in dup_error["message"], repr(dup_error))
    t.check("UID 重复返回字段级错误",
           "唯一标识符ID" in imported["errors"][1]["message"],
           repr(imported["errors"][1]))
    t.check("品类不存在返回文档示例提示",
           imported["errors"][2]["message"]
           == "品类「不存在的品类」不存在（若名称不唯一，请填写完整路径）",
           repr(imported["errors"][2]))
    t.check("缺少名称返回字段级错误",
           "元件名称" in imported["errors"][3]["message"],
           repr(imported["errors"][3]))

    imported_a = expect_json(
        t, "GET /components/?q=IMP-RES-001 查导入结果",
        call(t, "GET", "/api/v1/components/?q=IMP-RES-001"))
    row_a = next((item for item in imported_a["results"]
                  if item["model_number"] == "IMP-RES-001"), None)
    t.check("导入行字段与初始库存正确",
           imported_a["count"] == 1 and row_a is not None
           and row_a["stock_quantity"] == 12
           and row_a["category"]["id"] == 2
           and row_a["manufacturer"] == "ImportMfr"
           and row_a["extra_specs"].get("温度系数") == "±50ppm",
           repr(row_a))
    imported_a_detail = expect_json(
        t, "导入元件生成入库流水",
        call(t, "GET", "/api/v1/components/{}/".format(row_a["id"])))
    record_in = (imported_a_detail.get("stock_records") or [None])[0]
    t.check("初始库存 > 0 生成 IN 流水",
           record_in is not None and record_in["record_type"] == "IN"
           and record_in["quantity"] == 12
           and record_in["quantity_after"] == 12
           and record_in["remark"] == "新增元件初始入库",
           repr(record_in))

    imported_b = expect_json(
        t, "GET /components/?q=IMP-CAP-002 按品类编码导入",
        call(t, "GET", "/api/v1/components/?q=IMP-CAP-002"))
    t.check("品类编码列可解析且库存为 0",
           imported_b["count"] == 1
           and imported_b["results"][0]["category"]["id"] == 4
           and imported_b["results"][0]["stock_quantity"] == 0,
           repr(imported_b["results"][:1]))

    bad_rows = [headers] + [
        make_row(
            元件名称="错误行{}".format(i),
            型号料号="IMP-BAD-{}".format(i), 品类="不存在的品类")
        for i in range(51)
    ]
    truncated = expect_json(
        t, "CSV 导入 51 条失败时截断 errors",
        call(t, "POST", "/api/v1/components/import/",
             files={"file": (
                 "bad-rows.csv", "text/csv", build_csv(bad_rows))}),
        200)
    t.check("错误最多返回 50 条且 errors_truncated=true",
           truncated.get("total") == 51
           and truncated.get("created") == 0
           and truncated.get("failed") == 51
           and len(truncated.get("errors", [])) == 50
           and truncated.get("errors_truncated") is True,
           repr({k: truncated.get(k) for k in
                 ("total", "created", "failed", "errors_truncated")}))

    xlsx_body = mock_api.build_xlsx(headers, [
        make_row(
            元件名称="XLSX导入元件", 型号料号="IMP-XLSX-001",
            品类="电容", 制造商="XlsxMfr", 初始库存=3),
    ], sheet_title="元件导入")
    xlsx_imported = expect_json(
        t, "POST /components/import/（最小 xlsx 解析）",
        call(t, "POST", "/api/v1/components/import/",
             files={"file": ("components.xlsx", XLSX_CONTENT_TYPE,
                             xlsx_body)}),
        200)
    t.check("xlsx 导入成功 1 行",
           xlsx_imported.get("total") == 1
           and xlsx_imported.get("created") == 1
           and xlsx_imported.get("failed") == 0,
           repr(xlsx_imported))
    xlsx_component = expect_json(
        t, "GET /components/?q=IMP-XLSX-001 查 xlsx 导入结果",
        call(t, "GET", "/api/v1/components/?q=IMP-XLSX-001"))
    t.check("xlsx 导入行的库存与品类正确",
           xlsx_component["count"] == 1
           and xlsx_component["results"][0]["stock_quantity"] == 3
           and xlsx_component["results"][0]["category"]["id"] == 3,
           repr(xlsx_component["results"][:1]))

    status, template_headers, template_body = call(
        t, "GET", "/api/v1/components/import/template/", raw=True)
    disposition = header(template_headers, "Content-Disposition") or ""
    t.check("导入模板返回 xlsx 头与中文文件名",
           status == 200
           and header(template_headers, "Content-Type") == XLSX_CONTENT_TYPE
           and 'filename="components-import-template.xlsx"' in disposition
           and "filename*=UTF-8''" in disposition
           and unquote(disposition.split("filename*=UTF-8''", 1)[1])
           .startswith("元件批量导入模板"),
           "HTTP {} Content-Type={} Disposition={}".format(
               status, header(template_headers, "Content-Type"), disposition))
    t.check("导入模板是合法 xlsx(zip)", template_body[:2] == b"PK",
           repr(template_body[:8]))
    with zipfile.ZipFile(io.BytesIO(template_body)) as archive:
        sheet_xml = archive.read("xl/worksheets/sheet1.xml").decode("utf-8")
    t.check("导入模板包含完整表头行",
           "元件名称" in sheet_xml and "型号/料号" in sheet_xml
           and "品类编码" in sheet_xml and "UID" in sheet_xml,
           sheet_xml[:300])

    # ---------------------------------------------------------------- 申请单
    t.group("申请单")
    t.login("admin")
    inbound = expect_json(t, "GET /requisitions/inbound/",
                          call(t, "GET", "/api/v1/requisitions/inbound/"))
    t.check("申请列表带 kind/title/statuses",
           inbound.get("kind") == "inbound"
           and inbound.get("title") == "入库申请"
           and len(inbound.get("statuses", [])) == 4, repr(inbound.keys()))
    t.check("入库申请种子数据存在",
           any(item["status"] == "pending" for item in inbound["results"]),
           repr([(i["id"], i["status"]) for i in inbound["results"]]))

    pending = expect_json(
        t, "GET /requisitions/inbound/?status=pending",
        call(t, "GET", "/api/v1/requisitions/inbound/?status=pending"))
    t.check("status 过滤生效",
           all(item["status"] == "pending" for item in pending["results"]),
           repr([(i["id"], i["status"]) for i in pending["results"]]))

    t.login("mobile")
    own = expect_json(t, "普通用户 GET /requisitions/inbound/ 只看本人",
                      call(t, "GET", "/api/v1/requisitions/inbound/"))
    t.check("普通用户申请列表只含本人",
           all(item["applicant"] == "mobile" for item in own["results"]),
           repr([(i["id"], i["applicant"]) for i in own["results"]]))

    seeded_outbound = expect_json(
        t, "GET /requisitions/outbound/ 包含已通过申请",
        call(t, "GET", "/api/v1/requisitions/outbound/"))
    approved_seed = next(
        (item for item in seeded_outbound["results"]
         if item["status"] == "approved"), None)
    t.check("存在 approved 使用申请", approved_seed is not None,
           repr(seeded_outbound["results"]))
    expect_json(t, "GET /requisitions/outbound/{id}/ 详情",
                call(t, "GET", "/api/v1/requisitions/outbound/{}/".format(
                    approved_seed["id"])))
    expect_error(t, "普通用户查看他人申请返回 403",
                 call(t, "GET", "/api/v1/requisitions/inbound/4/"),
                 403, "forbidden")
    t.login("admin")
    expect_json(t, "审批人可查看他人员工申请",
                call(t, "GET", "/api/v1/requisitions/inbound/4/"))
    t.login("mobile")

    expect_errors(t, "入库申请缺元件与自定义名称返回 validation_error",
                  call(t, "POST", "/api/v1/requisitions/inbound/", {}),
                  "__all__")
    expect_errors(t, "入库申请元件与自定义名称只能二选一",
                  call(t, "POST", "/api/v1/requisitions/inbound/", {
                      "component": 12, "custom_name": "重复选择",
                      "quantity": 1}), "__all__")

    custom_apply = expect_json(
        t, "POST /requisitions/inbound/（自定义名称）",
        call(t, "POST", "/api/v1/requisitions/inbound/", {
            "custom_name": "STM32G030F6",
            "custom_model": "TSSOP20",
            "quantity": 10,
            "reason": "新项目",
        }), 201)
    custom_apply_id = custom_apply["id"]
    t.check("入库申请编号自动生成",
           custom_apply["apply_no"].startswith("IN-")
           and custom_apply["display_no"] == custom_apply["apply_no"],
           repr(custom_apply))
    t.check("自定义名称申请 component 为 null",
           custom_apply["component"] is None
           and custom_apply["custom_name"] == "STM32G030F6",
           repr(custom_apply))

    component_apply = expect_json(
        t, "POST /requisitions/inbound/（库内元件）",
        call(t, "POST", "/api/v1/requisitions/inbound/", {
            "component": 12, "quantity": 3, "reason": "补货"}), 201)
    component_apply_id = component_apply["id"]
    t.check("库内元件申请带 component brief",
           component_apply["component"]["id"] == 12
           and set(component_apply["component"]) ==
           {"id", "uid", "name", "model_number"},
           repr(component_apply["component"]))

    canceled = expect_json(
        t, "POST /requisitions/inbound/{id}/cancel/",
        call(t, "POST", "/api/v1/requisitions/inbound/{}/cancel/".format(
            component_apply_id), {}))
    t.check("取消后状态为 canceled 且返回 apply",
           canceled["apply"]["status"] == "canceled"
           and "detail" in canceled, repr(canceled))
    expect_error(t, "重复取消返回 invalid_status",
                 call(t, "POST", "/api/v1/requisitions/inbound/{}/cancel/".format(
                     component_apply_id), {}), 400, "invalid_status")
    expect_error(t, "取消他人申请返回 403",
                 call(t, "POST", "/api/v1/requisitions/inbound/4/cancel/", {}),
                 403, "forbidden")

    expect_errors(t, "使用申请数量超过库存返回 validation_error",
                  call(t, "POST", "/api/v1/requisitions/outbound/", {
                      "component": 13, "quantity": 99,
                      "purpose": "库存不足测试"}), "__all__")

    outbound_apply = expect_json(
        t, "POST /requisitions/outbound/",
        call(t, "POST", "/api/v1/requisitions/outbound/", {
            "component": 13, "quantity": 2, "purpose": "维修"}), 201)
    outbound_apply_id = outbound_apply["id"]
    t.check("使用申请 payload 字段与文档一致",
           {"id", "apply_no", "display_no", "kind", "status", "status_display",
            "applicant", "component", "custom_name", "custom_model", "quantity",
            "reason", "purpose", "related_outbound", "reviewer", "review_note",
            "created_at", "reviewed_at"} <= set(outbound_apply),
           repr(outbound_apply.keys()))

    expect_error(t, "普通用户审批返回 403",
                 call(t, "POST", "/api/v1/requisitions/outbound/{}/review/".format(
                     outbound_apply_id), {"action": "approve"}),
                 403, "forbidden")

    t.login("admin")
    reviewed = expect_json(
        t, "POST /requisitions/outbound/{id}/review/ approve",
        call(t, "POST", "/api/v1/requisitions/outbound/{}/review/".format(
            outbound_apply_id), {"action": "approve", "review_note": "同意"}))
    t.check("审批后状态/审批人/时间正确",
           reviewed["apply"]["status"] == "approved"
           and reviewed["apply"]["reviewer"] == "admin"
           and reviewed["apply"]["reviewed_at"] is not None,
           repr(reviewed["apply"]))
    component_13 = expect_json(
        t, "审批通过同步扣减库存",
        call(t, "GET", "/api/v1/components/13/"))
    t.check("13 号元件库存 3 -> 1",
           component_13["stock_quantity"] == 1, repr(component_13))
    latest_record = (component_13.get("stock_records") or [None])[0]
    t.check("审批通过写入 OUT 流水",
           latest_record is not None
           and latest_record["record_type"] == "OUT"
           and latest_record["quantity"] == -2
           and "OUT-" in latest_record["remark"],
           repr(latest_record))
    expect_error(t, "重复审批返回 invalid_status",
                 call(t, "POST",
                      "/api/v1/requisitions/outbound/{}/review/".format(
                          outbound_apply_id), {"action": "approve"}),
                 400, "invalid_status")

    t.login("mobile")
    second_outbound = expect_json(
        t, "POST /requisitions/outbound/（用于非法 action）",
        call(t, "POST", "/api/v1/requisitions/outbound/", {
            "component": 14, "quantity": 1, "purpose": "测试"}), 201)
    t.login("admin")
    expect_error(t, "非法审批动作返回 invalid_action",
                 call(t, "POST",
                      "/api/v1/requisitions/outbound/{}/review/".format(
                          second_outbound["id"]), {"action": "hold"}),
                 400, "invalid_action")

    approved_inbound = expect_json(
        t, "审批自定义名称入库申请（自动建档）",
        call(t, "POST", "/api/v1/requisitions/inbound/{}/review/".format(
            custom_apply_id), {"action": "approve", "review_note": "建档入库"}))
    t.check("自动建档后申请关联到新元件",
           approved_inbound["apply"]["status"] == "approved"
           and approved_inbound["apply"]["component"] is not None,
           repr(approved_inbound["apply"]))
    auto_component = expect_json(
        t, "GET /components/?q=TSSOP20 查自动建档元件",
        call(t, "GET", "/api/v1/components/?q=TSSOP20"))
    t.check("自动建档元件库存=10 且归入首个启用品类（按 id）",
           auto_component["count"] >= 1
           and auto_component["results"][0]["stock_quantity"] == 10
           and auto_component["results"][0]["category"]["id"] == 1,
           repr(auto_component["results"][:1]))

    t.login("mobile")
    damage = expect_json(
        t, "POST /requisitions/damage/（关联已通过使用申请）",
        call(t, "POST", "/api/v1/requisitions/damage/", {
            "related_outbound": approved_seed["id"],
            "reason": "焊接损坏"}), 201)
    damage_id = damage["id"]
    t.check("报损申请自动继承元件与数量",
           damage["component"]["id"] == approved_seed["component"]["id"]
           and damage["quantity"] == approved_seed["quantity"],
           repr(damage))
    t.check("报损申请 related_outbound 为 {id, apply_no}",
           damage["related_outbound"] == {
               "id": approved_seed["id"],
               "apply_no": approved_seed["apply_no"],
           } and damage["display_no"] == approved_seed["apply_no"],
           repr(damage))
    expect_errors(t, "报损关联未通过的使用申请返回 validation_error",
                  call(t, "POST", "/api/v1/requisitions/damage/", {
                      "related_outbound": second_outbound["id"],
                      "reason": "非法关联"}), "related_outbound")

    admin_before = t.login("admin")
    t.check("审批前 admin 就绪", admin_before["user"]["is_superuser"] is True)
    stock_before = expect_json(t, "审批报损前查库存",
                               call(t, "GET", "/api/v1/components/12/"))
    approved_damage = expect_json(
        t, "审批报损申请 approve",
        call(t, "POST", "/api/v1/requisitions/damage/{}/review/".format(
            damage_id), {"action": "approve", "review_note": "同意报损"}))
    t.check("报损审批通过", approved_damage["apply"]["status"] == "approved",
           repr(approved_damage["apply"]))
    stock_after = expect_json(t, "审批报损后查库存",
                              call(t, "GET", "/api/v1/components/12/"))
    t.check("报损按 ADJUST 流水扣减库存",
           stock_after["stock_quantity"] == stock_before["stock_quantity"] - 5
           and (stock_after.get("stock_records") or [{}])[0].get("record_type")
           == "ADJUST",
           repr(stock_after.get("stock_records", [None])[:1]))

    t.login("mobile")
    damage_two = expect_json(
        t, "再建一条报损申请（用于库存不足审批）",
        call(t, "POST", "/api/v1/requisitions/damage/", {
            "related_outbound": approved_seed["id"],
            "reason": "二次损坏"}), 201)
    t.login("admin")
    expect_json(
        t, "先出库把 12 号元件库存降到 2",
        call(t, "POST", "/api/v1/components/12/stock/", {
            "record_type": "OUT", "quantity": 43,
            "remark": "自测降低库存"}), 201)
    expect_error(t, "审批时库存不足返回 insufficient_stock",
                 call(t, "POST",
                      "/api/v1/requisitions/damage/{}/review/".format(
                          damage_two["id"]), {"action": "approve"}),
                 400, "insufficient_stock")
    still_pending = expect_json(
        t, "审批失败后申请仍为 pending",
        call(t, "GET", "/api/v1/requisitions/damage/{}/".format(
            damage_two["id"])))
    t.check("库存不足审批不改状态",
           still_pending["status"] == "pending", repr(still_pending))
    rejected = expect_json(
        t, "审批报损申请 reject",
        call(t, "POST", "/api/v1/requisitions/damage/{}/review/".format(
            damage_two["id"]), {"action": "reject", "review_note": "库存不足"}))
    t.check("驳回后状态 rejected 且记录备注",
           rejected["apply"]["status"] == "rejected"
           and rejected["apply"]["review_note"] == "库存不足",
           repr(rejected["apply"]))

    expect_error(t, "未知申请类型返回 404",
                 call(t, "GET", "/api/v1/requisitions/unknown/"),
                 404, "not_found")
    status, headers, _data = call(
        t, "PUT", "/api/v1/requisitions/inbound/", {})
    t.check("申请列表 405 且带 Allow 头",
           status == 405 and header(headers, "Allow") == "GET, POST",
           "HTTP {} Allow={}".format(status, header(headers, "Allow")))

    # ---------------------------------------------------------------- 标签
    t.group("标签：打印机 / 模板 / 预览 / 打印 / 历史 / 导出")
    t.login("mobile")
    printers = expect_json(t, "GET /labels/printers/",
                           call(t, "GET", "/api/v1/labels/printers/"))
    t.check("演示打印机结构完整",
           printers.get("service_available") is True
           and len(printers.get("printers", [])) == 1
           and {"key", "name", "type", "type_label", "ip"}
           <= set(printers["printers"][0])
           and printers.get("default_printer")
           == printers["printers"][0]["key"]
           and printers.get("default_printer_name")
           == printers["printers"][0]["name"],
           repr(printers))

    templates = expect_json(t, "GET /labels/templates/?active=1",
                            call(t, "GET",
                                 "/api/v1/labels/templates/?active=1"))
    t.check("至少 2 个启用模板", templates.get("count", 0) >= 2,
           repr(templates.get("count")))
    template_one = expect_json(
        t, "GET /labels/templates/1/",
        call(t, "GET", "/api/v1/labels/templates/1/"))
    t.check("模板 payload 含默认值字段",
           template_one["font_name"] == "黑体"
           and template_one["margin_mm"] == "1.8"
           and template_one["line_spacing_mm"] == "0.5"
           and template_one["gap_type"] == "unset"
           and template_one["is_default"] is True
           and template_one["qr_content_display"],
           repr(template_one))

    expect_error(t, "普通用户新增模板返回 403",
                 call(t, "POST", "/api/v1/labels/templates/create/", {
                     "name": "无权限模板", "width_mm": "40.0",
                     "height_mm": "30.0"}), 403, "forbidden")
    expect_error(t, "普通用户编辑模板返回 403",
                 call(t, "PATCH", "/api/v1/labels/templates/1/edit/",
                      {"name": "无权限改名"}), 403, "forbidden")
    expect_error(t, "普通用户启停模板返回 403",
                 call(t, "POST", "/api/v1/labels/templates/1/toggle/", {}),
                 403, "forbidden")

    t.login("admin")
    new_template = expect_json(
        t, "POST /labels/templates/create/（仅名称+尺寸）",
        call(t, "POST", "/api/v1/labels/templates/create/", {
            "name": "API 标签模板", "width_mm": "40.0",
            "height_mm": "30.0"}), 201)
    new_template_id = new_template["id"]
    t.check("新模板使用文档默认值",
           new_template["font_name"] == "黑体"
           and new_template["margin_mm"] == "1.8"
           and new_template["line_spacing_mm"] == "0.5"
           and new_template["font_scale"] == "1.0"
           and new_template["include_qr"] is True
           and new_template["qr_content"] == "uid"
           and new_template["qr_size_mm"] == "0.0"
           and new_template["qr_position"] == "bottom_right"
           and new_template["gap_type"] == "unset"
           and new_template["gap_mm"] == "0.0"
           and new_template["show_value"] is True
           and new_template["show_manufacturer"] is False
           and new_template["default_copies"] == 1
           and new_template["is_default"] is False
           and new_template["is_active"] is True,
           repr(new_template))

    expect_errors(t, "模板名称重复返回 validation_error",
                  call(t, "POST", "/api/v1/labels/templates/create/", {
                      "name": "API 标签模板", "width_mm": "40.0",
                      "height_mm": "30.0"}), "name")
    expect_errors(t, "模板宽度越界返回 validation_error",
                  call(t, "POST", "/api/v1/labels/templates/create/", {
                      "name": "宽度非法模板", "width_mm": "5.0",
                      "height_mm": "30.0"}), "width_mm")

    edited_template = expect_json(
        t, "PATCH /labels/templates/{id}/edit/",
        call(t, "PATCH",
             "/api/v1/labels/templates/{}/edit/".format(new_template_id), {
                 "name": "API 标签模板（改）", "width_mm": "50.0",
                 "show_manufacturer": True}))
    t.check("模板编辑部分字段生效",
           edited_template["name"] == "API 标签模板（改）"
           and edited_template["width_mm"] == "50.0"
           and edited_template["show_manufacturer"] is True,
           repr(edited_template))

    toggled = expect_json(
        t, "POST /labels/templates/{id}/toggle/ 停用",
        call(t, "POST",
             "/api/v1/labels/templates/{}/toggle/".format(new_template_id), {}))
    t.check("模板停用成功",
           toggled["template"]["is_active"] is False
           and toggled["template"]["is_default"] is False, repr(toggled))
    active_templates = expect_json(
        t, "停用后 active=1 列表不含该模板",
        call(t, "GET", "/api/v1/labels/templates/?active=1"))
    t.check("停用模板从启用列表消失",
           all(item["id"] != new_template_id
               for item in active_templates["results"]),
           repr([item["id"] for item in active_templates["results"]]))
    toggled = expect_json(
        t, "POST /labels/templates/{id}/toggle/ 重新启用",
        call(t, "POST",
             "/api/v1/labels/templates/{}/toggle/".format(new_template_id), {}))
    t.check("模板重新启用成功",
           toggled["template"]["is_active"] is True, repr(toggled))

    default_template = expect_json(
        t, "POST /labels/templates/create/（is_default=true）",
        call(t, "POST", "/api/v1/labels/templates/create/", {
            "name": "默认演示模板", "is_default": True}), 201)
    default_template_id = default_template["id"]
    t.check("新默认模板标记生效",
           default_template["is_default"] is True, repr(default_template))
    template_one = expect_json(
        t, "设置默认模板会取消旧默认",
        call(t, "GET", "/api/v1/labels/templates/1/"))
    t.check("旧默认模板 is_default=false",
           template_one["is_default"] is False, repr(template_one))

    preview = expect_json(
        t, "GET /components/12/label-preview/?template=1",
        call(t, "GET",
             "/api/v1/components/12/label-preview/?template=1"))
    layout = preview.get("layout") or {}
    t.check("预览 component/template 正确",
           preview["component"]["id"] == 12
           and preview["template"]["id"] == 1, repr(preview.keys()))
    t.check("预览 layout 字段与单位正确",
           layout.get("width") == 40.0 and layout.get("height") == 30.0
           and layout.get("margin") == 1.8
           and layout.get("line_spacing") == 0.5
           and layout.get("gap_mm") == 0.0,
           repr({k: layout.get(k) for k in
                 ("width", "height", "margin", "line_spacing", "gap_mm")}))
    lines = layout.get("lines") or []
    t.check("预览文字行结构完整",
           len(lines) >= 2
           and {"text", "x", "y", "width", "height", "font_height"}
           <= set(lines[0]), repr(lines[:1]))
    t.check("预览二维码内容为 UID",
           (layout.get("qr") or {}).get("content")
           == preview["component"]["uid"]
           and (layout.get("qr") or {}).get("size", 0) > 0,
           repr(layout.get("qr")))

    preview_model = expect_json(
        t, "GET label-preview?template=2（二维码=型号）",
        call(t, "GET",
             "/api/v1/components/12/label-preview/?template=2"))
    t.check("模板 qr_content=model 生效",
           (preview_model.get("layout") or {}).get("qr", {}).get("content")
           == "RC0603-10K", repr(preview_model.get("layout", {}).get("qr")))
    preview_default = expect_json(
        t, "GET label-preview 不传 template 使用默认模板",
        call(t, "GET", "/api/v1/components/12/label-preview/"))
    t.check("预览回退到默认模板",
           preview_default["template"]["id"] == default_template_id
           and preview_default["layout"] is not None,
           repr(preview_default.get("template")))
    expect_error(t, "预览不存在元件返回 404",
                 call(t, "GET", "/api/v1/components/999999/label-preview/"),
                 404, "not_found")

    # 打印接口所有登录用户可用，这里用普通用户验证权限与记录归属
    t.login("mobile")
    printer_name = printers["printers"][0]["name"]
    printed = expect_json(
        t, "POST /labels/print/（components 数组）",
        call(t, "POST", "/api/v1/labels/print/", {
            "components": [12, 13], "template": 1, "copies": 2}), 200)
    t.check("打印返回 ok/message/printer_name/label_count/batch_id/records",
           printed.get("ok") is True
           and printed.get("label_count") == 4
           and len(printed.get("records", [])) == 2
           and isinstance(printed.get("batch_id"), str)
           and len(printed["batch_id"]) == 36
           and "4" in printed.get("message", ""),
           repr(printed))
    t.check("打印记录字段完整",
           {"id", "component_name", "component_model", "component_uid",
            "template_name", "copies", "printer_name", "status",
            "status_display", "message", "created_at"}
           <= set(printed["records"][0]),
           repr(printed["records"][0]))
    t.check("打印份数与打印机正确",
           all(record["copies"] == 2 for record in printed["records"])
           and printed["records"][0]["printer_name"] == printer_name,
           repr(printed["records"]))

    printed_single = expect_json(
        t, "POST /labels/print/（单 component + 指定 printer）",
        call(t, "POST", "/api/v1/labels/print/", {
            "component": 14, "template": 2, "copies": 1,
            "printer": printers["default_printer"]}), 200)
    t.check("component 单值别名可用",
           printed_single["label_count"] == 1
           and len(printed_single["records"]) == 1,
           repr(printed_single))
    printed_ids = expect_json(
        t, "POST /labels/print/（component_ids 别名）",
        call(t, "POST", "/api/v1/labels/print/", {
            "component_ids": [13], "template": 1, "copies": 1}), 200)
    t.check("component_ids 别名可用",
           printed_ids["label_count"] == 1, repr(printed_ids))

    expect_error(t, "打印未选元件返回 no_components",
                 call(t, "POST", "/api/v1/labels/print/", {
                     "components": [], "template": 1}), 400, "no_components")
    expect_errors(t, "打印未选模板返回 validation_error",
                  call(t, "POST", "/api/v1/labels/print/", {
                      "components": [12], "copies": 1}), "template")
    expect_errors(t, "打印份数 0 返回 validation_error",
                  call(t, "POST", "/api/v1/labels/print/", {
                      "components": [12], "template": 1, "copies": 0}),
                  "copies")
    expect_errors(t, "打印份数超过 100 返回 validation_error",
                  call(t, "POST", "/api/v1/labels/print/", {
                      "components": [12], "template": 1, "copies": 101}),
                  "copies")

    all_components = expect_json(
        t, "GET /components/?page_size=100 用于超量打印",
        call(t, "GET", "/api/v1/components/?page_size=100"))
    active_ids = [item["id"] for item in all_components["results"]]
    t.check("可用于超量打印的启用元件 >= 6",
           len(active_ids) >= 6, repr(active_ids))
    expect_error(t, "单次超过 500 张返回 too_many_labels",
                 call(t, "POST", "/api/v1/labels/print/", {
                     "components": active_ids, "template": 1, "copies": 100}),
                 400, "too_many_labels")

    t.login("mobile")
    history = expect_json(t, "普通用户 GET /labels/history/",
                          call(t, "GET", "/api/v1/labels/history/"))
    t.check("普通用户只看自己的打印记录",
           all(item["operator"] == "mobile" for item in history["results"]),
           repr([(i["id"], i["operator"]) for i in history["results"]]))
    t.check("历史响应带 filters/statuses",
           isinstance(history.get("filters"), dict)
           and len(history.get("statuses", [])) == 2, repr(history.keys()))
    t.check("历史记录包含种子数据",
           history["count"] >= 3, repr(history["count"]))

    t.login("admin")
    admin_history = expect_json(t, "管理员 GET /labels/history/ 看全部",
                                call(t, "GET", "/api/v1/labels/history/"))
    t.check("管理员历史记录不少于普通用户",
           admin_history["count"] >= history["count"],
           "{} vs {}".format(admin_history["count"], history["count"]))
    paged = expect_json(
        t, "GET /labels/history/?page=1&page_size=2",
        call(t, "GET", "/api/v1/labels/history/?page=1&page_size=2"))
    t.check("打印历史分页生效",
           paged["page_size"] == 2 and len(paged["results"]) == 2
           and paged["pages"] >= 2, repr(paged))
    searched = expect_json(
        t, "GET /labels/history/?q=小标签",
        call(t, "GET", "/api/v1/labels/history/?q=小标签"))
    t.check("历史 q 过滤模板名",
           searched["count"] >= 1
           and all("小标签" in item["template_name"]
                   for item in searched["results"]),
           repr([item["template_name"] for item in searched["results"]]))
    failed = expect_json(
        t, "GET /labels/history/?status=failed",
        call(t, "GET", "/api/v1/labels/history/?status=failed"))
    t.check("历史 status 过滤生效",
           failed["count"] >= 1
           and all(item["status"] == "failed" for item in failed["results"]),
           repr([(i["id"], i["status"]) for i in failed["results"]]))

    status, headers, body = call(
        t, "GET", "/api/v1/labels/history/export/", raw=True)
    disposition = header(headers, "Content-Disposition") or ""
    t.check("打印历史导出返回 xlsx 头",
           status == 200
           and header(headers, "Content-Type") == XLSX_CONTENT_TYPE
           and 'filename="labels-export.xlsx"' in disposition
           and "filename*=UTF-8''" in disposition
           and unquote(disposition.split("filename*=UTF-8''", 1)[1])
           .startswith("标签打印记录"),
           "HTTP {} Content-Type={} Disposition={}".format(
               status, header(headers, "Content-Type"), disposition))
    t.check("打印历史导出内容是合法 xlsx(zip)",
           body[:2] == b"PK" and len(body) > 300, repr(body[:8]))
    with zipfile.ZipFile(io.BytesIO(body)) as archive:
        names = archive.namelist()
        sheet = archive.read("xl/worksheets/sheet1.xml")
    t.check("xlsx 包含工作簿与工作表",
           "xl/workbook.xml" in names
           and "xl/worksheets/sheet1.xml" in names, repr(names))
    ET.fromstring(sheet)
    t.check("xlsx 工作表 XML 可解析", True)

    status, headers, body = call(
        t, "GET", "/api/v1/labels/export/components/?q=RC0603&layout=dual",
        raw=True)
    disposition = header(headers, "Content-Disposition") or ""
    t.check("元件标签清单导出返回 xlsx 头",
           status == 200
           and header(headers, "Content-Type") == XLSX_CONTENT_TYPE
           and 'filename="labels-export.xlsx"' in disposition
           and unquote(disposition.split("filename*=UTF-8''", 1)[1])
           .startswith("元件标签清单-双联"),
           "HTTP {} Disposition={}".format(status, disposition))
    t.check("元件标签清单导出是合法 xlsx",
           body[:2] == b"PK" and len(body) > 300, repr(body[:8]))
    with zipfile.ZipFile(io.BytesIO(body)) as archive:
        ET.fromstring(archive.read("xl/worksheets/sheet1.xml"))
    t.check("元件标签清单工作表 XML 可解析", True)

    expect_error(t, "导出接口缺少 token 返回 401",
                 call(t, "GET", "/api/v1/labels/history/export/", token=None),
                 401, "unauthorized")

    # ---------------------------------------------------------------- AI 助手
    t.group("AI 助手：配置与对话")
    config = expect_json(t, "GET /ai/config/ 默认未配置",
                         call(t, "GET", "/api/v1/ai/config/"))
    t.check("默认配置字段齐全且未配置",
           config.get("configured") is False
           and config.get("has_key") is False
           and config.get("is_active") is True
           and "api_key" not in config,
           repr(config))
    expect_error(t, "未配置时对话返回 503",
                 call(t, "POST", "/api/v1/ai/chat/",
                      {"message": "当前低库存有哪些？"}),
                 503, "ai_not_configured")

    bad = expect_errors(t, "AI 接口地址格式错误",
                        call(t, "POST", "/api/v1/ai/config/",
                             {"api_base_url": "ftp://example.com/v1"}),
                        "api_base_url")
    t.check("AI 校验错误包含字段信息",
           any(item.get("code") == "invalid"
               for item in bad.get("errors", {}).get("api_base_url", [])),
           repr(bad))

    saved = expect_json(t, "POST /ai/config/ 保存配置",
                        call(t, "POST", "/api/v1/ai/config/", {
                            "api_base_url": "https://api.deepseek.com/v1/",
                            "api_key": "sk-test-123456",
                            "model": "deepseek-chat",
                            "temperature": 0.5,
                            "max_tokens": 600,
                            "timeout": 20,
                            "is_active": True,
                        }))
    t.check("配置已生效且不返回密钥",
           saved.get("configured") is True
           and saved.get("has_key") is True
           and saved.get("api_base_url") == "https://api.deepseek.com/v1"
           and saved.get("model") == "deepseek-chat"
           and saved.get("temperature") == 0.5
           and saved.get("max_tokens") == 600
           and "api_key" not in saved,
           repr(saved))
    kept = expect_json(t, "api_key 留空保持原密钥",
                       call(t, "POST", "/api/v1/ai/config/",
                            {"api_key": "", "temperature": 0.3}))
    t.check("空 api_key 不清除密钥", kept.get("has_key") is True, repr(kept))
    cleared = expect_json(t, "clear_key 清除密钥",
                          call(t, "POST", "/api/v1/ai/config/",
                               {"clear_key": True}))
    t.check("clear_key 后 has_key=false 且仍已配置",
           cleared.get("has_key") is False and cleared.get("configured") is True,
           repr(cleared))

    missing = expect_errors(t, "启用时缺少地址/模型",
                            call(t, "PATCH", "/api/v1/ai/config/",
                                 {"api_base_url": "", "model": ""}),
                            "api_base_url")
    t.check("缺少模型也返回字段错误",
           "model" in missing.get("errors", {}), repr(missing))
    expect_json(t, "PATCH 修复配置",
                call(t, "PATCH", "/api/v1/ai/config/", {
                    "api_base_url": "https://api.deepseek.com/v1",
                    "model": "deepseek-chat",
                    "is_active": True,
                }))

    expect_error(t, "对话缺少 message",
                 call(t, "POST", "/api/v1/ai/chat/", {}),
                 400, "no_message")
    chat = expect_json(t, "POST /ai/chat/ 返回回答",
                       call(t, "POST", "/api/v1/ai/chat/", {
                           "message": "分析当前低库存，给出补货建议",
                           "history": [
                               {"role": "user", "content": "上次的问题"},
                               {"role": "assistant", "content": "上次的回答"},
                           ],
                       }))
    t.check("AI 回答含库存数字与历史提示",
           isinstance(chat.get("answer"), str)
           and "低库存" in chat["answer"]
           and "已携带历史消息 2 条" in chat["answer"]
           and chat.get("model") == "deepseek-chat"
           and isinstance(chat.get("usage"), dict),
           repr(chat))
    expect_error(t, "问题超过 4000 字返回 502",
                 call(t, "POST", "/api/v1/ai/chat/",
                      {"message": "x" * 4001}),
                 502, "ai_error")
    expect_json(t, "切换到模拟失败的模型",
                call(t, "POST", "/api/v1/ai/config/", {"model": "fail"}))
    expect_error(t, "AI 服务失败返回 502",
                 call(t, "POST", "/api/v1/ai/chat/",
                      {"message": "当前库存多少？"}),
                 502, "ai_error")
    expect_json(t, "恢复可用模型",
                call(t, "POST", "/api/v1/ai/config/",
                     {"model": "deepseek-chat"}))

    # 每个用户的 AI 配置互相独立
    mobile_config = expect_json(
        t, "mobile 用户默认未配置",
        call(t, "GET", "/api/v1/ai/config/", headers={"X-Mock-User": "mobile"}))
    t.check("mobile 配置与 admin 隔离",
           mobile_config.get("configured") is False, repr(mobile_config))

    # ---------------------------------------------------------------- 错误 / 方法
    t.group("错误格式 / 405 / mock 扩展")
    expect_error(t, "未知接口返回 404 not_found",
                 call(t, "GET", "/api/v1/not-exists/"), 404, "not_found")
    status, headers, _data = call(t, "PUT", "/api/v1/labels/print/", {})
    t.check("打印接口 405 且带 Allow: POST",
           status == 405 and header(headers, "Allow") == "POST",
           "HTTP {} Allow={}".format(status, header(headers, "Allow")))
    status, headers, _data = call(
        t, "PATCH", "/api/v1/components/12/delete/", {})
    t.check("删除接口 405 且带 Allow: POST, DELETE",
           status == 405
           and header(headers, "Allow") == "POST, DELETE",
           "HTTP {} Allow={}".format(status, header(headers, "Allow")))

    # 仅 mock 支持的 X-Mock-User，便于同一 token 下切换角色联调
    me = expect_json(
        t, "X-Mock-User 可临时切换当前用户",
        call(t, "GET", "/api/v1/auth/me/", headers={"X-Mock-User": "mobile"}))
    t.check("X-Mock-User=mobile 生效", me.get("username") == "mobile", repr(me))
    me = expect_json(t, "移除 X-Mock-User 后恢复最近登录账号",
                     call(t, "GET", "/api/v1/auth/me/"))
    t.check("当前用户恢复为 admin", me.get("username") == "admin", repr(me))


def free_port() -> int:
    with socket.socket(socket.AF_INET, socket.SOCK_STREAM) as sock:
        sock.bind(("127.0.0.1", 0))
        return sock.getsockname()[1]


def read_log_tail(log, lines: int = 40) -> list:
    log.flush()
    log.seek(0)
    text = log.read().decode("utf-8", "replace")
    return text.splitlines()[-lines:]


def wait_ready(base_url: str, process: subprocess.Popen, log) -> None:
    deadline = time.time() + 15
    while time.time() < deadline:
        if process.poll() is not None:
            raise RuntimeError(
                "mock 服务提前退出：\n" + "\n".join(read_log_tail(log)))
        try:
            with urllib.request.urlopen(base_url + "/api/v1/", timeout=1) as response:
                if response.status == 200:
                    return
        except Exception:  # noqa: BLE001 - 服务尚未监听
            time.sleep(0.15)
    raise RuntimeError("mock 服务未在 15 秒内启动")


def main() -> int:
    port = free_port()
    log = tempfile.TemporaryFile()
    env = dict(os.environ, PYTHONIOENCODING="utf-8")
    process = subprocess.Popen(
        [sys.executable, MOCK_SCRIPT, "--host", "127.0.0.1",
         "--port", str(port)],
        stdout=log, stderr=subprocess.STDOUT, cwd=ROOT, env=env,
    )
    tester = Tester(port)
    failure = None
    try:
        wait_ready(tester.base, process, log)
        print("mock 服务已启动：{}（pid={}）".format(tester.base, process.pid))
        run(tester)
    except Exception as exc:  # noqa: BLE001 - 汇总所有失败
        failure = exc
    finally:
        process.terminate()
        try:
            process.wait(timeout=10)
        except subprocess.TimeoutExpired:
            process.kill()
            process.wait(timeout=10)
        print("\n服务进程已关闭（pid={}）。".format(process.pid))

    print("\n" + "=" * 66)
    print("ECIMS mock API 自测汇总")
    print("  监听地址：http://127.0.0.1:{}".format(port))
    print("  断言数量：{} 项，通过 {} 项，失败 {} 项".format(
        tester.total, tester.passed, tester.total - tester.passed))
    print("  覆盖范围：登录/概览/用户、品类（含批量新增）、")
    print("            元件与库存（含批量导入/批量删除/硬删除）、申请单、")
    print("            标签模板/预览/打印/历史/导出、权限与错误格式")
    if failure is None:
        print("  结果：PASS（0 失败）")
    else:
        print("  结果：FAIL - {}".format(failure))
        print("=" * 66)
        print("\n---- mock 服务日志（尾部 40 行）----")
        print("\n".join(read_log_tail(log)))
    print("=" * 66)
    log.close()
    return 0 if failure is None else 1


if __name__ == "__main__":
    sys.exit(main())
