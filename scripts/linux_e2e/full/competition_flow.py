# -*- coding: utf-8 -*-
"""预赛晋级/预留空位/规则脚本/冲突取消通知/球类赛制/Excel 解析全链路。"""
import json

from .helpers import data_of, expect_office, total_of


def run_excel_tools(client, report, db, eid):
    content = open(r"C:/Users/QBZ95/Desktop/sports-linux-e2e/seed_real.xlsx", "rb").read()
    form = {"files": ("seed_real.xlsx", content,
                      "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet")}
    c, r, _ = client.call("POST", "/api/excel/multi/preview", form, timeout=300)
    d = data_of(r) or {}
    files = d.get("files") or []
    sheets = [s for f in files for s in (f.get("sheets") or [])]
    report.check(c == 200 and len(sheets) == 6 and all(s.get("type") for s in sheets),
                 f"[{db}] 多表探测 6 张表识别类型", f"{c} {json.dumps(sheets[:2], ensure_ascii=False)[:250]}")
    c2, r2, _ = client.call("POST", "/api/excel/multi/sheet-data?fileIndex=0&sheetIndex=0&page=1&pageSize=10", form, timeout=300)
    grid = data_of(r2) or {}
    report.check(c2 == 200 and (grid.get("rows") or grid.get("content") or grid.get("data")),
                 f"[{db}] 多表网格数据逐格预览", f"{c2} {json.dumps(grid, ensure_ascii=False)[:250]}")
    reparse_form = {"files": ("seed_real.xlsx", content,
                              "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet"),
                    "hasHeader": "true",
                    "sheets": json.dumps([{"file": "seed_real.xlsx", "sheet": "班级",
                                           "type": "grade", "include": True}], ensure_ascii=False)}
    c3, r3, _ = client.call("POST", "/api/excel/multi/reparse", reparse_form, timeout=180)
    d3 = data_of(r3) or {}
    sheets3 = [s for f in (d3.get("files") or []) for s in (f.get("sheets") or [])]
    report.check(c3 == 200 and len(sheets3) == 6 and any(s.get("advice") for s in sheets3),
                 f"[{db}] 多表重新解析（不落库，含列映射建议）", f"{c3} sheets={len(sheets3)} {str(r3)[:220]}")
    c4, blob, _ = client.call("GET", "/api/excel/template/multiworkbook", raw=True)
    report.check(c4 == 200 and isinstance(blob, bytes) and blob[:2] == b"PK",
                 f"[{db}] 多表模板下载", f"{c4} bytes={len(blob) if isinstance(blob, bytes) else 0}")
    c5, r5, _ = client.call("GET", f"/api/arrange/events/{eid}")
    arr5 = data_of(r5) or {}
    aid5 = next((l.get("athleteId") for rd in (arr5.get("rounds") or [])
                 for h in (rd.get("heats") or []) for l in (h.get("lanes") or []) if l.get("athleteId")), None)
    c6, r6, _ = client.call("GET", f"/api/athletes/{aid5}") if aid5 else (0, {}, None)
    arr_name = (data_of(r6) or {}).get("name")
    expect_office(client, report, db, "单项编排表导出", f"/api/excel/export/arrangement?eventId={eid}",
                  [arr_name, "高三"])


def run_rule_scripts_and_reservations(client, report, db, eid):
    c, r, _ = client.call("GET", "/api/arrange/rule-scripts")
    scripts = data_of(r)
    report.check(c == 200 and scripts is not None, f"[{db}] 自定义规则脚本读取", f"{c} {str(scripts)[:200]}")
    script = {"id": "smoke_rule", "name": "冒烟伪代码规则", "engine": "builtin",
              "enabled": True, "source": "when lane <= 2 then soft += 30"}
    c2, r2, _ = client.call("POST", "/api/arrange/rule-scripts/test",
                            {"script": script, "context": {"lane": 1, "heat": 1}})
    r2d = data_of(r2) or {}
    report.check(c2 == 200 and r2d.get("ok") is True and r2d.get("soft") == 30,
                 f"[{db}] 规则脚本试运行（内置伪代码命中加分）",
                 f"{c2} {json.dumps(r2d, ensure_ascii=False)[:200]}")

    c3, r3, _ = client.call("POST", f"/api/arrange/events/{eid}/reservations", {
        "grade": "高一年级", "gender": "男", "round": "final",
        "heat": 1, "lane": 9, "scheduledTime": "2027-02-01T08:00:00", "note": "冒烟预留空位"})
    res = data_of(r3) or {}
    rid = res.get("id")
    c4, r4, _ = client.call("GET", f"/api/arrange/events/{eid}/reservations")
    rows = data_of(r4) or []
    report.check(c3 == 200 and rid and any(x.get("id") == rid for x in rows),
                 f"[{db}] 预留模拟空位新增并读回", f"{c3}/{c4} {json.dumps(rows, ensure_ascii=False)[:250]}")
    if rid:
        c5, _, _ = client.call("DELETE", f"/api/arrange/reservations/{rid}")
        c6, r6, _ = client.call("GET", f"/api/arrange/events/{eid}/reservations")
        report.check(c5 == 200 and not any(x.get("id") == rid for x in (data_of(r6) or [])),
                     f"[{db}] 预留空位删除并读回", f"{c5}/{c6}")


def run_prelim_qualify(client, report, db, by_code):
    """真实预赛编排 → 预赛成绩 → 淘汰晋级 → 决赛重排。"""
    eid = (by_code.get("M200") or {}).get("id")
    if not eid:
        report.check(False, f"[{db}] 预赛晋级（无 M200 项目）")
        return
    grade, gender = "高一年级", "M"
    c, r, _ = client.call("POST", f"/api/arrange/events/{eid}/preliminary",
                          {"grade": grade, "gender": gender})
    prelim = data_of(r) or {}
    lanes = [l for h in (prelim.get("heats") or []) for l in (h.get("lanes") or []) if l.get("athleteId")]
    report.check(c == 200 and len(lanes) > 0 and prelim.get("skipped") is not True,
                 f"[{db}] 预赛编排生成真实道次 {len(lanes)} 人", f"{c} {json.dumps(prelim, ensure_ascii=False)[:250]}")
    if not lanes:
        return
    items = [{"athleteId": l["athleteId"], "time": f"{12.5 + i * 0.05:.2f}"}
             for i, l in enumerate(lanes[:12])]
    c3, r3, _ = client.call("POST", f"/api/arrange/events/{eid}/prelim-results",
                            {"grade": grade, "gender": gender, "items": items})
    saved = (data_of(r3) or {}).get("saved", 0)
    c4, r4, _ = client.call("POST", f"/api/arrange/events/{eid}/qualify",
                            {"grade": grade, "gender": gender, "advanceCount": 8})
    qd = data_of(r4) or {}
    from urllib.parse import quote
    c5, r5, _ = client.call("GET", f"/api/arrange/events/{eid}/qualifiers?grade={quote(grade)}&gender={quote(gender)}")
    qualifiers = data_of(r5)
    qn = len(qualifiers) if isinstance(qualifiers, list) else (qualifiers or {}).get("total", 0)
    report.check(c3 == 200 and saved >= 12 and c4 == 200 and c5 == 200 and qn == 8
                 and qd.get("quotaSource") is not None,
                 f"[{db}] 预赛成绩与晋级 8 人 saved={saved} quotaSource={qd.get('quotaSource')}",
                 f"{c3}/{c4}/{c5} {json.dumps(qd, ensure_ascii=False)[:250]} qualifiers={qn}")
    c6, _, _ = client.call("POST", "/api/arrange/finals/rebuild-all", {})
    c7, _, _ = client.call("POST", f"/api/arrange/events/{eid}/rearrange",
                           {"grade": grade, "gender": gender})
    report.check(c6 == 200 and c7 == 200,
                 f"[{db}] 全部决赛重排与再次排道", f"{c6}/{c7}")


def run_conflict_cancel_notify(client, report, db):
    """取真实兼项冲突，取消其中一条报名并核验通知落地与已读。"""
    c, r, _ = client.call("GET", "/api/notifications")
    before = len(data_of(r) or [])
    c0, r0, _ = client.call("GET", "/api/arrange/conflicts")
    lst = (data_of(r0) or {}).get("list") or []
    if not lst:
        # 复式算法已把 48 名兼项运动员全部错开 → 人为把同一真实兼项运动员的两个径赛项目
        # 排到同一天同一时段，构造真实可消解冲突，再走「取消报名 + 通知」流程。
        _, rc, _ = client.call("GET", "/api/arrange/co-occurrence")
        multi_ids = [a.get("athleteId") for a in ((data_of(rc) or {}).get("athletes") or [])]
        _, rr, _ = client.call("GET", "/api/registrations?page=1&size=1000")
        rows = (data_of(rr) or {}).get("content") or []
        by_athlete = {}
        for x in rows:
            by_athlete.setdefault(x.get("athleteId"), []).append(x)
        _, rs, _ = client.call("GET", "/api/schedule")
        sched = (data_of(rs) or {}).get("items") or []
        scheduled = {x.get("eventId") for x in sched}
        aid, pair, hit = None, [], []
        for candidate in multi_ids:
            evs = list(dict.fromkeys(e["eventId"] for e in (by_athlete.get(candidate) or [])
                                     if e.get("eventId") in scheduled))
            if len(evs) >= 2:
                pair = evs[:2]
                hit = [next(x for x in sched if x.get("eventId") == eid) for eid in pair]
                aid = candidate
                break
        if aid and len(hit) >= 2:
            for row in hit:
                row["day"] = 1
                row["startTime"] = "09:00"
                row["endTime"] = "09:40"
            cs, _, _ = client.call("POST", "/api/schedule/save", sched, timeout=180)
            c0, r0, _ = client.call("GET", "/api/arrange/conflicts")
            lst = (data_of(r0) or {}).get("list") or []
            report.check(cs == 200 and any(x.get("athleteId") == aid for x in lst),
                         f"[{db}] 真实兼项人工重叠触发冲突清单 athlete={aid}",
                         f"{cs} conflicts={len(lst)} athlete={aid} events={pair}")
    if not lst:
        report.check(False, f"[{db}] 冲突清单存在真实兼项冲突")
        return
    item = lst[0]
    aid = item.get("athleteId")
    eid = (item.get("eventA") or {}).get("id")
    # 给冲突运动员所在班级绑定真实班主任账号，确保退报名同时产生定向站内信
    _, rr2, _ = client.call("GET", "/api/registrations?page=1&size=1000")
    target_class = next((x.get("classId") for x in ((data_of(rr2) or {}).get("content") or [])
                         if x.get("athleteId") == aid), None)
    client.call("POST", "/api/system/users", {
        "username": "smoke_headteacher", "password": "teacher123",
        "realName": "冒烟班主任", "role": "TEACHER"})
    if target_class:
        client.call("PUT", f"/api/classes/{target_class}/bind-teacher",
                    {"username": "smoke_headteacher"})
    c1, r1, _ = client.call("GET", "/api/registrations?status=approved&page=1&size=1")
    before_reg = total_of(r1)
    c2, r2, _ = client.call("POST", "/api/arrange/conflicts/cancel", {
        "items": [{"athleteId": aid, "eventId": eid}], "notifyTeacher": True})
    cancel_data = data_of(r2) or {}
    c3, r3, _ = client.call("GET", "/api/registrations?status=approved&page=1&size=1")
    after_reg = total_of(r3)
    c4, r4, _ = client.call("GET", "/api/notifications")
    after = data_of(r4) or []
    # 通知定向发送给该运动员班主任账号，用班主任会话核验真实送达
    from remote import Client
    from .helpers import login as do_login
    tc = Client()
    ok_teacher, _ = do_login(tc, report, db, "班主任 smoke_headteacher",
                             {"username": "smoke_headteacher", "password": "teacher123",
                              "entry": "MEMBER", "regionCode": "ROOT_REGION", "unitCode": "ROOT_UNIT"})
    c4t, r4t, _ = tc.call("GET", "/api/notifications") if ok_teacher else (0, {}, None)
    teacher_notifs = data_of(r4t) or []
    report.check(c2 == 200 and cancel_data.get("cancelled") == 1
                 and cancel_data.get("notifiedTeachers") == 1
                 and after_reg == before_reg - 1
                 and any("兼项冲突消解" in str(x.get("title") or "") for x in teacher_notifs),
                 f"[{db}] 冲突取消真实退报名 {before_reg}→{after_reg} 并定向通知班主任",
                 f"{c2} {json.dumps(r2, ensure_ascii=False)[:250]} teacher_notifs={len(teacher_notifs)}")
    if teacher_notifs:
        nid = teacher_notifs[0].get("id")
        c5, _, _ = tc.call("PUT", f"/api/notifications/{nid}/read", {})
        c6, r6, _ = tc.call("GET", "/api/notifications/unread-count")
        report.check(c5 == 200 and isinstance(data_of(r6), (int, dict)),
                     f"[{db}] 通知标记已读与未读数", f"{c5}/{c6} {json.dumps(data_of(r6), ensure_ascii=False)[:120]}")


def run_ball_tournament(client, report, db):
    teams = [f"高一{i}班" for i in range(1, 9)]
    c, r, _ = client.call("POST", "/api/ball/formats", {})
    fmts = data_of(r) or []
    report.check(c == 200 and len(fmts) >= 3,
                 f"[{db}] 球类赛制目录 {len(fmts)} 种", f"{c} {json.dumps(fmts, ensure_ascii=False)[:250]}")
    c2, r2, _ = client.call("POST", "/api/tournament/generate", {"teams": teams, "format": "round_robin"})
    d2 = data_of(r2) or {}
    s2 = json.dumps(d2, ensure_ascii=False)
    report.check(c2 == 200 and ("高一1班" in s2 and "高一8班" in s2)
                 and (d2.get("matches") or d2.get("rounds") or []),
                 f"[{db}] 循环赛赛制生成含真实 8 支班级队", f"{c2} {s2[:250]}")
    team_reqs = [{"name": t, "strength": 70 + i, "unit": t, "venuePref": "体育馆"}
                 for i, t in enumerate(teams)]
    c3, r3, _ = client.call("POST", "/api/ball/arrange", {"teams": team_reqs, "format": "auto"})
    d3 = data_of(r3) or {}
    s3 = json.dumps(d3, ensure_ascii=False)
    report.check(c3 == 200 and "高一1班" in s3 and (d3.get("matches") or d3.get("schedule") or []),
                 f"[{db}] 球类赛程编排含真实对阵", f"{c3} {s3[:250]}")
