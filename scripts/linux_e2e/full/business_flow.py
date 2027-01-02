# -*- coding: utf-8 -*-
"""基础业务 CRUD、系统配置与届顺延复制（逐项真实读回核验）。"""
import json

from .helpers import data_of, total_of


def _create_read_delete(client, report, db, label, base, body, check_fn, update_body=None):
    c, r, _ = client.call("POST", base, body)
    d = data_of(r) or {}
    oid = d.get("id")
    report.check(c == 200 and oid is not None and check_fn(d),
                 f"[{db}] {label} 新增", f"{c} {json.dumps(r, ensure_ascii=False)[:300]}")
    if not oid:
        return False
    ok_upd = True
    if update_body:
        c2, r2, _ = client.call("PUT", f"{base}/{oid}", update_body)
        ok_upd = c2 == 200 and check_fn(data_of(r2) or {})
        report.check(ok_upd, f"[{db}] {label} 更新", f"{c2} {json.dumps(r2, ensure_ascii=False)[:250]}")
    c3, r3, _ = client.call("DELETE", f"{base}/{oid}")
    c4, r4, _ = client.call("GET", base)
    items = data_of(r4) if isinstance(data_of(r4), list) else ((data_of(r4) or {}).get("content") or [])
    report.check(c3 == 200 and not any(x.get("id") == oid for x in items),
                 f"[{db}] {label} 删除后读回确认", f"{c3}/{c4} remains={len(items)}")
    return True


def run_base_crud(client, report, db):
    _create_read_delete(
        client, report, db, "班级管理", "/api/classes",
        {"name": "高一9班", "grade": "高一年级", "code": "G1-09"},
        lambda d: str(d.get("name") or "").startswith("高一9班"),
        update_body={"name": "高一9班改"})
    _create_read_delete(
        client, report, db, "运动员管理", "/api/athletes",
        {"name": "测试运动员甲", "studentNo": "202699901", "gender": "男", "className": "高一1班", "grade": "高一年级"},
        lambda d: str(d.get("name") or "").startswith("测试运动员") and d.get("studentNo") == "202699901",
        update_body={"name": "测试运动员乙", "studentNo": "202699901"})
    _create_read_delete(
        client, report, db, "比赛项目", "/api/events",
        {"code": "SMOKE60", "name": "冒烟60米", "eventType": "径赛", "isTrack": True,
         "maxPerHeat": 8, "concurrency": 8, "defaultVenueCode": "TRACK", "gender": "男子组"},
        lambda d: d.get("code") == "SMOKE60" and int(d.get("maxPerHeat") or 0) == 8,
        update_body={"name": "冒烟60米(改)"})
    _create_read_delete(
        client, report, db, "场地管理", "/api/venues",
        {"code": "SMOKE_VENUE", "name": "冒烟场地", "type": "field", "parallelMax": 3, "capacity": 6, "enabled": True},
        lambda d: d.get("code") == "SMOKE_VENUE" and int(d.get("parallelMax") or 0) == 3,
        update_body={"name": "冒烟场地(改)"})
    _create_read_delete(
        client, report, db, "自定义项目", "/api/custom-project",
        {"code": "SMOKE_CUSTOM", "name": "冒烟展示项目", "type": "PARADE", "countInTotal": False},
        lambda d: d.get("name") == "冒烟展示项目")
    # 最终真实基数不变
    for path, want in [("/api/classes?page=1&size=1", 24),
                       ("/api/athletes?page=1&size=1", 960),
                       ("/api/events", 19), ("/api/venues", 4)]:
        c, r, _ = client.call("GET", path)
        got = total_of(r)
        report.check(c == 200 and got == want, f"[{db}] CRUD 后基数保持 {path.split('?')[0]}={want}",
                     f"{c} got={got}")


def run_system_config(client, report, db):
    # 基本设置与日程配置：写入后读回真实值
    c, r, _ = client.call("PUT", "/api/system/config/basic", {
        "siteName": "Linux 全功能冒烟", "siteDescription": "真实数据校验"})
    c2, r2, _ = client.call("GET", "/api/system/config")
    cfg = data_of(r2) or {}
    report.check(c == 200 and c2 == 200 and cfg.get("siteName") == "Linux 全功能冒烟",
                 f"[{db}] 基本设置写入并读回", f"{c}/{c2} {json.dumps(cfg, ensure_ascii=False)[:250]}")

    c, r, _ = client.call("GET", "/api/system/meet-schedule")
    sched = data_of(r) or {}
    c2, r2, _ = client.call("PUT", "/api/system/meet-schedule", sched)
    c3, r3, _ = client.call("GET", "/api/system/meet-schedule")
    after = data_of(r3) or {}
    report.check(c == 200 and c2 == 200 and c3 == 200
                 and after.get("meetName") == sched.get("meetName")
                 and after.get("startDate") == sched.get("startDate")
                 and after.get("days") == sched.get("days")
                 and len(after.get("dayConfigs") or []) == int(sched.get("days") or 0),
                 f"[{db}] 运动会日程配置读改写一致", f"{c}/{c2}/{c3} {json.dumps(after, ensure_ascii=False)[:200]}")

    for path in ("/api/system/scoring-rule", "/api/system/arrange-rule", "/api/system/number-rule",
                 "/api/system/grade-order", "/api/system/grades", "/api/system/order-presets",
                 "/api/system/template-presets", "/api/system/app-config"):
        c, r, _ = client.call("GET", path)
        report.check(c == 200 and data_of(r) is not None,
                     f"[{db}] 系统配置 {path} 真实值", f"{c} {json.dumps(data_of(r), ensure_ascii=False)[:200]}")

    # 年级新增与删除
    c, r, _ = client.call("POST", "/api/system/grades", {"name": "冒烟年级"})
    g = data_of(r) or {}
    gid = g.get("id")
    c2, r2, _ = client.call("GET", "/api/system/grades")
    grades = data_of(r2) or []
    report.check(c == 200 and gid and any(x.get("id") == gid for x in grades),
                 f"[{db}] 年级新增并读回", f"{c}/{c2} {str(grades)[:200]}")
    if gid:
        c3, _, _ = client.call("DELETE", f"/api/system/grades/{gid}")
        c4, r4, _ = client.call("GET", "/api/system/grades")
        report.check(c3 == 200 and not any(x.get("id") == gid for x in (data_of(r4) or [])),
                     f"[{db}] 年级删除并读回", f"{c3}/{c4}")

    # 顺序预设保存→应用→软删→恢复
    c, r, _ = client.call("POST", "/api/system/order-presets", {
        "name": "冒烟顺序预设", "note": "真实功能校验", "snapshot": ["M100", "W100"]})
    p = data_of(r) or {}
    pid = p.get("id")
    c2, r2, _ = client.call("GET", "/api/system/order-presets")
    presets = data_of(r2) or []
    report.check(c == 200 and pid and any(x.get("id") == pid for x in presets),
                 f"[{db}] 顺序预设保存并读回", f"{c}/{c2} {json.dumps(presets, ensure_ascii=False)[:250]}")
    if pid:
        c3, _, _ = client.call("POST", f"/api/system/order-presets/{pid}/apply", {})
        c4, _, _ = client.call("DELETE", f"/api/system/order-presets/{pid}")
        c5, _, _ = client.call("POST", f"/api/system/order-presets/{pid}/restore", {})
        report.check(c3 == 200 and c4 == 200 and c5 == 200,
                     f"[{db}] 顺序预设应用/软删/恢复", f"{c3}/{c4}/{c5}")


def run_clone_meet(client, report, db):
    """顺延复制：真实复制班级、运动员、报名、成绩到新届并校验行数。"""
    c, r, _ = client.call("GET", "/api/meets/active")
    src = data_of(r) or {}
    c, r, _ = client.call("POST", "/api/meets", {
        "edition": 2, "season": "春季", "year": 2028, "location": "Linux 全功能冒烟",
        "active": True, "copyFromActive": True})
    new_meet = data_of(r) or {}
    nid = new_meet.get("id")
    report.check(c == 200 and nid and nid != src.get("id"),
                 f"[{db}] 新建第2届并顺延复制", f"{c} {json.dumps(r, ensure_ascii=False)[:300]}")
    if not nid:
        return
    for path, want in [("/api/classes?page=1&size=1", 24),
                       ("/api/athletes?page=1&size=1", 960),
                       ("/api/registrations?page=1&size=1", 648),
                       ("/api/events", 19)]:
        c2, r2, _ = client.call("GET", path)
        got = total_of(r2)
        report.check(c2 == 200 and got == want,
                     f"[{db}] 新届顺延复制 {path.split('?')[0]}={want}", f"{c2} got={got}")
    # 切回原届并确认 active 真实切换
    c, _, _ = client.call("POST", f"/api/meets/{src['id']}/activate", {})
    c2, r2, _ = client.call("GET", "/api/meets/active")
    report.check(c == 200 and (data_of(r2) or {}).get("id") == src.get("id"),
                 f"[{db}] 切回原届生效", f"{c}/{c2} {json.dumps(data_of(r2), ensure_ascii=False)[:200]}")
