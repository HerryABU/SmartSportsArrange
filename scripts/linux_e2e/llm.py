# -*- coding: utf-8 -*-
"""大语言模型助手：系统提示词、Excel 上下文、SSE 流式输出、Markdown 转 Word。"""
import io
import json
import zipfile

from business import data_of

MOCK_SCRIPT = r'''
import json, threading
from http.server import BaseHTTPRequestHandler, HTTPServer

class H(BaseHTTPRequestHandler):
    def log_message(self, *a): pass
    def do_POST(self):
        n = int(self.headers.get('Content-Length', '0'))
        body = self.rfile.read(n).decode('utf-8', 'replace')
        with open('/home/admin/sports-stress/llm_mock_requests.log', 'a', encoding='utf-8') as f:
            f.write(json.dumps({'path': self.path, 'body': body[:20000]}, ensure_ascii=False) + '\n')
        self.send_response(200)
        self.send_header('Content-Type', 'text/event-stream; charset=utf-8')
        self.end_headers()
        chunks = ['# 辅助编排建议\n\n', '1. 优先安排短距离径赛。\n', '2. 田赛分组并行。\n', '> 已收到系统提示词与 Excel 上下文\n']
        for c in chunks:
            self.wfile.write(('data: ' + json.dumps({'choices': [{'delta': {'content': c}}]}, ensure_ascii=False) + '\n\n').encode('utf-8'))
            self.wfile.flush()
        self.wfile.write(b'data: [DONE]\n\n')
        self.wfile.flush()

HTTPServer(('127.0.0.1', 18080), H).serve_forever()
'''


def _start_mock(remote):
    remote.exec("pkill -f '[l]lm_mock_server.py' 2>/dev/null; rm -f /home/admin/sports-stress/llm_mock_requests.log; true")
    path = "/home/admin/sports-stress/llm_mock_server.py"
    local = "C:/Users/QBZ95/AppData/Local/Temp/llm_mock_server.py"
    with open(local, "w", encoding="utf-8", newline="\n") as f:
        f.write(MOCK_SCRIPT)
    remote.upload(local, path)
    start_sh = "C:/Users/QBZ95/AppData/Local/Temp/start_llm_mock.sh"
    with open(start_sh, "w", encoding="utf-8", newline="\n") as f:
        f.write("#!/bin/bash\ncd /home/admin/sports-stress\n"
                "nohup setsid python3 llm_mock_server.py >llm_mock.log 2>&1 </dev/null &\n"
                "echo $! >llm_mock.pid\nexit 0\n")
    remote.upload(start_sh, "/home/admin/sports-stress/start_llm_mock.sh")
    remote.exec("bash /home/admin/sports-stress/start_llm_mock.sh >/dev/null 2>&1 </dev/null", timeout=20)
    import time
    for _ in range(20):
        rc, out, _ = remote.exec("ss -ltn | grep ':18080 ' || true", timeout=10)
        if out.strip():
            return True
        time.sleep(0.4)
    return False


def run_llm(remote, client, report, db):
    report.check(_start_mock(remote), f"[{db}] 启动本地 OpenAI 兼容 SSE 模拟服务")

    cfg = {
        "enabled": True, "baseUrl": "http://127.0.0.1:18080/v1",
        "apiKey": "mock-key", "model": "mock-model", "temperature": 0.2,
        "maxTokens": 1024, "timeoutSeconds": 30, "excelMaxRows": 20,
    }
    c, r, _ = client.call("PUT", "/api/llm/config", cfg)
    report.check(c == 200, f"[{db}] 保存大模型连接配置", f"{c} {str(r)[:250]}")
    c, r, _ = client.call("GET", "/api/llm/status")
    st = data_of(r) if isinstance(r, dict) else {}
    report.check(c == 200 and st.get("enabled") is True and "moc***key" == str(st.get("apiKeyMasked", "")),
                 f"[{db}] 状态查询与密钥脱敏", f"{c} {str(r)[:250]}")

    c, r, _ = client.call("GET", "/api/llm/prompts")
    prompts = data_of(r) if isinstance(r, dict) else {}
    report.check(c == 200 and "schedule-assist" in json.dumps(prompts, ensure_ascii=False),
                 f"[{db}] 系统提示词目录", f"{c} {str(r)[:250]}")
    c, r, _ = client.call("PUT", "/api/llm/prompts/schedule-assist",
                          {"prompt": "你是运动会编排顾问。请按场地与兼项约束给出可执行建议。"})
    report.check(c == 200, f"[{db}] 覆盖系统提示词", f"{c} {str(r)[:250]}")

    with open("C:/Users/QBZ95/AppData/Local/Temp/sports_stress/seed.xlsx", "rb") as f:
        excel = f.read()
    form = {
        "scene": "schedule-assist",
        "question": "请根据上传的报名表给出分组建议",
        "extraContext": "当前届：第1届秋季运动会",
        "excel": ("seed.xlsx", excel,
                  "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet"),
    }
    c, raw, _ = client.call("POST", "/api/llm/assist", form, timeout=120, raw=True)
    text = raw.decode("utf-8", "replace") if isinstance(raw, bytes) else str(raw)
    report.check(c == 200 and "辅助编排建议" in text and '"event":"done"' in text,
                 f"[{db}] SSE 流式辅助输出（含 Excel 上下文）", f"{c} {text[:300]}")

    rc, log, _ = remote.exec("tail -n 3 /home/admin/sports-stress/llm_mock_requests.log", timeout=20)
    report.check("运动会编排顾问" in log and "报名表" in log and "|" in log,
                 f"[{db}] 系统提示词与 Excel 表格已送达模型", log[:400])

    markdown = "# 秩序册改写稿\n\n## 竞赛日程\n\n| 项目 | 时间 | 场地 |\n|---|---|---|\n| 100m | 09:00 | 主跑道 |\n\n- 检录提前 30 分钟\n"
    c, blob, _ = client.call("POST", "/api/llm/markdown-to-word",
                             {"markdown": markdown, "title": "AI 改写秩序册"}, raw=True)
    ok = c == 200 and isinstance(blob, bytes) and blob[:2] == b"PK"
    if ok:
        try:
            with zipfile.ZipFile(io.BytesIO(blob)) as z:
                ok = "word/document.xml" in z.namelist()
        except Exception:
            ok = False
    report.check(ok, f"[{db}] Markdown 转 Word (.docx)", f"{c} {len(blob) if isinstance(blob, bytes) else 0}B")

    # 恢复内置提示词与关闭配置，避免污染后续测试
    client.call("PUT", "/api/llm/prompts/schedule-assist", {"prompt": ""})
    cfg["enabled"] = False
    client.call("PUT", "/api/llm/config", cfg)
    return not report.failed
