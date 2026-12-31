param([switch]$SkipFrontend, [switch]$SkipBackend)
$ErrorActionPreference = "Continue"
$root = $PSScriptRoot

# Auto-detect terminal encoding
try { [Console]::OutputEncoding = [System.Text.Encoding]::UTF8 } catch {}
$env:JAVA_TOOL_OPTIONS = "-Dfile.encoding=UTF-8 -Dstdout.encoding=UTF-8 -Dstderr.encoding=UTF-8"

Write-Host "=== Sports Meet Build Start $(Get-Date -Format HH:mm:ss) ===" -ForegroundColor Green
$timer = [System.Diagnostics.Stopwatch]::StartNew()

if (-not $SkipFrontend) {
  Write-Host "[1/2] Frontend (Vite)..." -ForegroundColor Magenta
  # 先把旧 static 改名移走：vite 的 emptyOutDir 清空会被构建环境的安全删除机制拦截，
  # 改用「重命名」方式（重命名不被拦截），vite 会创建干净的 static；改名的旧目录稍后移出版本树。
  $static = Join-Path $root "sports-backend\src\main\resources\static"
  $stamp = Get-Date -Format "yyyyMMddHHmmss"
  $oldStatic = $null
  if (Test-Path $static) {
    $oldStatic = Join-Path $root "sports-backend\src\main\resources\static_old_$stamp"
    Move-Item -Force $static $oldStatic
  }
  Set-Location "$root\sports-frontend"
  # --no-install：仅用本地已装的 vite，避免离线环境 npx 解析注册表长时间挂起
  npx --no-install vite build
  if ($LASTEXITCODE -ne 0) { Write-Host "[ERROR] Frontend failed" -ForegroundColor Red; exit 1 }
  # 旧 static 移出版本目录，避免被 jar 打包或误提交
  if ($oldStatic -and (Test-Path $oldStatic)) {
    $trash = Join-Path $root "_trash"
    if (-not (Test-Path $trash)) { New-Item -ItemType Directory -Force -Path $trash | Out-Null }
    Move-Item -Force $oldStatic $trash -ErrorAction SilentlyContinue
  }
  Write-Host "[1/2] Frontend OK (assets -> src/main/resources/static)" -ForegroundColor Green
}

if (-not $SkipBackend) {
  Write-Host "[2/2] Backend (Maven)..." -ForegroundColor Magenta
  # 防御性清扫：src/main/resources 下若残留 static_old_*（手工改名或中断的构建留下的旧前端产物），
  # Maven 会把它们当普通资源原样打进 jar（BOOT-INF/classes/static_old_*/…）——
  # 既撑大产物，又把垃圾暴露成可访问路径（/static_old_xxxx/…）。打包前一律移出。
  $resDir = Join-Path $root "sports-backend\src\main\resources"
  $strays = @(Get-ChildItem -Path $resDir -Directory -Filter "static_old_*" -ErrorAction SilentlyContinue)
  if ($strays.Count -gt 0) {
    $trashDir = Join-Path $root "_trash"
    if (-not (Test-Path $trashDir)) { New-Item -ItemType Directory -Force -Path $trashDir | Out-Null }
    foreach ($d in $strays) { Move-Item -Force $d.FullName $trashDir -ErrorAction SilentlyContinue }
    Write-Host "[2/2] 已移出 $($strays.Count) 个残留 static_old_*（否则会被打进 jar）" -ForegroundColor Yellow
  }
  # AI 模型同步：把训练侧 sports-ai/models/*.onnx 复制进 src/main/resources/models，
  # 随 jar 一起交付——部署只需一个 jar，不再需要外部的 ../sports-ai/models 目录。
  # 运行时由 ModelSource 从 classpath 直读（onnxruntime 接受 byte[]，无需解压临时文件）。
  $aiModels = Join-Path $root "sports-ai\models"
  $resModels = Join-Path $resDir "models"
  if (Test-Path $aiModels) {
    if (-not (Test-Path $resModels)) { New-Item -ItemType Directory -Force -Path $resModels | Out-Null }
    $onnx = @(Get-ChildItem -Path $aiModels -Filter "*.onnx" -File -ErrorAction SilentlyContinue)
    if ($onnx.Count -gt 0) {
      Copy-Item $onnx.FullName $resModels -Force
      Write-Host "[2/2] 已同步 $($onnx.Count) 个 ONNX 模型 -> resources/models（随 jar 交付）" -ForegroundColor Yellow
    } else {
      Write-Host "[2/2] sports-ai/models 下无 .onnx —— 运行时会回退规则编排" -ForegroundColor Yellow
    }
  } else {
    Write-Host "[2/2] 训练侧目录 sports-ai/models 不存在，跳过模型同步" -ForegroundColor Yellow
  }
  Set-Location "$root\sports-backend"
  .\mvnw.cmd clean package -DskipTests
  if ($LASTEXITCODE -ne 0) { Write-Host "[ERROR] Backend failed" -ForegroundColor Red; exit 1 }
  Write-Host "[2/2] Backend OK" -ForegroundColor Green
}

$jar = Join-Path $root "sports-backend\target\sports-3.1.3.jar"
if (Test-Path $jar) {
  # 清理根目录其它版本 jar（自动更新可能拉下不同版本号）：start.ps1 按版本号选最大，
  # 若残留比当前构建更新的 jar，会导致 build.ps1 后启动的仍是旧版更新包。
  $trash = Join-Path $root "_trash"
  $stale = @(Get-ChildItem -Path $root -Filter "sports-*.jar" -File | Where-Object { $_.Name -ne "sports-3.1.3.jar" })
  if ($stale.Count -gt 0) {
    if (-not (Test-Path $trash)) { New-Item -ItemType Directory -Force -Path $trash | Out-Null }
    foreach ($s in $stale) { Move-Item -Force $s.FullName $trash -ErrorAction SilentlyContinue }
  }
  Copy-Item $jar $root -Force
  $sizeMb = [math]::Round((Get-Item (Join-Path $root "sports-3.1.3.jar")).Length / 1MB, 1)
  Write-Host "[OUTPUT] sports-3.1.3.jar ($sizeMb MB)" -ForegroundColor Cyan
}

$elapsed = $timer.Elapsed.TotalSeconds.ToString("0.0")
Write-Host "=== Build Done ${elapsed}s ===" -ForegroundColor Green
Write-Host "Run .\start.ps1 to launch the server" -ForegroundColor Cyan
