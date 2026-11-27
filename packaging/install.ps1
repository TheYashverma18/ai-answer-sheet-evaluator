# ---------------------------------------------------------------------------------------------
# Installs AI Answer Sheet Evaluator from a ready-built folder (the unzipped release).
# No Java or admin rights needed: the folder already contains its own Java runtime.
#   - copies the app to %LOCALAPPDATA%\Programs\AI Answer Sheet Evaluator
#   - asks for your Gemini API key (saved as the GEMINI_API_KEY variable for your Windows account)
#   - creates "AI Answer Sheet Evaluator" shortcuts on the Desktop and in the Start menu
# Your data (exams, grades) lives in %USERPROFILE%\AnswerSheetEvaluator and is never touched.
# ---------------------------------------------------------------------------------------------
param(
    [string]$InstallDir = (Join-Path $env:LOCALAPPDATA "Programs\AI Answer Sheet Evaluator"),
    [switch]$KeepKey,     # don't ask about the API key (used for unattended updates)
    [switch]$NoShortcuts  # don't create shortcuts (used for testing an install in another folder)
)
$ErrorActionPreference = "Stop"
$AppName = "AI Answer Sheet Evaluator"
$Source = $PSScriptRoot      # the release folder this script sits in

foreach ($needed in @("app\answer-sheet-evaluator.jar", "runtime\bin\javaw.exe", "app.ico")) {
    if (-not (Test-Path (Join-Path $Source $needed))) {
        throw "This folder is incomplete ($needed is missing). Unzip the whole file first, then run Install.bat."
    }
}

# The installed copy must not be running (its files would be locked).
$running = Get-Process javaw, java -ErrorAction SilentlyContinue |
        Where-Object { $_.Path -and $_.Path.StartsWith($InstallDir, [StringComparison]::OrdinalIgnoreCase) }
if ($running) { throw "Please close $AppName first, then run Install.bat again." }

Write-Host "Installing $AppName to $InstallDir ..." -ForegroundColor Cyan
if (-not ($Source.TrimEnd('\') -ieq $InstallDir.TrimEnd('\'))) {
    New-Item -ItemType Directory -Force $InstallDir | Out-Null
    foreach ($old in @("app", "runtime", "sample-data")) {
        Remove-Item -Recurse -Force (Join-Path $InstallDir $old) -ErrorAction SilentlyContinue
    }
    foreach ($item in @("app", "runtime", "sample-data", "app.ico")) {
        Copy-Item -Recurse -Force (Join-Path $Source $item) (Join-Path $InstallDir $item)
    }
}

# Gemini API key ---------------------------------------------------------------------------------
Write-Host ""
$current = [Environment]::GetEnvironmentVariable("GEMINI_API_KEY", "User")
if ($KeepKey) { $key = $null } else {
Write-Host "Gemini API key" -ForegroundColor Cyan
Write-Host "  Each person uses their own free key: https://aistudio.google.com/apikey"
if ($current) {
    $key = Read-Host "  A key is already saved. Press Enter to keep it, or paste a new key"
} else {
    $key = Read-Host "  Paste your key and press Enter (or just press Enter to add it later)"
}
}
if ($key -and $key.Trim()) {
    # Saved for your Windows account only; the app reads it when you open it from the shortcut.
    [Environment]::SetEnvironmentVariable("GEMINI_API_KEY", $key.Trim(), "User")
    Write-Host "  Key saved." -ForegroundColor Green
} elseif (-not $current) {
    Write-Host "  No key yet. The app will open but cannot grade until you run Install.bat again with a key." -ForegroundColor Yellow
}

# Shortcuts --------------------------------------------------------------------------------------
if (-not $NoShortcuts) {
$shell = New-Object -ComObject WScript.Shell
$startMenu = Join-Path $env:APPDATA "Microsoft\Windows\Start Menu\Programs"
foreach ($folder in @([Environment]::GetFolderPath("Desktop"), $startMenu)) {
    $lnk = $shell.CreateShortcut((Join-Path $folder "$AppName.lnk"))
    $lnk.TargetPath = Join-Path $InstallDir "runtime\bin\javaw.exe"      # javaw = no console window
    $lnk.Arguments = '-cp "app\answer-sheet-evaluator.jar;app\lib\*" com.evaluator.app.Launcher'
    $lnk.WorkingDirectory = $InstallDir
    $lnk.IconLocation = (Join-Path $InstallDir "app.ico") + ",0"
    $lnk.Description = "Grade handwritten answer sheets with AI"
    $lnk.Save()
}
}

Write-Host ""
Write-Host "Done! Open '$AppName' from your Desktop or the Start menu." -ForegroundColor Green
