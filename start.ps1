# ⚠️ 参数名不能叫 $Host：它是 PowerShell 的只读内置变量，`param([string]$Host = "")`
#    连「默认值绑定」都会抛「无法覆盖变量 Host，因为它是只读变量或常量」，
#    于是整段脚本体从不执行 —— 表现为「双击/运行 start.ps1 毫无反应、也不报错」。
#    改用 $BindHost，并用 [Alias("Host")] 保住 `.\start.ps1 -Port 8899 -Host ::` 的既有用法。
param(
  [int]$Port = -1,
  [Alias("Host")][string]$BindHost = "",
  [switch]$NoUpdate,
  [Parameter(ValueFromRemainingArguments = $true)][string[]]$JavaArgs
)

try { [Console]::OutputEncoding = [System.Text.Encoding]::UTF8 } catch {}

$root = $PSScriptRoot
Set-Location $root

# ---------- 版本比较（仅升不降，避免把本地新版本回退到旧 Release） ----------
function Compare-Version([string]$a, [string]$b) {
  $pa = ($a -replace '^[vV]', '' -replace '-.*$', '') -split '\.'
  $pb = ($b -replace '^[vV]', '' -replace '-.*$', '') -split '\.'
  $n = [Math]::Max($pa.Length, $pb.Length)
  for ($i = 0; $i -lt $n; $i++) {
    $x = 0; $y = 0
    if ($i -lt $pa.Length) { [int]::TryParse(($pa[$i] -replace '[^0-9]', ''), [ref]$x) | Out-Null }
    if ($i -lt $pb.Length) { [int]::TryParse(($pb[$i] -replace '[^0-9]', ''), [ref]$y) | Out-Null }
    if ($x -gt $y) { return 1 }
    if ($x -lt $y) { return -1 }
  }
  return 0
}

function Get-JarVersion([string]$name) {
  if ($name -match '^sports-(\d+(?:\.\d+)*)\.jar$') { return $Matches[1] }
  return '0.0.0'
}

# 动态发现根目录 jar（自动更新后版本号会变，不再写死文件名）
$jars = @(Get-ChildItem -Path $root -Filter 'sports-*.jar' -File -ErrorAction SilentlyContinue |
  Where-Object { $_.Name -notmatch 'sources|javadoc' })
if ($jars.Count -eq 0) {
  Write-Host "[ERROR] JAR not found, run .\build.ps1 first" -ForegroundColor Red
  exit 1
}
$best = $null
foreach ($j in $jars) {
  if ($null -eq $best -or (Compare-Version (Get-JarVersion $j.Name) (Get-JarVersion $best.Name)) -gt 0) { $best = $j }
}
$script:jar = $best.FullName
$jar = $script:jar

# ---------- 启动前自动到 GitHub Release 拉取最新版本 ----------
function Invoke-AutoUpdate {
  $cfg = Join-Path $root "data\app-config.json"
  if (Test-Path $cfg) {
    try {
      $c = Get-Content $cfg -Raw | ConvertFrom-Json
      if ($null -ne $c.autoUpdate -and -not [bool]$c.autoUpdate) {
        Write-Host "[update] 自动更新已关闭（data/app-config.json autoUpdate=false）" -ForegroundColor Gray
        return
      }
    } catch {}
  }

  $api = if ($env:SPORTS_UPDATE_API_URL) { $env:SPORTS_UPDATE_API_URL } else {
    'https://api.github.com/repos/HerryABU/SmartSportsArrange/releases/latest'
  }
  try {
    $rel = Invoke-RestMethod -Uri $api -TimeoutSec 12 -UseBasicParsing `
      -Headers @{ 'User-Agent' = 'SmartSportsArrange-Updater'; 'Accept' = 'application/vnd.github+json' }
    $tag = [string]$rel.tag_name
    $remote = $tag -replace '^[vV]', '' -replace '-.*$', ''
    $local = Get-JarVersion (Split-Path $script:jar -Leaf)
    if (-not $remote -or (Compare-Version $remote $local) -le 0) {
      Write-Host "[update] 已是最新版本 v$local（GitHub: $tag）" -ForegroundColor Gray
      return
    }
    $assets = @($rel.assets)
    $asset = @($assets | Where-Object { $_.name -eq "sports-$remote.jar" })[0]
    if (-not $asset) {
      $asset = @($assets | Where-Object { $_.name -like '*.jar' -and $_.name -notmatch 'sources|javadoc' })[0]
    }
    if (-not $asset) { Write-Host "[update] Release $tag 无 jar 附件，跳过" -ForegroundColor Yellow; return }

    $updates = Join-Path $root "data\updates"
    if (-not (Test-Path $updates)) { New-Item -ItemType Directory -Force -Path $updates | Out-Null }
    $target = Join-Path $updates $asset.name
    $expected = [long]$asset.size
    if (-not (Test-Path $target) -or ($expected -gt 0 -and (Get-Item $target).Length -ne $expected)) {
      Write-Host "[update] 发现新版本 v$remote，正在下载 $($asset.name) ..." -ForegroundColor Cyan
      $tmp = "$target.part"
      $oldProgress = $ProgressPreference
      $ProgressPreference = 'SilentlyContinue'
      try {
        Invoke-WebRequest -Uri $asset.browser_download_url -OutFile $tmp -TimeoutSec 600 -UseBasicParsing `
          -Headers @{ 'User-Agent' = 'SmartSportsArrange-Updater' }
      } finally { $ProgressPreference = $oldProgress }
      if ($expected -gt 0 -and (Get-Item $tmp).Length -ne $expected) {
        throw "下载文件大小校验失败（期望 $expected，实际 $((Get-Item $tmp).Length)）"
      }
      Move-Item -Force $tmp $target
    }

    $backup = Join-Path $updates "backup"
    if (-not (Test-Path $backup)) { New-Item -ItemType Directory -Force -Path $backup | Out-Null }
    Copy-Item -LiteralPath $script:jar -Destination (Join-Path $backup (Split-Path $script:jar -Leaf)) -Force
    $newJar = Join-Path $root $asset.name
    Move-Item -Force $target $newJar
    if ($newJar -ne $script:jar -and (Test-Path $script:jar)) { Remove-Item -LiteralPath $script:jar -Force }
    $script:jar = $newJar
    $jar = $newJar
    Write-Host "[update] 已自动更新到 v$remote（旧版备份在 data\updates\backup）" -ForegroundColor Green
  } catch {
    Write-Host "[update] 自动检查/拉取更新失败（不影响启动）：$($_.Exception.Message)" -ForegroundColor Yellow
  }
}

if (-not $NoUpdate) { Invoke-AutoUpdate }

# 端口解析：-Port 参数 > data/app-config.json > 默认 8080
if ($Port -lt 0) {
  $cfg = Join-Path $root "data\app-config.json"
  if (Test-Path $cfg) {
    try {
      $c = Get-Content $cfg -Raw | ConvertFrom-Json
      if ($null -ne $c.port -and [int]$c.port -gt 0) { $Port = [int]$c.port }
    } catch {}
  }
}
if ($Port -lt 0) { $Port = 8080 }

# 仅当端口被显式解析（-Port 参数 / app-config.json）时才作为命令行注入；
# 兜底 8080 交给 jar 内部优先级链（OS 环境变量 > .env SERVER_PORT > 默认），否则会压住 .env。
$extra = @()
if ($Port -gt 0) { $extra += @("--app.port=$Port") }
if ($BindHost -ne "") { $extra += @("--app.host=$BindHost") }
if ($JavaArgs) { $extra += @($JavaArgs) }

if ($Port -gt 0) {
  Write-Host "=== Starting on port $Port ($(if ($BindHost -ne '') { "host $BindHost" } else { 'all interfaces' })) ===" -ForegroundColor Green
  Write-Host "    Open: http://localhost:$Port" -ForegroundColor Cyan
} else {
  Write-Host "=== Port: following OS env / .env SERVER_PORT (default 8080) ===" -ForegroundColor Green
}
Write-Host ""
java -jar $jar @extra
