# -*- coding: utf-8 -*-
"""Linux 远端 MySQL 8 / MariaDB / PostgreSQL 全链条测试入口。

用法：
    python scripts/linux_e2e/run.py --db all --suite all
    python scripts/linux_e2e/run.py --db mysql --suite core
"""
import argparse
import sys

from remote import Client, Remote, Report
from business import auth_chain, clone_meet, install, login, schedule_and_results, seed_import
from saas import run_saas
from saas_admin import run_saas_admin, run_default_accounts
from llm import run_llm


def boot(remote, db, saas_enabled, report):
    print(f"\n>>> [{db}] 准备干净库与 JAR (saas={saas_enabled})", flush=True)
    run_dir = remote.prepare(db, saas_enabled=saas_enabled)
    ok, msg = remote.wait_health(180)
    report.check(ok, f"[{db}] JAR 启动", msg if not ok else "health 200")
    if not ok:
        print(remote.log_tail(run_dir, 80))
        return None
    client = Client()
    if not install(client, report, db):
        print(remote.log_tail(run_dir, 60))
        return None
    if not login(client, report, db):
        return None
    return client


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("--db", choices=["mysql", "mariadb", "postgres", "all"], default="all")
    ap.add_argument("--suite", choices=["core", "saas", "llm", "all"], default="all")
    args = ap.parse_args()

    dbs = ["mysql", "mariadb", "postgres"] if args.db == "all" else [args.db]
    remote = Remote()
    overall = True
    for db in dbs:
        report = Report(f"{db} / {args.suite}")
        try:
            if args.suite in ("core", "llm", "all"):
                client = boot(remote, db, False, report)
                if client:
                    if args.suite in ("core", "all"):
                        auth_chain(client, report, db)
                        seed_import(client, report, db)
                        schedule_and_results(client, report, db)
                        clone_meet(client, report, db)
                    if args.suite in ("llm", "all"):
                        run_llm(remote, client, report, db)
            if args.suite in ("saas", "all"):
                client = boot(remote, db, True, report)
                if client:
                    seed_import(client, report, db)
                    ok_saas = run_saas(remote, client, report, db)
                    if ok_saas:
                        region_client = Client()
                        region_client.call("POST", "/api/auth/login", {
                            "username": "region_admin", "password": "admin123", "entry": "ADMIN"})
                        run_saas_admin(remote, client, region_client, report, db)
                    run_default_accounts(remote, report, db)
        except Exception as e:
            import traceback
            traceback.print_exc()
            report.check(False, f"[{db}] 异常", repr(e))
            overall = False
        overall &= report.summary()
    print("OVERALL:", "PASS" if overall else "FAIL", flush=True)
    return 0 if overall else 1


if __name__ == "__main__":
    sys.exit(main())
