# -*- coding: utf-8 -*-
"""真实成绩录入、排名积分、统计报表、Office 导出物与秩序册全链路。"""
import json

from .helpers import data_of, expect, expect_office


def run(client, report, db, checked, by_code):
    eid, athletes = checked[0]  # M100 真实编排名单
    name = (by_code.get("M100") or {}).get("name", "男子100米")
    pick = athletes[:4]
    times = ["12.10", "12.35", "12.60", "12.90"]
    result_ids = []
    for aid, raw in zip(pick, times):
        c, r, _ = client.call("POST", "/api/results", {
            "eventId": eid, "athleteId": aid, "rawTime": raw, "heat": 1})
        d = data_of(r) or {}
        ok = c == 200 and d.get("id") and d.get("rawTime") == raw
        report.check(ok, f"[{db}] 真实录入成绩 athlete={aid} rawTime={raw}",
                     f"{c} {json.dumps(r, ensure_ascii=False)[:250]}")
        if ok:
            result_ids.append((d["id"], aid, raw))

    c, r, _ = client.call("GET", f"/api/results?eventId={eid}")
    rows = data_of(r) or []
    report.check(c == 200 and len(rows) == len(result_ids)
                 and {x.get("athleteId") for x in rows} == {a for _, a, _ in result_ids},
                 f"[{db}] 成绩列表真实落库 {len(rows)}/{len(result_ids)}", f"{c} {str(rows)[:250]}")

    # 计算排名并验证名次顺序与第一名
    c, r, _ = client.call("POST", f"/api/results/events/{eid}/calculate-ranking", {})
    c2, r2, _ = client.call("GET", f"/api/results/events/{eid}/ranking")
    rk = data_of(r2)
    rank_rows = rk if isinstance(rk, list) else ((rk or {}).get("rows") or (rk or {}).get("list") or [])
    first_id = (rank_rows[0].get("athleteId") if rank_rows else None)
    report.check(c == 200 and c2 == 200 and len(rank_rows) == len(result_ids)
                 and first_id == pick[0],
                 f"[{db}] 排名计算第一名=最快成绩运动员 {first_id}",
                 f"{c}/{c2} rows={json.dumps(rank_rows, ensure_ascii=False)[:300]}")

    # 修改成绩后重算，验证排名真实变化
    if result_ids:
        last_id, last_aid, _ = result_ids[-1]
        c, r, _ = client.call("PUT", f"/api/results/{last_id}", {"rawTime": "11.90"})
        c2, _, _ = client.call("POST", f"/api/results/events/{eid}/calculate-ranking", {})
        c3, r3, _ = client.call("GET", f"/api/results/events/{eid}/ranking")
        rk3 = data_of(r3)
        rows3 = rk3 if isinstance(rk3, list) else ((rk3 or {}).get("rows") or (rk3 or {}).get("list") or [])
        report.check(c == 200 and c2 == 200 and c3 == 200 and rows3
                     and rows3[0].get("athleteId") == last_aid,
                     f"[{db}] 修改成绩后排名重算第一名切换为 {last_aid}",
                     f"{c}/{c2}/{c3} top={json.dumps(rows3[:1], ensure_ascii=False)[:200]}")

    # 团体总分与合分排行：真实积分落库
    c, r, _ = client.call("GET", "/api/ranking/team-score")
    ts = data_of(r) or {}
    recs = ts.get("records") or []
    report.check(c == 200 and len(recs) > 0
                 and any(float(x.get("totalPoints") or 0) > 0 and int(x.get("goldCount") or 0) > 0
                         for x in recs),
                 f"[{db}] 团体总分含真实金牌与积分 classes={len(recs)}",
                 f"{c} {json.dumps(recs[:2], ensure_ascii=False)[:300]}")
    c, r, _ = client.call("GET", "/api/ranking/scoreboard")
    sb = data_of(r) or {}
    report.check(c == 200 and sb.get("totalClasses", 0) > 0 and len(sb.get("rows") or []) > 0,
                 f"[{db}] 合分排行含真实班级 rows={len(sb.get('rows') or [])}",
                 f"{c} {json.dumps(sb, ensure_ascii=False)[:250]}")
    c, r, _ = client.call("GET", "/api/ranking/individual-score?page=1&size=10")
    ind = data_of(r) or {}
    ind_rows = ind.get("records") or (ind if isinstance(ind, list) else [])
    report.check(c == 200 and len(ind_rows) > 0
                 and any(float(x.get("totalScore") or 0) > 0 for x in ind_rows),
                 f"[{db}] 个人积分榜含真实积分 {len(ind_rows)} 人",
                 f"{c} {json.dumps(ind_rows[:2], ensure_ascii=False)[:300]}")
    from urllib.parse import quote
    c, r, _ = client.call("GET", f"/api/athletes/{pick[0]}")
    athlete_row = data_of(r) or {}
    ci = athlete_row.get("classInfo") or {}
    real_class = ci.get("name") if isinstance(ci, dict) else athlete_row.get("className")
    real_name = athlete_row.get("name") or ""
    if not real_class:
        _, rr, _ = client.call("GET", f"/api/registrations?eventId={eid}&size=1000")
        real_class = next((x.get("className") for x in ((data_of(rr) or {}).get("content") or [])
                           if x.get("athleteId") == pick[0]), None)
    real_class = real_class or "高三4班"
    c, r, _ = client.call("GET", "/api/ranking/team-score/breakdown?className=" + quote(real_class))
    bd = data_of(r) or []
    report.check(c == 200 and isinstance(bd, list) and len(bd) > 0
                 and any(x.get("eventName") == name and float(x.get("points") or 0) > 0 for x in bd),
                 f"[{db}] 班级分项明细 {real_class} 含 {name} 真实积分",
                 f"{c} {json.dumps(bd, ensure_ascii=False)[:250]}")
    c, r, _ = client.call("GET", f"/api/ranking/events/{eid}")
    report.check(c == 200 and len(data_of(r) or []) >= 1,
                 f"[{db}] 单项目排名查询", f"{c} {str(data_of(r))[:200]}")

    # 统计报表真实口径
    c, r, _ = client.call("GET", "/api/statistics/registration-progress")
    prog = data_of(r) or []
    report.check(c == 200 and len(prog) == 3
                 and all(int(x.get("registered", 0)) == 200 and int(x.get("rosterTotal", 0)) == 320
                         for x in prog),
                 f"[{db}] 报名进度 3 年级×200 参赛/320 名单", f"{c} {json.dumps(prog, ensure_ascii=False)[:300]}")
    for path, key in [("/api/statistics/todo", None), ("/api/statistics/today-schedule", None),
                      ("/api/statistics/registration", None), ("/api/statistics/score", None)]:
        c, r, _ = client.call("GET", path)
        report.check(c == 200 and data_of(r) is not None and json.dumps(data_of(r), ensure_ascii=False) != "null",
                     f"[{db}] {path} 返回真实统计", f"{c} {json.dumps(data_of(r), ensure_ascii=False)[:200]}")

    code_m100 = (by_code.get("M100") or {}).get("code") or "M100"

    c, r, _ = client.call("POST", "/api/statistics/order-book", {})
    ob = data_of(r) or {}
    evs = [e for rows in (ob.get("events") or {}).values() for e in rows]
    report.check(c == 200 and ob.get("title") == "运动会秩序册"
                 and len(evs) == 19 and any(e.get("name") == name for e in evs)
                 and len(ob.get("classes") or []) == 24,
                 f"[{db}] /api/statistics/order-book 含 19 项目/24 班级真实结构",
                 f"{c} events={len(evs)} classes={len(ob.get('classes') or [])}")
    c, r, _ = client.call("POST", "/api/statistics/result-book", {})
    rb = data_of(r) or {}
    rb_rows = rb.get("eventResults") or []
    report.check(c == 200 and rb.get("title") == "运动会成绩册"
                 and any(x.get("eventName") == name and any(rr.get("athleteName") == real_name
                         for rr in (x.get("rankings") or [])) for x in rb_rows),
                 f"[{db}] /api/statistics/result-book 含 {name} 真实排名",
                 f"{c} {json.dumps(rb_rows[:1], ensure_ascii=False)[:260]}")

    # 真实姓名/项目名核验导出物内容（不是只看字节数）
    expect_office(client, report, db, "秩序册 Excel", "/api/excel/export/order-book",
                  [name, "高一1班"])
    expect_office(client, report, db, "秩序册 Word(.docx)", "/api/excel/export/order-book-docx",
                  [name, "高一"])
    expect_office(client, report, db, "成绩册 Excel", "/api/excel/export/result-book",
                  [name, real_name])
    expect_office(client, report, db, "单项目成绩导出", f"/api/results/events/{eid}/export",
                  [real_name, real_class])
    expect_office(client, report, db, "全量成绩导出", "/api/results/export-all",
                  [code_m100, real_name])
    expect_office(client, report, db, "按项目分 Sheet 成绩导出", "/api/results/export-all-by-project",
                  [code_m100, real_name])
    expect_office(client, report, db, "报名表导出", "/api/registrations/export", ["高一1班", name])
    expect_office(client, report, db, "单项道次表导出", f"/api/arrange/events/{eid}/export",
                  [real_name, "高三"])

    # 秩序册设计器：默认目录 + 新增目录/细则 + 预览与 Word 下载
    c, r, _ = client.call("POST", "/api/order-book/sections/ensure-default", {})
    c2, r2, _ = client.call("GET", "/api/order-book/sections")
    secs = data_of(r2) or []
    report.check(c == 200 and c2 == 200 and len(secs) >= 5,
                 f"[{db}] 秩序册默认目录 {len(secs)} 项", f"{c}/{c2} {json.dumps(secs, ensure_ascii=False)[:250]}")
    if secs:
        sid = secs[0].get("id")
        c, r, _ = client.call("POST", "/api/order-book/entries", {
            "sectionId": sid, "title": "全功能冒烟真实细则", "kind": "TEXT",
            "contentType": "text", "content": "包含真实项目：" + name})
        entry = data_of(r) or {}
        c2, r2, _ = client.call("GET", f"/api/order-book/entries?sectionId={sid}")
        entries = data_of(r2) or []
        report.check(c == 200 and entry.get("id") and any(x.get("id") == entry.get("id") for x in entries),
                     f"[{db}] 秩序册细则新增并读回", f"{c}/{c2} {json.dumps(entries, ensure_ascii=False)[:250]}")
    c, r, _ = client.call("GET", "/api/order-book/layout")
    report.check(c == 200 and isinstance(data_of(r), (list, dict)) and json.dumps(data_of(r), ensure_ascii=False) != "null",
                 f"[{db}] 秩序册结构树", f"{c} {str(data_of(r))[:200]}")
    c, r, _ = client.call("GET", "/api/order-book/preview", raw=True)
    prev = r.decode("utf-8", "replace") if isinstance(r, bytes) else ""
    report.check(c == 200 and name in prev and "<html" in prev.lower(),
                 f"[{db}] 秩序册 Word 在线预览含真实项目名", f"{c} len={len(prev)}")
    expect_office(client, report, db, "秩序册预览 Word 下载", "/api/order-book/preview/docx", [name])

    # 数据一致性校验：编排 + 成绩录入后无孤儿/缺届
    c, r, _ = client.call("GET", "/api/validate/report")
    vr = (data_of(r) or {}).get("summary") or {}
    report.check(c == 200 and vr.get("registrationApproved") == 648
                 and vr.get("resultAthleteCount", 0) >= 4,
                 f"[{db}] 数据一致性校验 648 报名 + 真实成绩",
                 f"{c} {json.dumps(vr, ensure_ascii=False)[:300]}")
