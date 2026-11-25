[CmdletBinding()]
param(
    [Parameter(Mandatory = $true)]
    [ValidateSet('monolith', 'microservices')]
    [string]$Edition
)

$ErrorActionPreference = 'Stop'
$Root = Split-Path -Parent $PSScriptRoot
$Runtime = Join-Path $Root ".runtime/$Edition"
if (-not (Test-Path $Runtime)) { return }

Get-ChildItem -Path $Runtime -Filter '*.pid' | ForEach-Object {
    $processId = Get-Content $_.FullName -ErrorAction SilentlyContinue
    if ($processId) {
        Stop-Process -Id ([int]$processId) -Force -ErrorAction SilentlyContinue
    }
    Remove-Item $_.FullName -Force -ErrorAction SilentlyContinue
}
Write-Host "$Edition processes stopped."
