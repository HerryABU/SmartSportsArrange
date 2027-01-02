# 手机端外壳（Android APK，第一版）

WebView 外壳 + 内嵌 Termux OpenJDK 21 + Spring Boot jar：首次启动把运行环境和 `app.jar` 释放到应用私有目录，启动本地 H2 服务（`127.0.0.1:8899`），再用 WebView 加载页面。无需联网、不依赖 Termux App。

## 目录结构

```
android/
├─ app/
│  ├─ AndroidManifest.xml            # 单 Activity，targetSdk 28（允许在应用私有目录执行内嵌 JRE）
│  ├─ res/                           # 应用名与各密度启动图标
│  └─ src/com/sports/mobile/
│     ├─ MainActivity.java           # WebView + 加载/错误页 + 文件选择/下载桥接
│     ├─ AppConfig.java              # 端口、路径、资产名常量
│     ├─ RuntimeInstaller.java       # 首次启动解压 runtime.zip、复制 app.jar、补执行权限
│     └─ ServerProcess.java          # 启动/守护 java -jar 进程，健康检查，日志尾部
├─ runtime/
│  ├─ fetch_termux_runtime.py        # 从清华 Termux 镜像解析并下载 openjdk-21 及依赖并解包
│  └─ package_runtime.py             # 裁剪 JDK、收集 .so 闭包、修复 cacerts、打包 runtime-<arch>.zip
├─ build_apk.sh                      # aapt2 + javac + d8 + zipalign + apksigner 无 Gradle 打包
└─ build/                            # 构建产物（不进 git）：runtime-*.zip、*.apk
```

## 构建（Deepin 27 VM，x86_64）

依赖：JDK 21、Android SDK（platforms;android-34、build-tools;34.0.0）、`dpkg-deb`、`zip`。
默认 SDK 路径 `~/apkbuild/sdk`，可用 `ANDROID_SDK_ROOT` 覆盖。

```bash
# 1. 下载并解包 Termux 运行时（每架构一次）
python3 runtime/fetch_termux_runtime.py --arch aarch64 --workdir ~/apkbuild/runtime
python3 runtime/fetch_termux_runtime.py --arch x86_64  --workdir ~/apkbuild/runtime

# 2. 裁剪并打包为内嵌运行时
python3 runtime/package_runtime.py --arch aarch64 --workdir ~/apkbuild/runtime --out build/runtime-aarch64.zip
python3 runtime/package_runtime.py --arch x86_64  --workdir ~/apkbuild/runtime --out build/runtime-x86_64.zip

# 3. 打 APK
bash build_apk.sh aarch64 ../sports-backend/target/sports-3.2.4.jar build/runtime-aarch64.zip build/sports-mobile-aarch64.apk
bash build_apk.sh x86_64  ../sports-backend/target/sports-3.2.4.jar build/runtime-x86_64.zip  build/sports-mobile-x86_64.apk
```

## 运行机制与边界

- 首次打开会解压约 300MB 运行时到 `/data/data/com.sports.mobile/files/runtime`（界面显示进度，仅首次）；之后直接启动。
- 全新数据库首次启动会自动完成建站安装（等价安装向导，`dbType=sqlite` 进程内口径）：默认管理员 `admin` / `admin123`，直接进入登录页；之后可在系统设置修改密码。
- 启动参数固定 H2 数据源（url/driver/方言逐项钉死，优先级高于 `db-config.json` 与 System property），手机版不使用 SQLite/外部库。
- 启动命令：`<files>/runtime/jdk/bin/java -Xmx512m -XX:+UseSerialGC -jar <files>/app.jar --spring.profiles.active=h2 --app.port=8899 --app.host=127.0.0.1`，工作目录为应用私有 files 目录（数据落在 `<files>/data`）。
- 健康检查 `GET /api/system/health` 通过后 WebView 打开 `http://127.0.0.1:8899/`；超时或进程退出时展示日志尾部并支持重试。
- `targetSdkVersion=28`：Android 10+ 禁止 targetSdk≥29 的应用执行私有目录中的可执行文件，内嵌 JRE 需按 Termux 的做法保留 28。
- 运行时使用 Termux 的 Android/bionic 构建（解释器 `/system/bin/linker64`）；`jdk/lib/security/cacerts` 从符号链接改为实体文件，其余 RPATH 由 `LD_LIBRARY_PATH` 覆盖。
- `-parameters` 传给 javac：否则 JDK 21 为内部类合成构造器写入无名字的 `MethodParameters`，d8 8.2.2 会抛空指针。
- APK 约 175MB（jar 117MB + 运行时 62MB）；仅 Android 8+ / 安卓兼容的 HarmonyOS 可安装；HarmonyOS NEXT 不兼容 APK。
- WebView 下载仅支持 http(s) 直链（含 Cookie）；前端 `blob:` 导出暂不支持；后台被杀后内嵌服务进程可能被系统回收，重新打开会重新拉起（服务健康检查已通过时直接复用）。
