![liteBlue: a fresh start for your Android handheld](../config/brand/banner-liteblue.webp)

# liteBlue: the full guide

Everything in detail. Just want to install it? The [quick start](../README.md#quick-start) has a picture for every step.

> **Unofficial community project.** Not affiliated with, endorsed by, or supported by Anbernic.
> Provided as-is, with **no warranty**. You use it at your own risk.
>
> Tested on our own RG406V and RG477V, but every handheld is different. Something not right?
> Run `report.bat` and open an issue with the file it makes.

## Contents

[What it does](#what-it-does) · [Supported handhelds](#supported-handhelds) · [Before you start](#before-you-start) ·
[Your games folder and BIOS](#your-games-folder) · [Install](#install) · [Update and repair](#updating-liteblue) ·
[Going back to stock](#going-back-to-stock) · [RG406V recovery image](#rg406v-stock-v130-recovery-image) · [Backing up saves](#backing-up-your-saves) ·
[Good to know](#good-to-know) · [Dolphin](#dolphin-gamecube-and-wii) · [frontBlue](#frontblue-the-launcher) · [The helper app](#about-liteblue-helper) ·
[Troubleshooting](#troubleshooting) · [Known issues](#known-issues) · [Credits](#system-pictures-and-logos)

## What it does

- **Removes the clutter:** all preinstalled emulators (old, outdated builds), Anbernic AI,
  RG Home, the RetroGame carousel, MiguPlay, Aptoide, and a handful of unused apps
  (Calculator, Calendar, Clock, Music, FM Radio, SMS, Photos, printing, screensavers…).
  The full list, with a reason for each, is in [`apps.txt`](../apps.txt).
- **Installs official versions** of the emulators, downloaded from the official pages when you run it (none of
  them is stored in this repository):
  - [RetroArch](https://www.retroarch.com/) 1.22.2 (64-bit, official libretro stable build): always this
    tested version, because the installer sets it up for you and a newer version could change things. It
    gets bumped once a new version has been tested. You can still update it yourself afterwards.
  - [ARMSX2](https://github.com/ARMSX2/ARMSX2) PS2 emulator (3.1, the version we tested)
    with bigger on-screen messages and, when a PS2 BIOS is in your games folder, the
    [MaliSX2](https://github.com/bmdhacks/malisx2) GPU driver (0.8.1, from its official release) already installed and selected,
    and the buttons where a real PS2 pad has them
  - [melonDS](https://github.com/rafaelvcaetano/melonDS-android) DS emulator (2.0.1, the version we tested),
    set up for you: see *Nintendo DS* below
  - [Dolphin](https://dolphin-emu.org/) for GameCube and Wii (2612, the version we tested), set up for you: see *Dolphin (GameCube and Wii)* below
  - [Material Files](https://github.com/zhanghai/MaterialFiles) file manager (1.7.5, the version we tested), instead of Files by
    Google: copies keep running in the background, with their progress in the notification shade.
    The installer gives it file access, so it opens straight into your files.
- **Boots straight into frontBlue**, our own light game launcher ([`launcher/`](../launcher/)), as your Home screen:
  only the systems you have games for, each with its own full-screen picture, your games with covers, backgrounds and videos, favourites,
  your Android apps and a settings page. See [frontBlue, the launcher](#frontblue-the-launcher).
- **Turns on dark mode** and sets a **black wallpaper**.
- **Screen timeout: 10 minutes** (instead of 30 seconds).
- **Snappier:** animations at 0.5x, frontBlue / RetroArch / ARMSX2 / melonDS / Material Files compiled ahead of time (faster start), background Wi-Fi/Bluetooth scanning off, touch vibration off.
- **Screen locked to landscape:** the screen is fixed in landscape, so RetroArch and other apps no longer turn
  to portrait or upside down when you tilt the handheld. If something on the handheld switches
  auto-rotate back on, the helper app (see below) puts the landscape lock straight back.
- **Hides the navigation bar**, so nothing covers your games (not even the thin white line of
  gesture navigation). Swipe up from the bottom edge of the screen and Back / Home / Recents appear
  for a few seconds. This uses the firmware's own hideable navigation bar. (The RG477V's firmware doesn't have it:
  there the bar stays, but you only see it in apps that aren't full screen, never in frontBlue or in games.)
- **Skips the lock screen**, so the handheld boots and wakes straight into frontBlue
  (only if you haven't set a PIN or pattern).
- **Switches off Anbernic's "App updates available" reminder** pop-up.
- **Side button opens / closes Anbernic's Control Center** (performance mode, fan, controls)
  instead of switching your Home screen to Anbernic's launcher. This uses our small open-source
  helper app, *liteBlue Helper* (see below).
- **Hold the side button to close all background apps:** the helper opens Recents and presses
  *Clear all* for you, then you're back in frontBlue.
- **Screen brightness with buttons, anywhere, also in a game:** hold the side button and press volume up or down.
- **Screen and lights menu** (frontBlue > Settings), made for the D-pad or left stick, no touch needed: screen brightness, and the
  stick lights with their brightness, pattern and colours, also colours you mix yourself. A fresh install sets the stick lights to
  *liteBlue*, a steady deep blue; an update leaves your lights as they are.
- **Home button in RetroArch:** a tap opens the RetroArch menu (Quick Menu while a game runs);
  a **quick double tap** closes RetroArch and takes you back to frontBlue, like *Quit* in
  RetroArch's menu. **Holding** Home also closes RetroArch.
- **Home button in ARMSX2 (PS2):** a tap opens ARMSX2's in-game menu; a **quick double tap** closes
  the game the clean way (the helper presses *Close* in that menu, so the memory card is saved) and
  takes you back to frontBlue (or to ARMSX2's own library, if you started the game there).
- **Home button in Dolphin (GameCube, Wii):** a tap opens Dolphin's menu; a **quick double tap** closes the game and brings you back.
- **Home button in melonDS (DS):** a tap opens melonDS's pause menu (save / load state, reset); a
  **quick double tap** closes the game (the helper presses *Exit* in that menu) and takes you back to frontBlue.
- **Home button in other apps** (Chrome, Settings…): a tap works as usual (Back / the app's
  menu), and a **quick double tap** takes you straight back to frontBlue. Those apps go to the
  background rather than closing, just like pressing Home on a phone.
- **RetroArch set up for your handheld:** no on-screen touch controls, left stick also works as the
  D-pad, fewer pop-up messages over games. The exact settings are in
  [`config/retroarch-defaults.cfg`](../config/retroarch-defaults.cfg); only those are changed.
- **Hotkeys: hold L3 (press the left stick in) and press a second button.** You start with the
  liteBlue layout (also written to `Hotkeys.txt` next to `install.bat`) and can switch to another one any time:

  | Layout | Hotkeys |
  |---|---|
  | **1 liteBlue** | L3 + R1 = quick save, L3 + L1 = quick load, L3 + R2 (hold) = fast-forward, L3 + D-pad right / left = next / previous save slot |
  | **2 Triggers** | L3 + R2 = quick save, L3 + L2 = quick load, L3 + R1 (hold) = fast-forward, L3 + D-pad right / left = next / previous save slot |
  | **3 Face buttons** | L3 + X = quick save, L3 + Y = quick load, L3 + R1 (hold) = fast-forward, L3 + B = screenshot, L3 + D-pad right / left = next / previous save slot |
  | **4 Minimal** | L3 + R1 = quick save, L3 + L1 = quick load, nothing else |

  In every layout: Home (tap) = RetroArch menu, Home (double tap) = close the game. To switch:
  frontBlue > Settings > **Hotkeys**. It shows your handheld with the buttons of the layout in blue; left / right shows another layout, A selects it.
- **RetroArch settings in frontBlue:** change the retro look (on / off), the fast-forward speed, and whether
  games start from the beginning or **where you left off**, right on the handheld. One row puts everything back to how it was
  installed. The choices count for games started from frontBlue. Shaders you set up yourself are not touched. PS2 and DS games run
  in their own apps, and Nintendo 64 and a few other systems can't carry on where you left off.

  SELECT stays a normal button in every game (DOS menu, Amiga keyboard, Select in console games).
  A short L3 tap still reaches the game; while L3 is held, the game gets no input. Home keeps
  working on its own because this patch adds a RetroArch controller profile for the RG406V's
  controls ([`config/retroarch-autoconfig/`](../config/retroarch-autoconfig/)), next to RetroArch's
  official profiles, so Bluetooth controllers keep working as before.
- **Save slots** (all layouts except Minimal): quick save / load use the current slot. L3 + D-pad right moves to the next slot
  (a message shows "State slot: 1"), so you can keep several saves of one game; L3 + D-pad left goes
  back. Quick Menu > Save State / Load State shows each slot with a small screenshot, and
  *Undo Load State* there takes you back if you loaded the wrong one.
- **The right screen shape for each system:** the screen is 4:3, so TV and computer systems
  fill it: Amiga and C64 (crop the empty border, then 4:3), Atari ST (Mega STE with 4 MB, no border or status bar, 4:3), DOS (4:3 picture), PlayStation (4:3, black bars above and below removed), Saturn, SNES, NES,
  PC Engine, PC Engine CD, Master System and 32X are set to 4:3. Everything else keeps the shape its core gives: Game Boy / Color / Advance, Game Gear,
  Neo Geo Pocket, WonderSwan, Lynx, PSP (exactly 2 x 2 screen pixels for each PSP pixel) and DS keep their own shape, and arcade games keep theirs
  (including vertical ones). Files: [`config/retroarch-config/`](../config/retroarch-config/).
- **DOS (DOSBox Pure): R3 opens the DOSBox Pure menu** (on-screen keyboard, gamepad mapper,
  disk swap). DOSBox Pure normally puts that menu on L3, but L3 is the hotkey button here, so for
  DOS only the menu moves to R3 and L3 sends nothing to the game. SELECT stays ESC and START Enter
  (DOSBox Pure's own defaults). Amiga already has its keyboard on SELECT.
- **Commodore 64 (VICE x64): games load at full speed.** VICE emulates the real 1541 disk drive,
  which took minutes to load a game; *Automatic Load Warp* runs only the loading part at top speed
  (a disk game starts in about 7 s). The fast VICE x64 core is used instead of the cycle-exact x64sc.
- **Nintendo DS runs in melonDS** (the standalone app, sharper than RetroArch's core: OpenGL at 2x
  resolution for 3D games). frontBlue starts your DS games in it. The installer sets it up by tapping
  through melonDS's own screens: your games folder's `NDS` folder, buttons by their names (A = A,
  B = B, X = X, Y = Y), no on-screen touch buttons, and a full-screen layout: **L2 or R2 switches
  between the top and the bottom (touch) screen**, each filling the whole display. Its update check
  is off. Saves are `.sav` files next to your games (`ROMs/NDS`). Saves made with RetroArch's DS
  core (in `RetroArch/saves`) are not moved over: copy them next to the game if you need them.
  Without an `NDS` folder (or if the setup fails), DS games run in RetroArch's melonDS DS core as before.
  Added an `NDS` folder later? Run `install.bat` again and pick **Repair**: it sets melonDS up then.
- **Buttons like on the original consoles:** each system's buttons are where they were on its own pad, as closely as the handheld allows.
  NES, SNES, Game Boy, GBA and DS: every button is what is printed on it.
  PlayStation, PS2 and PSP: X (top) = Triangle, A (right) = Circle, B (bottom) = Cross, Y (left) = Square.
  Genesis, Sega CD, 32X and Saturn: Y, B, A = A, B, C (the bottom row, left to right) and L1, X, R1 = X, Y, Z (the top row). Saturn's L / R are L2 / R2.
  Master System and Game Gear: B = 1, A = 2. PC Engine: B = II, A = I. 3DO: Y, B, A = A, B, C.
  N64: A = A, B = B, L2 or R2 = Z, X = C-Up, Y = C-Down (right stick = all C buttons).
  Dreamcast and Neo Geo Pocket: A is A and B is B (Dreamcast's X and Y too). Arcade: A, B, Y, X = buttons 1 to 4.
  RetroArch's menu: A = OK, B = back.
  Atari 2600, 5200 and 7800: A = fire, B = the second button. ColecoVision: A = left button, B = right button, the others are its number keys. Vectrex: Y, X, B, A = 1, 2, 3, 4.
  Arcade in FinalBurn Neo: hold a fire button and press **R3** = rapid fire, until you let go of the button.
  Computers (Amiga, C64, Atari): A = fire. DOS: A = Ctrl, B = Alt, X = Shift, Y = Space (some games have their own set).
  Atari ST: L1 opens the on-screen keyboard and picks a key, R1 turns it on and off.
  **All of it as pictures:** frontBlue > Settings > **Controls** shows the original pad of every system with the button that does the same on your handheld.
  (PS2: the installer picks a small button profile called *liteBlue* in ARMSX2's own settings, when a PS2 BIOS is in your games folder.
  In ARMSX2's menus A stays OK. To undo it: ARMSX2 > Settings > Controls > Button Mapping.)
- **Nintendo 64 (Mupen64Plus-Next): fills the screen and every game takes buttons.** The black
  border many N64 games draw is cropped, the ParaLLEl-RDP renderer is used (so the liteBlue shader
  works), and buttons are read early in each frame: with RetroArch's default some games
  (GoldenEye 007, Pilotwings 64) ignore every button, including Home.
- **Amiga (PUAE), Commodore 64 (VICE x64) and Nintendo DS (melonDS DS): the left stick always works.** PUAE would normally use the
  stick as a mouse, so for these it is set to *Left Analog (Forced)* (Quick Menu > Controls > Port 1 Controls > Analog to Digital Type).
  Dreamcast (Flycast) uses *Left Analog*: the stick is a real analog stick in games that read it, and the D-pad in games that don't.
- **GameCube and Wii run in Dolphin**, all set up, with buttons that fit each Wii game. See [Dolphin (GameCube and Wii)](#dolphin-gamecube-and-wii).
- **Your Android games next to the consoles:** press **X** on a game in the **Apps** tab and pick *Add to Systems*. frontBlue looks up its
  release year, artwork, cover and video on ScreenScraper (needs Wi-Fi and your sign-in, else set the year and a picture yourself). Then choose where
  it goes: **Main screen** (a tile of its own, placed by its year) or **Android Games** (one system for all of them, always the first).
  **A** starts it. To change or remove it: **X** on its tile, or **Start** in the Android Games list.
- **RetroArch cores ready to play:** 34 cores from a **tested core pack**: builds from the official
  libretro buildbot (the same source as RetroArch's own Core Downloader), unmodified, tested together on our own handhelds
  and frozen, so every new install gets the same ones (`CORES.txt` in the pack lists each core's licence and source code).
  If the pack can't be downloaded, the installer takes libretro's latest builds instead. Cores for NES, SNES, Game Boy (SameBoy), Game Boy Color, Game Boy Advance, N64, DS,
  Mega Drive / Master System / Game Gear / Sega CD, 32X, Saturn (Beetle Saturn), PlayStation, PSP,
  Dreamcast, arcade (FinalBurn Neo, MAME 2003-Plus, MAME 2003 and MAME 2010), PC Engine, Atari 2600 / 7800 / Lynx, Neo Geo
  Pocket, WonderSwan, Virtual Boy, MSX, ColecoVision, Amiga (PUAE), Commodore 64 (VICE x64), Atari ST
  (hatariB by Brad Smith, a better Hatari-based core; it has the free EmuTOS built in, your own TOS `tos.img` in `RetroArch/system` runs more games; RetroArch's own Hatari can be downloaded next to it), Atari 800 / XL / XE (Atari800), Atari 5200 (a5200), Vectrex (vecx), DOS and 3DO. Android doesn't let anything
  outside RetroArch put cores in its folder, so the installer opens RetroArch and taps through its
  own *Load Core > Install or Restore a Core* menu, one core at a time. Edit
  [`config/retroarch-cores.txt`](../config/retroarch-cores.txt) to change the list.
- **frontBlue needs no setup:** every system is already set to the cores above (for example Game Boy = SameBoy,
  NES = Mesen, PlayStation = PCSX ReARMed), PS2 to ARMSX2 and DS to melonDS.
- **Your games show up by themselves:** fill the [games folder template](#your-games-folder)
  (the `ROMs` folder in the download) and frontBlue finds it on the SD card or the internal storage. BIOS files from its `BIOS` folder are copied into RetroArch.
- **RetroArch uses the Vulkan video driver** (runs better, for example on Saturn). Cores that only
  support OpenGL switch over by themselves.
- **Pixel perfect or retro look (you choose):** after the systems, the installer asks how games
  should look. *Pixel perfect* (Enter) changes nothing. *Retro look* turns shaders on, but only for
  the systems this patch sets up: the liteBlue CRT shader for consoles, arcade and computers, and RetroArch's
  own handheld screens for the handhelds (Game Boy: `handheld/gameboy`, Game Boy Advance:
  `handheld/gameboy-advance-dot-matrix`, Game Gear and Neo Geo Pocket: `handheld/lcd-grid-v2`; in melonDS the DS gets its own
  *LCD* filter). PSP and PS2 get no shader. Game Boy Color gets
  [*Pixel Transparency*](https://github.com/mattakins/Pixel_Transparency) 3.1 (*Authentic GBC Fast*) by Matt
  Akins, which is newer than this RetroArch: the installer downloads it from his own GitHub
  page (falls back to `handheld/authentic_gbc_fast` if that fails). N64 uses liteBlue too (its renderer is set to ParaLLEl-RDP, Vulkan). Each is a RetroArch *core preset* (`RetroArch/config/<core>/<core>.slangp`);
  a preset of your own is kept. Switch the retro look on or off any time: frontBlue > Settings > RetroArch settings
  (or for the game you are in: Quick Menu > Shaders > Video Shaders). See [liteBlue shader](#liteblue-shader) below.

It **keeps** everything the system needs: Google Play, Chrome, Settings, the keyboard,
the system updater, Anbernic's Control Center (performance mode, fan, controller settings)
and the Gamepad Test app.

It **never changes** your SD card or your ROMs, BIOS files and saves. It only *reads* the `ROMs`
folder (to find your games, and to copy the BIOS files out of `ROMs/BIOS`).

Nothing from Anbernic or Google and no emulator is included in this repository: the installer downloads each
app from its official source when you run it. The white system logos in
[`config/system-logos/`](../config/system-logos/) are our own versions; the system pictures are a separate download
(see [Credits](#system-pictures-and-logos)).

## Supported handhelds

| Handheld | Tested firmware |
|---|---|
| Anbernic RG406V | **V1.30** (Android 13) |
| Anbernic RG477V | **V1.39** (Android 14) |
| Anbernic RG476H | planned. The installer already recognises it, but stops without changing anything |

Older firmware: the installer stops and asks you to update first.
Newer firmware: the installer warns you and asks before continuing.

### What is different on the RG477V

- **Sharper 3D games:** PSP and PlayStation 2 in 2x, Dreamcast in 1280x960, GameCube and Wii in 2x (the two Super Mario Galaxy
  games stay in the original resolution, so they keep full speed). Everything was tested at normal speed with some reserve left.
- **120 Hz in frontBlue, 60 Hz in console games:** those games make 60 pictures a second, and on a 120 Hz screen some of them
  come a little early or late. With 60 Hz they all come evenly. Arcade, computer and European (50 Hz) games stay at 120 Hz.
- **Anbernic's own emulators are part of the firmware there,** so they are hidden instead of deleted. A factory reset brings them back.
- **RetroArch** is the other official version (`com.retroarch`), because Anbernic's own copy can't be replaced.

## Before you start

1. **Update the handheld** (RG406V: V1.30, RG477V: V1.39) with the built-in system updater.
2. **Back up** anything you care about on the internal storage (saves, BIOS files, configs).
3. **Factory reset (strongly recommended):** Settings → System → Reset options → Erase all data.
   The installer works without a reset, but a clean device gives the cleanest result.
4. **Turn on USB debugging:** Settings → About device → tap *Build number* 7 times →
   Settings → System → Developer options → **USB debugging** ON.
5. **Wi-Fi on or off, either is fine.** The installer downloads everything on your computer, so the
   handheld doesn't need a connection. (Connect it afterwards for box art and videos.)
6. **Optional: prepare your games** with the games folder template (see below), and put the card
   in the handheld.
7. Connect the handheld to your computer with a **data-capable** USB-C cable.

## Your games folder

On the [**Releases**](https://github.com/eightiesjapan/liteBlue/releases/latest) page, download **`liteBlue.zip`** and unzip it on your PC.
Inside are `READ ME FIRST.txt` and two folders: **`Install`** (the installer) and **`ROMs`**, your games folder,
with a folder for every system the installer sets up, plus `BIOS`:

```
ROMs/
  NES  SNES  N64  GameCube  Wii  MasterSystem  MegaDrive  MegaCD  32X  Saturn  Dreamcast  PS1  PS2
  PCEngine  PCEngineCD  3DO  ColecoVision  Vectrex  Atari2600  Atari5200  Atari7800
  GB  GBC  GBA  NDS  PSP  GameGear  NGPC
  FBNeo  Model2  MAME
  Amiga  DOS  C64  AtariST  Atari800
  BIOS
```

1. Copy the whole `ROMs` folder to the top of your **SD card** (or of the handheld's internal storage).
2. Put your games in the matching folders, and your BIOS files in `BIOS`. Each folder has a short
   `.what goes here.txt` note with the file types it takes (and which BIOS, if any, the system needs).
   Arcade: FinalBurn Neo romsets in `FBNeo`, MAME romsets in `MAME` (they aren't the same). MAME 2003-Plus sets fit best; 0.78 (MAME 2003)
   and 0.139 (MAME 2010) sets work too: press X on MAME and pick *Check my MAME games*, and each game gets the right one.
   Games with a hard disk (`.chd`, e.g. Killer Instinct 2): the `.chd` goes in a folder named after the game,
   next to its zip: `FBNeo/kinst2.zip` + `FBNeo/kinst2/kinst2.chd`.
   Sega Model 2 (Virtua Cop, Sega Rally ...): FinalBurn Neo romsets in `Model2`. frontBlue starts them in
   FinalBurn Neo. Some, like Daytona USA, also need
   the I/O board set `model1io.zip` in `BIOS/fbneo/` (see the BIOS table below). Not every Model 2 game runs yet.
3. Run the installer. It copies everything in `BIOS` into `RetroArch/system` (files with the same name
   are replaced, the rest stays; saves already on the handheld, like Dreamcast memory cards, are never replaced). frontBlue finds the `ROMs` folder by itself.
   **PS2:** put a PlayStation 2 BIOS (e.g. `scph39001.bin`; any file name works) in `BIOS` too. The installer copies it into
   ARMSX2 too, so ARMSX2 starts your PS2 games from frontBlue without its own setup screens.

> **For the best experience, use our `ROMs` folder just as it is and don't rename the folders in it.** liteBlue is made for exactly
> this layout. `ROMs`, `BIOS` and `NDS` in particular must keep their names.

> [!TIP]
> **Unzip your Nintendo DS games** before you put them in `NDS`, so they end in `.nds`. melonDS can crash when it finds
> many zipped games, and then the installer can't set it up. Already happened? Unzip them, run `install.bat` again and pick **Repair**.

Empty folders are fine: frontBlue only shows the systems you have games for. Added games for another system later? Put them in its
folder and the card back in the handheld: the system appears by itself. Take all its games out and it is gone again.

### BIOS files: put them in before you install

**Some systems need a BIOS file to start.** BIOS files are never included (you need your own). Put them loose in
`ROMs/BIOS`, with exactly these names:

| System | BIOS file(s) in `ROMs/BIOS` | Needed? |
|---|---|---|
| PC Engine CD | `syscard3.pce` | **Required** |
| Mega CD | `bios_CD_E.bin` (Europe), `bios_CD_U.bin` (US), `bios_CD_J.bin` (Japan) | **Required** (for the region of your games) |
| Saturn | `sega_101.bin` (Japan) and/or `mpr-17933.bin` (US/Europe) | **Required** |
| 3DO | `panafz1.bin` | **Required** |
| ColecoVision | `colecovision.rom` | **Required** |
| PS2 | any PlayStation 2 BIOS (e.g. `scph39001.bin`, any file name) | **Required** |
| Atari 5200 | `5200.rom` | Optional (a free one is built in) |
| Dreamcast | `dc/dc_boot.bin` (in a `dc` folder inside `BIOS`) | Strongly recommended |
| Neo Geo (FinalBurn Neo) | `fbneo/neogeo.zip` (in an `fbneo` folder inside `BIOS`; also works in the `FBNeo` folder) | Required for Neo Geo games |
| Sega Model 2 (FinalBurn Neo) | `fbneo/model1io.zip` (in an `fbneo` folder inside `BIOS`; also works in the `Model2` folder) | Required for some games (e.g. Daytona USA) |
| Sega Model 2 (FinalBurn Neo) | `fbneo/model1io2.zip` (same place) | Required for some games (e.g. Virtua Cop) |
| PS1 | `scph5501.bin` | Recommended (works without, some games don't) |
| Amiga | `kick34005.A500` | Optional (some games need it) |
| Atari ST | `tos.img` | Optional (a free TOS is built in) |

**Something missing? frontBlue tells you.** Start a game whose BIOS isn't there and a window names the file it needs, instead of
a black screen. Systems that can't start any game yet say "BIOS missing" under their name. Put the file in `ROMs/BIOS` and start the game
again: frontBlue copies it to RetroArch by itself (MAME games want it next to the game). This works for games played by RetroArch;
emulator apps like DuckStation ask for their own BIOS.
PS2 is the exception: added its BIOS after installing? Run the installer again and pick **Repair**, it copies it into ARMSX2.

## Install

You need a **Windows PC** (Windows 10 or 11). In the unzipped **`liteBlue`** folder
(see above), open **`Install`** and double-click **`install.bat`**.

**`liteBlue.zip`** is the only download you need. frontBlue, the helper app, the core pack and the system pictures are fetched and installed by the
installer itself: you never have to download or install them by hand. (They sit in a release of their own called *Installer files*.)

The installer:

1. Downloads ADB (Google's official Platform Tools, ~7 MB) into the `tools` folder, if it isn't there yet.
2. Checks which handheld is connected, and its firmware.
3. Shows what will be removed (full list in `apps.txt`), installed and set up, and waits for **Enter**
   (`n` = quit, nothing changed).
4. Asks one question: pixel perfect or retro look (**Enter** = pixel perfect).
5. **Downloads everything first, on your computer.** It takes the system pictures that fit your
   handheld's screen. If RetroArch or frontBlue can't be
   downloaded, it stops before changing anything on the handheld (if only ARMSX2 fails,
   it's skipped with a warning).
6. Removes, installs and configures. Near the end the handheld's screen moves by itself for
   a few minutes while it sets up Anbernic's update reminder, RetroArch and its cores, ARMSX2 and melonDS.
   Don't touch it.
7. **Makes frontBlue the Home screen** (with its system pictures).
8. **Restarts the handheld by itself** when everything is done. It starts straight into
   frontBlue. The final screen appears as soon as the restart begins, and you can unplug the
   cable then. (If the handheld asks "Allow USB debugging?" again, tap Cancel.)

Each part of the install gets its own clean screen with a banner, so you always see which step
you're on and only one question at a time.

Didn't use the `ROMs` folder? Copy it to the top of your SD card later, frontBlue finds it.
For box art, backgrounds and videos, sign in to a free [ScreenScraper](https://www.screenscraper.fr/) account:
open Settings > Artwork in frontBlue. This account has nothing to do with your Wi-Fi: connect the Wi-Fi first, in Android's own Settings (frontBlue > Apps > Settings).

A log of every run is saved in the `logs` folder.

**Disk space:** when the install has finished, the installer deletes its `downloads` folder (about
550 MB of apps and cores). Once you're done you can delete the whole patch folder; everything it set up lives on the
handheld.

**After installing, you can turn USB debugging off again** (Settings → System → Developer
options → USB debugging). Everything the patch changed stays as it is, and the side-button
helper keeps working. Leaving it off is slightly safer: a computer you plug into can't
control the handheld. You only need it on again to re-run the installer after a firmware update.

### Linux

The same installer runs on 64-bit Intel / AMD Linux, with PowerShell 7 instead of the Windows one.
Linux support comes from the community ([eltictacdicta](https://github.com/eltictacdicta), thank you!). We only test on Windows ourselves.

1. Install **PowerShell 7** ([Microsoft's instructions](https://learn.microsoft.com/powershell/scripting/install/installing-powershell-on-linux)).
   `pwsh --version` should answer.
2. Open a terminal in the `Install` folder and run `./install.sh` (or `bash install.sh`).
3. Tap **Allow** on the handheld and answer the questions, as on Windows.

- **"No authorized device found"**, or `no permissions` in `tools/platform-tools/adb devices`: your user may not
  open the USB device. On Debian / Ubuntu: `sudo apt install android-sdk-platform-tools-common`, then plug the cable in again.
- **Update, repair:** run `./install.sh` again, wherever this guide says `install.bat`.
- **Problem report:** `./report.sh` instead of `report.bat`.

## Updating liteBlue

Download the newer liteBlue, plug the handheld in and run `install.bat` again, the same way as the first time.
The installer sees that liteBlue is already there and **updates** it instead of installing from scratch:

- apps are updated in place (only those with a newer tested version, only those are downloaded), so their data and settings stay. An app you
  updated yourself to a newer version stays as it is;
- new liteBlue settings are added, but nothing you changed yourself is set back;
- your games, saves, save states, BIOS files and game art are never touched, and neither are system pictures you chose yourself;
- it looks at what is really on your handheld, so it doesn't matter which version you come from. No Dolphin yet? It asks. No folders for
  newer systems (GameCube, Wii)? It offers to make them, empty. Your own Dolphin, and another launcher you chose as Home screen, stay as they are;
- an install or update that was cut off (cable, battery) is finished by the next run;
- an earlier liteBlue that used NeoStation switches to our own launcher. NeoStation stays installed with its
  data; don't need it? Uninstall it in Settings > Apps.

It also looks on GitHub for a newer liteBlue. **Update** is only offered when the installer is newer than what's on your handheld. Already
on the latest version? It says so, and Repair and Fix Redream are still there.

When a new liteBlue is out, frontBlue says so in its Settings (it looks on GitHub about once a day and sends nothing about you).
You always update from the PC, so frontBlue, the helper, the cores and the settings stay a tested set.

After a factory reset the handheld is stock again, and the installer does a normal fresh install.

### Repair

Messed up RetroArch's settings, or the handheld stopped starting in frontBlue? Run `install.bat` again and pick
**Repair**. It:

- puts liteBlue's RetroArch settings back (video driver, Home button, hotkeys, controller profile, per-system
  screens and buttons), even where you changed them; your other RetroArch settings stay;
- reinstalls any liteBlue app or RetroArch core that is missing;
- sets melonDS up our way again (games folder, graphics, screen layout, buttons) and puts the PS2 button layout back;
- puts frontBlue's system pictures back (not over your own ones) and makes frontBlue the Home screen again and turns the side button helper back on.

It never touches your games, saves, save states, BIOS files or game art. ARMSX2's own settings
can't be reset without wiping its memory cards, so Repair leaves them as they are (reinstalls ARMSX2 only if
it is missing).

### Redream: L2 / R2 don't work?

The RG406V tells apps that its triggers are analogue, but they are plain buttons. Redream (a Dreamcast app you can buy in the
Play Store) waits for the analogue ones, so L2 and R2 do nothing there. The fix takes a few seconds:

1. Install Redream and open it once.
2. Save your game, plug the handheld in, run `install.bat` again and pick **Fix Redream**.

It only sets Redream's two triggers to the L2 and R2 buttons and changes nothing else. Reinstalled Redream? Run it once more.

## Going back to stock

To undo everything, **factory reset** the handheld: Settings → System → Reset options →
**Erase all data**. All of the patch's changes live in the handheld's user data, so a reset brings
back the stock firmware exactly as it was, including the preinstalled emulators, the stock
launcher and all settings.

A factory reset erases everything on the internal storage, so **back up first** (see below).
Your SD card is not touched.

## RG406V: stock V1.30 recovery image

Coming from **GammaOS** or another custom firmware on the RG406V, or the handheld won't start any more? There is a
separate **RG406V Stock V1.30 recovery package**: [download it here (Google Drive, 3.8 GB)](https://drive.google.com/file/d/1Yg5qWXHVo9lKsrIMEvy-lV7GL4exxRxC/view?usp=sharing).
Google says it can't scan a file this big for viruses: that is normal, choose "Download anyway".

SHA-256 of `RG406V_Stock_V1.30.zip`, to check your download:
`9789BCE1907AB016BEF6ED645BDB4E03FD6439D19F60C60C2BCB045705025E56`

- It is the official Anbernic V1.30 firmware as one flashable image, built from Anbernic's own
  1.24 → 1.30 updates: every system part is bit-for-bit what Anbernic's updater installs.
- It contains no personal data from any handheld: yours keeps its own calibration, serial number
  and factory records.
- Inside: the Unisoc USB drivers, the flash tool (settings already correct), the image with its
  SHA-256 checksum, and `lock_bootloader.bat` to lock an unlocked bootloader again (e.g. after
  GammaOS). A step-by-step guide (`README.txt`) is included.
- Flashing **erases the internal storage**: back up first. After flashing, official Anbernic updates
  work normally, and you can run this patch on top.

Like this patch, it is unofficial and comes with no warranty. Flashing firmware always carries some
risk; follow the guide exactly.

## Backing up your saves

Before a factory reset (or before installing), copy your data to your PC:

1. Connect the handheld by USB, pull down the notification shade, tap the USB notification and
   choose **File transfer**.
2. On the PC, open the handheld's **Internal shared storage** and copy:
   - **`RetroArch`**: saves (`saves`), save states (`states`), BIOS files (`system`), configs, playlists.
   - **`Android/data`**: other emulators keep their memory cards and saves here, in a folder named
     after each app.
   - Anything else you keep there yourself (`Download`, `Pictures`, ROMs stored internally…).
3. Afterwards, copy them back to the same place.

## Good to know

- **Keeping your RetroArch changes:** a double tap of Home closes RetroArch *quickly*, without
  saving changed settings (game saves are fine, see below). To keep a change:
  - **For every game:** Main Menu > Configuration File > **Save Current Configuration**, or quit with
    Main Menu > **Quit RetroArch**, which saves the settings.
  - **For one system only** (for example shaders on for Amiga): Quick Menu > Overrides >
    **Save Core Overrides**.
  - **Core options** (the options under Quick Menu > Core Options, like Amiga's *Crop*):
    Quick Menu > Core Options > Manage Core Options > **Save Game Options** (this game) or
    **Save Content Directory Options** (this folder). For every game of that system, quit with
    *Quit RetroArch* after changing it.
- **RetroArch's Input settings are hidden on purpose,** so L3 (Hotkey Enable) and the Home menu
  button can't be broken by accident. Changing buttons for one game or system still works in
  Quick Menu > Controls. To switch hotkey layouts: frontBlue > Settings > **Hotkeys**.

- **Anbernic app updates:** don't use *Check RG Home* in Control Center → Device → System →
  Updates. It would reinstall the launcher this patch removed. Updates for Anbernic's
  *Settings* and *Keymap* apps are fine.
- **System (firmware) updates:** fine to install. Run the installer again and pick **Repair** afterwards (with
  USB debugging on), since an update can bring preinstalled apps back.
- **Installing and removing Android apps:** apps you install (Play Store, sideloaded ports) appear in
  frontBlue's **Apps** tab by themselves. Press **X** on an app (or hold your finger on it) for *Add to Systems*, *App info* and *Uninstall*.
- **Side button:** press it to open Control Center, press again to close it. Inside the
  Device page, the first press steps back to the panel and the second closes it. Hold it for a second to close all background
  apps; hold it and press volume up / down for the screen brightness.
- **Stock launcher:** it stays installed in the background, because Android's Recents screen
  needs it, but frontBlue is your Home screen. If the helper app can't be installed, the installer
  disables the stock launcher instead, so the side button can't switch Home away from frontBlue.

## Dolphin (GameCube and Wii)

GameCube and Wii games run in the official [Dolphin](https://dolphin-emu.org/) (version 2612). Put them in `ROMs/GameCube` and `ROMs/Wii`
(folders called *Gamecube*, *Nintendo Wii* and so on work too). No BIOS file is needed. Light games run well, heavy ones can be slow.

| | What the installer does |
|---|---|
| **New install** (freshly reset handheld) | Installs Dolphin, all set up. The old Dolphin that came with the handheld is replaced. |
| **Update, no Dolphin there** | Asks. **Enter** = installed, all set up (recommended). `n` = skipped; pick **Repair** later if you change your mind. |
| **Update, Dolphin is there** | Leaves it as it is, with your settings and saves. frontBlue starts your games in it. (Only if liteBlue 1.0 set it up: its fast-forward button is taken out, because it could get stuck.) |

**You have Dolphin but want liteBlue's setup?** Uninstall Dolphin first, then run the installer (Update, or Repair if you are up to date).
**Uninstalling Dolphin deletes its memory cards, Wii saves and save states**, so first copy these folders to your PC:
`Android/data/org.dolphinemu.dolphinemu/files/` **GC**, **Wii** and **StateSaves**. Afterwards copy them back to the same place.

**What the setup does:**

- The [MaliSX2](https://github.com/bmdhacks/malisx2) graphics driver, the original resolution (RG477V: 2x), no on-screen buttons.
- **Hotkeys:** L3 + R1 = save, L3 + L1 = load. There is no fast-forward button: GameCube and Wii games need the whole chip, and Dolphin takes long to get back to normal speed. Home: tap = Dolphin's menu, double tap = back to frontBlue.
- **Wii games get their buttons by themselves**, from the game's own disc number (the file name doesn't matter):

  | Layout | Games |
  |---|---|
  | Remote + Nunchuk | every game not listed below |
  | Remote held sideways | New Super Mario Bros. Wii, Donkey Kong Country Returns, Kirby, Super Paper Mario... |
  | GameCube pad | Mario Kart Wii, Super Smash Bros. Brawl |
  | Classic Controller | Xenoblade Chronicles, Monster Hunter Tri, The Last Story, GoldenEye 007, Resident Evil 4... |
  | Super Mario Galaxy | Super Mario Galaxy 1 and 2 |
  | Shooters | Call of Duty, Red Steel 1 and 2, The Conduit, Medal of Honor... |
  | Metroid Prime | Metroid Prime 3, the Trilogy and the New Play Control games |

  All of them are drawn in frontBlue > Settings > **Controls**, on the pages after *Wii*. The pointer is the right stick, or **drag it with your
  finger** anywhere on the screen. Another layout for one game: in Dolphin, hold the game > *Edit Game Settings* > *Wii Input*.
- **Smooth sound in Super Mario Galaxy 1 and 2:** Dolphin's *VBI Skip* is on for these two. If another heavy game crackles, you can try it for
  that game too (hold the game > *Edit Game Settings* > *Graphics Settings* > *Hacks*), but some games freeze with it (Xenoblade Chronicles does).

Prefer another build of Dolphin? Install it, press **X** on GameCube or Wii in frontBlue and pick it.

## frontBlue, the launcher

![frontBlue: the game launcher inside liteBlue](../config/brand/banner-frontblue.webp)

frontBlue is the name of our launcher, liteBlue is the whole patch around it. Open source like the rest ([`launcher/`](../launcher/)). Five tabs: **Systems**, **Recent** (the last 20 games you played, newest first), **Faves**, **Apps**, **Settings**.

| Button | What it does |
|---|---|
| D-pad / left stick, L2 / R2 | previous / next system or game |
| L1 / R1 | switch tabs (bottom right: the tab you are on, the others as dots); in a game list: jump to the next letter |
| A / B | open or play / back |
| Up / Down in a game list | cover or video |
| X | details of the game; on an app: App info / Uninstall |
| Y | add to / remove from Faves |
| Select | straight to Settings; on Settings press it again for the systems |
| Start on a game | change its art, name and texts; in Recent also: remove it from that list (the game and its saves stay) |

**Themes:** Settings > Themes has eleven: **Tiles** (one wide picture, the others as tall cards beside it; frontBlue starts with this one),
**Blades** (slanted pictures side by side on deep blue, the chosen one opens in the middle),
**Portal** (a gate of light shows the system; open it and its games circle the gate),
**Emotion** (soft light in the dark; every game you start grows a tower, higher the more you play it; it has its own clock and battery and no options),
**Bubbles** (six glass bubbles a page that drift together in 3D; swipe up or down, or L2 / R2, for the next page, tap a bubble to open it, hold and move a finger to tilt one),
**Time machine** (fly through the years, from the newest system to the oldest; at the end, one more press races you back to the start),
**3D Boxes** (real cases standing on dark glass; hold Up / Down or drag a finger to turn the one in front), **Panorama** (full-screen pictures),
**Orbit** (all systems on a turning ring), **Rail** (a row of cards with a big one in the middle) and **Hardware** (the names on the left,
a photo of the real machine on the right).
Each theme but Emotion has its own options: six designs for the clock and the screen name, and the animation (full, fade, or none).
All but Portal, Emotion, Time machine, Panorama and Blades also have backgrounds (among them the moving **Liquid light**, **Aurora** and **Blue ribbon**, and a **Glass floor**),
the system name as text or white logo, and arrows on or off. Moving backgrounds and bubbles keep going while frontBlue
is on screen and stop when the screen goes off or a game starts (saves battery). In Tiles, a small pile of cards under
the last cover means the system has more games than the row shows. In a theme's options and game list, a live sample
shows every choice before you take it: Left / Right moves it, X opens its game list.

**Order of the systems:** newest first. At the bottom of a theme's look options you can change it to oldest first, A to Z, or
most games first. It is the same in every theme.

**Sega names:** frontBlue starts with the names and logos from the USA: Genesis, Sega CD and Genesis 32X. Prefer Mega Drive,
Mega CD and Mega Drive 32X? It is the last choice in the same list. Your games folders keep their names (`MegaDrive`,
`MegaCD`, `32X`).

**Screen and lights:** Settings > Screen and lights. Up / Down picks a row, Left / Right changes it. The screen changes at once; for the
stick lights choose on or off, brightness (Low, Mid, High), one of the patterns (*liteBlue*, our steady blue, is what a fresh install sets; Cycle is Anbernic's own default), the colours for Steady, Breathe
and Chase (A on a colour = mix your own) and the speed for Cycle, Breathe and Rainbow, then press A on *Set the lights*. That takes about 5 seconds, because only Anbernic's own app can
drive the lights: the helper sets them there for you. Patterns of your own are not possible.
*liteBlue* always stays blue: it switches off Anbernic's *Status Sync*, which shows charging and low battery in the stick lights. Pick another
pattern and it comes back on. You can also switch it yourself: Control Center > Device > Control > Stick LED > Status Sync.

**Game list:** All themes but Panorama let you choose how the games look: Settings > Themes > game list. Each style has a live sample of
your own games: Wheel, Spotlight (image or video), Shelf, Cover row, Ring, Grid, Title list (all names from A to Z, with image,
video, or image and text), Bubbles (ten small bubbles a page; L2 / R2 turn the pages), 3D boxes (X turns the case round to read its back; no video), Tiles, Open blade (slanted pictures side by side, the chosen one opens),
Big cut (one big slanted picture, all names beside it), Steps (slanted steps, the chosen one opens), Gate (covers circle a gate of light), Time flight (from the newest game to the oldest; L1 / R1 jump to another year) and Panorama. Wheel and the two "video" styles play the video by themselves. In Tiles, Open blade, Shelf, Ring, Gate, Time flight and
Cover row press Up or Down for it, in Big cut, Steps and Title list with image and text Left or Right. Recent and Faves use the same style.
- **Another core or app for a system:** press X on a system (or hold a finger on it). The list shows the RetroArch cores you
  have, the emulator apps you have installed (PPSSPP, DuckStation, Joey64, Flycast, Redream, NetherSX2, ...) and frontBlue's own choice. It is
  read again every time you open it, so whatever you add or remove shows by itself. If the core or app you picked is
  removed, frontBlue's choice plays the games again. Each core and app has its own saves, save states, buttons and look;
  RetroArch's hotkeys only work in RetroArch. Most apps must be opened once first, to choose the system's ROMs folder in them.
  If the list doesn't show your cores, pick "Allow access to more cores" once and allow it.
- **Arcade games by their real names:** `dino.zip` shows as Cadillacs and Dinosaurs, from the public game lists of the arcade cores.
  Your files keep their names. Files that only help other games (`neogeo.zip`, `pgm.zip`, `coh3002c.zip`, ...) stay in the
  folder but are not shown as games.
- **Check my arcade games:** every arcade core expects its own version of a game's files. Press X on Arcade, MAME or Sega
  Model 2 and pick the check: frontBlue looks inside that folder's zips, compares them with the public game lists of the cores, and
  gives each game the core that fits. MAME games only get MAME cores: MAME 2003-Plus, MAME 2003 or MAME 2010. The lists are built in,
  so it works without Wi-Fi. It also tells you which games miss files, a BIOS or a CHD, or need a core you haven't downloaded;
  press A on such a game to choose its core yourself. Your files are never changed, and your own choice always wins. New games are
  checked by themselves after that. It can check `.zip` games, not `.7z`. A match means the files are right, not that every game
  runs at full speed.

The Panorama theme keeps its own page for Recent and Faves.

**DuckStation for PlayStation:** RetroArch plays PlayStation games from the start. DuckStation is a great alternative, but it is only on
the Play Store, so this patch can't install it. To use it: install it, go through its setup (it needs a PlayStation BIOS
and your `ROMs/PS1` folder), then press X on PlayStation in frontBlue and pick DuckStation.

**Joey64 for Nintendo 64:** RetroArch plays Nintendo 64 games from the start. Joey64 is a new Nintendo 64 app made for handhelds. To use it,
install it from [its GitHub page](https://github.com/JoeysRetroHandhelds/Joey64/releases/latest), then press X on Nintendo 64 in
frontBlue and pick Joey64. frontBlue hands it the game, so you don't need to choose a ROMs folder in it. It has its own saves.

**Change the system pictures:** Settings > Artwork > System pictures, pick a system and choose from a strip: the
backgrounds of your own games, the artwork of any other game (**X** searches ScreenScraper by name), photos of the machine,
or **+** for your own picture from the SD card or internal storage. The online ones need Wi-Fi and a ScreenScraper account.

Then move it with the D-pad or a finger and zoom it with **L1 / R1** (or two fingers). You see it in every theme at the same time (**X** shows the
next theme big): put the important part, like a face, in the right place once, and every theme keeps it in view. To move a picture again later, choose *What you have now*.

**Changed your mind?** Press **Y** on any of these pages to put frontBlue's own picture back. On the overview, **Y** can also put back all the ones you changed. Updates and Repair never replace a picture you chose.

**Game art:** Settings > Artwork downloads covers, backgrounds, videos and descriptions from ScreenScraper with your
own free account. It goes on while you play or with the screen off. frontBlue never changes your game files. After the first download
the page offers *Get art for new games*, which only looks up games you added since.

**A game without art?** File names like `The Lost Vikings CD32` are often unknown to ScreenScraper. Settings > Artwork > **Fix missing art**
lists every game that lacks something: pick one, type a simpler title ("Lost Vikings") and its background, cover and video are
downloaded. If there are several versions of it, you choose from a list; the one with the most art is at the top. What ScreenScraper lacks for that system comes from the same game on another one. The name in your list stays the same.

**Choose other art for a game:** press Start on the game and pick its background, cover or video. frontBlue shows
everything ScreenScraper has for it, also from the same game on other systems, with a big preview (videos play).
Left / Right moves, A takes it. The last tile (+) is for your own file.

## About liteBlue Helper

A tiny app (source code in [`helper/`](../helper/)) that the installer adds so the side button can
open Anbernic's Control Center (or, held, close all background apps), and double-tapping Home can close RetroArch (or bring you back to
frontBlue from any other app). It runs as an Android
**accessibility service**, because that is the only way an app can react to these buttons.
Android lists it under Settings → Accessibility as *liteBlue side button*.

What it does, and nothing else:

- It **listens only to the side button, the Home button, and the volume buttons while you hold the side button**. Every
  other button goes straight to your games and apps, and a short Home press goes to the app as usual.
- When you press the side button, it **checks whether Control Center is on screen**, so it knows
  whether to open or close it. To know which app is in front (RetroArch, frontBlue or another
  app), it notes the name of the app whose screen opened last. It only looks at which app a window belongs to, not at its
  content. The only app menus it reads by itself are the ones named below.
- When you **hold the side button**, it opens Recents and presses its *Clear all* button (it
  scrolls the list with a swipe below the app cards so that button comes into view). It does
  nothing else on that screen.
- When you double-tap or hold Home in RetroArch, it sends RetroArch a "start" signal, which makes RetroArch
  close itself (the same thing that happens when a launcher starts a new game). In-game saves
  are written by RetroArch on its own schedule; a save made in the last few seconds before
  closing could be missed, the same as when you swipe RetroArch away in recent apps.
- When you double-tap Home in **ARMSX2**, **melonDS** or **Dolphin**, it looks for *Close* (ARMSX2's in-game menu) or *Exit* (melonDS's pause
  menu) and presses it for you, so the game closes the clean way.
- **DS games:** it passes the game you picked in frontBlue on to melonDS.
- It **keeps the screen locked in landscape.** The stock firmware sometimes switches auto-rotate
  back on, which turns the screen sideways. The helper notices and switches it off again. For this
  the installer gives it Android's *Modify system settings* permission; it only ever changes the
  two screen-rotation settings and the screen brightness (side button + volume).
- **Stick lights:** when you press *Set the lights* in frontBlue, it opens Anbernic's own light page behind a plain cover, presses its
  buttons and closes it again. Only apps signed with our key (frontBlue) can ask for this.
- **During the install only, it describes the screen to the installer.** The installer sets up
  Control Center, RetroArch, ARMSX2 and melonDS by tapping through their menus. To see what is on screen, it asks the
  helper over USB for the screen layout (the same information Android's own `uiautomator` tool
  gives, just about 10 times faster). Only a computer connected with USB debugging can ask this;
  other apps on the handheld can't. On its own the helper reads only the pages named here.
- It has **no internet access** and collects nothing.

You can switch it off in Settings → Accessibility; a factory reset removes it completely.

## Troubleshooting

- **Asking for help? Run `report.bat` first** (next to `install.bat`, handheld plugged in). It makes one
  text file, `liteBlue-report_<date>.txt`, with the last installer log and what the handheld has
  (firmware, app versions, Home app, helper, RetroArch hotkeys, how many files are in each ROMs folder,
  BIOS file names). Attach it to your post. It only reads and changes nothing. No serial numbers,
  accounts, Wi-Fi or game names are in it; your SD card ID and PC name are hidden. It's plain text,
  so you can check it first.

- **The installer can't find the handheld / says "unauthorized":** unlock the handheld's screen
  and tap **Allow** on the "Allow USB debugging?" prompt (tick *Always allow*). Use a USB-C cable
  that carries data, not a charge-only one.
- **About Google Play Protect:** RetroArch's official build is made for an older Android version, and
  Play Protect blocks it when it checks it ("Unsafe app blocked"). So while the apps install, the
  installer pauses Play Protect's check of apps installed **over the USB cable**, and switches it back on
  right after (also if the install stops early; the next run puts it back too). Play Protect stays on for
  everything else. Every app is checked against the exact file liteBlue was tested with (SHA-256) before
  anything is installed.
- **A step shows `[!]`:** the installer tells you which setting to change by hand, and where.
  Everything else is still applied. The full log is in the `logs` folder.
- **Don't touch the handheld** while its screen moves by itself near the end; a tap in the
  wrong place can make one of those steps fail.
- **The handheld doesn't start in frontBlue any more** (it shows Android's own home screen):
  run `install.bat` again and pick **Repair**. It makes frontBlue the Home screen again.
- **Something went wrong and you want stock back:** factory reset (see "Going back to stock").

## Known issues

- **Not in frontBlue: WonderSwan, Atari Lynx, Virtual Boy and MSX.** liteBlue isn't set up for these
  less popular systems, so their games don't show up in frontBlue. Their cores are installed, so you can still open the games in RetroArch itself
  (*Load Content*). Would you like one of them in frontBlue? Open an issue: if people ask for it, we add it.
- **Box art and videos need Wi-Fi:** frontBlue and your games work fine without Wi-Fi, but box art,
  backgrounds and videos come from ScreenScraper (free account needed). Connect Wi-Fi and use
  Settings > Artwork for the full look.
- **A Wii game now and then takes up to a minute to close:** that's Dolphin itself. frontBlue comes back after 3 seconds anyway, and
  Dolphin finishes in the background. If the next Wii or GameCube game doesn't start right away, wait a moment and try again.
- **Double-tap Home doesn't save RetroArch settings:** it closes RetroArch quickly, without saving.
  To keep a setting you changed, quit with *Quit RetroArch* from RetroArch's own menu (or use
  *Save Current Configuration* / *Save Core Overrides*). Your game saves are not affected.
- **ARMSX2 asks about a "GPU driver":** only when you open ARMSX2 itself while online, once per ARMSX2
  version, never when you start a game from frontBlue. On a new install tap **Not now**: the driver we tested is already
  in. If you updated from liteBlue 0.9, tap **Download and install** to get MaliSX2 0.8.1.
- **Some Sega Model 2 games need an extra file:** games like Daytona USA need `model1io.zip` in
  `ROMs/BIOS/fbneo/` (see the BIOS table). Not every Model 2 game runs yet.

## liteBlue shader

**liteBlue is a conversion of the GLSL shader *fakelottes-geom-mini* to Vulkan (slang).** It is
not a new shader: the look, the maths and the default settings are the original's. We only
converted it, because the original exists only for RetroArch's OpenGL driver and we wanted it with
Vulkan.

- Original: [`crt/shaders/fakelottes-geom-mini.glsl`](https://github.com/libretro/glsl-shaders/blob/master/crt/shaders/fakelottes-geom-mini.glsl)
  in libretro's glsl-shaders, by **Rogalian (aka cools)**: a mix of *fakelottes* by **hunterk**
  (shadow mask and curvature, taken from **Timothy Lottes'** crt-lottes) and *fake-CRT-geom*
  (smooth border and rounded corners), with the scanlines removed. No scanlines, just a fine
  phosphor-mask pattern, and very light on the GPU.
- What we changed, only what Vulkan needs: slang has no padded textures (so the size correction
  is 1), and Vulkan counts screen rows from the top, so the row number is flipped to keep the mask
  pattern exactly where the original puts it.
- Files: [`config/shaders/`](../config/shaders/). With *retro look*, the installer copies them to
  `RetroArch/shaders/liteBlue/` and sets liteBlue as the core preset of each console, arcade and
  computer core it sets up (`RetroArch/config/<core>/<core>.slangp`). If you already had your own
  preset for a core, it's kept.
- To pick it by hand: Quick Menu > Shaders > Load Preset, then go to
  `/storage/emulated/0/RetroArch/shaders/liteBlue/liteBlue.slangp`. Its settings (mask type,
  curvature, gamma, corners) are under Quick Menu > Shaders > Shader Parameters.
- It needs the Vulkan driver (set by the installer). With RetroArch's OpenGL driver, use the
  original GLSL version instead.

## System pictures and logos

- **Pictures:** artwork from [SteamGridDB](https://www.steamgriddb.com/), made by its community artists; the Nintendo DS one is from [ScreenScraper](https://www.screenscraper.fr/). We cropped the
  pictures to the screen (two got a wider edge), upscaled them and gave them a **Kodak film look**. Nothing else was
  changed. The game, the artist and the original of each one are in [`config/system-cards.txt`](../config/system-cards.txt),
  and in frontBlue under Settings > Credits (bottom left). The games, their characters and names belong to their owners. Did you make
  one of them and want it removed? Open an issue and we take it out.
- They are a separate download that the installer fetches by itself, one pack per screen size (RG406V: 1440x1080, RG476H / RG477V:
  1920x1440). The installer takes the right one.
- **Machine photos (Hardware theme):** from [Wikimedia Commons](https://commons.wikimedia.org/), most of them by Evan-Amos.
  We cut them out from their background and resized them; nothing else was changed. Photographer, file and licence of each
  are in [`config/hardware-credits.txt`](../config/hardware-credits.txt) and in frontBlue under Settings > Credits. The CC BY-SA
  ones keep that licence. They come in the same picture packs.
- **Logos:** with respect and thanks to the companies, teams and artists who created these logos and the machines behind
  them. The logos are trademarks of their owners. We only made white versions of them
  ([`config/system-logos/`](../config/system-logos/)), most of them from public domain files on
  [Wikimedia Commons](https://commons.wikimedia.org/). FinalBurn Neo logo by the FBNeo team.
  The Android robot is modified from work created and shared by Google and used according to terms described in the
  [Creative Commons 3.0 Attribution License](https://creativecommons.org/licenses/by/3.0/).
- liteBlue is a free fan project, made for fun and never for profit.

## Thanks

To the people behind [RetroArch](https://www.retroarch.com/),
[ARMSX2](https://github.com/ARMSX2/ARMSX2), [melonDS](https://github.com/rafaelvcaetano/melonDS-android),
[ScreenScraper](https://www.screenscraper.fr/), [SteamGridDB](https://www.steamgriddb.com/) and its artists, and
[NeoStation](https://github.com/misobadev/neostation-frontend), which earlier versions used and whose system lists helped us build frontBlue's.

## How it was made

This patch, the installer scripts, the launcher and the helper app were written with
[Claude Code](https://claude.com/claude-code), Anthropic's AI assistant, and tested step by step on a real
RG406V.

## License

[MIT](../LICENSE). The apps this installer downloads have their own licenses. The liteBlue shader
([`config/shaders/`](../config/shaders/)) is a conversion of someone else's work and keeps the terms
of the original fakelottes-geom-mini shader from libretro/glsl-shaders; it is not covered by our MIT license. Neither are
the system logos (trademarks of their owners) and the system pictures (their artists).
