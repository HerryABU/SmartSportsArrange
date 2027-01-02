# -*- coding: utf-8 -*-
"""裁判自动分配、行政保护、入场式评分、用户管理与号码簿全链路。"""
import json

from remote import Client
from .helpers import data_of, login


def run_referees(client, report, db, by_code):
    created = []
    for i, spec in [(1, "男子100米"), (2, "男子100米"), (3, "女子100米")]:
        c, r, _ = client.call("POST", "/api/system/referees", {
            "name": f"冒烟裁判{i}", "phone": f"1380000000{i}",
            "specialties": json.dumps([spec], ensure_ascii=False)})
        d = data_of(r) or {}
        report.check(c == 200 and d.get("id") and d.get("name") == f"冒烟裁判{i}",
                     f"[{db}] 创建裁判 {i}", f"{c} {json.dumps(r, ensure_ascii=False)[:250]}")
        if d.get("id"):
            created.append(d["id"])
    c, r, _ = client.call("GET", "/api/system/referees")
    refs = data_of(r) or []
    report.check(c == 200 and len([x for x in refs if str(x.get("name", "")).startswith("冒烟裁判")]) == 3,
                 f"[{db}] 裁判列表读回 3 人", f"{c} count={len(refs)}")

    eid = (by_code.get("M100") or {}).get("id")
    if eid and created:
        c, r, _ = client.call("PUT", f"/api/events/{eid}", {"refereesPerGroup": 2})
        c2, r2, _ = client.call("POST", f"/api/arrange/events/{eid}",
                                {"grade": "高一", "gender": "M", "lanes": 8, "round": "final"},
                                timeout=300)
        c3, r3, _ = client.call("GET", f"/api/arrange/events/{eid}/referees")
        rd = data_of(r3) or {}
        items = rd.get("items") or []
        two_each = all(len(x.get("referees") or []) == 2 for x in items if x.get("referees") is not None)
        c4, r4, _ = client.call("GET", "/api/arrange/referee-board")
        board = data_of(r4) or {}
        report.check(c == 200 and c2 == 200 and c3 == 200 and len(items) > 0
                     and rd.get("refereesPerGroup") == 2 and two_each
                     and board.get("totalAssignments", 0) >= len(items),
                     f"[{db}] 裁判按专长与组次自动分配 每组2人 items={len(items)}",
                     f"{c}/{c2}/{c3}/{c4} {json.dumps(rd, ensure_ascii=False)[:300]}")
        # 为裁判开通账号并验证本人执裁看板
        rid = created[0]
        c5, r5, _ = client.call("POST", f"/api/system/referees/{rid}/account", {"username": "smoke_ref1", "password": "ref123456"})
        d5 = data_of(r5) or {}
        rc = Client()
        ok_login, _ = login(rc, report, db, "裁判本人 smoke_ref1",
                            {"username": "smoke_ref1", "password": "ref123456",
                             "entry": "MEMBER", "regionCode": "ROOT_REGION", "unitCode": "ROOT_UNIT"})
        if ok_login:
            c6, r6, _ = rc.call("GET", "/api/referee/me")
            me = data_of(r6) or {}
            report.check(c5 == 200 and c6 == 200 and me.get("linked") is not False,
                         f"[{db}] 裁判账号与本人执裁看板", f"{c5}/{c6} {json.dumps(me, ensure_ascii=False)[:250]}")
    return created


def run_protections(client, report, db):
    body = {"targetType": "GLOBAL", "day": -1, "startTime": "12:00", "endTime": "13:30",
            "reason": "全功能冒烟-闭幕式彩排", "enabled": True}
    c, r, _ = client.call("POST", "/api/protections", body)
    d = data_of(r) or {}
    pid = d.get("id")
    c2, r2, _ = client.call("GET", "/api/protections")
    rows = data_of(r2) or []
    report.check(c == 200 and pid and any(x.get("id") == pid and x.get("reason") == body["reason"]
                                           for x in rows),
                 f"[{db}] 行政时间保护新增并读回", f"{c}/{c2} {json.dumps(r, ensure_ascii=False)[:250]}")
    if pid:
        c3, _, _ = client.call("DELETE", f"/api/protections/{pid}")
        c4, r4, _ = client.call("GET", "/api/protections")
        report.check(c3 == 200 and not any(x.get("id") == pid for x in (data_of(r4) or [])),
                     f"[{db}] 行政时间保护删除并读回", f"{c3}/{c4}")


def run_parade(client, report, db):
    c, r, _ = client.call("GET", "/api/classes?page=1&size=2")
    classes = (data_of(r) or {}).get("content") or []
    if not classes:
        report.check(False, f"[{db}] 入场式评分（无班级）")
        return
    items = [{"classId": x["id"], "score": 90 + i, "remark": "冒烟真实评分"}
             for i, x in enumerate(classes)]
    c, r, _ = client.call("POST", "/api/parade-score", items)
    c2, r2, _ = client.call("GET", "/api/parade-score")
    rows = data_of(r2) or []
    scores = [x.get("score") for x in rows]
    report.check(c == 200 and c2 == 200 and 90 in scores and 91 in scores,
                 f"[{db}] 入场式评分保存并读回 {scores}", f"{c}/{c2} {json.dumps(rows, ensure_ascii=False)[:250]}")
    # 合分排行含入场式评分
    c3, r3, _ = client.call("GET", "/api/ranking/scoreboard?includeParade=true")
    sb = data_of(r3) or {}
    report.check(c3 == 200 and sb.get("includeParade") is True and sb.get("totalClasses", 0) > 0,
                 f"[{db}] 合分排行含入场式评分", f"{c3} {json.dumps(sb, ensure_ascii=False)[:200]}")


def run_users(client, report, db):
    body = {"username": "smoke_teacher", "password": "Smoke@1234", "realName": "冒烟体育老师",
            "role": "TEACHER", "phone": "13900000001"}
    c, r, _ = client.call("POST", "/api/system/users", body)
    d = data_of(r) or {}
    uid = d.get("id")
    c2, r2, _ = client.call("GET", "/api/system/users")
    users = data_of(r2) if isinstance(data_of(r2), list) else ((data_of(r2) or {}).get("content") or [])
    report.check(c == 200 and uid and any(x.get("id") == uid and x.get("username") == "smoke_teacher"
                                           for x in users),
                 f"[{db}] 用户创建并读回", f"{c}/{c2} {json.dumps(r, ensure_ascii=False)[:250]}")
    if uid:
        tc = Client()
        ok, _ = login(tc, report, db, "新建教师 smoke_teacher",
                      {"username": "smoke_teacher", "password": "Smoke@1234",
                       "entry": "MEMBER", "regionCode": "ROOT_REGION", "unitCode": "ROOT_UNIT"})
        c3, r3, _ = client.call("PUT", f"/api/system/users/{uid}", {"realName": "冒烟体育老师(改)"})
        c4, r4, _ = client.call("GET", f"/api/system/users/{uid}")
        report.check(c3 == 200 and (data_of(r4) or {}).get("realName") == "冒烟体育老师(改)",
                     f"[{db}] 用户更新并读回", f"{c3}/{c4} {json.dumps(data_of(r4), ensure_ascii=False)[:250]}")
        c5, _, _ = client.call("PUT", f"/api/system/users/{uid}/reset-password", {})
        report.check(c5 == 200, f"[{db}] 重置用户密码", f"{c5}")
        c6, _, _ = client.call("DELETE", f"/api/system/users/{uid}")
        c7, r7, _ = client.call("GET", "/api/system/users")
        after = data_of(r7) if isinstance(data_of(r7), list) else ((data_of(r7) or {}).get("content") or [])
        report.check(c6 == 200 and not any(x.get("id") == uid for x in after),
                     f"[{db}] 用户删除并读回", f"{c6}/{c7}")


def run_number_rule(client, report, db):
    c, r, _ = client.call("GET", "/api/system/number-rule")
    rule = data_of(r) or {}
    c2, r2, _ = client.call("POST", "/api/system/number-rule/preview", {
        "template": rule.get("template") or "{grade}{class}{seq}",
        "grade": "高一年级", "className": "高一1班", "seq": 1, "auto_pad_zero": True})
    pv = data_of(r2)
    report.check(c == 200 and c2 == 200 and pv and (isinstance(pv, str) or pv.get("number") or pv.get("preview")),
                 f"[{db}] 号码簿规则预览", f"{c}/{c2} {json.dumps(pv, ensure_ascii=False)[:250]}")
    c3, r3, _ = client.call("POST", "/api/system/number-rule/generate", {})
    d3 = data_of(r3) or {}
    c4, r4, _ = client.call("GET", "/api/athletes?page=1&size=1")
    total = (data_of(r4) or {}).get("totalElements")
    report.check(c3 == 200 and total == 960,
                 f"[{db}] 号码簿生成后名单仍为 960 人", f"{c3}/{c4} generated={json.dumps(d3, ensure_ascii=False)[:200]} total={total}")
