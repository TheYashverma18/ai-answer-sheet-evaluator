# ---------------------------------------------------------------------------------------------
# Builds the ready-to-install app folder: target\release\AI Answer Sheet Evaluator\
#   app\          the app jar and its libraries
#   runtime\      a private copy of Java 21 (so users need no Java)
#   sample-data\  sample exam and sheets
#   app.ico, Install.bat, install.ps1
# Needs a JDK 21 on this machine (JAVA_HOME or java on the PATH).
# ---------------------------------------------------------------------------------------------
param([string]$JavaHome = $env:JAVA_HOME)
$ErrorActionPreference = "Stop"
$Root = Split-Path -Parent $PSScriptRoot
Set-Location $Root

if (-not $JavaHome -or -not (Test-Path (Join-Path $JavaHome "bin\javaw.exe"))) {
    $java = Get-Command java -ErrorAction SilentlyContinue
    if ($java) { $JavaHome = Split-Path -Parent (Split-Path -Parent $java.Source) }
}
if (-not $JavaHome -or -not (Test-Path (Join-Path $JavaHome "bin\javaw.exe"))) {
    throw "Java 21 was not found. Install a JDK 21 (e.g. Eclipse Temurin 21) or set JAVA_HOME."
}
$env:JAVA_HOME = $JavaHome

Write-Host "==> Building (first time can take a few minutes)" -ForegroundColor Cyan
& .\mvnw.cmd -q -B -DskipTests package
if ($LASTEXITCODE -ne 0) { throw "Build failed." }
Remove-Item -Recurse -Force target\lib -ErrorAction SilentlyContinue
& .\mvnw.cmd -q -B dependency:copy-dependencies -DincludeScope=runtime -DoutputDirectory=target/lib
if ($LASTEXITCODE -ne 0) { throw "Copying libraries failed." }
$jar = Get-ChildItem target\answer-sheet-evaluator-*.jar | Where-Object { $_.Name -notmatch "sources|tests" } | Select-Object -First 1

$out = Join-Path $Root "target\release\AI Answer Sheet Evaluator"
Write-Host "==> Assembling $out" -ForegroundColor Cyan
Remove-Item -Recurse -Force $out -ErrorAction SilentlyContinue
New-Item -ItemType Directory -Force (Join-Path $out "app\lib") | Out-Null
Copy-Item $jar.FullName (Join-Path $out "app\answer-sheet-evaluator.jar")
Copy-Item target\lib\*.jar (Join-Path $out "app\lib")
Copy-Item -Recurse sample-data (Join-Path $out "sample-data")
Copy-Item packaging\app.ico (Join-Path $out "app.ico")
Copy-Item packaging\install.ps1 (Join-Path $out "install.ps1")
Copy-Item packaging\Install-release.bat (Join-Path $out "Install.bat")
Copy-Item -Recurse $JavaHome (Join-Path $out "runtime")
Write-Host "Built: $out"
