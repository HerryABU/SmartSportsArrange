#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""全链条 HTTP 端到端检查：认证 → 届次 → 基础数据 → 报名 → 编排 → 成绩 → 导出 → 顺延复制 → 迁移信息。

运行前提：隔离目录中的真实 jar 已启动、admin 密码已固定为 Smoke@2026。
所有断言只针对隔离库，真实库零改动。用法：python3 check_full_chain_http.py <base_url> <db_path>
"""

import http.cookiejar
import json
import sqlite3
import sys
import urllib.error
import urllib.request
import uuid

BASE = sys.argv[1].rstrip("/")
DB = sys.argv[2]
PASS = 0
FAIL = 0
FAILED_NAMES = []


def phase(title):
    print(f"\n===== {title} =====", flush=True)


def check(cond, name, detail=""):
    global PASS, FAIL
    if cond:
        PASS += 1
        print(f"  PASS {name}", flush=True)
    else:
        FAIL += 1
        FAILED_NAMES.append(name)
        print(f"  FAIL {name}" + (f" | {detail}" if detail else ""), flush=True)
    return bool(cond)


class Client:
    def __init__(self, with_cookie=True):
        self.jar = http.cookiejar.CookieJar() if with_cookie else None
        handlers = [urllib.request.HTTPCookieProcessor(self.jar)] if with_cookie else []
        self.opener = urllib.request.build_opener(*handlers)

    def call(self, method, path, body=None, headers=None, raw=False, raw_body=False):
        hdr = {"X-Requested-With": "XMLHttpRequest"}
        if headers:
            hdr.update(headers)
        data = None
        if body is not None:
            data = body if (raw_body or isinstance(body, bytes)) else json.dumps(body, ensure_ascii=False).encode("utf-8")
            if "Content-Type" not in hdr:
                hdr["Content-Type"] = "application/json"
        req = urllib.request.Request(BASE + path, data=data, headers=hdr, method=method)
        try:
            with self.opener.open(req, timeout=90) as resp:
                payload = resp.read()
                if raw:
                    return resp.status, payload, dict(resp.headers)
                try:
                    return resp.status, json.loads(payload.decode("utf-8")), dict(resp.headers)
                except Exception:
                    return resp.status, payload.decode("utf-8", "replace"), dict(resp.headers)
        except urllib.error.HTTPError as e:
            payload = e.read()
            try:
                parsed = json.loads(payload.decode("utf-8"))
            except Exception:
                parsed = payload.decode("utf-8", "replace")
            return e.code, parsed, dict(e.headers)

    def upload(self, path, field, filename, content, content_type="application/vnd.openxmlformats-officedocument.spreadsheetml.sheet"):
        boundary = "----SportsE2E" + uuid.uuid4().hex
        body = (
            f"--{boundary}\r\n"
            f'Content-Disposition: form-data; name="{field}"; filename="{filename}"\r\n'
            f"Content-Type: {content_type}\r\n\r\n"
        ).encode("utf-8") + content + f"\r\n--{boundary}--\r\n".encode("utf-8")
        return self.call("POST", path, body, headers={
            "Content-Type": f"multipart/form-data; boundary={boundary}"
        }, raw_body=True)


def data_of(res):
    _, obj, _ = res
    return obj.get("data") if isinstance(obj, dict) else None


def rows_of(d):
    if isinstance(d, list):
        return d
    if isinstance(d, dict):
        for k in ("records", "items", "list", "rows"):
            if isinstance(d.get(k), list):
                return d[k]
    return []


client = Client()
anon = Client(with_cookie=False)

# ---------- P0 系统与认证链 ----------
phase("P0 健康检查与认证链")
code, health, _ = anon.call("GET", "/api/system/health")
ok = check(code == 200 and isinstance(health, dict), "health 200", str(health)[:200])
if ok:
    check(str(data_of((code, health, {})) or health.get("data", {}).get("version", "")).find("3.1.3") >= 0,
          "版本号 3.1.3", json.dumps(health, ensure_ascii=False)[:300])

code, login, hdr = client.call("POST", "/api/auth/login", {"username": "admin", "password": "Smoke@2026"})
cookies = {c.name: c for c in client.jar}
access_cookie = cookies.get("sports_access_token")
check(code == 200 and access_cookie is not None, "登录下发 HttpOnly Cookie", f"{code} {str(login)[:200]}")
check(access_cookie is not None and access_cookie.has_nonstandard_attr("HttpOnly"), "access cookie 为 HttpOnly")
check(isinstance(login, dict) and login.get("data", {}).get("accessToken") is None,
      "响应体不向 JS 暴露明文 token", str(login)[:200])

code, profile, _ = client.call("GET", "/api/auth/profile")
check(code == 200 and (data_of((code, profile, {})) or {}).get("username") == "admin",
      "Cookie 会话可读取 profile", f"{code} {str(profile)[:200]}")

code, _, _ = client.call("POST", "/api/auth/logout", {}, headers={"X-Requested-With": ""})
check(code == 403, "Cookie 写请求缺 X-Requested-With 返回 403", f"got {code}")
code, _, _ = anon.call("GET", "/api/meets")
check(code == 401, "未认证访问 API 返回 401", f"got {code}")
code, logs, _ = client.call("GET", "/api/auth/login-logs")
check(code == 200 and len(rows_of(data_of((code, logs, {})))) >= 1, "登录审计日志可查", f"{code} {str(logs)[:200]}")
code, refreshed, _ = client.call("POST", "/api/auth/refresh", {})
check(code == 200, "刷新令牌成功", f"{code} {str(refreshed)[:200]}")
if not access_cookie:
    print("FATAL: 登录失败，终止后续链路")
    sys.exit(1)

# ---------- P1 届次隔离 ----------
phase("P1 新建届与届隔离")
code, active, _ = client.call("GET", "/api/meets/active")
base_meet = data_of((code, active, {})) or {}
check(code == 200 and base_meet.get("id") == 1, "默认第1届为当前届", str(base_meet)[:200])
check(active is not None and active.get("data") is not None, "active 结构正常")

code, m2, _ = client.call("POST", "/api/meets", {
    "edition": 2, "season": "秋季", "year": 2027, "location": "全链测试场",
    "active": True, "copyFromActive": False
})
meet2 = data_of((code, m2, {})) or {}
check(code == 200 and meet2.get("id") is not None, "新建第2届（不复制）", f"{code} {str(m2)[:200]}")
MEET2_ID = meet2.get("id")
if MEET2_ID is None:
    sys.exit(1)
code, ath, _ = client.call("GET", "/api/athletes?page=1&size=1")
check(code == 200 and (data_of((code, ath, {})) or {}).get("total", -1) == 0, "新届运动员视图为空", str(ath)[:200])
code, cls, _ = client.call("GET", "/api/classes?page=1&size=1")
check(code == 200 and (data_of((code, cls, {})) or {}).get("total", -1) == 0, "新届班级视图为空", str(cls)[:200])

# ---------- P2 基础数据建档 ----------
phase("P2 班级 / 场地 / 运动员 / 项目 / 裁判建档")
class_ids = []
for idx, cname in enumerate(["高一1班", "高一2班"], start=1):
    code, r, _ = client.call("POST", "/api/classes", {
        "name": cname, "grade": "高一", "code": f"G12#{idx}",
        "studentCount": 20, "isParticipating": True
    })
    d = data_of((code, r, {})) or {}
    check(code == 200 and d.get("id") is not None, f"创建班级 {cname}", f"{code} {str(r)[:200]}")
    if d.get("id"):
        class_ids.append(d["id"])
check(len(class_ids) == 2, "两个班级创建成功")

venues = [
    {"code": "FCTRA", "name": "全链跑道A", "type": "track", "capacity": 8, "parallelMax": 1, "enabled": True},
    {"code": "FCFIA", "name": "全链田赛区A", "type": "field", "capacity": 8, "parallelMax": 1, "enabled": True},
]
venue_ok = True
for v in venues:
    code, r, _ = client.call("POST", "/api/venues", v)
    venue_ok = venue_ok and code == 200
    check(code == 200, f"创建场地 {v['code']}", f"{code} {str(r)[:200]}")

athlete_ids = []
for i in range(1, 17):
    code, r, _ = client.call("POST", "/api/athletes", {
        "name": f"全链选手{i:02d}", "gender": "男", "grade": "高一",
        "number": f"FC{i:03d}", "studentId": f"FCS{i:03d}",
        "classInfo": {"id": class_ids[(i - 1) % len(class_ids)]}
    })
    d = data_of((code, r, {})) or {}
    if code == 200 and d.get("id"):
        athlete_ids.append(d["id"])
    else:
        check(False, f"创建运动员 FC{i:03d}", f"{code} {str(r)[:200]}")
check(len(athlete_ids) == 16, "16 名运动员建档成功", f"got {len(athlete_ids)}")

events = [
    {"code": "FC100", "name": "全链100米", "category": "径赛", "track": True, "laneCount": 8,
     "maxPerHeat": 8, "defaultLanes": 8, "needHeats": True, "scheduleMode": "auto",
     "defaultVenue": "全链跑道A", "defaultVenueCode": "FCTRA", "refereesPerGroup": 1},
    {"code": "FCLJ", "name": "全链跳远", "category": "田赛", "track": False, "laneCount": 8,
     "maxPerHeat": 8, "defaultLanes": 8, "needHeats": True, "scheduleMode": "auto",
     "defaultVenue": "全链田赛区A", "defaultVenueCode": "FCFIA", "refereesPerGroup": 1},
]
event_ids = {}
for e in events:
    code, r, _ = client.call("POST", "/api/events", e)
    d = data_of((code, r, {})) or {}
    check(code == 200 and d.get("id") is not None, f"创建项目 {e['code']}", f"{code} {str(r)[:200]}")
    if d.get("id"):
        event_ids[e["code"]] = d["id"]

code, r, _ = client.call("POST", "/api/system/referees", {"name": "全链裁判A", "phone": "13800001001"})
check(code == 200, "创建裁判", f"{code} {str(r)[:200]}")

# ---------- P3 报名与审批 ----------
phase("P3 报名与批量审核")
registration_ids = []
pairs = [(athlete_ids[i], event_ids["FC100"]) for i in range(8)] + \
        [(athlete_ids[i], event_ids["FCLJ"]) for i in range(8, 16)]
for aid, eid in pairs:
    if not aid or not eid:
        continue
    code, r, _ = client.call("POST", "/api/registrations", {"athleteId": aid, "eventId": eid})
    d = data_of((code, r, {})) or {}
    if code == 200 and d.get("id"):
        registration_ids.append(d["id"])
    else:
        check(False, f"报名 athlete={aid} event={eid}", f"{code} {str(r)[:200]}")
check(len(registration_ids) == 16, "16 条报名创建成功", f"got {len(registration_ids)}")

code, r, _ = client.call("PUT", "/api/registrations/batch-approve", {"ids": registration_ids})
check(code == 200, "批量审核报名通过", f"{code} {str(r)[:200]}")
code, r, _ = client.call("GET", "/api/registrations?eventId=" + str(event_ids.get("FC100", 0)))
check(code == 200 and len(rows_of(data_of((code, r, {})))) == 8, "按项目查询报名 8 条",
      f"{code} {str(r)[:200]}")
code, r, _ = client.call("GET", "/api/registrations/headcount-plan")
check(code == 200, "人数统计计划可查", f"{code} {str(r)[:200]}")

# ---------- P4 编排链 ----------
phase("P4 赛程预演 / 自动编排 / 直接编排 / 冲突检测")
code, r, _ = client.call("POST", "/api/schedule/plan", {"days": 1})
check(code == 200, "规划预演 /api/schedule/plan", f"{code} {str(r)[:200]}")
code, r, _ = client.call("POST", "/api/schedule/auto", {"days": 1})
check(code == 200, "自动编排赛程 /api/schedule/auto", f"{code} {str(r)[:200]}")
code, r, _ = client.call("GET", "/api/schedule")
d = data_of((code, r, {})) or {}
check(code == 200 and isinstance(d.get("items"), list), "赛程 DTO (ScheduleListVo) 查询", f"{code} keys={list(d.keys())}")
code, r, _ = client.call("GET", "/api/schedule/verify")
check(code == 200, "赛程自检", f"{code} {str(r)[:200]}")

eid100 = event_ids.get("FC100")
if eid100:
    code, r, _ = client.call("POST", f"/api/arrange/events/{eid100}", {"style": "AUTO"})
    check(code == 200, "执行项目编排 /api/arrange/events/{id}", f"{code} {str(r)[:200]}")
    code, r, _ = client.call("GET", f"/api/arrange/events/{eid100}")
    d = data_of((code, r, {})) or {}
    check(code == 200 and isinstance(d.get("rounds"), list), "编排视图 DTO (ArrangementViewVo)", f"{code} keys={list(d.keys())}")
    code, r, _ = client.call("GET", f"/api/arrange/events/{eid100}/verify")
    check(code == 200, "编排自检", f"{code} {str(r)[:200]}")
    code, r, _ = client.call("GET", f"/api/arrange/events/{eid100}/referees")
    check(code == 200, "编排裁判面板", f"{code} {str(r)[:200]}")
for path, name in [
    ("/api/arrange/conflicts", "冲突总表"),
    ("/api/arrange/conflicts/statistics", "冲突统计"),
    ("/api/arrange/co-occurrence", "兼项共现"),
    ("/api/arrange/styles", "款型目录"),
]:
    code, r, _ = client.call("GET", path)
    check(code == 200, name, f"{code} {str(r)[:200]}")

# ---------- P5 成绩与排名链 ----------
phase("P5 成绩录入 / 排名计算 / ResultVo 查询")
if eid100 and athlete_ids:
    code, r, _ = client.call("POST", "/api/results", {
        "eventId": eid100, "athleteId": athlete_ids[0], "rawTime": "12.50"
    })
    check(code == 200, "录入成绩", f"{code} {str(r)[:200]}")
    code, r, _ = client.call("GET", f"/api/results?eventId={eid100}")
    d = data_of((code, r, {})) or []
    check(code == 200 and isinstance(d, list) and len(d) >= 1,
          "成绩列表 DTO (ResultVo)", f"{code} {str(r)[:200]}")
    code, r, _ = client.call("POST", f"/api/results/events/{eid100}/calculate-ranking", {})
    check(code == 200, "计算排名", f"{code} {str(r)[:200]}")
    code, r, _ = client.call("GET", f"/api/results/events/{eid100}/ranking")
    check(code == 200, "查询排名", f"{code} {str(r)[:200]}")

# ---------- P6 导出与 Excel 链 ----------
phase("P6 模板 / 导出 / Excel 预览导入")
downloads = [
    ("GET", "/api/excel/template/headcount", None, "Excel 人数统计模板"),
    ("GET", "/api/excel/template/eventsimple", None, "Excel 项目表模板"),
    ("GET", "/api/excel/export/order-book", None, "秩序册导出"),
    ("GET", "/api/excel/export/result-book", None, "成绩册导出"),
    ("GET", "/api/schedule/export", None, "赛程表导出"),
    ("GET", "/api/registrations/export", None, "报名表导出"),
    ("GET", "/api/arrange/export-all", None, "全部编排导出"),
]
if eid100:
    downloads.append(("GET", f"/api/excel/export/arrangement?eventId={eid100}", None, "道次表导出"))
    downloads.append(("GET", f"/api/results/events/{eid100}/export", None, "项目成绩导出"))
tpl_bytes = None
for method, path, body, name in downloads:
    code, payload, hdr = client.call(method, path, body, raw=True)
    ok = code == 200 and isinstance(payload, bytes) and len(payload) > 100
    check(ok, name, f"{code} len={len(payload) if isinstance(payload, bytes) else payload}")
    if path == "/api/excel/template/headcount" and ok:
        tpl_bytes = payload
if tpl_bytes:
    code, r, _ = client.upload("/api/excel/preview", "file", "headcount.xlsx", tpl_bytes)
    check(code == 200, "Excel 预览 /api/excel/preview", f"{code} {str(r)[:250]}")

# ---------- P7 顺延复制与复合唯一 ----------
phase("P7 顺延复制到新届与届内复合唯一")
code, m3, _ = client.call("POST", "/api/meets", {
    "edition": 3, "season": "秋季", "year": 2028, "location": "全链测试场",
    "active": True, "copyFromActive": True
})
meet3 = data_of((code, m3, {})) or {}
check(code == 200 and meet3.get("id") is not None, "新建第3届并顺延复制", f"{code} {str(m3)[:200]}")
MEET3_ID = meet3.get("id")
if MEET3_ID:
    c = sqlite3.connect(DB)
    try:
        for table in ["class_info", "athlete", "registration", "result", "arrangement", "event_schedule"]:
            try:
                cnt = c.execute(f"SELECT COUNT(*) FROM {table} WHERE meet_id=?", (MEET3_ID,)).fetchone()[0]
                src = c.execute(f"SELECT COUNT(*) FROM {table} WHERE meet_id=?", (MEET2_ID,)).fetchone()[0]
                check(cnt == src and cnt > 0, f"顺延复制 {table}: {cnt}/{src} 行", f"new={cnt} src={src}")
                bad = c.execute(f"SELECT COUNT(*) FROM {table} WHERE meet_id IS NULL").fetchone()[0]
                check(bad == 0, f"{table} 无 meet_id 为空行", f"bad={bad}")
            except sqlite3.Error as ex:
                check(False, f"检查 {table}", str(ex))
        idx = {r[0] for r in c.execute("SELECT name FROM sqlite_master WHERE type='index'")}
        for name in ["ux_athlete_meet_number", "ux_class_meet_name", "ux_registration_athlete_event_meet"]:
            check(name in idx, f"届内复合唯一 {name}", "missing")
        if athlete_ids:
            own = c.execute("SELECT COUNT(*) FROM registration WHERE meet_id=? AND athlete_id NOT IN (SELECT id FROM athlete WHERE meet_id=?)",
                            (MEET3_ID, MEET3_ID)).fetchone()[0]
            check(own == 0, "顺延后报名 athlete_id 已重映射到新届", f"leaked={own}")
    finally:
        c.close()

# ---------- P8 迁移信息与系统端点 ----------
phase("P8 数据库迁移信息 / 审计 / 通知")
code, r, _ = client.call("GET", "/api/db-migration/current")
check(code == 200, "当前数据库信息", f"{code} {str(r)[:200]}")
code, r, _ = client.call("GET", "/api/db-migration/targets")
d = data_of((code, r, {})) or []
check(code == 200 and len(rows_of(d)) >= 3, "迁移目标含 sqlite/mysql/postgres", f"{code} {str(r)[:200]}")
for path, name in [
    ("/api/system/health-detail", "系统详情"),
    ("/api/notifications/unread-count", "未读通知数"),
    ("/api/system/config", "系统配置"),
    ("/api/setup/status", "建站状态"),
]:
    code, r, _ = client.call("GET", path)
    check(code == 200, name, f"{code} {str(r)[:200]}")

print(f"\n===== HTTP 全链条汇总: PASS={PASS} FAIL={FAIL} =====", flush=True)
if FAILED_NAMES:
    print("失败项: " + "; ".join(FAILED_NAMES), flush=True)
sys.exit(1 if FAIL else 0)
