#!/usr/bin/env bash
# liteBlue - installer launcher (Linux). Same scripts as install.bat, run by PowerShell 7.
# report.sh comes through here too ("install.sh report").
set -u
cd "$(dirname "$0")/.." || exit 1
if ! command -v pwsh >/dev/null; then
    echo 'liteBlue needs PowerShell 7 (pwsh):'
    echo 'https://learn.microsoft.com/powershell/scripting/install/installing-powershell-on-linux'
    exit 1
fi
# What the scripts expect from Windows: a private temp folder, and the names they hide in logs and reports.
TEMP=$(mktemp -d) || exit 1
trap 'rm -rf "$TEMP"' EXIT
export TEMP USERPROFILE="$HOME" USERNAME="$(id -un)" COMPUTERNAME="$(uname -n)"
pwsh -NoProfile -File "scripts/${1:-install}.ps1"
