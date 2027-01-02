# -*- coding: utf-8 -*-
"""服务器 / 地区 / 单位 / 成员四身份登录与三套管理台真实功能及权限矩阵。"""
import json

from remote import Client
from .helpers import data_of, login


def _forbidden(client, report, db, label, method, path, body=None):
    code, r, _ = client.call(method, path, body if body is not None else {})
    report.check(code == 403, f"[{db}] 403 权限隔离：{label}",
                 f"got {code} {json.dumps(r, ensure_ascii=False)[:180]}")


def _ok(client, report, db, label, method, path, body=None):
    code, r, _ = client.call(method, path, body if body is not None else {})
    report.check(code == 200, f"[{db}] 授权放行：{label}",
                 f"got {code} {json.dumps(r, ensure_ascii=False)[:180]}")
    return data_of(r)


def setup_orgs_and_accounts(super_client, report, db):
    ov = _ok(super_client, report, db, "服务器管理员总览", "GET", "/api/saas/overview")
    org_rows = (ov or {}).get("organizations", {}).get("rows") or []
    server_row = next((x for x in org_rows if x.get("code") == "SERVER"), None)
    server_id = server_row.get("id") if server_row else None
    report.check((ov or {}).get("service", {}).get("status") == "UP"
                 and (ov or {}).get("service", {}).get("version") == "3.2.3"
                 and (ov or {}).get("database", {}).get("status") == "UP"
                 and (ov or {}).get("database", {}).get("tableCount", 0) >= 25
                 and server_id is not None,
                 f"[{db}] 服务器总览真实运行/数据库/组织数据",
                 f"service={(ov or {}).get('service')} db={(ov or {}).get('database')}")

    created = {}
    for key, body in [
        ("region", {"code": "REGION_01", "name": "全功能测试地区", "level": "REGION", "parentId": server_id}),
        ("unit", {"code": "UNIT_01", "name": "全功能测试单位", "level": "UNIT", "parentCode": "REGION_01"}),
        ("solo", {"code": "UNIT_SOLO", "name": "独立单位", "level": "UNIT"}),
    ]:
        c, r, _ = super_client.call("POST", "/api/saas/organizations/apply", body)
        d = data_of(r) or {}
        created[key] = d
        code_ok = (d.get("regionCode") == "REGION_01" if body["code"].startswith("REGION") or body.get("parentCode")
                   else d.get("regionCode") in (None, ""))
        unit_ok = (d.get("unitCode") == body["code"] if body["level"] == "UNIT" else True)
        region_ok = (d.get("regionCode") == body["code"] if body["level"] == "REGION" else True)
        report.check(c == 200 and d.get("id") and d.get("status") == "PENDING"
                     and code_ok and unit_ok and region_ok,
                     f"[{db}] 申请组织 {body['code']} 落组织代码", f"{c} {json.dumps(r, ensure_ascii=False)[:250]}")
    for key in ("region", "unit", "solo"):
        oid = (created.get(key) or {}).get("id")
        if oid:
            c, r, _ = super_client.call("POST", f"/api/saas/organizations/{oid}/review", {"approve": True})
            report.check(c == 200 and (data_of(r) or {}).get("status") == "ACTIVE",
                         f"[{db}] 超管审核组织 {key}", f"{c} {json.dumps(r, ensure_ascii=False)[:200]}")

    region_id = (created.get("region") or {}).get("id")
    unit_id = (created.get("unit") or {}).get("id")
    for label, body in [
        ("地区管理员 rc_admin", {"username": "rc_admin", "password": "admin123", "realName": "地区管理员",
                             "role": "ROLE_REGION_ADMIN", "orgId": region_id, "orgCode": "REGION_01",
                             "regionCode": "REGION_01"}),
        ("单位管理员 uc_admin", {"username": "uc_admin", "password": "admin123", "realName": "单位管理员",
                             "role": "ROLE_UNIT_ADMIN", "orgId": unit_id, "orgCode": "UNIT_01",
                             "regionCode": "REGION_01", "unitCode": "UNIT_01"}),
        ("单位成员教师 member_teacher", {"username": "member_teacher", "password": "teacher123",
                                   "realName": "单位成员教师", "role": "TEACHER",
                                   "orgId": unit_id, "orgCode": "UNIT_01",
                                   "regionCode": "REGION_01", "unitCode": "UNIT_01"}),
    ]:
        c, r, _ = super_client.call("POST", "/api/system/users", body)
        report.check(c == 200 and (data_of(r) or {}).get("username") == body["username"],
                     f"[{db}] 创建 {label}", f"{c} {json.dumps(r, ensure_ascii=False)[:250]}")
    return server_id, created


def run_server_console(client, report, db):
    """服务器管理员端：备份、迁移信息、健康详情、审计、入驻扫描、异步任务。"""
    c, r, _ = client.call("POST", "/api/backup/now", {})
    bf = (data_of(r) or {}).get("fileName") or (data_of(r) or {}).get("name")
    c2, r2, _ = client.call("GET", "/api/backup/list")
    bks = data_of(r2) or []
    report.check(c == 200 and c2 == 200 and bf and any(x.get("fileName") == bf or x.get("name") == bf for x in bks),
                 f"[{db}] 服务器管理员手动备份并列入清单", f"{c}/{c2} {json.dumps(r, ensure_ascii=False)[:250]}")
    if bf:
        c3, blob, _ = client.call("GET", f"/api/backup/download/{bf}", raw=True, timeout=180)
        report.check(c3 == 200 and isinstance(blob, bytes) and len(blob) > 1000,
                     f"[{db}] 备份文件真实下载 ({len(blob) if isinstance(blob, bytes) else 0}B)", f"{c3}")

    cur = _ok(client, report, db, "数据库迁移当前信息", "GET", "/api/db-migration/current")
    tgts = _ok(client, report, db, "数据库迁移目标列表", "GET", "/api/db-migration/targets")
    # mariadb 走 mysql 协议族，迁移服务按协议归类型为 mysql
    expect_type = {"mariadb": "mysql"}.get(db, db)
    report.check(cur.get("type") == expect_type and cur.get("tableCount", 0) >= 25
                 and isinstance(tgts, list) and len(tgts) >= 2,
                 f"[{db}] 迁移信息真实库类型与表数 {cur.get('type')}/{cur.get('tableCount')} targets={tgts}",
                 f"{json.dumps(cur, ensure_ascii=False)[:250]} targets={tgts}")
    c, r, _ = client.call("POST", "/api/db-migration/test", {"target": {"type": cur.get("type")}})
    report.check(c == 200, f"[{db}] 数据库迁移连通性测试", f"{c} {json.dumps(r, ensure_ascii=False)[:200]}")

    for path in ("/api/system/health-detail", "/api/system/logs", "/api/audit/logs", "/api/auth/login-logs"):
        c, r, _ = client.call("GET", path)
        report.check(c == 200 and data_of(r) is not None,
                     f"[{db}] 服务器运维 {path}", f"{c} {json.dumps(data_of(r), ensure_ascii=False)[:200]}")


def run_region_console(client, report, db, server_id, created):
    """地区管理员端：地区工作台、下属组织、联赛开启、403 隔离。"""
    ok, user = login(client, report, db, "地区管理员 rc_admin",
                     {"username": "rc_admin", "password": "admin123",
                      "entry": "REGION", "parentId": server_id})
    if not ok:
        return None
    ov = _ok(client, report, db, "地区工作台", "GET", "/api/saas/region-overview")
    report.check(isinstance(ov, dict) and "service" not in ov and "database" not in ov
                 and (ov.get("region") or {}).get("code") == "REGION_01"
                 and isinstance(ov.get("units"), list),
                 f"[{db}] 地区工作台仅含本地区数据且隔离服务器信息",
                 f"{json.dumps(ov, ensure_ascii=False)[:300]}")
    orgs = _ok(client, report, db, "地区下属组织列表", "GET", "/api/saas/organizations")
    codes = {x.get("code") for x in orgs} if isinstance(orgs, list) else set()
    report.check({"REGION_01", "UNIT_01"}.issubset(codes) and "UNIT_SOLO" not in codes,
                 f"[{db}] 地区仅见本地区与下属组织 codes={codes}", f"{codes}")
    # 越权审核非本地区组织
    solo_id = (created.get("solo") or {}).get("id")
    if solo_id:
        _forbidden(client, report, db, "地区管理员审核其他组织", "POST",
                   f"/api/saas/organizations/{solo_id}/review", {"approve": True})

    # 联赛开关与编排入口
    rid = (created.get("region") or {}).get("id")
    lg = _ok(client, report, db, "地区开启联赛", "POST", f"/api/saas/organizations/{rid}/league",
             {"leagueEnabled": True})
    report.check(lg.get("leagueEnabled") is True, f"[{db}] 联赛开关落库", f"{lg}")
    c, r, _ = client.call("GET", "/api/saas/leagues")
    leagues = data_of(r) or []
    report.check(c == 200 and any(x.get("code") == "REGION_01" and x.get("unitCount", 0) >= 1
                                  for x in leagues),
                 f"[{db}] 联赛配置含下属单位数", f"{c} {json.dumps(leagues, ensure_ascii=False)[:250]}")
    st = _ok(client, report, db, "启动地区联赛进入编排", "POST", "/api/saas/leagues/start",
             {"regionOrgId": rid, "leagueName": "全功能地区联赛", "season": "联赛"})
    report.check(st.get("arrangeUrl") == "/region/leagues" and st.get("meetId")
                 and st.get("unitCount", 0) >= 1,
                 f"[{db}] 联赛届激活与编排入口", f"{json.dumps(st, ensure_ascii=False)[:250]}")
    active = _ok(client, report, db, "地区联赛届为当前届", "GET", "/api/meets/active")
    report.check(active.get("id") == st.get("meetId") and active.get("leagueEnabled") is True,
                 f"[{db}] 联赛届带 leagueEnabled 生效", f"{active}")

    # 地区管理员无权访问服务器运维与设置
    for label, path in [
        ("服务器总览", "/api/saas/overview"),
        ("数据库迁移当前", "/api/db-migration/current"),
        ("数据库备份", "/api/backup/list"),
        ("健康检查详情", "/api/system/health-detail"),
        ("检查更新", "/api/system/update/check"),
        ("用户管理", "/api/system/users"),
    ]:
        _forbidden(client, report, db, label, "GET", path)
    return st


def run_unit_console(client, report, db, created):
    """单位管理员端：业务编排权限放行 + 平台级功能 403 隔离。"""
    rid = (created.get("region") or {}).get("id")
    ok, _ = login(client, report, db, "单位管理员 uc_admin",
                  {"username": "uc_admin", "password": "admin123",
                   "entry": "UNIT_ADMIN", "parentId": rid})
    if not ok:
        return
    for label, path in [
        ("班级列表", "/api/classes"), ("运动员列表", "/api/athletes"),
        ("赛程列表", "/api/schedule"), ("系统配置", "/api/system/config"),
        ("日程配置", "/api/system/meet-schedule"), ("积分规则", "/api/system/scoring-rule"),
        ("号码簿规则", "/api/system/number-rule"), ("编排规则", "/api/system/arrange-rule"),
        ("年级列表", "/api/system/grades"), ("成绩统计", "/api/statistics/score"),
    ]:
        _ok(client, report, db, label, "GET", path)
    for label, path in [
        ("服务器总览", "/api/saas/overview"),
        ("地区工作台", "/api/saas/region-overview"),
        ("数据库迁移", "/api/db-migration/current"),
        ("数据库备份", "/api/backup/list"),
        ("健康检查详情", "/api/system/health-detail"),
        ("检查更新", "/api/system/update/check"),
        ("用户管理", "/api/system/users"),
    ]:
        _forbidden(client, report, db, label, "GET", path)


def run_member_console(client, report, db):
    """单位成员/教师：原运动会编排能力放行 + 平台级功能 403 隔离。"""
    ok, _ = login(client, report, db, "单位成员 teacher",
                  {"username": "member_teacher", "password": "teacher123", "entry": "MEMBER",
                   "regionCode": "REGION_01", "unitCode": "UNIT_01"})
    if not ok:
        return
    for label, path in [
        ("编排赛程", "/api/schedule"), ("冲突检测", "/api/arrange/conflicts"),
        ("兼项统计", "/api/arrange/co-occurrence"), ("系统配置", "/api/system/config"),
    ]:
        _ok(client, report, db, label, "GET", path)
    for label, path in [
        ("服务器总览", "/api/saas/overview"),
        ("数据库迁移", "/api/db-migration/current"),
        ("数据库备份", "/api/backup/list"),
        ("健康检查详情", "/api/system/health-detail"),
        ("检查更新", "/api/system/update/check"),
    ]:
        _forbidden(client, report, db, label, "GET", path)


def run_all(remote, report, db):
    super_client = Client()
    ok, _ = login(super_client, report, db, "服务器管理员 super",
                  {"username": "super", "password": "super123", "entry": "SERVER"})
    if not ok:
        return {}
    server_id, created = setup_orgs_and_accounts(super_client, report, db)
    run_server_console(super_client, report, db)
    region_client = Client()
    st = run_region_console(region_client, report, db, server_id, created)
    run_unit_console(Client(), report, db, created)
    run_member_console(Client(), report, db)
    return {"super": super_client, "region": region_client, "created": created, "league": st}
