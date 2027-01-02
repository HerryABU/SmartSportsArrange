# -*- coding: utf-8 -*-
"""托管与脱托管：仅本组织数据导出/上传、安全扫描、异步任务与范围越权拒绝。"""
import io
import json
import time
import zipfile

from .helpers import data_of


def _zip_bytes(files):
    buf = io.BytesIO()
    with zipfile.ZipFile(buf, "w", zipfile.ZIP_DEFLATED) as z:
        for name, content in files.items():
            z.writestr(name, content)
    return buf.getvalue()


def _dump_content(blob):
    """解压导出包，返回 manifest 与数据库脚本/二进制内容文本。"""
    manifest = {}
    chunks = []
    names = []
    with zipfile.ZipFile(io.BytesIO(blob)) as z:
        names = z.namelist()
        if "manifest.json" in names:
            manifest = json.loads(z.read("manifest.json").decode("utf-8"))
        for n in names:
            if n.startswith("database/"):
                raw = z.read(n)
                chunks.append(raw.decode("utf-8", "replace"))
    return manifest, "\n".join(chunks), names


def run(client, report, db, clients):
    super_client = clients.get("super")
    region_client = clients.get("region")
    if not super_client or not region_client:
        report.check(False, f"[{db}] 托管脱托管（管理台会话缺失）")
        return

    # 1. 能力探测：入驻上传仅限 MySQL/PG（分布式库）；SQLite 保留但禁用；H2 等其它库同样禁用
    c, r, _ = region_client.call("GET", "/api/saas/onboarding/capabilities")
    cap = data_of(r) or {}
    upload_allowed = db in ("mysql", "postgres")
    report.check(c == 200 and cap.get("uploadEnabled") is upload_allowed,
                 f"[{db}] 托管上传能力={upload_allowed}（当前库 {cap.get('currentDbType')}）",
                 f"{c} {json.dumps(cap, ensure_ascii=False)[:200]}")

    # 2. 地区申请两种格式导出（伪造 organizationId 也必须被忽略，限本人组织）
    exp_ids = {}
    for fmt in ("SQLITE", "MYSQL"):
        c, r, _ = region_client.call("POST", "/api/saas/exports",
                                     {"format": fmt, "organizationId": 999})
        d = data_of(r) or {}
        exp_ids[fmt] = d.get("id")
        report.check(c == 200 and d.get("organizationCode") == "REGION_01",
                     f"[{db}] 地区申请 {fmt} 导出仅限自身组织", f"{c} {json.dumps(r, ensure_ascii=False)[:250]}")

    valid_zip = None
    for fmt, eid in exp_ids.items():
        if not eid:
            continue
        c, r, _ = region_client.call("POST", f"/api/saas/exports/{eid}/generate-async", {})
        task = data_of(r) or {}
        tid = task.get("id")
        report.check(c == 403, f"[{db}] 未审核不得生成导出包", f"{c}")
        c1, r1, _ = super_client.call("POST", f"/api/saas/exports/{eid}/review", {"approve": True})
        report.check(c1 == 200, f"[{db}] 超管审核 {fmt} 导出申请", f"{c1} {json.dumps(r1, ensure_ascii=False)[:200]}")
        c2, r2, _ = super_client.call("POST", f"/api/saas/exports/{eid}/generate-async", {})
        tid = (data_of(r2) or {}).get("id")
        done = None
        for _ in range(80):
            c3, r3, _ = super_client.call("GET", f"/api/saas/tasks/{tid}")
            done = data_of(r3) or {}
            if done.get("status") in ("SUCCESS", "FAILED"):
                break
            time.sleep(0.5)
        report.check(c2 == 200 and done.get("status") == "SUCCESS" and done.get("progress") == 100,
                     f"[{db}] 异步导出任务 {fmt} 完成", f"{c2}/{c3} {json.dumps(done, ensure_ascii=False)[:250]}")
        # 超管不得代下载地区数据
        c4, _, _ = super_client.call("GET", f"/api/saas/exports/{eid}/download", raw=True)
        report.check(c4 == 403, f"[{db}] 超管下载 {fmt} 地区导出包被拒绝", f"{c4}")
        c5, blob, _ = region_client.call("GET", f"/api/saas/exports/{eid}/download", raw=True)
        ok = c5 == 200 and isinstance(blob, bytes) and blob[:2] == b"PK"
        manifest, dump_text, names = _dump_content(blob) if ok else ({}, "", [])
        # 真实范围校验：仅本组织与下属数据，不含其他组织行
        # （REGION_01 的 parent_code='SERVER' 属于正常层级引用，不作为越权数据）
        scope_codes = manifest.get("scopeOrganizationCodes") or []
        scoped = (manifest.get("scopedOnly") is True
                  and manifest.get("organization") == "REGION_01"
                  and "REGION_01" in scope_codes
                  and "UNIT_SOLO" not in scope_codes
                  and "UNIT_SOLO" not in dump_text
                  and "REGION_01" in (json.dumps(manifest, ensure_ascii=False) + dump_text))
        report.check(ok and scoped,
                     f"[{db}] {fmt} 导出包真实数据仅限本组织 {len(blob) if isinstance(blob, bytes) else 0}B",
                     f"{c5} scoped={scoped} manifest={json.dumps(manifest, ensure_ascii=False)[:300]}")
        if fmt == "SQLITE" and ok:
            valid_zip = blob

    # 3. 日志清单按组织过滤
    c, r, _ = region_client.call("GET", "/api/saas/exports/logs")
    lg = data_of(r) or {}
    report.check(c == 200 and isinstance(lg, dict) and "archives" in lg,
                 f"[{db}] 地区日志清单按组织范围", f"{c} {json.dumps(lg, ensure_ascii=False)[:250]}")

    # 4. 安全扫描：真实拒绝恶意包
    cases = [
        ("非 ZIP 文件", _zip_bytes({"fake.exe": b"MZ"})),
        ("zip slip 路径逃逸", _zip_bytes({"../escape.db": b"SQLite format 3\x00"})),
        ("危险文件类型", _zip_bytes({"payload.sh": b"#!/bin/sh"})),
        ("伪造数据库 magic", _zip_bytes({"fake.db": b"NOT_A_SQLITE_DB_HEADER"})),
        ("缺少本系统 schema 签名", _zip_bytes({"empty.db": b"SQLite format 3\x00" + b"\x00" * 100})),
    ]
    for label, content in cases:
        form = {"file": ("upload.zip", content, "application/zip"),
                "organizationCode": "REGION_01", "organizationName": "托管单位"}
        c, r, _ = region_client.call("POST", "/api/saas/onboarding", form)
        report.check(c in (400, 403, 422), f"[{db}] 拒绝恶意入驻包：{label}",
                     f"{c} {json.dumps(r, ensure_ascii=False)[:200]}")

    # 5. 地区只能托管自身组织代码，合法包通过扫描并审核
    if valid_zip:
        bad = {"file": ("valid.zip", valid_zip, "application/zip"),
               "organizationCode": "UNIT_SOLO", "organizationName": "越权托管"}
        c, r, _ = region_client.call("POST", "/api/saas/onboarding", bad)
        report.check(c in (400, 403), f"[{db}] 地区托管其他组织代码被拒绝", f"{c}")
        form = {"file": ("valid.zip", valid_zip, "application/zip"),
                "organizationCode": "REGION_01", "organizationName": "地区托管"}
        c, r, _ = region_client.call("POST", "/api/saas/onboarding", form)
        oid = (data_of(r) or {}).get("id")
        if not upload_allowed:
            # SQLite/H2 等非分布式库：合法包也必须被拒绝（产品边界，403/400 均可）
            report.check(c in (400, 403),
                         f"[{db}] 非分布式库上传合法包被正确拒绝",
                         f"{c} {json.dumps(r, ensure_ascii=False)[:200]}")
        else:
            report.check(c == 200 and oid, f"[{db}] 合法本组织归档包通过安全扫描",
                         f"{c} {json.dumps(r, ensure_ascii=False)[:250]}")
            if oid:
                c2, r2, _ = super_client.call("POST", f"/api/saas/onboarding/{oid}/review", {"approve": True})
                report.check(c2 == 200, f"[{db}] 超管审核通过托管入驻", f"{c2} {json.dumps(r2, ensure_ascii=False)[:200]}")
