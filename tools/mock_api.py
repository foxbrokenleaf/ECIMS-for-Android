#!/usr/bin/env python3
"""ECIMS 移动端 API 的本地 mock 服务（联调 / 演示 / 无 Django 环境时使用）。

按 ``ECIMS-移动端API文档.md``（2026-12-25 版）第 4 章实现移动端 App 使用的 v1 接口
（认证 / 用户 / 品类 / 元件 / 库存 / 申请 / 标签 / 导出 / AI 配置与对话；不含第 10 章 BOM），
数据全部在内存里，重启即恢复初始状态。默认监听 127.0.0.1:8008：

    python tools/mock_api.py --port 8008

配合模拟器时先执行：``adb reverse tcp:8008 tcp:8008``，
然后在 App 的登录页把服务器地址填成 ``127.0.0.1:8008``。

登录规则：任意用户名 + 密码 ``123456``。内置账号：

- ``admin``   超级用户（is_staff / is_superuser）
- ``mobile``  普通用户（is_staff = false）
- ``engineer`` 员工（is_staff = true，非超级用户，可审批）

其他用户名登录时会自动登记成一个超级用户，保持旧版 mock 的「任意用户名
都能完整演示」的行为。

为便于一次演示多个角色，所有登录都返回固定 token
``mock-token-1234567890``，服务端以「最近一次登录的账号」作为当前用户；
自测或联调需要同时切换角色时，可额外带上 ``X-Mock-User: mobile`` 请求头
临时指定当前用户（真实后端没有这个扩展，仅 mock 使用）。

与真实后端相比的简化点（不影响 App 联调）：

- 打印始终成功（内置一台演示打印机，等价于 DTPWEB_DRY_RUN）；
- Excel 导出、导入模板都是仅含表头与数据的最小合法 xlsx，不含样式；
- 批量导入支持 .csv（UTF-8/UTF-8 BOM/GBK）与最小 .xlsx 解析（内联字符串、
  共享字符串、数字单元格），不支持复杂样式/公式；
- 附件（datasheet / image）只保存在内存中，供 URL 回读，重启后丢失；
- logout 不会吊销固定 token；用户密码校验简化为「长度 ≥ 8 位」；
- AI 配置与对话在本地模拟：不调用外部模型，回答会引用种子库存数据；model 为 fail 时模拟 502；
- 数据量大时分页与筛选在内存里完成，适合演示而非压测。
"""

from __future__ import annotations

import argparse
import csv
import io
import json
import math
import re
import threading
import uuid
import zipfile
import xml.etree.ElementTree as ET
from datetime import date, datetime
from decimal import Decimal, InvalidOperation
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
from urllib.parse import parse_qs, quote, urlparse
from xml.sax.saxutils import escape

API_PREFIX = "/api/v1"
TOKEN = "mock-token-1234567890"
EXPIRES_AT = "2027-01-01T22:00:00"
PASSWORD = "123456"

XLSX_CONTENT_TYPE = (
    "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet"
)
XLSX_FALLBACK_FILENAME = "labels-export.xlsx"
MAX_LABELS = 500
MAX_COPIES = 100
MAX_BULK_CATEGORIES = 200
MAX_IMPORT_ROWS = 1000
MAX_IMPORT_ERRORS = 50
IMPORT_TEMPLATE_FILENAME = "元件批量导入模板.xlsx"
IMPORT_TEMPLATE_FALLBACK = "components-import-template.xlsx"

IMPORT_HEADERS = [
    "元件名称", "型号/料号", "品类", "品类编码", "制造商", "封装", "安装方式",
    "参数值", "精度/容差", "额定电压", "额定功率", "单位", "安全库存",
    "初始库存", "存放位置", "批次号", "参考单价", "供应商", "描述",
    "扩展参数", "UID",
]

# 与 components/importers.py 的表头别名保持一致
HEADER_ALIASES = {
    "名称": "元件名称",
    "元件名": "元件名称",
    "型号": "型号/料号",
    "料号": "型号/料号",
    "型号料号": "型号/料号",
    "品类名称": "品类",
    "类别": "品类",
    "分类": "品类",
    "厂商": "制造商",
    "厂家": "制造商",
    "安装": "安装方式",
    "封装形式": "封装",
    "参数": "参数值",
    "精度": "精度/容差",
    "容差": "精度/容差",
    "库存": "初始库存",
    "当前库存": "初始库存",
    "初始数量": "初始库存",
    "单价": "参考单价",
    "备注": "描述",
    "说明": "描述",
    "扩展": "扩展参数",
    "额外参数": "扩展参数",
    "唯一标识": "UID",
    "唯一标识符id": "UID",
    "uniqueid": "UID",
    "uid": "UID",
}

MOUNT_TYPE_ALIASES = {
    "SMD": "SMD",
    "贴片": "SMD",
    "表面贴装": "SMD",
    "THT": "THT",
    "插件": "THT",
    "直插": "THT",
    "通孔": "THT",
    "OTHER": "OTHER",
    "其他": "OTHER",
}

# 导入失败时用于拼出与后端 ComponentForm 相近的字段级提示
IMPORT_FIELD_LABELS = {
    "uid": "唯一标识符ID",
    "name": "元件名称",
    "model_number": "型号/料号",
    "category": "所属品类",
    "manufacturer": "制造商",
    "description": "描述",
    "package": "封装",
    "mount_type": "安装方式",
    "value": "参数值",
    "tolerance": "精度/容差",
    "voltage_rating": "额定电压",
    "power_rating": "额定功率",
    "extra_specs": "扩展参数",
    "safety_stock": "安全库存",
    "unit": "单位",
    "storage_location": "存放位置",
    "batch_number": "批次号",
    "reference_price": "参考单价",
    "supplier": "供应商",
    "initial_stock": "初始入库数量",
    "__all__": "表单",
}

UUID_RE = re.compile(
    r"^[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}$"
)
EMAIL_RE = re.compile(r"^[^@\s]+@[^@\s]+\.[^@\s]+$")

STATE_LOCK = threading.RLock()


def _now() -> str:
    return datetime.now().strftime("%Y-%m-%dT%H:%M:%S")


def _today() -> str:
    return date.today().strftime("%Y%m%d")


def _next_id(items: list) -> int:
    return max([item["id"] for item in items] + [0]) + 1


def _truthy(value) -> bool:
    if isinstance(value, str):
        return value.strip().lower() in ("1", "true", "on", "yes")
    return bool(value)


def _text(value) -> str:
    if value is None:
        return ""
    return value.strip() if isinstance(value, str) else str(value)


def _int_or_none(value):
    if isinstance(value, bool):
        return None
    try:
        return int(str(value).strip())
    except (TypeError, ValueError):
        return None


def _decimal_or_none(value):
    if isinstance(value, bool):
        return None
    try:
        number = Decimal(str(value).strip())
    except (InvalidOperation, TypeError, ValueError):
        return None
    return number if number.is_finite() else None


def _decimal_str(value, places: int) -> str:
    quant = Decimal(1).scaleb(-places)
    return str(Decimal(str(value)).quantize(quant))


def _json(error: dict) -> list:
    return [{"message": error["message"], "code": error["code"]}]


# ---------------------------------------------------------------------------
# 内存数据（初始数据与旧版 mock 保持一致）
# ---------------------------------------------------------------------------

USERS = [
    {
        "id": 1, "username": "admin", "email": "admin@example.com",
        "is_staff": True, "is_superuser": True, "is_active": True,
        "date_joined": "2026-01-01T09:00:00",
        "last_login": "2026-12-02T22:00:00",
    },
    {
        "id": 2, "username": "mobile", "email": "mobile@example.com",
        "is_staff": False, "is_superuser": False, "is_active": True,
        "date_joined": "2026-11-15T10:30:00",
        "last_login": "2026-12-03T08:00:00",
    },
    {
        "id": 3, "username": "engineer", "email": "engineer@example.com",
        "is_staff": True, "is_superuser": False, "is_active": True,
        "date_joined": "2026-09-01T14:00:00",
        "last_login": "2026-12-01T19:20:00",
    },
]

CATEGORIES = [
    {"id": 1, "name": "电阻",
     "code": "CAT-3D1D2A268C764F00B6C859DA46700008",
     "parent_id": None, "description": "", "is_active": True},
    {"id": 2, "name": "贴片电阻",
     "code": "CAT-5A2B7C4D9E8F4A1B3C6D0E2F4A6B8C0D",
     "parent_id": 1, "description": "", "is_active": True},
    {"id": 3, "name": "电容",
     "code": "CAT-9F8E7D6C5B4A4938271605F4E3D2C1B0",
     "parent_id": None, "description": "", "is_active": True},
    {"id": 4, "name": "电解电容",
     "code": "CAT-0A1B2C3D4E5F46778899AABBCCDDEEFF",
     "parent_id": 3, "description": "", "is_active": True},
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
        "extra_specs": {
            "温度系数": "±100ppm",
            "工作温度": "-55℃~+155℃",
            # 模拟历史数据里出现数组的情况，客户端必须能安全解析
            "温度范围": ["-55℃", "+155℃"],
        },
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
        "datasheet": None,
        "image": None,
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
        "datasheet": None,
        "image": None,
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
        "datasheet": None,
        "image": None,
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
MOUNT_TYPE_LABELS = {"SMD": "贴片", "THT": "插件", "OTHER": "其他"}

STATUS_LABELS = {
    "pending": "待审批",
    "approved": "已通过",
    "rejected": "已驳回",
    "canceled": "已取消",
}
KIND_TITLES = {"inbound": "入库申请", "outbound": "使用申请", "damage": "报损申请"}
KIND_PREFIX = {"inbound": "IN", "outbound": "OUT", "damage": "DMG"}

REQUISITIONS = [
    {
        "id": 1, "kind": "inbound", "apply_no": "IN-20261203-0001",
        "status": "pending", "applicant": "mobile",
        "component_id": 12, "custom_name": "", "custom_model": "",
        "quantity": 5, "reason": "补货", "purpose": "",
        "related_outbound_id": None, "reviewer": None, "review_note": "",
        "created_at": "2026-12-03T09:10:00", "reviewed_at": None,
    },
    {
        "id": 2, "kind": "outbound", "apply_no": "OUT-20261202-0001",
        "status": "approved", "applicant": "mobile",
        "component_id": 12, "custom_name": "", "custom_model": "",
        "quantity": 5, "reason": "", "purpose": "研发打样",
        "related_outbound_id": None, "reviewer": "admin", "review_note": "同意",
        "created_at": "2026-12-02T14:20:00", "reviewed_at": "2026-12-02T15:00:00",
    },
    {
        "id": 3, "kind": "damage", "apply_no": "DMG-20261203-0001",
        "status": "pending", "applicant": "mobile",
        "component_id": 12, "custom_name": "", "custom_model": "",
        "quantity": 5, "reason": "焊接损坏", "purpose": "",
        "related_outbound_id": 2, "reviewer": None, "review_note": "",
        "created_at": "2026-12-03T10:20:00", "reviewed_at": None,
    },
    {
        "id": 4, "kind": "inbound", "apply_no": "IN-20261201-0001",
        "status": "rejected", "applicant": "engineer",
        "component_id": 14, "custom_name": "", "custom_model": "",
        "quantity": 2, "reason": "样品补充", "purpose": "",
        "related_outbound_id": None, "reviewer": "admin",
        "review_note": "库存充足，暂不采购",
        "created_at": "2026-12-01T11:00:00", "reviewed_at": "2026-12-01T12:00:00",
    },
]

QR_CONTENT_LABELS = {
    "uid": "唯一标识符 UID（可扫码查询）",
    "model": "型号/料号",
    "name_model": "元件名称 + 型号",
}
QR_POSITION_LABELS = {
    "bottom_right": "右下角",
    "bottom_left": "左下角",
    "top_right": "右上角",
    "top_left": "左上角",
}
GAP_TYPE_LABELS = {
    "unset": "随打印机设置",
    "none": "连续纸（无间隔）",
    "gap": "间隙纸",
    "black": "黑标纸",
}

# 演示打印机：等价于真实后端的 DTPWEB_DRY_RUN
PRINTERS = [
    {
        "key": "1|P2-Y6084214929",
        "name": "P2-Y6084214929",
        "type": 1,
        "type_label": "本地",
        "ip": "192.168.1.20",
    },
]
DEFAULT_PRINTER = PRINTERS[0]["key"]
DEFAULT_PRINTER_NAME = PRINTERS[0]["name"]

TEMPLATE_DEFAULTS = {
    "name": "",
    "description": "",
    "width_mm": "40.0",
    "height_mm": "30.0",
    "font_name": "黑体",
    "margin_mm": "1.8",
    "line_spacing_mm": "0.5",
    "font_scale": "1.0",
    "include_qr": True,
    "qr_content": "uid",
    "qr_size_mm": "0.0",
    "qr_position": "bottom_right",
    "gap_type": "unset",
    "gap_mm": "0.0",
    "show_value": True,
    "show_package": True,
    "show_stock": True,
    "show_location": True,
    "show_batch": True,
    "show_manufacturer": False,
    "show_category": False,
    "default_copies": 1,
    "is_default": False,
    "is_active": True,
}

TEMPLATE_WRITE_FIELDS = (
    "name", "description", "width_mm", "height_mm", "font_name",
    "margin_mm", "line_spacing_mm", "font_scale",
    "include_qr", "qr_content", "qr_size_mm", "qr_position",
    "gap_type", "gap_mm",
    "show_value", "show_package", "show_stock", "show_location",
    "show_batch", "show_manufacturer", "show_category",
    "default_copies", "is_default", "is_active",
)

TEMPLATES = [
    {
        "id": 1, "name": "标准模板 40×30", "description": "默认标签模板",
        "width_mm": "40.0", "height_mm": "30.0", "font_name": "黑体",
        "margin_mm": "1.8", "line_spacing_mm": "0.5", "font_scale": "1.0",
        "include_qr": True, "qr_content": "uid", "qr_size_mm": "0.0",
        "qr_position": "bottom_right", "gap_type": "unset", "gap_mm": "0.0",
        "show_value": True, "show_package": True, "show_stock": True,
        "show_location": True, "show_batch": True,
        "show_manufacturer": False, "show_category": False,
        "default_copies": 1, "is_default": True, "is_active": True,
        "created_at": "2026-10-01T09:00:00", "updated_at": "2026-11-20T10:00:00",
    },
    {
        "id": 2, "name": "小标签 30×20", "description": "小尺寸元件标签",
        "width_mm": "30.0", "height_mm": "20.0", "font_name": "宋体",
        "margin_mm": "1.2", "line_spacing_mm": "0.3", "font_scale": "0.9",
        "include_qr": True, "qr_content": "model", "qr_size_mm": "8.0",
        "qr_position": "bottom_left", "gap_type": "gap", "gap_mm": "2.0",
        "show_value": True, "show_package": False, "show_stock": True,
        "show_location": False, "show_batch": False,
        "show_manufacturer": False, "show_category": False,
        "default_copies": 2, "is_default": False, "is_active": True,
        "created_at": "2026-10-05T11:00:00", "updated_at": "2026-11-25T15:30:00",
    },
]

PRINT_RECORDS = [
    {
        "id": 1,
        "batch_id": "0b0d8d3e-6f6e-4c55-9a5b-2f7d1c8a0e11",
        "component_id": 12,
        "component_name": "贴片电阻 10kΩ",
        "component_model": "RC0603-10K",
        "component_uid": "e001a0e7-07c8-400d-863b-22ab15f605ac",
        "template_id": 2,
        "template_name": "小标签 30×20",
        "copies": 2,
        "printer_name": "P2-Y6084214929",
        "status": "success",
        "message": "已提交 2 张标签到打印机「P2-Y6084214929」。",
        "operator": "mobile",
        "created_at": "2026-12-03T10:30:00",
    },
    {
        "id": 2,
        "batch_id": "3f1c2a4b-5d6e-4f70-8a91-b2c3d4e5f601",
        "component_id": 13,
        "component_name": "电解电容 100µF",
        "component_model": "CAP-100UF-25V",
        "component_uid": "b112a0e7-18d9-411e-974c-33bc26a716bd",
        "template_id": 1,
        "template_name": "标准模板 40×30",
        "copies": 1,
        "printer_name": "P2-Y6084214929",
        "status": "success",
        "message": "已提交 1 张标签到打印机「P2-Y6084214929」。",
        "operator": "admin",
        "created_at": "2026-12-02T16:10:00",
    },
    {
        "id": 3,
        "batch_id": "7a2b9c1d-3e4f-4a5b-8c6d-7e8f9a0b1c02",
        "component_id": 14,
        "component_name": "STM32F103C8T6 最小系统板",
        "component_model": "STM32F103C8T6-CORE",
        "component_uid": "c223b0e7-29ea-422f-a85d-44cd37b827ce",
        "template_id": 1,
        "template_name": "标准模板 40×30",
        "copies": 1,
        "printer_name": "P2-Y6084214929",
        "status": "failed",
        "message": "打印过程出错：打印机离线。",
        "operator": "mobile",
        "created_at": "2026-12-01T09:05:00",
    },
]

UPLOADS = {}
CURRENT_USER = {"user": USERS[0]}

# 每个用户独立的 AI 配置（api_key 只保存在内存里，GET 不返回明文）
AI_CONFIGS = {}
AI_CONFIG_DEFAULTS = {
    "api_base_url": "",
    "api_key": "",
    "model": "",
    "is_active": True,
    "temperature": 0.3,
    "max_tokens": 800,
    "timeout": 30,
}


# ---------------------------------------------------------------------------
# 输出结构（与 api/serializers.py 对齐）
# ---------------------------------------------------------------------------


def user_payload(user: dict) -> dict:
    return {
        "id": user["id"],
        "username": user["username"],
        "email": user["email"],
        "is_staff": user["is_staff"],
        "is_superuser": user["is_superuser"],
        "is_active": user["is_active"],
        "date_joined": user["date_joined"],
        "last_login": user["last_login"],
    }


def find_category(category_id: int):
    return next((c for c in CATEGORIES if c["id"] == category_id), None)


def category_full_path(category: dict) -> str:
    names = []
    node = category
    visited = set()
    while node is not None and node["id"] not in visited:
        visited.add(node["id"])
        names.append(node["name"])
        node = find_category(node["parent_id"]) if node["parent_id"] else None
    return "/".join(reversed(names))


def category_payload(category: dict) -> dict:
    return {
        "id": category["id"],
        "name": category["name"],
        "code": category["code"],
        "parent_id": category["parent_id"],
        "full_path": category_full_path(category),
        "is_active": category["is_active"],
    }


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


def find_component(component_id: int):
    return next((c for c in COMPONENTS if c["id"] == component_id), None)


def find_component_by_uid(raw_uid: str):
    needle = (raw_uid or "").lower()
    return next((c for c in COMPONENTS if c["uid"].lower() == needle), None)


def record_payload(record: dict) -> dict:
    payload = dict(record)
    payload["record_type_display"] = RECORD_TYPE_LABELS.get(
        record["record_type"], record["record_type"])
    return payload


def _attachment_url(base_url: str, kind: str, component: dict) -> str:
    attachment = component.get(kind)
    if not attachment or not base_url:
        return None
    return "{}/media/{}/{}/{}".format(
        base_url.rstrip("/"), kind, component["id"],
        quote(attachment["filename"]),
    )


def component_payload(component: dict, base_url: str = "",
                      include_records: bool = False) -> dict:
    payload = {key: value for key, value in component.items()
               if key not in ("category_id", "records", "datasheet", "image")}
    payload["category"] = category_payload(find_category(component["category_id"]))
    payload["is_low_stock"] = component["stock_quantity"] <= component["safety_stock"]
    payload["datasheet_url"] = _attachment_url(base_url, "datasheet", component)
    payload["image_url"] = _attachment_url(base_url, "image", component)
    if include_records:
        payload["stock_records"] = [
            record_payload(record) for record in component["records"][:20]
        ]
    return payload


def _component_brief(component: dict):
    if component is None:
        return None
    return {
        "id": component["id"],
        "uid": component["uid"],
        "name": component["name"],
        "model_number": component["model_number"],
    }


def find_requisition(apply_id: int):
    return next((a for a in REQUISITIONS if a["id"] == apply_id), None)


def requisition_payload(apply_obj: dict) -> dict:
    related = find_requisition(apply_obj["related_outbound_id"]) \
        if apply_obj.get("related_outbound_id") else None
    display_no = related["apply_no"] if related is not None else apply_obj["apply_no"]
    return {
        "id": apply_obj["id"],
        "apply_no": apply_obj["apply_no"],
        "display_no": display_no,
        "kind": apply_obj["kind"],
        "status": apply_obj["status"],
        "status_display": STATUS_LABELS.get(apply_obj["status"], apply_obj["status"]),
        "applicant": apply_obj["applicant"],
        "component": _component_brief(
            find_component(apply_obj["component_id"])
            if apply_obj.get("component_id") else None),
        "custom_name": apply_obj.get("custom_name", ""),
        "custom_model": apply_obj.get("custom_model", ""),
        "quantity": apply_obj["quantity"],
        "reason": apply_obj.get("reason", ""),
        "purpose": apply_obj.get("purpose", ""),
        "related_outbound": (
            {"id": related["id"], "apply_no": related["apply_no"]}
            if related is not None else None
        ),
        "reviewer": apply_obj.get("reviewer") or None,
        "review_note": apply_obj.get("review_note", ""),
        "created_at": apply_obj["created_at"],
        "reviewed_at": apply_obj.get("reviewed_at"),
    }


def find_template(template_id: int):
    return next((t for t in TEMPLATES if t["id"] == template_id), None)


def label_template_payload(template: dict) -> dict:
    return {
        "id": template["id"],
        "name": template["name"],
        "description": template["description"],
        "width_mm": template["width_mm"],
        "height_mm": template["height_mm"],
        "font_name": template["font_name"],
        "margin_mm": template["margin_mm"],
        "line_spacing_mm": template["line_spacing_mm"],
        "font_scale": template["font_scale"],
        "include_qr": template["include_qr"],
        "qr_content": template["qr_content"],
        "qr_content_display": QR_CONTENT_LABELS.get(
            template["qr_content"], template["qr_content"]),
        "qr_size_mm": template["qr_size_mm"],
        "qr_position": template["qr_position"],
        "qr_position_display": QR_POSITION_LABELS.get(
            template["qr_position"], template["qr_position"]),
        "gap_type": template["gap_type"],
        "gap_type_display": GAP_TYPE_LABELS.get(
            template["gap_type"], template["gap_type"]),
        "gap_mm": template["gap_mm"],
        "show_value": template["show_value"],
        "show_package": template["show_package"],
        "show_stock": template["show_stock"],
        "show_location": template["show_location"],
        "show_batch": template["show_batch"],
        "show_manufacturer": template["show_manufacturer"],
        "show_category": template["show_category"],
        "default_copies": template["default_copies"],
        "is_default": template["is_default"],
        "is_active": template["is_active"],
        "created_at": template["created_at"],
        "updated_at": template["updated_at"],
    }


def print_record_payload(record: dict) -> dict:
    return {
        "id": record["id"],
        "batch_id": record["batch_id"],
        "component_id": record["component_id"],
        "component_name": record["component_name"],
        "component_model": record["component_model"],
        "component_uid": record["component_uid"],
        "template_id": record["template_id"],
        "template_name": record["template_name"],
        "copies": record["copies"],
        "printer_name": record["printer_name"],
        "status": record["status"],
        "status_display": "打印成功" if record["status"] == "success" else "打印失败",
        "message": record["message"],
        "operator": record["operator"],
        "created_at": record["created_at"],
    }


def get_default_template():
    """与 LabelTemplate.get_default 一致：启用模板中优先 is_default，再按名称。"""
    candidates = [t for t in TEMPLATES if t["is_active"]]
    candidates.sort(key=lambda t: (0 if t["is_default"] else 1, t["name"]))
    return candidates[0] if candidates else None


def _text_units(text: str) -> float:
    return sum(1.0 if ord(char) > 0x2E80 else 0.55 for char in text)


def fit_text(text: str, max_width_mm: float, font_height_mm: float) -> str:
    text = (text or "").strip()
    if not text:
        return ""
    max_units = max(1.0, max_width_mm / max(font_height_mm, 0.1))
    if _text_units(text) <= max_units:
        return text
    budget = max(0.5, max_units - 1.0)
    result, used = [], 0.0
    for char in text:
        char_units = 1.0 if ord(char) > 0x2E80 else 0.55
        if used + char_units > budget:
            break
        result.append(char)
        used += char_units
    return "".join(result).rstrip() + "…"


def _template_float(template: dict, key: str, default: float) -> float:
    try:
        return float(template.get(key, default))
    except (TypeError, ValueError):
        return default


def get_qr_content(component: dict, template: dict) -> str:
    if template["qr_content"] == "model":
        return component["model_number"] or component["uid"]
    if template["qr_content"] == "name_model":
        return "{} {}".format(component["name"], component["model_number"]).strip()
    return component["uid"]


def build_label_layout(component: dict, template: dict) -> dict:
    """按 labels/services.py::build_label_layout 的字段与单位生成版面。"""
    width = float(template["width_mm"])
    height = float(template["height_mm"])
    scale = max(0.5, height / 30.0)

    margin = _template_float(template, "margin_mm", 1.8)
    margin = min(max(margin, 0.0), width / 3.0, height / 3.0)
    line_spacing = min(max(_template_float(template, "line_spacing_mm", 0.5), 0.0), 10.0)
    font_scale = min(max(_template_float(template, "font_scale", 1.0), 0.5), 2.0)
    gap_mm = min(max(_template_float(template, "gap_mm", 0.0), 0.0), 20.0)

    base_font = max(1.6, height / 13.0) * font_scale
    name_font = base_font * 1.35
    model_font = base_font * 1.1
    body_font = base_font * 0.95

    qr_size = 0.0
    qr_gap = 1.5 * scale
    if template["include_qr"]:
        qr_setting = _template_float(template, "qr_size_mm", 0.0)
        qr_size = (
            qr_setting if qr_setting > 0
            else min(width * 0.30, height * 0.42, 14.0 * scale)
        )
        min_text_width = max(4.0, width * 0.2)
        qr_limit = width - 2 * margin - qr_gap - min_text_width
        qr_size = min(qr_size, max(0.0, qr_limit), height - 2 * margin)
        if qr_size < 1.0:
            qr_size = 0.0
    if not qr_size:
        qr_gap = 0.0

    qr_position = template["qr_position"]
    qr_on_left = qr_position in ("bottom_left", "top_left")
    qr_on_top = qr_position in ("top_left", "top_right")

    text_x = margin + (qr_size + qr_gap if qr_on_left else 0.0)
    text_width = width - 2 * margin - (qr_size + qr_gap if qr_size else 0.0)
    text_width = max(0.5, text_width)

    lines = []
    cursor = margin

    def add_line(text: str, font_height: float, line_gap: float = 1.25) -> None:
        nonlocal cursor
        text = (text or "").strip()
        if not text:
            return
        line_height = font_height * line_gap
        if cursor + line_height > height - margin + 0.01:
            return
        lines.append({
            "text": fit_text(text, text_width, font_height),
            "x": round(text_x, 2),
            "y": round(cursor, 2),
            "width": round(text_width, 2),
            "height": round(line_height, 2),
            "font_height": round(font_height, 2),
        })
        cursor += line_height + line_spacing

    add_line(component["name"], name_font, line_gap=1.2)
    add_line(component["model_number"], model_font)
    if template["show_value"] and component["value"]:
        add_line("参数：{}".format(component["value"]), body_font)
    if template["show_package"]:
        package_parts = []
        if component["package"]:
            package_parts.append(component["package"])
        package_parts.append(MOUNT_TYPE_LABELS.get(
            component["mount_type"], component["mount_type"]))
        add_line("封装：" + " · ".join(package_parts), body_font)
    if template["show_stock"]:
        add_line("库存：{} {}".format(component["stock_quantity"], component["unit"]),
                 body_font)
    if template["show_location"] and component["storage_location"]:
        add_line("位置：{}".format(component["storage_location"]), body_font)
    if template["show_batch"] and component["batch_number"]:
        add_line("批次：{}".format(component["batch_number"]), body_font)
    if template["show_manufacturer"] and component["manufacturer"]:
        add_line("厂商：{}".format(component["manufacturer"]), body_font)
    if template["show_category"] and component["category_id"]:
        category = find_category(component["category_id"])
        if category is not None:
            add_line("品类：{}".format(category["name"]), body_font)

    qr = None
    if qr_size:
        qr = {
            "content": get_qr_content(component, template),
            "x": round(margin if qr_on_left else width - margin - qr_size, 2),
            "y": round(margin if qr_on_top else height - margin - qr_size, 2),
            "size": round(qr_size, 2),
        }

    return {
        "width": round(width, 2),
        "height": round(height, 2),
        "margin": round(margin, 2),
        "line_spacing": round(line_spacing, 2),
        "gap_mm": round(gap_mm, 2),
        "lines": lines,
        "qr": qr,
    }


# ---------------------------------------------------------------------------
# 分页 / 校验辅助
# ---------------------------------------------------------------------------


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


def find_user(username: str):
    needle = (username or "").strip().lower()
    if not needle:
        return None
    return next((u for u in USERS if u["username"].lower() == needle), None)


def generate_category_code() -> str:
    """与 components/models.py::generate_category_code 一致。"""
    return "CAT-{}".format(uuid.uuid4().hex.upper())


def category_name_available(name: str, parent_id, exclude_id=None) -> bool:
    for category in CATEGORIES:
        if category["name"] != name or category["parent_id"] != parent_id:
            continue
        if exclude_id is not None and category["id"] == exclude_id:
            continue
        return False
    return True


def bulk_create_categories(parent_id, names):
    """与 components/services.py::bulk_create_categories 保持一致。"""
    normalized, seen = [], set()
    for raw in names:
        name = str(raw).strip() if raw else ""
        if not name or name in seen:
            continue
        seen.add(name)
        normalized.append(name)

    if len(normalized) > MAX_BULK_CATEGORIES:
        raise ValueError(
            "单次最多创建 {} 个品类，当前 {} 个。".format(
                MAX_BULK_CATEGORIES, len(normalized)))

    existing = {
        category["name"] for category in CATEGORIES
        if category["parent_id"] == parent_id
    }
    created, skipped, errors = [], [], []
    for name in normalized:
        if name in existing:
            skipped.append(name)
            continue
        if len(name) > 100:
            errors.append({"name": name, "message": "品类名称不能超过 100 个字符。"})
            continue
        category = {
            "id": _next_id(CATEGORIES),
            "name": name,
            "code": generate_category_code(),
            "parent_id": parent_id,
            "description": "",
            "is_active": True,
        }
        CATEGORIES.append(category)
        existing.add(name)
        created.append(category)

    return {
        "total": len(normalized),
        "created": created,
        "skipped": skipped,
        "errors": errors,
    }


def first_active_category():
    """与后端 order_by("pk").first() 一致：按主键取第一个启用品类。"""
    candidates = [c for c in CATEGORIES if c["is_active"]]
    candidates.sort(key=lambda c: c["id"])
    return candidates[0] if candidates else None


def next_apply_no(kind: str) -> str:
    base = "{}-{}-".format(KIND_PREFIX[kind], _today())
    sequences = []
    for apply_obj in REQUISITIONS:
        apply_no = apply_obj["apply_no"]
        if apply_no.startswith(base):
            try:
                sequences.append(int(apply_no.rsplit("-", 1)[1]))
            except (IndexError, ValueError):
                continue
    return "{}{:04d}".format(base, max(sequences + [0]) + 1)


def next_record_id() -> int:
    return max([r["id"] for c in COMPONENTS for r in c["records"]] + [0]) + 1


def _create_component_record(user: dict, data: dict, uid: str, initial_stock: int,
                             datasheet=None, image=None) -> dict:
    """按已校验的字段落库（含初始入库流水），返回新元件。"""
    now = _now()
    component = {
        "id": _next_id(COMPONENTS),
        "uid": uid,
        "name": data["name"],
        "model_number": data["model_number"],
        "category_id": data["category_id"],
        "manufacturer": data["manufacturer"],
        "description": data["description"],
        "package": data["package"],
        "mount_type": data["mount_type"],
        "mount_type_display": MOUNT_TYPE_LABELS[data["mount_type"]],
        "value": data["value"],
        "tolerance": data["tolerance"],
        "voltage_rating": data["voltage_rating"],
        "power_rating": data["power_rating"],
        "extra_specs": data["extra_specs"],
        "stock_quantity": 0,
        "safety_stock": data["safety_stock"],
        "unit": data["unit"],
        "storage_location": data["storage_location"],
        "batch_number": data["batch_number"],
        "reference_price": data["reference_price"],
        "supplier": data["supplier"],
        "is_active": data["is_active"],
        "created_by": user["username"],
        "created_at": now,
        "updated_at": now,
        "datasheet": datasheet,
        "image": image,
        "records": [],
    }
    COMPONENTS.append(component)

    if initial_stock:
        component["stock_quantity"] = initial_stock
        component["records"].insert(0, {
            "id": next_record_id(),
            "record_type": "IN",
            "quantity": initial_stock,
            "quantity_after": initial_stock,
            "unit_price": component["reference_price"],
            "batch_number": component["batch_number"],
            "storage_location": component["storage_location"],
            "remark": "新增元件初始入库",
            "operator": user["username"],
            "created_at": now,
        })
    return component


def component_data(fields: dict, files: dict, existing: dict = None):
    """把请求字段规整成元件字段；返回 (data, errors, initial_stock, uid)。"""
    data = {
        "name": "",
        "model_number": "",
        "category_id": None,
        "manufacturer": "",
        "description": "",
        "package": "",
        "mount_type": "SMD",
        "value": "",
        "tolerance": "",
        "voltage_rating": "",
        "power_rating": "",
        "extra_specs": {},
        "safety_stock": 0,
        "unit": "个",
        "storage_location": "",
        "batch_number": "",
        "reference_price": "0.0000",
        "supplier": "",
        "is_active": True,
    }
    datasheet = existing.get("datasheet") if existing else None
    image = existing.get("image") if existing else None
    uid = existing["uid"] if existing else str(uuid.uuid4())
    initial_stock = 0

    if existing is not None:
        for key in data:
            if key in existing:
                data[key] = existing[key]

    text_fields = (
        "name", "model_number", "manufacturer", "description", "package",
        "value", "tolerance", "voltage_rating", "power_rating", "unit",
        "storage_location", "batch_number", "supplier",
    )
    for key in text_fields:
        if key in fields:
            data[key] = _text(fields[key])

    if "category" in fields:
        category_id = _int_or_none(fields["category"])
        data["category_id"] = category_id
    if "mount_type" in fields:
        data["mount_type"] = _text(fields["mount_type"])
    if "is_active" in fields:
        data["is_active"] = _truthy(fields["is_active"])
    if "extra_specs" in fields:
        raw_specs = fields["extra_specs"]
        if isinstance(raw_specs, str):
            try:
                raw_specs = json.loads(raw_specs or "{}")
            except (TypeError, json.JSONDecodeError):
                raw_specs = None
        data["extra_specs"] = raw_specs if isinstance(raw_specs, dict) else None
    if "safety_stock" in fields:
        data["safety_stock"] = _int_or_none(fields["safety_stock"])
    if "reference_price" in fields:
        data["reference_price"] = _decimal_or_none(fields["reference_price"])

    errors = {}
    name = data["name"]
    if not name:
        errors["name"] = _json({"message": "这个字段是必填项。", "code": "required"})
    elif len(name) > 200:
        errors["name"] = _json({"message": "请确保这个值最多包含 200 个字符。",
                                "code": "max_length"})

    model_number = data["model_number"]
    if not model_number:
        errors["model_number"] = _json(
            {"message": "这个字段是必填项。", "code": "required"})
    elif len(model_number) > 100:
        errors["model_number"] = _json(
            {"message": "请确保这个值最多包含 100 个字符。", "code": "max_length"})

    category_id = data["category_id"]
    category = find_category(category_id) if category_id else None
    if not category_id:
        errors["category"] = _json({"message": "这个字段是必填项。", "code": "required"})
    elif category is None or not category["is_active"]:
        errors["category"] = _json(
            {"message": "选择一个有效的选项。该选项不可用。", "code": "invalid_choice"})

    if data["mount_type"] not in MOUNT_TYPE_LABELS:
        errors["mount_type"] = _json(
            {"message": "选择一个有效的选项。", "code": "invalid_choice"})

    if data["extra_specs"] is None:
        errors["extra_specs"] = _json({
            "message": '请输入合法的 JSON，例如 {"温度系数": "±100ppm"}',
            "code": "invalid",
        })
        data["extra_specs"] = {}

    if data["safety_stock"] is None:
        errors["safety_stock"] = _json(
            {"message": "请输入一个整数。", "code": "invalid"})
    elif data["safety_stock"] < 0:
        errors["safety_stock"] = _json(
            {"message": "请确保这个值大于或等于 0。", "code": "invalid"})

    price = data["reference_price"]
    if not isinstance(price, Decimal):
        price = _decimal_or_none(price)
    if price is None:
        errors["reference_price"] = _json(
            {"message": "请输入一个数字。", "code": "invalid"})
    elif price < 0:
        errors["reference_price"] = _json(
            {"message": "请确保这个值大于或等于 0。", "code": "invalid"})
    else:
        data["reference_price"] = _decimal_str(price, 4)

    if "uid" in fields and existing is None:
        raw_uid = str(fields.get("uid") or "").strip()
        if raw_uid:
            if not UUID_RE.match(raw_uid):
                errors["uid"] = _json(
                    {"message": "请输入一个有效的 UUID。", "code": "invalid"})
            else:
                uid = raw_uid.lower()
    if existing is None and any(
            c["uid"].lower() == uid.lower() for c in COMPONENTS):
        errors["uid"] = _json(
            {"message": "具有 唯一标识符ID 的 元件 已存在。", "code": "unique"})

    if "initial_stock" in fields and existing is None:
        raw_initial = fields.get("initial_stock")
        if raw_initial in (None, ""):
            initial_stock = 0
        else:
            initial_stock = _int_or_none(raw_initial)
        if initial_stock is None:
            errors["initial_stock"] = _json(
                {"message": "请输入一个整数。", "code": "invalid"})
        elif initial_stock < 0:
            errors["initial_stock"] = _json(
                {"message": "请确保这个值大于或等于 0。", "code": "invalid"})
        else:
            initial_stock = initial_stock or 0

    if model_number and not errors.get("__all__"):
        duplicate = next((
            c for c in COMPONENTS
            if c["model_number"] == model_number
            and c["manufacturer"] == data["manufacturer"]
            and (existing is None or c["id"] != existing["id"])
        ), None)
        if duplicate is not None:
            errors["__all__"] = _json({
                "message": "型号「{}」+ 制造商「{}」已存在，请直接编辑已有元件。".format(
                    model_number, data["manufacturer"] or "未填写"),
                "code": "invalid",
            })

    if "datasheet" in files and files["datasheet"].get("filename"):
        datasheet = files["datasheet"]
    if "image" in files and files["image"].get("filename"):
        image = files["image"]

    return data, errors, initial_stock, uid, datasheet, image


def template_data(fields: dict, existing: dict = None):
    """把请求字段规整成模板字段；返回 (data, errors)。"""
    data = dict(TEMPLATE_DEFAULTS)
    if existing is not None:
        for key in TEMPLATE_DEFAULTS:
            data[key] = existing[key]

    for key in ("name", "description", "font_name", "qr_content",
                "qr_position", "gap_type"):
        if key in fields:
            data[key] = _text(fields[key])
    for key in ("width_mm", "height_mm", "margin_mm", "line_spacing_mm",
                "font_scale", "qr_size_mm", "gap_mm"):
        if key in fields:
            number = _decimal_or_none(fields[key])
            data[key] = number if number is not None else fields[key]
    for key in ("include_qr", "show_value", "show_package", "show_stock",
                "show_location", "show_batch", "show_manufacturer",
                "show_category", "is_default", "is_active"):
        if key in fields:
            data[key] = _truthy(fields[key])
    if "default_copies" in fields:
        data["default_copies"] = _int_or_none(fields["default_copies"])

    errors = {}
    name = data["name"]
    if not name:
        errors["name"] = _json({"message": "这个字段是必填项。", "code": "required"})
    elif len(name) > 100:
        errors["name"] = _json(
            {"message": "请确保这个值最多包含 100 个字符。", "code": "max_length"})
    elif any(t["name"] == name and (existing is None or t["id"] != existing["id"])
             for t in TEMPLATES):
        errors["name"] = _json(
            {"message": "具有 模板名称 的 标签模板 已存在。", "code": "unique"})

    if len(data["font_name"]) > 50:
        errors["font_name"] = _json(
            {"message": "请确保这个值最多包含 50 个字符。", "code": "max_length"})

    decimal_rules = (
        ("width_mm", Decimal("10.0"), Decimal("300.0")),
        ("height_mm", Decimal("10.0"), Decimal("300.0")),
        ("margin_mm", Decimal("0.0"), Decimal("20.0")),
        ("line_spacing_mm", Decimal("0.0"), Decimal("10.0")),
        ("font_scale", Decimal("0.5"), Decimal("2.0")),
        ("qr_size_mm", Decimal("0.0"), Decimal("100.0")),
        ("gap_mm", Decimal("0.0"), Decimal("20.0")),
    )
    for key, minimum, maximum in decimal_rules:
        value = data[key]
        if not isinstance(value, Decimal):
            value = _decimal_or_none(value)
        if value is None:
            errors[key] = _json({"message": "请输入一个数字。", "code": "invalid"})
            continue
        if value < minimum or value > maximum:
            errors[key] = _json({
                "message": "请确保这个值位于 {} 和 {} 之间。".format(
                    minimum, maximum),
                "code": "invalid",
            })
        else:
            data[key] = _decimal_str(value, 1)

    copies = data["default_copies"]
    if not isinstance(copies, int) or isinstance(copies, bool):
        copies = _int_or_none(copies)
    if copies is None:
        errors["default_copies"] = _json(
            {"message": "请输入一个整数。", "code": "invalid"})
    elif copies < 1 or copies > 100:
        errors["default_copies"] = _json(
            {"message": "请确保这个值位于 1 和 100 之间。", "code": "invalid"})
    else:
        data["default_copies"] = copies

    if data["qr_content"] not in QR_CONTENT_LABELS:
        errors["qr_content"] = _json(
            {"message": "选择一个有效的选项。", "code": "invalid_choice"})
    if data["qr_position"] not in QR_POSITION_LABELS:
        errors["qr_position"] = _json(
            {"message": "选择一个有效的选项。", "code": "invalid_choice"})
    if data["gap_type"] not in GAP_TYPE_LABELS:
        errors["gap_type"] = _json(
            {"message": "选择一个有效的选项。", "code": "invalid_choice"})
    if data["include_qr"] and not data["qr_content"]:
        errors["qr_content"] = _json(
            {"message": "启用二维码时请选择二维码内容。", "code": "invalid"})

    return data, errors


# ---------------------------------------------------------------------------
# 最小合法 xlsx（App 只做保存/打开，这里仍生成可被 Excel 识别的文件）
# ---------------------------------------------------------------------------


def _column_letter(index: int) -> str:
    letters = ""
    while index:
        index, remainder = divmod(index - 1, 26)
        letters = chr(65 + remainder) + letters
    return letters


def _cell_xml(ref: str, value) -> str:
    if value is None:
        return ""
    if isinstance(value, bool):
        value = "是" if value else "否"
    if isinstance(value, (int, float)) and not isinstance(value, bool):
        return '<c r="{}"><v>{}</v></c>'.format(ref, value)
    text = escape(str(value))
    return ('<c r="{}" t="inlineStr"><is><t xml:space="preserve">{}</t></is></c>'
            .format(ref, text))


def build_xlsx(headers: list, rows: list, sheet_title: str = "导出数据") -> bytes:
    sheet_rows = []
    for row_index, values in enumerate([headers] + list(rows), start=1):
        cells = "".join(
            _cell_xml("{}{}".format(_column_letter(column_index), row_index), value)
            for column_index, value in enumerate(values, start=1)
        )
        sheet_rows.append('<row r="{}">{}</row>'.format(row_index, cells))

    worksheet = (
        '<?xml version="1.0" encoding="UTF-8" standalone="yes"?>'
        '<worksheet xmlns="http://schemas.openxmlformats.org/spreadsheetml/2006/main">'
        "<sheetData>{}</sheetData></worksheet>"
    ).format("".join(sheet_rows))

    workbook = (
        '<?xml version="1.0" encoding="UTF-8" standalone="yes"?>'
        '<workbook xmlns="http://schemas.openxmlformats.org/spreadsheetml/2006/main" '
        'xmlns:r="http://schemas.openxmlformats.org/officeDocument/2006/relationships">'
        '<sheets><sheet name="{}" sheetId="1" r:id="rId1"/></sheets></workbook>'
    ).format(escape(sheet_title))

    content_types = (
        '<?xml version="1.0" encoding="UTF-8" standalone="yes"?>'
        '<Types xmlns="http://schemas.openxmlformats.org/package/2006/content-types">'
        '<Default Extension="rels" ContentType="application/vnd.openxmlformats-package.relationships+xml"/>'
        '<Default Extension="xml" ContentType="application/xml"/>'
        '<Override PartName="/xl/workbook.xml" ContentType="application/vnd.openxmlformats-officedocument.spreadsheetml.sheet.main+xml"/>'
        '<Override PartName="/xl/worksheets/sheet1.xml" ContentType="application/vnd.openxmlformats-officedocument.spreadsheetml.worksheet+xml"/>'
        '<Override PartName="/xl/styles.xml" ContentType="application/vnd.openxmlformats-officedocument.spreadsheetml.styles+xml"/>'
        "</Types>"
    )
    root_rels = (
        '<?xml version="1.0" encoding="UTF-8" standalone="yes"?>'
        '<Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships">'
        '<Relationship Id="rId1" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/officeDocument" Target="xl/workbook.xml"/>'
        "</Relationships>"
    )
    workbook_rels = (
        '<?xml version="1.0" encoding="UTF-8" standalone="yes"?>'
        '<Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships">'
        '<Relationship Id="rId1" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/worksheet" Target="worksheets/sheet1.xml"/>'
        '<Relationship Id="rId2" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/styles" Target="styles.xml"/>'
        "</Relationships>"
    )
    styles = (
        '<?xml version="1.0" encoding="UTF-8" standalone="yes"?>'
        '<styleSheet xmlns="http://schemas.openxmlformats.org/spreadsheetml/2006/main">'
        '<fonts count="1"><font><sz val="11"/><name val="Microsoft YaHei"/></font></fonts>'
        '<fills count="1"><fill><patternFill patternType="none"/></fill></fills>'
        '<borders count="1"><border/></borders>'
        '<cellStyleXfs count="1"><xf numFmtId="0" fontId="0" fillId="0" borderId="0"/></cellStyleXfs>'
        '<cellXfs count="1"><xf numFmtId="0" fontId="0" fillId="0" borderId="0" xfId="0"/></cellXfs>'
        '<cellStyles count="1"><cellStyle name="Normal" xfId="0" builtinId="0"/></cellStyles>'
        "</styleSheet>"
    )

    buffer = io.BytesIO()
    with zipfile.ZipFile(buffer, "w", zipfile.ZIP_DEFLATED) as archive:
        archive.writestr("[Content_Types].xml", content_types)
        archive.writestr("_rels/.rels", root_rels)
        archive.writestr("xl/workbook.xml", workbook)
        archive.writestr("xl/_rels/workbook.xml.rels", workbook_rels)
        archive.writestr("xl/styles.xml", styles)
        archive.writestr("xl/worksheets/sheet1.xml", worksheet)
    return buffer.getvalue()


# ---------------------------------------------------------------------------
# multipart/form-data 最小解析（元件附件上传）
# ---------------------------------------------------------------------------


def _parse_disposition(value: str) -> dict:
    params = {}
    for match in re.finditer(r'(\w+)\s*=\s*"([^"]*)"', value or ""):
        params[match.group(1).lower()] = match.group(2)
    return params


def parse_multipart(raw: bytes, boundary: str):
    delimiter = b"--" + boundary.encode("utf-8")
    fields, files = {}, {}
    for part in raw.split(delimiter)[1:]:
        if part.startswith(b"--"):
            break
        if part.startswith(b"\r\n"):
            part = part[2:]
        if part.endswith(b"\r\n"):
            part = part[:-2]
        head, separator, content = part.partition(b"\r\n\r\n")
        if not separator:
            continue
        name, filename, content_type = None, None, "application/octet-stream"
        for line in head.decode("utf-8", "replace").split("\r\n"):
            if line.lower().startswith("content-disposition:"):
                params = _parse_disposition(line.split(":", 1)[1])
                name = params.get("name")
                filename = params.get("filename")
            elif line.lower().startswith("content-type:"):
                content_type = line.split(":", 1)[1].strip()
        if not name:
            continue
        if filename is not None:
            files[name] = {
                "filename": filename,
                "content_type": content_type,
                "data": content,
            }
        else:
            fields[name] = content.decode("utf-8", "replace")
    return fields, files


# ---------------------------------------------------------------------------
# 批量导入（CSV / 最小 xlsx 解析）
# ---------------------------------------------------------------------------


class ImportFileError(Exception):
    """文件本身无法解析（格式/表头/行数），message 可直接展示。"""


def _normalize_header(value) -> str:
    return re.sub(r"\s+", "", str(value or "")).replace("／", "/")


def _canonical_header(value):
    header = _normalize_header(value)
    if header in IMPORT_HEADERS:
        return header
    return HEADER_ALIASES.get(header) or HEADER_ALIASES.get(header.lower())


def _read_csv_rows(data: bytes) -> list:
    """UTF-8（含 BOM）优先，兼容 GBK，与后端 _read_rows 一致。"""
    for encoding in ("utf-8-sig", "gbk"):
        try:
            text = data.decode(encoding)
            break
        except UnicodeDecodeError:
            continue
    else:
        raise ImportFileError("CSV 文件请使用 UTF-8 或 GBK 编码。")
    return list(csv.reader(io.StringIO(text)))


def _column_index(letters: str) -> int:
    index = 0
    for char in letters.upper():
        if "A" <= char <= "Z":
            index = index * 26 + (ord(char) - 64)
    return index


def _xlsx_cell_value(cell, shared_strings: list) -> str:
    cell_type = cell.get("t") or ""
    if cell_type == "inlineStr":
        return "".join(
            node.text or "" for node in cell.iter() if node.tag.endswith("}t"))
    value_node = next(
        (node for node in cell if node.tag.endswith("}v")), None)
    text = value_node.text if value_node is not None and value_node.text else ""
    if cell_type == "s":
        try:
            return shared_strings[int(text)]
        except (IndexError, ValueError):
            return ""
    if cell_type == "b":
        return "TRUE" if text == "1" else "FALSE"
    return text


def _read_xlsx_rows(data: bytes) -> list:
    """最小 xlsx 解析：支持 inlineStr / sharedStrings / 数字单元格。"""
    try:
        with zipfile.ZipFile(io.BytesIO(data)) as archive:
            names = archive.namelist()
            shared_strings = []
            if "xl/sharedStrings.xml" in names:
                root = ET.fromstring(archive.read("xl/sharedStrings.xml"))
                for item in root:
                    if not item.tag.endswith("}si"):
                        continue
                    shared_strings.append("".join(
                        node.text or "" for node in item.iter()
                        if node.tag.endswith("}t")))
            sheet_names = [
                name for name in names
                if name.startswith("xl/worksheets/") and name.endswith(".xml")
            ]
            if not sheet_names:
                raise ImportFileError("Excel 文件缺少工作表。")
            sheet_name = (
                "xl/worksheets/sheet1.xml"
                if "xl/worksheets/sheet1.xml" in sheet_names
                else sorted(sheet_names)[0]
            )
            root = ET.fromstring(archive.read(sheet_name))
    except ImportFileError:
        raise
    except (zipfile.BadZipFile, KeyError, ET.ParseError, OSError) as exc:
        raise ImportFileError("无法读取 Excel 文件：{}".format(exc)) from exc

    rows = []
    for row_node in root.iter():
        if not row_node.tag.endswith("}row"):
            continue
        cells = {}
        for cell in row_node:
            if not cell.tag.endswith("}c"):
                continue
            ref = cell.get("r") or ""
            match = re.match(r"([A-Za-z]+)", ref)
            if match:
                column = _column_index(match.group(1))
            else:
                column = (max(cells) + 1) if cells else 1
            cells[column] = _xlsx_cell_value(cell, shared_strings)
        if cells:
            rows.append([cells.get(i, "") for i in range(1, max(cells) + 1)])
        else:
            rows.append([])
    return rows


def _parse_import_table(filename: str, data: bytes) -> list:
    name = (filename or "").lower()
    if name.endswith(".csv"):
        rows = _read_csv_rows(data)
    elif name.endswith(".xlsx"):
        rows = _read_xlsx_rows(data)
    else:
        raise ImportFileError("仅支持 .xlsx 或 .csv 文件。")

    if not rows:
        raise ImportFileError("文件是空的。")

    headers = [_canonical_header(cell) for cell in rows[0]]
    if not any(headers):
        raise ImportFileError("第一行必须是表头。")

    missing = [name for name in ("元件名称", "型号/料号") if name not in headers]
    if "品类" not in headers and "品类编码" not in headers:
        missing.append("品类（或品类编码）")
    if missing:
        raise ImportFileError("缺少表头：" + "、".join(missing))
    if len(headers) != len(set(headers)):
        raise ImportFileError("表头存在重复列，请检查文件。")

    data_rows = []
    for raw_row in rows[1:]:
        if all(_text(cell) == "" for cell in raw_row):
            continue
        data_rows.append(dict(zip(headers, raw_row)))

    if not data_rows:
        raise ImportFileError("没有找到可导入的数据行。")
    if len(data_rows) > MAX_IMPORT_ROWS:
        raise ImportFileError(
            "单次最多导入 {} 行，当前文件有 {} 行。".format(
                MAX_IMPORT_ROWS, len(data_rows)))
    return data_rows


def _category_indexes():
    categories = [c for c in CATEGORIES if c["is_active"]]
    by_code = {c["code"]: c for c in categories}
    by_path, by_name, duplicate_names = {}, {}, set()
    for category in categories:
        by_path[category_full_path(category)] = category
        if category["name"] in by_name:
            duplicate_names.add(category["name"])
        else:
            by_name[category["name"]] = category
    for name in duplicate_names:
        by_name.pop(name, None)
    return by_code, by_path, by_name


def _resolve_import_category(row: dict, indexes):
    by_code, by_path, by_name = indexes
    code = _text(row.get("品类编码"))
    if code:
        category = by_code.get(code)
        if category is None:
            return None, "品类编码「{}」不存在".format(code)
        return category, None

    path = _text(row.get("品类")).replace("\\", "/")
    if not path:
        return None, "品类为空，请填写品类完整路径或品类编码"
    path = "/".join(part.strip() for part in path.split("/") if part.strip())
    category = by_path.get(path)
    if category is not None:
        return category, None
    category = by_name.get(path)
    if category is not None:
        return category, None
    return None, "品类「{}」不存在（若名称不唯一，请填写完整路径）".format(path)


def _import_mount_type(value) -> str:
    text = _text(value).upper()
    if not text:
        return "SMD"
    for key, code in MOUNT_TYPE_ALIASES.items():
        if key.upper() == text:
            return code
    return text


def _import_row_fields(row: dict, category: dict) -> dict:
    return {
        "uid": _text(row.get("UID")),
        "name": _text(row.get("元件名称")),
        "model_number": _text(row.get("型号/料号")),
        "category": category["id"],
        "manufacturer": _text(row.get("制造商")),
        "description": _text(row.get("描述")),
        "package": _text(row.get("封装")),
        "mount_type": _import_mount_type(row.get("安装方式")),
        "value": _text(row.get("参数值")),
        "tolerance": _text(row.get("精度/容差")),
        "voltage_rating": _text(row.get("额定电压")),
        "power_rating": _text(row.get("额定功率")),
        "extra_specs": _text(row.get("扩展参数")) or "{}",
        "safety_stock": _text(row.get("安全库存")) or 0,
        "unit": _text(row.get("单位")) or "个",
        "storage_location": _text(row.get("存放位置")),
        "batch_number": _text(row.get("批次号")),
        "reference_price": _text(row.get("参考单价")) or "0.0000",
        "supplier": _text(row.get("供应商")),
        "is_active": True,
        "initial_stock": _text(row.get("初始库存")) or 0,
    }


def _format_import_errors(field_errors: dict) -> str:
    parts = []
    for field, items in field_errors.items():
        label = IMPORT_FIELD_LABELS.get(field, field)
        for item in items:
            parts.append("{}：{}".format(label, item.get("message", "")))
    return "；".join(parts)[:500]


def import_components(uploaded: dict, user: dict) -> dict:
    """逐行导入元件；每行独立，返回 {total, created, failed, errors...}。"""
    rows = _parse_import_table(
        uploaded.get("filename", ""), uploaded.get("data") or b"")
    indexes = _category_indexes()

    created = 0
    errors = []
    for row_number, row in enumerate(rows, start=2):
        name = _text(row.get("元件名称"))
        model_number = _text(row.get("型号/料号"))
        category, error = _resolve_import_category(row, indexes)
        if error:
            errors.append({
                "row": row_number,
                "message": error,
                "name": name,
                "model_number": model_number,
            })
            continue

        data, field_errors, initial_stock, uid, _datasheet, _image = \
            component_data(_import_row_fields(row, category), {})
        if field_errors:
            errors.append({
                "row": row_number,
                "message": _format_import_errors(field_errors),
                "name": name,
                "model_number": model_number,
            })
            continue

        _create_component_record(user, data, uid, initial_stock)
        created += 1

    failed = len(errors)
    return {
        "total": len(rows),
        "created": created,
        "failed": failed,
        "errors": errors[:MAX_IMPORT_ERRORS],
        "errors_truncated": failed > MAX_IMPORT_ERRORS,
    }


class RequestBody:
    def __init__(self):
        self.fields = {}
        self.files = {}
        self.invalid = False


ROUTES = [
    (re.compile(r"^/api/v1/$"), {"GET": "api_root"}),
    (re.compile(r"^/api/v1/auth/login/$"), {"POST": "login"}),
    (re.compile(r"^/api/v1/auth/logout/$"), {"POST": "logout"}),
    (re.compile(r"^/api/v1/auth/me/$"), {"GET": "me"}),
    (re.compile(r"^/api/v1/dashboard/$"), {"GET": "dashboard"}),
    (re.compile(r"^/api/v1/users/$"), {"GET": "user_list", "POST": "user_list"}),
    (re.compile(r"^/api/v1/users/superuser/$"), {"POST": "superuser_create"}),
    (re.compile(r"^/api/v1/categories/$"), {"GET": "category_list"}),
    (re.compile(r"^/api/v1/categories/create/$"), {"POST": "category_create"}),
    (re.compile(r"^/api/v1/categories/bulk-create/$"),
     {"POST": "category_bulk_create"}),
    (re.compile(r"^/api/v1/categories/(\d+)/$"), {"GET": "category_detail"}),
    (re.compile(r"^/api/v1/categories/(\d+)/edit/$"),
     {"POST": "category_edit", "PUT": "category_edit", "PATCH": "category_edit"}),
    (re.compile(r"^/api/v1/categories/(\d+)/delete/$"),
     {"POST": "category_delete", "DELETE": "category_delete"}),
    (re.compile(r"^/api/v1/components/$"), {"GET": "component_list"}),
    (re.compile(r"^/api/v1/components/create/$"), {"POST": "component_create"}),
    (re.compile(r"^/api/v1/components/import/template/$"),
     {"GET": "component_import_template"}),
    (re.compile(r"^/api/v1/components/import/$"), {"POST": "component_import"}),
    (re.compile(r"^/api/v1/components/bulk-delete/$"),
     {"POST": "component_bulk_delete", "DELETE": "component_bulk_delete"}),
    (re.compile(r"^/api/v1/components/uid/([^/]+)/$"), {"GET": "component_by_uid"}),
    (re.compile(r"^/api/v1/components/(\d+)/$"), {"GET": "component_detail"}),
    (re.compile(r"^/api/v1/components/(\d+)/edit/$"),
     {"POST": "component_edit", "PUT": "component_edit", "PATCH": "component_edit"}),
    (re.compile(r"^/api/v1/components/(\d+)/delete/$"),
     {"POST": "component_delete", "DELETE": "component_delete"}),
    (re.compile(r"^/api/v1/components/(\d+)/stock-records/$"),
     {"GET": "component_stock_records"}),
    (re.compile(r"^/api/v1/components/(\d+)/stock/$"), {"POST": "component_stock"}),
    (re.compile(r"^/api/v1/components/(\d+)/label-preview/$"),
     {"GET": "component_label_preview"}),
    (re.compile(r"^/api/v1/requisitions/(inbound|outbound|damage)/$"),
     {"GET": "requisition_list", "POST": "requisition_list"}),
    (re.compile(r"^/api/v1/requisitions/(inbound|outbound|damage)/(\d+)/$"),
     {"GET": "requisition_detail"}),
    (re.compile(r"^/api/v1/requisitions/(inbound|outbound|damage)/(\d+)/cancel/$"),
     {"POST": "requisition_cancel"}),
    (re.compile(r"^/api/v1/requisitions/(inbound|outbound|damage)/(\d+)/review/$"),
     {"POST": "requisition_review"}),
    (re.compile(r"^/api/v1/labels/printers/$"), {"GET": "label_printers"}),
    (re.compile(r"^/api/v1/labels/templates/$"), {"GET": "template_list"}),
    (re.compile(r"^/api/v1/labels/templates/create/$"), {"POST": "template_create"}),
    (re.compile(r"^/api/v1/labels/templates/(\d+)/$"), {"GET": "template_detail"}),
    (re.compile(r"^/api/v1/labels/templates/(\d+)/edit/$"),
     {"POST": "template_edit", "PUT": "template_edit", "PATCH": "template_edit"}),
    (re.compile(r"^/api/v1/labels/templates/(\d+)/toggle/$"), {"POST": "template_toggle"}),
    (re.compile(r"^/api/v1/labels/print/$"), {"POST": "label_print"}),
    (re.compile(r"^/api/v1/labels/history/export/$"), {"GET": "label_history_export"}),
    (re.compile(r"^/api/v1/labels/history/$"), {"GET": "label_history"}),
    (re.compile(r"^/api/v1/labels/export/components/$"),
     {"GET": "label_export_components"}),
    (re.compile(r"^/api/v1/ai/config/$"),
     {"GET": "ai_config", "POST": "ai_config", "PUT": "ai_config", "PATCH": "ai_config"}),
    (re.compile(r"^/api/v1/ai/chat/$"), {"POST": "ai_chat"}),
    (re.compile(r"^/media/(datasheet|image)/(\d+)/[^/]*$"), {"GET": "media_file"}),
]

ENDPOINT_INDEX = {
    "dashboard": "/api/v1/dashboard/",
    "users": "/api/v1/users/",
    "superusers": "/api/v1/users/superuser/",
    "categories": "/api/v1/categories/",
    "category_create": "/api/v1/categories/create/",
    "category_bulk_create": "/api/v1/categories/bulk-create/",
    "category_detail": "/api/v1/categories/{id}/",
    "category_edit": "/api/v1/categories/{id}/edit/",
    "category_delete": "/api/v1/categories/{id}/delete/",
    "components": "/api/v1/components/",
    "component_create": "/api/v1/components/create/",
    "component_import": "/api/v1/components/import/",
    "component_import_template": "/api/v1/components/import/template/",
    "component_bulk_delete": "/api/v1/components/bulk-delete/",
    "component_detail": "/api/v1/components/{id}/",
    "component_edit": "/api/v1/components/{id}/edit/",
    "component_delete": "/api/v1/components/{id}/delete/",
    "component_by_uid": "/api/v1/components/uid/{uid}/",
    "component_stock_records": "/api/v1/components/{id}/stock-records/",
    "component_stock": "/api/v1/components/{id}/stock/",
    "component_label_preview": "/api/v1/components/{id}/label-preview/",
    "requisitions": "/api/v1/requisitions/{kind}/",
    "requisition_detail": "/api/v1/requisitions/{kind}/{id}/",
    "requisition_cancel": "/api/v1/requisitions/{kind}/{id}/cancel/",
    "requisition_review": "/api/v1/requisitions/{kind}/{id}/review/",
    "label_printers": "/api/v1/labels/printers/",
    "label_templates": "/api/v1/labels/templates/",
    "label_template_create": "/api/v1/labels/templates/create/",
    "label_template_detail": "/api/v1/labels/templates/{id}/",
    "label_template_edit": "/api/v1/labels/templates/{id}/edit/",
    "label_template_toggle": "/api/v1/labels/templates/{id}/toggle/",
    "label_print": "/api/v1/labels/print/",
    "label_history": "/api/v1/labels/history/",
    "label_export_components": "/api/v1/labels/export/components/",
    "label_export_history": "/api/v1/labels/history/export/",
    "ai_config": "/api/v1/ai/config/",
    "ai_chat": "/api/v1/ai/chat/",
}


def ai_config_for(user: dict) -> dict:
    config = AI_CONFIGS.get(user["id"])
    if config is None:
        config = dict(AI_CONFIG_DEFAULTS)
        AI_CONFIGS[user["id"]] = config
    return config


def ai_configured(config: dict) -> bool:
    return bool(
        config.get("is_active")
        and str(config.get("api_base_url") or "").strip()
        and str(config.get("model") or "").strip()
    )


def ai_config_payload(config: dict) -> dict:
    return {
        "configured": ai_configured(config),
        "api_base_url": config.get("api_base_url", ""),
        "model": config.get("model", ""),
        "has_key": bool(config.get("api_key")),
        "is_active": bool(config.get("is_active")),
        "temperature": config.get("temperature", 0.3),
        "max_tokens": config.get("max_tokens", 800),
        "timeout": config.get("timeout", 30),
    }


def build_ai_answer(message: str, history: list, config: dict) -> str:
    """不调用外部模型的本地演示回答；尽量引用真实库存数据，便于 App 联调。"""
    active = [c for c in COMPONENTS if c.get("is_active")]
    low = [c for c in active if c["stock_quantity"] <= c["safety_stock"]]
    out = [c for c in active if c["stock_quantity"] <= 0]
    parts = [
        "（本地 mock AI 演示，未连接外部模型）当前启用元件 {} 个，"
        "低库存 {} 个，缺货 {} 个。".format(len(active), len(low), len(out))
    ]
    lowered = message.lower()
    tokens = [token for token in re.split(r"[\s，。？！,?！；;]+", lowered) if len(token) >= 2]
    matches = []
    for component in active:
        haystack = "{} {}".format(
            component.get("name", ""), component.get("model_number", "")).lower()
        if any(token in haystack for token in tokens):
            matches.append(component)
    if matches:
        lines = []
        for component in matches[:3]:
            lines.append("{}（{}）：当前库存 {} {}".format(
                component["name"], component["model_number"],
                component["stock_quantity"], component["unit"]))
        parts.append("匹配到的元件：" + "；".join(lines) + "。")

    if any(keyword in message for keyword in ("低库存", "补货", "建议", "快用完")):
        if low:
            names = ["{} {}（库存 {}）".format(
                item["name"], item["model_number"], item["stock_quantity"])
                for item in low[:5]]
            parts.append("建议优先补充：" + "、".join(names) + "。")
        else:
            parts.append("当前没有低库存元件。")
    if "缺货" in message or "用完" in message:
        if out:
            names = ["{} {}".format(item["name"], item["model_number"])
                     for item in out[:5]]
            parts.append("当前缺货：" + "、".join(names) + "。")
        else:
            parts.append("当前没有缺货元件。")
    if "bom" in lowered:
        parts.append("本地 mock 未实现 BOM 接口，无法分析 BOM 缺口；真实后端会由服务端附带最近 3 个 BOM 的缺口上下文。")
    if history:
        parts.append("本次请求已携带历史消息 {} 条。".format(len(history)))
    return "\n".join(parts)


class Handler(BaseHTTPRequestHandler):
    protocol_version = "HTTP/1.1"
    server_version = "ECIMS-Mock/2.1"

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

    def send_bytes(self, status: int, body: bytes, content_type: str,
                   extra_headers: dict = None) -> None:
        self.send_response(status)
        self.send_header("Content-Type", content_type)
        self.send_header("Content-Length", str(len(body)))
        for key, value in (extra_headers or {}).items():
            self.send_header(key, value)
        self.end_headers()
        self.wfile.write(body)

    def error(self, status: int, detail: str, code: str = None, **extra) -> None:
        payload = {"detail": detail}
        if code:
            payload["code"] = code
        payload.update(extra)
        if status == 401:
            self.send_response(401)
            body = json.dumps(payload, ensure_ascii=False).encode("utf-8")
            self.send_header("Content-Type", "application/json; charset=utf-8")
            self.send_header("Content-Length", str(len(body)))
            self.send_header("WWW-Authenticate", "Bearer")
            self.end_headers()
            self.wfile.write(body)
            return
        self.send_json(status, payload)

    def validation_error(self, errors: dict, detail: str = "参数校验失败。") -> None:
        self.error(400, detail, "validation_error", errors=errors)

    def forbidden(self, detail: str = "无权执行该操作。") -> None:
        self.error(403, detail, "forbidden")

    def method_not_allowed(self, allow: str) -> None:
        self.send_response(405)
        body = json.dumps(
            {"detail": "不支持的请求方法。", "code": "method_not_allowed"},
            ensure_ascii=False).encode("utf-8")
        self.send_header("Content-Type", "application/json; charset=utf-8")
        self.send_header("Content-Length", str(len(body)))
        self.send_header("Allow", allow)
        self.end_headers()
        self.wfile.write(body)

    def parse_body(self) -> RequestBody:
        if self._body is not None:
            return self._body
        body = RequestBody()
        self._body = body
        raw_content_type = self.headers.get("Content-Type") or ""
        content_type = raw_content_type.lower()
        raw = self._raw
        if not raw:
            return body
        if "multipart/form-data" in content_type:
            # boundary 区分大小写，必须从原始 Content-Type 中提取
            match = re.search(r'boundary="?([^";]+)"?', raw_content_type)
            if not match:
                body.invalid = True
                return body
            fields, files = parse_multipart(raw, match.group(1).strip())
            body.fields, body.files = fields, files
            return body
        if "application/json" in content_type:
            try:
                data = json.loads(raw.decode("utf-8"))
            except (UnicodeDecodeError, json.JSONDecodeError):
                body.invalid = True
                return body
            if not isinstance(data, dict):
                body.invalid = True
                return body
            body.fields = data
            return body
        try:
            text = raw.decode("utf-8")
        except UnicodeDecodeError:
            body.invalid = True
            return body
        body.fields = {
            key: values[-1] for key, values in
            parse_qs(text, keep_blank_values=True).items()
        }
        return body

    def fields_or_error(self):
        body = self.parse_body()
        if body.invalid:
            self.error(400, "请求体必须是合法的 JSON 对象。", "invalid_json")
            return None
        return body.fields

    # ---------------------------------------------------------------- 认证
    def authorized(self) -> bool:
        header = self.headers.get("Authorization") or ""
        parts = header.split(" ", 1)
        if len(parts) != 2:
            return False
        return parts[0].lower() in ("bearer", "token") and parts[1].strip() == TOKEN

    def current_user(self) -> dict:
        override = (self.headers.get("X-Mock-User") or "").strip()
        if override:
            user = find_user(override)
            if user is not None:
                return user
        return CURRENT_USER["user"]

    def require_auth(self):
        if self.authorized():
            return self.current_user()
        self.error(401, "未登录或令牌无效，请重新登录。", "unauthorized")
        return None

    def require_superuser(self, detail: str):
        user = self.require_auth()
        if user is None:
            return None
        if not user["is_superuser"]:
            self.forbidden(detail)
            return None
        return user

    def is_approver(self, user: dict) -> bool:
        return bool(user["is_staff"] or user["is_superuser"])

    def base_url(self) -> str:
        host = self.headers.get("Host") or "127.0.0.1:{}".format(
            self.server.server_port)
        return "http://{}".format(host)

    # ---------------------------------------------------------------- 路由
    def do_GET(self):
        self.dispatch("GET")

    def do_POST(self):
        self.dispatch("POST")

    def do_PUT(self):
        self.dispatch("PUT")

    def do_PATCH(self):
        self.dispatch("PATCH")

    def do_DELETE(self):
        self.dispatch("DELETE")

    def dispatch(self, method: str) -> None:
        self.method = method
        self._body = None
        parsed = urlparse(self.path)
        path = parsed.path
        query = parse_qs(parsed.query)
        try:
            length = int(self.headers.get("Content-Length") or 0)
        except (TypeError, ValueError):
            length = 0
        self._raw = self.rfile.read(length) if length > 0 else b""

        with STATE_LOCK:
            for pattern, methods in ROUTES:
                match = pattern.match(path)
                if not match:
                    continue
                handler = methods.get(method)
                if handler is None:
                    return self.method_not_allowed(", ".join(methods))
                return getattr(self, handler)(match, query)
            self.error(404, "接口不存在。", "not_found")

    # ---------------------------------------------------------------- 接口索引
    def api_root(self, match, query) -> None:
        self.send_json(200, {
            "version": "v1",
            "authentication": {
                "login": "/api/v1/auth/login/",
                "logout": "/api/v1/auth/logout/",
                "me": "/api/v1/auth/me/",
                "header": "Authorization: Bearer <token>",
            },
            "endpoints": ENDPOINT_INDEX,
        })

    # ---------------------------------------------------------------- 认证
    def login(self, match, query) -> None:
        fields = self.fields_or_error()
        if fields is None:
            return
        username = (fields.get("username") or "").strip() \
            if isinstance(fields.get("username"), str) else ""
        password = fields.get("password") or ""
        if not username or not password:
            return self.error(400, "请填写用户名和密码。", "missing_credentials")

        user = find_user(username)
        if user is None:
            if str(password) != PASSWORD:
                return self.error(401, "用户名或密码错误。", "invalid_credentials")
            # 保持旧版 mock 的「任意用户名都能完整演示」行为
            user = {
                "id": _next_id(USERS),
                "username": username,
                "email": "{}@example.com".format(username),
                "is_staff": True,
                "is_superuser": True,
                "is_active": True,
                "date_joined": _now(),
                "last_login": _now(),
                "password": PASSWORD,
            }
            USERS.append(user)
        else:
            # mock 统一规则：123456 永远可用；新建用户也可用自己设置的密码
            if str(password) not in (PASSWORD, user.get("password", PASSWORD)):
                return self.error(401, "用户名或密码错误。", "invalid_credentials")
            user["last_login"] = _now()
        CURRENT_USER["user"] = user

        self.send_json(200, {
            "token": TOKEN,
            "token_type": "Bearer",
            "expires_at": EXPIRES_AT,
            "user": user_payload(user),
        })

    def logout(self, match, query) -> None:
        if self.require_auth() is None:
            return
        self.send_json(200, {"detail": "已退出登录。"})

    def me(self, match, query) -> None:
        user = self.require_auth()
        if user is None:
            return
        self.send_json(200, user_payload(user))

    # ---------------------------------------------------------------- AI 助手
    def ai_config(self, match, query) -> None:
        user = self.require_auth()
        if user is None:
            return
        config = ai_config_for(user)
        if self.method == "GET":
            self.send_json(200, ai_config_payload(config))
            return
        fields = self.fields_or_error()
        if fields is None:
            return

        candidate = dict(config)
        errors = {}
        if "api_base_url" in fields:
            base = _text(fields.get("api_base_url")).rstrip("/")
            if base and not (base.startswith("http://") or base.startswith("https://")):
                errors["api_base_url"] = _json({
                    "message": "接口地址必须以 http:// 或 https:// 开头。",
                    "code": "invalid",
                })
            candidate["api_base_url"] = base
        if "model" in fields:
            candidate["model"] = _text(fields.get("model"))
        if "api_key" in fields:
            key = _text(fields.get("api_key"))
            if key:
                candidate["api_key"] = key
        if _truthy(fields.get("clear_key")):
            candidate["api_key"] = ""
        if "is_active" in fields:
            candidate["is_active"] = _truthy(fields.get("is_active"))

        number_rules = (
            ("temperature", 0.0, 2.0, float, "请输入 0 到 2 之间的数字。"),
            ("max_tokens", 1, 4000, int, "请输入 1 到 4000 之间的整数。"),
            ("timeout", 1, 120, int, "请输入 1 到 120 之间的整数。"),
        )
        for key, minimum, maximum, cast, message in number_rules:
            if key not in fields:
                continue
            try:
                value = cast(str(fields.get(key)).strip())
            except (TypeError, ValueError):
                errors[key] = _json({"message": message, "code": "invalid"})
                continue
            if value < minimum or value > maximum:
                errors[key] = _json({"message": message, "code": "invalid"})
            else:
                candidate[key] = value

        if candidate.get("is_active"):
            if not candidate.get("api_base_url") and "api_base_url" not in errors:
                errors["api_base_url"] = _json({
                    "message": "启用时需要填写接口地址。", "code": "required"})
            if not candidate.get("model") and "model" not in errors:
                errors["model"] = _json({
                    "message": "启用时需要填写模型。", "code": "required"})
        if errors:
            self.validation_error(errors)
            return

        AI_CONFIGS[user["id"]] = candidate
        self.send_json(200, ai_config_payload(candidate))

    def ai_chat(self, match, query) -> None:
        user = self.require_auth()
        if user is None:
            return
        fields = self.fields_or_error()
        if fields is None:
            return
        message = fields.get("message")
        if not isinstance(message, str) or not message.strip():
            self.error(400, "请提供 message。", "no_message")
            return
        if len(message) > 4000:
            self.error(502, "问题过长，当前实现直接返回 ai_error。", "ai_error")
            return
        config = ai_config_for(user)
        if not ai_configured(config):
            self.error(503, "当前账号未配置可用的 AI 接口。", "ai_not_configured")
            return
        if str(config.get("model", "")).lower() == "fail":
            self.error(502, "模拟 AI 服务调用失败。", "ai_error")
            return
        raw_history = fields.get("history") or []
        history = []
        if isinstance(raw_history, list):
            for item in raw_history[-20:]:
                if (isinstance(item, dict)
                        and item.get("role") in ("user", "assistant")
                        and _text(item.get("content"))):
                    history.append(item)
        answer = build_ai_answer(message, history, config)
        prompt_tokens = len(message) + sum(len(_text(item.get("content"))) for item in history)
        self.send_json(200, {
            "answer": answer,
            "model": config.get("model", ""),
            "usage": {
                "prompt_tokens": prompt_tokens,
                "completion_tokens": max(1, len(answer) // 2),
            },
        })

    # ---------------------------------------------------------------- 概览 / 用户
    def dashboard(self, match, query) -> None:
        user = self.require_auth()
        if user is None:
            return
        managed_users = []
        if user["is_superuser"]:
            recent = sorted(
                USERS,
                key=lambda item: (item["date_joined"], item["id"]),
                reverse=True,
            )[:10]
            managed_users = [user_payload(item) for item in recent]
        self.send_json(200, {
            "user_count": len(USERS),
            "managed_users": managed_users,
        })

    def user_list(self, match, query) -> None:
        user = self.require_superuser("只有超级用户可以查看或创建用户。")
        if user is None:
            return
        if self.method == "POST":
            return self.create_user(superuser=False)
        recent = sorted(
            USERS,
            key=lambda item: (item["date_joined"], item["id"]),
            reverse=True,
        )
        self.send_json(200, paginate(
            [user_payload(item) for item in recent], query))

    def superuser_create(self, match, query) -> None:
        user = self.require_superuser("只有超级用户可以创建超级用户。")
        if user is None:
            return
        return self.create_user(superuser=True)

    def create_user(self, superuser: bool) -> None:
        fields = self.fields_or_error()
        if fields is None:
            return
        username = fields.get("username")
        username = username.strip() if isinstance(username, str) else ""
        email = fields.get("email")
        email = email.strip() if isinstance(email, str) else ""
        password = str(fields.get("password1") or fields.get("password") or "")
        password2 = str(
            fields.get("password2") or fields.get("password_confirm") or password)

        errors = {}
        if not username:
            errors["username"] = _json(
                {"message": "这个字段是必填项。", "code": "required"})
        elif len(username) > 150:
            errors["username"] = _json(
                {"message": "请确保这个值最多包含 150 个字符。", "code": "max_length"})
        elif find_user(username) is not None:
            errors["username"] = _json(
                {"message": "该用户名已被占用，请更换一个。", "code": "unique"})
        if email and not EMAIL_RE.match(email):
            errors["email"] = _json(
                {"message": "请输入一个合法的邮箱地址。", "code": "invalid"})
        if not password:
            errors["password1"] = _json(
                {"message": "这个字段是必填项。", "code": "required"})
        elif len(password) < 8:
            errors["password1"] = _json(
                {"message": "密码长度至少为 8 个字符。", "code": "invalid"})
        if password and password != password2:
            errors["password2"] = _json(
                {"message": "两次输入的密码不一致。", "code": "invalid"})
        if errors:
            return self.validation_error(errors)

        new_user = {
            "id": _next_id(USERS),
            "username": username,
            "email": email,
            "is_staff": bool(superuser),
            "is_superuser": bool(superuser),
            "is_active": True,
            "date_joined": _now(),
            "last_login": None,
            "password": password,
        }
        USERS.append(new_user)
        self.send_json(201, user_payload(new_user))

    # ---------------------------------------------------------------- 品类
    def category_list(self, match, query) -> None:
        if self.require_auth() is None:
            return
        keyword = (query.get("q", [""])[0] or "").strip()
        results = [category_payload(c) for c in CATEGORIES
                   if c["is_active"] and (not keyword or keyword in c["name"])]
        self.send_json(200, {"count": len(results), "results": results})

    def category_create(self, match, query) -> None:
        user = self.require_superuser("只有超级用户可以新增品类。")
        if user is None:
            return
        fields = self.fields_or_error()
        if fields is None:
            return
        name = (fields.get("name") or "").strip() \
            if isinstance(fields.get("name"), str) else ""
        if not name:
            return self.error(400, "品类名称不能为空。", "validation_error")
        parent_id, valid = self.resolve_parent(fields.get("parent"))
        if not valid:
            return self.error(400, "上级品类不存在。", "invalid_parent")
        if not category_name_available(name, parent_id):
            return self.error(400, "品类名称已存在。", "duplicate_category")

        category = {
            "id": _next_id(CATEGORIES),
            "name": name,
            "code": generate_category_code(),
            "parent_id": parent_id,
            "description": fields.get("description") or "",
            "is_active": True,
        }
        CATEGORIES.append(category)
        self.send_json(201, category_payload(category))

    def category_bulk_create(self, match, query) -> None:
        user = self.require_superuser("只有超级用户可以批量新增品类。")
        if user is None:
            return
        fields = self.fields_or_error()
        if fields is None:
            return

        parent_id, valid = self.resolve_parent(fields.get("parent"))
        if not valid:
            return self.error(400, "上级品类不存在。", "invalid_parent")

        names = fields.get("names") or fields.get("name_list") or []
        if isinstance(names, str):
            names = names.splitlines()
        if not isinstance(names, (list, tuple)) or not any(
                str(name).strip() if name else "" for name in names):
            return self.error(400, "请提供 names 数组。", "no_names")

        try:
            result = bulk_create_categories(parent_id, names)
        except ValueError as exc:
            return self.error(400, str(exc), "too_many")

        self.send_json(200, {
            "total": result["total"],
            "created": [category_payload(item) for item in result["created"]],
            "skipped": result["skipped"],
            "errors": result["errors"],
        })

    def resolve_parent(self, value, category: dict = None):
        """返回 (parent_id, valid)。空值表示顶层。"""
        if value in (None, "", 0):
            return None, True
        parent_id = _int_or_none(value)
        if parent_id is None:
            return None, False
        if category is not None and parent_id in category_subtree_ids(category["id"]):
            return None, False
        if find_category(parent_id) is None:
            return None, False
        return parent_id, True

    def category_detail(self, match, query) -> None:
        if self.require_auth() is None:
            return
        category = find_category(int(match.group(1)))
        if category is None:
            return self.error(404, "品类不存在。", "not_found")
        payload = category_payload(category)
        payload["children"] = [
            category_payload(child) for child in CATEGORIES
            if child["parent_id"] == category["id"] and child["is_active"]
        ]
        payload["components"] = [
            component_payload(component, self.base_url())
            for component in COMPONENTS
            if component["category_id"] == category["id"] and component["is_active"]
        ][:20]
        self.send_json(200, payload)

    def category_edit(self, match, query) -> None:
        if self.require_auth() is None:
            return
        category = find_category(int(match.group(1)))
        if category is None:
            return self.error(404, "品类不存在。", "not_found")
        fields = self.fields_or_error()
        if fields is None:
            return

        new_name = category["name"]
        new_parent = category["parent_id"]
        new_description = category["description"]

        if "name" in fields:
            new_name = (fields.get("name") or "").strip() \
                if isinstance(fields.get("name"), str) else ""
            if not new_name:
                return self.error(400, "品类名称不能为空。", "validation_error")
        if "description" in fields:
            new_description = fields.get("description") or ""
        if "parent" in fields:
            parent_id, valid = self.resolve_parent(fields.get("parent"), category)
            if not valid:
                return self.error(400, "上级品类不存在或会形成循环。", "invalid_parent")
            new_parent = parent_id

        # code 由系统生成，请求中传入也会被忽略（与文档 6.3 一致）
        if not category_name_available(
                new_name, new_parent, exclude_id=category["id"]):
            return self.error(400, "品类名称已存在。", "duplicate_category")

        category.update({
            "name": new_name,
            "parent_id": new_parent,
            "description": new_description,
        })
        self.send_json(200, category_payload(category))

    def category_delete(self, match, query) -> None:
        if self.require_auth() is None:
            return
        category = find_category(int(match.group(1)))
        if category is None:
            return self.error(404, "品类不存在。", "not_found")
        category["is_active"] = False
        self.send_json(200, {
            "detail": "品类已停用。",
            "category": category_payload(category),
        })

    # ---------------------------------------------------------------- 元件
    def component_list(self, match, query) -> None:
        if self.require_auth() is None:
            return
        items = [c for c in COMPONENTS if c["is_active"]]

        keyword = (query.get("q", [""])[0] or "").strip()
        if keyword:
            items = [c for c in items if self.matches_keyword(c, keyword)]

        raw_category = (query.get("category", [""])[0] or "").strip()
        if raw_category.isdigit():
            ids = category_subtree_ids(int(raw_category))
            items = [c for c in items if c["category_id"] in ids]

        mount_type = (query.get("mount_type", [""])[0] or "").strip()
        if mount_type in MOUNT_TYPE_LABELS:
            items = [c for c in items if c["mount_type"] == mount_type]

        if (query.get("low_stock", [""])[0] or "") == "1":
            items = [c for c in items
                     if c["stock_quantity"] <= c["safety_stock"]]
        if (query.get("has_stock", [""])[0] or "") == "1":
            items = [c for c in items if c["stock_quantity"] > 0]

        items.sort(key=lambda c: (c["created_at"], c["id"]), reverse=True)
        payloads = [component_payload(c, self.base_url()) for c in items]
        self.send_json(200, paginate(payloads, query))

    @staticmethod
    def matches_keyword(component: dict, keyword: str) -> bool:
        if UUID_RE.match(keyword) or re.match(r"^[0-9a-fA-F]{32}$", keyword):
            return component["uid"].replace("-", "").lower() == \
                keyword.replace("-", "").lower()
        needle = keyword.lower()
        fields = ("name", "model_number", "value", "manufacturer", "package")
        return any(needle in str(component.get(field) or "").lower()
                   for field in fields)

    @staticmethod
    def matches_label_keyword(component: dict, keyword: str) -> bool:
        if UUID_RE.match(keyword) or re.match(r"^[0-9a-fA-F]{32}$", keyword):
            return component["uid"].replace("-", "").lower() == \
                keyword.replace("-", "").lower()
        needle = keyword.lower()
        fields = ("name", "model_number", "value", "manufacturer", "package",
                  "storage_location", "batch_number")
        return any(needle in str(component.get(field) or "").lower()
                   for field in fields)

    def component_create(self, match, query) -> None:
        user = self.require_superuser("只有超级用户可以新增元件。")
        if user is None:
            return
        body = self.parse_body()
        if body.invalid:
            return self.error(400, "请求体必须是合法的 JSON 对象。", "invalid_json")
        data, errors, initial_stock, uid, datasheet, image = component_data(
            body.fields, body.files)
        if errors:
            return self.validation_error(errors)

        component = _create_component_record(
            user, data, uid, initial_stock, datasheet, image)
        self.send_json(201, component_payload(
            component, self.base_url(), include_records=True))

    def component_import(self, match, query) -> None:
        user = self.require_superuser("只有超级用户可以批量导入元件。")
        if user is None:
            return
        body = self.parse_body()
        if body.invalid:
            return self.error(400, "请求体必须是合法的 JSON 对象。", "invalid_json")
        uploaded = body.files.get("file")
        if not uploaded or not uploaded.get("filename"):
            return self.error(
                400, "请上传 file 字段（.xlsx/.csv）。", "missing_file")
        try:
            result = import_components(uploaded, user)
        except ImportFileError as exc:
            return self.error(400, str(exc), "invalid_file")
        self.send_json(200, result)

    def component_import_template(self, match, query) -> None:
        user = self.require_superuser("只有超级用户可以下载导入模板。")
        if user is None:
            return
        example = [
            "贴片电阻 10kΩ", "RC0603-10K", "电阻/贴片电阻", "", "Yageo",
            "0603", "贴片", "10kΩ", "1%", "50V", "0.1W", "个", 20, 100,
            "A柜-3层-05格", "B2026", "0.0100", "立创商城", "常用分压电阻",
            '{"温度系数": "±100ppm"}', "",
        ]
        body = build_xlsx(
            IMPORT_HEADERS, [example], sheet_title="元件导入")
        self._send_export(
            IMPORT_TEMPLATE_FILENAME, body, IMPORT_TEMPLATE_FALLBACK)

    def component_bulk_delete(self, match, query) -> None:
        if self.require_auth() is None:
            return
        body = self.parse_body()
        fields = {} if body.invalid else body.fields
        raw_ids = fields.get("ids") or fields.get("component_ids") or []
        if isinstance(raw_ids, (int, str)):
            raw_ids = [raw_ids]

        ids = []
        for value in raw_ids if isinstance(raw_ids, (list, tuple)) else []:
            try:
                ids.append(int(value))
            except (TypeError, ValueError):
                continue
        if not ids:
            return self.error(
                400, "请提供 ids / component_ids 数组。", "no_ids")

        deleted = 0
        protected = []
        seen = set()
        for component_id in ids:
            if component_id in seen:
                continue
            seen.add(component_id)
            component = find_component(component_id)
            if component is None:
                continue
            if any(item.get("component_id") == component_id
                   for item in REQUISITIONS):
                protected.append({
                    "id": component["id"],
                    "model_number": component["model_number"],
                })
                continue
            COMPONENTS.remove(component)
            deleted += 1

        self.send_json(200, {
            "detail": "已删除 {} 个元件。".format(deleted),
            "deleted": deleted,
            "protected": protected,
            "requested": len(ids),
        })

    def component_detail(self, match, query) -> None:
        if self.require_auth() is None:
            return
        component = find_component(int(match.group(1)))
        if component is None:
            return self.error(404, "元件不存在。", "not_found")
        self.send_json(200, component_payload(
            component, self.base_url(), include_records=True))

    def component_by_uid(self, match, query) -> None:
        if self.require_auth() is None:
            return
        raw_uid = match.group(1)
        if not UUID_RE.match(raw_uid):
            return self.error(400, "UID 格式不正确，应为标准 UUID。", "invalid_uid")
        component = find_component_by_uid(raw_uid)
        if component is None:
            return self.error(404, "元件不存在。", "not_found")
        self.send_json(200, component_payload(
            component, self.base_url(), include_records=True))

    def component_edit(self, match, query) -> None:
        if self.require_auth() is None:
            return
        component = find_component(int(match.group(1)))
        if component is None:
            return self.error(404, "元件不存在。", "not_found")
        body = self.parse_body()
        if body.invalid:
            return self.error(400, "请求体必须是合法的 JSON 对象。", "invalid_json")

        # uid / stock_quantity 只读，传入也被忽略
        data, errors, _initial, _uid, datasheet, image = component_data(
            body.fields, body.files, existing=component)
        if errors:
            return self.validation_error(errors)

        for key, value in data.items():
            if key == "category_id":
                component["category_id"] = value
            else:
                component[key] = value
        component["mount_type_display"] = MOUNT_TYPE_LABELS[component["mount_type"]]
        component["datasheet"] = datasheet
        component["image"] = image
        component["updated_at"] = _now()
        self.send_json(200, component_payload(
            component, self.base_url(), include_records=True))

    def component_delete(self, match, query) -> None:
        if self.require_auth() is None:
            return
        component = find_component(int(match.group(1)))
        if component is None:
            return self.error(404, "元件不存在。", "not_found")
        model_number = component["model_number"]
        if any(item.get("component_id") == component["id"]
               for item in REQUISITIONS):
            return self.error(
                409,
                "元件「{}」已被申请单引用，无法删除。".format(model_number),
                "protected",
            )
        COMPONENTS.remove(component)
        self.send_json(200, {
            "detail": "元件已从数据库删除。",
            "id": component["id"],
            "model_number": model_number,
        })

    def component_stock_records(self, match, query) -> None:
        if self.require_auth() is None:
            return
        component = find_component(int(match.group(1)))
        if component is None:
            return self.error(404, "元件不存在。", "not_found")
        records = [record_payload(record) for record in component["records"]]
        self.send_json(200, paginate(records, query))

    def component_stock(self, match, query) -> None:
        user = self.require_auth()
        if user is None:
            return
        component = find_component(int(match.group(1)))
        if component is None:
            return self.error(404, "元件不存在。", "not_found")
        fields = self.fields_or_error()
        if fields is None:
            return

        record_type = fields.get("record_type")
        if record_type not in RECORD_TYPE_LABELS:
            return self.validation_error({"record_type": _json(
                {"message": "类型不正确", "code": "invalid"})})
        quantity = _int_or_none(fields.get("quantity"))
        if quantity is None:
            return self.validation_error({"quantity": _json(
                {"message": "请输入数量", "code": "invalid"})})
        if quantity == 0:
            return self.validation_error({"quantity": _json(
                {"message": "数量不能为 0", "code": "invalid"})})
        if record_type != "ADJUST" and quantity < 0:
            return self.validation_error({"quantity": _json(
                {"message": "入库、出库、退料请填写正数数量", "code": "invalid"})})

        price = _decimal_or_none(fields.get("unit_price") or 0)
        if price is None:
            return self.validation_error({"unit_price": _json(
                {"message": "请输入一个数字。", "code": "invalid"})})

        delta = -quantity if record_type == "OUT" else quantity
        new_quantity = component["stock_quantity"] + delta
        if new_quantity < 0:
            return self.error(
                400,
                "库存不足：当前 {} {}，本次变动 {}。".format(
                    component["stock_quantity"], component["unit"], delta),
                "insufficient_stock",
                stock_quantity=component["stock_quantity"],
                delta=delta,
            )

        now = _now()
        component["stock_quantity"] = new_quantity
        component["updated_at"] = now
        record = {
            "id": next_record_id(),
            "record_type": record_type,
            "quantity": delta,
            "quantity_after": new_quantity,
            "unit_price": _decimal_str(price, 4),
            "batch_number": fields.get("batch_number") or component["batch_number"],
            "storage_location": (
                fields.get("storage_location") or component["storage_location"]),
            "remark": fields.get("remark") or "",
            "operator": user["username"],
            "created_at": now,
        }
        component["records"].insert(0, record)
        self.send_json(201, {
            "detail": "库存变动已登记。",
            "component": component_payload(component, self.base_url()),
            "record": record_payload(record),
        })

    # ---------------------------------------------------------------- 申请单
    def requisition_list(self, match, query) -> None:
        user = self.require_auth()
        if user is None:
            return
        kind = match.group(1)
        if self.method == "POST":
            return self.create_requisition(kind, user)

        items = [a for a in REQUISITIONS if a["kind"] == kind]
        if not self.is_approver(user):
            items = [a for a in items if a["applicant"] == user["username"]]
        status_filter = (query.get("status", [""])[0] or "").strip()
        if status_filter in STATUS_LABELS:
            items = [a for a in items if a["status"] == status_filter]
        items.sort(key=lambda a: (a["created_at"], a["id"]), reverse=True)

        payload = paginate([requisition_payload(a) for a in items], query)
        payload.update({
            "kind": kind,
            "title": KIND_TITLES[kind],
            "statuses": [
                {"value": value, "label": label}
                for value, label in STATUS_LABELS.items()
            ],
        })
        self.send_json(200, payload)

    def create_requisition(self, kind: str, user: dict) -> None:
        fields = self.fields_or_error()
        if fields is None:
            return

        errors = {}
        quantity = _int_or_none(fields.get("quantity"))
        custom_name = fields.get("custom_name")
        custom_name = custom_name.strip() if isinstance(custom_name, str) else ""
        custom_model = fields.get("custom_model")
        custom_model = custom_model.strip() if isinstance(custom_model, str) else ""
        reason = fields.get("reason") or ""
        purpose = fields.get("purpose") or ""

        component_id = None
        if kind in ("inbound", "outbound"):
            raw_component = fields.get("component")
            if raw_component not in (None, "", 0, "0"):
                component_id = _int_or_none(raw_component)
            if component_id is not None:
                component = find_component(component_id)
                if component is None or not component["is_active"]:
                    errors["component"] = _json({
                        "message": "选择一个有效的选项。该选项不可用。",
                        "code": "invalid_choice",
                    })

        if kind == "inbound":
            if not component_id and not custom_name and "component" not in errors:
                errors["__all__"] = _json({
                    "message": "请选择库内元件，或填写自定义元件名称",
                    "code": "invalid",
                })
            if component_id and custom_name:
                errors["__all__"] = _json({
                    "message": "库内元件与自定义名称只能二选一",
                    "code": "invalid",
                })
        elif kind == "outbound":
            if not component_id and "component" not in errors:
                errors["component"] = _json({
                    "message": "请选择元件", "code": "required"})
        else:  # damage
            raw_outbound = fields.get("related_outbound")
            related = None
            if raw_outbound not in (None, "", 0, "0"):
                related_id = _int_or_none(raw_outbound)
                related = next(
                    (a for a in REQUISITIONS
                     if a["id"] == related_id and a["kind"] == "outbound"),
                    None,
                )
            if related is None or related["status"] != "approved":
                errors["related_outbound"] = _json({
                    "message": "请选择已通过的使用申请。",
                    "code": "invalid_choice",
                })
            else:
                linked_component = find_component(related["component_id"])
                component_id = related["component_id"]
                quantity = related["quantity"]
                if linked_component is not None and \
                        linked_component["stock_quantity"] < related["quantity"]:
                    errors["__all__"] = _json({
                        "message": "当前元件库存（{}）不足，无法报损该使用申请的 {} {}".format(
                            linked_component["stock_quantity"],
                            related["quantity"], linked_component["unit"]),
                        "code": "invalid",
                    })
            if not str(reason).strip():
                errors["reason"] = _json({
                    "message": "这个字段是必填项。", "code": "required"})

        if quantity is None and kind != "damage":
            errors["quantity"] = _json({
                "message": "这个字段是必填项。", "code": "required"})
        elif quantity is not None and quantity < 0:
            errors["quantity"] = _json({
                "message": "请确保这个值大于或等于 0。", "code": "invalid"})

        if kind == "outbound" and component_id and quantity is not None:
            component = find_component(component_id)
            if component is not None and quantity > component["stock_quantity"]:
                errors["__all__"] = _json({
                    "message": "库存不足：当前库存 {} {}".format(
                        component["stock_quantity"], component["unit"]),
                    "code": "invalid",
                })

        if errors:
            return self.validation_error(errors)

        apply_obj = {
            "id": _next_id(REQUISITIONS),
            "kind": kind,
            "apply_no": next_apply_no(kind),
            "status": "pending",
            "applicant": user["username"],
            "component_id": component_id,
            "custom_name": custom_name if kind == "inbound" else "",
            "custom_model": custom_model if kind == "inbound" else "",
            "quantity": quantity,
            "reason": reason,
            "purpose": purpose if kind == "outbound" else "",
            "related_outbound_id": (
                related["id"] if kind == "damage" and related else None),
            "reviewer": None,
            "review_note": "",
            "created_at": _now(),
            "reviewed_at": None,
        }
        REQUISITIONS.append(apply_obj)
        self.send_json(201, requisition_payload(apply_obj))

    def requisition_detail(self, match, query) -> None:
        user = self.require_auth()
        if user is None:
            return
        kind = match.group(1)
        apply_obj = find_requisition(int(match.group(2)))
        if apply_obj is None or apply_obj["kind"] != kind:
            return self.error(404, "申请单不存在。", "not_found")
        if not self.is_approver(user) and apply_obj["applicant"] != user["username"]:
            return self.forbidden("只能查看自己的申请。")
        self.send_json(200, requisition_payload(apply_obj))

    def requisition_cancel(self, match, query) -> None:
        user = self.require_auth()
        if user is None:
            return
        kind = match.group(1)
        apply_obj = find_requisition(int(match.group(2)))
        if apply_obj is None or apply_obj["kind"] != kind:
            return self.error(404, "申请单不存在。", "not_found")
        if apply_obj["applicant"] != user["username"]:
            return self.forbidden("只能取消自己的申请。")
        if apply_obj["status"] != "pending":
            return self.error(400, "该申请已处理，无法取消。", "invalid_status")

        apply_obj["status"] = "canceled"
        self.send_json(200, {
            "detail": "申请已取消。",
            "apply": requisition_payload(apply_obj),
        })

    def requisition_review(self, match, query) -> None:
        user = self.require_auth()
        if user is None:
            return
        if not self.is_approver(user):
            return self.forbidden("无权审批。")
        kind = match.group(1)
        apply_obj = find_requisition(int(match.group(2)))
        if apply_obj is None or apply_obj["kind"] != kind:
            return self.error(404, "申请单不存在。", "not_found")
        if apply_obj["status"] != "pending":
            return self.error(400, "该申请已处理，不能重复审批。", "invalid_status")

        fields = self.fields_or_error()
        if fields is None:
            return
        action = str(fields.get("action") or "").strip()
        note = str(fields.get("review_note") or "").strip()
        if action not in ("approve", "reject"):
            return self.error(400, "无效操作", "invalid_action")

        if action == "approve":
            if kind == "inbound" and not apply_obj["component_id"]:
                # 与后端一致：品类编码由系统生成，取第一个启用品类兜底
                category = first_active_category()
                if category is None:
                    return self.error(
                        400, "系统中没有可用品类，无法自动建档，请先在品类管理中创建",
                        "no_category")
                model_number = (
                    apply_obj["custom_model"] or apply_obj["custom_name"])[:100]
                component = next((
                    c for c in COMPONENTS
                    if c["model_number"] == model_number
                    and c["manufacturer"] == ""
                ), None)
                if component is None:
                    now = _now()
                    component = {
                        "id": _next_id(COMPONENTS),
                        "uid": str(uuid.uuid4()),
                        "name": apply_obj["custom_name"][:200],
                        "model_number": model_number,
                        "category_id": category["id"],
                        "manufacturer": "",
                        "description": "",
                        "package": "",
                        "mount_type": "SMD",
                        "mount_type_display": "贴片",
                        "value": "",
                        "tolerance": "",
                        "voltage_rating": "",
                        "power_rating": "",
                        "extra_specs": {},
                        "stock_quantity": 0,
                        "safety_stock": 0,
                        "unit": "个",
                        "storage_location": "",
                        "batch_number": "",
                        "reference_price": "0.0000",
                        "supplier": "",
                        "is_active": True,
                        "created_by": user["username"],
                        "created_at": now,
                        "updated_at": now,
                        "datasheet": None,
                        "image": None,
                        "records": [],
                    }
                    COMPONENTS.append(component)
                apply_obj["component_id"] = component["id"]

            component = find_component(apply_obj["component_id"])
            if component is None:
                return self.error(400, "元件不存在。", "not_found")
            delta = apply_obj["quantity"] if kind == "inbound" \
                else -apply_obj["quantity"]
            record_type = {"inbound": "IN", "outbound": "OUT", "damage": "ADJUST"}[kind]
            new_quantity = component["stock_quantity"] + delta
            if new_quantity < 0:
                return self.error(
                    400,
                    "库存不足：当前 {} {}，本次需要 {} {}".format(
                        component["stock_quantity"], component["unit"],
                        abs(delta), component["unit"]),
                    "insufficient_stock",
                )

            now = _now()
            component["stock_quantity"] = new_quantity
            component["updated_at"] = now
            display_no = requisition_payload(apply_obj)["display_no"]
            remark = "{} {} 审批通过".format(KIND_TITLES[kind], display_no)
            if note:
                remark += "：{}".format(note)
            component["records"].insert(0, {
                "id": next_record_id(),
                "record_type": record_type,
                "quantity": delta,
                "quantity_after": new_quantity,
                "unit_price": component["reference_price"],
                "batch_number": component["batch_number"],
                "storage_location": component["storage_location"],
                "remark": remark,
                "operator": user["username"],
                "created_at": now,
            })
            apply_obj["status"] = "approved"
        else:
            apply_obj["status"] = "rejected"

        apply_obj["reviewer"] = user["username"]
        apply_obj["review_note"] = note
        apply_obj["reviewed_at"] = _now()
        self.send_json(200, {
            "detail": "审批完成。",
            "apply": requisition_payload(apply_obj),
        })

    # ---------------------------------------------------------------- 标签
    def label_printers(self, match, query) -> None:
        if self.require_auth() is None:
            return
        self.send_json(200, {
            "service_available": True,
            "printers": [dict(printer) for printer in PRINTERS],
            "default_printer": DEFAULT_PRINTER,
            "default_printer_name": DEFAULT_PRINTER_NAME,
            "error": "",
        })

    def template_list(self, match, query) -> None:
        if self.require_auth() is None:
            return
        templates = list(TEMPLATES)
        if (query.get("active", [""])[0] or "") == "1":
            templates = [t for t in templates if t["is_active"]]
        templates.sort(key=lambda t: (0 if t["is_default"] else 1, t["name"]))
        self.send_json(200, {
            "count": len(templates),
            "results": [label_template_payload(t) for t in templates],
        })

    def template_create(self, match, query) -> None:
        user = self.require_superuser("只有超级用户可以新增标签模板。")
        if user is None:
            return
        fields = self.fields_or_error()
        if fields is None:
            return
        data, errors = template_data(fields)
        if errors:
            return self.validation_error(errors)

        now = _now()
        template = {
            "id": _next_id(TEMPLATES),
            "name": data["name"],
            "description": data["description"],
            "width_mm": data["width_mm"],
            "height_mm": data["height_mm"],
            "font_name": data["font_name"],
            "margin_mm": data["margin_mm"],
            "line_spacing_mm": data["line_spacing_mm"],
            "font_scale": data["font_scale"],
            "include_qr": data["include_qr"],
            "qr_content": data["qr_content"],
            "qr_size_mm": data["qr_size_mm"],
            "qr_position": data["qr_position"],
            "gap_type": data["gap_type"],
            "gap_mm": data["gap_mm"],
            "show_value": data["show_value"],
            "show_package": data["show_package"],
            "show_stock": data["show_stock"],
            "show_location": data["show_location"],
            "show_batch": data["show_batch"],
            "show_manufacturer": data["show_manufacturer"],
            "show_category": data["show_category"],
            "default_copies": data["default_copies"],
            "is_default": data["is_default"],
            "is_active": data["is_active"],
            "created_at": now,
            "updated_at": now,
        }
        if template["is_default"]:
            for other in TEMPLATES:
                other["is_default"] = False
        TEMPLATES.append(template)
        self.send_json(201, label_template_payload(template))

    def template_detail(self, match, query) -> None:
        if self.require_auth() is None:
            return
        template = find_template(int(match.group(1)))
        if template is None:
            return self.error(404, "标签模板不存在。", "not_found")
        self.send_json(200, label_template_payload(template))

    def template_edit(self, match, query) -> None:
        user = self.require_superuser("只有超级用户可以修改标签模板。")
        if user is None:
            return
        template = find_template(int(match.group(1)))
        if template is None:
            return self.error(404, "标签模板不存在。", "not_found")
        fields = self.fields_or_error()
        if fields is None:
            return
        data, errors = template_data(fields, existing=template)
        if errors:
            return self.validation_error(errors)

        if data["is_default"]:
            for other in TEMPLATES:
                other["is_default"] = False
        for key in TEMPLATE_DEFAULTS:
            template[key] = data[key]
        template["updated_at"] = _now()
        self.send_json(200, label_template_payload(template))

    def template_toggle(self, match, query) -> None:
        user = self.require_superuser("只有超级用户可以启用或停用标签模板。")
        if user is None:
            return
        template = find_template(int(match.group(1)))
        if template is None:
            return self.error(404, "标签模板不存在。", "not_found")
        template["is_active"] = not template["is_active"]
        if not template["is_active"]:
            template["is_default"] = False
        template["updated_at"] = _now()
        self.send_json(200, {
            "detail": "标签模板已启用。" if template["is_active"] else "标签模板已停用。",
            "template": label_template_payload(template),
        })

    def component_label_preview(self, match, query) -> None:
        if self.require_auth() is None:
            return
        component = find_component(int(match.group(1)))
        if component is None:
            return self.error(404, "元件不存在。", "not_found")

        template = None
        raw_template = (query.get("template", [""])[0] or "").strip()
        if raw_template.isdigit():
            candidate = find_template(int(raw_template))
            if candidate is not None and candidate["is_active"]:
                template = candidate
        if template is None:
            template = get_default_template()

        layout = build_label_layout(component, template) if template else None
        self.send_json(200, {
            "component": component_payload(component, self.base_url()),
            "template": label_template_payload(template) if template else None,
            "layout": layout,
        })

    def label_print(self, match, query) -> None:
        user = self.require_auth()
        if user is None:
            return
        fields = self.fields_or_error()
        if fields is None:
            return

        raw_ids = (
            fields.get("components")
            or fields.get("component_ids")
            or fields.get("component")
        )
        if isinstance(raw_ids, (int, str)):
            raw_ids = [raw_ids]
        if not isinstance(raw_ids, (list, tuple)):
            raw_ids = []
        component_ids = []
        for value in raw_ids:
            parsed = _int_or_none(value)
            if parsed is not None:
                component_ids.append(parsed)
        if not component_ids:
            return self.error(400, "请先选择需要打印标签的元件。", "no_components")

        order = {pk: index for index, pk in enumerate(component_ids)}
        components = sorted(
            [c for c in COMPONENTS if c["id"] in order and c["is_active"]],
            key=lambda c: order.get(c["id"], 0),
        )
        if not components:
            return self.error(
                400, "所选元件不存在或已停用，请刷新后重试。", "no_components")

        errors = {}
        raw_template = fields.get("template")
        if raw_template in (None, "", 0, "0"):
            raw_template = fields.get("template_id")
        template = None
        if raw_template in (None, "", 0, "0"):
            errors["template"] = _json(
                {"message": "这个字段是必填项。", "code": "required"})
        else:
            template_id = _int_or_none(raw_template)
            template = find_template(template_id) if template_id else None
            if template is None or not template["is_active"]:
                errors["template"] = _json({
                    "message": "选择一个有效的选项。该选项不可用。",
                    "code": "invalid_choice",
                })

        raw_copies = fields.get("copies", 1)
        copies = _int_or_none(raw_copies)
        if copies is None:
            errors["copies"] = _json(
                {"message": "请输入一个整数。", "code": "invalid"})
        elif copies < 1:
            errors["copies"] = _json(
                {"message": "请确保这个值大于或等于 1。", "code": "invalid"})
        elif copies > MAX_COPIES:
            errors["copies"] = _json(
                {"message": "请确保这个值小于或等于 {}。".format(MAX_COPIES),
                 "code": "invalid"})

        printer_key = str(fields.get("printer") or "").strip()
        printer = None
        if printer_key:
            printer = next((p for p in PRINTERS if p["key"] == printer_key), None)
            if printer is None:
                errors["printer"] = _json({
                    "message": "选择一个有效的选项。{} 不是可用的选项之一。".format(
                        printer_key),
                    "code": "invalid_choice",
                })
        if errors:
            return self.validation_error(errors)

        if printer is None:
            printer = next(
                (p for p in PRINTERS if p["key"] == DEFAULT_PRINTER), PRINTERS[0])

        label_count = len(components) * copies
        if label_count > MAX_LABELS:
            return self.error(
                400,
                "单次最多打印 {} 张标签，当前为 {} 张。".format(
                    MAX_LABELS, label_count),
                "too_many_labels",
            )

        message = "已提交 {} 张标签到打印机「{}」。".format(
            label_count, printer["name"])
        batch_id = str(uuid.uuid4())
        now = _now()
        records = []
        for component in components:
            record = {
                "id": _next_id(PRINT_RECORDS),
                "batch_id": batch_id,
                "component_id": component["id"],
                "component_name": component["name"],
                "component_model": component["model_number"],
                "component_uid": component["uid"],
                "template_id": template["id"],
                "template_name": template["name"],
                "copies": copies,
                "printer_name": printer["name"],
                "status": "success",
                "message": message,
                "operator": user["username"],
                "created_at": now,
            }
            PRINT_RECORDS.insert(0, record)
            records.append(record)
            # 保持同一批次的记录连续且按元件顺序展示
        PRINT_RECORDS.sort(key=lambda r: (r["created_at"], r["id"]), reverse=True)

        self.send_json(200, {
            "ok": True,
            "message": message,
            "printer_name": printer["name"],
            "label_count": label_count,
            "batch_id": batch_id,
            "records": [print_record_payload(record) for record in records],
        })

    def _filtered_print_records(self, user: dict, query: dict):
        records = list(PRINT_RECORDS)
        if not (user["is_staff"] or user["is_superuser"]):
            records = [r for r in records if r["operator"] == user["username"]]
        keyword = (query.get("q", [""])[0] or "").strip()
        if keyword:
            needle = keyword.lower()
            records = [
                r for r in records
                if needle in (r["component_name"] or "").lower()
                or needle in (r["component_model"] or "").lower()
                or needle in (r["template_name"] or "").lower()
                or needle in (r["printer_name"] or "").lower()
            ]
        status_filter = (query.get("status", [""])[0] or "").strip()
        if status_filter in ("success", "failed"):
            records = [r for r in records if r["status"] == status_filter]
        records.sort(key=lambda r: (r["created_at"], r["id"]), reverse=True)
        return records, {"q": keyword, "status": status_filter}

    def label_history(self, match, query) -> None:
        user = self.require_auth()
        if user is None:
            return
        records, filters = self._filtered_print_records(user, query)
        payload = paginate(
            [print_record_payload(record) for record in records], query)
        payload.update({
            "filters": filters,
            "statuses": [
                {"value": "success", "label": "打印成功"},
                {"value": "failed", "label": "打印失败"},
            ],
        })
        self.send_json(200, payload)

    def _filtered_components(self, query: dict):
        items = [c for c in COMPONENTS if c["is_active"]]
        keyword = (query.get("q", [""])[0] or "").strip()
        if keyword:
            items = [c for c in items
                     if self.matches_label_keyword(c, keyword)]
        raw_category = (query.get("category", [""])[0] or "").strip()
        if raw_category.isdigit():
            ids = category_subtree_ids(int(raw_category))
            items = [c for c in items if c["category_id"] in ids]
        mount_type = (query.get("mount_type", [""])[0] or "").strip()
        if mount_type in MOUNT_TYPE_LABELS:
            items = [c for c in items if c["mount_type"] == mount_type]
        if (query.get("low_stock", [""])[0] or "") == "1":
            items = [c for c in items
                     if c["stock_quantity"] <= c["safety_stock"]]
        if (query.get("has_stock", [""])[0] or "") == "1":
            items = [c for c in items if c["stock_quantity"] > 0]
        items.sort(key=lambda c: (c["created_at"], c["id"]), reverse=True)
        return items

    def _send_export(self, filename: str, body: bytes,
                     fallback_filename: str = None) -> None:
        disposition = (
            'attachment; filename="{}"; filename*=UTF-8\'\'{}'.format(
                fallback_filename or XLSX_FALLBACK_FILENAME, quote(filename))
        )
        self.send_bytes(200, body, XLSX_CONTENT_TYPE, {
            "Content-Disposition": disposition,
        })

    def label_history_export(self, match, query) -> None:
        user = self.require_auth()
        if user is None:
            return
        records, _filters = self._filtered_print_records(user, query)
        headers = [
            "序号", "打印时间", "批次ID", "元件名称", "型号/料号", "元件UID",
            "标签模板", "份数", "打印机", "打印状态", "操作人", "结果信息",
        ]
        rows = [
            [
                index, record["created_at"], record["batch_id"],
                record["component_name"], record["component_model"],
                record["component_uid"], record["template_name"],
                record["copies"], record["printer_name"],
                print_record_payload(record)["status_display"],
                record["operator"], record["message"],
            ]
            for index, record in enumerate(records, start=1)
        ]
        dual = (query.get("layout", [""])[0] or "").strip() == "dual"
        prefix = "标签打印记录-双联" if dual else "标签打印记录"
        stamp = datetime.now().strftime("%Y%m%d-%H%M%S")
        body = build_xlsx(headers, rows, sheet_title="标签打印记录")
        self._send_export("{}-{}.xlsx".format(prefix, stamp), body)

    def label_export_components(self, match, query) -> None:
        if self.require_auth() is None:
            return
        components = self._filtered_components(query)
        headers = [
            "序号", "元件名称", "型号/料号", "品类", "安装方式", "参数值",
            "封装", "制造商", "当前库存", "安全库存", "单位", "库存预警",
            "存放位置", "批次号", "元件UID", "更新时间",
        ]
        rows = [
            [
                index, component["name"], component["model_number"],
                category_full_path(find_category(component["category_id"])),
                MOUNT_TYPE_LABELS.get(
                    component["mount_type"], component["mount_type"]),
                component["value"], component["package"],
                component["manufacturer"], component["stock_quantity"],
                component["safety_stock"], component["unit"],
                "是" if component["stock_quantity"] <= component["safety_stock"]
                else "否",
                component["storage_location"], component["batch_number"],
                component["uid"], component["updated_at"],
            ]
            for index, component in enumerate(components, start=1)
        ]
        dual = (query.get("layout", [""])[0] or "").strip() == "dual"
        prefix = "元件标签清单-双联" if dual else "元件标签清单"
        stamp = datetime.now().strftime("%Y%m%d-%H%M%S")
        body = build_xlsx(headers, rows, sheet_title="元件标签清单")
        self._send_export("{}-{}.xlsx".format(prefix, stamp), body)

    # ---------------------------------------------------------------- 附件
    def media_file(self, match, query) -> None:
        # 与 Django 的 MEDIA_URL 一致：附件无需 token，浏览器可直接打开
        kind = match.group(1)
        component = find_component(int(match.group(2)))
        attachment = component.get(kind) if component else None
        if not attachment:
            return self.error(404, "附件不存在。", "not_found")
        self.send_bytes(
            200,
            attachment["data"],
            attachment.get("content_type") or "application/octet-stream",
            {"Content-Disposition": "inline; filename*=UTF-8''{}".format(
                quote(attachment["filename"]))},
        )


def main() -> None:
    parser = argparse.ArgumentParser(description="ECIMS v1 API mock server")
    parser.add_argument("--host", default="127.0.0.1")
    parser.add_argument("--port", type=int, default=8008)
    args = parser.parse_args()

    server = ThreadingHTTPServer((args.host, args.port), Handler)
    print("ECIMS mock API: http://{}:{}/api/v1/".format(args.host, args.port))
    print("登录账号：任意用户名 / 密码 {}（内置 admin、mobile、engineer）".format(
        PASSWORD))
    try:
        server.serve_forever()
    except KeyboardInterrupt:
        pass
    finally:
        server.server_close()


if __name__ == "__main__":
    main()
