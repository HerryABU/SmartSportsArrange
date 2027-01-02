# -*- coding: utf-8 -*-
"""通用断言与真实数据工具：种子导入、OOXML 内容核验、响应解包。"""
import io
import json
import os
import time
import zipfile
import xml.etree.ElementTree as ET

SEED = os.environ.get(
    "SPORTS_REAL_SEED",
    r"C:/Users/QBZ95/Desktop/sports-linux-e2e/seed_real.xlsx",
)
M = "{http://schemas.openxmlformats.org/spreadsheetml/2006/main}"


def data_of(resp):
    if isinstance(resp, dict) and "data" in resp:
        return resp["data"]
    return resp


def total_of(resp):
    d = data_of(resp)
    if isinstance(d, list):
        return len(d)
    if isinstance(d, dict):
        for k in ("totalElements", "total", "count"):
            if k in d:
                return int(d[k])
        if "content" in d:
            return len(d["content"])
    return None


def expect(client, report, db, label, method, path, body=None,
           predicate=None, timeout=120, raw=False, expect_code=200, detail=""):
    """调用接口并按真实业务结果断言（predicate 必须提供，禁止只验状态码）。"""
    code, resp, _ = client.call(method, path, body, timeout=timeout, raw=raw)
    ok = code == expect_code
    if ok and predicate is not None:
        ok = bool(predicate(resp))
    report.check(ok, f"[{db}] {label}",
                 detail or f"code={code} body={json.dumps(resp, ensure_ascii=False)[:320]}"
                 if not raw else f"code={code} bytes={len(resp) if isinstance(resp, bytes) else 0}")
    return code, resp


def install(client, report, db):
    """安装向导幂等完成（与启动引导竞态时按 status 复核）。"""
    for _ in range(4):
        _, r, _ = client.call("GET", "/api/setup/status")
        if (data_of(r) or {}).get("installed"):
            report.check(True, f"[{db}] 安装向导完成（已安装）")
            return True
        # H2 走 profile 内嵌文件库，安装向导按「进程内」口径（dbType=sqlite，不重启），
        # 数据实际落在 h2 profile 的 H2 库上；其余库按自身类型（外部库走重启切换）。
        wizard_type = {"h2": "sqlite"}.get(db, db)
        code, r, _ = client.call("POST", "/api/setup/install", {
            "siteName": f"Linux Full Smoke {db}", "adminUsername": "admin",
            "adminPassword": "admin123", "dbType": wizard_type}, timeout=90)
        if code == 200:
            report.check(True, f"[{db}] 安装向导完成")
            return True
        time.sleep(2)
    report.check(False, f"[{db}] 安装向导完成", f"{code} {str(r)[:300]}")
    return False


def login(client, report, db, label, body):
    code, r, _ = client.call("POST", "/api/auth/login", body)
    user = (data_of(r) or {}).get("user") if isinstance(r, dict) else None
    ok = code == 200 and client.cookie("sports_access_token") and user and user.get("username") == body["username"]
    report.check(ok, f"[{db}] 登录 {label}", f"{code} {json.dumps(r, ensure_ascii=False)[:260]}")
    return ok, user


def seed_import(client, report, db):
    """真实种子：3 年级 24 班 960 人 600 参赛 648 报名 48 兼项。"""
    content = open(SEED, "rb").read()
    form = {"files": ("seed_real.xlsx", content,
                      "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet")}
    code, r, _ = client.call("POST", "/api/excel/import-multi", form, timeout=600)
    d = data_of(r) or {}
    sheets = [s for f in (d.get("files") or []) for s in (f.get("sheets") or [])]
    failed = sum(int(s.get("failed", 0)) for s in sheets)
    report.check(code == 200 and failed == 0 and len(sheets) == 6,
                 f"[{db}] 真实种子多表导入 0 失败", f"{code} failed={failed} sheets={len(sheets)} {str(r)[:300]}")
    expected = {
        "/api/classes?page=1&size=1": 24,
        "/api/athletes?page=1&size=1": 960,
        "/api/registrations?page=1&size=1": 648,
        "/api/events": 19,
        "/api/venues": 4,
    }
    for path, want in expected.items():
        c, resp, _ = client.call("GET", path)
        got = total_of(resp)
        report.check(c == 200 and got == want,
                     f"[{db}] 真实数据 {path.split('?')[0]} = {want}", f"{c} got={got}")
    # 真实兼项分布核验：600 参赛运动员中 48 人兼 2 项，552 人 1 项
    c, resp, _ = client.call("GET", "/api/arrange/co-occurrence")
    co = data_of(resp) or {}
    dist = {x.get("label"): x.get("count") for x in (co.get("distribution") or [])}
    report.check(c == 200 and co.get("athleteCount") == 600
                 and co.get("multiEventAthletes") == 48
                 and dist.get("2 项") == 48 and co.get("totalApproved") == 648,
                 f"[{db}] 兼项真实分布 600 人/48 兼项/648 报名",
                 f"{c} athleteCount={co.get('athleteCount')} multi={co.get('multiEventAthletes')} dist={dist}")
    # 真实姓名与班级，禁止占位数据
    c, resp, _ = client.call("GET", "/api/athletes?page=1&size=5")
    rows = (data_of(resp) or {}).get("content") or []
    report.check(c == 200 and len(rows) == 5
                 and all(r.get("name") and not str(r.get("name")).startswith("同学")
                         and r.get("studentNo") for r in rows),
                 f"[{db}] 运动员真实姓名与学号", f"{c} {rows[:2]}")
    return co


def ooxml_text(blob):
    """读取 xlsx/docx 压缩包中的真实可见文本（inlineStr + sharedStrings + document.xml）。"""
    out = []
    with zipfile.ZipFile(io.BytesIO(blob)) as z:
        for name in z.namelist():
            if not name.endswith(".xml"):
                continue
            if not (name.startswith("xl/worksheets/") or name == "xl/sharedStrings.xml"
                    or name == "word/document.xml"):
                continue
            root = ET.fromstring(z.read(name))
            chunk = "".join(el.text or "" for el in root.iter()
                            if el.tag.endswith("}t") or el.tag == "t")
            if chunk:
                out.append(chunk)
    return "\n".join(out)


def expect_office(client, report, db, label, path, needles, timeout=180):
    """导出真实 Office 文件并核验其中含有指定业务文本。"""
    code, blob, _ = client.call("GET", path, raw=True, timeout=timeout)
    ok = code == 200 and isinstance(blob, bytes) and blob[:2] == b"PK"
    text = ooxml_text(blob) if ok else ""
    hit = [n for n in needles if n in text]
    report.check(ok and len(hit) == len(needles),
                 f"[{db}] {label} 内容核验 {len(hit)}/{len(needles)}",
                 f"code={code} bytes={len(blob) if isinstance(blob, bytes) else 0} hit={hit} "
                 f"miss={[n for n in needles if n not in text]} text={text[:260]}")
    return blob if ok else None
