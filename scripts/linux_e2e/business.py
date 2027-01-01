# -*- coding: utf-8 -*-
"""核心业务链路：安装、认证、Excel 导入、赛程编排、成绩、导出、顺延复制。"""
import json
import os
import time

SEED_PATH = os.environ.get(
    "SPORTS_SEED_XLSX",
    r"C:/Users/QBZ95/AppData/Local/Temp/sports_stress/seed.xlsx",
)


def data_of(resp):
    if isinstance(resp, dict) and "data" in resp:
        return resp["data"]
    return resp


def total_of(resp):
    d = data_of(resp)
    if isinstance(d, dict):
        for k in ("totalElements", "total"):
            if k in d:
                return d[k]
        if "content" in d:
            return len(d["content"])
    if isinstance(d, list):
        return len(d)
    return None


def install(client, report, db):
    body = {
        "siteName": f"Linux E2E {db}",
        "siteDescription": "cross-db validation",
        "adminUsername": "admin",
        "adminPassword": "admin123",
        "dbType": db,
    }
    for attempt in range(3):
        code, r, _ = client.call("POST", "/api/setup/install", body, timeout=90)
        if code == 200:
            return report.check(True, f"[{db}] 安装向导")
        time.sleep(2)
    report.check(False, f"[{db}] 安装向导", f"{code} {str(r)[:300]}")
    return False


def login(client, report, db, username="admin", password="admin123", entry=None, extra=None):
    body = {"username": username, "password": password}
    if entry:
        body["entry"] = entry
    if extra:
        body.update(extra)
    code, r, _ = client.call("POST", "/api/auth/login", body)
    ok = code == 200 and client.cookie("sports_access_token") is not None
    report.check(ok, f"[{db}] 登录 {username} entry={entry or 'DEFAULT'}", f"{code} {str(r)[:250]}")
    return ok


def auth_chain(client, report, db):
    code, health, _ = client.call("GET", "/api/system/health")
    report.check(code == 200 and "3.1.3" in json.dumps(health, ensure_ascii=False),
                 f"[{db}] 健康检查与版本", f"{code} {str(health)[:200]}")
    code, profile, _ = client.call("GET", "/api/auth/profile")
    report.check(code == 200 and (data_of(profile) or {}).get("username") == "admin",
                 f"[{db}] Cookie 读取 profile", f"{code} {str(profile)[:200]}")
    code, _, _ = client.call("POST", "/api/auth/logout", {}, headers={"X-Requested-With": ""})
    report.check(code == 403, f"[{db}] 写请求缺 CSRF 头 403", f"got {code}")
    code, logs, _ = client.call("GET", "/api/auth/login-logs")
    report.check(code == 200, f"[{db}] 登录审计日志", f"{code} {str(logs)[:200]}")
    code, r, _ = client.call("POST", "/api/auth/refresh", {})
    report.check(code == 200, f"[{db}] 刷新令牌", f"{code} {str(r)[:200]}")


def seed_import(client, report, db):
    with open(SEED_PATH, "rb") as f:
        content = f.read()
    form = {"files": ("seed.xlsx", content,
                      "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet")}
    code, r, _ = client.call("POST", "/api/excel/import-multi", form, timeout=600)
    summary = (data_of(r) or {}).get("summary", {}) if isinstance(r, dict) else {}
    report.check(code == 200 and int(summary.get("failed", 1)) == 0
                 and int(summary.get("imported", 0)) >= 1840,
                 f"[{db}] Excel 多表导入 {summary}", f"{code} {str(r)[:300]}")
    expected = {
        "/api/events": 19,
        "/api/classes?page=1&size=1": 24,
        "/api/athletes?page=1&size=1": 600,
        "/api/registrations?page=1&size=1": 1200,
        "/api/venues": 4,
    }
    actual = {}
    for path, want in expected.items():
        c, resp, _ = client.call("GET", path)
        got = total_of(resp)
        actual[path.split("?")[0]] = got
        report.check(c == 200 and got == want, f"[{db}] {path.split('?')[0]} 数量 {got}/{want}",
                     f"{c} {str(resp)[:200]}")
    return actual


def schedule_and_results(client, report, db):
    code, r, _ = client.call("POST", "/api/schedule/plan", {"days": 1})
    report.check(code == 200, f"[{db}] 规划预演 /schedule/plan", f"{code} {str(r)[:250]}")
    code, r, _ = client.call("POST", "/api/schedule/auto", {"days": 1})
    report.check(code == 200, f"[{db}] 自动赛程 /schedule/auto", f"{code} {str(r)[:250]}")
    code, r, _ = client.call("GET", "/api/schedule")
    report.check(code == 200, f"[{db}] 赛程列表", f"{code} {str(r)[:200]}")
    code, r, _ = client.call("GET", "/api/schedule/verify")
    report.check(code == 200, f"[{db}] 赛程校验", f"{code} {str(r)[:200]}")
    for path in ("/api/arrange/conflicts", "/api/arrange/conflicts/statistics",
                 "/api/arrange/co-occurrence", "/api/arrange/styles",
                 "/api/registrations/headcount-plan", "/api/statistics/registration-progress"):
        c, resp, _ = client.call("GET", path)
        report.check(c == 200, f"[{db}] {path}", f"{c} {str(resp)[:200]}")
    code, r, _ = client.call("GET", "/api/events")
    events = data_of(r) if isinstance(r, dict) else []
    eid = None
    if isinstance(events, list) and events:
        eid = events[0].get("id")
        code2, r2, _ = client.call("POST", f"/api/arrange/events/{eid}", {"style": "AUTO"})
        report.check(code2 == 200, f"[{db}] 直接编排项目 {eid}", f"{code2} {str(r2)[:250]}")
        code2, r2, _ = client.call("POST", f"/api/results/events/{eid}/calculate-ranking", {})
        report.check(code2 == 200, f"[{db}] 成绩排名计算", f"{code2} {str(r2)[:250]}")
        code2, r2, _ = client.call("GET", f"/api/results/events/{eid}/ranking")
        report.check(code2 == 200, f"[{db}] 成绩排名查询", f"{code2} {str(r2)[:200]}")
    exports = [
        "/api/excel/export/order-book", "/api/excel/export/result-book",
        "/api/schedule/export", "/api/registrations/export", "/api/arrange/export-all",
    ]
    if eid:
        exports.append(f"/api/excel/export/arrangement?eventId={eid}")
    for path in exports:
        c, resp, _ = client.call("GET", path, raw=True)
        report.check(c == 200 and isinstance(resp, bytes) and len(resp) > 1000,
                     f"[{db}] 导出 {path} ({len(resp) if isinstance(resp, bytes) else 0}B)",
                     f"{c} {str(resp)[:200]}")


def clone_meet(client, report, db):
    """顺延复制：在 MySQL/PG 上真正落地届内复合唯一约束校验。"""
    code, r, _ = client.call("GET", "/api/meets/active")
    src_meet = (data_of(r) or {}).get("id")
    code, r, _ = client.call("POST", "/api/meets", {
        "edition": 2, "season": "秋季", "year": 2027, "location": "Linux E2E",
        "active": True, "copyFromActive": True,
    })
    d = data_of(r) if isinstance(r, dict) else {}
    new_meet = d.get("id") if isinstance(d, dict) else None
    report.check(code == 200 and new_meet is not None,
                 f"[{db}] 新建第2届并顺延复制 (src={src_meet})", f"{code} {str(r)[:300]}")
    if not new_meet:
        return
    for path, want in [("/api/classes?page=1&size=1", 24),
                       ("/api/athletes?page=1&size=1", 600),
                       ("/api/registrations?page=1&size=1", 1200),
                       ("/api/events", 19)]:
        c, resp, _ = client.call("GET", path)
        got = total_of(resp)
        report.check(c == 200 and got == want, f"[{db}] 新届 {path.split('?')[0]} {got}/{want}",
                     f"{c} {str(resp)[:200]}")
    code, r, _ = client.call("GET", "/api/db-migration/current")
    report.check(code == 200, f"[{db}] 数据库信息", f"{code} {str(r)[:200]}")
