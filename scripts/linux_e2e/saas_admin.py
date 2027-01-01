# -*- coding: utf-8 -*-
"""服务器管理员总览、组织/单位代码落库、区域组织与联赛编排、异步导出任务验证。"""
import time
import zipfile
import io
import json

from business import data_of


def _columns(remote, db, table):
    if db == "postgres":
        cmd = ("echo 1234 | sudo -S -p '' -u postgres psql -d sports_e2e_pg -tAc "
               f"\"SELECT string_agg(column_name, ',') FROM information_schema.columns "
               f"WHERE table_name='{table}'\"")
    else:
        cli = ("MYSQL_PWD=1234 /opt/mysql8/usr/bin/mysql -h 127.0.0.1 -P 3307 -uroot -N -B"
               if db == "mysql" else "MYSQL_PWD=1234 mysql -uroot -N -B")
        cmd = f"{cli} sports_e2e_{'mysql8' if db == 'mysql' else 'mysql'} -e \"SHOW COLUMNS FROM {table}\" | awk '{{print $1}}' | tr '\\n' ','"
    rc, out, err = remote.exec(cmd, timeout=40)
    return out.strip()


def _scalar(remote, db, statement):
    if db == "postgres":
        cmd = "echo 1234 | sudo -S -p '' -u postgres psql -d sports_e2e_pg -tAc \"" + statement + "\""
    else:
        cli = ("MYSQL_PWD=1234 /opt/mysql8/usr/bin/mysql -h 127.0.0.1 -P 3307 -uroot -N -B"
               if db == "mysql" else "MYSQL_PWD=1234 mysql -uroot -N -B")
        cmd = cli + " sports_e2e_" + ("mysql8" if db == "mysql" else "mysql") + " -e \"" + statement + "\""
    rc, out, err = remote.exec(cmd, timeout=40)
    # sudo -S 在部分环境会向 stdout 追加认证提示，标量查询只取首行
    return rc, (out.splitlines()[0].strip() if out.strip() else ""), err.strip()


def run_saas_admin(remote, client, region_client, report, db):
    # 1. 数据库表列：组织代码 / 单位代码 / 联赛字段 / 异步任务表
    for table, required in [
        ("saas_organization", ["region_code", "unit_code", "league_enabled", "league_meet_id"]),
        ("sys_user", ["region_code", "unit_code"]),
        ("sports_meet", ["region_code", "unit_code", "league_enabled", "league_name"]),
        ("saas_async_task", ["task_type", "ref_id", "status", "progress"]),
    ]:
        cols = _columns(remote, db, table)
        missing = [c for c in required if c not in cols]
        report.check(not missing, f"[{db}] 表 {table} 含组织代码/单位代码等列", f"missing={missing} cols={cols[:160]}")

    # 2. 组织代码与单位代码回填
    rc, out, err = _scalar(remote, db,
        "SELECT code || '|' || COALESCE(region_code,'') || '|' || COALESCE(unit_code,'') FROM saas_organization WHERE code='UNIT_01'"
        if db == "postgres" else
        "SELECT CONCAT(code,'|',IFNULL(region_code,''),'|',IFNULL(unit_code,'')) FROM saas_organization WHERE code='UNIT_01'")
    report.check(rc == 0 and out == "UNIT_01|REGION_01|UNIT_01",
                 f"[{db}] 单位组织回填组织代码与单位代码", f"rc={rc} out={out} err={err[:120]}")
    rc, out, err = _scalar(remote, db,
        ("SELECT COALESCE(region_code,'') || '|' || COALESCE(unit_code,'') FROM sys_user WHERE username='unit_admin'"
         if db == "postgres" else
         "SELECT CONCAT(IFNULL(region_code,''),'|',IFNULL(unit_code,'')) FROM sys_user WHERE username='unit_admin'"))
    report.check(rc == 0 and out == "REGION_01|UNIT_01",
                 f"[{db}] 用户表组织代码与单位代码", f"rc={rc} out={out} err={err[:120]}")

    # 3. 服务器管理员总览
    c, r, _ = client.call("GET", "/api/saas/overview")
    ov = data_of(r) if isinstance(r, dict) else {}
    sections = ["service", "database", "organizations", "exports", "onboarding", "tasks", "logs"]
    report.check(c == 200 and all(k in ov for k in sections)
                 and ov.get("service", {}).get("status") == "UP"
                 and ov.get("database", {}).get("status") == "UP"
                 and ov.get("organizations", {}).get("total", 0) >= 4,
                 f"[{db}] 服务器管理员总览（服务/数据库/组织/导出/任务/入驻）",
                 f"{c} keys={list(ov.keys())} orgs={ov.get('organizations', {}).get('total')}")
    org_rows = ov.get("organizations", {}).get("rows", [])
    report.check(any(x.get("regionCode") == "REGION_01" and x.get("unitCode") == "UNIT_01"
                     for x in org_rows),
                 f"[{db}] 总览组织含组织代码与单位代码", f"rows={org_rows[:4]}")
    c, _, _ = region_client.call("GET", "/api/saas/overview")
    report.check(c == 403, f"[{db}] 地区管理员无权访问服务器总览", f"{c}")

    # 4. 区域管理员可见并管理下属组织
    c, r, _ = region_client.call("GET", "/api/saas/organizations")
    visible = data_of(r) if isinstance(r, dict) else []
    codes = {x.get("code") for x in visible} if isinstance(visible, list) else set()
    report.check(c == 200 and {"REGION_01", "UNIT_01"}.issubset(codes) and "UNIT_SOLO" not in codes,
                 f"[{db}] 区域管理员仅看本地区与下属组织", f"{c} codes={codes}")
    c, r, _ = client.call("POST", "/api/saas/organizations/apply", {
        "code": "UNIT_REGION_NEW", "name": "地区新增单位", "level": "UNIT", "parentCode": "REGION_01"})
    new_org = data_of(r) if isinstance(r, dict) else {}
    report.check(c == 200 and new_org.get("regionCode") == "REGION_01"
                 and new_org.get("unitCode") == "UNIT_REGION_NEW",
                 f"[{db}] 新申请单位落库组织代码与单位代码", f"{c} {str(r)[:250]}")
    c, r, _ = region_client.call("POST", f"/api/saas/organizations/{new_org.get('id')}/review", {"approve": True})
    d = data_of(r) if isinstance(r, dict) else {}
    report.check(c == 200 and d.get("status") == "ACTIVE",
                 f"[{db}] 区域管理员审核下属单位", f"{c} {str(r)[:250]}")
    # 区域管理员不可审核非本地区组织
    c, r, _ = client.call("GET", "/api/saas/organizations")
    all_orgs = data_of(r) if isinstance(r, dict) else []
    solo_id = next((x.get("id") for x in all_orgs if x.get("code") == "UNIT_SOLO"), None)
    if solo_id:
        c, _, _ = region_client.call("POST", f"/api/saas/organizations/{solo_id}/review",
                                     {"approve": True, "reason": "越权测试"})
        report.check(c == 403, f"[{db}] 区域管理员越权审核其他组织被拒绝", f"{c}")

    # 5. 联赛开关与进入编排逻辑
    region_id = next((x.get("id") for x in all_orgs if x.get("code") == "REGION_01"), None)
    c, r, _ = region_client.call("POST", f"/api/saas/organizations/{region_id}/league",
                                 {"leagueEnabled": True})
    d = data_of(r) if isinstance(r, dict) else {}
    report.check(c == 200 and d.get("leagueEnabled") is True,
                 f"[{db}] 区域管理员开启联赛", f"{c} {str(r)[:250]}")
    c, r, _ = region_client.call("GET", "/api/saas/leagues")
    leagues = data_of(r) if isinstance(r, dict) else []
    report.check(c == 200 and any(x.get("code") == "REGION_01" and x.get("unitCount", 0) >= 2
                                  for x in leagues),
                 f"[{db}] 联赛配置含下属单位数", f"{c} {str(r)[:250]}")
    c, r, _ = region_client.call("POST", "/api/saas/leagues/start", {
        "regionOrgId": region_id, "leagueName": "测试地区联赛", "season": "联赛"})
    start = data_of(r) if isinstance(r, dict) else {}
    meet_id = start.get("meetId")
    report.check(c == 200 and meet_id and start.get("arrangeUrl") == "/region/leagues"
                 and start.get("unitCount", 0) >= 2,
                 f"[{db}] 开启联赛进入编排逻辑", f"{c} {str(r)[:300]}")
    c, r, _ = region_client.call("GET", "/api/meets/active")
    active = data_of(r) if isinstance(r, dict) else {}
    report.check(c == 200 and active.get("id") == meet_id and active.get("leagueEnabled") is True
                 and active.get("regionCode") == "REGION_01",
                 f"[{db}] 联赛届已激活并带组织代码", f"{c} {str(r)[:300]}")
    c, r, _ = region_client.call("POST", "/api/saas/leagues/start", {"regionOrgId": region_id})
    report.check(c == 200 and (data_of(r) or {}).get("meetId") == meet_id,
                 f"[{db}] 重复开启联赛复用同一届", f"{c} {str(r)[:250]}")

    # 6. 异步导出生成与任务状态跟踪（地区申请自身范围 → 超管审核生成 → 地区下载）
    c, r, _ = region_client.call("POST", "/api/saas/exports", {"format": "SQLITE"})
    exp = data_of(r) if isinstance(r, dict) else {}
    exp_id = exp.get("id")
    report.check(c == 200 and exp_id and exp.get("organizationCode") == "REGION_01",
                 f"[{db}] 地区申请异步导出包", f"{c} {str(r)[:250]}")
    c, r, _ = client.call("POST", f"/api/saas/exports/{exp_id}/review", {"approve": True})
    report.check(c == 200, f"[{db}] 审核异步导出申请", f"{c} {str(r)[:200]}")
    c, r, _ = client.call("POST", f"/api/saas/exports/{exp_id}/generate-async", {})
    task = data_of(r) if isinstance(r, dict) else {}
    task_id = task.get("id")
    report.check(c == 200 and task_id and task.get("taskType") == "EXPORT_GENERATE",
                 f"[{db}] 提交异步导出任务", f"{c} {str(r)[:250]}")
    done = None
    for _ in range(60):
        c, r, _ = client.call("GET", f"/api/saas/tasks/{task_id}")
        done = data_of(r) if isinstance(r, dict) else {}
        if done.get("status") in ("SUCCESS", "FAILED"):
            break
        time.sleep(0.5)
    report.check(c == 200 and done.get("status") == "SUCCESS" and done.get("progress") == 100,
                 f"[{db}] 异步任务执行成功", f"{c} {str(r)[:250]}")
    c, r, _ = client.call("GET", "/api/saas/tasks")
    tasks = data_of(r) if isinstance(r, dict) else []
    report.check(c == 200 and any(t.get("id") == task_id for t in tasks),
                 f"[{db}] 异步任务列表可见", f"{c} count={len(tasks) if isinstance(tasks, list) else -1}")
    c, r, _ = client.call("GET", f"/api/saas/exports/{exp_id}/download", raw=True)
    report.check(c == 403, f"[{db}] 超管下载地区导出包被拒绝", f"{c}")
    c, r, _ = region_client.call("GET", f"/api/saas/exports/{exp_id}/download", raw=True)
    ok = c == 200 and isinstance(r, bytes) and r[:2] == b"PK"
    if ok:
        try:
            with zipfile.ZipFile(io.BytesIO(r)) as z:
                manifest = json.loads(z.read("manifest.json").decode("utf-8"))
                ok = (manifest.get("scopedOnly") is True
                      and manifest.get("organization") == "REGION_01")
        except Exception:
            ok = False
    report.check(ok, f"[{db}] 异步生成的本组织导出包可下载", f"{c} bytes={len(r) if isinstance(r, bytes) else 0}")

    # 7. 总览最终刷新（包含联赛、异步任务、导出下载）
    c, r, _ = client.call("GET", "/api/saas/overview")
    ov2 = data_of(r) if isinstance(r, dict) else {}
    report.check(c == 200 and ov2.get("organizations", {}).get("leagues", 0) >= 1
                 and ov2.get("tasks", {}).get("success", 0) >= 1,
                 f"[{db}] 总览实时反映联赛与异步任务",
                 f"leagues={ov2.get('organizations', {}).get('leagues')} tasks={ov2.get('tasks', {}).get('success')}")
    return not report.failed


def run_default_accounts(remote, report, db):
    """验证 super/super123、root/root123、admin/admin123 三套默认账号与独立控制台权限隔离。"""
    from remote import Client

    rc, server_id, err = _scalar(remote, db, "SELECT id FROM saas_organization WHERE code='SERVER'")
    report.check(rc == 0 and server_id.isdigit(), f"[{db}] 查询服务器组织 ID", f"rc={rc} out={server_id} err={err[:120]}")
    parent_id = int(server_id) if server_id.isdigit() else None

    super_client = Client()
    c, r, _ = super_client.call("POST", "/api/auth/login", {
        "username": "super", "password": "super123", "entry": "SERVER"})
    u = (r.get("data") or {}).get("user") if isinstance(r, dict) else None
    report.check(c == 200 and u and u.get("role") == "ROLE_SUPER_ADMIN",
                 f"[{db}] 服务器管理员 super/super123 登录", f"{c} {str(r)[:220]}")

    region_client = Client()
    c, r, _ = region_client.call("POST", "/api/auth/login", {
        "username": "root", "password": "root123", "entry": "REGION", "parentId": parent_id})
    u = (r.get("data") or {}).get("user") if isinstance(r, dict) else None
    report.check(c == 200 and u and u.get("role") == "ROLE_REGION_ADMIN",
                 f"[{db}] 地区管理员 root/root123 登录", f"{c} {str(r)[:220]}")

    member_client = Client()
    c, r, _ = member_client.call("POST", "/api/auth/login", {
        "username": "admin", "password": "admin123", "entry": "MEMBER",
        "regionCode": "ROOT_REGION", "unitCode": "ROOT_UNIT"})
    report.check(c == 200, f"[{db}] 单位成员 admin/admin123 登录", f"{c} {str(r)[:220]}")

    c, r, _ = Client().call("POST", "/api/auth/login", {
        "username": "root", "password": "root123", "entry": "SERVER"})
    report.check(c in (400, 403), f"[{db}] 地区管理员走服务器入口被拒绝", f"{c} {str(r)[:180]}")

    c, r, _ = Client().call("POST", "/api/auth/login", {
        "username": "super", "password": "super123", "entry": "REGION", "parentId": parent_id})
    report.check(c in (400, 403), f"[{db}] 服务器管理员走地区入口被拒绝", f"{c} {str(r)[:180]}")

    c, r, _ = region_client.call("GET", "/api/saas/region-overview")
    ov = data_of(r) if isinstance(r, dict) else {}
    report.check(c == 200 and ov.get("region", {}).get("code") == "ROOT_REGION" and "units" in ov,
                 f"[{db}] 地区工作台返回本地区数据", f"{c} {str(r)[:220]}")

    c, r, _ = region_client.call("GET", "/api/saas/overview")
    report.check(c == 403, f"[{db}] 地区管理员不可访问服务器总览", f"{c}")

    c, r, _ = super_client.call("GET", "/api/saas/overview")
    report.check(c == 200, f"[{db}] 服务器管理员可访问服务器总览", f"{c}")

    c, r, _ = region_client.call("GET", "/api/classes")
    report.check(c == 200, f"[{db}] 地区管理员可进入联赛编排业务接口", f"{c} {str(r)[:160]}")
