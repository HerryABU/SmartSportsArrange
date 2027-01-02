# -*- coding: utf-8 -*-
"""运动会编排全链路（复式算法模式 optimize：Timefold+GA+LNS+MNSA+ALNS+FixOpt）。"""
import json

from .helpers import data_of, expect, expect_office


def run(client, report, db):
    # 1. 规划层预演：真实可解性报告（不落库）
    c, resp, _ = client.call("POST", "/api/schedule/plan", {"mode": "optimize", "days": -1}, timeout=300)
    plan = data_of(resp) or {}
    report.check(c == 200 and plan.get("feasible") is True
                 and plan.get("unplaced") == 0 and not plan.get("violations")
                 and plan.get("nUnits", 0) > 0
                 and isinstance(plan.get("costBreakdown"), dict),
                 f"[{db}] 复式算法规划预演 feasible/unplaced=0/nUnits={plan.get('nUnits')}",
                 f"{c} {json.dumps(plan, ensure_ascii=False)[:400]}")

    # 2. 复式算法一键编排：真实跑完 GA+LNS+MNSA+ALNS+FixOpt 并自检通过
    c, resp, _ = client.call("POST", "/api/schedule/auto", {"mode": "optimize", "days": -1}, timeout=600)
    auto = data_of(resp) or {}
    pf = auto.get("algorithmPortfolio") or {}
    feas = pf.get("feasibility") or {}
    ver = auto.get("verification") or {}
    items = auto.get("items") or []
    avoid = auto.get("conflictAvoidance") or {}
    auto_arr = auto.get("autoArrange") or {}
    # residualConflicts 是规则求解器单元级软缓冲冲突计数（间隔不足），days=-1 密集编排下允许存在；
    # 硬约束以独立自检 verification（hardOk/blockerCount）与冲突清单 blocker 为准。
    # 硬口径：hardOk + 0 blocker；warningCount 是非阻塞告警（如径田紧邻可顺延对），
    # 属「无法消除的兼项先保留」语义，允许非零但必须在标签中可见。
    hard_only = ver.get("hardOk") is True and ver.get("blockerCount") == 0
    report.check(c == 200 and auto.get("mode") == "optimize"
                 and feas.get("feasible") is True
                 and len(items) > 0 and hard_only
                 and auto_arr.get("failed", 0) == 0,
                 f"[{db}] 复式算法编排可行 items={len(items)} feasible={feas.get('feasible')} "
                 f"hardOk={ver.get('hardOk')} blocker=0 warnings={ver.get('warningCount')} "
                 f"softResidual={avoid.get('residualConflicts')} autoWarnings={len(auto.get('warnings') or [])}",
                 f"{c} mode={auto.get('mode')} feasibility={json.dumps(feas, ensure_ascii=False)[:200]} "
                 f"verification={json.dumps(ver, ensure_ascii=False)[:200]}")
    chain = {k: pf.get(k) for k in ("winner", "ga", "lns", "mnsa", "alns", "fixopt", "realConflictRefine")}
    report.check(all(k in pf for k in ("ga", "lns", "mnsa", "alns", "fixopt", "winningStrategy"))
                 and pf.get("winner") is not None,
                 f"[{db}] 精修链生效 GA/LNS/MNSA/ALNS/FixOpt winner={pf.get('winner')}",
                 json.dumps(chain, ensure_ascii=False)[:400])
    # 赛程条目真实时间自洽与场地归属
    bad = [x for x in items if not (x.get("eventId") and x.get("startTime")
                                    and x.get("endTime") and x.get("startTime") < x.get("endTime")
                                    and x.get("venue"))]
    report.check(not bad, f"[{db}] 赛程条目时间自洽与场地归属 {len(items)} 条",
                 f"bad={bad[:2]}")

    # 3. 赛程自检（内置裁判）与冲突清单
    c, resp, _ = client.call("GET", "/api/schedule/verify", timeout=180)
    v = data_of(resp) or {}
    report.check(c == 200 and v.get("hardOk") is True
                 and v.get("blockerCount") == 0 and not v.get("violations"),
                 f"[{db}] 赛程硬约束 0 冲突", f"{c} {json.dumps(v, ensure_ascii=False)[:400]}")

    c, resp, _ = client.call("GET", "/api/arrange/conflicts")
    cf = data_of(resp) or {}
    cs = cf.get("summary") or {}
    report.check(c == 200 and cs.get("blocker") == 0 and cs.get("total", 0) >= 0
                 and isinstance(cf.get("list"), list),
                 f"[{db}] 兼项冲突检测 real blocker=0 total={cs.get('total')}",
                 f"{c} {json.dumps(cs, ensure_ascii=False)[:300]}")

    # 4. 兼项统计：真实 48 名兼项运动员明细、每人恰好 2 项
    c, resp, _ = client.call("GET", "/api/arrange/co-occurrence")
    co = data_of(resp) or {}
    athletes = co.get("athletes") or []
    bad_multi = [a for a in athletes if a.get("eventCount") != 2]
    report.check(c == 200 and co.get("athleteCount") == 600
                 and co.get("multiEventAthletes") == 48
                 and len(athletes) == 48 and not bad_multi
                 and all(a.get("name") and a.get("grade") and a.get("eventNames") for a in athletes),
                 f"[{db}] 兼项运动员真实明细 48 人×2 项",
                 f"{c} count={len(athletes)} bad={bad_multi[:2]}")

    c, resp, _ = client.call("GET", "/api/arrange/multi-event")
    me = data_of(resp) or {}
    me_athletes = me.get("athletes") or []
    report.check(c == 200 and me.get("multiEventAthletes") == 48
                 and len(me_athletes) == 48
                 and all(a.get("className") for a in me_athletes),
                 f"[{db}] 一人多项清单含真实班级 48 人",
                 f"{c} multi={me.get('multiEventAthletes')} withClass={sum(1 for a in me_athletes if a.get('className'))}")

    # 5. 分组款型目录与单项自检（真实 checkedHeats、道次名单）
    c, resp, _ = client.call("GET", "/api/arrange/styles")
    styles = data_of(resp)
    codes = {s.get("id") for s in styles} if isinstance(styles, list) else set()
    report.check(c == 200 and {"class", "snake", "snakeSeed", "ai", "plan"}.issubset(codes),
                 f"[{db}] 分组款型目录", f"{c} {codes}")

    c, resp, _ = client.call("GET", "/api/events")
    events = data_of(resp) or []
    by_code = {e.get("code"): e for e in events}
    checked = []
    for code in ("M100", "W100", "M_LJ"):
        eid = (by_code.get(code) or {}).get("id")
        if not eid:
            continue
        c1, r1, _ = client.call("GET", f"/api/arrange/events/{eid}")
        arr = data_of(r1) or {}
        heats = [h for rd in (arr.get("rounds") or []) for h in (rd.get("heats") or [])]
        athletes_in_arr = [l.get("athleteId") for h in heats for l in (h.get("lanes") or [])]
        c2, r2, _ = client.call("GET", f"/api/arrange/events/{eid}/verify")
        vf = data_of(r2) or {}
        ok = (c1 == 200 and c2 == 200 and vf.get("valid") is True
              and vf.get("violationCount") == 0 and vf.get("checkedHeats", 0) > 0
              and len(athletes_in_arr) > 0 and all(athletes_in_arr))
        report.check(ok, f"[{db}] 单项道次编排与自检 {code} heats={len(heats)} "
                         f"checkedHeats={vf.get('checkedHeats')} athletes={len(athletes_in_arr)}",
                     f"{c1}/{c2} {json.dumps(vf, ensure_ascii=False)[:250]}")
        checked.append((eid, athletes_in_arr))
    report.check(len(checked) == 3, f"[{db}] 代表项目（径赛男/女+田赛）编排完成", f"checked={len(checked)}")

    # 6. 全量编排 JSON 与赛程表导出（真实业务文本）
    c, resp, _ = client.call("GET", "/api/arrange/export-all", timeout=180)
    ex = data_of(resp) or resp
    s = json.dumps(ex, ensure_ascii=False)
    report.check(c == 200 and "男子100米" in s and "高一" in s and len(s) > 10000,
                 f"[{db}] 全量编排导出含真实项目与年级 ({len(s)}B)", f"{c} {s[:200]}")
    expect_office(client, report, db, "赛程表导出", "/api/schedule/export",
                  ["男子100米", "高一", "主跑道"])

    # 7. 实时协作：编排后产生真实版本号与增量事件
    c, resp, _ = client.call("GET", "/api/collaboration/version")
    ver_no = resp if isinstance(resp, int) else (data_of(resp) or {}).get("version")
    c2, evs, _ = client.call("GET", "/api/collaboration/events?since=0")
    ev_list = (data_of(evs) or {}).get("events") if isinstance(data_of(evs), dict) else data_of(evs)
    report.check(c == 200 and isinstance(ver_no, int) and ver_no > 0
                 and c2 == 200 and isinstance(ev_list, list) and len(ev_list) > 0,
                 f"[{db}] 实时协作版本号与增量事件 version={ver_no} events={len(ev_list or [])}",
                 f"{c}/{c2} {str(evs)[:200]}")

    return items, checked, by_code
