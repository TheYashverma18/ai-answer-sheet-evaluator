"""
Builds dist/AI-Answer-Sheet-Evaluator-Mac.zip on any OS (made on Windows, used on macOS).

The zip contains:
  AI Answer Sheet Evaluator (Mac)/
    AI Answer Sheet Evaluator.app      double-clickable app with its own Java (Apple Silicon + Intel)
    Set API Key.command                double-click once, paste your Gemini key
    HOW-TO-INSTALL-MAC.txt             simple steps
    source/                            the project source code (for the viva)

Zip files made on Windows normally lose Unix permissions, which would make the app unable to
start on a Mac. So every entry gets its permissions set explicitly: launcher scripts and the
Java runtime's programs are executable (modes are copied from the Temurin .tar.gz archives).

Prerequisites (packaging/build-app.ps1 does the first two):
  target/answer-sheet-evaluator-*.jar and target/lib/  (mvnw package + dependency:copy-dependencies)
  target/fx-mac/ and target/fx-mac-aarch64/            (JavaFX jars for each Mac chip)

Usage: python -I packaging/make-mac-zip.py <jre-aarch64.tar.gz> <jre-x64.tar.gz>
"""
import glob
import os
import stat
import subprocess
import sys
import tarfile
import time
import zipfile

ROOT = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
APP = "AI Answer Sheet Evaluator"
TOP = APP + " (Mac)/"
BUNDLE = TOP + APP + ".app/Contents/"
RES = BUNDLE + "Resources/"

INFO_PLIST = """<?xml version="1.0" encoding="UTF-8"?>
<!DOCTYPE plist PUBLIC "-//Apple//DTD PLIST 1.0//EN" "http://www.apple.com/DTDs/PropertyList-1.0.dtd">
<plist version="1.0">
<dict>
    <key>CFBundleName</key><string>AI Answer Sheet Evaluator</string>
    <key>CFBundleDisplayName</key><string>AI Answer Sheet Evaluator</string>
    <key>CFBundleIdentifier</key><string>com.evaluator.answersheet</string>
    <key>CFBundleVersion</key><string>1.0.2</string>
    <key>CFBundleShortVersionString</key><string>1.0.2</string>
    <key>CFBundleExecutable</key><string>launcher</string>
    <key>CFBundleIconFile</key><string>app.icns</string>
    <key>CFBundlePackageType</key><string>APPL</string>
    <!-- The app starts with a script, so macOS can't see that it supports Apple Silicon. Without
         this it would start the app through Rosetta (Intel emulation). -->
    <key>LSArchitecturePriority</key><array><string>arm64</string><string>x86_64</string></array>
    <key>LSMinimumSystemVersion</key><string>11.0</string>
    <key>NSHighResolutionCapable</key><true/>
</dict>
</plist>
"""

# Started by macOS when the app is double-clicked. Picks the Java runtime for this Mac's chip.
LAUNCHER = """#!/bin/bash
# AI Answer Sheet Evaluator - macOS launcher.
RES="$(cd "$(dirname "$0")/../Resources" && pwd)"
cd "$RES" || exit 1
# Ask for the real chip: "uname -m" says x86_64 when macOS runs this script through Rosetta.
if [ "$(sysctl -n hw.optional.arm64 2>/dev/null)" = "1" ]; then ARCH=arm64; FX=mac-aarch64; else ARCH=x64; FX=mac; fi
# Apps opened from Finder don't see Terminal variables, so the key is kept in ~/.gemini_api_key
# (written by "Set API Key.command") and passed to the app as GEMINI_API_KEY.
if [ -z "$GEMINI_API_KEY" ] && [ -f "$HOME/.gemini_api_key" ]; then
    GEMINI_API_KEY="$(tr -d '[:space:]' < "$HOME/.gemini_api_key")"
    export GEMINI_API_KEY
fi
exec "$RES/runtime-$ARCH/bin/java" \\
    -Xdock:name="AI Answer Sheet Evaluator" -Xdock:icon="$RES/app.png" \\
    -cp "app/answer-sheet-evaluator.jar:app/lib/common/*:app/lib/$FX/*" \\
    com.evaluator.app.Launcher
"""

SET_KEY = """#!/bin/bash
# Double-click to save your Gemini API key for AI Answer Sheet Evaluator.
clear
echo "AI Answer Sheet Evaluator - Gemini API key"
echo "Each person uses their own free key: https://aistudio.google.com/apikey"
echo ""
read -r -p "Paste your key and press Enter: " KEY
KEY="$(echo "$KEY" | tr -d '[:space:]')"
if [ -z "$KEY" ]; then
    echo "No key entered. Nothing changed."
else
    printf '%s' "$KEY" > "$HOME/.gemini_api_key"
    chmod 600 "$HOME/.gemini_api_key"
    echo ""
    echo "Key saved. Quit the app if it is open, then open it again."
fi
echo ""
read -r -p "Press Enter to close this window." _
"""

HOW_TO = """AI ANSWER SHEET EVALUATOR - HOW TO INSTALL (Mac)
================================================

You do NOT need Java or any coding tools. Works on Apple Silicon (M1/M2/M3/M4) and Intel Macs,
macOS 11 or newer.

STEP 1 - Get your free Gemini API key (1 minute, once)
   Open https://aistudio.google.com/apikey, sign in with Google, click "Create API key", copy it.
   Use your OWN key, not someone else's: each key gets its own daily limit.

STEP 2 - Install
   1. Double-click the zip to unzip it.
   2. Drag "AI Answer Sheet Evaluator" into your Applications folder.

STEP 3 - Save your key
   Double-click "Set API Key.command", paste your key, press Enter.
   If macOS says it "cannot be opened" or "cannot verify the developer": see STEP 5, then try again.

STEP 4 - Open the app
   Open Applications > AI Answer Sheet Evaluator.

STEP 5 - Only the first time: allow the app (it is not from the App Store)
   macOS blocks apps from unknown developers the first time. If you see a warning:
     1. Click "Done" (or "OK").
     2. Open System Settings > Privacy & Security.
     3. Scroll down: next to "AI Answer Sheet Evaluator was blocked", click "Open Anyway".
     4. Confirm with your password / Touch ID, then click "Open".
   (On older macOS versions you can instead right-click the app > Open > Open.)
   Do the same for "Set API Key.command" if it is blocked.

FIRST USE
   1. Exams > New exam: details, question paper and answer key PDFs > "Save and generate rubric".
   2. Check the rubric > "Approve rubric".
   3. Batch > "Add PDFs..." (answer sheets, ideally named like 1RV23CS001_Asha_Rao.pdf) > Start.
   4. Review > open a sheet > check the marks > "Approve and generate PDF".
   5. Analytics > "Export marks to Excel".

GOOD TO KNOW
   - Free limit: about 20 AI requests per day per key; one sheet uses about (pages + 1) requests.
     When the limit is reached the batch pauses and continues by itself the next day.
   - Test with sample sheets, not real students' sheets: the free tier may use uploaded data
     to improve Google's models.
   - To change your key: double-click "Set API Key.command" again.
   - Your exams and grades are stored in your home folder, in "AnswerSheetEvaluator".
     Settings > "Backup now" saves them to a zip.
   - To uninstall: drag the app from Applications to the Bin.

The "source" folder contains the full code (for the viva). See source/README.md.
"""

EXCLUDED_DIRS = {"target", ".git", "dist", ".idea", ".vscode"}
EXCLUDED_FILES = {"config.properties"}


class MacZip:
    """Writes a zip whose entries carry Unix permissions (so macOS keeps the executable bit)."""

    def __init__(self, path):
        self.zip = zipfile.ZipFile(path, "w", zipfile.ZIP_DEFLATED, compresslevel=6)
        self.dirs = set()

    def _dir(self, name):
        parts = name.rstrip("/").split("/")[:-1]
        for i in range(1, len(parts) + 1):
            d = "/".join(parts[:i]) + "/"
            if d not in self.dirs:
                self.dirs.add(d)
                info = zipfile.ZipInfo(d, time.localtime()[:6])
                info.create_system = 3                       # Unix, so the mode is honoured
                info.external_attr = (stat.S_IFDIR | 0o755) << 16
                self.zip.writestr(info, b"")

    def add_bytes(self, name, data, mode=0o644):
        self._dir(name)
        info = zipfile.ZipInfo(name, time.localtime()[:6])
        info.create_system = 3
        info.external_attr = (stat.S_IFREG | mode) << 16
        info.compress_type = zipfile.ZIP_DEFLATED
        self.zip.writestr(info, data)

    def add_file(self, name, path, mode=0o644):
        with open(path, "rb") as f:
            self.add_bytes(name, f.read(), mode)

    def add_tree(self, prefix, folder):
        for base, dirs, files in os.walk(folder):
            dirs[:] = sorted(d for d in dirs if d not in EXCLUDED_DIRS)
            for f in sorted(files):
                if f in EXCLUDED_FILES or f.endswith(".log"):
                    continue
                full = os.path.join(base, f)
                rel = os.path.relpath(full, folder).replace(os.sep, "/")
                mode = 0o755 if f in ("mvnw",) or f.endswith(".sh") else 0o644
                self.add_file(prefix + rel, full, mode)

    def add_jre(self, prefix, tar_path):
        """Copies Contents/Home of a Temurin macOS JRE archive, keeping each file's permissions."""
        with tarfile.open(tar_path) as tar:
            for m in tar.getmembers():
                marker = "/Contents/Home/"
                if marker not in m.name or not m.isfile():
                    continue
                rel = m.name.split(marker, 1)[1]
                self.add_bytes(prefix + rel, tar.extractfile(m).read(), m.mode & 0o777)

    def close(self):
        self.zip.close()


def main():
    if len(sys.argv) != 3:
        sys.exit(__doc__)
    jre_arm, jre_x64 = sys.argv[1], sys.argv[2]
    os.chdir(ROOT)
    jar = [j for j in glob.glob("target/answer-sheet-evaluator-*.jar") if "sources" not in j and "tests" not in j]
    common = [j for j in glob.glob("target/lib/*.jar") if not os.path.basename(j).startswith("javafx-")]
    fx = {p: glob.glob(f"target/fx-{p}/*.jar") for p in ("mac", "mac-aarch64")}
    if not jar or not common or not all(fx.values()):
        sys.exit("Build output missing: run packaging/build-app.ps1 and fetch target/fx-mac* first.")

    os.makedirs("dist", exist_ok=True)
    out = os.path.join("dist", "AI-Answer-Sheet-Evaluator-Mac.zip")
    z = MacZip(out)
    z.add_bytes(BUNDLE + "Info.plist", INFO_PLIST.encode())
    z.add_bytes(BUNDLE + "MacOS/launcher", LAUNCHER.encode(), 0o755)
    z.add_file(RES + "app.icns", "packaging/app.icns")
    z.add_file(RES + "app.png", "src/main/resources/icons/app-256.png")
    z.add_file(RES + "app/answer-sheet-evaluator.jar", jar[0])
    for j in common:
        z.add_file(RES + "app/lib/common/" + os.path.basename(j), j)
    for platform, jars in fx.items():
        for j in jars:
            z.add_file(RES + f"app/lib/{platform}/" + os.path.basename(j), j)
    z.add_tree(RES + "sample-data/", "sample-data")
    z.add_jre(RES + "runtime-arm64/", jre_arm)
    z.add_jre(RES + "runtime-x64/", jre_x64)
    z.add_bytes(TOP + "Set API Key.command", SET_KEY.encode(), 0o755)
    z.add_bytes(TOP + "HOW-TO-INSTALL-MAC.txt", HOW_TO.encode())
    # Only files committed to git, so local notes, settings and logs never end up in the zip.
    for f in subprocess.check_output(["git", "ls-files", "-z"], text=True, encoding="utf-8").split("\0"):
        if f and os.path.isfile(f):
            z.add_file(TOP + "source/" + f, f, 0o755 if f == "mvnw" else 0o644)
    z.close()
    print(f"Done: {out} ({os.path.getsize(out) / 1024 / 1024:.1f} MB)")


if __name__ == "__main__":
    main()
