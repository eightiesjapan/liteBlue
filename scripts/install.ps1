# liteBlue - installer (Windows). Run via install.bat.
# Unofficial community patch. Not affiliated with Anbernic. No warranty.
. (Join-Path $PSScriptRoot 'common.ps1')

function Resolve-App($id) {
    # Every app: always the tested version (see $Pinned and $OurApps in common.ps1), never "latest"
    if ($Pinned[$id]) { return $Pinned[$id] }
    return $OurApps[$id]
}

function Test-Apk($path, [long]$expectedSize) {
    if (-not (Test-Path $path)) { return $false }
    $len = (Get-Item $path).Length
    if ($len -lt 50KB) { return $false }
    if ($expectedSize -gt 0 -and $len -ne $expectedSize) { return $false }
    $fs = [IO.File]::OpenRead($path); $b = New-Object byte[] 2; [void]$fs.Read($b, 0, 2); $fs.Close()
    return ($b[0] -eq 0x50 -and $b[1] -eq 0x4B)   # "PK" = zip/apk
}

function Get-Apk($id) {
    # 1) Offline: user-provided APK in apks\
    $patterns = @{ retroarch = 'RetroArch*.apk'; launcher = 'liteBlue-frontBlue-*.apk'; armsx2 = 'ARMSX2*.apk'; melonds = 'melonDS*.apk'; dolphin = 'Dolphin*.apk'; files = 'MaterialFiles*.apk'; helper = 'liteBlue-helper-*.apk' }
    $local = Get-ChildItem -Path $LocalApkDir -Filter $patterns[$id] -ErrorAction SilentlyContinue |
        Where-Object { $id -ne 'retroarch' -or ($_.Name -match 'aarch64') -eq ($RaPkg -match 'aarch64') } | Select-Object -First 1
    if ($local -and (Test-Apk $local.FullName 0)) { Write-Ok "$id : using local file apks\$($local.Name)"; return $local.FullName }
    if ($id -eq 'helper' -and (Test-Path $HelperDevBuild)) { Write-Ok 'helper: using the local build'; return $HelperDevBuild }
    if ($id -eq 'launcher' -and (Test-Path $LauncherDevBuild)) { Write-Ok 'frontBlue: using the local build'; return $LauncherDevBuild }
    # 2) Online: the tested version
    $info = Resolve-App $id
    $dest = Join-Path $DownloadDir $info.File
    $hashOk = { param($f) -not $info.Sha256 -or (Get-FileHash -Algorithm SHA256 $f).Hash -eq $info.Sha256 }
    if ((Test-Apk $dest 0) -and (& $hashOk $dest)) { Write-Ok "$id $($info.Version): already downloaded"; return $dest }
    Write-Host "    Downloading $id $($info.Version) ..."
    Write-Host "      $($info.Url)"
    New-Item -ItemType Directory -Force $DownloadDir | Out-Null
    Invoke-WebRequest -UseBasicParsing -UserAgent $UserAgent -Uri $info.Url -OutFile $dest
    if (-not (Test-Apk $dest 0)) { Remove-Item $dest -ErrorAction SilentlyContinue; throw "$id download is incomplete or not an APK" }
    if (-not (& $hashOk $dest)) {
        Remove-Item $dest -ErrorAction SilentlyContinue
        throw "$id $($info.Version) download is not the tested file (checksum differs). Try again later"
    }
    Write-Ok "$id $($info.Version): downloaded ($([math]::Round((Get-Item $dest).Length / 1MB, 1)) MB)"
    return $dest
}

# ---------------------------------------------------------------- main
$log = Start-Log 'install'
Set-BigWindow
$origColor = $Host.UI.RawUI.ForegroundColor
try {
    try { $Host.UI.RawUI.ForegroundColor = $TextColor } catch { }   # liteBlue: plain text in blue
    $Steps = 6; $b = 1   # fresh: getting ready, what liteBlue does, your choices, downloading, installing, done
    Write-Banner $b 0 'getting ready'
    Write-Host ''
    Write-Host '    Turns your Anbernic handheld into a clean game console: frontBlue, RetroArch and ARMSX2, set up and ready.'
    Write-Host '    Unofficial, no warranty. Your games and saves are never touched.' -ForegroundColor DarkCyan

    $script:Adb = Find-Adb
    Wait-ForDevice
    Restore-UsbAppCheck   # in case an earlier run was cut off while it was paused
    Reset-TapScreen       # the same for the screen layout

    # 1. Device + firmware check
    Write-Step 'Checking device'
    $model = Get-Prop 'ro.product.model'
    $fw    = Get-Prop 'ro.build.display.id'
    $device = Get-ConnectedDevice
    if (-not $device) { throw "liteBlue doesn't know this handheld (found '$model'). Right now it works on the Anbernic $((@($Devices.Values | Where-Object { $_.Ready }).Name | Sort-Object) -join ' and '). Nothing was changed." }
    Write-Ok "Anbernic $($device.Name) detected"
    if (-not $device.Ready) {
        Write-DeviceName $device.Name "IS CONNECTED (firmware $fw)"
        Write-Host ''
        throw "liteBlue isn't ready for the $($device.Name) yet. Nothing was changed."
    }
    # Older than V1.30 (RG406V): refuse. Those builds lack Anbernic's Control Center (side button), and a later
    # update to 1.30 would bring back apps that take the Home screen from liteBlue.
    if ($device.MinFw -and $fw -match '^V(\d+)\.(\d+)') {
        if ([version]"$($Matches[1]).$($Matches[2])" -lt [version]$device.MinFw) {
            throw "Firmware $fw is too old. Update the handheld to V$($device.MinFw) first (system update in Settings, over Wi-Fi), then run this installer again. Nothing was changed."
        }
    }
    if ($device.TestedFw -notcontains $fw) {
        if (-not (Confirm-YesNo "Firmware $fw is untested (tested: $($device.TestedFw -join ', ')). Install anyway?")) { throw 'Cancelled - nothing was changed.' }
    } else { Write-Ok "Firmware $fw" }
    $apps = Read-AppsFile
    $installed = Get-InstalledPackages
    $plainRa = Select-RetroArch

    # 1b. liteBlue already on the handheld? Then this run is an update: apps are updated in place (their data
    #     stays), new settings are added, and nothing the user changed is set back. Games and saves are never touched.
    #     Repair (picked here) = an update that also puts liteBlue's RetroArch settings back where the user changed
    #     them, reinstalls missing apps and cores, and makes liteBlue Home again. Games, saves, states,
    #     BIOS, game art and ARMSX2's data are never touched.
    $state = Get-LiteBlueState
    # An install that was cut off (cable, battery): start it again from the top. Everything is set up as on a new
    # handheld; only apps that came with the handheld are removed, never one from /data (that is ours or the user's).
    $resume = [bool]($state -and $state.Unfinished)
    $update = [bool]$state -and -not $resume
    $repair = $false
    if ($update) {
        $Steps = 5   # getting ready, update/repair, downloading, updating/repairing, done
        Write-Banner (++$b) $Steps 'update or repair'
        $from = if ($state.Version) { "liteBlue $($state.Version)" } else { 'an earlier liteBlue test version' }
        Write-DeviceName $device.Name "IS CONNECTED (firmware $fw, $from is on it)"
        $news = Get-VersionNews $state.Version (Get-NewestLiteBlue)
        if ($news.Text) { Add-Time $news.Text; Write-NewsBox $news.Text }
        Write-Host '    Your games, saves and game art stay either way. (Clean start: factory reset first.)' -ForegroundColor DarkCyan
        # Update is only offered when this installer is newer than the liteBlue on the handheld (user, 2026-12-28).
        $menu = @(Get-RerunMenu $state.Version)
        $default = if ($menu[0].Id -eq 'update' -and $news.State -eq 'old') { 1 } else { $menu.Count }   # otherwise Enter = Quit
        $pick = $menu[(Read-Choice 'What should the installer do?' @($menu | ForEach-Object { $_.Text }) $default) - 1].Id
        if ($pick -eq 'quit') { throw 'Cancelled - nothing was changed.' }
        if ($pick -eq 'redream') { Add-Time 'mode: Redream fix'; Invoke-RedreamFix $installed; return }   # only this, no restart
        $repair = ($pick -eq 'repair')
        if ($repair) { Add-Time 'mode: repair' }
    }
    $tweak = $update -and -not $repair   # keep the user's own changes (update only)
    # Dolphin (GameCube, Wii). Fresh install: comes with it. Update / Repair: offered when there is none; one that is there is left alone.
    # liteblue_dolphin: 1 = liteBlue set it up; 0 = liteBlue installed it, but the setup was cut off (then it is done again).
    $dolphinMark = "$(Invoke-Adb shell settings get global liteblue_dolphin -AllowFail | Select-Object -First 1)".Trim()
    $dolphinHalf = $installed -contains $DolphinPkg -and $dolphinMark -eq '0'
    $wantDolphin = $dolphinHalf -or -not (Test-OwnDolphin $installed $update)
    if ($update -and $wantDolphin -and -not $dolphinHalf) {
        Write-Host ''
        Write-Host '    GameCube and Wii games run in Dolphin, and there is no Dolphin on your handheld yet.'
        Write-Host '    liteBlue installs it with the graphics driver, hotkeys and buttons for each game.'
        $wantDolphin = Confirm-YesNo 'Install Dolphin, all set up? (recommended)' 'n for no'
        if (-not $wantDolphin) { Write-Info2 'Dolphin was skipped. Changed your mind? Run the installer again and pick Repair.' }
    }
    # Systems newer than the user's games folder: offer their (empty) folders.
    $addFolders = @(); $roms = Find-RomsFolder
    if ($roms) {
        $missing = @(Get-MissingFolders (Get-RomsFolderCounts $roms))
        if ($missing.Count) {
            Write-Host ''
            Write-Host "    Your $($roms.Name) folder has no folder for: $($missing -join ', ')."
            Write-Host "    liteBlue can make $(if ($missing.Count -gt 1) { 'them' } else { 'it' }) for you (empty, nothing else on the card is changed)."
            if (Confirm-YesNo "Make the $(if ($missing.Count -gt 1) { 'folders' } else { 'folder' }) $($missing -join ' and ')?" 'n for no') { $addFolders = $missing }
        }
    }
    # Another launcher chosen as Home since (not the handheld's own one): an update leaves that choice alone.
    $otherHome = ''
    if ($tweak) {
        $h = Get-HomePackage
        if ($h -and ($h -split '/')[0] -notin (@($LauncherPkg, 'android', 'com.android.launcher3', 'com.android.settings', $NsPkg) + $HomeThieves)) { $otherHome = $h }
    }

    # 2. Fresh-reset check: third-party apps the user installed themselves
    $own = @(Invoke-Adb shell pm list packages -3 -f --user 0 | Where-Object { $_ -match '^package:/data/app/' } |
             ForEach-Object { ($_ -split '=')[-1] } |
             Where-Object { $_ -notin @('com.android.vending', 'com.google.android.gms') })
    if ($resume) { Write-Info2 'The last install was not finished, so it is done again from the start.' }
    if ($own.Count -gt 0 -and -not $update -and -not $resume) {
        if (-not (Confirm-YesNo "Not freshly reset ($($own.Count) apps of your own found; a reset first is best). Install anyway?")) { throw 'Cancelled - nothing was changed.' }
    }
    if (-not $resume) { $script:Notes.Clear() }   # already answered above

    # 2b. Your choices. liteBlue (the Home screen) shows every system by itself, already set to the
    #     emulator this patch installs (launcher/app/src/main/assets/systems.txt).
    $systems = @(Read-Systems)
    if ($update) {   # the choices made at the first install, or since then in frontBlue (Settings > Hotkeys / RetroArch settings)
        $retroLook = ($state.Look -eq 'retro'); $hotkeys = $state.Hotkeys
    }
    else {
        # The main thing first: what liteBlue does, and the one "go" question. Extras come after.
        Write-Banner (++$b) $Steps 'what liteBlue does'
        Show-Notes
        Write-DeviceName $device.Name "IS CONNECTED (firmware $fw)"
        $rm = @($apps.Remove | Where-Object { $installed -contains $_.Package })
        $emus = @($rm | Where-Object { $_.Description -like 'Emulator:*' }).Count
        Write-Host ''
        Write-Host "    Removes:  $emus old preinstalled emulators + $($rm.Count - $emus) unused apps (list: apps.txt)"
        Write-Host "    Installs: frontBlue (game launcher, your Home screen), RetroArch with $(@(Get-RetroArchCoreNames).Count) cores,"
        Write-Host '              ARMSX2 (PS2), melonDS (DS), Dolphin (GameCube, Wii), Material Files, side button helper'
        Write-Host '    Sets up:  controls, hotkeys and screens per system, system pictures, dark mode,'
        Write-Host '              hidden navigation bar, side button = Control Center'
        Write-Host ''
        Write-Host '    Takes a few minutes. Back to stock any time: factory reset.' -ForegroundColor DarkCyan
        if (-not (Confirm-YesNo "Would you like to go ahead and install liteBlue on this $($device.Name)?")) { throw 'Cancelled - nothing was changed.' }
        Write-Banner (++$b) $Steps 'your choices'
        # Pixel perfect or retro look (shaders)
        $retroLook = Read-RetroLook
        # RetroArch hotkeys (L3 + a second button): liteBlue's layout. Others are chosen in frontBlue > Settings > Hotkeys.
        $hotkeys = 1
    }

    # 3-4. Download everything BEFORE changing anything on the device.
    # RetroArch + liteBlue are required; ARMSX2 is installed by default but skipped (warning) if unavailable.
    Write-Banner (++$b) $Steps 'downloading (on this computer)'
    Write-Step 'Downloading apps and cores'
    $order = @('retroarch', 'launcher', 'armsx2', 'melonds', 'dolphin', 'files', 'helper')
    $pkgOf = @{ retroarch = $RaPkg; launcher = $LauncherPkg; armsx2 = 'com.armsx2'; melonds = $MelonPkg; dolphin = $DolphinPkg; files = $FilesPkg; helper = $HelperPkg }
    $nameOf = @{ retroarch = 'RetroArch'; launcher = 'frontBlue'; armsx2 = 'ARMSX2'; melonds = 'melonDS'; dolphin = 'Dolphin'; files = 'Material Files'; helper = 'side button helper' }
    # Update: apps that are there in the tested version or a newer one are not downloaded and not touched.
    $ready = @(if ($update) { $order | Where-Object { $Pinned[$_] -and (Test-VersionReady (Get-AppVersion $pkgOf[$_]) $Pinned[$_].Version) } })
    $apk = @{}
    if ($dolphinHalf) { $ready = @($ready | Where-Object { $_ -ne 'dolphin' }) }
    foreach ($id in $ready) { if ($id -ne 'dolphin') { $apk[$id] = 'installed'; Write-Ok "$($nameOf[$id]): already there" } }
    if ($update -and -not $wantDolphin -and $installed -contains $DolphinPkg) { Write-Ok 'Dolphin: already there, your settings stay' }
    if (-not $apk.retroarch) { $apk.retroarch = Get-Apk 'retroarch' }
    $apk.launcher = Get-Apk 'launcher'
    # System pictures for this handheld's screen. Update: only when this patch has newer ones.
    $picPack = $PicturePacks[$device.Pictures].File
    $picsDue = -not $update -or $repair -or $installed -notcontains $LauncherPkg -or
               "$(Invoke-Adb shell settings get global liteblue_pictures -AllowFail | Select-Object -First 1)".Trim() -ne $picPack
    $picDir = $null
    if ($picsDue) {
        $picDir = Get-PicturePack $device.Pictures
        if ($picDir) { Write-Ok "System pictures for the $($device.Name) ready ($($device.Pictures))" }
        else { Write-Warn2 'The system pictures could not be downloaded: frontBlue shows plain backgrounds. Run the installer again later and pick Repair.' }
    }
    try { if (-not $apk.armsx2) { $apk.armsx2 = Get-Apk 'armsx2' } }
    catch { Write-Warn2 "ARMSX2 could not be downloaded ($($_.Exception.Message)). It will be skipped." }
    try { if (-not $apk.melonds) { $apk.melonds = Get-Apk 'melonds' } }
    catch { Write-Warn2 "melonDS could not be downloaded ($($_.Exception.Message)). DS games run in RetroArch instead." }
    # Dolphin: never replaces or changes one that is there ($wantDolphin, see above).
    if ($wantDolphin) {
        try { $apk.dolphin = Get-Apk 'dolphin' }
        catch { Write-Warn2 "Dolphin could not be downloaded ($($_.Exception.Message)). For GameCube and Wii install it yourself: dolphin-emu.org." }
    }
    if ($retroLook) {
        foreach ($sp in Get-SlangShaders $systems) { Write-Ok "Shader ready: $(Split-Path $sp -Leaf)" }
    }
    try { if (-not $apk.files) { $apk.files = Get-Apk 'files' } }
    catch { Write-Warn2 "Material Files could not be downloaded ($($_.Exception.Message)). Files by Google is kept." }
    try { $apk.helper = Get-Apk 'helper' }
    catch { Write-Warn2 "liteBlue Helper (side button) could not be downloaded ($($_.Exception.Message)). The side button will simply do nothing." }
    # RetroArch cores (config/retroarch-cores.txt): optional, a failed download only skips that core.
    $cores = @()
    # Update: cores only when this patch brings a newer tested core pack than the one installed.
    # Repair: always (RetroArch says "already installed" for the ones that are there).
    $coresDue = $repair -or -not ($update -and $state.Cores -eq $CorePack.Date)
    if ($apk.retroarch -and $coresDue) {
        # An Update from the pack before this one: only the cores that are new.
        $newOnly = $update -and -not $repair -and $state.Cores -eq $CorePackNew.Since
        Write-Host "    Downloading $(if ($newOnly) { "$($CorePackNew.Cores.Count) new" } else { @(Get-RetroArchCoreNames).Count }) RetroArch cores ..."
        $cores = @(Get-RetroArchCores -NewOnly:$newOnly)
        Write-Ok "$($cores.Count) RetroArch cores ready"
    }
    if ($apk.retroarch -and (Get-RetroArchProfiles)) { Write-Ok "RetroArch's controller profiles ready" }
    # The PSP core needs its own support files. Update: only when they are not there yet.
    $pspDue = $apk.retroarch -and (-not $update -or $repair -or -not (Test-PspFiles))
    if ($pspDue) { $pspDue = Get-PspFiles; if ($pspDue) { Write-Ok "The PSP core's support files ready" } }
    # ARMSX2: the MaliSX2 GPU driver (installed into ARMSX2 later, on the handheld)
    $mali = $null
    # Update: MaliSX2 only on a handheld that got it from liteBlue before and when this patch has a newer one.
    # Repair: when ARMSX2 is missing and gets installed fresh (an installed ARMSX2 keeps its own driver setting).
    $armsx2Missing = $installed -notcontains 'com.armsx2'
    # An update never imports a newer MaliSX2 into an ARMSX2 that has one: the import can't switch ARMSX2's own
    # driver setting (launch option = that launch only), so ARMSX2's own "GPU driver update" offer does that step.
    $maliDue = -not $update -or ($repair -and $armsx2Missing)
    if ($apk.armsx2 -and $maliDue) {
        $mali = Get-MaliSX2
        if ($mali) { Write-Ok "MaliSX2 $($MaliSX2.Version) GPU driver for ARMSX2 ready" }
    }
    $dolphinMali = if ($apk.dolphin) { if ($mali) { $mali } else { Get-MaliSX2 } }

    # 5. Install / update (the "go" was given on the 'what liteBlue does' or 'update' screen)
    if (-not $update) { Write-Banner (++$b) $Steps 'installing (hands off the handheld)' }
    elseif ($repair) { Write-Banner (++$b) $Steps 'repairing (hands off the handheld)' }
    else { Write-Banner (++$b) $Steps 'updating (hands off the handheld)' }
    Show-Notes
    # Apps to install: on an update only those not there yet or in another version (our helper: always,
    # it is small and keeps no data). Updating in place keeps each app's data and settings.
    $toInstall = @($order | Where-Object { $apk[$_] -and $ready -notcontains $_ })
    # An update removes nothing: an app on the list that is there again was put back by the user (e.g. from the Play Store).
    $toRemove = if ($update) { @() } else { @($apps.Remove | Where-Object { $installed -contains $_.Package }) }
    if (-not $wantDolphin) { $toRemove = @($toRemove | Where-Object { $_.Package -ne $DolphinPkg }) }
    # After a cut-off install: only what came with the handheld (our RetroArch has the same name as the old one).
    if ($resume) { $toRemove = @($toRemove | Where-Object { Test-Preinstalled $_.Package }) }
    # Update and Repair: only the stock apps that take the Home screen from liteBlue, if a firmware update brought them back.
    if ($update) { $toRemove = @($apps.Remove | Where-Object { $HomeThieves -contains $_.Package -and $installed -contains $_.Package }) }
    # Files by Google is only replaced when the Files shortcut is there to take its place.
    if (-not $apk.files) { $toRemove = @($toRemove | Where-Object { $_.Package -ne 'com.google.android.apps.nbu.files' }) }
    Write-Host ''
    if ($update) {
        $vers = @($toInstall | Where-Object { $Pinned[$_] } | ForEach-Object { "$($nameOf[$_]) $($Pinned[$_].Version)" })
        $what = if ($repair) { 'Reinstalls' } else { 'Updates' }
        Write-Host "    ${what}: $(if ($vers) { $vers -join ', ' } else { 'other apps are fine' }); frontBlue; side button helper"
        if ($coresDue -and $cores) { Write-Host "    RetroArch cores: tested pack $($CorePack.Date)" }
        if ($repair) { Write-Host '    Puts liteBlue''s RetroArch settings back. Games, saves and game art stay.' }
        else { Write-Host '    Adds new liteBlue settings. Your own settings, games and saves stay.' }
        Write-Host ''
    }
    Write-Host '    The handheld''s screen moves by itself now and then: don''t touch it.'

    # Android's one-off "Viewing full screen - GOT IT" tip would cover the screen automation later
    # (Control Center, RetroArch) on a fresh device: mark it as already seen before any app goes full screen.
    Invoke-Adb shell settings put secure immersive_mode_confirmations confirmed -AllowFail | Out-Null
    Set-LiteBlueBusy $true; $script:Busy = $true

    # 6. Remove (on an update: only what is still there, e.g. added to apps.txt since)
    if ($toRemove) { Write-Step 'Removing preinstalled apps' }
    $systemApps = @(Invoke-Adb shell pm list packages -s -AllowFail | ForEach-Object { "$_".Trim() -replace '^package:', '' })
    foreach ($a in $toRemove) {
        # Preinstalled emulators (/system/preloadapp, RetroArch included) are removed COMPLETELY:
        # "-k --user 0" would keep their package entry + signature, and Android then refuses any
        # other build of the same app (e.g. NetherSX2 = xyz.aethersx2.android, or the Play Store
        # version of an emulator): "App not installed as package conflicts with an existing package".
        # A factory reset still brings them back. Real system apps (/system, /product, ... ; on the RG477V that
        # is every emulator) can only be removed for the user, so they keep "-k --user 0".
        $cmdArgs = if ($systemApps -notcontains $a.Package) { @('shell', 'pm', 'uninstall', $a.Package) }
                else { @('shell', 'pm', 'uninstall', '-k', '--user', '0', $a.Package) }
        $r = Invoke-Adb @cmdArgs -AllowFail
        if ($r -match 'Success') { Write-Ok $a.Package } else { Write-Warn2 "$($a.Package): $r" }
    }

    # 7. Install
    Write-Step $(if ($repair) { 'Checking apps' } elseif ($update) { 'Updating apps' } else { 'Installing apps' })
    Write-Host '    (Play Protect''s check of USB installs is paused while the apps install, and back on right after.)' -ForegroundColor DarkCyan
    Suspend-UsbAppCheck
    foreach ($id in $toInstall) {
        Write-Host "    Installing $id ..."
        $r = Invoke-Adb install -r $apk[$id] -AllowFail
        if ($id -eq 'helper' -and ($r -match 'UPDATE_INCOMPATIBLE')) {
            # Installed helper is signed with another key (e.g. an older test build). It keeps no data:
            # remove it and install this one.
            Invoke-Adb uninstall $HelperPkg -AllowFail | Out-Null
            $r = Invoke-Adb install $apk[$id] -AllowFail
        }
        if ($r -match 'Success') {
            Write-Ok $id
            if ($id -eq 'dolphin') { Invoke-Adb shell settings put global liteblue_dolphin 0 -AllowFail | Out-Null }   # 1 once it is set up
        }
        elseif ($update -and ($r -match 'UPDATE_INCOMPATIBLE')) {
            # Signed with another key: it can't be updated in place, and removing it would delete its data. Left alone.
            Write-Warn2 "$($nameOf[$id]) was left as it is: the installed copy is signed differently (removing it would delete its data)."
            $toInstall = @($toInstall | Where-Object { $_ -ne $id })
        }
        elseif ("$r" -match 'VERIFICATION_FAILURE') { Write-Err "$($nameOf[$id]) was blocked by Google Play Protect. Run the installer again." }
        else { Write-Err "$id : $($r -join ' ')" }
    }
    Restore-UsbAppCheck
    Set-AppsEnglish ([bool]$apk.dolphin)
    if ($apk.files) {
        # Material Files: "All files access" + notifications (copy progress) granted now, so it
        # opens straight into the files without permission pop-ups.
        Invoke-Adb shell appops set $FilesPkg MANAGE_EXTERNAL_STORAGE allow -AllowFail | Out-Null
        Invoke-Adb shell pm grant $FilesPkg android.permission.POST_NOTIFICATIONS -AllowFail | Out-Null
        $r = Invoke-Adb shell appops get $FilesPkg MANAGE_EXTERNAL_STORAGE -AllowFail
        if ("$r" -match 'allow') { Write-Ok 'Material Files: file access granted' }
        else { Write-Info2 'Material Files will ask for file access when you first open it.' }
    }
    if ($apk.armsx2) {
        # ARMSX2 opens PS2 games from the ROMs folder by their normal path: needs "All files access".
        Invoke-Adb shell appops set com.armsx2 MANAGE_EXTERNAL_STORAGE allow -AllowFail | Out-Null
    }
    $lbInstalled = (Get-InstalledPackages) -contains $LauncherPkg
    if ($lbInstalled) {
        # liteBlue reads the ROMs folder by its normal path, which needs "All files access".
        Invoke-Adb shell appops set $LauncherPkg MANAGE_EXTERNAL_STORAGE allow -AllowFail | Out-Null
        # Settings > Screen and lights: the screen brightness
        Invoke-Adb shell appops set $LauncherPkg WRITE_SETTINGS allow -AllowFail | Out-Null
        # Its system pictures, before it becomes Home (then it shows them from the first moment).
        if ($picsDue) {
            $art = Install-SystemPictures $picDir
            if (-not $picDir) { }   # already reported at the download; the logos are in place
            elseif ($art.Ok) {
                Write-Ok "frontBlue: $($art.Pictures) system pictures, $($art.Machines) machine photos and $($art.Logos) logos added"
                Invoke-Adb shell settings put global liteblue_pictures $picPack -AllowFail | Out-Null
            }
            else { Write-Warn2 "frontBlue: only $($art.Pictures) system pictures, $($art.Machines) machine photos and $($art.Logos) logos could be added. Run the installer again and pick Repair." }
        }
    }

    # 8. liteBlue as the Home app
    #    Tested on V1.30: the Home role alone is not enough (a preferred Home activity wins), and
    #    com.anbernic.ai re-pins the stock launcher at every boot (it is removed above).
    Write-Step 'Setting frontBlue as the Home app'
    if ($lbInstalled -and $otherHome) {
        # (installing frontBlue makes Android forget the choice, so it is set again)
        Invoke-Adb shell cmd role add-role-holder --user 0 android.app.role.HOME (($otherHome -split '/')[0]) -AllowFail | Out-Null
        Invoke-Adb shell cmd package set-home-activity --user 0 $otherHome -AllowFail | Out-Null
        Write-Info2 "Home stays $(($otherHome -split '/')[0]), as you chose. For frontBlue as Home again: run the installer and pick Repair."
    }
    elseif ($lbInstalled) {
        Invoke-Adb shell cmd role add-role-holder --user 0 android.app.role.HOME $LauncherPkg -AllowFail | Out-Null
        Invoke-Adb shell cmd package set-home-activity --user 0 $LauncherActivity -AllowFail | Out-Null
        $homeOut = Invoke-Adb shell cmd package resolve-activity --brief -c android.intent.category.HOME -a android.intent.action.MAIN -AllowFail
        if ($homeOut -match [regex]::Escape($LauncherPkg)) {
            Write-Ok 'Home = frontBlue'
            if ($installed -contains $NsPkg) { Write-Info2 'NeoStation is still installed (frontBlue replaces it). Don''t need it? Settings > Apps > NeoStation > Uninstall.' }
        }
        else {
            Write-Warn2 'Could not set it automatically. Opening the Home app settings on the handheld - pick frontBlue there.'
            Invoke-Adb shell am start -a android.settings.HOME_SETTINGS -AllowFail | Out-Null
        }
    } else {
        # Never leave the device without a launcher: the stock one stays enabled.
        Write-Warn2 'frontBlue is not installed - Home not changed, stock launcher left enabled.'
    }
    # 8b. Side button helper: enable its accessibility service (keeps any others already enabled)
    $bound = $false
    if ($apk.helper -and ((Get-InstalledPackages) -contains $HelperPkg)) {
        Write-Step 'Enabling the side button helper'
        # Rotation guard: lets the helper put the landscape lock back if the firmware resets it
        Invoke-Adb shell appops set $HelperPkg WRITE_SETTINGS allow -AllowFail | Out-Null
        # Without this Android hides the helper's short messages ("Background apps closed").
        Invoke-Adb shell pm grant $HelperPkg android.permission.POST_NOTIFICATIONS -AllowFail | Out-Null
        $cur = (Invoke-Adb shell settings get secure enabled_accessibility_services -AllowFail | Select-Object -First 1)
        $list = @(("$cur" -split ':') | Where-Object { $_ -and $_ -ne 'null' -and $_ -ne $HelperService })
        $list += $HelperService
        Invoke-Adb shell settings put secure enabled_accessibility_services ($list -join ':') -AllowFail | Out-Null
        Invoke-Adb shell settings put secure accessibility_enabled 1 -AllowFail | Out-Null
        # Android binds the service a few seconds later: wait up to ~15 s before giving up.
        for ($i = 0; $i -lt 32 -and -not $bound; $i++) {
            Start-Sleep -Milliseconds 500
            $bound = ((Invoke-Adb shell dumpsys accessibility -AllowFail) -join "`n") -match 'Bound services:\{Service\[label=liteBlue side button'
        }
        if ($bound) { Write-Ok 'Side button now opens/closes Control Center' }
        else { Write-Warn2 'Helper installed but its service did not start. Settings > Accessibility > liteBlue side button.' }
    }

    # 8c. Navigation: the firmware's own hideable 3-button bar, hidden. Nothing covers games (the
    #     gesture bar's white handle would); a swipe up from the bottom edge shows Back/Home/Recents
    #     for a few seconds. show_navigationbar is Anbernic/Unisoc's own setting (0 = hidden).
    #     With the helper running, the side button can no longer switch Home to the stock launcher,
    #     so the stock launcher stays enabled (it powers Recents and is a backup Home). Without the
    #     helper, the safe fallback is to disable it.
    if ($lbInstalled) {
        Write-Step 'Hiding the navigation bar'
        Invoke-Adb shell cmd overlay enable-exclusive --category com.android.internal.systemui.navbar.threebutton -AllowFail | Out-Null
        # The RG477V doesn't have that setting: its bar stays, and only shows in apps that aren't full screen.
        $canHide = "$(Invoke-Adb shell settings get system show_navigationbar -AllowFail | Select-Object -First 1)".Trim() -match '^\d+$'
        if ($canHide) { Invoke-Adb shell settings put system show_navigationbar 0 -AllowFail | Out-Null }
        Start-Sleep -Milliseconds 700
        $mode = Invoke-Adb shell settings get secure navigation_mode -AllowFail | Select-Object -First 1
        $show = Invoke-Adb shell settings get system show_navigationbar -AllowFail | Select-Object -First 1
        if (-not $canHide) { Write-Ok 'Navigation bar: buttons, only seen in apps that are not full screen' }
        elseif ("$mode".Trim() -eq '0' -and "$show".Trim() -eq '0') { Write-Ok 'Navigation bar hidden (swipe up from the bottom edge to show it)' }
        else { Write-Warn2 "Navigation bar not confirmed hidden (mode $mode, show $show)." }
        if (-not $bound) {
            Write-Step 'Side button safety fallback (helper not running)'
            foreach ($d in $apps.Disable) {
                $r = Invoke-Adb shell pm disable-user --user 0 $d.Package -AllowFail
                if ($r -match 'disabled') { Write-Ok "disabled $($d.Package)" } else { Write-Warn2 "$($d.Package): $r" }
            }
        }
    }

    # 9-9c: dark mode, wallpaper, screen timeout, lock screen, update reminder, sounds: fresh installs only
    # (on an update the user may have changed them since). The landscape lock is liteBlue's own and always set.
    if (-not $update) {
    # 9. Dark mode (system-wide)
    Write-Step 'Turning on dark mode'
    Invoke-Adb shell cmd uimode night yes -AllowFail | Out-Null
    Write-Ok 'Dark mode on'

    # 9-. Black wallpaper (it flashes for a moment at boot before liteBlue draws) and 10 min screen timeout
    #     A real black wallpaper is set by the helper (Android only lets apps set wallpapers);
    #     without the helper, dimming is the fallback (it can still flash at boot).
    $wp = Invoke-Adb shell am broadcast -n org.stocklite.helper/.WallpaperReceiver --es mode black -AllowFail
    if ($wp -match 'ok:black') { Write-Ok 'Black wallpaper set' }
    else { Invoke-Adb shell cmd wallpaper set-dim-amount 1 -AllowFail | Out-Null; Write-Ok 'Wallpaper dimmed to black' }
    Invoke-Adb shell settings put system screen_off_timeout 600000 -AllowFail | Out-Null
    Write-Ok 'Screen timeout: 10 minutes'
    }
    # Auto-rotate off, locked to landscape (which rotation that is depends on the panel)
    Invoke-Adb shell settings put system user_rotation (Get-LandscapeRotation) -AllowFail | Out-Null
    Invoke-Adb shell settings put system accelerometer_rotation 0 -AllowFail | Out-Null
    # No "fixed to user rotation": with it fixed-landscape apps run in a small window. The
    # helper's rotation guard keeps the lock above in place.
    Invoke-Adb shell wm fixed-to-user-rotation default -AllowFail | Out-Null
    Write-Ok 'Screen locked to landscape (no auto-rotate)'
    # 120 Hz screens: 60 Hz while a console game runs (every picture is shown for the same time, and the battery lasts
    # longer), 120 Hz in frontBlue. frontBlue and the helper ask for it; Android only listens when its own frame-rate
    # guessing is off.
    if ((Invoke-Adb shell "dumpsys display | grep -c 'fps=1[0-9][0-9]'" -AllowFail | Select-Object -First 1) -match '^[1-9]') {
        Invoke-Adb shell settings put secure match_content_frame_rate 0 -AllowFail | Out-Null
        Write-Ok '120 Hz in frontBlue, an even 60 Hz in console games'
    }

    # From here on the installer taps through other apps' screens: the same layout on every handheld meanwhile.
    Set-TapScreen
    if (-not $update) {
    # 9a. No lock screen: boot and wake straight into liteBlue (also needed for 9b's screen automation).
    #     Only when the user has no PIN/pattern set; a secure lock is never touched.
    Write-Step 'Skipping the lock screen'
    $r = Invoke-Adb shell locksettings set-disabled true -AllowFail
    if ($r -match 'set to true') { Write-Ok 'Lock screen off (boots and wakes straight into frontBlue)' }
    else { Write-Warn2 "Lock screen left as it is (a PIN/pattern may be set): $r" }

    # 9b. Anbernic "App updates available" pop-up: switch the reminder off in its own UI.
    #     The screen must be awake and unlocked for this.
    Invoke-Adb shell input keyevent KEYCODE_WAKEUP -AllowFail | Out-Null
    Invoke-Adb shell wm dismiss-keyguard -AllowFail | Out-Null
    Start-Sleep -Seconds 1
    Write-Step 'Turning off Anbernic update reminders'
    if (Disable-UpdateReminder) { Write-Ok 'Update Reminder is off'; Invoke-Adb shell settings put global liteblue_reminder 1 -AllowFail | Out-Null }
    else { Write-Warn2 'Could not switch it off automatically. Do it by hand: Control Center > Device > System > Updates > Update Reminder.' }

    # 9c. Quiet UI: Android touch / screen-lock / dial-pad sounds off (liteBlue itself has no sounds).
    Write-Step 'Turning off UI sounds'
    foreach ($k in 'sound_effects_enabled', 'lockscreen_sounds_enabled', 'dtmf_tone') {
        Invoke-Adb shell settings put system $k 0 -AllowFail | Out-Null
    }
    Write-Ok 'Android touch, screen-lock and dial-pad sounds off'
    }
    elseif ("$(Invoke-Adb shell settings get global liteblue_reminder -AllowFail | Select-Object -First 1)".Trim() -ne '1') {
        # Before 1.1 this step could fail when the handheld was online (Anbernic's own message lay over the screen): done once more.
        Invoke-Adb shell input keyevent KEYCODE_WAKEUP -AllowFail | Out-Null
        Invoke-Adb shell wm dismiss-keyguard -AllowFail | Out-Null
        Start-Sleep -Seconds 1
        Write-Step 'Checking Anbernic''s update reminder'
        if (Disable-UpdateReminder) { Write-Ok 'Update Reminder is off'; Invoke-Adb shell settings put global liteblue_reminder 1 -AllowFail | Out-Null }
        else { Write-Info2 'Anbernic''s "App updates are available" message still pops up? Control Center > Device > System > Updates > Update Reminder.' }
    }

    # Apps compiled ahead of time (an update in place undoes it for that app, so only the installed ones): in the
    # background from here on, the steps below wait for what they see on the screen and not for a fixed time.
    $compileIds = @($toInstall | ForEach-Object { $pkgOf[$_] })
    if ($compileIds) { Start-AppCompile $compileIds }

    # 10. RetroArch settings (config/retroarch-defaults.cfg): Home = menu, no touch overlay, fewer pop-ups
    $raInstalled = (Get-InstalledPackages) -contains $RaPkg
    if ($apk.retroarch -and -not $raInstalled) { Write-Warn2 'RetroArch is not installed, so its setup and cores were skipped. Run the installer again.' }
    if ($apk.retroarch -and $raInstalled) {
        Write-Step 'Setting up RetroArch'
        $skip = @()
        if (Install-RetroArchProfiles -AddOnly:$tweak) { Write-Ok 'Controller profile added to RetroArch' }
        else {
            $skip = $RaHotkeyKeys
            Write-Warn2 'Could not add the controller profile to RetroArch, so the L3 hotkeys are left out (save / load from the menu instead).'
        }
        # A new install starts with the answers given here, not with what an older frontBlue left behind.
        if (-not $update) { Invoke-Adb shell "rm -f $RaChoices; rm -rf $RecordDir/frontblue" -AllowFail | Out-Null }
        $raSet = @{}
        if ($retroLook) { $raSet['video_shader_enable'] = 'true' }
        if (-not $skip) { $hv = Get-HotkeyValues $hotkeys; foreach ($k in $hv.Keys) { $raSet[$k] = $hv[$k] } }
        if (Set-RetroArchDefaults -Skip $skip -Set $raSet -Update:$tweak) {
            if ($repair) { Write-Ok 'RetroArch: liteBlue''s settings put back (video driver, Home, hotkeys, overlay...)' }
            Write-Ok 'Home opens the RetroArch menu (double-tap Home to quit RetroArch)'
            if (-not $skip) {
                Write-Ok "Hotkeys ($($HotkeyLayouts[$hotkeys - 1].Name)): $($HotkeyLayouts[$hotkeys - 1].Lines[0..1] -join ', ') ... (Hotkeys.txt)"
                Write-HotkeysFile $hotkeys
            }
        }
        else { Write-Warn2 'Could not apply the RetroArch settings. Open RetroArch once, quit it, and run the installer again.' }
        if ($retroLook) {
            $rl = Install-RetroLook $systems
            if ($rl.Done) { Write-Ok "Retro look on for: $($rl.Done -join ', ')" }
            if ($rl.Kept) { Write-Info2 "Your own shader presets were kept for: $($rl.Kept -join ', ')" }
            if ($rl.Failed) { Write-Warn2 "Could not set the retro look for: $($rl.Failed -join ', '). In a game: Quick Menu > Shaders > Load Preset." }
        }
        elseif (-not $update) { Write-Ok 'Pixel perfect: no shaders' }
        if (Set-RetroArchCoreDefaults -Update:$tweak) { Write-Ok 'Per-system settings (screens, buttons, sticks)' }
        else { Write-Warn2 'Could not apply the per-system RetroArch settings.' }
        if ($update) { $n = Repair-GameFiles; if ($n) { Write-Ok "Crash on waking from sleep fixed in $n of your own game settings" } }
        if ($cores) {
            Write-Step "Installing $($cores.Count) RetroArch cores"
            $n = Install-RetroArchCores $cores
            if ($n) { Write-Ok "$n RetroArch cores installed" }
            $coresOk = ($n -eq $cores.Count -and $script:CoresFromPack)
        }
    }

    if ($pspDue -and $raInstalled) {
        if (Install-PspFiles) { Write-Ok 'PSP: support files for the PPSSPP core added' }
        else { Write-Warn2 'Could not add the PSP support files. In RetroArch: Online Updater > Core System Files Downloader > PPSSPP.' }
    }

    # 10a. ARMSX2: bigger on-screen messages (taken over at its first game start)
    if ($apk.armsx2) {
        # MaliSX2 as the default driver: installed at ARMSX2's first start (10b, needs a PS2 BIOS). Without it the
        # setting names a driver that isn't there, and ARMSX2 just uses the standard one.
        if (Set-Armsx2Settings ([bool]$mali)) { Write-Ok 'ARMSX2: bigger on-screen messages' }
    }

    # 10b. Your games folder (the ROMs template): only read here. Its BIOS folder is copied (not moved) into
    # RetroArch's system folder: same names are replaced (never a save: see Copy-RomsBios), everything else there stays.
    $maliOk = $false
    if (-not $roms) { $roms = Find-RomsFolder }
    $romCounts = @{}; $np = 0
    if ($roms) {
        $where = if ($roms.OnCard) { 'SD card' } else { 'internal storage' }
        Write-Step "Your games folder: $($roms.Name) on the $where"
        if ($addFolders) {
            $made = @(Add-GamesFolders $roms $addFolders)
            if ($made.Count -eq $addFolders.Count) { Write-Ok "Folders made: $($made -join ', ') (copy your games in)" }
            else { Write-Warn2 "Could not make every folder on the card. Make them yourself in $($roms.Name): $($addFolders -join ', ')." }
        }
        $romCounts = Get-RomsFolderCounts $roms
        $zipped = Get-ZippedDsGames $roms $romCounts
        if ($zipped -gt 0) { Write-Info2 "$zipped DS game(s) are still packed (zip, 7z, rar). Unpack them on your PC: melonDS only shows unpacked games." }
        if ($apk.retroarch) {
            $nb = Copy-RomsBios $roms $romCounts
            if ($nb -gt 0) { Write-Ok "BIOS: $nb item(s) copied from $($roms.Name)/BIOS to RetroArch/system" }
            elseif ($nb -lt 0) { Write-Warn2 "Could not copy $($roms.Name)/BIOS. Copy its files to RetroArch/system on the handheld by hand." }
            else { Write-Ok "No BIOS files in $($roms.Name)/BIOS (nothing to copy)" }
            if ($script:SavesKept -gt 0) { Write-Ok "Saves already on the handheld were kept: $script:SavesKept (Dreamcast memory cards and the like)" }
        }
        if ($apk.armsx2) {
            $np = Copy-Ps2Bios $roms $romCounts
            if ($np -gt 0) { Write-Ok "PS2 BIOS: $np file(s) copied to ARMSX2 (it starts PS2 games without its setup screens)" }
            elseif ($np -lt 0) { Write-Warn2 'Could not copy the PS2 BIOS to ARMSX2. Open ARMSX2 once and pick it in its setup.' }
            if ($np -gt 0 -and $mali) {
                if (Install-Armsx2Driver $mali) { $maliOk = $true; Write-Ok "ARMSX2: MaliSX2 $($MaliSX2.Version) GPU driver installed and selected" }
                else { Write-Warn2 'Could not install the MaliSX2 driver. In ARMSX2: Settings > Renderer > GPU Driver.' }
            }
            # The buttons of a real PS2 pad (liteblue_ps2pad = 1 on the handheld once done; later updates then leave them alone).
            $ps2Done = ((Invoke-Adb shell settings get global liteblue_ps2pad -AllowFail | Select-Object -First 1) -eq '1')
            if ($np -gt 0 -and ($repair -or $armsx2Missing -or -not $ps2Done)) {
                if (Set-Armsx2Buttons) { Invoke-Adb shell settings put global liteblue_ps2pad 1 -AllowFail | Out-Null; Write-Ok 'ARMSX2: buttons like on a real PS2 pad' }
                else { Write-Warn2 'Could not set the PS2 buttons. In ARMSX2: Settings > Controls > Mapping Profiles > liteBlue.' }
            }
        }
    }

    # 10b2. melonDS (DS games): set up by tapping through its own screens (games folder, buttons, full-screen
    #       layout with L2 / R2 to swap screens, OpenGL 2x, LCD filter with the retro look). Update: only when
    #       melonDS was not there before (a melonDS you set up yourself stays as it is). Needs the helper (it
    #       starts melonDS for liteBlue) and the DS folder in the games folder.
    $melonOk = $false
    # liteblue_melon = 1 on the handheld once liteBlue has set melonDS up (an update then leaves melonDS as it is).
    # Only counts while that melonDS is still there: one that was deleted and comes back is set up again.
    $melonDone = ($installed -contains $MelonPkg) -and ((Invoke-Adb shell settings get global liteblue_melon -AllowFail | Select-Object -First 1) -eq '1')
    if ($apk.melonds -and $bound -and ((Get-InstalledPackages) -contains $MelonPkg) -and (-not $update -or $repair -or -not $melonDone)) {
        $dsFolder = $romCounts.Keys | Where-Object { $_ -ieq 'NDS' } | Select-Object -First 1
        if (-not $dsFolder) { $dsFolder = $romCounts.Keys | Where-Object { $_ -ieq 'DS' } | Select-Object -First 1 }
        if (-not $roms -or -not $dsFolder) {
            Write-Info2 'No NDS folder in your games folder: DS games run in RetroArch (melonDS DS core).'
        } else {
            Write-Step 'Setting up melonDS (DS games)'
            $mf = @(Set-MelonDS $roms $dsFolder $retroLook)
            if (-not $mf -or -not ($mf -contains 'games folder' -or $mf -contains 'open its settings')) {
                Invoke-Adb shell settings put global liteblue_melon 1 -AllowFail | Out-Null
            }
            if (-not $mf) { $melonOk = $true; Write-Ok "melonDS: games from $dsFolder, full screen, L2 / R2 swap screens, OpenGL 2x$(if ($retroLook) { ', LCD look' })" }
            elseif ($mf -contains 'games folder' -or $mf -contains 'open its settings') {
                Write-Warn2 "Could not set up melonDS ($($mf -join ', ')). DS games run in RetroArch instead."
            } else {
                $melonOk = $true
                Write-Warn2 "melonDS: could not set $($mf -join ', '). Set it in melonDS: Settings > Input / Video."
            }
        }
    } elseif ($update -and $melonDone -and (Get-InstalledPackages) -contains $MelonPkg) {
        $melonOk = $true
        # Another SD card since: melonDS has to be shown its folder again, nothing else is changed.
        $dsFolder = $romCounts.Keys | Where-Object { $_ -ieq 'NDS' -or $_ -ieq 'DS' } | Select-Object -First 1
        if ($roms -and $dsFolder -and -not (Test-MelonFolder $roms)) {
            Write-Step 'melonDS: another SD card, showing it your DS games'
            if ((Open-MelonSettings) -and (Set-MelonFolder $roms $dsFolder)) { Write-Ok "melonDS: games from $dsFolder" }
            else { Write-Warn2 "melonDS can't see this card yet. In melonDS: Settings > ROMs > Search directory > $($roms.Name)/$dsFolder." }
            Invoke-Adb shell am force-stop $MelonPkg -AllowFail | Out-Null
        }
    }

    # 10b3. Dolphin (GameCube, Wii): only the one just installed ($apk.dolphin = there was none before).
    #       frontBlue hands it each game itself, so it needs no games folder.
    if ($apk.dolphin -and ((Get-InstalledPackages) -contains $DolphinPkg)) {
        Write-Step 'Setting up Dolphin (GameCube, Wii)'
        $df = @(Set-Dolphin $dolphinMali)
        if ($df -notcontains 'settings') { Invoke-Adb shell settings put global liteblue_dolphin 1 -AllowFail | Out-Null }
        if (-not $df) { Write-Ok "Dolphin: buttons, hotkeys, $(if (Get-DeviceFile 'dolphin/GFX.ini') { 'double' } else { 'original' }) resolution, MaliSX2 $($MaliSX2.Version) GPU driver" }
        elseif ($df -contains 'settings') { Write-Warn2 'Could not set Dolphin up. GameCube and Wii games still start: set the buttons in Dolphin > Settings > GameCube Input / Wii Input.' }
        else {
            if ($df -contains 'GPU driver') { Write-Warn2 'Dolphin works, but without the faster GPU driver (Dolphin > Settings > Graphics Settings > GPU Driver).' }
            if ($df -contains 'Wii button layouts') { Write-Warn2 'Dolphin works, but every Wii game gets the same buttons (the layouts for single games could not be copied).' }
        }
    }

    elseif ($dolphinMark -eq '1' -and $installed -contains $DolphinPkg) {
        if (Repair-OurDolphin) { Write-Ok 'Dolphin: the fast-forward button from 1.0 taken out (it could get stuck)' }
    }

    # 10c. liteBlue finds the ROMs folder by itself (SD card or internal storage): just say what is in it.
    $linked = [bool]$roms; $coresOk = [bool]$coresOk
    if ($lbInstalled -and $roms) {
        $found = @($systems | ForEach-Object { $f = $_.Folder; $romCounts.Keys | Where-Object { ($_ -replace '[^A-Za-z0-9]', '') -ieq ($f -replace '[^A-Za-z0-9]', '') -and $romCounts[$_] -gt 0 } } | Select-Object -Unique)
        if ($found) { Write-WrappedList 'games found' @($found | ForEach-Object { "$($_.ToLower()) ($($romCounts[$_]))" }) }
        else { Write-Info2 "No games in $($roms.Name) yet: put them in their folders, frontBlue shows them by itself." }
    }
    # 10d. liteBlue's "what should play these games?" (X on a system) shows the cores in RetroArch: answer Android's question.
    if ($lbInstalled -and $raInstalled -and -not (Test-CoresFolder)) {
        if (Grant-CoresFolder) { Write-Ok 'frontBlue may see the cores in RetroArch (press X on a system to pick another one)' }
        else { Write-Info2 'frontBlue: press X on a system and pick "Allow access to more cores" to see your RetroArch cores (one time).' }
    }
    # 10e. Stick lights in liteBlue's blue. Fresh installs only: later they are the user's own choice.
    if (-not $update -and $lbInstalled -and $bound) {
        Write-Step 'Setting the stick lights to liteBlue'
        if (Set-DefaultLights) { Write-Ok 'Stick lights: liteBlue (change them in frontBlue: Settings > Screen and lights)' }
        else { Write-Info2 'The stick lights kept their old pattern. In frontBlue: Settings > Screen and lights > Pattern > liteBlue.' }
    }
    Reset-TapScreen
    # 11. Snappier and quieter: shorter animations, apps compiled ahead of time, no background scanning, no vibration
    Write-Step 'Making it snappier'
    if (-not $update) {
    foreach ($k in 'window_animation_scale', 'transition_animation_scale', 'animator_duration_scale') {
        Invoke-Adb shell settings put global $k 0.5 -AllowFail | Out-Null
    }
    Write-Ok 'Animations: 0.5x'
    Invoke-Adb shell settings put global wifi_scan_always_enabled 0 -AllowFail | Out-Null
    Invoke-Adb shell settings put global ble_scan_always_enabled 0 -AllowFail | Out-Null
    Write-Ok 'Background Wi-Fi / Bluetooth scanning off'
    Invoke-Adb shell settings put system haptic_feedback_enabled 0 -AllowFail | Out-Null
    Write-Ok 'Touch vibration off'
    }
    $compiled = if ($compileIds) { Wait-AppCompile $compileIds } else { 0 }
    Write-Ok "$compiled apps compiled ahead of time (faster start)"

    Restore-AppsLanguage
    # Remember what is installed now, for the next update.
    Set-LiteBlueState $retroLook ($coresOk -or ($update -and $state.Cores -eq $CorePack.Date)) ($maliOk -or ($update -and $state.Mali -eq $MaliSX2.Version)) $hotkeys
    Set-LiteBlueBusy $false; $script:Busy = $false
    Write-Banner (++$b) $Steps 'done'
    Write-Step 'Restarting the handheld - YOU CAN NOW DISCONNECT THE CABLE'
    # Nothing is left to do on the handheld, so the installer doesn't wait for it to come back: waiting
    # meant the cable had to stay in, and the restarted handheld could ask "Allow USB debugging?" again.
    Wait-PermissionsSaved
    $script:ExpectOffline = $true
    # Android's own restart (as from the power menu): it saves pending settings first. 'adb reboot' restarts
    # without that, and settings written just before (the version marker) were lost.
    Invoke-Adb shell 'svc power reboot || reboot' -AllowFail | Out-Null
    $cleaned = Remove-Downloads
    # An update from before 1.0: tell people where the new systems' games go (their ROMs folder has no such folders yet).
    $newSystems = $update -and -not $repair -and (-not $state.Version -or $state.Version -like '0.*')
    Write-Finished $false $log $cleaned $linked -newSystems $newSystems -mode $(if ($repair) { 'repair' } elseif ($update) { 'update' } else { 'install' })
}
catch {
    Write-Err $_.Exception.Message
}
finally {
    try { if ($script:UsbCheckPaused) { Restore-UsbAppCheck } } catch { }
    try { if ($script:TapScreen) { Reset-TapScreen } } catch { }
    try { Restore-AppsLanguage } catch { }
    try { if ($script:Busy) { & $script:Adb shell settings delete global liteblue_busy 2>$null | Out-Null } } catch { }
    # Our own copy of adb (tools\) keeps running in the background and would lock the folder: stop it,
    # so the user can delete the whole patch folder afterwards. A system-wide adb is left alone.
    try { if ($script:Adb -and $script:Adb.StartsWith($Root, [StringComparison]::OrdinalIgnoreCase)) { & $script:Adb kill-server 2>$null | Out-Null } } catch { }
    Stop-Log
    try { $Host.UI.RawUI.ForegroundColor = $origColor } catch { }
}
