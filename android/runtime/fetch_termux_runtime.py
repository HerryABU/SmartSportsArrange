#!/usr/bin/env python3
"""下载 Termux 的 OpenJDK 21 及其依赖，并解包到本地目录，供 Android 端内嵌运行时打包使用。

用法：python3 fetch_termux_runtime.py --arch aarch64 --workdir ~/apkbuild/runtime
镜像默认清华 TUNA（可用环境变量 TERMUX_MIRROR 覆盖）。
"""
import argparse
import gzip
import os
import re
import subprocess
import sys
import urllib.request

MIRROR = os.environ.get("TERMUX_MIRROR", "https://mirrors.tuna.tsinghua.edu.cn/termux/apt/termux-main/")


def parse_packages(path):
    """解析 Debian Packages 索引为 {包名: 字段字典}。"""
    pkgs = {}
    cur = {}
    with gzip.open(path, "rt", encoding="utf-8", errors="replace") as f:
        for line in f:
            line = line.rstrip("\n")
            if not line:
                if cur.get("Package"):
                    pkgs[cur["Package"]] = cur
                cur = {}
                continue
            if line[0] in " \t" or ":" not in line:
                continue
            k, v = line.split(":", 1)
            cur[k.strip()] = v.strip()
    if cur.get("Package"):
        pkgs[cur["Package"]] = cur
    return pkgs


def dep_names(expr):
    """从 Depends 字段提取包名：处理版本约束与 | 备选（取第一个备选）。"""
    out = []
    for part in expr.split(","):
        part = part.strip()
        if not part:
            continue
        first_alt = part.split("|")[0].strip()
        name = re.split(r"[\s(]", first_alt)[0]
        if name:
            out.append(name)
    return out


def resolve(pkgs, roots):
    """广度优先解析依赖闭包，返回按依赖顺序排列的包信息列表。"""
    todo = list(roots)
    seen = set()
    order = []
    while todo:
        name = todo.pop(0)
        if name in seen:
            continue
        seen.add(name)
        p = pkgs.get(name)
        if not p:
            print(f"[warn] index missing package: {name}", file=sys.stderr)
            continue
        order.append(p)
        for d in dep_names(p.get("Depends", "")):
            if d not in seen:
                todo.append(d)
    return order


def fetch(url, dest):
    if os.path.exists(dest) and os.path.getsize(dest) > 0:
        print("[cached]", dest)
        return
    print("[dl]", url, flush=True)
    urllib.request.urlretrieve(url, dest + ".part")
    os.replace(dest + ".part", dest)


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("--arch", required=True, choices=["aarch64", "x86_64"])
    ap.add_argument("--workdir", required=True)
    ap.add_argument("--root", default="openjdk-21")
    args = ap.parse_args()

    os.makedirs(args.workdir, exist_ok=True)
    index = os.path.join(args.workdir, f"Packages-{args.arch}.gz")
    fetch(MIRROR + f"dists/stable/main/binary-{args.arch}/Packages.gz", index)
    pkgs = parse_packages(index)
    chosen = resolve(pkgs, args.root.split(","))

    debdir = os.path.join(args.workdir, f"debs-{args.arch}")
    root = os.path.join(args.workdir, f"root-{args.arch}")
    os.makedirs(debdir, exist_ok=True)
    os.makedirs(root, exist_ok=True)
    for p in chosen:
        fn = os.path.join(debdir, os.path.basename(p["Filename"]))
        fetch(MIRROR + p["Filename"], fn)
        subprocess.check_call(["dpkg-deb", "-x", fn, root])
        print("[extracted]", p["Package"], p["Version"], p.get("Installed-Size", "?"), "KB", flush=True)
    print("DONE", root)


if __name__ == "__main__":
    main()
