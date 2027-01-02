# -*- coding: utf-8 -*-
"""远端 Linux 测试控制：SSH 命令、SFTP 上传、数据库重置、JAR 启停与 HTTP 断言。"""
import json
import os
import time
import urllib.error
import urllib.request
import http.cookiejar

import paramiko

HOST = os.environ.get("SPORTS_LINUX_HOST", "192.168.1.191")
USER = os.environ.get("SPORTS_LINUX_USER", "admin")
PASSWORD = os.environ.get("SPORTS_LINUX_PASSWORD", "1234")
MYSQL_ROOT_PW = os.environ.get("SPORTS_MYSQL_ROOT_PW", "1234")
PG_USER = os.environ.get("SPORTS_PG_USER", "sports")
PG_PASS = os.environ.get("SPORTS_PG_PASS", "sports123")
BASE_DIR = "/home/admin/sports-stress"
JAR_NAME = "sports-3.2.3.jar"
PORT = 8000

MYSQL_URL = (
    "jdbc:mariadb://127.0.0.1:3306/sports_e2e_mysql"
    "?useUnicode=true&characterEncoding=UTF-8&connectionCollation=utf8mb4_unicode_ci"
    "&serverTimezone=Asia/Shanghai&createDatabaseIfNotExist=true&useSSL=false&allowPublicKeyRetrieval=true"
)
PG_URL = "jdbc:postgresql://127.0.0.1:5432/sports_e2e_pg?stringtype=unspecified"

DATABASES = {
    "mysql": {
        "db": "sports_e2e_mysql8",
        "reset": (
            f"MYSQL_PWD={MYSQL_ROOT_PW} /opt/mysql8/usr/bin/mysql -h 127.0.0.1 -P 3307 -uroot -e "
            "'DROP DATABASE IF EXISTS sports_e2e_mysql8; "
            "CREATE DATABASE sports_e2e_mysql8 CHARACTER SET utf8mb4 COLLATE utf8mb4_unicode_ci;'"
        ),
        "env": (
            "export MYSQL_URL='jdbc:mysql://127.0.0.1:3307/sports_e2e_mysql8"
            "?useUnicode=true&characterEncoding=UTF-8&connectionCollation=utf8mb4_unicode_ci"
            "&serverTimezone=Asia/Shanghai&createDatabaseIfNotExist=true&useSSL=false&allowPublicKeyRetrieval=true'\n"
            f"export MYSQL_USER=root\nexport MYSQL_PASS={MYSQL_ROOT_PW}\n"
        ),
        "profile": "mysql",
    },
    "mariadb": {
        "db": "sports_e2e_mysql",
        "reset": (
            f"MYSQL_PWD={MYSQL_ROOT_PW} mysql -uroot -e "
            "'DROP DATABASE IF EXISTS sports_e2e_mysql; "
            "CREATE DATABASE sports_e2e_mysql CHARACTER SET utf8mb4 COLLATE utf8mb4_unicode_ci;'"
        ),
        "env": f"export MYSQL_URL='{MYSQL_URL}'\nexport MYSQL_USER=root\nexport MYSQL_PASS={MYSQL_ROOT_PW}\n",
        "profile": "mariadb",
    },
    "postgres": {
        "db": "sports_e2e_pg",
        "reset": (
            f"echo {PASSWORD} | sudo -S -p '' -u postgres psql "
            "-c \"DROP DATABASE IF EXISTS sports_e2e_pg WITH (FORCE);\" "
            f"-c \"CREATE DATABASE sports_e2e_pg OWNER {PG_USER} ENCODING 'UTF8';\""
        ),
        "env": f"export POSTGRES_URL='{PG_URL}'\nexport POSTGRES_USER={PG_USER}\nexport POSTGRES_PASS={PG_PASS}\n",
        "profile": "postgres",
    },
    # H2 文件库（profile 内嵌，MODE=MySQL）：数据文件在 run-e2e-h2/data 下，
    # prepare 的 rm -rf run_dir 即完成重置，无需外部 reset。
    "h2": {
        "db": "h2",
        "reset": "true",
        "env": "",
        "profile": "h2",
    },
}


class Remote:
    def __init__(self):
        self.client = paramiko.SSHClient()
        self.client.set_missing_host_key_policy(paramiko.AutoAddPolicy())
        self.client.connect(HOST, username=USER, password=PASSWORD, timeout=20,
                            banner_timeout=20, auth_timeout=20)

    def exec(self, cmd, timeout=180):
        _, stdout, stderr = self.client.exec_command(cmd, timeout=timeout)
        out = stdout.read().decode("utf-8", "replace")
        err = stderr.read().decode("utf-8", "replace")
        rc = stdout.channel.recv_exit_status()
        return rc, out, err

    def upload(self, local, remote):
        sftp = self.client.open_sftp()
        sftp.put(local, remote)
        size = sftp.stat(remote).st_size
        sftp.close()
        return size

    def download(self, remote, local):
        sftp = self.client.open_sftp()
        sftp.get(remote, local)
        sftp.close()
        return os.path.getsize(local)

    def stop_app(self):
        # 通用匹配任意 3.x 版本 jar（3.2.1→3.2.3 升级时写死版本号导致旧进程残留、端口被占）
        self.exec("pkill -f '[s]ports-[0-9]+\\.[0-9]+\\.[0-9]+\\.jar' 2>/dev/null; sleep 2; true", timeout=30)
        for _ in range(20):
            _, out, _ = self.exec(f"ss -ltn | grep ':{PORT} ' || true", timeout=15)
            if not out.strip():
                return
            time.sleep(1)

    def prepare(self, db, saas_enabled):
        cfg = DATABASES[db]
        run_dir = f"{BASE_DIR}/run-e2e-{db}"
        self.stop_app()
        rc, out, err = self.exec(f"rm -rf {run_dir} && mkdir -p {run_dir}/data/logs")
        if rc != 0:
            raise RuntimeError(f"清理目录失败: {err}")
        rc, out, err = self.exec(cfg["reset"], timeout=60)
        if rc != 0:
            raise RuntimeError(f"重置 {db} 库失败: {out} {err}")
        jvm = (
            f"/usr/bin/java -Xms512m -Xmx1536m -Dfile.encoding=UTF-8 "
            f"-Dstdout.encoding=UTF-8 -Dstderr.encoding=UTF-8 "
            f"-jar ../{JAR_NAME} --app.port={PORT} --app.host=0.0.0.0 "
            f"--spring.profiles.active={cfg['profile']} "
            f"--sports.saas.enabled={'true' if saas_enabled else 'false'}"
        )
        script = (
            f"#!/bin/bash\ncd {run_dir}\n{cfg['env']}"
            f"nohup setsid {jvm} > app.log 2>&1 < /dev/null &\n"
            f"echo $! > app.pid\nexit 0\n"
        )
        import tempfile
        local = os.path.join(tempfile.gettempdir(), f"sports_linux_e2e_start_{db}.sh")
        with open(local, "w", encoding="utf-8", newline="\n") as f:
            f.write(script)
        self.upload(local, f"{run_dir}/start.sh")
        self.exec(f"chmod +x {run_dir}/start.sh && bash {run_dir}/start.sh >/dev/null 2>&1 < /dev/null")
        return run_dir

    def wait_health(self, timeout=180):
        deadline = time.time() + timeout
        last = ""
        while time.time() < deadline:
            try:
                opener = urllib.request.build_opener(urllib.request.ProxyHandler({}))
                req = urllib.request.Request(f"http://{HOST}:{PORT}/api/system/health")
                with opener.open(req, timeout=3) as r:
                    if r.status == 200:
                        return True, r.read().decode("utf-8", "replace")[:200]
            except Exception as e:
                last = str(e)
            time.sleep(1.5)
        return False, last

    def log_tail(self, run_dir, lines=60):
        _, out, _ = self.exec(f"tail -n {lines} {run_dir}/app.log 2>/dev/null", timeout=30)
        return out


class Client:
    """HttpOnly Cookie 会话客户端，自动携带 CSRF 头。"""

    def __init__(self):
        self.cj = http.cookiejar.CookieJar()
        self.opener = urllib.request.build_opener(
            urllib.request.ProxyHandler({}), urllib.request.HTTPCookieProcessor(self.cj))
        self.base = f"http://{HOST}:{PORT}"

    @staticmethod
    def _body(data, headers):
        if data is None:
            return None, headers
        if isinstance(data, (bytes, bytearray)):
            return data, headers
        if isinstance(data, dict) and any(isinstance(v, tuple) for v in data.values()):
            boundary = "----SportsLinuxE2EBoundary"
            parts = []
            for k, v in data.items():
                if isinstance(v, tuple):
                    name, content, ctype = v
                    parts.append(
                        f"--{boundary}\r\nContent-Disposition: form-data; name=\"{k}\"; filename=\"{name}\"\r\n"
                        f"Content-Type: {ctype}\r\n\r\n".encode()
                        + content + b"\r\n"
                    )
                else:
                    parts.append(f"--{boundary}\r\nContent-Disposition: form-data; name=\"{k}\"\r\n\r\n".encode()
                                 + str(v).encode("utf-8") + b"\r\n")
            parts.append(f"--{boundary}--\r\n".encode())
            headers = dict(headers)
            headers["Content-Type"] = f"multipart/form-data; boundary={boundary}"
            return b"".join(parts), headers
        headers = dict(headers)
        headers["Content-Type"] = "application/json"
        return json.dumps(data, ensure_ascii=False).encode("utf-8"), headers

    def call(self, method, path, data=None, headers=None, timeout=120, raw=False):
        hdr = {"X-Requested-With": "XMLHttpRequest"}
        if headers:
            hdr.update(headers)
        body, hdr = self._body(data, hdr)
        req = urllib.request.Request(self.base + path, data=body, headers=hdr, method=method)
        try:
            with self.opener.open(req, timeout=timeout) as r:
                content = r.read()
                return r.status, (content if raw else _parse(content)), dict(r.headers)
        except urllib.error.HTTPError as e:
            content = e.read()
            return e.code, (content if raw else _parse(content)), dict(e.headers)

    def cookie(self, name):
        for c in self.cj:
            if c.name == name:
                return c.value
        return None


def _parse(content):
    try:
        return json.loads(content.decode("utf-8"))
    except Exception:
        return content.decode("utf-8", "replace")


class Report:
    def __init__(self, label):
        self.label = label
        self.passed = 0
        self.failed = []
        self.started = time.time()

    def check(self, cond, name, detail=""):
        if cond:
            self.passed += 1
            print(f"  [PASS] {name}", flush=True)
        else:
            self.failed.append((name, detail))
            print(f"  [FAIL] {name} :: {str(detail)[:300]}", flush=True)
        return bool(cond)

    def summary(self):
        dt = round(time.time() - self.started, 1)
        print(f"== {self.label}: {self.passed} PASS / {len(self.failed)} FAIL ({dt}s)", flush=True)
        for name, detail in self.failed:
            print(f"     FAIL: {name} :: {str(detail)[:300]}", flush=True)
        return not self.failed
