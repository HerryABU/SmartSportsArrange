#!/usr/bin/env python3
"""把 Termux 解包出的 OpenJDK 21 精简并重排为 APK 内嵌运行时 zip。

输出 zip 结构：
  jdk/        精简后的 JDK（去掉 jmods/demo/man/legal/include 等）
  lib/        JDK 原生库依赖的 Termux 动态库闭包（去符号链接、实体文件）
  etc/tls/    CA 证书（并修复 lib/security/cacerts 的绝对路径符号链接）
  exec.txt    需补 +x 的文件相对路径清单（Android 侧解压后按此设置执行权限）
"""
import argparse
import os
import re
import shutil
import subprocess
import sys
import zipfile

SYSTEM_LIBS = {
    "libc.so", "libm.so", "libdl.so", "liblog.so", "libandroid.so", "libz.so",
    "libOpenSLES.so", "libmediandk.so", "libEGL.so", "libGLESv2.so", "libGLESv1_CM.so",
    "libvulkan.so", "libcamera2ndk.so", "libneuralnetworks.so", "libstdc++.so",
}
EXCLUDE_JDK_DIRS = {"jmods", "demo", "man", "legal", "include"}


def needed_libs(path):
    try:
        out = subprocess.check_output(["readelf", "-d", path], stderr=subprocess.DEVNULL).decode("utf-8", "ignore")
    except Exception:
        return []
    return re.findall(r"\[([^\]]+\.so(?:\.[0-9.]+)?)\]", out)


def is_elf(path):
    try:
        with open(path, "rb") as f:
            return f.read(4) == b"\x7fELF"
    except OSError:
        return False


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("--arch", required=True)
    ap.add_argument("--workdir", required=True)
    ap.add_argument("--out", required=True)
    args = ap.parse_args()

    prefix = os.path.join(args.workdir, f"root-{args.arch}", "data/data/com.termux/files/usr")
    jdk_src = os.path.join(prefix, "lib/jvm/java-21-openjdk")
    if not os.path.isdir(jdk_src):
        print("jdk dir not found:", jdk_src, file=sys.stderr)
        sys.exit(1)
    stage = os.path.join(args.workdir, f"stage-{args.arch}")
    if os.path.isdir(stage):
        shutil.rmtree(stage)
    os.makedirs(stage)
    jdk_dst = os.path.join(stage, "jdk")
    lib_dst = os.path.join(stage, "lib")
    os.makedirs(jdk_dst)
    os.makedirs(lib_dst)

    # 1) 复制精简 JDK（跳过排除目录与 cacerts 绝对符号链接，稍后手工修复）
    total = 0
    for top in sorted(os.listdir(jdk_src)):
        if top in EXCLUDE_JDK_DIRS:
            continue
        src_top = os.path.join(jdk_src, top)
        dst_top = os.path.join(jdk_dst, top)
        if os.path.isdir(src_top):
            for root, dirs, files in os.walk(src_top):
                rel = os.path.relpath(root, jdk_src)
                if rel == "lib/security":
                    files = [f for f in files if f != "cacerts"]
                outdir = os.path.join(jdk_dst, rel)
                os.makedirs(outdir, exist_ok=True)
                dirs[:] = sorted(d for d in dirs if not os.path.islink(os.path.join(root, d)))
                for f in sorted(files):
                    sp = os.path.join(root, f)
                    if os.path.islink(sp) and not os.path.exists(sp):
                        continue
                    dp = os.path.join(outdir, f)
                    shutil.copy2(os.path.realpath(sp), dp)
                    total += os.path.getsize(dp)
        else:
            shutil.copy2(os.path.realpath(src_top), dst_top)
            total += os.path.getsize(dst_top)
        print("[jdk]", top)

    cacerts_src = os.path.join(prefix, "etc/tls/certs/java/cacerts")
    if os.path.isfile(cacerts_src):
        sec = os.path.join(jdk_dst, "lib/security")
        os.makedirs(sec, exist_ok=True)
        shutil.copy2(cacerts_src, os.path.join(sec, "cacerts"))
    else:
        print("[warn] cacerts not found:", cacerts_src, file=sys.stderr)

    # 2) 证书目录
    etc_src = os.path.join(prefix, "etc/tls")
    if os.path.isdir(etc_src):
        shutil.copytree(etc_src, os.path.join(stage, "etc/tls"), symlinks=False,
                        ignore_dangling_symlinks=True)

    # 3) 计算 JDK 原生库的 Termux 动态库闭包
    prefix_lib = os.path.join(prefix, "lib")
    available = set(os.listdir(prefix_lib))
    needed = set()
    for root, _, files in os.walk(jdk_dst):
        for f in files:
            p = os.path.join(root, f)
            if f.endswith(".so") or ".so." in f or f in ("java", "jspawnhelper", "jexec"):
                if is_elf(p):
                    needed.update(needed_libs(p))
    queue = [n for n in needed if n in available]
    seen = set()
    while queue:
        n = queue.pop()
        if n in seen:
            continue
        seen.add(n)
        real = os.path.realpath(os.path.join(prefix_lib, n))
        if not os.path.isfile(real):
            continue
        for m in needed_libs(real):
            if m in available and m not in seen:
                queue.append(m)
    missing = sorted(n for n in needed if n not in available and n not in SYSTEM_LIBS
                     and not os.path.exists(os.path.join(jdk_dst, "lib", n)))
    if missing:
        print("[warn] libs not found (not in jdk or termux prefix):", missing, file=sys.stderr)
    for n in sorted(seen):
        src = os.path.realpath(os.path.join(prefix_lib, n))
        shutil.copy2(src, os.path.join(lib_dst, n))
    print("[libs]", sorted(seen))

    # 4) 可执行文件清单（Android 解压后逐个 chmod +x）
    exec_list = []
    for sub in ("bin",):
        d = os.path.join(jdk_dst, sub)
        if os.path.isdir(d):
            for f in sorted(os.listdir(d)):
                p = os.path.join(d, f)
                if os.path.isfile(p):
                    exec_list.append(f"jdk/{sub}/{f}")
    for rel in ("jdk/lib/jspawnhelper", "jdk/lib/jexec"):
        if os.path.isfile(os.path.join(stage, rel)):
            exec_list.append(rel)
    with open(os.path.join(stage, "exec.txt"), "w", encoding="utf-8") as f:
        f.write("\n".join(exec_list) + "\n")
    print("[exec]", len(exec_list), "files")

    # 5) 打包
    os.makedirs(os.path.dirname(os.path.abspath(args.out)), exist_ok=True)
    if os.path.exists(args.out):
        os.remove(args.out)
    count = 0
    with zipfile.ZipFile(args.out, "w", zipfile.ZIP_DEFLATED, compresslevel=6) as z:
        for root, dirs, files in os.walk(stage):
            dirs.sort()
            for f in sorted(files):
                p = os.path.join(root, f)
                arc = os.path.relpath(p, stage)
                z.write(p, arc)
                count += 1
    print(f"[done] {args.out} files={count} size={os.path.getsize(args.out)/1048576:.1f} MB")


if __name__ == "__main__":
    main()
