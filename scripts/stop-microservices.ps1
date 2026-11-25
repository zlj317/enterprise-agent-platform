# 兼容实现文档中的停止命令；公共实现位于 stop-local.ps1。
& (Join-Path $PSScriptRoot 'stop-local.ps1') -Edition microservices
if (-not $?) { exit 1 }
