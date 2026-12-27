@echo off
chcp 65001 > nul 2>&1
rem 统一走 start.ps1：启动前自动检查并拉取 GitHub Release 最新版本（可用 -NoUpdate 跳过）
cd /d "%~dp0"
powershell -NoProfile -ExecutionPolicy Bypass -File "%~dp0start.ps1" %*
