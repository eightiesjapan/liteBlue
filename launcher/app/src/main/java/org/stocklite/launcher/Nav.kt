package org.stocklite.launcher

import android.content.Context
import android.view.KeyEvent
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue

enum class Screen { Systems, Games }

/** Tabs of the main screen's top menu (L1/R1). */
enum class Tab(val label: String) { Systems("Systems"), Recent("Recent"), Faves("Faves"), Apps("Apps"), Settings("Settings") }

/** Where the user is. Lives as long as the process, so coming back from a game shows the same spot. */
object Nav {
    var screen by mutableStateOf(Screen.Systems)
    var tab by mutableStateOf(Tab.Systems)
    var sys by mutableIntStateOf(0)
    var game by mutableIntStateOf(0)
    var fave by mutableIntStateOf(0)     // focus in the Faves tab
    var recent by mutableIntStateOf(0)   // focus in the Recent tab
    /** Recent and Faves: the same kind of page, another list. */
    val listTab get() = tab == Tab.Recent || tab == Tab.Faves
    val tabItems get() = when (tab) { Tab.Recent -> Library.recentItems; Tab.Faves -> Library.faveItems; else -> emptyList() }
    var tabAt: Int
        get() = if (tab == Tab.Recent) recent else fave
        set(v) { if (tab == Tab.Recent) recent = v else fave = v }
    var app by mutableIntStateOf(0)      // focus in the Apps tab
    var setting by mutableIntStateOf(0)  // focus in the Settings tab
    var settingsPage by mutableIntStateOf(0)   // 0 = Settings list, 1 = ScreenScraper page, 2 = Credits, 3 = all games by system, 4 = a list of games, 5 = system pictures, 6 = Themes, 7 = the theme's options, 8 = its game list, 9 = games and emulators (Setup), 10 = screen and lights, 11 = RetroArch settings, 12 = controls, 13 = hotkeys
    var artRow by mutableStateOf<ArtRow?>(null)     // focus on the Artwork page, null = the next thing to do
    var page by mutableIntStateOf(0)     // game list right side: 0 = cover/logo, 1 = video (D-pad right)
    const val APP_COLS = 6
    /** Rows of the Settings list; Credits = the small button bottom left. Games and emulators: only without the liteBlue patch (it sets all that up). */
    enum class Row(val group: String) { Artwork("Display"), Themes("Display"), Lights("Display"), Setup("Game settings"), RetroArch("Game settings"), Hotkeys("Game settings"), Controls("Game settings"), Updates("Updates"), Credits("") }
    /** With the patch the PC updates everything: its row is only there when a new liteBlue is out. */
    val settings get() = if (Setup.patched && !Dev.on("all-rows")) Row.entries - Row.Setup - (if (Cores.retroArch) emptySet() else setOf(Row.RetroArch, Row.Hotkeys)) - (if (Updates.new == null) setOf(Row.Updates) else emptySet()) else if (Dev.on("all-rows")) Row.entries.toList() else Row.entries - Row.RetroArch - Row.Hotkeys - Row.Controls
    var themeRow by mutableIntStateOf(0)       // Themes: 0 = the themes, 1 = look of the one in use, 2 = its game list (Orbit, Rail)
    var themeAt by mutableIntStateOf(0)        // Themes: focused theme
    var themeOption by mutableIntStateOf(0)    // focus on a theme's options page
    var gridCols = 5                           // Grid: covers next to each other (set by the list on screen)
    var listAt by mutableIntStateOf(0)         // focus on the game list page
    var sampleSys by mutableIntStateOf(0)      // the options page's sample, moved by the user: its system, its game list (X) and game
    var sampleGame by mutableIntStateOf(0)
    var sampleOpen by mutableStateOf(false)
    var sysRow by mutableIntStateOf(0)         // focus in the "downloaded art" list
    var missing by mutableIntStateOf(0)        // focus in the list of games (page 4)
    var listSystem by mutableStateOf<String?>(null)     // page 4: one system's games, null = games to fix
    var sysPic by mutableIntStateOf(0)         // focus in the system pictures
    var message by mutableStateOf<String?>(null)
    /** Game details panel (X in a game list or Faves), and how far its text is scrolled (steps). */
    var details by mutableStateOf(false)
    /** Details text scrolling: -1 up, +1 down while the D-pad / stick is held, 0 = let it glide to a stop. */
    var scrollHeld by mutableIntStateOf(0)
    /** Letter jump (L1/R1 in a game list): the letter landed on, shown big for a moment. The count makes each jump new. */
    var jump by mutableStateOf<Pair<Char, Int>?>(null)
    private var jumps = 0
    private val lastGame = HashMap<String, Int>()   // system folder -> last focused game

    fun current(): SystemEntry? = Library.systems.getOrNull(sys)

    /** Open the game list of system [i] (also used by touch). */
    fun open(i: Int) { Library.systems.getOrNull(i)?.def?.app?.let { Own.start(it); return }          // an app of the user's just starts
        openSystem(i); page = 0; jump = null; details = false; screen = Screen.Games }

    private fun openSystem(i: Int) {
        val list = Library.systems
        if (list.isEmpty()) return
        sys = i.coerceIn(0, list.size - 1)
        // Time flight starts with the newest game (known now, or as soon as the years are read: see newest).
        val years = Themes.look().list == GameStyle.Flight
        fresh = years && list[sys].def.folder !in lastGame
        game = (lastGame[list[sys].def.folder] ?: (if (years) YearList.known(list[sys].games)?.order?.firstOrNull() else null) ?: 0).coerceIn(0, (list[sys].games.size - 1).coerceAtLeast(0))
    }

    /** The game a system opens on, if it was open before. */
    fun startOf(e: SystemEntry): Int? = lastGame[e.def.folder]?.takeIf { it in e.games.indices }

    /** Time machine: a held button stops at both ends; one more press races back to the other end. */
    private fun stops(repeat: Int, systems: Boolean = false) = repeat > 0 && if (systems) Themes.theme == Theme.Time else Themes.look().list == GameStyle.Flight

    private var fresh = false
    fun newest(i: Int) { if (fresh && game == 0 && screen == Screen.Games) game = i; fresh = false }

    /** Time flight: left / right and L1 / R1 go by year. Null = not one of those keys, or the years aren't known yet. */
    private fun byYear(code: Int, repeat: Int, games: List<Game>): Int? {
        if (Themes.look().list != GameStyle.Flight || games.isEmpty()) return null
        return when (code) {
            KeyEvent.KEYCODE_DPAD_LEFT, KeyEvent.KEYCODE_DPAD_RIGHT -> if (moveOk(repeat)) YearList.step(games, game, if (code == KeyEvent.KEYCODE_DPAD_LEFT) -1 else 1, held = repeat > 0) else game
            KeyEvent.KEYCODE_BUTTON_L1, KeyEvent.KEYCODE_BUTTON_R1 -> YearList.jump(games, game, if (code == KeyEvent.KEYCODE_BUTTON_L1) -1 else 1)
            else -> null
        }
    }

    /** One system on: liteBlue stops at both ends, the ring and the rail have none. */
    private fun step(from: Int, by: Int, n: Int) = if (Themes.look().cards) Math.floorMod(from + by, n) else (from + by).coerceIn(0, n - 1)

    private const val MOVE_GAP = 120L      // separate presses: always taken (only a double bounce is ignored)
    private const val HOLD_GAP = 150L      // button held down: a bit faster, never a blur
    private var lastMove = 0L
    private fun moveOk(repeat: Int): Boolean {
        val now = android.os.SystemClock.uptimeMillis()
        val gap = if (repeat > 0) HOLD_GAP else MOVE_GAP
        if (now - lastMove < gap) return false
        lastMove = now; return true
    }

    private fun rememberGame() { current()?.let { lastGame[it.def.folder] = game } }

    /** Returns true if the key was used. */
    private fun isA(code: Int) = code == KeyEvent.KEYCODE_BUTTON_A || code == KeyEvent.KEYCODE_DPAD_CENTER || code == KeyEvent.KEYCODE_ENTER

    fun onKey(ctx: Context, code: Int, repeat: Int): Boolean {
        // Select, from anywhere: straight to Settings; on the Settings list again: back to the systems. (Unused, Android froze the screen on it.)
        if (code == KeyEvent.KEYCODE_BUTTON_SELECT) {
            // Not over a pop-up or the art pages: they would close without saving what was being chosen.
            if (repeat == 0 && !Overlay.open) {
                val there = tab == Tab.Settings && settingsPage == 0 && screen == Screen.Systems
                goHome()
                if (!there) { tabDir = 1; tab = Tab.Settings; scrollHeld = 0 }
            }
            return true
        }
        if (Overlay.open) return Overlay.onKey(ctx, code, repeat)
        if (Desk.pending != null) return true      // a game is on its way
        val n = Library.systems.size
        if (n == 0 && tab != Tab.Apps && tab != Tab.Settings && code != KeyEvent.KEYCODE_BUTTON_L1 && code != KeyEvent.KEYCODE_BUTTON_R1)
            return code != KeyEvent.KEYCODE_BACK
        if (sys >= n) sys = (n - 1).coerceAtLeast(0)
        // Start on a game (list, Faves, details): its art page.
        if (code == KeyEvent.KEYCODE_BUTTON_START && repeat == 0) {
            if (screen == Screen.Games) current()?.let { s -> s.games.getOrNull(game)?.let { g -> g.app?.let { Own.edit(it) } ?: Edit.open(s, g) } }
            else if (tab == Tab.Faves) Library.faveItems.getOrNull(fave)?.let { (s, g) -> g.app?.let { Own.edit(it) } ?: Edit.open(s, g) }
            else if (tab == Tab.Recent) Library.recentItems.getOrNull(recent)?.let { (s, g) ->
                (ctx as? android.app.Activity)?.let { ask(it, g.name, listOf("Change its art" to { g.app?.let { Own.edit(it) } ?: Edit.open(s, g) },
                    "Remove from Recent" to { details = false; Library.forgetRecent(g.path); message = "Removed from Recent" })) }
            }
            return true
        }
        if (details) {
            val inList = screen == Screen.Games || (screen == Screen.Systems && listTab)
            if (!inList) details = false
            else when (code) {
                KeyEvent.KEYCODE_DPAD_UP -> { scrollHeld = -1; return true }
                KeyEvent.KEYCODE_DPAD_DOWN -> { scrollHeld = 1; return true }
                KeyEvent.KEYCODE_BUTTON_X, KeyEvent.KEYCODE_BACK, KeyEvent.KEYCODE_BUTTON_B, KeyEvent.KEYCODE_ESCAPE -> {
                    if (repeat == 0) details = false; return true
                }
                KeyEvent.KEYCODE_BUTTON_A, KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER, KeyEvent.KEYCODE_BUTTON_Y -> {}  // play / fave as usual
                // 3D boxes: the details are the back of the case; moving on turns it round again.
                KeyEvent.KEYCODE_DPAD_LEFT, KeyEvent.KEYCODE_DPAD_RIGHT -> if (Themes.look().list == GameStyle.Boxes && repeat == 0) details = false else return true
                else -> return true      // everything else waits until the panel is closed
            }
        }
        if (code == KeyEvent.KEYCODE_BUTTON_X && repeat == 0 &&
            ((screen == Screen.Games && current()?.games?.isNotEmpty() == true) || (screen == Screen.Systems && listTab && tabItems.isNotEmpty()))) {
            details = true; scrollHeld = 0; return true
        }
        // 3D boxes: up / down held turns the case in front.
        if ((code == KeyEvent.KEYCODE_DPAD_UP || code == KeyEvent.KEYCODE_DPAD_DOWN) && turnable()) { scrollHeld = if (code == KeyEvent.KEYCODE_DPAD_UP) -1 else 1; return true }
        when (screen) {
            Screen.Systems -> when {
                // L1/R1 = top menu tabs, wrapping around (Settings -> Systems and back).
                code == KeyEvent.KEYCODE_BUTTON_L1 -> if (repeat == 0) turnTab(-1)
                code == KeyEvent.KEYCODE_BUTTON_R1 -> if (repeat == 0) turnTab(1)
                code == KeyEvent.KEYCODE_BACK || code == KeyEvent.KEYCODE_BUTTON_B || code == KeyEvent.KEYCODE_ESCAPE ->
                    if (tab == Tab.Settings && settingsPage == 10 && ScreenLights.back()) {} else if (tab == Tab.Settings && settingsPage != 0 && repeat == 0) { settingsPage = when (settingsPage) { 4 -> if (listSystem != null) 3 else 1; 3, 5 -> 1; 7, 8 -> 6; else -> 0 }; scrollHeld = 0 }
                tab == Tab.Systems -> when {
                    // D-pad / stick left-right and L2/R2 = move through the systems (liteBlue stops at both ends, Orbit and Rail go round).
                    // At most one move every MOVE_GAP ms, so holding or hammering the button can't outrun the animation.
                    // Bubbles: up/down = one row, L2/R2 = one page.
                    Themes.theme == Theme.Bubbles && (code == KeyEvent.KEYCODE_DPAD_UP || code == KeyEvent.KEYCODE_DPAD_DOWN) -> if (moveOk(repeat)) sys = bubbleRow(sys, if (code == KeyEvent.KEYCODE_DPAD_UP) -1 else 1, n)
                    Themes.theme == Theme.Bubbles && (code == KeyEvent.KEYCODE_BUTTON_L2 || code == KeyEvent.KEYCODE_BUTTON_R2) -> if (moveOk(repeat)) sys = bubblePage(sys, if (code == KeyEvent.KEYCODE_BUTTON_L2) -1 else 1, n)
                    code == KeyEvent.KEYCODE_DPAD_LEFT || code == KeyEvent.KEYCODE_BUTTON_L2 -> if (moveOk(repeat) && !(stops(repeat, systems = true) && sys == 0)) sys = step(sys, -1, n)
                    code == KeyEvent.KEYCODE_DPAD_RIGHT || code == KeyEvent.KEYCODE_BUTTON_R2 -> if (moveOk(repeat) && !(stops(repeat, systems = true) && sys == n - 1)) sys = step(sys, 1, n)
                    // Hardware: its names stand under each other.
                    Themes.theme == Theme.Hardware && code == KeyEvent.KEYCODE_DPAD_UP -> if (moveOk(repeat)) sys = step(sys, -1, n)
                    Themes.theme == Theme.Hardware && code == KeyEvent.KEYCODE_DPAD_DOWN -> if (moveOk(repeat)) sys = step(sys, 1, n)
                    isA(code) -> if (repeat == 0) open(sys)
                    code == KeyEvent.KEYCODE_BUTTON_X -> if (repeat == 0) current()?.let { CorePick.open(it.def) }      // what plays this system
                    else -> return false
                }
                listTab -> {
                    val items = tabItems
                    if (items.isEmpty()) return isA(code) || code in KeyEvent.KEYCODE_DPAD_UP..KeyEvent.KEYCODE_DPAD_RIGHT
                    tabAt = tabAt.coerceIn(0, items.size - 1)
                    gridRow(code, repeat, tabAt, items.size)?.let { tabAt = it; return true }
                    val key = listKey(code)
                    when {
                        key == KeyEvent.KEYCODE_DPAD_LEFT -> { if (moveOk(repeat)) tabAt = if (tabAt > 0) tabAt - 1 else if (stops(repeat)) tabAt else items.size - 1 }
                        key == KeyEvent.KEYCODE_DPAD_RIGHT -> { if (moveOk(repeat)) tabAt = if (tabAt < items.size - 1) tabAt + 1 else if (stops(repeat)) tabAt else 0 }
                        isA(code) -> if (repeat == 0) {
                            val (s, g) = items[tabAt]
                            Desk.start { Launch.start(ctx, s.def, g) }
                        }
                        // Y = in or out of Faves (in Faves the focus stays on the same row = the next game).
                        code == KeyEvent.KEYCODE_BUTTON_Y -> if (repeat == 0) {
                            message = if (Library.toggleFave(items[tabAt].second.path)) "Added to Faves" else "Removed from Faves"
                        }
                        key == KeyEvent.KEYCODE_DPAD_UP || key == KeyEvent.KEYCODE_DPAD_DOWN -> { if (repeat == 0 && Themes.theme != Theme.Emotion) page = 1 - page }
                        else -> return false
                    }
                }
                tab == Tab.Apps -> {
                    val apps = Apps.list
                    if (apps.isEmpty()) return isA(code) || code in KeyEvent.KEYCODE_DPAD_UP..KeyEvent.KEYCODE_DPAD_RIGHT
                    val c = APP_COLS
                    app = app.coerceIn(0, apps.size - 1)
                    val light = Themes.theme == Theme.Emotion
                    when {
                        // Emotion: one app at a time, like its games.
                        light && AppFly.app != null -> {}
                        light && (code == KeyEvent.KEYCODE_DPAD_LEFT || code == KeyEvent.KEYCODE_DPAD_UP || code == KeyEvent.KEYCODE_BUTTON_L2) -> if (moveOk(repeat)) app = Math.floorMod(app - 1, apps.size)
                        light && (code == KeyEvent.KEYCODE_DPAD_RIGHT || code == KeyEvent.KEYCODE_DPAD_DOWN || code == KeyEvent.KEYCODE_BUTTON_R2) -> if (moveOk(repeat)) app = Math.floorMod(app + 1, apps.size)
                        light && isA(code) -> if (repeat == 0) AppFly.open(apps[app])
                        code == KeyEvent.KEYCODE_DPAD_LEFT -> app = if (app > 0) app - 1 else apps.size - 1
                        code == KeyEvent.KEYCODE_DPAD_RIGHT -> app = if (app < apps.size - 1) app + 1 else 0
                        code == KeyEvent.KEYCODE_DPAD_UP -> app = if (app >= c) app - c else if (repeat == 0) {
                            // Wrap to the same column in the last row (or the last app if that row is short).
                            val lastRow = (apps.size - 1) / c
                            (lastRow * c + app).coerceAtMost(apps.size - 1)
                        } else app
                        code == KeyEvent.KEYCODE_DPAD_DOWN -> app = when {
                            app + c < apps.size -> app + c
                            app / c < (apps.size - 1) / c -> apps.size - 1        // short last row
                            repeat == 0 -> app % c
                            else -> app
                        }
                        isA(code) -> if (repeat == 0) Apps.launch(ctx, apps[app])?.let { message = it }
                        // X (or holding a finger on an app): open, app info, uninstall.
                        code == KeyEvent.KEYCODE_BUTTON_X -> if (repeat == 0) (ctx as? android.app.Activity)?.let { Apps.menu(it, apps[app]) }
                        else -> return false
                    }
                }
                tab == Tab.Settings && settingsPage == 0 -> when {
                    code == KeyEvent.KEYCODE_DPAD_UP -> setting = (setting + settings.size - 1) % settings.size
                    code == KeyEvent.KEYCODE_DPAD_DOWN -> setting = (setting + 1) % settings.size
                    isA(code) -> if (repeat == 0) openSetting(ctx)
                    else -> if (code !in KeyEvent.KEYCODE_DPAD_UP..KeyEvent.KEYCODE_DPAD_RIGHT) return false
                }
                tab == Tab.Settings && settingsPage == 10 -> return ScreenLights.onKey(ctx, code, repeat)
                tab == Tab.Settings && settingsPage == 11 -> return RetroSet.onKey(ctx, code, repeat)
                tab == Tab.Settings && settingsPage == 12 -> return Pads.onKey(ctx, code, repeat)
            tab == Tab.Settings && settingsPage == 13 -> return Hotkeys.onKey(ctx, code, repeat)
            tab == Tab.Settings && settingsPage == 9 -> return Setup.onKey(ctx as? android.app.Activity, code, repeat)
                tab == Tab.Settings && settingsPage == 4 -> {                   // a list of games: A = edit
                    val list = artList()
                    missing = missing.coerceIn(0, (list.size - 1).coerceAtLeast(0))
                    when {
                        code == KeyEvent.KEYCODE_DPAD_UP -> if (missing > 0) missing-- else if (repeat == 0) missing = (list.size - 1).coerceAtLeast(0)
                        code == KeyEvent.KEYCODE_DPAD_DOWN -> if (missing < list.size - 1) missing++ else if (repeat == 0) missing = 0
                        isA(code) -> if (repeat == 0) list.getOrNull(missing)?.let { Edit.open(it, find = listSystem == null) }
                        else -> return false
                    }
                }
                tab == Tab.Settings && settingsPage == 5 -> {                   // system pictures: A = change
                    val c = SystemPic.COLS; val pics = SystemPic.list()
                    val count = pics.size
                    when {
                        code == KeyEvent.KEYCODE_DPAD_LEFT -> if (sysPic > 0) sysPic--
                        code == KeyEvent.KEYCODE_DPAD_RIGHT -> if (sysPic < count - 1) sysPic++
                        code == KeyEvent.KEYCODE_DPAD_UP -> if (sysPic >= c) sysPic -= c
                        code == KeyEvent.KEYCODE_DPAD_DOWN -> sysPic = if (sysPic + c < count) sysPic + c else if (sysPic / c < (count - 1) / c) count - 1 else sysPic
                        isA(code) -> if (repeat == 0) (ctx as? android.app.Activity)?.let { a -> pics.getOrNull(sysPic)?.let { SystemPic.change(a, it.def) } }
                        code == KeyEvent.KEYCODE_BUTTON_Y -> if (repeat == 0) (ctx as? android.app.Activity)?.let { a -> pics.getOrNull(sysPic)?.let { SystemPic.askOurs(a, it.def, all = true) } }
                        else -> return false
                    }
                }
                tab == Tab.Settings && settingsPage == 3 -> {                   // all games by system: A = its games, X = get what is missing
                    val rows = Scraper.have.size
                    when {
                        code == KeyEvent.KEYCODE_DPAD_UP -> if (sysRow > 0) sysRow-- else if (repeat == 0) sysRow = (rows - 1).coerceAtLeast(0)
                        code == KeyEvent.KEYCODE_DPAD_DOWN -> if (sysRow < rows - 1) sysRow++ else if (repeat == 0) sysRow = 0
                        isA(code) -> if (repeat == 0) openSystemGames(sysRow)
                        code == KeyEvent.KEYCODE_BUTTON_X -> if (repeat == 0) getSystem(ctx, sysRow)
                        else -> if (code !in KeyEvent.KEYCODE_DPAD_UP..KeyEvent.KEYCODE_DPAD_RIGHT) return false
                    }
                }
                tab == Tab.Settings && settingsPage == 6 -> when {              // Themes: left/right = theme, down = its options
                    code == KeyEvent.KEYCODE_DPAD_LEFT -> if (themeRow == 0 && moveOk(repeat)) themeAt = Math.floorMod(themeAt - 1, Themes.all.size)
                    code == KeyEvent.KEYCODE_DPAD_RIGHT -> if (themeRow == 0 && moveOk(repeat)) themeAt = Math.floorMod(themeAt + 1, Themes.all.size)
                    code == KeyEvent.KEYCODE_DPAD_UP || code == KeyEvent.KEYCODE_DPAD_DOWN -> if (repeat == 0) { themeRow = Math.floorMod(themeRow + (if (code == KeyEvent.KEYCODE_DPAD_UP) -1 else 1), if (Themes.theme == Theme.Emotion) 1 else if (Themes.look().cards && Themes.theme != Theme.Desk) 3 else 2); if (themeRow == 0) themeAt = Themes.theme.ordinal }
                    isA(code) -> if (repeat == 0) { if (themeRow == 1) openThemeOptions() else if (themeRow == 2) openListOptions() else Themes.use(Themes.all[themeAt]) }
                    else -> return false
                }
                tab == Tab.Settings && settingsPage == 7 -> when {              // options: the sample follows the focus, A keeps it
                    code == KeyEvent.KEYCODE_DPAD_UP -> if (themeOption > 0) focusOption(themeOption - 1) else if (repeat == 0) focusOption(Themes.rows().size - 1)
                    code == KeyEvent.KEYCODE_DPAD_DOWN -> if (themeOption < Themes.rows().size - 1) focusOption(themeOption + 1) else if (repeat == 0) focusOption(0)
                    code == KeyEvent.KEYCODE_DPAD_LEFT -> if (moveOk(repeat)) sampleMove(-1)
                    code == KeyEvent.KEYCODE_DPAD_RIGHT -> if (moveOk(repeat)) sampleMove(1)
                    code == KeyEvent.KEYCODE_BUTTON_X -> if (repeat == 0) {
                        if (!sampleOpen && sampleList().getOrNull(sampleSys)?.games.isNullOrEmpty()) message = "No games here - try another system"
                        else { if (!sampleOpen) sampleGame = 0; sampleOpen = !sampleOpen }
                    }
                    isA(code) -> if (repeat == 0) Themes.pick(themeOption)
                    else -> if (code !in KeyEvent.KEYCODE_DPAD_UP..KeyEvent.KEYCODE_DPAD_RIGHT) return false
                }
                tab == Tab.Settings && settingsPage == 8 -> when {              // game list: up/down = style, the sample shows it, A keeps it
                    code == KeyEvent.KEYCODE_DPAD_UP -> listAt = Math.floorMod(listAt - 1, GameStyle.all.size)
                    code == KeyEvent.KEYCODE_DPAD_DOWN -> listAt = Math.floorMod(listAt + 1, GameStyle.all.size)
                    code == KeyEvent.KEYCODE_DPAD_LEFT -> if (moveOk(repeat)) sampleMove(-1)
                    code == KeyEvent.KEYCODE_DPAD_RIGHT -> if (moveOk(repeat)) sampleMove(1)
                    code == KeyEvent.KEYCODE_BUTTON_X -> if (repeat == 0) sampleSystem(sampleSys + 1)
                    isA(code) -> if (repeat == 0) Themes.set(Themes.theme, GameStyle.all[listAt])
                    else -> if (code !in KeyEvent.KEYCODE_DPAD_UP..KeyEvent.KEYCODE_DPAD_RIGHT) return false
                }
                tab == Tab.Settings && settingsPage == 2 -> when (code) {      // Credits: hold up/down to scroll
                    KeyEvent.KEYCODE_DPAD_UP -> scrollHeld = -1
                    KeyEvent.KEYCODE_DPAD_DOWN -> scrollHeld = 1
                    else -> if (code !in KeyEvent.KEYCODE_DPAD_UP..KeyEvent.KEYCODE_DPAD_RIGHT && !isA(code)) return false
                }
                tab == Tab.Settings -> {
                    // Artwork page: one row under the other, the last two next to each other.
                    val rows = artRows()
                    val cur = artFocus(rows) ?: return true
                    val lines = rows - ArtRow.Games
                    val k = lines.indexOf(if (cur == ArtRow.Games) ArtRow.Systems else cur)
                    when {
                        code == KeyEvent.KEYCODE_DPAD_UP -> artRow = lines[(k + lines.size - 1) % lines.size]
                        code == KeyEvent.KEYCODE_DPAD_DOWN -> artRow = lines[(k + 1) % lines.size]
                        code == KeyEvent.KEYCODE_DPAD_RIGHT && cur == ArtRow.Systems -> artRow = ArtRow.Games
                        code == KeyEvent.KEYCODE_DPAD_LEFT && cur == ArtRow.Games -> artRow = ArtRow.Systems
                        isA(code) -> if (repeat == 0) artworkAction(ctx, cur)
                        else -> if (code !in KeyEvent.KEYCODE_DPAD_UP..KeyEvent.KEYCODE_DPAD_RIGHT) return false
                    }
                }
                else -> if (!isA(code) && code !in KeyEvent.KEYCODE_DPAD_UP..KeyEvent.KEYCODE_DPAD_RIGHT) return false
            }
            Screen.Games -> {
                val games = current()?.games ?: return false
                // No games yet: only leaving and switching system work.
                if (games.isEmpty() && code != KeyEvent.KEYCODE_BACK && code != KeyEvent.KEYCODE_BUTTON_B && code != KeyEvent.KEYCODE_ESCAPE &&
                    code != KeyEvent.KEYCODE_BUTTON_L2 && code != KeyEvent.KEYCODE_BUTTON_R2) return true
                // Video mode (D-pad right) stays on while moving through the list: each game plays its clip once the
                // list stops. Another system starts on covers again.
                if (code == KeyEvent.KEYCODE_BUTTON_L2 || code == KeyEvent.KEYCODE_BUTTON_R2) page = 0
                gridRow(code, repeat, game, games.size)?.let { game = it; return true }
                byYear(code, repeat, games)?.let { game = it; return true }
                val key = listKey(code)
                when (key) {
                    // Left/right move through the games like the systems screen (wraps); up = video, down = cover.
                    KeyEvent.KEYCODE_DPAD_LEFT -> if (moveOk(repeat)) game = if (game > 0) game - 1 else games.size - 1
                    KeyEvent.KEYCODE_DPAD_RIGHT -> if (moveOk(repeat)) game = if (game < games.size - 1) game + 1 else 0
                    KeyEvent.KEYCODE_DPAD_UP, KeyEvent.KEYCODE_DPAD_DOWN -> if (repeat == 0 && Themes.theme != Theme.Emotion) page = 1 - page   // either way: video <-> cover
                    KeyEvent.KEYCODE_BUTTON_L1 -> { game = letterJump(games, game, -1); jump = letter(games[game]) to ++jumps }
                    KeyEvent.KEYCODE_BUTTON_R1 -> { game = letterJump(games, game, +1); jump = letter(games[game]) to ++jumps }
                    KeyEvent.KEYCODE_BUTTON_L2 -> (sys - 1 downTo 0).firstOrNull { Library.systems[it].def.app == null }?.let { rememberGame(); openSystem(it) }
                    KeyEvent.KEYCODE_BUTTON_R2 -> (sys + 1 until n).firstOrNull { Library.systems[it].def.app == null }?.let { rememberGame(); openSystem(it) }
                    KeyEvent.KEYCODE_BUTTON_Y -> if (repeat == 0) {
                        val on = Library.toggleFave(games[game].path)
                        message = if (on) "Added to Faves" else "Removed from Faves"
                    }
                    KeyEvent.KEYCODE_BUTTON_A, KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER -> if (repeat == 0) {
                        rememberGame()
                        val s = current() ?: return true
                        val g = s.games[game]; Desk.start { Launch.start(ctx, s.def, g) }
                    }
                    KeyEvent.KEYCODE_BACK, KeyEvent.KEYCODE_BUTTON_B, KeyEvent.KEYCODE_ESCAPE ->
                        if (repeat == 0) { rememberGame(); screen = Screen.Systems }
                    else -> return false
                }
            }
        }
        return true
    }

    // Both for a system's game list and for Faves. The wheel and the title list go up/down; there left/right switch the
    // video off and on, like up/down everywhere else.
    private fun listKey(code: Int): Int {
        val list = Themes.look().list
        return if (!list.upright) code else when (code) {
            KeyEvent.KEYCODE_DPAD_UP -> KeyEvent.KEYCODE_DPAD_LEFT; KeyEvent.KEYCODE_DPAD_DOWN -> KeyEvent.KEYCODE_DPAD_RIGHT
            KeyEvent.KEYCODE_DPAD_LEFT -> KeyEvent.KEYCODE_DPAD_UP; KeyEvent.KEYCODE_DPAD_RIGHT -> KeyEvent.KEYCODE_DPAD_DOWN
            else -> code
        }
    }
    /** A 3D case is in front. */
    private fun turnable() = if (screen == Screen.Games) Themes.look().list == GameStyle.Boxes && current()?.games?.isNotEmpty() == true
        else if (listTab) Themes.look().list == GameStyle.Boxes && tabItems.isNotEmpty() else tab == Tab.Systems && Themes.theme == Theme.Boxes
    /** Grid: up/down = one row on (the last row may be shorter), no video to switch. Null = not a grid move. */
    private fun gridRow(code: Int, repeat: Int, at: Int, size: Int): Int? {
        if (Themes.look().list == GameStyle.Bubbles && size > 0 && (code == KeyEvent.KEYCODE_DPAD_UP || code == KeyEvent.KEYCODE_DPAD_DOWN))
            return if (moveOk(repeat)) gameBubbleRow(at, if (code == KeyEvent.KEYCODE_DPAD_UP) -1 else 1, size, round = repeat == 0) else at
        // Bubbles: L2/R2 turn its pages (everywhere else they change the system).
        if (Themes.look().list == GameStyle.Bubbles && size > 0 && (code == KeyEvent.KEYCODE_BUTTON_L2 || code == KeyEvent.KEYCODE_BUTTON_R2))
            return if (moveOk(repeat)) gameBubblePage(at, if (code == KeyEvent.KEYCODE_BUTTON_L2) -1 else 1, size) else at
        if (Themes.look().list != GameStyle.Grid || size == 0 || (code != KeyEvent.KEYCODE_DPAD_UP && code != KeyEvent.KEYCODE_DPAD_DOWN)) return null
        val c = gridCols
        return if (code == KeyEvent.KEYCODE_DPAD_UP) { if (at >= c) { if (moveOk(repeat)) at - c else at } else if (repeat == 0) ((size - 1) / c * c + at).coerceAtMost(size - 1) else at }
            else if (at / c < (size - 1) / c) { if (moveOk(repeat)) (at + c).coerceAtMost(size - 1) else at } else if (repeat == 0) at % c else at
    }

    /** The way the last tab change went (+1 = R1), for its slide. */
    var tabDir = 1
    fun turnTab(step: Int) { tabDir = if (step < 0) -1 else 1; page = 0; recent = 0; tab = Tab.entries[(tab.ordinal + step + Tab.entries.size) % Tab.entries.size] }      // page 0: Recent and Faves always open on the art, Recent on the last game
    /** Home button inside liteBlue: back to the systems screen, same system. */
    fun goHome() {
        Overlay.close()
        if (screen == Screen.Games) rememberGame()
        details = false; jump = null; scrollHeld = 0; page = 0
        settingsPage = 0
        tabDir = -1; screen = Screen.Systems; tab = Tab.Systems
    }

    /** Key released: stops the details scrolling. */
    fun onKeyUp(code: Int) {
        if (code == KeyEvent.KEYCODE_DPAD_UP || code == KeyEvent.KEYCODE_DPAD_DOWN) scrollHeld = 0
    }

    fun openArtwork() { goHome(); tab = Tab.Settings; setting = settings.indexOf(Row.Artwork); artRow = null; settingsPage = 1 }

    fun openSetup() { tab = Tab.Settings; setting = settings.indexOf(Row.Setup).coerceAtLeast(0); Setup.row = 0; settingsPage = 9 }

    fun openSetting(ctx: Context) {
        when (settings.getOrNull(setting)) {
            Row.Setup -> openSetup()
            Row.Artwork -> { settingsPage = 1; artRow = null }
            Row.Themes -> { themeRow = 0; themeAt = Themes.theme.ordinal; settingsPage = 6 }
            Row.Lights -> { ScreenLights.open(ctx); settingsPage = 10 }
            Row.RetroArch -> { RetroSet.open(ctx); settingsPage = 11 }
            Row.Hotkeys -> { Hotkeys.open(ctx); settingsPage = 13 }
            Row.Controls -> { Pads.open(ctx); settingsPage = 12 }
            Row.Credits -> { settingsPage = 2; scrollHeld = 0 }
            Row.Updates -> (ctx as? android.app.Activity)?.let { Updates.press(it) }
            null -> {}
        }
    }

    /** Options of the theme in use, starting on its corner design. */
    fun openThemeOptions() { themeOption = Themes.look().let { l -> if (l.theme == Theme.Desk) l.room.ordinal else l.corners.ordinal }; sampleSys = firstSystem(); sampleOpen = false; settingsPage = 7 }
    private fun orderAt(i: Int) = if (settingsPage == 7) Themes.rows().getOrNull(i) as? Order else null
    /** The systems as the options page's sample shows them: in the order in focus, else in the one in use. */
    fun sampleList() = orderAt(themeOption)?.let { Library.inOrder(Library.systems, it) } ?: Library.systems
    /** Another option in focus. An order is shown from its first system on. */
    fun focusOption(i: Int) {
        val was = orderAt(themeOption); val sega = Themes.rows().getOrNull(themeOption) is Sega; themeOption = i; val o = orderAt(i)
        if (o != was) { sampleOpen = false; sampleGame = 0; sampleSys = if (o != null) 0 else firstSystem() }
        // The Sega names are best seen on the Mega Drive.
        if (!sega && Themes.rows().getOrNull(i) is Sega) { sampleOpen = false; sampleGame = 0; sampleSys = Library.systems.indexOfFirst { it.def.id == "md" }.coerceAtLeast(0) }
    }
    /** The samples start here: the first system that has games. */
    fun firstSystem() = Library.systems.indexOfFirst { it.games.isNotEmpty() && it.def.app == null && it.def.id != OwnApp.GROUP }.coerceAtLeast(0)

    /** The game list of the theme in use; the sample starts with the first system that has games. */
    fun openListOptions() { listAt = Themes.look().list.ordinal; sampleSystem(0); sampleOpen = true; settingsPage = 8 }
    private fun sampleSystem(from: Int) {
        val all = Library.systems
        for (k in all.indices) { val i = Math.floorMod(from + k, all.size); if (all[i].games.isNotEmpty()) { sampleSys = i; sampleGame = 0; return } }
    }

    /** One system (or game, with its list open) on in the sample; same ends as the real screens. */
    fun sampleMove(step: Int) {
        val all = sampleList()
        if (all.isEmpty()) return
        val n = all[sampleSys.coerceIn(0, all.size - 1)].games.size
        if (sampleOpen && n > 0) sampleGame = Math.floorMod(sampleGame + step, n) else sampleSys = step(sampleSys, step, all.size)
    }

    /** A on a row of the Artwork page (also used by touch). */
    fun artworkAction(ctx: Context, row: ArtRow) {
        val act = ctx as? android.app.Activity ?: return
        when (row) {
            ArtRow.Account -> if (Scraper.signedIn) Scraper.signOutDialog(act) else Scraper.signInDialog(act)
            ArtRow.Pictures -> Scraper.getAll(act, videos = false)
            ArtRow.All, ArtRow.Videos -> Scraper.getAll(act, videos = true)
            ArtRow.Running -> Scraper.stopRun()
            ArtRow.New -> Scraper.getNew(act)
            ArtRow.Fix -> { missing = 0; listSystem = null; settingsPage = 4 }
            ArtRow.Clear -> Scraper.clearDialog(act)
            ArtRow.Systems -> { sysPic = SystemPic.list().indexOfFirst { it.def.id == Library.systems.getOrNull(sys)?.def?.id }.coerceAtLeast(0); settingsPage = 5 }
            ArtRow.Games -> { sysRow = 0; settingsPage = 3 }
        }
    }

    /** The games of page 4. */
    fun artList(): List<Scraper.Item> = listSystem.let { id -> if (id == null) Scraper.toFix else Scraper.items.filter { it.def.id == id } }
    fun openSystemGames(i: Int) { val h = Scraper.have.getOrNull(i) ?: return; listSystem = h.id; missing = 0; settingsPage = 4 }

    /** X on a system: get what it misses, or stop that download. */
    fun getSystem(ctx: Context, i: Int) {
        val h = Scraper.have.getOrNull(i) ?: return
        if (Scraper.status.running && Scraper.onlySystem == h.id) Scraper.stopRun()
        else (ctx as? android.app.Activity)?.let { Scraper.getSystem(it, h.id, h.name) }
    }

    /** The list changed (new games, another name): keep the focus on the same game everywhere. */
    fun keepFocus(old: List<SystemEntry>, new: List<SystemEntry>) {
        fun moved(folder: String, i: Int): Int? {
            val path = old.firstOrNull { it.def.folder == folder }?.games?.getOrNull(i)?.path ?: return null
            return new.firstOrNull { it.def.folder == folder }?.games?.indexOfFirst { it.path == path }?.takeIf { it >= 0 }
        }
        if (screen == Screen.Games) old.getOrNull(sys)?.let { s -> moved(s.def.folder, game)?.let { game = it } }
        for (k in lastGame.keys.toList()) moved(k, lastGame.getValue(k))?.let { lastGame[k] = it }
    }

    private fun letter(g: Game): Char = g.sort.firstOrNull()?.let { if (it.isLetter()) it.uppercaseChar() else '#' } ?: '#'

    /** L1/R1: the first game of the previous / next letter that has games (B missing: A -> C). Wraps at both ends. */
    private fun letterJump(games: List<Game>, from: Int, dir: Int): Int {
        val firsts = LinkedHashMap<Char, Int>()               // letter -> its first game, in list order
        games.forEachIndexed { i, g -> firsts.putIfAbsent(letter(g), i) }
        val keys = firsts.keys.toList()
        if (keys.size < 2) return firsts.values.first()
        val k = keys.indexOf(letter(games[from]))
        return firsts.getValue(keys[Math.floorMod(k + dir, keys.size)])
    }
}
