![liteBlue: a fresh start for your Android handheld](config/brand/banner-liteblue.webp)

# liteBlue 1.1

**A free patch that sets up your Anbernic RG406V in one go.** Old apps out, emulators in, all set up, and it starts straight into **frontBlue**, our own game launcher. You keep the stock Android: no root, no custom firmware.

*Works now: **RG406V** (stock V1.30). Coming next: RG477V and RG476H.*

**New in 1.1: bugs, bugs, bugs.** No more crashes after sleep (PlayStation, PSP) or on fast-forward (Nintendo 64), and updating is smarter. Already have liteBlue 0.9 or 1.0? [Update in a minute](#update-from-09-or-10), no factory reset. [Everything new](../../releases/latest)

<p align="center"><a href="../../releases/latest"><img src="config/brand/download.webp" width="320" alt="Download liteBlue"></a></p>

<p align="center"><b><a href="https://discord.gg/UBugRZHNBJ">Join us on Discord</a></b><br>Help, news and photos of your liteBlue</p>

## Quick start

> [!IMPORTANT]
> **Before you run the liteBlue installer, get your SD card ready:**
> 1. Copy the `ROMs` folder (it comes with the download) onto your SD card.
> 2. Fill it with your own games and BIOS files.
> 3. Put the card in your handheld. Now you can run the installer.

<table>
<tr>
<td width="50%" valign="top"><img src="docs/img/step1.webp" alt="The liteBlue folder: ROMs, Install, READ ME FIRST"><br><b>1. Download liteBlue</b><br><a href="../../releases/latest">Get <code>liteBlue.zip</code></a> and unzip it on your PC.</td>
<td width="50%" valign="top"><img src="docs/img/step2.webp" alt="The ROMs folder at the top of the SD card"><br><b>2. Copy <code>ROMs</code> to your SD card</b><br>The whole folder, exactly as it is, at the top of the card.</td>
</tr>
<tr>
<td valign="top"><img src="docs/img/step3.webp" alt="Inside ROMs: a folder for every system, and BIOS"><br><b>3. Fill it with your games and BIOS files</b><br>Add everything you have now. Empty folders are fine. <b>Unzip your DS games.</b> <a href="#bios-files">Which BIOS files?</a></td>
<td valign="top"><img src="docs/img/step4-usb.webp" alt="USB debugging switched on in Developer options"><br><b>4. Get the handheld ready</b><br>Put the card in, back up your saves, <a href="#get-the-handheld-ready">factory reset and turn on USB debugging</a>.</td>
</tr>
<tr>
<td valign="top"><img src="docs/img/step5-allow.webp" alt="The installer on the PC, the handheld asks to allow USB debugging"><br><b>5. Run the installer on your PC</b><br>Plug the handheld in, open <code>Install</code>, double-click <code>install.bat</code>, and tap <b>Allow</b> on the handheld.</td>
<td valign="top"><img src="docs/img/step6-setup.webp" alt="The installer sets everything up by itself"><br><b>6. Let it work, about 5 minutes</b><br>Follow the screen on the PC and don't touch the handheld. It restarts into frontBlue, ready to play.</td>
</tr>
</table>

**You need:** a Windows 10 or 11 PC ([Linux](docs/GUIDE.md#linux): early community version, not tested by me yet) **with internet** (it downloads RetroArch, ARMSX2, melonDS, Dolphin and the rest, and puts them on the handheld), a USB-C **data** cable, and your own games and BIOS files.

### Get the handheld ready

1. **Update** to V1.30 with the built-in system updater.
2. **Back up your saves.** The next step erases the internal storage, not the SD card.
3. **Factory reset:** Settings > System > Reset options > Erase all data.
4. **USB debugging:** Settings > About device > tap *Build number* 7 times. Then Settings > System > Developer options > **USB debugging** on.

### BIOS files

Put them in `ROMs/BIOS` **before** you install, with exactly these names. They are never included.

| System | File |
|---|---|
| PS2 | any PS2 BIOS, any name |
| Saturn | `sega_101.bin` (Japan), `mpr-17933.bin` (US / Europe) |
| Sega CD / Mega CD | `bios_CD_U.bin` (US), `bios_CD_E.bin` (Europe), `bios_CD_J.bin` (Japan) |
| PC Engine CD | `syscard3.pce` |
| 3DO | `panafz1.bin` |
| ColecoVision | `colecovision.rom` |
| Neo Geo | `fbneo/neogeo.zip` |
| Better with one: PS1, Dreamcast | `scph5501.bin`, `dc/dc_boot.bin` |

Something missing? frontBlue names the file when you start the game. [All BIOS files](docs/GUIDE.md#bios-files-put-them-in-before-you-install)

## What you get

<img align="right" width="420" src="docs/img/photo.webp" alt="The RG406V with frontBlue">

- **frontBlue**, a fast game launcher with your covers, backgrounds and videos.
- **RetroArch** with 34 cores, **ARMSX2** for PS2, **melonDS** for DS and **Dolphin** for GameCube and Wii, all set up.
- **Buttons** placed like on the original pads, and hotkeys for saving, loading and fast-forward.
- **Your Android games too:** Google Play games and ports next to the consoles, with covers found by themselves.
- **Pixel perfect or retro look**, you choose.
- **A clean system:** old emulators and extra apps gone, no lock screen, no bar over your games. Google Play stays.

<br clear="right">

## Pick your look

Eleven themes, all in Settings > Themes. frontBlue only shows the systems you have games for.

<table>
<tr>
<td width="33%" align="center"><img src="docs/img/theme-tiles.webp" alt="Tiles theme"><br><b>Tiles</b></td>
<td width="33%" align="center"><img src="docs/img/theme-blades.webp" alt="Blades theme"><br><b>Blades</b></td>
<td width="33%" align="center"><img src="docs/img/theme-portal.webp" alt="Portal theme"><br><b>Portal</b></td>
</tr>
<tr>
<td width="33%" align="center"><img src="docs/img/theme-bubbles.webp" alt="Bubbles theme"><br><b>Bubbles</b></td>
<td width="33%" align="center"><img src="docs/img/theme-emotion-2.webp" alt="Emotion theme"><br><b>Emotion</b></td>
<td width="33%" align="center"><img src="docs/img/theme-boxes.webp" alt="3D Boxes theme"><br><b>3D Boxes</b></td>
</tr>
</table>

## Choose what plays your games

Every system is ready to play. Want something else? **Press X on a system.**

| 1. **X** on a system, then go to another core | 2. Press **A**. Now it's *In use* |
|---|---|
| ![Game Boy Color: Gambatte is in use, SameBoy is chosen](docs/img/core-choose.webp) | ![SameBoy is in use now](docs/img/core-inuse.webp) |

Every game of that system now starts with it. To go back, pick the one that says *frontBlue's choice*. With a finger: hold it on the system.

<img align="right" width="420" src="docs/img/cores.webp" alt="Press X on Dreamcast: Flycast core in use, Flycast and Redream apps not installed">

**Apps work too.** For example **Dreamcast**: the Flycast and Redream apps are grey until you install them. Install one, open it once to give it your games folder, press X again, and you can pick it.

**More cores?** In RetroArch: Main Menu > *Online Updater* > *Core Downloader*. The list is read fresh every time, so a new core or app shows up by itself. Remove it, and frontBlue goes back to its own choice.

<br clear="right">

## Your Android games on the main screen

Downloaded a game from Google Play? It can stand next to your consoles, with its own artwork.

| 1. Go to **Apps** and choose your game | 2. Press **X**, then *Add to Systems* |
|---|---|
| ![The Apps tab with a downloaded game chosen](docs/img/android-apps.webp) | ![The menu with Add to Systems](docs/img/android-menu.webp) |

Now there are **two ways**. Left / right on the third row switches between them, *Add* finishes it.

| **Main screen:** the game gets its own picture | On the main screen, next to your consoles |
|---|---|
| ![Add to Systems with Main screen](docs/img/android-own.webp) | ![The game as a tile of its own next to Wii and Nintendo DS](docs/img/android-tile.webp) |
| **Android Games:** one place for all of them | **In the Android Games list** |
| ![Add to Systems with Android Games](docs/img/android-group.webp) | ![A game in the Android Games list with artwork and details](docs/img/android-list.webp) |

With Wi-Fi and a ScreenScraper account it finds the year and the artwork by itself. To change or remove it: **X** on its picture.

## Covers, backgrounds and videos

| Sign in once | Your games get their art |
|---|---|
| ![Settings, Artwork: Sign in to ScreenScraper](docs/img/artwork.webp) | ![A Dreamcast game with cover and background](docs/img/games.webp) |

1. Make a **free account** at [screenscraper.fr](https://www.screenscraper.fr/).
2. Connect Wi-Fi: Apps > Settings.
3. In frontBlue: Settings > **Artwork** > *Sign in to ScreenScraper*, and start the download. You can play while it runs.

## Buttons

| Hotkeys | The original pad of every system |
|---|---|
| ![Settings, Hotkeys](docs/img/hotkeys.webp) | ![Settings, Controls: Dreamcast](docs/img/controls.webp) |

| Button | What it does |
|---|---|
| **Home** in a game | tap = menu, double tap = back to frontBlue |
| **Side button** | Control Center. Hold = close all apps. Hold + volume = brightness |
| **L1 / R1** | Systems, Recent, Faves, Apps, Settings |
| **X** | on a system: core or app. On a game: details |
| **Y** / **Start** on a game | Faves / change its art |
| **Select** | Settings |

## GameCube and Wii

They run in **Dolphin**. A new install brings it ready to play: graphics driver, hotkeys, and buttons that fit each Wii game (Mario Galaxy, New Super Mario Bros., Metroid Prime, Xenoblade, Mario Kart...). You find them drawn in Settings > **Controls**. Put your games in `ROMs/GameCube` and `ROMs/Wii`. Light games run well, heavy ones can be slow.

| In frontBlue | Buttons for each Wii game |
|---|---|
| ![The Wii in frontBlue](docs/img/wii.webp) | ![Settings, Controls: Super Mario Galaxy](docs/img/wii-buttons.webp) |

## Update from 0.9 or 1.0

Download the new [`liteBlue.zip`](../../releases/latest), unzip it on your PC, plug in the handheld (USB debugging on) and run `Install\install.bat`. **No factory reset.** Your games, saves, settings, covers and theme stay. The installer looks at your handheld and only asks about what is missing:

<table>
<tr>
<td width="50%" valign="top"><img src="docs/img/update11-1.webp" alt="The installer: 1 Update to 1.1"><br><b>1. Choose 1 Update</b></td>
<td width="50%" valign="top"><img src="docs/img/update11-2.webp" alt="Install Dolphin, all set up? Press Enter"><br><b>2. No Dolphin yet? Press Enter</b><br>Have one? It doesn't ask, and yours stays as it is.</td>
</tr>
<tr>
<td valign="top"><img src="docs/img/update11-3.webp" alt="Make the folders GameCube and Wii? Press Enter"><br><b>3. Folders missing? Press Enter</b><br>It makes <code>GameCube</code> and <code>Wii</code> for you. By hand: in <code>ROMs</code>, right-click > New > Folder.</td>
<td valign="top"><img src="docs/img/update11-4.webp" alt="GameCube and Wii folders in ROMs"><br><b>4. Done in about a minute</b><br>Copy your GameCube and Wii games in, if you have any.</td>
</tr>
</table>

Want our Dolphin setup instead of yours? Uninstall Dolphin first, then update. **That deletes its saves**, so [copy them first](docs/GUIDE.md#dolphin-gamecube-and-wii).

## Repair, undo


- **Repair:** something messed up? Run `install.bat` and pick **Repair**.
- **Undo:** a factory reset brings the stock system back. Your SD card is never changed.
- **Coming from GammaOS?** Go back to stock V1.30 first: [recovery image and guide](docs/GUIDE.md#rg406v-stock-v130-recovery-image).

## Help

**Ask on [Discord](https://discord.gg/UBugRZHNBJ),** in the help channel. Or do it here on GitHub:

Run `report.bat` (next to `install.bat`) and [open an issue](../../issues) with the file it makes. It holds no accounts or serial numbers.

**Everything else is in the [full guide](docs/GUIDE.md):** all systems and settings, arcade games, DuckStation and Joey64, known issues, and what the helper app does.

---

Unofficial community project, with no warranty and not affiliated with Anbernic. Free, never for profit, [MIT licence](LICENSE). Written with [Claude Code](https://claude.com/claude-code). Thanks to the teams behind RetroArch, ARMSX2, MaliSX2, melonDS, Dolphin, ScreenScraper and SteamGridDB, and to TheGammaSqueeze. [All credits](docs/GUIDE.md#system-pictures-and-logos) 