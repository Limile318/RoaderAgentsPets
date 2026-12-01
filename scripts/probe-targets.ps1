param(
    [string]$Opencode = "opencode",
    [string]$Codex = "codex"
)
$ErrorActionPreference = "Continue"
Write-Output "ROADERAGENT_TARGET_PROBE"
try { Write-Output ("codex=" + (& $Codex --version 2>&1 | Select-Object -First 1)) } catch { Write-Output "codex=unavailable" }
try { Write-Output ("opencode=" + (& $Opencode --version 2>&1 | Select-Object -First 1)) } catch { Write-Output "opencode=unavailable" }
try { Write-Output ("opencode_service=" + (& $Opencode service status 2>&1 | Select-Object -First 1)) } catch { Write-Output "opencode_service=unavailable" }
Write-Output ("codex_hooks=" + (Join-Path $env:USERPROFILE ".codex\hooks.json"))
Write-Output ("timestamp=" + (Get-Date).ToString("o"))
