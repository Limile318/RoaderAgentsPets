param(
    [string]$Repo = (Resolve-Path (Join-Path $PSScriptRoot "..")).Path,
    [string]$Link = (Join-Path $env:LOCALAPPDATA "RoaderAgentBuildLink"),
    [switch]$Dist
)
$ErrorActionPreference = "Stop"
if (-not (Test-Path $Link)) {
    cmd /c mklink /J "$Link" "$Repo" | Out-Null
    if ($LASTEXITCODE -ne 0) { throw "Cannot create directory junction: $Link" }
}
else {
    $item = Get-Item $Link
    $target = $item.Target
    if ($target -and ($target -notcontains $Repo)) {
        throw "Junction points elsewhere: $Link -> $target ; remove it and retry"
    }
}
Push-Location $Link
try {
    & .\gradlew.bat test --console=plain
    if ($LASTEXITCODE -ne 0) { exit $LASTEXITCODE }
    if ($Dist) {
        & .\gradlew.bat dist --console=plain
        exit $LASTEXITCODE
    }
    exit 0
}
finally {
    Pop-Location
}
