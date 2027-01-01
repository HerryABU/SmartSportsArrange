# -*- coding: utf-8 -*-
"""SaaS 三级租户：组织审核、双登录入口、地区导出审核归档、入驻上传安全扫描。"""
import io
import json
import zipfile

from business import data_of


SQL_BY_DB = {
    "mysql": "MYSQL_PWD=1234 /opt/mysql8/usr/bin/mysql -h 127.0.0.1 -P 3307 -uroot",
    "mariadb": "MYSQL_PWD=1234 mysql -uroot",
    "postgres": "echo 1234 | sudo -S -p '' -u postgres psql -d sports_e2e_pg -c",
}
DB_NAME = {"mysql": "sports_e2e_mysql8", "mariadb": "sports_e2e_mysql"}


def _sql(remote, db, statement):
    if db == "postgres":
        cmd = SQL_BY_DB[db] + " \"" + statement + "\""
    else:
        cmd = SQL_BY_DB[db] + " " + DB_NAME[db] + " -e \"" + statement + "\""
    return remote.exec(cmd, timeout=40)


def _zip_bytes(files):
    buf = io.BytesIO()
    with zipfile.ZipFile(buf, "w", zipfile.ZIP_DEFLATED) as z:
        for name, content in files.items():
            z.writestr(name, content)
    return buf.getvalue()


def organizations(client, report, db):
    code, r, _ = client.call("GET", "/api/auth/saas-status")
    report.check(code == 200 and (data_of(r) or {}).get("enabled") is True,
                 f"[{db}] SaaS 开关生效", f"{code} {str(r)[:200]}")

    created = {}
    for key, body in [
        ("region", {"code": "REGION_01", "name": "测试地区", "level": "REGION"}),
        ("unit", {"code": "UNIT_01", "name": "测试单位", "level": "UNIT",
                  "parentId": None, "parentCode": "REGION_01"}),
        ("solo", {"code": "UNIT_SOLO", "name": "独立单位", "level": "UNIT"}),
        ("pending", {"code": "UNIT_PENDING", "name": "待审核单位", "level": "UNIT"}),
    ]:
        c, resp, _ = client.call("POST", "/api/saas/organizations/apply", body)
        d = data_of(resp) if isinstance(resp, dict) else {}
        created[key] = d.get("id")
        report.check(c == 200 and d.get("id") is not None and d.get("status") == "PENDING",
                     f"[{db}] 申请组织 {body['code']}", f"{c} {str(resp)[:250]}")

    for key in ("region", "unit", "solo"):
        c, resp, _ = client.call("POST", f"/api/saas/organizations/{created[key]}/review",
                                 {"approve": True, "reason": "测试通过"})
        d = data_of(resp) if isinstance(resp, dict) else {}
        report.check(c == 200 and d.get("status") == "ACTIVE",
                     f"[{db}] 审核通过组织 {key}", f"{c} {str(resp)[:250]}")
    return created


def dual_login(client, report, remote, db, orgs):
    # 待审核单位登录必须被拒绝
    c, r, _ = client.call("POST", "/api/auth/login", {
        "username": "admin", "password": "admin123", "entry": "UNIT",
        "regionCode": "", "unitCode": "UNIT_PENDING"})
    report.check(c == 403 or c == 400, f"[{db}] 待审核组织登录被拒绝", f"{c} {str(r)[:200]}")

    # 有上级的单位登录缺少区组织代码必须被拒绝
    c, r, _ = client.call("POST", "/api/auth/login", {
        "username": "admin", "password": "admin123", "entry": "UNIT",
        "regionCode": "", "unitCode": "UNIT_01"})
    report.check(c in (400, 403), f"[{db}] 隶属地区单位缺区组织代码被拒绝", f"{c} {str(r)[:200]}")

    # 单位登录：区代码 + 单位代码 + 账号密码
    c, r, _ = client.call("POST", "/api/auth/login", {
        "username": "admin", "password": "admin123", "entry": "UNIT",
        "regionCode": "REGION_01", "unitCode": "UNIT_01"})
    report.check(c == 200, f"[{db}] 单位登录（区代码+单位代码）", f"{c} {str(r)[:250]}")

    # 独立单位可空选区组织代码
    c, r, _ = client.call("POST", "/api/auth/login", {
        "username": "admin", "password": "admin123", "entry": "UNIT",
        "regionCode": "", "unitCode": "UNIT_SOLO"})
    report.check(c == 200, f"[{db}] 独立单位登录（区代码可空）", f"{c} {str(r)[:250]}")

    # 地区管理员登录：上级 ID 必填与匹配校验
    rc, out, err = _sql(remote, db, (
        "INSERT INTO sys_user (username, password, name, role, status, org_id, org_code, region_code, unit_code, created_at, updated_at) "
        "SELECT 'region_admin', password, '地区管理员', 'ROLE_REGION_ADMIN', 'active', "
        f"{orgs['region']}, 'REGION_01', 'REGION_01', NULL, CURRENT_TIMESTAMP, CURRENT_TIMESTAMP "
        "FROM sys_user WHERE username='admin'"))
    report.check(rc == 0, f"[{db}] 创建地区管理员账号", err.strip()[:200])

    rc2, out, err = _sql(remote, db, (
        "INSERT INTO sys_user (username, password, name, role, status, org_id, org_code, region_code, unit_code, created_at, updated_at) "
        "SELECT 'unit_admin', password, '单位管理员', 'ROLE_UNIT_ADMIN', 'active', "
        f"{orgs['unit']}, 'UNIT_01', 'REGION_01', 'UNIT_01', CURRENT_TIMESTAMP, CURRENT_TIMESTAMP "
        "FROM sys_user WHERE username='admin'"))
    report.check(rc2 == 0, f"[{db}] 创建单位管理员账号", err.strip()[:200])

    rc3, out, err = _sql(remote, db, (
        "INSERT INTO sys_user (username, password, name, role, status, org_id, org_code, region_code, unit_code, created_at, updated_at) "
        "SELECT 'unit_teacher', password, '单位老师', 'ROLE_TEACHER', 'active', "
        f"{orgs['unit']}, 'UNIT_01', 'REGION_01', 'UNIT_01', CURRENT_TIMESTAMP, CURRENT_TIMESTAMP "
        "FROM sys_user WHERE username='admin'"))
    report.check(rc3 == 0, f"[{db}] 创建单位老师账号", err.strip()[:200])

    from remote import Client
    region_client = Client()
    c, r, _ = region_client.call("POST", "/api/auth/login", {
        "username": "unit_admin", "password": "admin123", "entry": "ADMIN",
        "parentId": None})
    report.check(c in (400, 403), f"[{db}] 单位管理员有上级缺 parentId 被拒绝", f"{c} {str(r)[:200]}")

    c, r, _ = region_client.call("POST", "/api/auth/login", {
        "username": "unit_admin", "password": "admin123", "entry": "ADMIN",
        "parentId": orgs["region"]})
    report.check(c == 200, f"[{db}] 单位管理员填正确 parentId 登录", f"{c} {str(r)[:250]}")

    c, r, _ = region_client.call("POST", "/api/auth/login", {
        "username": "region_admin", "password": "admin123", "entry": "ADMIN"})
    report.check(c == 200, f"[{db}] 地区管理员登录", f"{c} {str(r)[:250]}")
    return region_client


def exports_and_logs(client, region_client, report, db):
    # 托管/脱托管边界：超管不得代地区申请导出，地区伪造组织代码也无效
    c, _, _ = client.call("POST", "/api/saas/exports", {"format": "SQLITE"})
    report.check(c == 403, f"[{db}] 超管不得发起地区导出申请", f"{c}")

    exp_ids = {}
    for fmt in ("SQLITE", "MYSQL"):
        c, r, _ = region_client.call("POST", "/api/saas/exports",
                                     {"format": fmt, "organizationId": "999999"})
        d = data_of(r) if isinstance(r, dict) else {}
        exp_ids[fmt] = d.get("id")
        report.check(c == 200 and d.get("id") is not None
                     and d.get("organizationCode") == "REGION_01",
                     f"[{db}] 地区仅申请自身范围导出 {fmt}", f"{c} {str(r)[:250]}")

    for fmt, eid in exp_ids.items():
        if not eid:
            continue
        c, r, _ = client.call("POST", f"/api/saas/exports/{eid}/review", {"approve": True})
        report.check(c == 200, f"[{db}] 超管审核导出 {fmt}", f"{c} {str(r)[:200]}")
        c, r, _ = client.call("POST", f"/api/saas/exports/{eid}/generate", {})
        report.check(c == 200, f"[{db}] 按申请组织范围生成导出包 {fmt}", f"{c} {str(r)[:250]}")
        c, _, _ = client.call("GET", f"/api/saas/exports/{eid}/download", raw=True)
        report.check(c == 403, f"[{db}] 超管无权下载地区导出包 {fmt}", f"{c}")
        c, blob, hdr = region_client.call("GET", f"/api/saas/exports/{eid}/download", raw=True)
        ok = c == 200 and isinstance(blob, bytes) and blob[:2] == b"PK"
        names, manifest, sql_text = [], {}, ""
        if ok:
            try:
                with zipfile.ZipFile(io.BytesIO(blob)) as z:
                    names = z.namelist()
                    manifest = json.loads(z.read("manifest.json").decode("utf-8"))
                    sql_text = "".join(z.read(n).decode("utf-8") for n in names if n.endswith(".sql"))
            except Exception:
                ok = False
        report.check(ok and any("manifest.json" in n for n in names)
                     and any(n.lower().endswith((".db", ".sql")) for n in names)
                     and manifest.get("scopedOnly") is True
                     and manifest.get("organization") == "REGION_01"
                     and "UNIT_SOLO" not in sql_text,
                     f"[{db}] 导出包仅含本组织数据 ({len(blob) if isinstance(blob, bytes) else 0}B)",
                     f"{c} scopedOnly={manifest.get('scopedOnly')} names={names[:8]}")
        if fmt == "SQLITE" and ok:
            exp_zip = blob

    c, r, _ = region_client.call("GET", "/api/saas/exports/logs")
    ov = data_of(r) if isinstance(r, dict) else {}
    archives = ov.get("archives", []) if isinstance(ov, dict) else []
    report.check(c == 200 and isinstance(ov, dict)
                 and all(a.get("level") == "scope" for a in archives),
                 f"[{db}] 地区日志清单仅本组织范围", f"{c} {str(archives)[:200]}")
    return locals().get("exp_zip")


def onboarding(client, region_client, report, db, valid_zip):
    c, r, _ = client.call("GET", "/api/saas/onboarding/capabilities")
    cap = data_of(r) if isinstance(r, dict) else {}
    report.check(c == 200 and cap.get("uploadEnabled") is True,
                 f"[{db}] 当前库允许地区入驻上传", f"{c} {str(r)[:250]}")

    cases = [
        ("非 ZIP 文件", _zip_bytes({"fake.exe": b"MZ"}), "REGION_01"),
        ("zip slip 路径逃逸", _zip_bytes({"../escape.db": b"SQLite format 3\x00"}), "REGION_01"),
        ("危险文件类型", _zip_bytes({"payload.sh": b"#!/bin/sh"}), "REGION_01"),
        ("伪造数据库 magic", _zip_bytes({"fake.db": b"NOT_A_SQLITE_DB_HEADER"}), "REGION_01"),
        ("缺少本系统 schema 签名", _zip_bytes({"empty.db": b"SQLite format 3\x00" + b"\x00" * 100}), "REGION_01"),
    ]
    for label, content, org_code in cases:
        form = {"file": ("upload.zip", content, "application/zip"),
                "organizationCode": org_code, "organizationName": "入驻单位"}
        c, r, _ = region_client.call("POST", "/api/saas/onboarding", form)
        report.check(c in (400, 403, 422), f"[{db}] 拒绝恶意包：{label}", f"{c} {str(r)[:250]}")

    # 越权托管：地区上传其他组织代码 / 超管代上传均拒绝
    if valid_zip:
        bad = {"file": ("valid.zip", valid_zip, "application/zip"),
               "organizationCode": "UNIT_SOLO", "organizationName": "其他单位"}
        c, _, _ = region_client.call("POST", "/api/saas/onboarding", bad)
        report.check(c == 403, f"[{db}] 地区托管其他组织数据库被拒绝", f"{c}")
        own = {"file": ("valid.zip", valid_zip, "application/zip"),
               "organizationCode": "REGION_01", "organizationName": "本地区"}
        c, _, _ = client.call("POST", "/api/saas/onboarding", own)
        report.check(c == 403, f"[{db}] 超管不得代地区托管数据库", f"{c}")
        c, r, _ = region_client.call("POST", "/api/saas/onboarding", own)
        d = data_of(r) if isinstance(r, dict) else {}
        oid = d.get("id")
        report.check(c == 200 and oid is not None, f"[{db}] 合法归档包上传通过安全扫描",
                     f"{c} {str(r)[:300]}")
        if oid:
            c, r, _ = client.call("POST", f"/api/saas/onboarding/{oid}/review", {"approve": True})
            report.check(c == 200, f"[{db}] 超管审核通过入驻申请", f"{c} {str(r)[:250]}")


def run_saas(remote, client, report, db):
    orgs = organizations(client, report, db)
    if not all(orgs.values()):
        return False
    region_client = dual_login(client, report, remote, db, orgs)
    valid_zip = exports_and_logs(client, region_client, report, db)
    onboarding(client, region_client, report, db, valid_zip)
    return not report.failed
