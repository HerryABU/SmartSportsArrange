# -*- coding: utf-8 -*-
"""Linux 全功能冒烟入口：真实业务数据、逐功能结果断言、三管理台 + 编排全链路。"""
import argparse
import sys
import traceback

from remote import Client, Remote, Report, PORT as REMOTE_PORT
from llm import run_llm

from . import helpers, orchestration, schedule_deep, results_flow, business_flow
from . import advanced_flow, competition_flow, consoles, saas_hosting


def run_one(remote, db):
    report = Report(f"{db} / full-smoke")
    try:
        print(f"\n>>> [{db}] 准备干净库与 JAR (port={REMOTE_PORT}, saas=true)", flush=True)
        run_dir = remote.prepare(db, saas_enabled=True)
        ok, msg = remote.wait_health(240)
        report.check(ok, f"[{db}] JAR 启动健康", msg if not ok else "health 200 version=3.2.3")
        if not ok:
            print(remote.log_tail(run_dir, 100))
            return report.summary()

        client = Client()
        if not helpers.install(client, report, db):
            print(remote.log_tail(run_dir, 60))
            return report.summary()
        helpers.login(client, report, db, "单位成员 admin(默认)", {"username": "admin", "password": "admin123"})

        print(f">>> [{db}] 阶段1 真实种子导入", flush=True)
        helpers.seed_import(client, report, db)

        print(f">>> [{db}] 阶段2 复式算法模式编排全链路", flush=True)
        items, checked, by_code = orchestration.run(client, report, db)

        print(f">>> [{db}] 阶段2.5 编排算法深度判定（两次编排/独立审计/兼项间隔/决赛链路）", flush=True)
        schedule_deep.run(client, report, db, by_code)

        print(f">>> [{db}] 阶段3 成绩/排名/统计/导出物/秩序册", flush=True)
        results_flow.run(client, report, db, checked, by_code)

        print(f">>> [{db}] 阶段4 基础 CRUD/系统配置/届顺延复制", flush=True)
        business_flow.run_base_crud(client, report, db)
        business_flow.run_system_config(client, report, db)
        business_flow.run_clone_meet(client, report, db)

        print(f">>> [{db}] 阶段5 裁判/保护/入场式/用户/号码簿", flush=True)
        advanced_flow.run_referees(client, report, db, by_code)
        advanced_flow.run_protections(client, report, db)
        advanced_flow.run_parade(client, report, db)
        advanced_flow.run_users(client, report, db)
        advanced_flow.run_number_rule(client, report, db)

        print(f">>> [{db}] 阶段6 Excel工具/规则脚本/预赛晋级/冲突通知/球赛", flush=True)
        competition_flow.run_excel_tools(client, report, db, by_code["M100"]["id"])
        competition_flow.run_rule_scripts_and_reservations(client, report, db, by_code["M100"]["id"])
        competition_flow.run_prelim_qualify(client, report, db, by_code)
        competition_flow.run_conflict_cancel_notify(client, report, db)
        competition_flow.run_ball_tournament(client, report, db)

        print(f">>> [{db}] 阶段7 三套管理台 + 权限矩阵 + 地区联赛", flush=True)
        clients = consoles.run_all(remote, report, db)

        print(f">>> [{db}] 阶段8 托管与脱托管组织范围隔离", flush=True)
        saas_hosting.run(client, report, db, clients)

        print(f">>> [{db}] 阶段9 LLM 流式助手与 Markdown→Word", flush=True)
        run_llm(remote, client, report, db)
    except Exception as e:
        traceback.print_exc()
        report.check(False, f"[{db}] 全功能套件异常", repr(e))
    return report.summary()


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("--db", choices=["mysql", "mariadb", "postgres", "h2", "all"], default="all")
    args = ap.parse_args()
    dbs = ["mysql", "mariadb", "postgres"] if args.db == "all" else [args.db]
    remote = Remote()
    overall = True
    for db in dbs:
        overall &= run_one(remote, db)
    print("OVERALL:", "PASS" if overall else "FAIL", flush=True)
    return 0 if overall else 1


if __name__ == "__main__":
    sys.exit(main())
