# liteBlue - problem report (Windows). Run via report.bat.
# Collects what helps to find a problem into ONE text file next to report.bat: the last installer log and
# facts about the handheld (firmware, app versions, Home app, helper, RetroArch hotkeys, ROMs folder counts).
# READ-ONLY: nothing on the handheld is changed. No serial numbers, no Wi-Fi or account data, no game names,
# no launcher data (it holds the scraper login). The SD card ID and this PC's user / computer name are hidden.
. (Join-Path $PSScriptRoot 'common.ps1')

$out = New-Object System.Collections.ArrayList
function Add-Line([string]$s = '') { [void]$out.Add($s) }
function Add-Section([string]$t) { Add-Line; Add-Line "==== $t ====" }
function Add-Lines($lines) { foreach ($l in @($lines)) { Add-Line "  $l" } }
function Get-Sh([string]$cmd) { return @(Invoke-Adb shell $cmd -AllowFail | Where-Object { $_ -ne $null }) }

try { $Host.UI.RawUI.ForegroundColor = $TextColor } catch { }
try { Clear-Host } catch { }
Write-Host ''
Write-Host $BannerLogo -ForegroundColor Cyan
Write-Host '    liteBlue  -  problem report' -ForegroundColor DarkCyan
Write-Host ''
Write-Host '    Makes one text file to attach when you ask for help. It only reads, it changes nothing.'
Write-Host '    No serial numbers, accounts, Wi-Fi or game names; your SD card ID and PC name are hidden.' -ForegroundColor DarkCyan

Add-Line 'liteBlue - problem report'
Add-Line "Made:    $(Get-Date -Format 'yyyy-MM-dd HH:mm')"
Add-Line "Patch:   $PatchVersion ($PatchLabel)"
Add-Line "Windows: $([Environment]::OSVersion.VersionString)"

# ---- the handheld (optional: without it, the report has the installer log only)
$adb = Join-Path $Root 'tools\platform-tools\adb.exe'
$connected = $false
if (Test-Path $adb) {
    $script:Adb = $adb
    $script:ExpectOffline = $true   # no "plug it back in" waiting inside Invoke-Adb
    while ($true) {
        $st = "$(Invoke-Adb get-state -AllowFail | Select-Object -First 1)".Trim()
        if ($st -eq 'device') { $connected = $true; break }
        Write-Host ''
        if ($st -match 'unauthorized') { Write-Host '    Tap Allow on the handheld ("Allow USB debugging?").' -ForegroundColor Cyan }
        else { Write-Host '    Handheld not found: plug it in (USB debugging on, screen unlocked).' -ForegroundColor Cyan }
        if (-not (Confirm-YesNo 'Try again?' 'n for a report without the handheld')) { break }
    }
} else {
    Write-Host ''
    Write-Host '    No ADB in tools\ (install.bat downloads it): the report has the installer log only.' -ForegroundColor Cyan
}

if ($connected) {
    Write-Host ''
    Write-Host '    Reading the handheld ...'
    Add-Section 'Handheld'
    foreach ($p in 'ro.product.model', 'ro.build.display.id', 'ro.build.date', 'ro.boot.flash.locked', 'ro.boot.verifiedbootstate', 'ro.boot.slot_suffix') {
        Add-Line ("  {0,-28} {1}" -f $p, (Get-Prop $p))
    }
    Add-Lines (Get-Sh 'df -h /data /sdcard 2>/dev/null')
    Add-Line "  uptime: $(Get-Sh 'uptime' | Select-Object -First 1)"

    Add-Section 'liteBlue markers'
    foreach ($k in 'liteblue_version', 'liteblue_look', 'liteblue_cores', 'liteblue_mali', 'liteblue_hotkeys', 'liteblue_melon', 'liteblue_ps2pad', 'liteblue_dolphin', 'liteblue_busy', 'liteblue_pictures', 'liteblue_adb_verify_prev') {
        Add-Line ("  {0,-26} {1}" -f $k, "$(Get-Sh "settings get global $k" | Select-Object -First 1)".Trim())
    }

    Add-Section 'Apps'
    $pk = Get-InstalledPackages
    $appList = [ordered]@{ 'frontBlue (launcher)' = $LauncherPkg; RetroArch = $RaPkg; ARMSX2 = 'com.armsx2'; melonDS = $MelonPkg; Dolphin = $DolphinPkg
                           'Material Files' = $FilesPkg; 'liteBlue helper' = $HelperPkg; 'Anbernic Control' = 'com.anbernic.control'
                           'launcher3 (stock Home)' = 'com.android.launcher3'; 'Anbernic AI' = 'com.anbernic.ai'
                           'RG Home' = 'com.anbernic.home'; 'RetroGame carousel' = 'com.ylm.launcher'; NeoStation = $NsPkg }
    foreach ($n in $appList.Keys) {
        $p = $appList[$n]
        $v = if ($pk -contains $p) { $x = Get-AppVersion $p; if ($x) { $x } else { 'installed' } } else { '-- not installed --' }
        Add-Line ("  {0,-24} {1}" -f $n, $v)
    }
    Add-Line "  packages in total: $($pk.Count)"

    Add-Section 'Home screen'
    Add-Lines (Get-Sh "dumpsys role 2>/dev/null | grep -A3 'android.app.role.HOME' | grep -i holders")
    Add-Lines (Get-Sh 'cmd package resolve-activity --brief -a android.intent.action.MAIN -c android.intent.category.HOME 2>/dev/null | tail -1')

    Add-Line "  system pictures: $(Get-Sh "ls $LauncherFiles/art/systems 2>/dev/null | wc -l" | Select-Object -First 1), logos: $(Get-Sh "ls $LauncherFiles/art/logos 2>/dev/null | wc -l" | Select-Object -First 1)"
    Add-Line "  file access: $(Get-Sh "appops get $LauncherPkg MANAGE_EXTERNAL_STORAGE" | Select-Object -First 1)"

    Add-Section 'Helper (side button, Home double-tap)'
    $bound = Get-Sh "dumpsys accessibility 2>/dev/null | grep -c 'liteBlue side button'" | Select-Object -First 1
    Add-Line "  running: $(if ("$bound" -match '^[1-9]') { 'yes' } else { 'NO' })"
    Add-Line "  enabled services: $(Get-Sh 'settings get secure enabled_accessibility_services' | Select-Object -First 1)"

    Add-Section 'Android settings'
    foreach ($s in 'secure navigation_mode', 'system show_navigationbar', 'system accelerometer_rotation', 'system user_rotation',
                   'system screen_off_timeout', 'secure ui_night_mode', 'global verifier_verify_adb_installs') {
        $ns, $k = $s -split ' '
        Add-Line ("  {0,-38} {1}" -f $s, "$(Get-Sh "settings get $ns $k" | Select-Object -First 1)".Trim())
    }
    Add-Lines (Get-Sh "dumpsys window 2>/dev/null | grep -m2 -E 'mFixedToUserRotation|mRotation='")

    Add-Section 'RetroArch settings (selected)'
    $raKeys = 'video_driver|video_shader_enable|input_enable_hotkey_btn|input_save_state_btn|input_load_state_btn|input_hold_fast_forward_btn|' +
              'input_toggle_fast_forward_btn|input_screenshot_btn|input_state_slot_increase_btn|input_menu_toggle_btn|input_menu_toggle_gamepad_combo|' +
              'joypad_autoconfig_dir|settings_show_input|input_overlay_enable|input_player1_analog_dpad_mode|menu_swap_ok_cancel_buttons|' +
              'bundle_assets_extract_last_version|config_save_on_exit|libretro_directory|system_directory'
    Add-Lines (Get-Sh "grep -E '^($raKeys) = ' $RaCfg 2>/dev/null")
    $prof = (Get-Sh "cat '$RaProfileDir/android/retrogame_joypad.cfg' 2>/dev/null") -contains 'input_menu_toggle_btn = "4"'
    Add-Line "  RG406V controller profile: $(if ($prof) { 'present' } else { 'MISSING' })"
    Add-Line '  per-system files (config folder):'
    Add-Lines (Get-Sh "cd /sdcard/RetroArch/config 2>/dev/null && ls -1 */* 2>/dev/null | head -80")

    Add-Section 'ARMSX2'
    Add-Lines (Get-Sh "ls -la $Armsx2Files/bios 2>/dev/null | awk '{print `$5, `$NF}'")
    Add-Line "  settings mirror: $(Get-Sh "[ -s $Armsx2Files/armsx2-settings.json ] && echo present || echo none" | Select-Object -First 1)"

    Add-Section 'Games folder (folder names and how many files; no game names)'
    $roms = Find-RomsFolder
    if ($roms) {
        Add-Line "  ROMs folder: $($roms.Path) ($(if ($roms.OnCard) { 'SD card' } else { 'internal storage' }))"
        $c = Get-RomsFolderCounts $roms
        foreach ($k in ($c.Keys | Sort-Object)) { Add-Line ("    {0,-22} {1}" -f $k, $c[$k]) }
        $bios = $c.Keys | Where-Object { $_ -ieq 'BIOS' } | Select-Object -First 1
        if ($bios) {
            Add-Line '  BIOS files (names and sizes):'
            Add-Lines (Get-Sh "cd '$($roms.Path)/$bios' && find . -type f ! -name '.*' -exec stat -c '%s %n' {} + 2>/dev/null | head -100")
        }
    } else { Add-Line '  No ROMs folder found (SD card top level or internal storage).' }

    Add-Section 'Recent app crashes (Android crash log)'
    Add-Lines (Get-Sh 'logcat -d -b crash -t 120 2>/dev/null')
}

# ---- the last installer log (already has this PC's names taken out)
Add-Section 'Last installer log'
$last = Get-ChildItem -Path $LogDir -Filter 'install_*.log' -ErrorAction SilentlyContinue | Sort-Object LastWriteTime | Select-Object -Last 1
if ($last) { Add-Line "  $($last.Name)"; Add-Line; foreach ($l in [IO.File]::ReadAllLines($last.FullName)) { Add-Line $l } }
else { Add-Line '  No installer log found in the logs folder.' }

# ---- hide what identifies the user, then save
$text = ($out -join "`r`n") + "`r`n"
# PowerShell's log header (older logs still have it): Windows user, PC name, command line, process ID.
$text = [regex]::Replace($text, '(?m)^(Username|RunAs User|Machine|Host Application|Process ID):.*\r?\n', '')
$text = [regex]::Replace($text, '\b[0-9A-Fa-f]{4}-[0-9A-Fa-f]{4}\b', '<sdcard>')
if ($env:USERPROFILE) { $text = $text.Replace($env:USERPROFILE, '%USERPROFILE%') }
foreach ($v in @($env:USERNAME, $env:COMPUTERNAME)) {
    if ($v -and $v.Length -ge 3) { $text = [regex]::Replace($text, [regex]::Escape($v), '<hidden>', 'IgnoreCase') }
}
$file = Join-Path $Root ("liteBlue-report_{0}.txt" -f (Get-Date -Format 'yyyyMMdd_HHmm'))
[IO.File]::WriteAllText($file, $text, (New-Object Text.UTF8Encoding $false))

Write-Host ''
Write-Ok "Report saved: $(Split-Path $file -Leaf)"
Write-Host '    Attach this file to your post (Reddit or GitHub). Have a quick look first if you like:'
Write-Host '    it is plain text.' -ForegroundColor DarkCyan
if (-not $connected) { Write-Host '    (Without the handheld: for a full report, plug it in and run report.bat again.)' -ForegroundColor Cyan }
Write-Host ''
try { Start-Process explorer.exe "/select,`"$file`"" } catch { }
