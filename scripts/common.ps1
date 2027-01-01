# liteBlue - shared helpers (Windows PowerShell 5.1+)
$ErrorActionPreference = 'Stop'
$ProgressPreference = 'SilentlyContinue'   # makes Invoke-WebRequest much faster
[Net.ServicePointManager]::SecurityProtocol = [Net.SecurityProtocolType]::Tls12

$Root        = Split-Path -Parent $PSScriptRoot
$AppsFile    = Join-Path $Root 'apps.txt'
$DownloadDir = Join-Path $Root 'downloads'
$LocalApkDir = Join-Path $Root 'apks'
$LogDir      = Join-Path $Root 'logs'
# Linux: PowerShell 7, started by Linux/install.sh. ($IsLinux doesn't exist in Windows PowerShell 5.1, so it counts as false there.)
$AdbPath     = Join-Path $Root $(if ($IsLinux) { 'tools/platform-tools/adb' } else { 'tools\platform-tools\adb.exe' })
# The handhelds the installer recognises (ro.product.model without spaces: the 476H says "RG 476H").
#   Ready     $true = liteBlue is tested on it. $false = recognised, but the installer stops before changing anything.
#   MinFw     older firmware is refused; TestedFw = no "untested firmware" question
#   Pictures  which system-picture pack fits its screen (1.5 x the screen, see $PicturePacks)
$Devices = @{
    RG406V = [pscustomobject]@{ Name = 'RG406V'; Ready = $true;  MinFw = '1.30'; TestedFw = @('V1.30'); Pictures = '1440x1080' }
    RG476H = [pscustomobject]@{ Name = 'RG476H'; Ready = $false; MinFw = '1.53'; TestedFw = @('V1.53'); Pictures = '1920x1440' }
    RG477V = [pscustomobject]@{ Name = 'RG477V'; Ready = $false; MinFw = '1.39'; TestedFw = @('V1.39'); Pictures = '1920x1440' }
}
$UserAgent   = 'liteBlue-installer'
# This patch's version. Written to the handheld at the end of every install, so a later run of a newer
# installer knows liteBlue is there and updates it instead of installing from scratch.
$PatchVersion = '1.1.0'      # three numbers, the same as the GitHub tag (v1.1.0): versions are compared by it
$PatchLabel   = '1.1'   # how people see it

# Our own side-button helper app (source in helper/). Set $HelperRepo to 'owner/repo' once
# the GitHub repository exists; until then a local build in helper/ or apks\ is used.
$HelperRepo     = 'eightiesjapan/liteBlue'
$HelperPkg      = 'org.stocklite.helper'
$HelperService  = 'org.stocklite.helper/org.stocklite.helper.KeyService'
# A local build of the helper (developers): the signed release build first, else the debug build
$HelperDevBuild = @('helper/app/build/outputs/apk/release/app-release.apk', 'helper/app/build/outputs/apk/debug/app-debug.apk') |
    ForEach-Object { Join-Path $Root $_ } | Where-Object { Test-Path $_ } | Select-Object -First 1
if (-not $HelperDevBuild) { $HelperDevBuild = Join-Path $Root 'helper/app/build/outputs/apk/release/app-release.apk' }

# frontBlue, the game launcher and Home screen (source in launcher/). Same rules as the helper: a local
# build (developers) or apks\ first, else the GitHub release.
$LauncherPkg      = 'org.stocklite.launcher'
$LauncherActivity = 'org.stocklite.launcher/.MainActivity'
$LauncherFiles    = "/sdcard/Android/data/$LauncherPkg/files"
$LauncherDevBuild = Join-Path $Root 'launcher/app/build/outputs/apk/release/app-release.apk'
$LogosDir         = Join-Path $Root 'config/system-logos'      # <system id>.webp / .png, white, drawn on top
# The launcher earlier liteBlue test versions used (an update leaves it and its data alone).
$NsPkg = 'com.neogamelab.neostation'

# Material Files (github.com/zhanghai/MaterialFiles): open-source file manager, replaces Files by Google.
$FilesPkg = 'me.zhanghai.android.files'

# Tested versions: every app is ALWAYS these exact builds (official download links), because
# the installer drives RetroArch's menu (for the cores) and melonDS's settings screens, and a newer
# version could change either. To move to a newer version: run one fresh install with it, then change
# Version / Url / File / Sha256 here. Users can still update the apps themselves afterwards.
$Pinned = @{
    retroarch = [pscustomobject]@{ Version = '1.22.2'; File = 'RetroArch_aarch64_1.22.2.apk'
        Url = 'https://buildbot.libretro.com/stable/1.22.2/android/RetroArch_aarch64.apk'
        Sha256 = '7BD5D208DFE93CC8E2EA6C04608948CE1A045980F160A58CA2D0993AA20AD213' }
    armsx2 = [pscustomobject]@{ Version = '3.1'; File = 'ARMSX2_3.1.apk'
        Url = 'https://github.com/ARMSX2/ARMSX2/releases/download/3.1/ARMSX2-3.1-a13-armv8.2-sdk33.apk'
        Sha256 = 'A0124B2FA749733D0AE0CADB65B44941F052795413C18D9F7CE31AD2943C3DBB' }
    files = [pscustomobject]@{ Version = '1.7.5'; File = 'MaterialFiles_1.7.5.apk'
        Url = 'https://github.com/zhanghai/MaterialFiles/releases/download/v1.7.5/app-release-universal.apk'
        Sha256 = 'F2E7F028FBDDF51D7EE90ACE27A1AE4B247511E12514D1DEF6C9E52435FEAC40' }
    # melonDS (standalone, github.com/rafaelvcaetano/melonDS-android, GPL-3.0): DS games, OpenGL 2x.
    # Pinned because the installer sets it up by driving its own screens.
    melonds = [pscustomobject]@{ Version = '2.0.1'; File = 'melonDS_2.0.1.apk'
        Url = 'https://github.com/rafaelvcaetano/melonDS-android/releases/download/2.0.1/app-gitHub-prod-release.apk'
        Sha256 = '646EB4564C71B0817ACE6474E92C169DA16630D58826C43E0FE648896311EC94' }
    # Dolphin (dolphin-emu.org, GPL-2.0-or-later): GameCube and Wii. Only installed when no Dolphin is
    # there (an update asks first), one that is there is never touched. Pinned because the installer drives its screens for the GPU driver.
    dolphin = [pscustomobject]@{ Version = '2612'; File = 'Dolphin_2612.apk'
        Url = 'https://dl.dolphin-emu.org/releases/2612/dolphin-2612.apk'
        Sha256 = 'A9011900CD96FFE9A5ECA65382EF3E7B0346AB963C1A334AB4B4B4B73FAC83A7' }
}

# The other official RetroArch app, for handhelds where the name of the first one is taken (see Select-RetroArch).
$PinnedPlainRetroArch = [pscustomobject]@{ Version = '1.22.2'; File = 'RetroArch_plain_1.22.2.apk'
    Url = 'https://buildbot.libretro.com/stable/1.22.2/android/RetroArch.apk'
    Sha256 = '2ECA60B3A540697CD7676EDEA2FBABDFAF54C3AE958584168231981099D2868A' }

# Everything of ours that the installer fetches (launcher, helper, core pack, system pictures) sits in a GitHub release
# of its own, tag "installer-files", so the real release shows liteBlue.zip only. Newer files are added there under
# their own names and old ones stay: older installers keep working.
$OurFiles = 'https://github.com/eightiesjapan/liteBlue/releases/download/installer-files/'
# Our launcher and helper: exactly the builds this installer was tested with. Always installed, also by an update.
$OurApps = @{
    helper    = [pscustomobject]@{ Version = '0.27.1'; File = 'liteBlue-helper-0.27.1.apk'; Url = "${OurFiles}liteBlue-helper-0.27.1.apk"
        Sha256 = '01BCE4B77A2B9206FAB3B419A54AB91A5BEE53B67BC0C2BE7D9122C432E44A5E' }
    launcher  = [pscustomobject]@{ Version = '1.1.0'; File = 'liteBlue-frontBlue-1.1.0.apk'; Url = "${OurFiles}liteBlue-frontBlue-1.1.0.apk"
        Sha256 = 'E83CA21C08711999DFC592FE8C1CC12768BD270889ED444B400A2701D431260A' }
}

# RetroArch cores: a pack of builds that were tested together on the RG406V (released with this patch,
# made from libretro's official buildbot, unmodified; CORES.txt inside lists licences and sources).
# Without it (download fails / wrong checksum) the installer uses libretro's latest builds instead.
$CorePack = [pscustomobject]@{ Date = '2027-01-01'; File = 'liteBlue-cores-2027-01-01.zip'
    Url = "${OurFiles}liteBlue-cores-2027-01-01.zip"
    Sha256 = '396FAEB54E366DDCDBA61A325B936978B60404AA96A1F2E31021B90CF83B2D5F' }
# An Update from the pack before this one only needs the cores that are new: a small pack of their own.
$CorePackNew = [pscustomobject]@{ Since = '2026-12-25'; Cores = @('a5200', 'vecx'); File = 'liteBlue-cores-2027-01-01-new.zip'
    Url = "${OurFiles}liteBlue-cores-2027-01-01-new.zip"
    Sha256 = 'E2E99ED4190F8E417BAA95F7B604508F77F2B16A71BA7BFC2658F0ACD674BA61' }
# liteBlue's system pictures (<system id>.jpg, hardware/<id>.png = machine photos for the Hardware theme, CREDITS.txt): one pack per screen size, from our own release.
# Only the one that fits the connected handheld ($Devices) is downloaded.
$PicturePacks = @{
    '1440x1080' = [pscustomobject]@{ File = 'liteBlue-pictures-2027-01-01-1440x1080.zip'
        Sha256 = '206BE5FB6CA2BD07BD759D8BDB5121986A0A18B0EBCC824EC750973C82C05919' }
    '1920x1440' = [pscustomobject]@{ File = 'liteBlue-pictures-2027-01-01-1920x1440.zip'
        Sha256 = 'B88FE6BBDB653C9CDBC309A9BE230C2DE788739DAD74FF25BBC0D32105218735' }
}
$PictureUrl = $OurFiles
# Atari ST: hatariB (github.com/bbbradsmith/hatariB, GPL-2.0) under its own name, so RetroArch's own Hatari
# can be downloaded next to it. Its tested release, used when the core pack is missing.
$HatariB = [pscustomobject]@{ Version = '1.1'; Member = 'cores/hatarib.so'
    Url = 'https://github.com/bbbradsmith/hatariB/releases/download/1.1/hatarib-android64--2026-10-16-034925--578dd54.zip'
    Sha256 = 'EE6B4A6500CC1C4E3CD4D091833FBE5997E4DCC4AC45CCCBA85367D278FD8EA2' }

# liteBlue colours: everything in shades of blue, only errors in red. Plain text (and questions) use
# the console's own colour, which the installer sets to $TextColor while it runs.
$TextColor = 'DarkCyan'
# Timings for the log: each message with the seconds since the start and since the message before it,
# so slow steps can be found afterwards. Added to the end of the log by Stop-Log (not shown on screen).
$script:RunClock = [Diagnostics.Stopwatch]::StartNew()
$script:AskClock = New-Object Diagnostics.Stopwatch      # only runs while a question waits for its answer
$script:Timing = New-Object System.Collections.ArrayList
$script:LastTime = 0.0
function Add-Time($msg) {
    $now = $script:RunClock.Elapsed.TotalSeconds
    [void]$script:Timing.Add(('{0,7:N1}s  +{1,6:N1}s  {2}' -f $now, ($now - $script:LastTime), "$msg"))
    $script:LastTime = $now
}
function Write-Step($msg) { Add-Time "==> $msg"; Write-Host ''; Write-Host "==> $msg" -ForegroundColor Cyan }
function Write-Ok($msg)   { Add-Time "[OK] $msg"; Write-Host "    [OK] $msg" -ForegroundColor Blue }
# Warnings are also kept, so they can be shown again after the screen is cleared for the next section.
$script:Notes = New-Object System.Collections.ArrayList
# $AllNotes keeps every warning of the whole run for the final screen.
$script:AllNotes = New-Object System.Collections.ArrayList
# [!] = something went wrong (red, like errors); [i] = just good to know (light blue).
function Write-Warn2($msg){ Add-Time "[!] $msg"; Write-Host "    [!]  $msg" -ForegroundColor Red; [void]$script:Notes.Add("[!] $msg"); [void]$script:AllNotes.Add("[!] $msg") }
function Write-Info2($msg){ Add-Time "[i] $msg"; Write-Host "    [i]  $msg" -ForegroundColor Cyan; [void]$script:Notes.Add("[i] $msg"); [void]$script:AllNotes.Add("[i] $msg") }
function Write-Err($msg)  { Add-Time "[X] $msg"; Write-Host "    [X]  $msg" -ForegroundColor Red; [void]$script:Notes.Add("[X] $msg"); [void]$script:AllNotes.Add("[X] $msg") }

$BannerLogo = @'
     _ _ _       ____  _
    | (_) |_ ___| __ )| |_   _  ___
    | | | __/ _ \  _ \| | | | |/ _ \
    | | | ||  __/ |_) | | |_| |  __/
    |_|_|\__\___|____/|_|\__,_|\___|
'@

# Big letters for the name of the handheld (only the ones needed), 5 lines each.
$BigLetters = @{
    'R' = '##### ', '##  ##', '##### ', '## ## ', '##  ##'; 'G' = ' #####', '##    ', '## ###', '##  ##', ' #####'
    'V' = '##  ##', '##  ##', '##  ##', ' #### ', '  ##  '; 'H' = '##  ##', '##  ##', '######', '##  ##', '##  ##'
    '0' = ' #### ', '##  ##', '##  ##', '##  ##', ' #### '; '4' = '##  ##', '##  ##', '######', '    ##', '    ##'
    '6' = ' #### ', '##    ', '##### ', '##  ##', ' #### '; '7' = '######', '    ##', '   ## ', '  ##  ', '  ##  '
}

function Write-DeviceName([string]$name, [string]$below) {
    # The handheld that was found, in big letters, so nobody installs on the wrong one.
    Add-Time "handheld: $name $below"
    $block = "$([char]0x2588)"
    Write-Host ''
    foreach ($row in 0..4) {
        $l = foreach ($ch in $name.ToCharArray()) { $g = $BigLetters["$ch"]; if ($g) { $g[$row] } else { ' ' * 6 } }
        Write-Host ('    ' + (($l -join '  ') -replace '#', $block)) -ForegroundColor White
    }
    Write-Host ''
    Write-Host "    $below" -ForegroundColor Cyan
}

function Read-Answer([string]$prompt) {
    # Read-Host that keeps the thinking time apart, so the last screen shows how long the work itself took.
    $script:AskClock.Start()
    try { return (Read-Host $prompt) } finally { $script:AskClock.Stop() }
}

function Get-WorkTime {
    $s = [int][Math]::Round(($script:RunClock.Elapsed - $script:AskClock.Elapsed).TotalSeconds)
    if ($s -lt 60) { return "$s s" }
    return "$([Math]::Floor($s / 60)) min $($s % 60) s"
}

function Write-Banner([int]$step, [int]$total, [string]$title) {
    # A clean screen for each section: logo, then which part of the install this is.
    Add-Time $(if ($total -gt 0) { "---- step $step of ${total}: $title" } else { "---- $title" })
    try { Clear-Host } catch { }
    Write-Host ''
    Write-Host $BannerLogo -ForegroundColor Cyan
    Write-Host "    liteBlue $PatchLabel  -  unofficial patch for Android handhelds" -ForegroundColor DarkCyan
    Write-Host ''
    Write-Host ('    ' + ('=' * 64)) -ForegroundColor Blue
    if ($total -gt 0) { Write-Host ("     step $step of $total   |   $title") -ForegroundColor Cyan }
    else { Write-Host ("     $title") -ForegroundColor Cyan }   # first screen: fresh install or update isn't known yet
    Write-Host ('    ' + ('=' * 64)) -ForegroundColor Blue
}

function Set-BigWindow {
    # Bigger writing. Only the classic console window lets a program do that (install.bat opens one); anywhere
    # else, or if something fails, everything stays as it is.
    try {
        Add-Type -Namespace LiteBlue -Name Con -ErrorAction Stop -MemberDefinition @'
[StructLayout(LayoutKind.Sequential, CharSet = CharSet.Unicode)]
public struct Font { public uint Size; public uint Index; public short W; public short H; public int Family; public int Weight; [MarshalAs(UnmanagedType.ByValTStr, SizeConst = 32)] public string Face; }
[StructLayout(LayoutKind.Sequential)] public struct Box { public int L; public int T; public int R; public int B; }
[DllImport("kernel32.dll")] public static extern IntPtr GetConsoleWindow();
[DllImport("kernel32.dll")] public static extern IntPtr GetStdHandle(int n);
[DllImport("kernel32.dll", CharSet = CharSet.Unicode)] public static extern bool SetCurrentConsoleFontEx(IntPtr h, bool max, ref Font f);
[DllImport("kernel32.dll")] public static extern bool GetConsoleMode(IntPtr h, out uint m);
[DllImport("kernel32.dll")] public static extern bool SetConsoleMode(IntPtr h, uint m);
[DllImport("user32.dll", CharSet = CharSet.Unicode)] public static extern int GetClassName(IntPtr h, System.Text.StringBuilder s, int n);
[DllImport("user32.dll")] public static extern bool GetWindowRect(IntPtr h, out Box b);
[DllImport("user32.dll")] public static extern bool SetWindowPos(IntPtr h, IntPtr after, int x, int y, int w, int hh, uint flags);
'@
        $win = [LiteBlue.Con]::GetConsoleWindow()
        $cls = New-Object Text.StringBuilder 64
        [void][LiteBlue.Con]::GetClassName($win, $cls, 64)
        if ("$cls" -ne 'ConsoleWindowClass') { return }
        # A click into this kind of window would mark text and hold the installer up: switched off.
        $in = [LiteBlue.Con]::GetStdHandle(-10); $m = [uint32]0
        if ([LiteBlue.Con]::GetConsoleMode($in, [ref]$m)) { [void][LiteBlue.Con]::SetConsoleMode($in, (($m -band (-bnot 0x40)) -bor 0x80)) }
        $ui = $Host.UI.RawUI
        foreach ($h in 20, 18, 16) {      # the biggest one that leaves room for 100 x 32 letters
            $f = New-Object LiteBlue.Con+Font
            $f.Size = [Runtime.InteropServices.Marshal]::SizeOf($f); $f.H = $h; $f.Family = 54; $f.Weight = 400; $f.Face = 'Consolas'
            [void][LiteBlue.Con]::SetCurrentConsoleFontEx([LiteBlue.Con]::GetStdHandle(-11), $false, [ref]$f)
            $max = $ui.MaxPhysicalWindowSize
            if ($max.Width -ge 102 -and $max.Height -ge 32) { break }
        }
        $w = [Math]::Min(112, $max.Width - 2); $rows = [Math]::Min(36, $max.Height - 2)
        $size = $ui.WindowSize; $size.Width = [Math]::Min($size.Width, $w); $size.Height = [Math]::Min($size.Height, $rows); $ui.WindowSize = $size
        $buf = $ui.BufferSize; $buf.Width = $w; $buf.Height = 3000; $ui.BufferSize = $buf
        $size.Width = $w; $size.Height = $rows; $ui.WindowSize = $size
        Add-Type -AssemblyName System.Windows.Forms
        $area = [Windows.Forms.Screen]::FromHandle($win).WorkingArea; $r = New-Object LiteBlue.Con+Box
        if ([LiteBlue.Con]::GetWindowRect($win, [ref]$r)) {
            $x = $area.X + [Math]::Max(0, ($area.Width - ($r.R - $r.L)) / 2); $y = $area.Y + [Math]::Max(0, ($area.Height - ($r.B - $r.T)) / 2)
            [void][LiteBlue.Con]::SetWindowPos($win, [IntPtr]::Zero, $x, $y, 0, 0, 0x15)
        }
        $ui.WindowTitle = 'liteBlue'
    } catch { }
}

function Remove-Downloads {
    # After the install the downloads (~600 MB of apps, cores, art) aren't needed any more.
    # (Only called once the install has finished; an install that stops early keeps them.)
    $dir = Join-Path $Root 'downloads'
    if ((Split-Path -Leaf $dir) -ne 'downloads' -or -not (Test-Path -LiteralPath $dir -PathType Container)) { return $false }
    try { Remove-Item -LiteralPath $dir -Recurse -Force -ErrorAction Stop; return $true } catch { return $false }
}

function Write-Finished([bool]$restarted, [string]$log, [bool]$cleaned = $false, [bool]$linked = $false, [string]$mode = 'install', [bool]$newSystems = $false) {
    # The last screen: big FINISHED, everything that needs a hand, then what to do next.
    try { Clear-Host } catch { }
    Write-Host ''
    Write-Host $BannerLogo -ForegroundColor Cyan
    Write-Host "    liteBlue $PatchLabel  -  unofficial patch for Android handhelds" -ForegroundColor DarkCyan
    Write-Host ''
    Write-Host ('    ' + ('=' * 64)) -ForegroundColor Blue
    if ($mode -eq 'update') { Write-Host '        U P D A T E   F I N I S H E D   -   UNPLUG THE CABLE NOW' -ForegroundColor Cyan }
    elseif ($mode -eq 'repair') { Write-Host '        R E P A I R   F I N I S H E D   -   UNPLUG THE CABLE NOW' -ForegroundColor Cyan }
    else { Write-Host '   I N S T A L L A T I O N   F I N I S H E D   -   UNPLUG THE CABLE NOW' -ForegroundColor Cyan }
    Write-Host ('    ' + ('=' * 64)) -ForegroundColor Blue
    Write-Host ''
    if ($restarted) { Write-Ok 'Restarted into frontBlue. YOU CAN NOW DISCONNECT THE CABLE.' }
    else {
        Write-Ok 'Restarting into frontBlue. YOU CAN NOW DISCONNECT THE CABLE.'
        Write-Host '         (Asks "Allow USB debugging?"? Tap Cancel.)' -ForegroundColor Cyan
    }
    Write-Host ''
    $problems = @($script:AllNotes | Where-Object { $_ -notlike '`[i`]*' })
    $infos = @($script:AllNotes | Where-Object { $_ -like '`[i`]*' })
    if ($problems.Count) {
        Write-Host '    To finish by hand:' -ForegroundColor Red
        foreach ($n in $problems) { Write-Host "      $n" -ForegroundColor Red }
    } else { Write-Ok 'Everything went fine.' }
    Write-Ok "Finished in $(Get-WorkTime) (without the time at the questions)."
    foreach ($n in $infos) { Write-Host "      $n" -ForegroundColor Cyan }
    if (-not $linked) { Write-Host '      - No ROMs folder found: copy the ROMs folder to the top of your SD card, frontBlue finds it.' }
    Write-Host ''
    if ($newSystems) {
        Write-Host '    New: GameCube and Wii. Copy your games into the folders GameCube and Wii in the ROMs'
        Write-Host '    folder on your SD card (make the folders if they are missing): they show up in frontBlue.'
        Write-Host '    Wii buttons for each game: frontBlue > Settings > Controls.'
        Write-Host ''
    }
    Write-Host '    Home:         tap = menu, double-tap = close the game' -ForegroundColor Cyan
    Write-Host '    Side button:  press = Control Center, hold = close apps, + volume = brightness' -ForegroundColor Cyan
    Write-Host ''
    Write-Host '    More in README.md.  You can delete this folder now.' -ForegroundColor Cyan
    if (-not $cleaned) { Write-Host '    (The "downloads" folder could not be deleted; delete it yourself.)' }
    Write-Host ''
    Write-Host "    Log: $log" -ForegroundColor DarkCyan
    Write-Host ''
}

function Show-Notes {
    # Shows the warnings collected so far (e.g. from the downloads) and forgets them.
    if ($script:Notes.Count -eq 0) { return }
    Write-Host ''
    Write-Host '    Notes:' -ForegroundColor Cyan
    foreach ($n in $script:Notes) { Write-Host "      $n" -ForegroundColor $(if ($n -like '`[i`]*') { 'Cyan' } else { 'Red' }) }
    $script:Notes.Clear()
}

function Confirm-YesNo($question, [string]$no = 'n to quit') {
    # Enter = yes / go on; only "n" (any case) says no.
    Write-Host ''
    Write-Host "    $question" -ForegroundColor Cyan
    $a = Read-Answer "    Enter to go on, $no"
    return -not "$a".Trim().ToLower().StartsWith('n')
}

function Find-Adb {
    $local = $AdbPath
    if (Test-Path $local) { return $local }
    # Always our own copy in tools\ (not an adb already on this PC): same tool for everyone, and the
    # installer can stop it at the end so this folder can be deleted.
    if (-not (Confirm-YesNo "Download ADB, Google's USB tool for the handheld (~7 MB)?")) {
        throw "ADB is required. Put it here and run again: $local"
    }
    $zipName = "platform-tools-latest-$(if ($IsLinux) { 'linux' } else { 'windows' }).zip"
    $zip = Join-Path $env:TEMP $zipName
    Invoke-WebRequest -UseBasicParsing -UserAgent $UserAgent `
        -Uri "https://dl.google.com/android/repository/$zipName" -OutFile $zip
    New-Item -ItemType Directory -Force (Join-Path $Root 'tools') | Out-Null
    Expand-Archive -Path $zip -DestinationPath (Join-Path $Root 'tools') -Force
    Remove-Item $zip -Force
    if (-not (Test-Path $local)) { throw 'Platform Tools download did not contain adb.' }
    if ($IsLinux) { chmod +x $local }   # Expand-Archive doesn't keep it
    return $local
}

function Invoke-Adb {
    # Runs adb, returns trimmed output lines. Throws on non-zero exit unless -AllowFail.
    # Deliberately a simple function (no param block) so adb flags like -k / -c / -r
    # are passed through instead of being parsed as PowerShell parameters.
    $AllowFail = $false; $AdbArgs = @()
    foreach ($x in $args) { if ("$x" -eq '-AllowFail') { $AllowFail = $true } else { $AdbArgs += "$x" } }
    # PowerShell 5.1 turns native stderr into errors; with 'Stop' that would abort the script.
    $ErrorActionPreference = 'Continue'
    for ($try = 0; ; $try++) {
        $out = & $script:Adb @AdbArgs 2>&1 | ForEach-Object { "$_".TrimEnd() }
        # A failed command: was the handheld unplugged (loose cable)? Then wait for it and run the
        # same command again, so the install carries on exactly where it stopped. Commands that are
        # meant to see the handheld gone (devices, reboot, ...) and planned restarts are left alone.
        if ($LASTEXITCODE -eq 0 -or $script:ExpectOffline -or $try -ge 5 -or
            $AdbArgs[0] -in 'devices', 'get-state', 'wait-for-device', 'reboot', 'start-server', 'kill-server', 'version') { break }
        if ((& $script:Adb get-state 2>$null | Select-Object -First 1) -eq 'device') { break }   # connected: a real failure
        Wait-Reconnected
    }
    if ($LASTEXITCODE -ne 0 -and -not $AllowFail) {
        throw "adb $($AdbArgs -join ' ') failed: $($out -join ' ')"
    }
    return $out
}

function Wait-Reconnected {
    # The handheld disappeared in the middle of the install: ask for the cable, wait until Android is
    # back and ready, then return so the interrupted command runs again. Nothing done so far is lost.
    Write-Host ''
    Write-Host '    [!]  The handheld was disconnected (loose cable?).' -ForegroundColor Red
    Write-Host '         Plug it back in. The installer carries on by itself once it is back,' -ForegroundColor Red
    Write-Host '         from the step it was on. Please don''t touch the handheld''s screen meanwhile.' -ForegroundColor Red
    $askedAuth = $false; $saidOther = $false
    while ($true) {
        Start-Sleep -Seconds 2
        # Another handheld on the cable? It is never touched (see ANDROID_SERIAL): say so and keep waiting for the right one.
        if (-not $saidOther -and $script:DeviceSerial) {
            $there = @(& $script:Adb devices 2>$null | Where-Object { $_ -match "`t(device|unauthorized)\s*$" } | ForEach-Object { "$_".Split("`t")[0] })
            if ($there.Count -and $there -notcontains $script:DeviceSerial) {
                Write-Host '         This is a different handheld. Please plug in the one the install started with.' -ForegroundColor Red
                $saidOther = $true
            }
        }
        $state = & $script:Adb get-state 2>&1 | Select-Object -First 1
        if ("$state" -match 'unauthorized' -and -not $askedAuth) {
            Write-Host '         On the handheld, accept "Allow USB debugging?" (tick "Always allow").' -ForegroundColor Red
            $askedAuth = $true
        }
        if ("$state" -eq 'device' -and (& $script:Adb shell getprop sys.boot_completed 2>$null | Select-Object -First 1) -eq '1') { break }
    }
    # Wake the screen in case it went to sleep while unplugged, then give it a moment
    & $script:Adb shell 'input keyevent KEYCODE_WAKEUP; wm dismiss-keyguard' 2>$null | Out-Null
    Start-Sleep -Seconds 2
    Write-Host '    [OK] Connected again, carrying on.' -ForegroundColor Blue
    if (-not $script:Reconnected) {
        # Only for the final summary (the message above already said it on screen)
        $script:Reconnected = $true; [void]$script:AllNotes.Add('[i] The cable came loose during the install; it carried on after you plugged it back in.')
    }
}

function Wait-ForDevice {
    Write-Step 'Looking for your handheld'
    for ($i = 0; $i -lt 60; $i++) {
        $lines = Invoke-Adb devices -AllowFail | Where-Object { $_ -match "`t" }
        $ready = @($lines | Where-Object { $_ -match "`tdevice$" })
        $unauth = @($lines | Where-Object { $_ -match "`tunauthorized$" })
        if ($ready.Count -gt 1) { throw 'More than one Android device is connected. Unplug the others and run again.' }
        if ($ready.Count -eq 1) { $sn = $ready[0].Split("`t")[0]; $script:DeviceSerial = $sn
            $env:ANDROID_SERIAL = $sn   # from now on adb talks to exactly this handheld, even if another one is plugged in later
            Write-Ok ("Connected (serial ends in ...{0})" -f $sn.Substring([Math]::Max(0, $sn.Length - 4))); return
        }
        if ($i -eq 0) {
            if ($unauth.Count) { Write-Host '    On the handheld: tick "Always allow", then tap Allow.' }
            else { Write-Host '    Plug in the handheld (USB debugging on).' }
        }
        Start-Sleep -Seconds 2
    }
    throw 'No authorized device found.'
}

function Get-ConnectedDevice {
    # The $Devices entry of the connected handheld, or $null when it isn't one liteBlue knows.
    return $Devices["$(Get-Prop 'ro.product.model')".ToUpper() -replace '\s', '']
}

function Get-Prop($name) { return (Invoke-Adb shell getprop $name | Select-Object -First 1) }

function Wait-BootCompleted {
    # Waits until Android is fully up again (e.g. after a system restart). Gives up after ~3 min.
    for ($i = 0; $i -lt 90; $i++) {
        Invoke-Adb wait-for-device -AllowFail | Out-Null
        if ((Invoke-Adb shell getprop sys.boot_completed -AllowFail | Select-Object -First 1) -eq '1') { return }
        Start-Sleep -Seconds 2
    }
}

function Get-InstalledPackages {
    # Packages currently installed for user 0. Retries: the package service can be briefly
    # unavailable (e.g. "Broken pipe" while Android restarts its system process).
    for ($try = 0; $try -lt 5; $try++) {
        $out = @(Invoke-Adb shell pm list packages --user 0 -AllowFail)
        $pkgs = @($out | Where-Object { $_ -match '^package:' } | ForEach-Object { $_ -replace '^package:', '' })
        if ($pkgs.Count -gt 50 -and -not ($out -match 'Failure calling service')) { return $pkgs }
        Start-Sleep -Seconds 3
        Wait-BootCompleted
    }
    throw 'Could not read the list of apps from the handheld. Reconnect it and run again.'
}

function Wait-BroadcastIdle {
    # Restoring a system app makes Android send it a boot broadcast. Restoring the next app
    # while those are still queued crashed system_server on this firmware (Unisoc
    # BroadcastQueue IndexOutOfBounds), so wait until every broadcast queue is idle.
    Start-Sleep -Milliseconds 500
    Invoke-Adb shell am wait-for-broadcast-idle -AllowFail | Out-Null
}

function Read-AppsFile {
    $remove = @(); $install = @(); $disable = @()
    foreach ($line in Get-Content $AppsFile -Encoding UTF8) {
        $t = $line.Trim()
        if ($t -eq '' -or $t.StartsWith('#')) { continue }
        if ($t.StartsWith('DISABLE')) {
            $p = $t -split '\s+', 3
            $disable += [pscustomobject]@{ Package = $p[1]; Description = $p[2] }; continue
        }
        $p = $t -split '\s+', 4
        if ($p[0] -eq 'REMOVE')  { $remove  += [pscustomobject]@{ Package = $p[1]; RestorePath = $p[2]; Description = $p[3] } }
        if ($p[0] -eq 'INSTALL') { $install += [pscustomobject]@{ Id = $p[1]; Source = $p[2]; Description = $p[3] } }
    }
    return @{ Remove = $remove; Install = $install; Disable = $disable }
}

$HelperUiFile = '/sdcard/Android/data/org.stocklite.helper/files/ui.xml'
$script:UiScale = 1.0   # 0.4 once the helper answers: its screen reads already wait for the screen to settle

function Wait-Ui([int]$ms, [int]$Min = 250) {
    # Pause after a tap / key on the handheld. The long values were sized for uiautomator (which itself
    # waits ~2 s); with the helper's quick, settle-aware reads most of that wait isn't needed.
    Start-Sleep -Milliseconds ([math]::Max($Min, [int]($ms * $script:UiScale)))
}

function Close-UpdatePopup($xml) {
    # Anbernic's "Update Available: App updates are available. View now?" lies on top of everything and takes every tap. It
    # comes by itself, soonest on a freshly reset handheld with Wi-Fi. Its texts have no ids and can be in Chinese, so it
    # is known by its shape: nothing but title, message, Cancel and Go to Update, all from Anbernic's Control app.
    $all = @($xml.SelectNodes('//node')); $t = @($all | Where-Object { $_.text })
    if ($t.Count -ne 4 -or @($all | Where-Object { $_.package -ne 'com.anbernic.control' -or $_.'resource-id' }).Count) { return $false }
    $b = @($t | ForEach-Object { ,@([regex]::Matches($_.bounds, '\d+') | ForEach-Object { [int]$_.Value }) })
    # Title and message above each other, then the two buttons side by side, Cancel on the left.
    if ($b[1][1] -lt $b[0][3] -or $b[2][1] -lt $b[1][3] -or [math]::Abs($b[2][1] - $b[3][1]) -gt 4 -or $b[3][0] -lt $b[2][2]) { return $false }
    Invoke-Adb shell input tap ([int](($b[2][0] + $b[2][2]) / 2)) ([int](($b[2][1] + $b[2][3]) / 2)) -AllowFail | Out-Null
    if (-not $script:PopupClosed) { Write-Host "    (Closed Anbernic's ""Update Available"" message.)" -ForegroundColor DarkGray }
    $script:PopupClosed = $true
    Start-Sleep -Milliseconds 700
    return $true
}

function Close-CrashMessage($xml) {
    # Android's "... has stopped" (close it) or "... isn't responding" (wait): also lies on top and takes every tap.
    $n = @($xml.SelectNodes('//node'))
    $b = $n | Where-Object { $_.'resource-id' -eq 'android:id/aerr_wait' } | Select-Object -First 1
    if (-not $b) { $b = $n | Where-Object { $_.'resource-id' -eq 'android:id/aerr_close' } | Select-Object -First 1 }
    if (-not $b) { return $false }
    Write-Host "    (Closed a message of Android: $((@($n | Where-Object { $_.text } | Select-Object -First 1)).text))" -ForegroundColor DarkGray
    $p = @([regex]::Matches($b.bounds, '\d+') | ForEach-Object { [int]$_.Value })
    Invoke-Adb shell input tap ([int](($p[0] + $p[2]) / 2)) ([int](($p[1] + $p[3]) / 2)) -AllowFail | Out-Null
    Start-Sleep -Milliseconds 700
    return $true
}

function Get-UiNodes([int]$again = 2) {
    # Returns the nodes of the handheld's current screen layout. Asks our helper first (~0.2 s, adb-only
    # command, same XML as uiautomator); if the helper isn't running, falls back to uiautomator (~2 s).
    $raw = (Invoke-Adb shell "rm -f $HelperUiFile; am broadcast -n org.stocklite.helper/.WallpaperReceiver --es mode ui >/dev/null 2>&1; cat $HelperUiFile 2>/dev/null" -AllowFail) -join "`n"
    if ($raw -match '<hierarchy') { $script:UiScale = 0.4 }
    else {
        $script:UiScale = 1.0
        $raw = (Invoke-Adb shell 'uiautomator dump /sdcard/stocklite_ui.xml >/dev/null; cat /sdcard/stocklite_ui.xml; rm -f /sdcard/stocklite_ui.xml' -AllowFail) -join "`n"
    }
    $i = $raw.IndexOf('<?xml'); if ($i -gt 0) { $raw = $raw.Substring($i) }
    try { $xml = [xml]$raw } catch { return @() }
    if ($again -gt 0 -and ((Close-UpdatePopup $xml) -or (Close-CrashMessage $xml))) { return Get-UiNodes ($again - 1) }
    return @($xml.SelectNodes('//node') | ForEach-Object {
        $b = [regex]::Match($_.bounds, '\[(\d+),(\d+)\]\[(\d+),(\d+)\]')
        [pscustomobject]@{
            Text = $_.text; Id = $_.'resource-id'; Desc = $_.'content-desc'; Checked = ($_.checked -eq 'true'); Checkable = ($_.checkable -eq 'true')
            X = ([int]$b.Groups[1].Value + [int]$b.Groups[3].Value) / 2
            Y = ([int]$b.Groups[2].Value + [int]$b.Groups[4].Value) / 2
            Top = [int]$b.Groups[2].Value; Bottom = [int]$b.Groups[4].Value
            Left = [int]$b.Groups[1].Value; Right = [int]$b.Groups[3].Value
        } })
}

function Invoke-UiTap($text, $id = $null) {
    $n = Get-UiNodes | Where-Object { $_.Text -eq $text -and (-not $id -or $_.Id -like "*$id") -and $_.Y -gt 0 } | Select-Object -Last 1
    if (-not $n) { return $false }
    Invoke-Adb shell input tap ([int]$n.X) ([int]$n.Y) -AllowFail | Out-Null
    Wait-Ui 700
    return $true
}

function Disable-UpdateReminder {
    # Turns off Anbernic's "Update Reminder" (Control Center > Device > System > Updates).
    # The setting lives in the app's private data, so the only way without root is to flip
    # the switch in its own UI. Returns $true when the switch is confirmed off.
    # The screens remember where they were left, so each round looks at what is on screen
    # and takes the next step from there instead of replaying fixed taps.
    Invoke-Adb shell am start -n com.anbernic.control/.ui.controlcenter.ControlCenterActivity -AllowFail | Out-Null
    Wait-Ui 800
    $result = $false; $expandTries = 0; $misses = 0; $ups = 0
    for ($round = 0; $round -lt 14; $round++) {
        $nodes = @(Get-UiNodes | Where-Object { $_.Y -gt 0 })
        # The Device page lies on top of the side panel, and the panel's own switches can be at the same height
        # behind it: once the page is there, only look at what comes after its title.
        for ($i = $nodes.Count - 1; $i -ge 0; $i--) { if ($nodes[$i].Id -like '*tv_page_title') { $nodes = @($nodes[$i..($nodes.Count - 1)]); break } }
        $title = $nodes | Where-Object { $_.Text -eq 'Update Reminder' } | Select-Object -First 1
        if ($ok = $nodes | Where-Object { $_.Text -eq 'GOT IT' -or $_.Text -eq 'Got it' } | Select-Object -First 1) {
            # Android's one-off "Viewing full screen" tip covers the screen: dismiss it
            Invoke-Adb shell input tap ([int]$ok.X) ([int]$ok.Y) -AllowFail | Out-Null
        }
        elseif ($title) {
            $sw = $nodes | Where-Object { $_.Id -like '*switch_toggle' -and $_.Bottom -ge $title.Top -and $_.Top -le $title.Bottom } | Select-Object -First 1
            if (-not $sw) {
                # The row is half below the screen: move the page up a little.
                if (++$misses -ge 4) { break }
                Invoke-Adb shell input swipe 300 500 300 300 300 -AllowFail | Out-Null; Wait-Ui 700; continue
            }
            if (-not $sw.Checked) { $result = $true; break }
            Invoke-Adb shell input tap ([int]$sw.X) ([int]$sw.Y) -AllowFail | Out-Null
        }
        elseif ($ups -lt 3 -and ($nodes.Text -contains 'System Info') -and ($expandTries -eq 1 -or $nodes.Text -notcontains 'Updates')) {
            # The RG477V's page is longer: Updates, or the switch in it, is below the screen.
            $ups++; Invoke-Adb shell input swipe 300 500 300 200 300 -AllowFail | Out-Null
        }
        elseif (($u = $nodes | Where-Object { $_.Text -eq 'Updates' } | Select-Object -First 1) -and $expandTries -lt 2) {
            $expandTries++; Invoke-Adb shell input tap ([int]$u.X) ([int]$u.Y) -AllowFail | Out-Null
        }
        elseif ($s = $nodes | Where-Object { $_.Text -eq 'System' -and -not $_.Id } | Select-Object -First 1) {
            Invoke-Adb shell input tap ([int]$s.X) ([int]$s.Y) -AllowFail | Out-Null
        }
        elseif ($d = $nodes | Where-Object { $_.Text -eq 'Device' -and $_.Id -like '*tab_text' } | Select-Object -First 1) {
            Invoke-Adb shell input tap ([int]$d.X) ([int]$d.Y) -AllowFail | Out-Null
            # Usual layout (Device at 530,394 on the panel): the Device page then always shows its System
            # tab at 216,88, so tap it right away and save a 2-3 second screen read.
            if ([math]::Abs($d.X - 530) -lt 25 -and [math]::Abs($d.Y - 394) -lt 25) {
                Wait-Ui 900
                Invoke-Adb shell input tap 216 88 -AllowFail | Out-Null
            }
        }
        else {
            # Opening Control Center toggles its panel, so it may have just been hidden.
            # Open it again (and allow for screen reads during animations).
            if (++$misses -ge 4) { break }
            Invoke-Adb shell am start -n com.anbernic.control/.ui.controlcenter.ControlCenterActivity -AllowFail | Out-Null
        }
        Wait-Ui 700
    }
    Invoke-Adb shell input keyevent KEYCODE_HOME -AllowFail | Out-Null
    if (-not $result) { Write-Host "      (update reminder: $((@($nodes | Where-Object { $_.Text } | Select-Object -First 30 -ExpandProperty Text)) -join ' | '))" }
    return $result
}

function Read-RetroLook {
    # Asks pixel perfect (nothing changed) or retro look (shaders on for the picked systems). Returns $true for retro look.
    return ((Read-Choice 'How should games look?' @('Pixel perfect (sharp, no effects)', 'Retro look (CRT and handheld screen effects)')) -eq 2)
}

function Read-Choice([string]$question, [string[]]$options, [int]$default = 1) {
    # A numbered list; Enter = $default (1). Returns the number picked.
    Write-Host ''
    Write-Host "    $question" -ForegroundColor Cyan
    for ($i = 0; $i -lt $options.Count; $i++) {
        # An option can have more lines (separated by `n): the first after the number, the rest indented below.
        $ol = @("$($options[$i])" -split "`n")
        Write-Host "      $($i + 1)  $($ol[0])"
        foreach ($x in $ol[1..($ol.Count)] | Where-Object { $_ }) { Write-Host "           $x" -ForegroundColor DarkCyan }
    }
    while ($true) {
        Write-Host ''
        $a = "$(Read-Answer "    Enter = $default, or type a number")".Trim()
        if (-not $a) { return $default }
        $n = 0
        if ([int]::TryParse($a, [ref]$n) -and $n -ge 1 -and $n -le $options.Count) { return $n }
    }
}

# Stock apps that take the Home screen from liteBlue (removed again by Repair if a firmware update brings them back).
$HomeThieves = @('com.anbernic.ai', 'com.anbernic.home', 'com.ylm.launcher')

# RetroArch comes as two apps, both official and the same version: "RetroArch (AArch64)" and plain "RetroArch".
# liteBlue uses the first. On the RG477V Anbernic's own copy sits in the system under that name, signed by
# Anbernic: Android then refuses the official one, so the second is used there (Select-RetroArch).
$RaPkg      = 'com.retroarch.aarch64'
$RaCfg      = "/sdcard/Android/data/$RaPkg/files/retroarch.cfg"
function Select-RetroArch {
    # $true = the plain one. Also right once Anbernic's copy is hidden (-u lists it all the same).
    $sys = @(Invoke-Adb shell pm list packages -s -u com.retroarch.aarch64 -AllowFail | ForEach-Object { "$_".Trim() })
    if ($sys -notcontains 'package:com.retroarch.aarch64') { return $false }
    $script:RaPkg   = 'com.retroarch'
    $script:RaCfg   = "/sdcard/Android/data/$RaPkg/files/retroarch.cfg"
    $script:RaFiles = "/sdcard/Android/data/$RaPkg/files"
    $Pinned.retroarch = $PinnedPlainRetroArch
    return $true
}
$RaDefaults = Join-Path $Root 'config/retroarch-defaults.cfg'

# Controller profiles. RetroArch's own profile folder is private to the app, so the installer points
# RetroArch at a shared folder with RetroArch's official Android profiles + our RG406V profile
# (config/retroarch-autoconfig/android/retrogame_joypad.cfg: Home = menu, which RetroArch lets through
# while L3 is the Hotkey Enable button).
$RaProfileZipUrl = 'https://buildbot.libretro.com/assets/frontend/autoconfig.zip'
$RaProfileDir    = '/storage/emulated/0/RetroArch/autoconfig'
$RaOwnProfiles   = Join-Path $Root 'config/retroarch-autoconfig/android'
# Settings that only make sense with the RG406V profile in place (without it, Home would stop
# opening the menu, so these are left out if the profile could not be installed).
$RaHotkeyKeys    = @('joypad_autoconfig_dir', 'input_enable_hotkey_btn', 'input_save_state_btn', 'input_load_state_btn',
                     'input_toggle_fast_forward_btn', 'input_hold_fast_forward_btn', 'input_state_slot_increase_btn', 'input_state_slot_decrease_btn',
                     'input_hold_slowmotion_btn', 'input_screenshot_btn')

# Hotkey layouts: 1 is installed, the others are chosen in frontBlue (Settings > Hotkeys). L3 (left stick pressed in) = Hotkey Enable in all of them.
# Every layout sets every hotkey key, so switching layouts clears the buttons the old one used.
# Button codes = Android key codes: L1 102, R1 103, L2 104, R2 105, the 406V's B 97, X 99, Y 100.
$HotkeyLayouts = @(
    [pscustomobject]@{ Name = 'liteBlue'; Save = '103'; Load = '102'; Ff = '105'; Slow = 'nul'; Shot = 'nul'; Slots = $true
        Lines = @('L3 + R1 = quick save', 'L3 + L1 = quick load', 'L3 + R2 (hold) = fast-forward',
                  'L3 + D-pad right / left = next / previous save slot') }
    [pscustomobject]@{ Name = 'Triggers'; Save = '105'; Load = '104'; Ff = '103'; Slow = 'nul'; Shot = 'nul'; Slots = $true
        Lines = @('L3 + R2 = quick save', 'L3 + L2 = quick load', 'L3 + R1 (hold) = fast-forward',
                  'L3 + D-pad right / left = next / previous save slot') }
    [pscustomobject]@{ Name = 'Face buttons'; Save = '99'; Load = '100'; Ff = '103'; Slow = 'nul'; Shot = '97'; Slots = $true
        Lines = @('L3 + X = quick save', 'L3 + Y = quick load', 'L3 + R1 (hold) = fast-forward',
                  'L3 + B = screenshot', 'L3 + D-pad right / left = next / previous save slot') }
    [pscustomobject]@{ Name = 'Minimal'; Save = '103'; Load = '102'; Ff = 'nul'; Slow = 'nul'; Shot = 'nul'; Slots = $false
        Lines = @('L3 + R1 = quick save', 'L3 + L1 = quick load', '(nothing else, so nothing can be pressed by accident)') }
)

function Get-HotkeyValues([int]$n) {
    # RetroArch settings for hotkey layout $n (1-based). Home = menu stays in the controller profile.
    $h = $HotkeyLayouts[[Math]::Max(1, [Math]::Min($n, $HotkeyLayouts.Count)) - 1]
    return [ordered]@{
        input_enable_hotkey_btn       = '106'
        input_save_state_btn          = $h.Save
        input_load_state_btn          = $h.Load
        input_hold_fast_forward_btn   = $h.Ff
        input_toggle_fast_forward_btn = 'nul'
        input_hold_slowmotion_btn     = $h.Slow
        input_screenshot_btn          = $h.Shot
        input_state_slot_increase_btn = $(if ($h.Slots) { 'h0right' } else { 'nul' })
        input_state_slot_decrease_btn = $(if ($h.Slots) { 'h0left' } else { 'nul' })
    }
}

function Write-HotkeysFile([int]$n) {
    # Hotkeys.txt next to install.bat: the layout picked, to look up later.
    $h = $HotkeyLayouts[$n - 1]
    $t = @('liteBlue - RetroArch hotkeys', '', "Layout: $($h.Name)", '',
           'Hold L3 (press the left stick in), then press the second button:', '') +
         @($h.Lines | ForEach-Object { "  $_" }) +
         @('', 'Home: tap = RetroArch menu, double-tap = close the game.', '',
           'To change: frontBlue > Settings > Hotkeys.')
    try { [IO.File]::WriteAllText((Join-Path $Root 'Hotkeys.txt'), (($t -join "`r`n") + "`r`n"), (New-Object Text.UTF8Encoding $false)) } catch { }
}

function Get-RetroArchProfiles {
    # Downloads RetroArch's official controller profiles; keeps the Android ones in downloads\autoconfig\android.
    $zip = Join-Path $DownloadDir 'autoconfig.zip'
    $dir = Join-Path $DownloadDir 'autoconfig'
    try {
        Invoke-WebRequest -UseBasicParsing -UserAgent $UserAgent -Uri $RaProfileZipUrl -OutFile $zip
        Expand-Archive -Path $zip -DestinationPath $dir -Force
        Remove-Item $zip -Force
    } catch { Write-Warn2 "RetroArch's controller profiles could not be downloaded ($($_.Exception.Message)). Other controllers use RetroArch's generic layout." }
    return (Test-Path (Join-Path $dir 'android'))
}

function Install-RetroArchProfiles([switch]$AddOnly) {
    # Copies the official Android profiles (if downloaded) and ours to the shared folder. $true when ours is there.
    # -AddOnly (update): only profiles that aren't there yet; one the user changed or made is never replaced.
    $official = Join-Path $DownloadDir 'autoconfig\android'
    if ($AddOnly) {
        $t = '/data/local/tmp/liteblue_autoconfig'
        Invoke-Adb shell "rm -r $t 2>/dev/null; mkdir -p $t $RaProfileDir/android" -AllowFail | Out-Null
        if (Test-Path $official) { Invoke-Adb push (Join-Path $official '.') "$t/" -AllowFail | Out-Null }
        foreach ($f in Get-ChildItem $RaOwnProfiles -File -Filter *.cfg) { Invoke-Adb push $f.FullName "$t/$($f.Name)" -AllowFail | Out-Null }
        Invoke-Adb shell "cp -n $t/* $RaProfileDir/android/ 2>/dev/null; rm -r $t" -AllowFail | Out-Null
        return [bool]((Invoke-Adb shell "grep -c . '$RaProfileDir/android/retrogame_joypad.cfg' 2>/dev/null" -AllowFail | Select-Object -First 1) -match '^[1-9]')
    }
    Invoke-Adb shell "mkdir -p $RaProfileDir/android" -AllowFail | Out-Null
    if (Test-Path $official) { Invoke-Adb push (Join-Path $official '.') "$RaProfileDir/android/" -AllowFail | Out-Null }
    foreach ($f in Get-ChildItem $RaOwnProfiles -File -Filter *.cfg) { Invoke-Adb push $f.FullName "$RaProfileDir/android/$($f.Name)" -AllowFail | Out-Null }
    return [bool]((Invoke-Adb shell "cat '$RaProfileDir/android/retrogame_joypad.cfg' 2>/dev/null" -AllowFail) -contains 'input_menu_toggle_btn = "4"')
}

function Set-RetroArchDefaults {
    # Merges config/retroarch-defaults.cfg into RetroArch's own retroarch.cfg: only those keys
    # are replaced or added, everything else is kept. Returns $true when verified.
    # -Skip: keys to leave out (the hotkeys, when the controller profile is missing).
    # -Set: keys to set on top of the file (e.g. video_shader_enable = true for the retro look).
    # -Update: a setting the user changed since liteBlue set it (value differs from liteBlue's record) is kept;
    # everything else gets liteBlue's value. Without a record (first install, RetroArch reinstalled) all are applied.
    param([string[]]$Skip = @(), [hashtable]$Set = @{}, [switch]$Update)
    $want = [ordered]@{}
    foreach ($l in Get-Content $RaDefaults) { if ($l -match '^\s*([A-Za-z0-9_]+)\s*=\s*"(.*)"\s*$' -and $Skip -notcontains $matches[1]) { $want[$matches[1]] = $matches[2] } }
    foreach ($k in $Set.Keys) { $want[$k] = $Set[$k] }
    # RetroArch asks for storage access on its first start ("You need to grant access to Read External
    # Storage, Write External Storage") and waits there: grant it beforehand so it starts straight up.
    foreach ($p in 'READ_EXTERNAL_STORAGE', 'WRITE_EXTERNAL_STORAGE') { Invoke-Adb shell pm grant $RaPkg "android.permission.$p" -AllowFail | Out-Null }
    # The folder belongs to RetroArch: let RetroArch create it (first start) instead of creating it here.
    if (-not ((Invoke-Adb shell "ls $RaCfg 2>/dev/null" -AllowFail) -match 'retroarch.cfg')) {
        Write-Host '    RetroArch''s first start: it unpacks its own files (about half a minute) ...'
        Invoke-Adb shell monkey -p $RaPkg -c android.intent.category.LAUNCHER 1 -AllowFail | Out-Null
        for ($i = 0; $i -lt 20; $i++) {
            Start-Sleep -Seconds 1
            if ((Invoke-Adb shell "ls $RaCfg 2>/dev/null" -AllowFail) -match 'retroarch.cfg') { break }
        }
    }
    # On its first start RetroArch unpacks its own files ("Extracting: base.apk") and then writes
    # bundle_assets_extract_last_version (= version_current; it writes "0" before that) into retroarch.cfg. Stopping it earlier leaves it out,
    # and RetroArch unpacks again at every start (the core installer would then never get through).
    # Two tries: the second one restarts RetroArch. If it still never finishes, the core install is skipped with a warning.
    $mark = "grep -c '^bundle_assets_extract_last_version = .[1-9]' $RaCfg 2>/dev/null"
    $script:RaFirstStartOk = ((Invoke-Adb shell $mark -AllowFail | Select-Object -First 1) -eq '1')
    for ($try = 1; $try -le 2 -and -not $script:RaFirstStartOk; $try++) {
        if ($try -eq 2) { Invoke-Adb shell am force-stop $RaPkg -AllowFail | Out-Null; Start-Sleep -Seconds 1 }
        if (-not (Invoke-Adb shell "pidof $RaPkg" -AllowFail)) {
            Invoke-Adb shell monkey -p $RaPkg -c android.intent.category.LAUNCHER 1 -AllowFail | Out-Null
        }
        for ($i = 0; $i -lt 120; $i++) {
            Start-Sleep -Seconds 1
            if ((Invoke-Adb shell $mark -AllowFail | Select-Object -First 1) -eq '1') { Start-Sleep -Seconds 2; $script:RaFirstStartOk = $true; break }
        }
    }
    if (-not $script:RaFirstStartOk) {
        Write-Warn2 'RetroArch did not finish its first start. Open RetroArch once on the handheld, wait for its menu, then run the installer again.'
    }
    # RetroArch rewrites its file when it exits, so it must not be running while we edit.
    Invoke-Adb shell am force-stop $RaPkg -AllowFail | Out-Null
    $lines = @(Invoke-Adb shell "cat $RaCfg 2>/dev/null" -AllowFail | Where-Object { $_ -notmatch '^cat: ' })
    $recLines = if ($Update) { @(Invoke-Adb shell "cat '$RaRecord' 2>/dev/null" -AllowFail) } else { @() }
    $kept = Select-UserChanged $want $lines $recLines $Update
    $seen = @{}
    $out = foreach ($l in $lines) {
        if ($l -match '^([A-Za-z0-9_]+) = ' -and $want.Contains($matches[1])) { $seen[$matches[1]] = $true; "$($matches[1]) = `"$($want[$matches[1]])`"" }
        else { $l }
    }
    $out = @($out) + @($want.Keys | Where-Object { -not $seen[$_] } | ForEach-Object { "$_ = `"$($want[$_])`"" })
    $newn = @($out | Where-Object { $_ }).Count
    # Never write a result that lost lines (e.g. if reading the old file failed).
    if ($newn -lt @($lines | Where-Object { $_ }).Count -or $newn -lt $want.Count) { return $false }
    $tmp = [IO.Path]::GetTempFileName()
    [IO.File]::WriteAllText($tmp, (($out -join "`n") + "`n"), (New-Object Text.UTF8Encoding $false))
    Invoke-Adb push $tmp /data/local/tmp/stocklite_ra.cfg -AllowFail | Out-Null
    Remove-Item $tmp -Force
    # Only overwrite when the new file arrived complete. cat > keeps the file's owner (RetroArch);
    # chmod keeps it writable for RetroArch either way.
    Invoke-Adb shell "[ `$(grep -c . /data/local/tmp/stocklite_ra.cfg 2>/dev/null) = $newn ] && cat /data/local/tmp/stocklite_ra.cfg > $RaCfg && chmod 666 $RaCfg; rm -f /data/local/tmp/stocklite_ra.cfg" -AllowFail | Out-Null
    $check = @(Invoke-Adb shell "cat $RaCfg 2>/dev/null" -AllowFail)
    foreach ($k in $want.Keys) { if ($check -notcontains "$k = `"$($want[$k])`"") { return $false } }
    Save-LiteBlueRecord $RaRecord $want $kept
    return $true
}

# ---------------------------------------------------------------- what liteBlue set (for updates)
# For each settings file liteBlue writes, a copy of the values it set is kept in /sdcard/RetroArch/liteblue/.
# An update compares: value still as liteBlue set it -> liteBlue's new value; value changed -> the user's, kept.
$RecordDir = '/sdcard/RetroArch/liteblue'
$RaRecord  = "$RecordDir/retroarch.cfg"

function Select-UserChanged($want, [string[]]$lines, [string[]]$recLines, [bool]$update) {
    # Removes from $want (ordered dictionary) the settings the user changed; returns them (key -> liteBlue's old value).
    # $recLines = the record file's lines (what liteBlue set last time).
    $kept = [ordered]@{}
    if (-not $update) { return $kept }
    $rec = @{}
    foreach ($l in @($recLines)) { if ($l -match '^([A-Za-z0-9_.-]+) = "(.*)"$') { $rec[$matches[1]] = $matches[2] } }
    if (-not $rec.Count) { return $kept }   # no record: everything gets liteBlue's values
    $cur = @{}
    foreach ($l in $lines) { if ($l -match '^([A-Za-z0-9_.-]+) = "(.*)"$') { $cur[$matches[1]] = $matches[2] } }
    foreach ($k in @($want.Keys)) {
        if ($cur.ContainsKey($k) -and $rec.ContainsKey($k) -and $cur[$k] -ne $rec[$k]) { $kept[$k] = $rec[$k]; $want.Remove($k) }
    }
    return $kept
}

function Get-RecordText($want, $kept) {
    $all = [ordered]@{}
    foreach ($k in $want.Keys) { $all[$k] = $want[$k] }
    foreach ($k in $kept.Keys) { $all[$k] = $kept[$k] }   # still liteBlue's old value: the user's own stays recognised
    return ((@($all.Keys | ForEach-Object { "$_ = `"$($all[$_])`"" }) -join "`n") + "`n")
}

function Read-DeviceFiles([string[]]$paths) {
    # Reads many files on the handheld in ONE adb call. Returns path -> lines (missing file = no lines).
    $res = @{}
    foreach ($p in $paths) { $res[$p] = New-Object System.Collections.ArrayList }
    $tmp = [IO.Path]::GetTempFileName()
    $sh = @($paths | ForEach-Object { "echo '@@LB@@ $_'; cat `"$_`" 2>/dev/null; echo" })
    [IO.File]::WriteAllText($tmp, (($sh -join "`n") + "`n"), (New-Object Text.UTF8Encoding $false))
    Invoke-Adb push $tmp /data/local/tmp/liteblue_read.sh -AllowFail | Out-Null
    Remove-Item $tmp -Force
    $cur = $null
    foreach ($l in @(Invoke-Adb shell 'sh /data/local/tmp/liteblue_read.sh; rm -f /data/local/tmp/liteblue_read.sh' -AllowFail)) {
        if ($l -like '@@LB@@ *') { $cur = $l.Substring(7) }
        elseif ($cur -and $res.ContainsKey($cur)) { [void]$res[$cur].Add($l) }
    }
    return $res
}

function Write-DeviceFiles([hashtable]$files) {
    # Writes many text files on the handheld with one push and one shell call (folders created as needed).
    # 'cat >' keeps an existing file's owner (an app's own file stays writable for it).
    $stage = Join-Path ([IO.Path]::GetTempPath()) ('liteblue_stage_' + [guid]::NewGuid().ToString('N'))
    New-Item -ItemType Directory $stage | Out-Null
    $sh = New-Object System.Collections.ArrayList
    $i = 0
    foreach ($dest in $files.Keys) {
        $i++
        [IO.File]::WriteAllText((Join-Path $stage "$i.txt"), $files[$dest], (New-Object Text.UTF8Encoding $false))
        $dir = $dest.Substring(0, $dest.LastIndexOf('/'))
        [void]$sh.Add("mkdir -p `"$dir`" && cat /data/local/tmp/liteblue_stage/$i.txt > `"$dest`"")
    }
    [IO.File]::WriteAllText((Join-Path $stage 'write.sh'), (($sh -join "`n") + "`n"), (New-Object Text.UTF8Encoding $false))
    Invoke-Adb shell 'rm -rf /data/local/tmp/liteblue_stage' -AllowFail | Out-Null
    Invoke-Adb push $stage /data/local/tmp/liteblue_stage -AllowFail | Out-Null
    Invoke-Adb shell 'sh /data/local/tmp/liteblue_stage/write.sh; rm -rf /data/local/tmp/liteblue_stage' -AllowFail | Out-Null
    Remove-Item $stage -Recurse -Force
}

function Save-LiteBlueRecord([string]$record, $want, $kept) {
    $tmp = [IO.Path]::GetTempFileName()
    [IO.File]::WriteAllText($tmp, (Get-RecordText $want $kept), (New-Object Text.UTF8Encoding $false))
    Invoke-Adb shell "mkdir -p '$(Split-Path $record -Parent | ForEach-Object { $_ -replace '\\', '/' })'" -AllowFail | Out-Null
    Invoke-Adb push $tmp $record -AllowFail | Out-Null
    Remove-Item $tmp -Force
}

# ---------------------------------------------------------------- RetroArch cores
# Cores can't be copied into RetroArch from outside (its core folder is private to the app, and Android
# refuses to load cores from anywhere else), so RetroArch installs them itself: the installer drives
# RetroArch's own Load Core > Install or Restore a Core menu with taps, one core at a time.
$RaCoreList = Join-Path $Root 'config/retroarch-cores.txt'
$RaCoreUrl  = 'https://buildbot.libretro.com/nightly/android/latest/arm64-v8a'
$RaFiles    = "/sdcard/Android/data/$RaPkg/files"

function Get-RetroArchCoreNames {
    if (-not (Test-Path $RaCoreList)) { return @() }
    return @(Get-Content $RaCoreList | ForEach-Object { ($_ -replace '#.*$', '').Trim() } | Where-Object { $_ -match '^[a-z0-9_]+$' })
}

function Get-CorePack($dir, $pack = $CorePack) {
    # The tested core pack: from apks\ (offline use), an earlier download, or the release. Checks its
    # SHA-256 and unpacks the cores into $dir. Returns $true if the pack was used.
    $ok = { param($f) (Test-Path -LiteralPath $f) -and (Get-FileHash -Algorithm SHA256 -LiteralPath $f).Hash -eq $pack.Sha256 }
    $zip = Join-Path $LocalApkDir $pack.File
    if (-not (& $ok $zip)) {
        $zip = Join-Path $DownloadDir $pack.File
        if (-not (& $ok $zip)) {
            try { Invoke-WebRequest -UseBasicParsing -UserAgent $UserAgent -Uri $pack.Url -OutFile $zip } catch { }
            if (-not (& $ok $zip)) { Remove-Item -LiteralPath $zip -ErrorAction SilentlyContinue; return $false }
        }
    }
    try {
        Add-Type -AssemblyName System.IO.Compression.FileSystem
        $z = [IO.Compression.ZipFile]::OpenRead($zip)
        try {
            foreach ($e in $z.Entries) {
                if ($e.Name -like '*_libretro_android.so') { [IO.Compression.ZipFileExtensions]::ExtractToFile($e, (Join-Path $dir $e.Name), $true) }
            }
        } finally { $z.Dispose() }
    } catch { return $false }
    return $true
}

function Get-RetroArchCores([switch]$NewOnly) {
    # The tested core pack first; any core not in it (or everything, if the pack can't be had) comes
    # from libretro's official buildbot (latest build). Unpacked to downloads\cores. Returns the .so paths.
    $dir = Join-Path $DownloadDir 'cores'
    New-Item -ItemType Directory -Force $dir | Out-Null
    # -NewOnly: just the cores that came after the pack the handheld has.
    $packed = Get-CorePack $dir $(if ($NewOnly) { $CorePackNew } else { $CorePack })
    $script:CoresFromPack = [bool]$packed   # remembered on the handheld only when the tested pack was installed
    if ($packed) { Write-Ok "Tested core pack $($CorePack.Date)" }
    else { Write-Info2 "The tested core pack could not be downloaded: RetroArch cores come from libretro's latest builds instead." }
    $files = @(); $failed = @()
    foreach ($c in $(if ($NewOnly) { $CorePackNew.Cores } else { Get-RetroArchCoreNames })) {
        $so = Join-Path $dir "${c}_libretro_android.so"
        if (-not ($packed -and (Test-Path $so))) {
            $zip = "$so.zip"
            try {
                if ($c -eq 'hatarib') {
                    # hatariB's own release (zip with cores/hatarib.so).
                    Invoke-WebRequest -UseBasicParsing -UserAgent $UserAgent -Uri $HatariB.Url -OutFile $zip
                    Add-Type -AssemblyName System.IO.Compression.FileSystem
                    $za = [IO.Compression.ZipFile]::OpenRead($zip)
                    try {
                        $e = $za.Entries | Where-Object { $_.FullName -eq $HatariB.Member } | Select-Object -First 1
                        if (-not $e) { throw 'hatariB zip has no core' }
                        [IO.Compression.ZipFileExtensions]::ExtractToFile($e, "$so.new", $true)
                    } finally { $za.Dispose() }
                    if ((Get-FileHash -Algorithm SHA256 -LiteralPath "$so.new").Hash -ne $HatariB.Sha256) { throw 'hatariB checksum differs' }
                    Move-Item -LiteralPath "$so.new" -Destination $so -Force
                } else {
                    Invoke-WebRequest -UseBasicParsing -UserAgent $UserAgent -Uri "$RaCoreUrl/${c}_libretro_android.so.zip" -OutFile $zip
                    Expand-Archive -Path $zip -DestinationPath $dir -Force
                }
                Remove-Item $zip -Force
            } catch {
                Remove-Item "$so.new" -ErrorAction SilentlyContinue
                Remove-Item $zip -ErrorAction SilentlyContinue
                if (-not (Test-Path $so)) { $failed += $c; continue }   # keep an older copy from an earlier run
            }
        }
        if ((Get-Item $so).Length -gt 50KB) { $files += $so } else { $failed += $c }
    }
    if ($failed) { Write-Warn2 "Cores not downloaded: $($failed -join ', '). Get them in RetroArch: Main Menu > Load Core > Download a Core." }
    return $files
}

function Find-RaMenuIcons([byte[]]$b, [int]$x = 35) {
    # Raw screencap (16-byte header, RGBA): returns the screen rows of RetroArch (glui) menu entries
    # with a "hamburger" icon (three short white bars), such as "Install or Restore a Core".
    $w = [BitConverter]::ToInt32($b, 0); $h = [BitConverter]::ToInt32($b, 4)
    $runs = New-Object System.Collections.ArrayList; $start = -1
    for ($y = 0; $y -lt $h; $y++) {
        $o = 16 + ($y * $w + $x) * 4
        $white = (([int]$b[$o] + $b[$o + 1] + $b[$o + 2]) / 3) -gt 200
        if ($white -and $start -lt 0) { $start = $y }
        elseif (-not $white -and $start -ge 0) { [void]$runs.Add(@($start, ($y - $start))); $start = -1 }
    }
    $hits = @()
    for ($i = 0; $i + 2 -lt $runs.Count; $i++) {
        $a = $runs[$i]; $m = $runs[$i + 1]; $c = $runs[$i + 2]
        $bars = ($a[1] -ge 3 -and $a[1] -le 9 -and $m[1] -ge 3 -and $m[1] -le 9 -and $c[1] -ge 3 -and $c[1] -le 9)
        $d1 = $m[0] - $a[0]; $d2 = $c[0] - $m[0]
        if ($bars -and $d1 -ge 11 -and $d1 -le 19 -and $d2 -ge 11 -and $d2 -le 19) { $hits += [int]($m[0] + $m[1] / 2); $i += 2 }
    }
    return $hits
}

function Find-RaHighlight([byte[]]$b, [int]$x = 400) {
    # Raw screencap: top and bottom row of RetroArch's green "selected entry" bar, or $null.
    $w = [BitConverter]::ToInt32($b, 0); $h = [BitConverter]::ToInt32($b, 4)
    $top = -1; $bottom = -1
    for ($y = 0; $y -lt $h; $y++) {
        $o = 16 + ($y * $w + $x) * 4
        if (([int]$b[$o + 1] - $b[$o]) -gt 40 -and $b[$o + 1] -gt 90) { if ($top -lt 0) { $top = $y }; $bottom = $y + 1 }
        elseif ($top -ge 0) { break }
    }
    if ($top -lt 0) { return $null }
    return @($top, $bottom)
}

function Get-RaScreen {
    # Raw screenshot of the device as bytes (16-byte header + RGBA), or $null.
    $raw = Join-Path $env:TEMP 'stocklite_screen.raw'
    Invoke-Adb shell 'screencap /data/local/tmp/stocklite_screen.raw' -AllowFail | Out-Null
    Invoke-Adb pull /data/local/tmp/stocklite_screen.raw $raw -AllowFail | Out-Null
    if (-not (Test-Path $raw)) { return $null }
    $b = [IO.File]::ReadAllBytes($raw)
    Remove-Item $raw -Force
    return ,$b
}

function Test-RaMainMenu([byte[]]$b) {
    # Main Menu on screen: the selected (green) entry is the first one, exactly where we first saw it.
    $h = Find-RaHighlight $b; $m = $script:RaMain
    return [bool]($h -and $m -and [math]::Abs($h[0] - $m[0]) -le 3 -and [math]::Abs(($h[1] - $h[0]) - ($m[1] - $m[0])) -le 3)
}

function Wait-RaScreen([scriptblock]$test, [int]$ms = 3000) {
    # Reads the screen (~0.2 s each) until $test returns something; that result, or $null on timeout.
    $t = [Diagnostics.Stopwatch]::StartNew()
    do { $b = Get-RaScreen; if ($b) { $r = & $test $b; if ($r) { return $r } } } while ($t.ElapsedMilliseconds -lt $ms)
    return $null
}

function Start-RetroArchForCores {
    # RetroArch with a temporary copy of its config: touch menu (glui) without animations, log on,
    # our staging folder as its "Downloads" folder, and nothing saved back. Waits until the menu is up.
    $stage = "$RaFiles/stocklite-cores"
    $extra = [ordered]@{ config_save_on_exit = 'false'; core_assets_directory = $stage; log_verbosity = 'true'; frontend_log_level = '1'
        menu_driver = 'glui'; menu_pointer_enable = 'true'; menu_show_load_core = 'true'; menu_show_core_updater = 'true'
        materialui_icons_enable = 'true'; materialui_menu_transition_animation = '3'; menu_horizontal_animation = 'false'
        input_overlay_enable = 'false'; kiosk_mode_enable = 'false' }
    $tmp = [IO.Path]::GetTempFileName()
    [IO.File]::WriteAllText($tmp, (($extra.Keys | ForEach-Object { "$_ = `"$($extra[$_])`"" }) -join "`n") + "`n", (New-Object Text.UTF8Encoding $false))
    Invoke-Adb push $tmp /data/local/tmp/stocklite_cores_extra.cfg -AllowFail | Out-Null
    Remove-Item $tmp -Force
    $drop = ($extra.Keys | ForEach-Object { "-e '^$_ '" }) -join ' '
    Invoke-Adb shell "am force-stop $RaPkg; mkdir -p $stage; rm -f $stage/*; grep -v $drop $RaCfg > $RaFiles/stocklite-cores.cfg; cat /data/local/tmp/stocklite_cores_extra.cfg >> $RaFiles/stocklite-cores.cfg; rm -f /data/local/tmp/stocklite_cores_extra.cfg; logcat -c" -AllowFail | Out-Null
    Invoke-Adb shell am start -n "$RaPkg/com.retroarch.browser.retroactivity.RetroActivityFuture" -e CONFIGFILE "$RaFiles/stocklite-cores.cfg" -AllowFail | Out-Null
    $script:RaMain = $null
    Get-UiNodes | Out-Null   # only to close Anbernic's update message if it is there: RetroArch's own menu can't be read this way
    for ($i = 0; $i -lt 40; $i++) {
        Start-Sleep -Milliseconds 500
        if ((Invoke-Adb shell "logcat -d -s RetroArch 2>/dev/null | grep -c 'Loading history file'" -AllowFail | Select-Object -First 1) -match '^[1-9]') {
            # Remember where the Main Menu's first entry (Load Core) is: the green bar once it holds still.
            foreach ($try in 1..2) {
                $script:prevHl = $null
                $script:RaMain = Wait-RaScreen { param($b) $h = Find-RaHighlight $b; $k = "$h"; $same = ($h -and $k -eq $script:prevHl); $script:prevHl = $k; if ($same) { ,$h } } 6000
                if ($script:RaMain) { return $true }
                # Something may have come up over RetroArch's menu meanwhile: this closes what we know.
                $on = (@(Get-UiNodes | Where-Object { $_.Text } | Select-Object -First 8 -ExpandProperty Text)) -join ' | '
                Write-Host "      (RetroArch's menu not seen, try $try; on screen: $on)"
            }
            return $false
        }
    }
    return $false
}

function Install-RetroArchCore($so) {
    # One core: Main Menu > Load Core > (end of the list) Install or Restore a Core > the file.
    # Each step waits for the screen it expects instead of a fixed time.
    $stage = "$RaFiles/stocklite-cores"
    Invoke-Adb shell "rm -f $stage/*" -AllowFail | Out-Null
    Invoke-Adb push $so "$stage/" -AllowFail | Out-Null
    if (-not (Wait-RaScreen { param($b) Test-RaMainMenu $b })) { $script:RaWhy = "no main menu (first $($script:RaMain), now $(Find-RaHighlight (Get-RaScreen)))"; return $false }
    $m = $script:RaMain
    # Load Core list, flung to its end until it holds still: the last "hamburger" icon is Install or Restore a Core
    Invoke-Adb shell "input tap 400 $([int](($m[0] + $m[1]) / 2)); sleep 0.3; input swipe 400 620 400 120 100; input swipe 400 620 400 120 100; input swipe 400 620 400 120 100" -AllowFail | Out-Null
    $prev = $null; $y = $null
    for ($i = 0; $i -lt 20 -and -not $y; $i++) {
        $b = Get-RaScreen; if (-not $b) { continue }
        $rows = @(Find-RaMenuIcons $b); $key = $rows -join ','
        if ($key -eq $prev) {
            # Nothing but cores in sight (a long list on a handheld that has them already): on to the end. Install or
            # Restore always has "Start Remote RetroPad" below it, so too close to the bottom = not the end yet either.
            if (-not $rows -or $rows[-1] -gt ([BitConverter]::ToInt32($b, 4) - 100)) { Invoke-Adb shell 'input swipe 400 620 400 120 100' -AllowFail | Out-Null; $prev = $null; continue }
            $y = $rows[-1]
        }
        $prev = $key
    }
    if (-not $y) { $script:RaWhy = "no end of the core list (rows $prev)"; return $false }
    Invoke-Adb shell "input tap 400 $y" -AllowFail | Out-Null
    # File list: "Parent Directory" selected at the top (a shorter bar than the Main Menu's), our one core file below it
    $hl = Wait-RaScreen { param($b) $h = Find-RaHighlight $b; if ($h -and [math]::Abs($h[0] - $m[0]) -le 3 -and [math]::Abs(($h[1] - $h[0]) - ($m[1] - $m[0])) -gt 5) { ,$h } }
    if (-not $hl) { $script:RaWhy = "no file list (main $m, now $(Find-RaHighlight (Get-RaScreen)))"; return $false }
    Invoke-Adb shell "logcat -c; input tap 300 $([int]($hl[1] + ($hl[1] - $hl[0]) / 2))" -AllowFail | Out-Null
    for ($i = 0; $i -lt 50; $i++) {
        Start-Sleep -Milliseconds 150
        $n = Invoke-Adb shell "logcat -d -s RetroArch 2>/dev/null | grep -c -e 'Wrote to cache file' -e 'already installed'" -AllowFail | Select-Object -First 1
        if ("$n" -match '^[1-9]') { return $true }
    }
    $script:RaWhy = 'no answer after the tap'
    return $false
}

function Install-RetroArchCores($soFiles) {
    # Returns the number of cores installed (or already there).
    if (-not $soFiles) { return 0 }
    if ($script:RaFirstStartOk -eq $false) { Write-Warn2 'RetroArch cores skipped (RetroArch did not finish its first start, see above).'; return 0 }
    if (-not (Start-RetroArchForCores) -and -not (Start-RetroArchForCores)) {
        Write-Warn2 "RetroArch's menu did not come up, so no cores were installed. Run the installer again and pick Repair."
        return 0
    }
    $ok = 0; $failed = @()
    foreach ($so in $soFiles) {
        $name = (Split-Path $so -Leaf) -replace '_libretro_android\.so$', ''
        $done = Install-RetroArchCore $so
        if (-not $done) {
            Write-Host "      (core $name, first try: $($script:RaWhy))"
            # Start over from a fresh RetroArch once (a missed tap leaves it on another screen).
            if (Start-RetroArchForCores) { $done = Install-RetroArchCore $so }
        }
        if ($done) { $ok++ } else { $failed += $name }
        Write-Host ("`r    {0,2} of {1} cores done ({2})          " -f ($ok + $failed.Count), @($soFiles).Count, $name) -NoNewline
    }
    Write-Host ''
    Invoke-Adb shell "am force-stop $RaPkg; rm -rf $RaFiles/stocklite-cores $RaFiles/stocklite-cores.cfg /data/local/tmp/stocklite_screen.raw" -AllowFail | Out-Null
    if ($failed) { Write-Warn2 "Cores not installed: $($failed -join ', '). Get them in RetroArch: Main Menu > Load Core > Download a Core." }
    return $ok
}

# ---------------------------------------------------------------- liteBlue shader
# config/shaders: liteBlue, a Vulkan (slang) conversion of fakelottes-geom-mini. Copied to
# RetroArch/shaders/liteBlue and set as RetroArch's global shader preset (used when shaders are on).
$LiteBlueDir = Join-Path $Root 'config/shaders'

# Newer shaders that RetroArch 1.22.2 doesn't include ("slang-shaders:<path>" in config/systems.txt): Pixel Transparency 3.1 from
# its author's own repository (Matt Akins, MIT), pinned to the 3.1 release. Downloaded on the computer (never stored
# in this repo) with every file they include, keeping the folder layout so their relative paths work.
$SlangCommit   = '2fb04ce55e91ae0334c6d211d471f8f4c275b5ad'
$SlangBase     = "https://raw.githubusercontent.com/mattakins/Pixel_Transparency/$SlangCommit/"
$SlangLocalDir = Join-Path $DownloadDir 'slang-shaders'
$SlangDevice   = '/storage/emulated/0/RetroArch/shaders/liteBlue/slang-shaders'

function Get-SlangShaders($platforms) {
    # Downloads each slang-shaders: preset the picked systems need. Returns the preset paths that are complete.
    $ok = @()
    $presets = @($platforms | Where-Object { $_.Shader -match '=slang-shaders:' } |
        ForEach-Object { (($_.Shader -split '=', 2)[1] -split ';')[0] -replace '^slang-shaders:', '' } | Sort-Object -Unique)
    foreach ($preset in $presets) {
        $todo = New-Object System.Collections.Queue; $todo.Enqueue($preset); $seen = @{}; $good = $true
        while ($todo.Count) {
            $rel = $todo.Dequeue()
            if ($seen[$rel]) { continue }; $seen[$rel] = $true
            $dest = Join-Path $SlangLocalDir ($rel -replace '/', '\')
            try {
                New-Item -ItemType Directory -Force (Split-Path $dest) | Out-Null
                Invoke-WebRequest -UseBasicParsing -UserAgent $UserAgent -Uri ($SlangBase + [Uri]::EscapeUriString($rel)) -OutFile $dest
            } catch { $good = $false; break }
            $dir = ($rel -replace '/[^/]*$', '')
            foreach ($l in Get-Content $dest) {
                $ref = $null
                if ($rel -like '*.slangp' -and $l -match '^\s*shader\d+\s*=\s*"?([^"]+?)"?\s*$') { $ref = $matches[1] }
                elseif ($l -match '^\s*#include\s+"([^"]+)"') { $ref = $matches[1] }
                if (-not $ref) { continue }
                $parts = New-Object System.Collections.ArrayList
                foreach ($s in (($dir + '/' + $ref) -split '/')) {
                    if ($s -eq '..') { if ($parts.Count) { $parts.RemoveAt($parts.Count - 1) } }
                    elseif ($s -and $s -ne '.') { [void]$parts.Add($s) }
                }
                $todo.Enqueue(($parts -join '/'))
            }
        }
        if ($good) { $ok += $preset }
    }
    return $ok
}

function Install-RetroLook($platforms) {
    # "Retro look": one core preset per picked system (RetroArch: config/<core>/<core>.slangp), so only
    # those systems get a shader. liteblue = our CRT shader (copied to RetroArch/shaders/liteBlue);
    # handheld/... = shaders that come with RetroArch (unpacked into its own shader folder).
    # A core preset of the user's own (not ours) is kept. Returns @{ Done; Kept; Failed } (core names).
    $res = @{ Done = @(); Kept = @(); Failed = @() }
    $want = [ordered]@{}
    foreach ($p in $platforms) { if ($p.Shader) { foreach ($s in $p.Shader -split '\s\+\s') { $k, $v = $s -split '=', 2; $want[$k.Trim()] = $v.Trim() } } }
    if (-not $want.Count) { return $res }
    $dest = '/sdcard/RetroArch/shaders/liteBlue'
    if (@($want.Values | Where-Object { $_ -split ';' -match '^liteblue' }).Count) {
        Invoke-Adb shell "mkdir -p $dest/shaders" -AllowFail | Out-Null
        foreach ($n in 'liteBlue') {
            Invoke-Adb push (Join-Path $LiteBlueDir "$n.slangp") "$dest/" -AllowFail | Out-Null
            Invoke-Adb push (Join-Path $LiteBlueDir "shaders/$n.slang") "$dest/shaders/" -AllowFail | Out-Null
        }
    }
    $cfgDir = (Invoke-Adb shell "grep '^rgui_config_directory = ' $RaCfg" -AllowFail | Select-Object -First 1) -replace '^rgui_config_directory = "(.*)"$', '$1'
    if (-not $cfgDir -or $cfgDir -notmatch '^/') { $cfgDir = '/storage/emulated/0/RetroArch/config' }
    $shDir = (Invoke-Adb shell "grep '^video_shader_dir = ' $RaCfg" -AllowFail | Select-Object -First 1) -replace '^video_shader_dir = "(.*)"$', '$1'
    if (-not $shDir -or $shDir -notmatch '^/') { $shDir = "/data/user/0/$RaPkg/shaders" }
    # Downloaded newer shaders (Get-SlangShaders) go next to liteBlue, with their folder layout.
    $haveSlang = @()
    if (Test-Path $SlangLocalDir) {
        Invoke-Adb shell "mkdir -p $SlangDevice" -AllowFail | Out-Null
        foreach ($d in Get-ChildItem $SlangLocalDir -Directory) { Invoke-Adb push $d.FullName "$SlangDevice/" -AllowFail | Out-Null }
        $base = (Get-Item -LiteralPath $SlangLocalDir).FullName   # long form, same as FullName below
        foreach ($f in Get-ChildItem $SlangLocalDir -Recurse -File -Filter *.slangp) {
            $rel = $f.FullName.Substring($base.Length + 1) -replace '\\', '/'
            if ((Invoke-Adb shell "ls '$SlangDevice/$rel' 2>/dev/null" -AllowFail) -match '\.slangp') { $haveSlang += $rel }
        }
    }
    foreach ($core in $want.Keys) {
        # "<core>/<games folder>": RetroArch uses that preset only for games in a folder of that name.
        $file = if ($core -match '/') { "$cfgDir/$core.slangp" } else { "$cfgDir/$core/$core.slangp" }
        # "slang-shaders:<path>;<fallback>": the downloaded shader if it made it onto the handheld, else the fallback.
        $choice = $want[$core] -split ';'
        $pick = $choice[-1]
        foreach ($c in $choice) {
            if ($c -notmatch '^slang-shaders:') { $pick = $c; break }
            if ($haveSlang -contains ($c -replace '^slang-shaders:', '')) { $pick = $c; break }
        }
        $old = Invoke-Adb shell "cat '$file' 2>/dev/null" -AllowFail
        if ("$old" -match '\.(slangp|glslp|cgp)|shader' -and "$old" -notmatch 'liteBlue|LightBlue|shaders_slang/handheld/') { $res.Kept += $core; continue }
        $ref = if ($pick -eq 'liteblue') { "/storage/emulated/0/RetroArch/shaders/liteBlue/liteBlue.slangp" }
               elseif ($pick -match '^slang-shaders:') { "$SlangDevice/$($pick -replace '^slang-shaders:', '')" }
               else { "$shDir/shaders_slang/$pick" }
        $tmp = [IO.Path]::GetTempFileName()
        [IO.File]::WriteAllText($tmp, "#reference `"$ref`"`n", (New-Object Text.UTF8Encoding $false))
        Invoke-Adb shell "mkdir -p '$cfgDir/$(($core -split '/')[0])'" -AllowFail | Out-Null
        Invoke-Adb push $tmp $file -AllowFail | Out-Null
        Remove-Item $tmp -Force
        if ((Invoke-Adb shell "cat '$file' 2>/dev/null" -AllowFail) -match [regex]::Escape($ref)) { $res.Done += $core } else { $res.Failed += $core }
    }
    return $res
}

# ---------------------------------------------------------------- per-system RetroArch settings
# config/retroarch-config/<Core>/<file> is merged into RetroArch's config folder (core options .opt,
# core overrides .cfg): only our keys are replaced or added. RetroArch reads these at every start.
$RaCoreCfgDir = Join-Path $Root 'config/retroarch-config'

# config/devices/<handheld>/... = the same files again, only with what is different on that handheld (a stronger
# chip draws 3D games sharper). They lie on top of the common ones.
function Get-DeviceFile([string]$rel) {
    # The handheld's own version of a config file or folder, or '' when it has none.
    $d = Get-ConnectedDevice
    if (-not $d) { return '' }
    $f = Join-Path $Root "config/devices/$($d.Name)/$rel"
    if (Test-Path -LiteralPath $f) { return $f }
    return ''
}
function Read-CoreFile([string]$path, $want) {
    foreach ($l in Get-Content -LiteralPath $path) { if ($l -match '^\s*([A-Za-z0-9_.-]+)\s*=\s*"(.*)"\s*$') { $want[$matches[1]] = $matches[2] } }
}

function Repair-GameFiles {
    # Settings the user saved for one game (or folder) in RetroArch copy every value of that moment, also the two that crash
    # RetroArch on waking up from sleep: PSP with Vulkan, PlayStation with threaded video. Only those two values are changed.
    $cfgDir = (Invoke-Adb shell "grep '^rgui_config_directory = ' $RaCfg" -AllowFail | Select-Object -First 1) -replace '^rgui_config_directory = "(.*)"$', '$1'
    if (-not $cfgDir -or $cfgDir -notmatch '^/' ) { $cfgDir = '/storage/emulated/0/RetroArch/config' }
    $sh = @(
        "cd '$cfgDir' || exit 0", 'n=0'
        'for f in PPSSPP/*.opt; do grep -qE ''^ppsspp_backend = "(auto|vulkan)"'' "$f" 2>/dev/null && sed -i -E ''s/^ppsspp_backend = "(auto|vulkan)"/ppsspp_backend = "opengl"/'' "$f" && n=$((n+1)); done'
        'for f in PCSX-ReARMed/*.cfg; do grep -q ''^video_threaded = "true"'' "$f" 2>/dev/null && sed -i ''s/^video_threaded = "true"/video_threaded = "false"/'' "$f" && n=$((n+1)); done'
        'echo "fixed $n"') -join "`n"
    $tmp = Join-Path $env:TEMP 'liteblue-games.sh'
    [IO.File]::WriteAllText($tmp, $sh + "`n", (New-Object Text.UTF8Encoding($false)))
    Invoke-Adb push $tmp /data/local/tmp/liteblue-games.sh -AllowFail | Out-Null
    Remove-Item $tmp -ErrorAction SilentlyContinue
    $r = Invoke-Adb shell "sh /data/local/tmp/liteblue-games.sh; rm -f /data/local/tmp/liteblue-games.sh" -AllowFail
    if ("$r" -match 'fixed (\d+)') { return [int]$matches[1] }
    return 0
}
function Set-RetroArchCoreDefaults([switch]$Update) {
    # -Update: settings the user changed since liteBlue set them are kept (see Select-UserChanged).
    $cfgDir = (Invoke-Adb shell "grep '^rgui_config_directory = ' $RaCfg" -AllowFail | Select-Object -First 1) -replace '^rgui_config_directory = "(.*)"$', '$1'
    if (-not $cfgDir -or $cfgDir -notmatch '^/' ) { $cfgDir = '/storage/emulated/0/RetroArch/config' }
    $remapDir = (Invoke-Adb shell "grep '^input_remapping_directory = ' $RaCfg" -AllowFail | Select-Object -First 1) -replace '^input_remapping_directory = "(.*)"$', '$1'
    if (-not $remapDir -or $remapDir -notmatch '^/' ) { $remapDir = "$cfgDir/remaps" }
    # All files are read in one adb call, written in one, and checked in one (one call per file was slow).
    $items = @()
    $own = Get-DeviceFile 'retroarch-config'
    $rels = @(foreach ($dir in @($RaCoreCfgDir, $own) | Where-Object { $_ }) {
        $base = (Get-Item -LiteralPath $dir).FullName
        Get-ChildItem $base -Recurse -File -Include *.opt, *.cfg, *.rmp | ForEach-Object { $_.FullName.Substring($base.Length + 1) -replace '\\', '/' }
    }) | Select-Object -Unique
    foreach ($rel in $rels) {
        # remaps/<Core>/<Core>.rmp goes to RetroArch's remap folder, everything else to the config folder.
        $dest = if ($rel -like 'remaps/*') { "$remapDir/$($rel.Substring(7))" } else { "$cfgDir/$rel" }
        $want = [ordered]@{}
        foreach ($dir in @($RaCoreCfgDir, $own) | Where-Object { $_ }) {
            $f = Join-Path $dir $rel
            if (Test-Path -LiteralPath $f) { Read-CoreFile $f $want }
        }
        $items += [pscustomobject]@{ Dest = $dest; Record = "$RecordDir/$rel"; Want = $want }
    }
    $paths = @($items | ForEach-Object { $_.Dest })
    if ($Update) { $paths += @($items | ForEach-Object { $_.Record }) }
    $now = Read-DeviceFiles $paths
    $write = @{}
    foreach ($it in $items) {
        $lines = @($now[$it.Dest] | Where-Object { $_ -match '^[A-Za-z0-9_.-]+ = ' })
        $recLines = if ($Update) { @($now[$it.Record]) } else { @() }
        $kept = Select-UserChanged $it.Want $lines $recLines $Update
        $seen = @{}
        $out = foreach ($l in $lines) {
            if ($l -match '^([A-Za-z0-9_.-]+) = ' -and $it.Want.Contains($matches[1])) { $seen[$matches[1]] = $true; "$($matches[1]) = `"$($it.Want[$matches[1]])`"" }
            else { $l }
        }
        $out = @($out) + @($it.Want.Keys | Where-Object { -not $seen[$_] } | ForEach-Object { "$_ = `"$($it.Want[$_])`"" })
        $write[$it.Dest] = (($out -join "`n") + "`n")
        $write[$it.Record] = (Get-RecordText $it.Want $kept)
    }
    Write-DeviceFiles $write
    $check = Read-DeviceFiles @($items | ForEach-Object { $_.Dest })
    $ok = $true
    foreach ($it in $items) {
        $bad = @($it.Want.Keys | Where-Object { @($check[$it.Dest]) -notcontains "$_ = `"$($it.Want[$_])`"" })
        if ($bad) { $ok = $false; Write-Host "    (per-system file not as expected: $($it.Dest): $($bad -join ', '))" -ForegroundColor DarkGray }
    }
    return $ok
}

# ---------------------------------------------------------------- Systems
# config/systems.txt: the systems this patch sets up (games folder, name, retro-look shader). liteBlue
# shows each one by itself as soon as its folder in ROMs/ has games in it.
$SystemList = Join-Path $Root 'config/systems.txt'

# BIOS files some systems need (final screen). Optional ones aren't listed. Key = games folder.
$BiosHints = [ordered]@{
    'Saturn'  = 'Saturn: sega_101.bin (Japan) or mpr-17933.bin (US/Europe)'
    'MegaCD'  = 'Mega CD: bios_CD_E.bin (Europe), bios_CD_U.bin (US) or bios_CD_J.bin (Japan)'
    'PCEngineCD' = 'PC Engine CD: syscard3.pce (System Card 3.0)'
    '3DO'     = '3DO: panafz1.bin'
    'ColecoVision' = 'ColecoVision: colecovision.rom'
    'PS2'     = 'PS2: any PlayStation 2 BIOS (e.g. scph39001.bin)'
    'AtariST' = 'Atari ST: tos.img (optional)'
    'Amiga'   = 'Amiga: kick34005.A500 (optional, some games need it)'
}
function Get-BiosHints($systems) {
    $folders = @($systems | ForEach-Object { $_.Folder })
    return @($BiosHints.Keys | Where-Object { $folders -contains $_ } | ForEach-Object { $BiosHints[$_] })
}

function Read-Systems {
    # Returns @(@{ Folder; Label; Shader }) in file order. Shader: "<core folder>=<preset>" or '' (none).
    $list = @()
    if (-not (Test-Path $SystemList)) { return @() }
    foreach ($l in Get-Content $SystemList) {
        if ($l -match '^\s*#' -or -not $l.Trim()) { continue }
        $f = @($l -split '\|' | ForEach-Object { $_.Trim() })
        if ($f.Count -lt 3) { continue }
        $shader = if ($f[2] -match '=') { $f[2] } else { '' }
        $list += [pscustomobject]@{ Folder = $f[0]; Label = $f[1]; Shader = $shader }
    }
    return $list
}

function Write-WrappedList([string]$head, [string[]]$items) {
    # "games found: nes (9), snes (6)," wrapped under the heading.
    $indent = ' ' * (4 + $head.Length + 2)
    $line = "    ${head}: "; $empty = $true   # $empty: nothing listed on this line yet
    for ($i = 0; $i -lt $items.Count; $i++) {
        $part = $items[$i] + $(if ($i -lt $items.Count - 1) { ',' } else { '' })
        if (-not $empty -and ($line.Length + 1 + $part.Length) -gt 86) {
            Write-Host $line.TrimEnd() -ForegroundColor Cyan
            $line = $indent
        } elseif (-not $empty) { $line += ' ' }
        $line += $part; $empty = $false
    }
    Write-Host $line.TrimEnd() -ForegroundColor Cyan
}

# ---------------------------------------------------------------- Your games folder (ROMs template)
# Users copy the ROMs folder (games folder template, ROMs.zip) to the SD card or internal storage and fill
# it. The installer only READS it: it never creates, moves or deletes anything there. It copies ROMs/BIOS
# into RetroArch's system folder (liteBlue finds the ROMs folder and the systems in it by itself).

function Find-RomsFolder {
    # The ROMs folder (any letter case) in the top level of an SD card, else of internal storage.
    # Returns @{ Path; Volume (card ID like 'ABCD-1234', or 'primary'); Name; OnCard } or $null. One quick listing, read-only.
    $out = Invoke-Adb shell 'for v in /storage/*; do case $v in /storage/emulated|/storage/self|/storage/sdcard*) continue;; esac; n=$(ls $v 2>/dev/null | grep -ix roms | head -1); test -z $n || echo $v/$n; done; n=$(ls /storage/emulated/0 | grep -ix roms | head -1); test -z $n || echo /storage/emulated/0/$n' -AllowFail
    foreach ($l in $out) {
        if ($l -match '^/storage/emulated/0/([^/]+)$') { return [pscustomobject]@{ Path = $l; Volume = 'primary'; Name = $Matches[1]; OnCard = $false } }
        if ($l -match '^/storage/([^/]+)/([^/]+)$') { return [pscustomobject]@{ Path = $l; Volume = $Matches[1]; Name = $Matches[2]; OnCard = $true } }
    }
    return $null
}

function Get-RomsFolderCounts($roms) {
    # Folder name (as on the card) -> number of files/folders in it, not counting our ".what goes here.txt" notes.
    $res = @{}
    $out = Invoke-Adb shell "cd $($roms.Path) && for d in *; do [ -d `$d ] && echo `$d:`$(ls -A `$d | grep -cv '^[.]'); done" -AllowFail
    foreach ($l in $out) { if ($l -match '^(.+):(\d+)$') { $res[$Matches[1]] = [int]$Matches[2] } }
    return $res
}

# Files that are somebody's saves, not a BIOS: the Dreamcast's memory cards and settings (Flycast keeps them in the BIOS
# folder, system/dc), and other save files a BIOS folder copied from an old handheld may hold.
$SaveNames = '(vmu_save[^/]*|[^/]*nvmem[^/]*|[^/]*[.](srm|sav|brm|bkr|mcr|mcd|eep|state[0-9]*|auto))$'

# Systems that came after liteBlue 0.9 or 1.0, with the other folder names frontBlue knows them by: people who update have a
# games folder from before, without these.
$NewerFolders = [ordered]@{
    GameCube = @('gamecube', 'nintendogamecube', 'ngc', 'gc')
    Wii      = @('wii', 'nintendowii')
    Atari5200    = @('atari5200', '5200', 'a5200', 'atari5200supersystem')
    Atari7800    = @('atari7800', '7800', 'a7800', 'atari7800prosystem')
    ColecoVision = @('colecovision', 'coleco', 'colecocolecovision', 'cbscolecovision')
    Vectrex      = @('vectrex', 'gcevectrex', 'mbvectrex')
}
function Get-MissingFolders($counts) {
    # Newer systems that have no folder in the games folder yet, under any of their names.
    $have = @($counts.Keys | ForEach-Object { ("$_".ToLower()) -replace '[^a-z0-9]', '' })
    return @($NewerFolders.Keys | Where-Object { $names = $NewerFolders[$_]; -not @($names | Where-Object { $have -contains $_ }).Count })
}
function Add-GamesFolders($roms, [string[]]$names) {
    # Makes empty folders in the games folder (with the note from our template). Nothing that is there is changed.
    # Returns the ones that are there afterwards.
    foreach ($n in $names) {
        Invoke-Adb shell "mkdir '$($roms.Path)/$n'" -AllowFail | Out-Null
        $note = Join-Path $Root "ROMs/$n/.what goes here.txt"
        if (-not (Test-Path -LiteralPath $note)) { $note = Join-Path (Split-Path $Root -Parent) "ROMs/$n/.what goes here.txt" }
        if (Test-Path -LiteralPath $note) {
            Invoke-Adb push $note /data/local/tmp/liteblue-note.txt -AllowFail | Out-Null
            Invoke-Adb shell "cp /data/local/tmp/liteblue-note.txt '$($roms.Path)/$n/.what goes here.txt'; rm -f /data/local/tmp/liteblue-note.txt" -AllowFail | Out-Null
        }
    }
    return @($names | Where-Object { (Invoke-Adb shell "[ -d '$($roms.Path)/$_' ] && echo yes" -AllowFail) -match 'yes' })
}
function Get-ZippedDsGames($roms, $counts) {
    # melonDS only shows unpacked DS games: how many are still packed.
    $f = $counts.Keys | Where-Object { $_ -ieq 'NDS' -or $_ -ieq 'DS' } | Select-Object -First 1
    if (-not $f) { return 0 }
    $n = Invoke-Adb shell "ls '$($roms.Path)/$f' | grep -ciE '[.](zip|7z|rar)$'" -AllowFail | Select-Object -First 1
    if ("$n" -match '^\d+') { return [int]"$n".Trim() }
    return 0
}

function Get-HomePackage {
    # The app that opens with Home right now ('' = Android would ask).
    $r = Invoke-Adb shell cmd package resolve-activity --brief -a android.intent.action.MAIN -c android.intent.category.HOME -AllowFail
    $l = @($r | Where-Object { "$_" -match '^([\w.]+)/' }) | Select-Object -Last 1
    if ("$l" -match '^([\w.]+)/(\S+)') { return $l.Trim() }
    return ''
}

function Copy-RomsBios($roms, $counts) {
    # Copies (never moves) everything in ROMs/BIOS into RetroArch's system folder: files with the same name are replaced,
    # other files there stay (a merge). Saves ($SaveNames) are only copied when the handheld has none of that name, so an
    # Update never puts an old save over a newer one. Returns the number of items copied, or -1 on failure;
    # $script:SavesKept = how many saves on the handheld were left alone.
    $script:SavesKept = 0
    $bios = $counts.Keys | Where-Object { $_ -ieq 'BIOS' } | Select-Object -First 1
    if (-not $bios -or $counts[$bios] -lt 1) { return 0 }
    $sys = Get-RaSystemDir
    # A small script on the handheld, so file names with spaces are handled safely.
    $sh = Join-Path $env:TEMP 'liteblue_bios.sh'
    $script = @'
src="$1"; dst="$2"; re="$3"; list=/data/local/tmp/liteblue_bios.list; n=0; kept=0
[ -n "$src" ] && [ -n "$dst" ] && [ -n "$re" ] || exit 1
mkdir -p "$dst" || exit 1
cd "$src" || exit 1
for f in *; do
  case "$f" in .*) continue;; esac
  [ -e "$f" ] || continue
  find "$f" -type f > "$list"
  if grep -qiE "$re" "$list"; then
    # Saves inside: file by file.
    ok=1
    while IFS= read -r x; do
      if [ -e "$dst/$x" ] && echo "$x" | grep -qiE "$re"; then kept=$((kept+1)); continue; fi
      case "$x" in */*) mkdir -p "$dst/${x%/*}";; esac
      cp -f "$x" "$dst/$x" < /dev/null || ok=0
    done < "$list"
    [ $ok = 1 ] && n=$((n+1))
  else
    cp -rf "$f" "$dst/" && n=$((n+1))
  fi
done
rm -f "$list"
echo "copied:$n kept:$kept"
'@
    [IO.File]::WriteAllText($sh, ($script -replace "`r", ''), (New-Object Text.UTF8Encoding $false))
    Invoke-Adb push $sh /data/local/tmp/liteblue_bios.sh -AllowFail | Out-Null
    Remove-Item $sh -ErrorAction SilentlyContinue
    $r = Invoke-Adb shell "sh /data/local/tmp/liteblue_bios.sh '$($roms.Path)/$bios' '$sys' '$SaveNames'; rm -f /data/local/tmp/liteblue_bios.sh" -AllowFail
    if ("$r" -match 'copied:(\d+) kept:(\d+)') { $script:SavesKept = [int]$Matches[2]; return [int]$Matches[1] }
    return -1
}

$Armsx2Files    = '/sdcard/Android/data/com.armsx2/files'
$Armsx2Settings = Join-Path $Root 'config/armsx2-settings.json'

function Get-MaliSX2Id {
    # The id ARMSX2 gives a driver zip it imports: "local-" + the file name without .zip, lowercase (CustomDriver.makeId).
    return ('local-' + ($MaliSX2.File -replace '\.zip$', '') -replace '[^A-Za-z0-9._-]', '_').ToLower()
}

function Set-Armsx2Settings([bool]$maliDefault = $false) {
    # ARMSX2 keeps its settings privately, but on its very first game start (no settings yet) it copies them from
    # armsx2-settings.json in its data folder (ConfigStore.reconcileReusedFolder). Our copy holds ONLY what liteBlue
    # changes (bigger on-screen messages: osdScale 130 instead of 65; renderer Vulkan; the GPU driver): ARMSX2 reads
    # every missing setting as its own default (Settings.fromJson, optX), so a newer ARMSX2 keeps its new defaults. Placed only when ARMSX2
    # has no such file yet, so nobody's own settings are replaced. Returns $true when our file is in place.
    $ours = Get-DeviceFile 'armsx2-settings.json'
    if (-not $ours) { $ours = $Armsx2Settings }
    if (-not (Test-Path $ours)) { return $false }
    Invoke-Adb shell "[ -d $Armsx2Files ] || { monkey -p com.armsx2 -c android.intent.category.LAUNCHER 1 >/dev/null 2>&1; i=0; while [ `$i -lt 30 ] && [ ! -d $Armsx2Files ]; do sleep 1; i=`$((i+1)); done; sleep 2; am force-stop com.armsx2; }" -AllowFail | Out-Null
    $has = Invoke-Adb shell "[ -s $Armsx2Files/armsx2-settings.json ] && echo yes || echo no" -AllowFail | Select-Object -First 1
    if ("$has".Trim() -ne 'no') { return $false }
    # MaliSX2 as the default GPU driver, when Install-Armsx2Driver will install it at ARMSX2's first start.
    $json = [IO.File]::ReadAllText($ours)
    if ($maliDefault) { $json = $json.Replace('"customDriverId":""', ('"customDriverId":"' + (Get-MaliSX2Id) + '"')) }
    $tmp = Join-Path $env:TEMP 'liteblue-armsx2.json'
    [IO.File]::WriteAllText($tmp, $json, (New-Object Text.UTF8Encoding($false)))
    Invoke-Adb push $tmp /data/local/tmp/liteblue-armsx2.json -AllowFail | Out-Null
    Remove-Item $tmp -ErrorAction SilentlyContinue
    Invoke-Adb shell "cp /data/local/tmp/liteblue-armsx2.json $Armsx2Files/armsx2-settings.json && chmod 666 $Armsx2Files/armsx2-settings.json; rm /data/local/tmp/liteblue-armsx2.json" -AllowFail | Out-Null
    return ((Invoke-Adb shell "grep -c osdScale.:130 $Armsx2Files/armsx2-settings.json" -AllowFail | Select-Object -First 1) -match '^1')
}

function Install-Armsx2Driver($zip) {
    # MaliSX2 offline: ARMSX2 installs a driver zip named in its launch option armsx2.driver_import (LaunchExtras.kt).
    # The option only acts on a game launch, so ARMSX2 is started once with a game path that doesn't exist: with a PS2
    # BIOS in place this also finishes ARMSX2's setup (no setup screens) and loads our settings (Set-Armsx2Settings,
    # MaliSX2 as the default driver). The game then simply fails to start and ARMSX2 is closed. The zip is removed after.
    # Needs the PS2 BIOS copied first. Returns $true when ARMSX2 reports the driver imported.
    $name = Split-Path $zip -Leaf
    if ($name -notmatch '^[A-Za-z0-9._-]+\.zip$') { return $false }
    $dir = "$Armsx2Files/liteblue"
    Invoke-Adb push $zip "/data/local/tmp/$name" -AllowFail | Out-Null
    Invoke-Adb shell "mkdir -p $dir && cp /data/local/tmp/$name $dir/$name && chmod 666 $dir/$name; rm /data/local/tmp/$name" -AllowFail | Out-Null
    Invoke-Adb shell am force-stop com.armsx2 -AllowFail | Out-Null
    Invoke-Adb logcat -c -AllowFail | Out-Null
    Invoke-Adb shell "am start -n com.armsx2/.Main -a android.intent.action.VIEW --es path $dir/liteblue-setup.iso --es armsx2.driver_import $dir/$name" -AllowFail | Out-Null
    $ok = $false
    for ($i = 0; $i -lt 40 -and -not $ok; $i++) {
        Start-Sleep -Milliseconds 500
        $ok = ((Invoke-Adb shell "logcat -d -s LaunchExtras 2>/dev/null | grep -c 'launch driver: imported'" -AllowFail | Select-Object -First 1) -match '^[1-9]')
    }
    Start-Sleep -Seconds 1
    Invoke-Adb shell am force-stop com.armsx2 -AllowFail | Out-Null
    Invoke-Adb shell "rm -f $dir/$name; rmdir $dir" -AllowFail | Out-Null
    return $ok
}

function Set-Armsx2Buttons {
    # The buttons where a real PS2 pad has them (B = Cross, A = Circle, Y = Square, X = Triangle). ARMSX2 goes by letter
    # (A = Cross, B = Circle, X = Square, Y = Triangle) and keeps its button map privately, but it lists button profiles
    # from its inputprofiles folder. So ours is put there and chosen in ARMSX2's own screens: menu > Settings > Controls >
    # Mapping Profiles > liteBlue. Only those four buttons change; in ARMSX2's menus A stays OK and B stays back.
    # Needs a finished ARMSX2 setup (Install-Armsx2Driver). Returns $true once the profile was chosen.
    $src = Join-Path $Root 'config/armsx2-profiles/liteBlue.pad.json'
    if (-not (Test-Path $src)) { return $false }
    Invoke-Adb push $src /data/local/tmp/liteBlue.pad.json -AllowFail | Out-Null
    $dir = "$Armsx2Files/inputprofiles"
    Invoke-Adb shell am force-stop com.armsx2 -AllowFail | Out-Null
    $put = Invoke-Adb shell "mkdir -p $dir; ls $dir | grep -qi '^liteBlue.*pad.json' || { cp /data/local/tmp/liteBlue.pad.json $dir/liteBlue.pad.json && chmod 666 $dir/liteBlue.pad.json; }; rm /data/local/tmp/liteBlue.pad.json; ls $dir | grep -ci '^liteBlue.*pad.json'" -AllowFail | Select-Object -Last 1
    if ("$put" -notmatch '^[1-9]') { return $false }
    Invoke-Adb shell input keyevent KEYCODE_WAKEUP -AllowFail | Out-Null
    Invoke-Adb shell wm dismiss-keyguard -AllowFail | Out-Null
    Invoke-Adb shell monkey -p com.armsx2 -c android.intent.category.LAUNCHER 1 -AllowFail | Out-Null
    $done = $false; $trail = @(); $sw = [Diagnostics.Stopwatch]::StartNew()
    while (-not $done -and $sw.ElapsedMilliseconds -lt 60000) {
        $ui = @(Get-UiNodes | Where-Object { $_.Bottom -gt $_.Top })
        $all = @($ui | ForEach-Object { $_.Text })
        $section = Get-UiNode $ui 'Mapping Profiles'
        $help = Get-UiNode $ui 'Save the button map*'
        $ours = @($ui | Where-Object { $_.Text -ieq 'liteBlue' -and $_.Bottom -lt 635 -and $_.Top -gt 5 }) | Select-Object -First 1
        $later = Get-UiNode $ui 'Not now'
        if ($later) { $trail += 'not now'; Invoke-UiNodeTap $later }                       # ARMSX2 offers another GPU driver
        elseif ($ours -and $help) { $trail += 'chosen'; Invoke-UiNodeTap $ours 900; $done = $true }
        elseif ($section -and -not $help -and $section.Bottom -lt 600 -and $section.Top -gt 5) { $trail += 'open profiles'; Invoke-UiNodeTap $section 900 }
        elseif ($section -or $help -or $all -contains 'Button Mapping' -or $all -contains 'Edit On-Screen Touch Layout' -or $all -contains 'Controller Preview') {
            $trail += 'scroll'; Invoke-Adb shell input swipe 940 560 940 330 400 -AllowFail | Out-Null; Wait-Ui 700 500
        }
        elseif ($all -contains 'All Settings') { $trail += 'controls'; $t = Get-UiNode $ui 'Controls'; if ($t) { Invoke-UiNodeTap $t 1000 } }
        elseif ($all -contains 'Boot BIOS') { $trail += 'settings'; Invoke-Adb shell input tap 140 666 -AllowFail | Out-Null; Wait-Ui 1500 700 }   # its text is below what the screen reader reports
        elseif ($all -contains 'Library' -and ($all -like 'Total games*')) { $trail += 'menu'; Invoke-Adb shell input tap 60 60 -AllowFail | Out-Null; Wait-Ui 1000 600 }
        else { $trail += 'wait'; Start-Sleep -Milliseconds 700 }
    }
    if (-not $done) { Write-Host "    (ARMSX2 buttons: $($trail -join ', ') | $((@($all) | Where-Object { $_ } | Select-Object -First 12) -join ' / '))" -ForegroundColor DarkGray }
    Start-Sleep -Milliseconds 600                                                      # ARMSX2 writes its choice to disk in the background
    Invoke-Adb shell input keyevent KEYCODE_HOME -AllowFail | Out-Null
    Start-Sleep -Milliseconds 600
    Invoke-Adb shell am force-stop com.armsx2 -AllowFail | Out-Null
    return $done
}
function Copy-Ps2Bios($roms, $counts) {
    # PS2 BIOS for ARMSX2: any file of exactly 4 MB (a PS2 BIOS's size) in ROMs/BIOS, plus everything in ROMs/BIOS/ps2 if
    # someone made that folder (any case, any names). ARMSX2 checks them by content (not name) and uses the first valid PS2 BIOS; others are ignored.
    # They are copied (not moved) into ARMSX2's own BIOS folder (Android/data/com.armsx2/files/bios). With a BIOS there,
    # ARMSX2 skips its setup screens when liteBlue starts a game (its own rule for launchers: adoptPreparedSetup).
    # ARMSX2 is started once first so it creates its Android/data folder itself, owned by ARMSX2.
    # Returns the number of files copied, 0 when there is no PS2 BIOS, or -1 on failure.
    $bios = $counts.Keys | Where-Object { $_ -ieq 'BIOS' } | Select-Object -First 1
    if (-not $bios) { return 0 }
    $src = "$($roms.Path)/$bios"
    $sh = Join-Path $env:TEMP 'liteblue_ps2bios.sh'
    $script = @'
src="$1"; dst=/sdcard/Android/data/com.armsx2/files/bios; list=/data/local/tmp/liteblue_ps2.list
: > "$list"
for d in "$src"/*; do case "${d##*/}" in [Pp][Ss]2) for f in "$d"/*; do [ -f "$f" ] && case "${f##*/}" in .*) ;; *) echo "$f" >> "$list";; esac; done;; esac; done
for f in "$src"/*; do case "${f##*/}" in .*) continue;; esac; [ -f "$f" ] && [ "$(stat -c %s "$f")" = 4194304 ] && echo "$f" >> "$list"; done
if [ ! -s "$list" ]; then rm -f "$list"; echo copied:0; exit 0; fi
if [ ! -d /sdcard/Android/data/com.armsx2/files ]; then
  monkey -p com.armsx2 -c android.intent.category.LAUNCHER 1 >/dev/null 2>&1
  i=0; while [ $i -lt 30 ] && [ ! -d /sdcard/Android/data/com.armsx2/files ]; do sleep 1; i=$((i+1)); done
  sleep 2; am force-stop com.armsx2
fi
[ -d /sdcard/Android/data/com.armsx2/files ] || { rm -f "$list"; echo copied:-1; exit 1; }
mkdir -p "$dst" && chmod 777 "$dst" || { rm -f "$list"; echo copied:-1; exit 1; }
n=0
while IFS= read -r f; do cp -f "$f" "$dst/" && chmod 666 "$dst/${f##*/}" && n=$((n+1)); done < "$list"
rm -f "$list"; echo copied:$n
'@
    [IO.File]::WriteAllText($sh, ($script -replace "`r", ''), (New-Object Text.UTF8Encoding $false))
    Invoke-Adb push $sh /data/local/tmp/liteblue_ps2bios.sh -AllowFail | Out-Null
    Remove-Item $sh -ErrorAction SilentlyContinue
    $r = Invoke-Adb shell "sh /data/local/tmp/liteblue_ps2bios.sh '$src'; rm -f /data/local/tmp/liteblue_ps2bios.sh" -AllowFail
    if ("$r" -match 'copied:(-?\d+)') { return [int]$Matches[1] }
    return -1
}

# ---------------------------------------------------------------- liteBlue launcher (Home screen)
function Get-PicturePack([string]$size) {
    # The system pictures for this screen size: from apks\ (offline use), an earlier download, or our release.
    # Checks the SHA-256 and unpacks them. Returns the folder, or $null.
    $p = $PicturePacks[$size]
    if (-not $p) { return $null }
    $ok = { param($f) (Test-Path -LiteralPath $f) -and (Get-FileHash -Algorithm SHA256 -LiteralPath $f).Hash -eq $p.Sha256 }
    $zip = Join-Path $LocalApkDir $p.File
    if (-not (& $ok $zip)) {
        $zip = Join-Path $DownloadDir $p.File
        if (-not (& $ok $zip)) {
            New-Item -ItemType Directory -Force $DownloadDir | Out-Null
            try { Invoke-WebRequest -UseBasicParsing -UserAgent $UserAgent -Uri "$PictureUrl$($p.File)" -OutFile $zip } catch { }
            if (-not (& $ok $zip)) { Remove-Item -LiteralPath $zip -ErrorAction SilentlyContinue; return $null }
        }
    }
    $dir = Join-Path $DownloadDir "pictures-$size\system-pictures"
    $hwDir = Join-Path $DownloadDir "pictures-$size\hardware"   # machine photos, next to it (Install-SystemPictures looks there)
    New-Item -ItemType Directory -Force $dir, $hwDir | Out-Null
    try {
        Add-Type -AssemblyName System.IO.Compression.FileSystem
        $z = [IO.Compression.ZipFile]::OpenRead($zip)
        try {
            foreach ($e in $z.Entries) {
                if ($e.FullName -match '^[a-z0-9]+\.jpg$') { [IO.Compression.ZipFileExtensions]::ExtractToFile($e, (Join-Path $dir $e.Name), $true) }
                elseif ($e.FullName -match '^hardware/[a-z0-9]+\.png$') { [IO.Compression.ZipFileExtensions]::ExtractToFile($e, (Join-Path $hwDir $e.Name), $true) }
            }
        } finally { $z.Dispose() }
    } catch { return $null }
    return $dir
}

function Install-SystemPictures([string]$PicturesDir) {
    # Copies the system pictures ($PicturesDir) and the logos (config\system-logos) into liteBlue's own folder. Pictures the user set in
    # liteBlue itself (Settings > Artwork > System pictures) are kept elsewhere (art/mine) and always win.
    # liteBlue is started once first, so its Android/data folder is created by the app itself and belongs to it.
    # Returns @{ Pictures; Logos; Ok } (how many are in place).
    # $PicturesDir empty (download failed): only the logos.
    $pics = @(); if ($PicturesDir) { $pics = @(Get-ChildItem -LiteralPath $PicturesDir -File | Where-Object { $_.Name -match '^[a-z0-9]+\.(jpg|jpeg|png|webp)$' }) }
    $logos = @(Get-ChildItem -LiteralPath $LogosDir -File | Where-Object { $_.Name -match '^[a-z0-9]+\.(png|webp)$' })
    $tmp = '/data/local/tmp/liteblue-art'
    Invoke-Adb shell "rm -rf /data/local/tmp/liteblue-art; mkdir -p $tmp" -AllowFail | Out-Null
    $hwDir = $null; if ($PicturesDir) { $hwDir = Join-Path (Split-Path $PicturesDir) 'hardware' }
    $machines = @(); if ($hwDir -and (Test-Path -LiteralPath $hwDir)) { $machines = @(Get-ChildItem -LiteralPath $hwDir -File -Filter *.png) }
    if ($PicturesDir) { Invoke-Adb push $PicturesDir "$tmp/" -AllowFail | Out-Null }
    if ($machines.Count) { Invoke-Adb push $hwDir "$tmp/" -AllowFail | Out-Null }
    Invoke-Adb push $LogosDir "$tmp/" -AllowFail | Out-Null
    $script = @"
files=$LauncherFiles; tmp=$tmp
if [ ! -d "`$files" ]; then
  am start -n $LauncherActivity >/dev/null 2>&1
  i=0; while [ `$i -lt 40 ] && [ ! -d "`$files" ]; do sleep 0.5; i=`$((i+1)); done
  sleep 1; am force-stop $LauncherPkg
fi
[ -d "`$files" ] || { rm -rf /data/local/tmp/liteblue-art; echo art:0:0; exit 1; }
put() {
  mkdir -p "`$2"; n=0
  for f in "`$1"/*.jpg "`$1"/*.jpeg "`$1"/*.png "`$1"/*.webp; do
    [ -f "`$f" ] || continue
    b="`${f##*/}"; id="`${b%.*}"
    rm -f "`$2/`$id.jpg" "`$2/`$id.jpeg" "`$2/`$id.png" "`$2/`$id.webp"
    cp "`$f" "`$2/`$b" && n=`$((n+1))
  done
}
put "`$tmp/system-pictures" "`$files/art/systems"; p=`$n
put "`$tmp/system-logos" "`$files/art/logos"; l=`$n
h=0; if [ -d "`$tmp/hardware" ]; then put "`$tmp/hardware" "`$files/art/hardware"; h=`$n; chmod -R a+rwX "`$files/art/hardware"; fi
chmod -R a+rwX "`$files/art/systems" "`$files/art/logos"
rm -rf /data/local/tmp/liteblue-art
echo art:`$p:`$l:`$h
"@
    $sh = Join-Path $env:TEMP 'liteblue_art.sh'
    [IO.File]::WriteAllText($sh, ($script -replace "`r", ''), (New-Object Text.UTF8Encoding $false))
    Invoke-Adb push $sh /data/local/tmp/liteblue_art.sh -AllowFail | Out-Null
    Remove-Item $sh -ErrorAction SilentlyContinue
    $r = "$(Invoke-Adb shell 'sh /data/local/tmp/liteblue_art.sh; rm -f /data/local/tmp/liteblue_art.sh' -AllowFail)"
    $p = 0; $l = 0; $h = 0
    if ($r -match 'art:(\d+):(\d+)(?::(\d+))?') { $p = [int]$Matches[1]; $l = [int]$Matches[2]; if ($Matches[3]) { $h = [int]$Matches[3] } }
    return [pscustomobject]@{ Pictures = $p; Logos = $l; Machines = $h; Ok = ($p -eq $pics.Count -and $l -eq $logos.Count -and $h -eq $machines.Count) }
}

function Set-LiteBlueBusy([bool]$on) {
    # While the installer works, liteBlue (already the Home screen) holds back its one-time question about
    # game art: it would pop up unseen and not come again.
    Invoke-Adb shell $(if ($on) { 'settings put global liteblue_busy 1' } else { 'settings delete global liteblue_busy' }) -AllowFail | Out-Null
}

# MaliSX2: the Vulkan driver for Mali GPUs (github.com/bmdhacks/malisx2) that ARMSX2 offers in its own setup (Mali-G57 is
# supported). Downloaded on this PC from the official release, checked against its published SHA-256; ARMSX2 installs it
# itself from the zip (drivers live in ARMSX2's private folder, which the installer can't write).
$MaliSX2 = [pscustomobject]@{ Version = '0.8.1'; File = 'malisx2-0.8.1-62af14b8d4.zip'
    Url = 'https://github.com/bmdhacks/malisx2/releases/download/v0.8.1/malisx2-0.8.1-62af14b8d4.zip'
    Sha256 = 'B06476A8E5802908BF6844B11E2687BF39176C235499B8EAD5E065541F092124' }

function Get-MaliSX2 {
    # Downloads the MaliSX2 driver zip (pinned + checked). Returns its path, or $null.
    $zip = Join-Path $DownloadDir $MaliSX2.File
    try {
        if (-not (Test-Path $zip) -or (Get-FileHash -Algorithm SHA256 $zip).Hash -ne $MaliSX2.Sha256) {
            Invoke-WebRequest -UseBasicParsing -UserAgent $UserAgent -Uri $MaliSX2.Url -OutFile $zip
        }
        if ((Get-FileHash -Algorithm SHA256 $zip).Hash -ne $MaliSX2.Sha256) { Remove-Item $zip -Force; throw 'not the tested file (checksum differs)' }
        return $zip
    } catch {
        Write-Warn2 "The MaliSX2 driver for ARMSX2 could not be downloaded ($($_.Exception.Message)). ARMSX2 still works with the standard driver."
        return $null
    }
}

# ---------------------------------------------------------------- melonDS (DS games)
# melonDS keeps its settings in its private data (and its settings backup is switched off in its release
# builds), so the installer sets it up the way a person would: by tapping through its own screens.
$MelonPkg = 'me.magnum.melonds'

function Get-UiNode($nodes, [string]$text, [string]$id = $null, [string]$desc = $null) {
    # First node on screen (not clipped away) with that text (any case; 'abc*' = starts with abc) / id ending / description.
    @($nodes | Where-Object {
        $_.Bottom -gt $_.Top -and $_.Y -gt 0 -and
        (-not $text -or $_.Text -ieq $text -or ($text.EndsWith('*') -and $_.Text -like $text)) -and (-not $id -or $_.Id -like "*$id") -and (-not $desc -or $_.Desc -ieq $desc)
    }) | Select-Object -First 1
}

function Invoke-UiNodeTap($n, [int]$wait = 700) {
    Invoke-Adb shell input tap ([int]$n.X) ([int]$n.Y) -AllowFail | Out-Null
    Wait-Ui $wait
}

function Select-PickerFolder($roms, [string]$folder) {
    # Android's folder picker (opened by an app's "choose folder"): goes to the games folder's $folder
    # (on the SD card or internal storage, wherever the ROMs folder is), presses USE THIS FOLDER and ALLOW.
    # Returns $true when the app got the folder.
    $ui = Get-UiNodes
    $roots = Get-UiNode $ui $null $null 'Show roots'
    if (-not $roots) { return $false }
    Invoke-UiNodeTap $roots
    $ui = Get-UiNodes
    $vol = $null
    if ($roms.OnCard) {
        # The SD card is the drawer row with an Eject button.
        $ej = Get-UiNode $ui $null 'action_icon_area' 'Eject'
        if ($ej) { $vol = @($ui | Where-Object { $_.Id -like '*:id/title' -and $_.Y -ge $ej.Top -and $_.Y -le $ej.Bottom -and $_.X -lt $ej.Left }) | Select-Object -First 1 }
    } else {
        $name = Invoke-Adb shell settings get global device_name -AllowFail | Select-Object -First 1
        $vol = Get-UiNode $ui "$name".Trim() 'title'
    }
    if (-not $vol) { return $false }
    Invoke-UiNodeTap $vol 1000
    foreach ($want in @($roms.Name, $folder)) {
        $found = $false
        for ($i = 0; $i -lt 25 -and -not $found; $i++) {
            $ui = Get-UiNodes
            $n = @($ui | Where-Object { $_.Id -like '*:id/title' -and $_.Text -ceq $want -and $_.Top -ge 108 -and $_.Bottom -gt $_.Top -and $_.Y -gt 0 }) | Select-Object -First 1
            if ($n) { Invoke-UiNodeTap $n 1000; $found = $true }
            else { Invoke-Adb shell input swipe 480 600 480 330 250 -AllowFail | Out-Null; Wait-Ui 500 }
        }
        if (-not $found) { return $false }
    }
    $ui = Get-UiNodes
    if (-not (Get-UiNode $ui "Files in $folder" 'header_title')) { return $false }
    # USE THIS FOLDER sits at the bottom edge (the screen reader reports it clipped): tap its known place.
    Invoke-Adb shell input tap 480 685 -AllowFail | Out-Null
    Wait-Ui 1000
    for ($i = 0; $i -lt 6; $i++) {
        $ui = Get-UiNodes
        $allow = Get-UiNode $ui 'Allow'
        if ($allow) { Invoke-UiNodeTap $allow 1200; return $true }
        Start-Sleep -Milliseconds 300
    }
    return $false
}

function Wait-UiNode([string]$text, [string]$id = $null, [string]$desc = $null, [int]$ms = 4000) {
    # Reads the screen until that node shows up (or the time is over). Returns the node or $null.
    $sw = [Diagnostics.Stopwatch]::StartNew()
    do {
        $n = Get-UiNode (Get-UiNodes) $text $id $desc
        if ($n) { return $n }
        Start-Sleep -Milliseconds 250
    } while ($sw.ElapsedMilliseconds -lt $ms)
    return $null
}

function Find-UiNodeScrolling([string]$text, [string]$id = $null, [int]$swipes = 8, [scriptblock]$Where = { $true }) {
    # Looks for the node on screen, scrolling down (then back up) through the list until it is found.
    foreach ($dir in 'down', 'up') {
        for ($i = 0; $i -le $swipes; $i++) {
            $n = @(Get-UiNodes | Where-Object { $_.Bottom -gt $_.Top -and $_.Y -gt 120 -and $_.Bottom -le 648 -and
                (-not $text -or $_.Text -ceq $text) -and (-not $id -or $_.Id -like "*$id") } | Where-Object $Where) | Select-Object -First 1
            if ($n) { return $n }
            if ($dir -eq 'down') { Invoke-Adb shell input swipe 480 560 480 260 250 -AllowFail | Out-Null }
            else { Invoke-Adb shell input swipe 480 260 480 560 250 -AllowFail | Out-Null }
            Wait-Ui 500
        }
    }
    return $null
}

function Open-MelonSettings {
    # melonDS freshly started, then its menu > Settings. $true when the Settings list is on screen.
    Invoke-Adb shell input keyevent KEYCODE_WAKEUP -AllowFail | Out-Null
    Invoke-Adb shell wm dismiss-keyguard -AllowFail | Out-Null
    Invoke-Adb shell am force-stop $MelonPkg -AllowFail | Out-Null
    Invoke-Adb shell monkey -p $MelonPkg -c android.intent.category.LAUNCHER 1 -AllowFail | Out-Null
    $more = Wait-UiNode $null $null 'More options' 8000
    if (-not $more) { return $false }
    Invoke-UiNodeTap $more
    $s = Wait-UiNode 'Settings' 'title' $null 3000
    if (-not $s) { return $false }
    Invoke-UiNodeTap $s 1000
    return [bool](Wait-UiNode 'General' 'title' $null 3000)
}

function Open-MelonSection([string]$name) {
    # Opens a page of melonDS's Settings list (first going back to that list from another page).
    for ($i = 0; $i -lt 4; $i++) {
        $ui = Get-UiNodes
        if (@($ui | Where-Object { $_.Text -eq 'Settings' -and -not $_.Id -and $_.Y -lt 100 }).Count) { break }
        Invoke-Adb shell input keyevent KEYCODE_BACK -AllowFail | Out-Null; Wait-Ui 700
    }
    $n = Find-UiNodeScrolling $name 'title' 4
    if (-not $n) { return $false }
    Invoke-UiNodeTap $n 1000
    return [bool](Wait-UiNode $name $null $null 2000)
}

function Get-MelonSummary($title) {
    # The value shown under a setting's title.
    @(Get-UiNodes | Where-Object { $_.Id -like '*:id/summary' -and $_.Top -ge $title.Bottom - 2 -and $_.Top -le $title.Bottom + 10 }) | Select-Object -First 1 -ExpandProperty Text
}

function Set-MelonChoice([string]$title, [string]$value) {
    # A list setting (opens a dialog of choices). $true when it shows $value.
    for ($try = 0; $try -lt 2; $try++) {
        $t = Find-UiNodeScrolling $title 'title' 4
        if (-not $t) { return $false }
        if ((Get-MelonSummary $t) -ceq $value) { return $true }
        Invoke-UiNodeTap $t 1000
        $v = Wait-UiNode $value $null $null 3000
        if (-not $v) { Invoke-Adb shell input keyevent KEYCODE_BACK -AllowFail | Out-Null; Wait-Ui 700; continue }
        Invoke-UiNodeTap $v 800
        # Some of melonDS's choice pages stay open after a pick: go back to the settings page.
        if (-not (Get-UiNode (Get-UiNodes) $title 'title')) { Invoke-Adb shell input keyevent KEYCODE_BACK -AllowFail | Out-Null; Wait-Ui 800 }
    }
    $t = Find-UiNodeScrolling $title 'title' 4
    return ($t -and (Get-MelonSummary $t) -ceq $value)
}

function Set-MelonSwitch([string]$title, [bool]$on) {
    for ($try = 0; $try -lt 2; $try++) {
        $t = Find-UiNodeScrolling $title 'title' 4
        if (-not $t) { return $false }
        $sw = @(Get-UiNodes | Where-Object { $_.Id -like '*:id/switch_widget' -and [math]::Abs($_.Y - ($t.Y + 15)) -lt 45 }) | Select-Object -First 1
        if (-not $sw) { return $false }
        if ($sw.Checked -eq $on) { return $true }
        Invoke-UiNodeTap $t 800
    }
    return $false
}

function Set-MelonKey([string]$label, [string[]]$keys) {
    # Key mapping page: gives melonDS's input $label exactly these buttons (first = main, second = extra).
    $want = ($keys | ForEach-Object { $_ -replace '^KEYCODE_', '' -replace '_', ' ' }) -join ' / '
    for ($try = 0; $try -lt 2; $try++) {
        $l = Find-UiNodeScrolling $label $null 8 { $_.Left -lt 60 }
        if (-not $l) { return $false }
        $ui = Get-UiNodes
        $cur = @($ui | Where-Object { $_.Left -lt 60 -and $_.Top -ge $l.Bottom - 2 -and $_.Top -le $l.Bottom + 6 }) | Select-Object -First 1 -ExpandProperty Text
        if ($cur -ceq $want) { return $true }
        $clear = @($ui | Where-Object { $_.Desc -eq 'Clear' -and $_.X -gt 800 -and $_.Y -gt $l.Top -and $_.Y -lt $l.Bottom + 40 }) | Select-Object -First 1
        if ($clear) { Invoke-UiNodeTap $clear 500 }
        foreach ($k in $keys) {
            Invoke-Adb shell input tap 300 ([int]$l.Y) -AllowFail | Out-Null
            if (-not (Wait-UiNode 'Waiting for input*' $null $null 3000)) { break }
            Invoke-Adb shell input keyevent $k -AllowFail | Out-Null
            Wait-Ui 700
        }
    }
    $l = Find-UiNodeScrolling $label $null 8 { $_.Left -lt 60 }
    if (-not $l) { return $false }
    $cur = @(Get-UiNodes | Where-Object { $_.Left -lt 60 -and $_.Top -ge $l.Bottom - 2 -and $_.Top -le $l.Bottom + 6 }) | Select-Object -First 1 -ExpandProperty Text
    return ($cur -ceq $want)
}

function Test-ScreenPixel([int]$x, [int]$y, [scriptblock]$test) {
    # Takes a screenshot of the handheld and tests the colour at x,y ($test gets a System.Drawing.Color).
    if ($IsLinux) {   # no System.Drawing.Bitmap there: read the raw screenshot (16-byte header, RGBA)
        $b = Get-RaScreen
        if (-not $b) { return $false }
        $o = 16 + ($y * [BitConverter]::ToInt32($b, 0) + $x) * 4
        return [bool](& $test ([Drawing.Color]::FromArgb($b[$o], $b[$o + 1], $b[$o + 2])))
    }
    $png = Join-Path $env:TEMP 'liteblue-screen.png'
    Invoke-Adb shell screencap -p /data/local/tmp/liteblue-screen.png -AllowFail | Out-Null
    Invoke-Adb pull /data/local/tmp/liteblue-screen.png $png -AllowFail | Out-Null
    Invoke-Adb shell rm -f /data/local/tmp/liteblue-screen.png -AllowFail | Out-Null
    if (-not (Test-Path $png)) { return $false }
    try {
        Add-Type -AssemblyName System.Drawing
        $bmp = New-Object Drawing.Bitmap $png
        try { return [bool](& $test $bmp.GetPixel($x, $y)) } finally { $bmp.Dispose() }
    } catch { return $false }
    finally { Remove-Item $png -ErrorAction SilentlyContinue }
}

$MelonLayoutName = 'liteBlue'
function Set-MelonLayout {
    # Input > Layouts: a layout with one DS screen filling the whole 4:3 display (L2 / R2 swap screens),
    # made in melonDS's layout editor, then selected. A liteBlue layout already there is kept as it is.
    $l = Find-UiNodeScrolling 'Layouts' 'title' 4
    if (-not $l) { return $false }
    Invoke-UiNodeTap $l 1000
    if (-not (Wait-UiNode 'Default' $null $null 3000)) { return $false }
    if (-not (Get-UiNode (Get-UiNodes) $MelonLayoutName)) {
        # melonDS uses a layout only on a screen of exactly the size it was made for. On the bigger handhelds the rest of the
        # setup runs at 960x720 (Set-TapScreen), so the editor gets the real screen: everything looks the same there, only bigger.
        $big = [bool]$script:TapScreen
        if ($big) { Set-EditorScreen }
        try { $made = New-MelonLayout } finally { if ($big) { Set-TapScreen } }
        if (-not $made) { return $false }
    }
    $row = Wait-UiNode $MelonLayoutName $null $null 3000
    if (-not $row) { return $false }
    Invoke-Adb shell input tap 42 ([int]$row.Y) -AllowFail | Out-Null      # its radio button
    Wait-Ui 600
    # The radio button isn't readable: its colour says whether it is picked (red when picked, grey when not).
    return (Test-ScreenPixel 42 ([int]$row.Y) { param($c) $c.R -gt 150 -and $c.G -lt 120 })
}

function New-MelonLayout {
    # The layout itself, from the list of layouts and back to it. The places below are for a 960x720 screen; $k = how much bigger this one is.
    $k = 1.0; $w = 960; $h = 720
    if ($script:EditorScreen) { $w, $h = $script:EditorScreen; $k = $w / 960.0 }
    function Send-Tap([double]$x, [double]$y) { Invoke-Adb shell input tap ([int]($x * $k)) ([int]($y * $k)) -AllowFail | Out-Null }
    $new = Wait-UiNode $null $null 'New layout' 4000
    if (-not $new) { return $false }
    Invoke-UiNodeTap $new 1800
    # The editor is a drawing (no readable items), but its side panel is readable. Default layout on the
    # 960x720 screen: top screen at the left, bottom screen at the top right.
    Send-Tap 780 150; Wait-Ui 800
    $del = Wait-UiNode 'DELETE' 'button_delete_button' $null 2000
    if (-not $del -or (Get-UiNode (Get-UiNodes) $null 'text_width').Text -eq "$w") { return $false }
    Invoke-UiNodeTap $del 800
    Send-Tap 300 250; Wait-Ui 800
    if (-not (Wait-UiNode $null 'text_width' $null 2000)) { return $false }
    Invoke-Adb shell input swipe ([int](500 * $k)) ([int](394 * $k)) ($w - 2) ([int](394 * $k)) 400 -AllowFail | Out-Null; Wait-Ui 800
    $ui = Get-UiNodes
    if ((Get-UiNode $ui $null 'text_width').Text -ne "$w" -or (Get-UiNode $ui $null 'text_height').Text -ne "$h") { return $false }
    Send-Tap 134 660; Wait-Ui 500     # Center horizontally
    Send-Tap 387 660; Wait-Ui 500     # Center vertically
    Send-Tap 924 323; Wait-Ui 800     # close the panel
    Invoke-Adb shell input keyevent KEYCODE_BACK -AllowFail | Out-Null
    $save = Wait-UiNode 'Save and exit' $null $null 3000
    if (-not $save) { return $false }
    Invoke-UiNodeTap $save 1000
    $name = Wait-UiNode 'My Layout' $null $null 3000
    if (-not $name) { return $false }
    Invoke-UiNodeTap $name 400
    Invoke-Adb shell input keyevent KEYCODE_MOVE_END -AllowFail | Out-Null
    Invoke-Adb shell input keyevent 67 67 67 67 67 67 67 67 67 67 67 67 -AllowFail | Out-Null
    Invoke-Adb shell input text $MelonLayoutName -AllowFail | Out-Null
    Wait-Ui 400
    if (-not (Get-UiNode (Get-UiNodes) $MelonLayoutName)) { return $false }
    $ok = Get-UiNode (Get-UiNodes) 'OK'
    if (-not $ok) { return $false }
    Invoke-UiNodeTap $ok 1200
    return $true
}

function Get-MelonScreenText {
    (@(Get-UiNodes | Where-Object { $_.Text } | ForEach-Object { $_.Text }) | Select-Object -First 25) -join ' | '
}

function Set-MelonInput {
    # melonDS Settings > Input: hidden on-screen buttons, the liteBlue layout, A/B/X/Y + L2/R2 swap screens.
    # Returns the list of steps that failed.
    $failed = @()
    if (-not (Open-MelonSection 'Input')) { return @('input') }
    if (-not (Set-MelonChoice 'Soft input behaviour' 'Always invisible')) { $failed += 'hide on-screen buttons' }
    if (-not (Set-MelonLayout)) { $failed += 'full-screen layout' }
    Invoke-Adb shell input keyevent KEYCODE_BACK -AllowFail | Out-Null; Wait-Ui 800
    $km = Find-UiNodeScrolling 'Key mapping' 'title' 2
    if (-not $km) { return @($failed + 'buttons') }
    Invoke-UiNodeTap $km 1000
    foreach ($m in @(@('A', 'KEYCODE_BUTTON_A'), @('B', 'KEYCODE_BUTTON_B'), @('X', 'KEYCODE_BUTTON_X'), @('Y', 'KEYCODE_BUTTON_Y'))) {
        if (-not (Set-MelonKey $m[0] @($m[1]))) { $failed += "button $($m[0])" }
    }
    if (-not (Set-MelonKey 'Swap Screens' @('KEYCODE_BUTTON_L2', 'KEYCODE_BUTTON_R2'))) { $failed += 'L2/R2 swap screens' }
    return $failed
}

function Set-MelonFolder($roms, [string]$dsFolder) {
    # melonDS's Settings are open: its games folder = the DS folder of the games folder (it only starts games it found there).
    if (-not (Open-MelonSection 'ROMs')) { return $false }
    $t = Find-UiNodeScrolling 'Search directory' 'title' 2
    $want = "$($roms.Path)/$dsFolder"
    if (-not $t) { return $false }
    if ((Get-MelonSummary $t) -ceq $want) { return $true }
    Invoke-UiNodeTap $t 1500
    if (-not (Select-PickerFolder $roms $dsFolder)) { return $false }
    $t = Find-UiNodeScrolling 'Search directory' 'title' 2
    return [bool]($t -and (Get-MelonSummary $t) -ceq $want)
}

function Test-MelonFolder($roms) {
    # May melonDS read the card (or internal storage) the games folder is on? Android gives it one folder on one card,
    # so after a change of the SD card its DS games don't start any more.
    $n = Invoke-Adb shell "dumpsys activity permissions | grep -c 'targetPkg=$MelonPkg.*$($roms.Volume)\|$($roms.Volume).*$MelonPkg'; dumpsys activity permissions | grep -A2 'tree/$($roms.Volume)' | grep -c '$MelonPkg'" -AllowFail
    return [bool](@($n | Where-Object { "$_" -match '^[1-9]' }).Count)
}

function Set-MelonDS($roms, [string]$dsFolder, [bool]$retroLook) {
    # Sets melonDS up by tapping through its own screens. Returns the list of steps that failed (empty = all done).
    $failed = @()
    if (-not (Open-MelonSettings)) { return @('open its settings') }
    if ($roms -and $dsFolder -and -not (Set-MelonFolder $roms $dsFolder)) { $failed += 'games folder' }
    if (-not ((Open-MelonSection 'General') -and (Set-MelonSwitch 'Check for updates' $false))) { $failed += 'update check' }
    if (Open-MelonSection 'Video') {
        if (-not (Set-MelonChoice 'Renderer' 'OpenGL')) { $failed += 'OpenGL' }
        if (-not (Set-MelonChoice 'Internal resolution' '2x native (512x384)')) { $failed += '2x resolution' }
        if (-not (Set-MelonChoice 'Filter' $(if ($retroLook) { 'LCD' } else { 'None' }))) { $failed += 'filter' }
    } else { $failed += 'video' }
    # Input page: on the very first run after a fresh install this has failed once (all steps), so it is
    # retried once with melonDS restarted; each failed try leaves the screen texts in the log.
    $inFail = @(Set-MelonInput)
    if ($inFail.Count) {
        Write-Host "      (melonDS input, try 1 failed: $($inFail -join ', '); screen: $(Get-MelonScreenText))"
        $inFail = if (Open-MelonSettings) { @(Set-MelonInput) } else { $inFail }
        if ($inFail.Count) { Write-Host "      (melonDS input, try 2 failed: $($inFail -join ', '); screen: $(Get-MelonScreenText))" }
    }
    $failed += $inFail
    Invoke-Adb shell am force-stop $MelonPkg -AllowFail | Out-Null
    return $failed
}

# ---------------------------------------------------------------- Dolphin (GameCube, Wii)
# Fresh installs only. An update or a repair never touches a Dolphin that is there: its settings, driver and saves are the user's.
$DolphinPkg = 'org.dolphinemu.dolphinemu'
$DolphinCfg = "/sdcard/Android/data/$DolphinPkg/files/Config"

function Repair-OurDolphin {
    # liteBlue 1.0 gave Dolphin a fast-forward button (L3 + R2) that could keep running after letting go and slow the
    # handheld down. Only that line, and only when it is still exactly the one 1.0 wrote. Returns $true when it was taken out.
    $line = 'Emulation Speed/Disable Emulation Speed Limit = `Button L3` & `Button R2`'
    $f = "$DolphinCfg/Hotkeys.ini"
    $now = @(Invoke-Adb shell "cat $f 2>/dev/null" -AllowFail)
    if (@($now | Where-Object { "$_".Trim() -ceq $line }).Count -ne 1) { return $false }
    Invoke-Adb shell am force-stop $DolphinPkg -AllowFail | Out-Null
    $tmp = Join-Path $env:TEMP 'liteblue-hotkeys.ini'
    [IO.File]::WriteAllText($tmp, ((@($now | ForEach-Object { "$_".TrimEnd() } | Where-Object { $_ -cne $line }) -join "`n") + "`n"), (New-Object Text.UTF8Encoding($false)))
    Invoke-Adb push $tmp /data/local/tmp/liteblue-hotkeys.ini -AllowFail | Out-Null
    Remove-Item $tmp -ErrorAction SilentlyContinue
    # (written only when the copy arrived: an empty file would lose the other hotkeys)
    Invoke-Adb shell "T=/data/local/tmp/liteblue-hotkeys.ini; grep -q Hotkeys `$T && { rm -f $f; cp `$T $f; chmod 666 $f; }; rm -f `$T" -AllowFail | Out-Null
    return ((Invoke-Adb shell "grep -c 'Save State Slot 1' $f; grep -c 'Speed Limit' $f" -AllowFail) -join ',') -match '^1,0'
}

function Set-DolphinLayouts {
    # Button layouts for kinds of Wii games (Profiles) and which game gets which (GameSettings, next to Config).
    Invoke-Adb shell "rm -rf /data/local/tmp/lb-dolphin; mkdir -p /data/local/tmp/lb-dolphin" -AllowFail | Out-Null
    foreach ($d in 'Profiles', 'GameSettings') { Invoke-Adb push (Join-Path $Root "config/dolphin/$d") /data/local/tmp/lb-dolphin/ -AllowFail | Out-Null }
    $want = @(Get-ChildItem (Join-Path $Root 'config/dolphin/Profiles'), (Join-Path $Root 'config/dolphin/GameSettings') -Recurse -File).Count
    $own = Get-DeviceFile 'dolphin/GameSettings'      # on top, for games that are in the common folder too
    if ($own) { Invoke-Adb push $own /data/local/tmp/lb-dolphin/ -AllowFail | Out-Null }
    $n = Invoke-Adb shell "cd /data/local/tmp/lb-dolphin; F=/sdcard/Android/data/$DolphinPkg/files; rmdir `$F/GameSettings 2>/dev/null; mkdir -p `$F/Config/Profiles/Wiimote `$F/GameSettings; chmod 777 `$F/Config/Profiles `$F/Config/Profiles/Wiimote `$F/GameSettings 2>/dev/null; for f in Profiles/Wiimote/*.ini GameSettings/*.ini; do case `$f in Profiles*) t=`$F/Config/`$f;; *) t=`$F/`$f;; esac; cp `$f `$t; chmod 666 `$t 2>/dev/null; cmp -s `$f `$t && echo done; done; cd /; rm -rf /data/local/tmp/lb-dolphin" -AllowFail
    return (@($n | Where-Object { $_ -match 'done' }).Count -eq $want)
}

function Set-Dolphin($maliZip) {
    # Dolphin freshly installed: our settings (buttons, hotkeys, Vulkan, native resolution) and the MaliSX2 GPU driver.
    # Returns the list of steps that failed (empty = all done).
    Invoke-Adb shell input keyevent KEYCODE_WAKEUP -AllowFail | Out-Null
    Invoke-Adb shell wm dismiss-keyguard -AllowFail | Out-Null
    # Its first start makes its folders. Our settings also answer its one question (sending usage data: no).
    Invoke-Adb shell monkey -p $DolphinPkg -c android.intent.category.LAUNCHER 1 -AllowFail | Out-Null
    for ($i = 0; $i -lt 30; $i++) {
        Start-Sleep -Milliseconds 500
        if ((Invoke-Adb shell "ls -d $DolphinCfg 2>/dev/null" -AllowFail) -match 'Config') { break }
    }
    Start-Sleep -Milliseconds 1500
    Invoke-Adb shell am force-stop $DolphinPkg -AllowFail | Out-Null
    $files = @(Get-ChildItem (Join-Path $Root 'config/dolphin') -Filter *.ini)
    foreach ($f in $files) {
        $own = Get-DeviceFile "dolphin/$($f.Name)"
        Invoke-Adb push $(if ($own) { $own } else { $f.FullName }) "/data/local/tmp/lb-$($f.Name)" -AllowFail | Out-Null
    }
    $n = Invoke-Adb shell "mkdir -p $DolphinCfg; for f in /data/local/tmp/lb-*.ini; do n=`$(basename `$f); t=$DolphinCfg/`${n#lb-}; rm -f `$t; cp `$f `$t; chmod 666 `$t 2>/dev/null; cmp -s `$f `$t && echo done; rm -f `$f; done" -AllowFail
    if (@($n | Where-Object { $_ -match 'done' }).Count -ne $files.Count) { return @('settings') }
    $bad = @()
    if (-not (Set-DolphinLayouts)) { $bad += 'Wii button layouts' }
    if (-not $maliZip -or -not (Install-DolphinDriver $maliZip)) { $bad += 'GPU driver' }
    return $bad
}

function Install-DolphinDriver($zip) {
    # Dolphin keeps its GPU drivers in its private data: installed the way a person would, through its own screens
    # (Settings > Graphics Settings > GPU Driver > Install driver > the zip in Android's file picker).
    $dir = '/sdcard/0-liteBlue'; $name = Split-Path $zip -Leaf
    Invoke-Adb shell mkdir -p $dir -AllowFail | Out-Null
    Invoke-Adb push $zip "$dir/$name" -AllowFail | Out-Null
    try {
        for ($try = 1; $try -le 2; $try++) {
            $at = Invoke-DolphinDriverSteps $name
            Start-Sleep -Milliseconds 500
            if (-not $at) { return $true }      # '' = seen in Dolphin's settings, or said by Dolphin
            Write-Host "      (Dolphin driver, try $try stopped at: $at; screen: $((@(Get-UiNodes | Where-Object { $_.Text } | Select-Object -First 14 -ExpandProperty Text)) -join ' | '))"
        }
        return $false
    } finally {
        Invoke-Adb shell am force-stop $DolphinPkg -AllowFail | Out-Null
        Invoke-Adb shell "rm -f '$dir/$name'; rmdir $dir" -AllowFail | Out-Null
    }
}

function Invoke-DolphinDriverSteps([string]$name) {
    # '' = done, else the step that didn't work.
    Invoke-Adb shell "am force-stop $DolphinPkg; am force-stop com.android.documentsui" -AllowFail | Out-Null
    Invoke-Adb shell monkey -p $DolphinPkg -c android.intent.category.LAUNCHER 1 -AllowFail | Out-Null
    $n = Wait-UiNode $null $null 'Settings' 10000; if (-not $n) { return 'start' }
    Invoke-UiNodeTap $n 1000
    $n = Wait-UiNode 'Graphics Settings'; if (-not $n) { return 'settings' }
    Invoke-UiNodeTap $n 1000
    if (-not (Wait-UiNode 'Video Backend')) { return 'graphics settings' }
    $n = Find-UiNodeScrolling 'GPU Driver' $null 5; if (-not $n) { return 'GPU driver row' }
    Invoke-UiNodeTap $n 1000
    $n = Wait-UiNode 'Install driver'; if (-not $n) { return 'install button' }
    Invoke-UiNodeTap $n 1500
    $n = Wait-UiNode $null $null 'Show roots' 6000; if (-not $n) { return 'file picker' }
    Invoke-UiNodeTap $n
    $dev = "$(Invoke-Adb shell settings get global device_name -AllowFail | Select-Object -First 1)".Trim()
    $n = Wait-UiNode $dev 'title'; if (-not $n) { return 'internal storage' }
    Invoke-UiNodeTap $n 1000
    $n = Wait-UiNode '0-liteBlue' 'title' $null 3000; if (-not $n) { $n = Find-UiNodeScrolling '0-liteBlue' 'title' 6 }
    if (-not $n) { return 'folder' }
    Invoke-UiNodeTap $n 1000
    # In the picture view a file's name lies below the screen: the list view shows it.
    $n = Get-UiNode (Get-UiNodes) $null $null 'List view'; if ($n) { Invoke-UiNodeTap $n 800 }
    $n = Wait-UiNode $name 'title'; if (-not $n) { return 'driver file' }
    Invoke-UiNodeTap $n 1500
    # A message, or the list again with the driver in it: Dolphin writes the choice into its settings when they are left.
    for ($i = 0; $i -lt 20; $i++) {
        if ((Invoke-Adb shell "grep DriverLibName $DolphinCfg/GFX.ini" -AllowFail) -match 'malisx2') { return '' }
        # RG477V: only Dolphin itself can read its settings there. Its own message counts then.
        if ($i -lt 6 -and (Get-UiNode (Get-UiNodes) 'GPU driver installed successfully')) {
            foreach ($k in 1..2) { Invoke-Adb shell input keyevent KEYCODE_BACK -AllowFail | Out-Null; Start-Sleep -Milliseconds 700 }
            if ((Invoke-Adb shell "[ -r $DolphinCfg/GFX.ini ] || echo closed" -AllowFail) -match 'closed') { return '' }
            $i = 10; continue
        }
        if ($i -eq 6 -or $i -eq 10) { Invoke-Adb shell input keyevent KEYCODE_BACK -AllowFail | Out-Null }
        Start-Sleep -Milliseconds 400
    }
    return 'driver not chosen'
}

# ---------------------------------------------------------------- liteBlue version on the handheld
# Kept in Android's global settings (gone after a factory reset, which is exactly when a fresh install is due):
#   liteblue_version  patch version    liteblue_cores  core pack date installed
#   liteblue_ps2pad   1 = ARMSX2 got the real PS2 buttons (frontBlue's Controls page shows them)
#   liteblue_dolphin  1 = Dolphin was set up by liteBlue (frontBlue's Controls page shows its buttons)
#   liteblue_mali     MaliSX2 version  liteblue_look   retro | pixel
# What the user chose on the handheld (frontBlue > Settings > Hotkeys / RetroArch settings): hotkeys=, look=, speed=, resume=.
# frontBlue puts these into RetroArch itself, before each game; an update only has to know the hotkeys and the look.
$RaChoices = "$RecordDir/frontblue.txt"

function Get-LiteBlueState {
    $s = Get-InstalledState
    if ($s) {
        $c = @(Invoke-Adb shell "cat $RaChoices 2>/dev/null" -AllowFail)
        foreach ($l in $c) {
            if ("$l" -match '^look=(retro|pixel)\s*$') { $s.Look = $matches[1] }
            if ("$l" -match '^hotkeys=([1-9])\s*$' -and [int]$matches[1] -le $HotkeyLayouts.Count) { $s.Hotkeys = [int]$matches[1] }
        }
    }
    return $s
}

function Get-InstalledState {
    # $null = no liteBlue on the handheld (fresh install). Otherwise what was installed before.
    $v = Invoke-Adb shell "for k in liteblue_version liteblue_cores liteblue_mali liteblue_look liteblue_hotkeys; do settings get global `$k; done" -AllowFail
    $v = @($v | ForEach-Object { $s = "$_".Trim(); if ($s -eq 'null') { '' } else { $s } })
    $installed = Get-InstalledPackages
    if (-not $v[0]) {
        # The version is written at the very end of an install, so our apps without it = an install that was cut off
        # (every released liteBlue writes it). That run is then done again from the start: see $resume in install.ps1.
        if (-not ($installed -contains $HelperPkg -and ($installed -contains $LauncherPkg -or $installed -contains $NsPkg))) { return $null }
        # Retro look = liteBlue's core shader presets are there (they live in /sdcard/RetroArch, so they survive RetroArch itself).
        $n = Invoke-Adb shell "grep -l -s -i liteBlue /sdcard/RetroArch/config/*/*.slangp | wc -l" -AllowFail | Select-Object -First 1
        $look = if ("$n".Trim() -match '^[1-9]') { 'retro' } else { 'pixel' }
        return [pscustomobject]@{ Version = ''; Cores = ''; Mali = ''; Look = $look; Hotkeys = 1; Unfinished = $true }
    }
    # Hotkey layout: nothing stored = layout 1 (liteBlue).
    $hk = 1; if ("$($v[4])" -match '^[1-9]$' -and [int]$v[4] -le $HotkeyLayouts.Count) { $hk = [int]$v[4] }
    return [pscustomobject]@{ Version = $v[0]; Cores = $v[1]; Mali = $v[2]; Look = $v[3]; Hotkeys = $hk; Unfinished = $false }
}

function Get-NewestLiteBlue {
    # The newest released liteBlue on GitHub (pre-releases too), or $null: offline, or nothing released yet.
    try {
        $rel = @(Invoke-RestMethod -UserAgent $UserAgent -TimeoutSec 6 -Uri "https://api.github.com/repos/$HelperRepo/releases?per_page=20" | ForEach-Object { $_ })
        return $rel | Where-Object { -not $_.draft -and $_.tag_name -match '^v?\d+(\.\d+){1,3}$' } |
            ForEach-Object { [version]($_.tag_name -replace '^v', '') } | Sort-Object -Descending | Select-Object -First 1
    } catch { return $null }
}

function Get-VersionNews([string]$onDevice, $newest) {
    # What to tell the user about versions. "Latest" is only said when GitHub confirmed it.
    # State: newer (a newer liteBlue is out), ahead (the handheld is newer than this installer), same, old (this run updates it).
    $mine = [version]$PatchVersion
    $dev = $null; if ($onDevice -match '^\d+(\.\d+){1,3}$') { $dev = [version]$onDevice }
    $page = "https://github.com/$HelperRepo/releases"
    if ($newest -and $newest -gt $mine -and -not ($dev -and $dev -ge $newest)) {
        return [pscustomobject]@{ State = 'newer'; Text = "liteBlue $newest is out (this installer is $PatchLabel). Download it: $page" }
    }
    if ($dev -and $dev -gt $mine) {
        return [pscustomobject]@{ State = 'ahead'; Text = "Your handheld has liteBlue $dev, newer than this installer ($PatchLabel). Get the newest installer: $page" }
    }
    if ($dev -and $dev -eq $mine) {
        if ($newest) { return [pscustomobject]@{ State = 'same'; Text = "You already have the latest version ($PatchLabel). No need to update anything." } }
        return [pscustomobject]@{ State = 'same'; Text = "You already have this version ($PatchLabel). Could not check online for a newer one." }
    }
    return [pscustomobject]@{ State = 'old'; Text = '' }
}

function Get-RerunMenu([string]$onDevice) {
    # The choices when liteBlue is already on the handheld. Update: only when this installer is newer
    # (or the handheld has a test version from before the version was stored).
    $dev = $null; if ($onDevice -match '^\d+(\.\d+){1,3}$') { $dev = [version]$onDevice }
    if (-not $dev -or $dev -lt [version]$PatchVersion) {
        [pscustomobject]@{ Id = 'update'; Text = "Update to $PatchLabel (keeps the settings you changed)" }
    }
    [pscustomobject]@{ Id = 'repair'; Text = 'Repair (RetroArch back to liteBlue''s settings, missing apps and cores back, frontBlue as Home)' }
    [pscustomobject]@{ Id = 'redream'; Text = "Fix Redream (installed it, but L2 / R2 don't work?)`nOnly fixes the triggers. Save your game first: Redream gets closed." }
    [pscustomobject]@{ Id = 'quit'; Text = 'Quit' }
}

function Write-NewsBox([string]$text) {
    # One important sentence in a box (wrapped to the window).
    $w = 88; $lines = @(); $l = ''
    foreach ($x in $text -split ' ') { if ($l -and ($l.Length + 1 + $x.Length) -gt $w) { $lines += $l; $l = $x } else { $l = if ($l) { "$l $x" } else { $x } } }
    $lines += $l; $n = ($lines | Measure-Object -Property Length -Maximum).Maximum
    Write-Host ''
    Write-Host "    +-$('-' * $n)-+" -ForegroundColor Cyan
    foreach ($x in $lines) { Write-Host '    | ' -ForegroundColor Cyan -NoNewline; Write-Host $x.PadRight($n) -ForegroundColor White -NoNewline; Write-Host ' |' -ForegroundColor Cyan }
    Write-Host "    +-$('-' * $n)-+" -ForegroundColor Cyan
    Write-Host ''
}

# The installer presses buttons in these apps by their English text. On a handheld in another language they are
# switched to English (Android's language per app) while they are set up, and back to what they were afterwards.
$EnglishApps = @('com.android.documentsui', $MelonPkg, 'com.armsx2')
function Set-AppsEnglish([bool]$dolphin) {
    # $dolphin: only when this run installs it. A Dolphin that was there before is never touched.
    $sys = "$(Get-Prop 'persist.sys.locale')"
    if (-not $sys) { $sys = "$(Get-Prop 'ro.product.locale')" }
    if ($sys -like 'en*') { return }
    $script:AppLocales = @{}
    foreach ($p in @($EnglishApps) + @(if ($dolphin) { $DolphinPkg })) {
        $script:AppLocales[$p] = if ("$(Invoke-Adb shell cmd locale get-app-locales $p --user 0 -AllowFail)" -match ' are \[([A-Za-z0-9,-]+)\]') { $Matches[1] } else { '' }
        Invoke-Adb shell cmd locale set-app-locales $p --user 0 --locales en-US -AllowFail | Out-Null
    }
}

function Restore-AppsLanguage {
    if (-not $script:AppLocales) { return }
    foreach ($p in @($script:AppLocales.Keys)) { Invoke-Adb shell "cmd locale set-app-locales $p --user 0 --locales '$($script:AppLocales[$p])'" -AllowFail | Out-Null }
    $script:AppLocales = $null
}

function Set-HotkeysState([int]$hotkeys) {
    Invoke-Adb shell "settings put global liteblue_hotkeys $hotkeys" -AllowFail | Out-Null
}

function Set-LiteBlueState([bool]$retroLook, [bool]$coresDone, [bool]$maliDone, [int]$hotkeys = 1) {
    $put = @("settings put global liteblue_version $PatchVersion", "settings put global liteblue_look $(if ($retroLook) { 'retro' } else { 'pixel' })",
             "settings put global liteblue_hotkeys $hotkeys")
    if ($coresDone) { $put += "settings put global liteblue_cores $($CorePack.Date)" }
    if ($maliDone)  { $put += "settings put global liteblue_mali $($MaliSX2.Version)" }
    Invoke-Adb shell ($put -join '; ') -AllowFail | Out-Null
    $v = "$(Invoke-Adb shell settings get global liteblue_version -AllowFail | Select-Object -First 1)".Trim()
    if ($v -ne $PatchVersion) { Write-Warn2 'Could not save the liteBlue version on the handheld (the next update may redo more than needed).' }
}

$PspFilesUrl = 'https://buildbot.libretro.com/assets/system/PPSSPP.zip'

function Get-RaSystemDir {
    # RetroArch's system (BIOS) folder on the handheld.
    $sys = (Invoke-Adb shell "grep '^system_directory = ' $RaCfg" -AllowFail | Select-Object -First 1) -replace '^system_directory = "(.*)"$', '$1'
    if (-not $sys -or $sys -notmatch '^/') { $sys = '/storage/emulated/0/RetroArch/system' }
    return $sys
}

function Test-PspFiles {
    return [bool]((Invoke-Adb shell "ls '$(Get-RaSystemDir)/PPSSPP/ppge_atlas.zim' 2>/dev/null" -AllowFail | Select-Object -First 1) -match 'ppge_atlas')
}

function Get-PspFiles {
    # The PSP core's own support files (fonts, game fixes), from libretro like RetroArch's own downloader. $true when ready.
    $zip = Join-Path $DownloadDir 'PPSSPP.zip'
    $dir = Join-Path $DownloadDir 'psp'
    try {
        Invoke-WebRequest -UseBasicParsing -UserAgent $UserAgent -Uri $PspFilesUrl -OutFile $zip
        Expand-Archive -Path $zip -DestinationPath $dir -Force
        Remove-Item $zip -Force
    } catch { Write-Warn2 "The PSP core's support files could not be downloaded ($($_.Exception.Message)). In RetroArch: Online Updater > Core System Files Downloader > PPSSPP." }
    return (Test-Path (Join-Path $dir 'PPSSPP\ppge_atlas.zim'))
}

function Install-PspFiles {
    # Copies them to RetroArch/system/PPSSPP. $true when they are there.
    $src = Join-Path $DownloadDir 'psp\PPSSPP'
    if (-not (Test-Path $src)) { return $false }
    $dst = "$(Get-RaSystemDir)/PPSSPP"
    Invoke-Adb shell "mkdir -p '$dst'" -AllowFail | Out-Null
    Invoke-Adb push (Join-Path $src '.') "$dst/" -AllowFail | Out-Null
    return (Test-PspFiles)
}

function Test-CoresFolder {
    # May liteBlue look into RetroArch's cores folder already?
    $n = Invoke-Adb shell "dumpsys activity permissions | grep -A1 '$RaPkg.documents/tree' | grep -c 'targetPkg=$LauncherPkg'" -AllowFail | Select-Object -First 1
    return ("$n" -match '^[1-9]')
}

function Wait-PermissionsSaved {
    # Android writes a folder permission to its storage only 10 seconds after it was given. Restarted before that, it is gone.
    if (-not $script:PermissionAt) { return }
    $left = 13 - ((Get-Date) - $script:PermissionAt).TotalSeconds
    if ($left -gt 0) { Start-Sleep -Milliseconds ([int]($left * 1000)) }
}

function Grant-CoresFolder {
    # liteBlue's list of cores (X on a system) needs a look into RetroArch's private folder, and only Android's own
    # folder question can allow that (read-only). Opens it and answers it, like the user would. $true when allowed.
    Invoke-Adb shell am start -n "$LauncherPkg/.MainActivity" --es ask cores -AllowFail | Out-Null
    $there = $false
    for ($i = 0; $i -lt 12 -and -not $there; $i++) {
        Start-Sleep -Milliseconds 500
        $ui = Get-UiNodes
        # Only RetroArch's own folder is accepted here, never another one.
        $there = [bool](Get-UiNode $ui 'Files from RetroArch*' 'header_title')
        $tip = Get-UiNode $ui 'GOT IT'
        if ($tip) { Invoke-UiNodeTap $tip }
    }
    if ($there) {
        # USE THIS FOLDER sits at the bottom edge (the screen reader can't place it): tap its known place.
        Invoke-Adb shell input tap 480 685 -AllowFail | Out-Null
        for ($i = 0; $i -lt 8; $i++) {
            Start-Sleep -Milliseconds 400
            $allow = Get-UiNode (Get-UiNodes) 'Allow'
            if ($allow) { Invoke-UiNodeTap $allow 1000; break }
        }
    }
    $ok = Test-CoresFolder
    if ($ok) { $script:PermissionAt = Get-Date }
    # Never leave the question open on the screen.
    for ($i = 0; $i -lt 4; $i++) {
        if (-not ((Invoke-Adb shell 'dumpsys window | grep mCurrentFocus' -AllowFail) -match 'documentsui')) { break }
        Invoke-Adb shell input keyevent BACK -AllowFail | Out-Null
        Start-Sleep -Milliseconds 500
    }
    return $ok
}
function Set-DefaultLights {
    # The stick lights in liteBlue's blue. frontBlue sets them through the helper, the same way as Settings > Screen and
    # lights, so its page shows what is really set. The first try right after a factory reset can miss: one more. $true when set.
    for ($try = 0; $try -lt 2; $try++) {
        $count = { [int]"$(Invoke-Adb shell "logcat -d -s StockOSLiteBlueHelper | grep -c 'stick lights: $($args[0]) in'" -AllowFail | Select-Object -First 1)" }
        Get-UiNodes | Out-Null   # closes Anbernic's update message if it lies over everything
        $set = & $count set; $bad = & $count failed
        Invoke-Adb shell am start -n "$LauncherPkg/.MainActivity" --es ask lights -AllowFail | Out-Null
        for ($i = 0; $i -lt 50; $i++) {
            Start-Sleep -Milliseconds 700
            if ((& $count set) -gt $set) { Start-Sleep -Milliseconds 600; return $true }
            if ((& $count failed) -gt $bad) { break }
        }
        Write-Host "      (stick lights, try $($try + 1): $((Invoke-Adb shell "logcat -d -s StockOSLiteBlueHelper | grep 'stick lights' | tail -2 | cut -c1-500" -AllowFail) -join ' '))"
    }
    return $false
}

$RedreamPkg = 'io.recompiled.redream'
$RedreamCfg = '/sdcard/Android/data/io.recompiled.redream/files/redream.cfg'
# How Android names the RG406V's own controller (SHA-1 of ":484b:1101:", so the same on every unit).
$PadId = 'd8052cf2428534aa88de31302e28be1a28795d70'

function Repair-RedreamTriggers([string]$cfg) {
    # The RG406V says it has analogue triggers, but L2 / R2 only send button presses. Redream waits for the
    # analogue ones (axis17 / axis18), so they do nothing there. This ties them to the L2 / R2 buttons (joy8 / joy9),
    # only for the handheld's own controller. Redream has to be closed. Everything happens on the handheld with a
    # working copy, so the rest of the file stays exactly as it is.
    # Returns fixed, already, unopened (no settings file yet) or failed.
    $sh = @'
T=/data/local/tmp/liteblue_redream.cfg
if ! grep -q '^profile[0-9]*=name:@PAD@,' "$F" 2>/dev/null; then echo RESULT=unopened; exit; fi
P='/^profile[0-9]*=name:@PAD@,/'
sed -e "$P s/,ltrig:[^,]*/,ltrig:joy8/g" -e "$P s/,rtrig:[^,]*/,rtrig:joy9/g" "$F" > $T
sed -i -e "$P { /,ltrig:/! s/\$/,ltrig:joy8/ }" -e "$P { /,rtrig:/! s/\$/,rtrig:joy9/ }" $T
if cmp -s $T "$F"; then echo RESULT=already
elif [ "$(wc -l < $T)" = "$(wc -l < "$F")" ] && grep '^profile[0-9]*=name:@PAD@,' $T | grep ',ltrig:joy8' | grep -q ',rtrig:joy9'; then
  cat $T > "$F"
  if cmp -s $T "$F"; then echo RESULT=fixed; else echo RESULT=failed; fi
else echo RESULT=failed; fi
rm -f $T
'@
    $tmp = [IO.Path]::GetTempFileName()
    [IO.File]::WriteAllText($tmp, (("F='$cfg'`n" + $sh.Replace('@PAD@', $PadId) + "`n") -replace "`r", ''), (New-Object Text.UTF8Encoding $false))
    Invoke-Adb push $tmp /data/local/tmp/liteblue_redream.sh -AllowFail | Out-Null
    Remove-Item $tmp -Force
    $r = @(Invoke-Adb shell 'sh /data/local/tmp/liteblue_redream.sh; rm -f /data/local/tmp/liteblue_redream.sh' -AllowFail) -match '^RESULT='
    if ($r.Count) { return ($r[0] -replace '^RESULT=', '') }
    return 'failed'
}

function Invoke-RedreamFix([string[]]$installed) {
    # Menu choice "Redream: L2 / R2 do nothing": does only this one thing and says how it went.
    Write-Step 'Looking for Redream'
    if ($installed -notcontains $RedreamPkg) {
        Write-Warn2 'Redream was not found on the handheld.'
        Write-Host '         Install it from the Play Store, open it once, then run this again.' -ForegroundColor Cyan
        return
    }
    Write-Ok 'Redream found'
    # Redream writes its settings when it goes to the background: let it do that first, then close it.
    if (Invoke-Adb shell pidof $RedreamPkg -AllowFail) {
        Invoke-Adb shell input keyevent KEYCODE_HOME -AllowFail | Out-Null
        Start-Sleep -Milliseconds 1500
        Invoke-Adb shell am force-stop $RedreamPkg -AllowFail | Out-Null
        Start-Sleep -Milliseconds 500
    }
    switch (Repair-RedreamTriggers $RedreamCfg) {
        'fixed'    { Write-Ok 'Fixed! L2 and R2 now work in Redream.' }
        'already'  { Write-Ok 'L2 and R2 are already set the right way in Redream. Nothing to fix.' }
        'unopened' { Write-Warn2 'Redream has no controller settings yet. Open it once on the handheld, then run this again.' }
        default    { Write-Warn2 'Redream''s settings could not be changed. Please run this again.' }
    }
    Write-Host ''
    Write-Host '    Nothing else was changed. You can disconnect the cable now.' -ForegroundColor Cyan
}

function Test-Preinstalled([string]$pkg) {
    # $true when the app is the copy that came with the handheld (not one the user installed or updated).
    return ("$(Invoke-Adb shell pm path $pkg -AllowFail | Select-Object -First 1)" -match '^package:/(system|product|vendor)')
}

function Test-OwnDolphin($installed, [bool]$update) {
    # $true = a Dolphin is there that must not be touched. On a fresh install the old one that came with the handheld
    # doesn't count (same name; it is removed and replaced). On an update every Dolphin counts.
    if ($installed -notcontains $DolphinPkg) { return $false }
    return ($update -or -not (Test-Preinstalled $DolphinPkg))
}

function Get-PanelSize {
    # The panel's own width and height (RG406V 720 960: a tall panel, turned; RG476H 1280 960).
    $m = [regex]::Match("$(Invoke-Adb shell wm size -AllowFail)", 'Physical size: (\d+)x(\d+)')
    if ($m.Success) { return @([int]$m.Groups[1].Value, [int]$m.Groups[2].Value) }
    return @(720, 960)
}

function Get-LandscapeRotation {
    # Android's number for landscape: 0 on a panel that is wide by itself, 1 on the RG406V.
    $w, $h = Get-PanelSize
    return $(if ($w -ge $h) { 0 } else { 1 })
}

# The steps that tap through other apps were made for the RG406V's screen (960x720, density 240). On other handhelds
# Android shows everything in that layout while they run, and goes back right after. A display size the user picked in
# Android's settings is kept on the handheld meanwhile (liteblue_screen_prev), so a cut-off run is put right by the next.
function Set-TapScreen {
    $w, $h = Get-PanelSize
    if ($w -lt $h) { return }
    $script:EditorScreen = $null
    # Already noted (back from the editor, or called twice): then the size now is ours, not the user's.
    $prev = "$(Invoke-Adb shell settings get global liteblue_screen_prev -AllowFail | Select-Object -First 1)".Trim()
    if ($prev -notmatch '^(\d+|none)$') {
        $d = [regex]::Match("$(Invoke-Adb shell wm density -AllowFail)", 'Override density: (\d+)')
        $prev = if ($d.Success) { $d.Groups[1].Value } else { 'none' }
    }
    Invoke-Adb shell "settings put global liteblue_screen_prev $prev; wm size 960x720; wm density 240" -AllowFail | Out-Null
    $script:TapScreen = $true
    Start-Sleep -Seconds 2
}

# The real screen again, but with everything on it as big as at 960x720 (see Set-MelonLayout). Set-TapScreen or Reset-TapScreen ends it.
function Set-EditorScreen {
    $w, $h = Get-PanelSize
    $script:EditorScreen = @($w, $h)
    Invoke-Adb shell "wm size reset; wm density $([int](240 * $w / 960))" -AllowFail | Out-Null
    Start-Sleep -Seconds 2
}

function Reset-TapScreen {
    $prev = "$(Invoke-Adb shell settings get global liteblue_screen_prev -AllowFail | Select-Object -First 1)".Trim()
    $script:TapScreen = $false; $script:EditorScreen = $null
    if (-not $prev -or $prev -eq 'null') { return }
    $dens = if ($prev -match '^\d+$') { $prev } else { 'reset' }
    Invoke-Adb shell "wm size reset; wm density $dens; settings delete global liteblue_screen_prev" -AllowFail | Out-Null
    Start-Sleep -Seconds 2
}

# Google Play Protect blocks RetroArch's official build (made for Android 9) when it checks it, and once it has
# blocked it, it keeps blocking it. Our apps are checked against the tested files' SHA-256 before anything is
# installed, so while they install over USB, Play Protect's check of USB installs (verifier_verify_adb_installs)
# is paused, and put back right after. Play Protect stays on for everything else. The value from before is kept
# on the handheld (liteblue_adb_verify_prev), so the next run puts it back too if this one was cut off.
function Suspend-UsbAppCheck {
    $cur = "$(Invoke-Adb shell settings get global verifier_verify_adb_installs -AllowFail | Select-Object -First 1)".Trim()
    if (-not $cur -or $cur -eq 'null') { $cur = 'unset' }
    Invoke-Adb shell "settings put global liteblue_adb_verify_prev $cur; settings put global verifier_verify_adb_installs 0" -AllowFail | Out-Null
    $script:UsbCheckPaused = $true
}

function Restore-UsbAppCheck {
    $prev = "$(Invoke-Adb shell settings get global liteblue_adb_verify_prev -AllowFail | Select-Object -First 1)".Trim()
    if (-not $prev -or $prev -eq 'null') { $script:UsbCheckPaused = $false; return }
    if ($prev -eq 'unset') { $cmd = 'settings delete global verifier_verify_adb_installs' }
    elseif ($prev -match '^\d+$') { $cmd = "settings put global verifier_verify_adb_installs $prev" }
    else { $cmd = 'settings delete global verifier_verify_adb_installs' }
    Invoke-Adb shell "$cmd; settings delete global liteblue_adb_verify_prev" -AllowFail | Out-Null
    $script:UsbCheckPaused = $false
}

function Test-HandheldOnline {
    # $true when the handheld has a working internet connection (Android marks it VALIDATED).
    $n = Invoke-Adb shell "dumpsys connectivity 2>/dev/null | grep -c 'NetworkAgentInfo{.*IS_VALIDATED'" -AllowFail | Select-Object -First 1
    return ("$n".Trim() -match '^[1-9]')
}

function Wait-HandheldOffline {
    # Online, Google Play Protect checks each app as it installs and blocks RetroArch 1.22.2 ("Unsafe app blocked:
    # built for an older version of Android"). Offline it doesn't. So: ask for Wi-Fi off before installing apps.
    if (-not (Test-HandheldOnline)) { return }
    Write-Host ''
    Write-Host '    The handheld is online. Please turn Wi-Fi OFF on the handheld now (swipe down, tap Wi-Fi):' -ForegroundColor Cyan
    Write-Host '    online, Google Play Protect blocks RetroArch. Turn it back on when the install is finished.' -ForegroundColor Cyan
    for ($i = 0; $i -lt 120; $i++) {
        Start-Sleep -Seconds 1
        if (-not (Test-HandheldOnline)) { Write-Ok 'Wi-Fi is off'; return }
    }
    Write-Warn2 'The handheld is still online: RetroArch may be blocked by Play Protect.'
}

function Start-AppCompile($pkgs) {
    # Prepares the apps for a fast start (Android's own "speed" compile) in the background on the handheld, while the
    # installer goes on. Wait-AppCompile collects the result.
    $f = [IO.Path]::GetTempFileName()
    $lines = @($pkgs | ForEach-Object { "echo $_ `$(cmd package compile -m speed -f $_ 2>&1)" }) + 'echo finished'
    [IO.File]::WriteAllText($f, ($lines -join "`n") + "`n", (New-Object Text.UTF8Encoding $false))
    Invoke-Adb push $f /data/local/tmp/liteblue-compile.sh -AllowFail | Out-Null
    Remove-Item $f -Force
    Invoke-Adb shell 'cd /data/local/tmp; rm -f liteblue-compile.txt; nohup sh liteblue-compile.sh > liteblue-compile.txt 2>/dev/null < /dev/null &' -AllowFail | Out-Null
}

function Wait-AppCompile($pkgs) {
    # Waits for the background compile (it is normally long done). Whatever is missing is done now. Returns how many worked.
    $out = @()
    for ($i = 0; $i -lt 120; $i++) {
        $out = @(Invoke-Adb shell 'cat /data/local/tmp/liteblue-compile.txt 2>/dev/null' -AllowFail)
        if ($out -contains 'finished' -or -not $out) { break }
        Start-Sleep -Milliseconds 500
    }
    $n = 0
    foreach ($p in $pkgs) {
        if ($out -match ('^' + [regex]::Escape($p) + ' .*Success')) { $n++; continue }
        if ("$(Invoke-Adb shell cmd package compile -m speed -f $p -AllowFail)" -match 'Success') { $n++ }
    }
    Invoke-Adb shell 'rm -f /data/local/tmp/liteblue-compile.sh /data/local/tmp/liteblue-compile.txt' -AllowFail | Out-Null
    return $n
}

function Get-AppVersion($pkg) {
    # Installed versionName, '' if not installed.
    $r = Invoke-Adb shell "dumpsys package $pkg 2>/dev/null | grep -m1 versionName=" -AllowFail | Select-Object -First 1
    if ("$r" -match 'versionName=(\S+)') { return $Matches[1] }
    return ''
}

function Test-VersionReady([string]$have, [string]$want) {
    # Update: the installed version is the tested one or newer (RetroArch says 1.22.2_GIT). A newer app stays:
    # Android refuses to put an older version over it.
    if ($have -notmatch '^v?(\d+(\.\d+){0,3})') { return $false }
    $h = $Matches[1]; if ($h -notmatch '\.') { $h += '.0' }
    if ($want -notmatch '\.') { $want += '.0' }
    return ([version]$h -ge [version]$want)
}

function Start-Log($name) {
    New-Item -ItemType Directory -Force $LogDir | Out-Null
    $path = Join-Path $LogDir ("{0}_{1}.log" -f $name, (Get-Date -Format 'yyyyMMdd_HHmmss'))
    Start-Transcript -Path $path | Out-Null
    $script:LogPath = $path
    return $path
}

function Stop-Log {
    # Ends the log and takes out what identifies the user's PC, so the log can be shared safely:
    # PowerShell's header lines (Windows user name, PC name, command line, process ID) and any
    # mention of the user name, PC name or user folder elsewhere.
    try { Stop-Transcript | Out-Null } catch { }
    if (-not $script:LogPath -or -not (Test-Path -LiteralPath $script:LogPath)) { return }
    try {
        $text = [IO.File]::ReadAllText($script:LogPath)
        $text = [regex]::Replace($text, '(?m)^(Username|RunAs User|Machine|Host Application|Process ID):.*
?
', '')
        if ($script:Timing.Count) {
            $text += "`r`n---- timings (since start, since the line before) ----`r`n" + ($script:Timing -join "`r`n") + "`r`n"
        }
        if ($env:USERPROFILE)  { $text = $text.Replace($env:USERPROFILE, '%USERPROFILE%') }
        foreach ($v in @($env:USERNAME, $env:COMPUTERNAME)) {
            if ($v -and $v.Length -ge 3) { $text = [regex]::Replace($text, [regex]::Escape($v), '<hidden>', 'IgnoreCase') }
        }
        [IO.File]::WriteAllText($script:LogPath, $text, (New-Object Text.UTF8Encoding $true))
    } catch { }
}
