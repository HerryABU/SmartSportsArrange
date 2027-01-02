# -*- coding: utf-8 -*-
"""编排算法深度判定：
① 两次完整复式编排，每次跑「独立算法审计」（不信任后端 verify，测试侧自行计算）；
② 无法消除的兼项先保留，按「同日组批间隔」分档模拟计价（交叉200/缓冲内150/30分钟内80/60分钟内30），
   权重高于道次「同批无同班人」的结构层班级分散代价；
③ 成绩模拟注入 → 预赛淘汰晋级 → 决赛编排 → 决赛成绩录入 → 排名导出 → 秩序册生成。
"""
import json
from urllib.parse import quote

from .helpers import data_of, expect_office

# 分档与 ScheduleConstraintProvider#sharedAthleteGapPenalty 逐位一致（单测 SharedAthleteGapPenaltyTest 钉住）
BUCKETS = [("区间交叉", 200, lambda g: g < 0),
           ("缓冲内<15分钟", 150, lambda g: 0 <= g < 15),
           ("<30分钟", 80, lambda g: 15 <= g < 30),
           ("<60分钟", 30, lambda g: 30 <= g < 60),
           ("≥60分钟", 0, lambda g: g >= 60)]


def _hm(t):
    h, m = (t or "00:00").split(":")
    return int(h) * 60 + int(m)


def independent_audit(client, report, db, label):
    """独立算法审计：项目全覆盖、时间自洽、场地 0 重叠（测试侧独立计算）。"""
    _, re_, _ = client.call("GET", "/api/events")
    events = {e["id"]: e for e in (data_of(re_) or [])}
    _, rs, _ = client.call("GET", "/api/schedule")
    items = (data_of(rs) or {}).get("items") or []
    bad_time = [x.get("eventCode") for x in items
                if not (x.get("startTime") and x.get("endTime")
                        and _hm(x["endTime"]) > _hm(x["startTime"]))]
    groups = {}
    for x in items:
        groups.setdefault((x.get("venue"), x.get("day")), []).append(x)
    venue_clash = []
    for key, rows in groups.items():
        rows.sort(key=lambda x: _hm(x["startTime"]))
        for a, b in zip(rows, rows[1:]):
            if _hm(b["startTime"]) < _hm(a["endTime"]):
                venue_clash.append((key[0], a.get("eventCode"), b.get("eventCode")))
    scheduled = {x.get("eventId") for x in items}
    # 覆盖口径：有报名的项目必须全部排入；无报名项目（接力/拔河等团队赛，种子未报）合法缺席
    _, rr, _ = client.call("GET", "/api/registrations?page=1&size=1000")
    signup_events = {x.get("eventId") for x in (data_of(rr) or {}).get("content") or []}
    missing = sorted(e["code"] for i, e in events.items()
                     if i in signup_events and i not in scheduled)
    absent = sorted(e["code"] for i, e in events.items()
                    if i not in signup_events and i not in scheduled)
    report.check(not bad_time and not venue_clash and not missing,
                 f"[{db}] {label} 独立审计：覆盖{len(scheduled)}项 场地0重叠 0报名缺席={absent}",
                 f"bad_time={bad_time[:3]} venue_clash={venue_clash[:3]} missing={missing}")
    return items, events


def gap_analysis(client, report, db, label):
    """无法消除兼项的间隔模拟：先保留，按同日组批间隔分档统计并断言同池致命冲突为 0。"""
    _, rr, _ = client.call("GET", "/api/registrations?page=1&size=1000")
    by_athlete = {}
    for x in (data_of(rr) or {}).get("content") or []:
        by_athlete.setdefault(x.get("athleteId"), []).append(x)
    _, rc, _ = client.call("GET", "/api/arrange/co-occurrence")
    multi = (data_of(rc) or {}).get("athletes") or []
    _, rs, _ = client.call("GET", "/api/schedule")
    items = (data_of(rs) or {}).get("items") or []
    stats = {name: 0 for name, _, _ in BUCKETS}
    cross_day = 0
    same_day_pairs = 0
    fatal_same_pool = []          # 同池同天间隔<15 —— 求解器必须消除（MEDIUM 层）
    worst = None                  # 最差（最小非负）间隔
    for a in multi:
        rows = by_athlete.get(a.get("athleteId")) or []
        evs = [(x.get("eventId"), x.get("eventType")) for x in rows]
        if len(evs) < 2:
            continue
        for i in range(len(evs)):
            for j in range(i + 1, len(evs)):
                ia, ta = evs[i]
                ib, tb = evs[j]
                for xa in (x for x in items if x.get("eventId") == ia
                           and str(x.get("grade") or "").startswith(str(a.get("grade") or ""))):
                    for xb in (x for x in items if x.get("eventId") == ib
                               and str(x.get("grade") or "").startswith(str(a.get("grade") or ""))):
                        if xa.get("day") != xb.get("day"):
                            cross_day += 1
                            continue
                        same_day_pairs += 1
                        sA, eA = _hm(xa["startTime"]), _hm(xa["endTime"])
                        sB, eB = _hm(xb["startTime"]), _hm(xb["endTime"])
                        gap = max(sA, sB) - min(eA, eB)
                        for bname, w, pred in BUCKETS:
                            if pred(gap):
                                if w > 0:
                                    stats[bname] += 1
                                break
                        if gap >= 0 and (worst is None or gap < worst):
                            worst = gap
                        if ta == tb and gap < 15:
                            fatal_same_pool.append((a.get("athleteId"), ia, ib, gap))
    report.check(len(multi) > 0 and not fatal_same_pool,
                 f"[{db}] {label} 兼项间隔模拟 {len(multi)}人 同日对={same_day_pairs} "
                 f"跨天={cross_day} 最差间隔={worst}分钟 同池致命=0",
                 f"分档统计(权重与代码一致: 交叉200>缓冲150>块断裂120>80>30)={stats} "
                 f"fatal={fatal_same_pool[:4]}")
    return {"multi": len(multi), "same_day": same_day_pairs, "cross_day": cross_day,
            "worst": worst, "buckets": stats}


def result_to_finals_loop(client, report, db, by_code):
    """成绩模拟注入 → 预赛淘汰晋级 → 决赛编排 → 决赛成绩 → 排名导出 → 秩序册。"""
    eid = (by_code.get("M400") or {}).get("id")
    name = (by_code.get("M400") or {}).get("name", "男子400米")
    if not eid:
        report.check(False, f"[{db}] 成绩注入决赛链路（无 M400 项目）")
        return
    grade, gender = "高一年级", "M"
    # ① 预赛编排 + 成绩模拟注入
    c, r, _ = client.call("POST", f"/api/arrange/events/{eid}/preliminary",
                          {"grade": grade, "gender": gender})
    prelim = data_of(r) or {}
    lanes = [l for h in (prelim.get("heats") or []) for l in (h.get("lanes") or []) if l.get("athleteId")]
    report.check(c == 200 and len(lanes) > 0 and prelim.get("skipped") is not True,
                 f"[{db}] M400 预赛编排 {len(lanes)} 人", f"{c} {json.dumps(prelim, ensure_ascii=False)[:250]}")
    if not lanes:
        return
    prelim_times = [f"{57.00 + i * 0.20:.2f}" for i in range(len(lanes))]
    c2, r2, _ = client.call("POST", f"/api/arrange/events/{eid}/prelim-results",
                            {"grade": grade, "gender": gender,
                             "items": [{"athleteId": l["athleteId"], "time": t}
                                       for l, t in zip(lanes, prelim_times)]})
    saved = (data_of(r2) or {}).get("saved", 0)
    # ② 淘汰晋级（决赛编排的输入）
    c3, r3, _ = client.call("POST", f"/api/arrange/events/{eid}/qualify",
                            {"grade": grade, "gender": gender, "advanceCount": 8})
    qd = data_of(r3) or {}
    c4, r4, _ = client.call("GET", f"/api/arrange/events/{eid}/qualifiers?grade={quote(grade)}&gender={quote(gender)}")
    quals = data_of(r4)
    qrows = quals if isinstance(quals, list) else (quals or {}).get("rows") or (quals or {}).get("list") or []
    report.check(c2 == 200 and saved >= 8 and c3 == 200 and c4 == 200 and len(qrows) == 8,
                 f"[{db}] M400 预赛成绩注入 {saved} 条 → 淘汰晋级 {len(qrows)} 人 quota={qd.get('quotaSource')}",
                 f"{c2}/{c3}/{c4} {json.dumps(qd, ensure_ascii=False)[:250]}")
    if len(qrows) != 8:
        return
    # ③ 决赛编排（全量决赛重排 + 单项重排重试）
    c5, _, _ = client.call("POST", "/api/arrange/finals/rebuild-all", {})
    c6, _, _ = client.call("POST", f"/api/arrange/events/{eid}/rearrange",
                           {"grade": grade, "gender": gender})
    _, rs2, _ = client.call("GET", f"/api/arrange/events/{eid}")
    arr = data_of(rs2) or {}
    final_lanes = [l for rd in (arr.get("rounds") or []) if rd.get("round") == "final"
                   for h in (rd.get("heats") or []) for l in (h.get("lanes") or []) if l.get("athleteId")]
    final_ids = {l.get("athleteId") for l in final_lanes}
    want_ids = {q.get("athleteId") for q in qrows}
    # 重排会保留/合并历史决赛组次，晋级名单必须全部出现在决赛道位中
    report.check(c5 == 200 and c6 == 200 and want_ids <= final_ids,
                 f"[{db}] M400 决赛编排 {len(final_ids)} 人含全部 8 名晋级者",
                 f"{c5}/{c6} 缺失={sorted(want_ids - final_ids)} final={sorted(final_ids)[:20]}")
    # ④ 决赛成绩录入（严格递增，冠军=最快）
    finals_order = [l["athleteId"] for l in final_lanes][:8]
    times = [f"{52.10 + i * 0.15:.2f}" for i in range(len(finals_order))]
    ok_enter = True
    for aid, t in zip(finals_order, times):
        ce, re2, _ = client.call("POST", "/api/results",
                                 {"eventId": eid, "athleteId": aid, "rawTime": t, "heat": 1})
        ok_enter = ok_enter and ce == 200
    # ⑤ 排名导出：冠军 = 最快成绩（决赛成绩严格快于预赛，不受预赛轮污染）
    c7, _, _ = client.call("POST", f"/api/results/events/{eid}/calculate-ranking", {})
    c8, r8, _ = client.call("GET", f"/api/results/events/{eid}/ranking")
    rk = data_of(r8)
    rank_rows = rk if isinstance(rk, list) else ((rk or {}).get("rows") or (rk or {}).get("list") or [])
    champ = rank_rows[0].get("athleteId") if rank_rows else None
    report.check(ok_enter and c7 == 200 and c8 == 200 and champ == finals_order[0],
                 f"[{db}] M400 决赛成绩→排名冠军={champ}（最快 {times[0]}）",
                 f"{c7}/{c8} rows={json.dumps(rank_rows, ensure_ascii=False)[:250]}")
    # ⑥ 秩序册生成：包含该项目与真实赛程文本
    expect_office(client, report, db, "秩序册 Excel（含 M400 真实文本）",
                  "/api/excel/export/order-book", [name, "400米"])


def run(client, report, db, by_code):
    """两次编排 + 独立审计 + 兼项间隔模拟 + 决赛全链路。"""
    # 第一次编排（orchestration.run 刚完成落库）
    independent_audit(client, report, db, "第一次编排")
    gap_analysis(client, report, db, "第一次编排")

    # 第二次完整复式编排：auto 会清空旧赛程重排
    c, resp, _ = client.call("POST", "/api/schedule/auto", {"mode": "optimize", "days": -1}, timeout=600)
    d = data_of(resp) or {}
    pf = d.get("algorithmPortfolio") or {}
    feas = pf.get("feasibility") or {}
    ver = d.get("verification") or {}
    report.check(c == 200 and feas.get("feasible") is True
                 and ver.get("hardOk") is True and ver.get("blockerCount") == 0
                 and (d.get("autoArrange") or {}).get("failed", 0) == 0,
                 f"[{db}] 第二次编排 feasible hardOk={ver.get('hardOk')} blocker={ver.get('blockerCount')}",
                 f"{c} feasibility={json.dumps(feas, ensure_ascii=False)[:200]} "
                 f"verification={json.dumps(ver, ensure_ascii=False)[:200]}")
    # 精修链重试：GA/LNS/MNSA/ALNS/FixOpt + 真冲突精修都在第二次编排真实跑过
    report.check(all(k in pf for k in ("ga", "lns", "mnsa", "alns", "fixopt", "realConflictRefine"))
                 and pf.get("winner") is not None,
                 f"[{db}] 第二次编排精修链重试生效 winner={pf.get('winner')}",
                 json.dumps({k: pf.get(k) for k in ("winner", "ga", "lns", "mnsa", "alns", "fixopt")},
                            ensure_ascii=False)[:400])
    independent_audit(client, report, db, "第二次编排")
    gap_analysis(client, report, db, "第二次编排")

    # 成绩模拟注入 → 淘汰赛决赛编排 → 成绩 → 排名 → 秩序册
    result_to_finals_loop(client, report, db, by_code)
