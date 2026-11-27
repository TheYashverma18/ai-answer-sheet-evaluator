# ---------------------------------------------------------------------------------------------
# Makes the zip to send to the group: dist\AI-Answer-Sheet-Evaluator.zip
#   AI Answer Sheet Evaluator\
#     HOW-TO-INSTALL.txt   simple steps
#     Install.bat          one double-click install (asks for the API key)
#     app\ runtime\ sample-data\ app.ico install.ps1
#     source\              the full project source code (for the viva), without build output
# ---------------------------------------------------------------------------------------------
$ErrorActionPreference = "Stop"
$Root = Split-Path -Parent $PSScriptRoot
Set-Location $Root

& (Join-Path $PSScriptRoot "build-app.ps1")
$release = Join-Path $Root "target\release\AI Answer Sheet Evaluator"
Copy-Item packaging\HOW-TO-INSTALL.txt (Join-Path $release "HOW-TO-INSTALL.txt")

Write-Host "==> Adding the source code" -ForegroundColor Cyan
$src = Join-Path $release "source"
# robocopy: copy the project without build output, git data, local settings or logs.
robocopy $Root $src /E /NFL /NDL /NJH /NJS /NP `
    /XD (Join-Path $Root "target") (Join-Path $Root ".git") (Join-Path $Root "dist") (Join-Path $Root ".idea") `
    /XF config.properties *.log | Out-Null
if ($LASTEXITCODE -ge 8) { throw "Copying the source failed (robocopy code $LASTEXITCODE)." }

Write-Host "==> Zipping (this takes a minute)" -ForegroundColor Cyan
New-Item -ItemType Directory -Force dist | Out-Null
$zip = Join-Path $Root "dist\AI-Answer-Sheet-Evaluator.zip"
Remove-Item -Force $zip -ErrorAction SilentlyContinue
Compress-Archive -Path $release -DestinationPath $zip -CompressionLevel Optimal
$mb = [math]::Round((Get-Item $zip).Length / 1MB, 1)
Write-Host "Done: $zip ($mb MB)" -ForegroundColor Green
