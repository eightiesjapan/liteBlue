package org.stocklite.launcher

import android.content.Context
import android.content.SharedPreferences
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.AnimationSpec
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.BiasAlignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.BlurredEdgeTreatment
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.zIndex
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import kotlin.math.abs
import kotlin.math.floor
import kotlin.math.roundToInt

// Themes: what liteBlue looks like. Each theme keeps its own corner design and its own animation.

enum class Theme(val label: String, val line: String) {
    Tiles("Tiles", "One wide, many tall"),
    Blades("Blades", "Slanted pictures on deep blue"),
    Portal("Portal", "A glowing gate into every world"),
    Emotion("Emotion", "The light of the year 2000"),
    Bubbles("Bubbles", "Pages of glass bubbles"),
    Time("Time machine", "Fly through the years"),
    Boxes("3D Boxes", "Real cases on glass"),
    LiteBlue("Panorama", "Full-screen pictures"),
    Orbit("Orbit", "All systems on a ring"),
    Rail("Rail", "A row of cards"),
    Hardware("Hardware", "The real machines"),
    Desk("Home computer", "A PC or an Amiga, at night");

    /** Has a background of its own: nothing to choose. */
    val ownBack get() = this == Blades || this == Portal || this == Time || this == Emotion || this == Desk
    /** Always the white logo: no choice between text and logo. */
    val logoOnly get() = this == Portal || this == Time || this == Emotion || this == Desk
}
/** The clock + battery (top right) and the screen name (bottom right). */
enum class Corners(val label: String, val line: String) {
    Clear("Clear glass", "A light, see-through shape with white text."),
    Dark("Dark glass", "A dark, see-through shape with white text."),
    Light("Light", "A soft white shape with dark text. The easiest to read."),
    NoBox("No box", "Only white text. The corner behind it gets softly darker."),
    Tab("Corner tab", "A solid dark shape that grows out of the corner."),
    Dots("Dots", "The battery is a ring. Dots show which screen you are on."),
}

/** The order of the systems, the same in every theme. */
enum class Order(val label: String, val line: String) {
    Newest("Newest first", "The newest system first, the oldest last."),
    Oldest("Oldest first", "From the oldest system to the newest."),
    Name("A to Z", "By the system's name."),
    Games("Most games first", "The systems you have the most games for come first."),
}

/** What the Sega machines are called, with their logos (art/logos/<id>usa.*). The same in every theme. */
enum class Sega(val label: String, val line: String) {
    Genesis("Genesis", "The names from the USA: Genesis, Sega CD and Genesis 32X."),
    MegaDrive("Mega Drive", "The names from Europe and Japan: Mega Drive, Mega CD and Mega Drive 32X."),
}

/** Full = the theme's own animation. */
enum class Motion { Full, Fade, None }

data class Look(val theme: Theme, val corners: Corners, val motion: Motion, val back: Back = Back.Blur, val names: Names = Names.Text, val arrows: Arrows = Arrows.On,
                val list: GameStyle = GameStyle.Single, val side: Side = Side.Curved, val room: Room = Room.PC, val monitor: Monitor = Monitor.Video) {
    /** Orbit, Rail and Hardware: cards or machines on a background; the systems go round without an end. */
    val cards get() = theme != Theme.LiteBlue
    val full get() = motion == Motion.Full
    /** Portal, Time machine and Emotion with their own game list: opening a system is one long move of the same scene. */
    val joined get() = theme == Theme.Desk || full && (theme == Theme.Portal && list == GameStyle.Gate || theme == Theme.Time && list == GameStyle.Flight || theme == Theme.Emotion && list == GameStyle.Light)
    /** A theme's systems screen moving one system on. */
    val systemMove: AnimationSpec<Float> get() = when {
        motion == Motion.None -> snap()
        motion == Motion.Fade -> FADE
        theme == Theme.Orbit -> SPIN
        theme == Theme.Rail -> SLIDE
        theme == Theme.Hardware -> SWING
        theme == Theme.Bubbles -> GLIDE
        else -> SCENE_MOVE
    }
    val gameMove: AnimationSpec<Float> get() = when (motion) { Motion.None -> snap(); Motion.Fade -> FADE; Motion.Full -> SCENE_MOVE }
    /** Orbit's and Rail's game lists moving one game on. */
    val listMove: AnimationSpec<Float> get() = when (motion) { Motion.None -> snap(); Motion.Fade -> FADE; Motion.Full -> LIST_SPRING }
    /** Opening / leaving a game list. */
    fun enter(opening: Boolean): AnimationSpec<Float> = when (motion) {
        Motion.None -> snap()
        Motion.Fade -> tween(300, easing = LinearEasing)
        Motion.Full -> if (theme == Theme.Desk) tween(420, easing = LinearEasing) else if (joined) tween(if (theme == Theme.Portal) 1610 else if (theme == Theme.Emotion) (if (opening) 1280 else 800) else 1390, easing = LinearEasing) else tween(750, easing = CubicBezierEasing(0.2f, 0f, 0.1f, 1f))
    }
}

private val SCENE_MOVE = tween<Float>(1750, easing = CubicBezierEasing(0.16f, 1f, 0.3f, 1f))     // quick move, then a long slow-motion landing
private val SPIN = spring(dampingRatio = 0.86f, stiffness = 55f, visibilityThreshold = 0.0005f)    // a heavy wheel: picks up, rolls on, settles softly
private val SLIDE = spring(dampingRatio = 0.74f, stiffness = 130f, visibilityThreshold = 0.0005f)  // quicker, with a little give at the end
private val SWING = spring(dampingRatio = 0.82f, stiffness = 105f, visibilityThreshold = 0.0005f)  // machines on a big wheel
private val GLIDE = spring(dampingRatio = 0.88f, stiffness = 130f, visibilityThreshold = 0.0005f)  // a page of bubbles
private val LIST_SPRING = spring(dampingRatio = 0.84f, stiffness = 150f, visibilityThreshold = 0.0005f)
private val FADE = tween<Float>(420, easing = LinearEasing)    // the pictures ease by themselves

fun motionLabel(t: Theme, m: Motion) = when (m) {
    Motion.Full -> when (t) { Theme.LiteBlue -> "3D turn"; Theme.Orbit -> "Spin"; Theme.Rail -> "Slide"; Theme.Hardware -> "Swing"; Theme.Bubbles -> "Wobble"; Theme.Boxes -> "Turn"; Theme.Tiles -> "Open"; Theme.Blades -> "Open"; Theme.Portal -> "Energy"; Theme.Time -> "Fly"; Theme.Emotion -> "Light"; Theme.Desk -> "Headlights" }
    Motion.Fade -> "Fade"
    Motion.None -> "No animation"
}

private fun motionLine(t: Theme, m: Motion) = when (m) {
    Motion.Full -> when (t) {
        Theme.LiteBlue -> "The whole scene turns in 3D. The pictures are zoomed in."
        Theme.Orbit -> "The ring spins like a heavy wheel and settles softly."
        Theme.Rail -> "The cards slide past, leaning into the move."
        Theme.Hardware -> "The machines swing past like on a big wheel."
        Theme.Bubbles -> "All bubbles drift together in 3D. The pages go up and down, and the bubbles wobble. Hold one with a finger to tilt it."
        Theme.Boxes -> "The cases turn as they come to the front. Up, Down or a finger turns the one in front."
        Theme.Tiles -> "The next tile opens while the last one closes."
        Theme.Blades -> "The next blade opens in the middle while the last one closes."
        Theme.Portal -> "The gate burns through to the next world. Opening a system, it calls the games in from all around."
        Theme.Emotion -> "The logo melts into violet light and comes back as the next one. Opening a system, you fly on into the dark to its games. Every game you start builds a column that grows with each time you play."
        Theme.Desk -> "The headlights of a passing car change the games. Starting one, you fly into the monitor."
        Theme.Time -> "Stars rush past while you fly to the next stop. Opening a system flies on into its newest game."
    }
    Motion.Fade -> if (t == Theme.LiteBlue) "One picture fades into the next. Shows the whole picture." else if (t == Theme.Bubbles) "One page fades into the next. The bubbles stay still." else "One system fades into the next."
    Motion.None -> if (t == Theme.LiteBlue) "Everything changes at once. Shows the whole picture." else "Everything changes at once."
}
/** The chosen theme and each theme's own choices, remembered. */
object Themes {
    private var prefs: SharedPreferences? = null
    var theme by mutableStateOf(Theme.Tiles)
        private set
    var order by mutableStateOf(Order.Newest)
        private set
    var sega by mutableStateOf(Sega.Genesis)
        private set
    private var corners by mutableStateOf(mapOf<Theme, Corners>())
    private var motions by mutableStateOf(mapOf<Theme, Motion>())
    private var backs by mutableStateOf(mapOf<Theme, Back>())
    private var names by mutableStateOf(mapOf<Theme, Names>())
    private var arrows by mutableStateOf(mapOf<Theme, Arrows>())
    private var sides by mutableStateOf(mapOf<Theme, Side>())
    private var lists by mutableStateOf(mapOf<Theme, GameStyle>())
    private var room by mutableStateOf(Room.PC)
    private var monitor by mutableStateOf(Monitor.Video)
    /** Home computer is only there with its pictures (they are not in the app). */
    private var desk by mutableStateOf(false)
    val all: List<Theme> get() = if (desk) Theme.entries else Theme.entries - Theme.Desk
    /** A theme's own game list until the user picks another. */
    // Each theme as the user set it up (2026-12-21): what everybody starts with.
    private fun ownList(t: Theme) = when (t) { Theme.LiteBlue -> GameStyle.Single; Theme.Orbit -> GameStyle.Wheel; Theme.Rail -> GameStyle.Shelf; Theme.Hardware -> GameStyle.Wheel; Theme.Bubbles -> GameStyle.Bubbles; Theme.Boxes -> GameStyle.Boxes; Theme.Tiles -> GameStyle.Tiles; Theme.Blades -> GameStyle.Blade; Theme.Portal -> GameStyle.Gate; Theme.Time -> GameStyle.Flight; Theme.Emotion -> GameStyle.Light; Theme.Desk -> GameStyle.Desk }
    private fun ownBack(t: Theme) = when (t) { Theme.Orbit, Theme.Rail -> Back.Sharp; Theme.Boxes -> Back.Glass; Theme.Tiles -> Back.Aurora; Theme.Hardware, Theme.Bubbles -> Back.Ribbon; else -> Back.Blur }
    private fun ownCorners(t: Theme) = when (t) { Theme.Hardware, Theme.Desk -> Corners.Dark; Theme.Bubbles, Theme.Emotion -> Corners.NoBox; else -> Corners.Clear }
    private fun ownNames(t: Theme) = if (t == Theme.LiteBlue || t == Theme.Tiles) Names.Text else Names.Logo
    private fun ownArrows(t: Theme) = if (t == Theme.Hardware || t == Theme.Tiles || t == Theme.LiteBlue) Arrows.On else Arrows.Off

    // Emotion has no options (user): choosing it changes everything at once, always the same way. (Dev flag "motion=" for tests.)
    fun look(t: Theme = theme) = if (t == Theme.Emotion) Look(t, Corners.NoBox, if (Dev.flags.any { it.startsWith("motion=") }) motions[t] ?: Motion.Full else Motion.Full, Back.Blur, Names.Logo, Arrows.Off, GameStyle.Light, Side.Curved) else Look(t, corners[t] ?: ownCorners(t), motions[t] ?: Motion.Full, if (t == Theme.Portal) Back.Blur else if (t.ownBack) Back.Deep else backs[t] ?: ownBack(t), if (t.logoOnly) Names.Logo else names[t] ?: ownNames(t), arrows[t] ?: ownArrows(t), if (t == Theme.LiteBlue) GameStyle.Single else if (t == Theme.Desk) GameStyle.Desk else lists[t]?.takeIf { it != GameStyle.Desk } ?: ownList(t), sides[t] ?: Side.Curved, room, monitor)

    fun init(ctx: Context) {
        val p = ctx.getSharedPreferences("look", Context.MODE_PRIVATE); prefs = p
        desk = DeskArt.there(ctx)
        theme = all.firstOrNull { it.name == p.getString("theme", null) } ?: Theme.Tiles
        room = Room.entries.firstOrNull { it.name == p.getString("room", null) } ?: Room.PC
        monitor = Monitor.entries.firstOrNull { it.name == p.getString("monitor", null) } ?: Monitor.Video
        order = Order.entries.firstOrNull { it.name == p.getString("order", null) } ?: Order.Newest
        sega = Sega.entries.firstOrNull { it.name == p.getString("sega", null) } ?: Sega.Genesis
        corners = Theme.entries.associateWith { t -> Corners.entries.firstOrNull { it.name == p.getString("corners.${t.name}", null) } ?: ownCorners(t) }
        motions = Theme.entries.associateWith { t -> Motion.entries.firstOrNull { it.name == p.getString("motion.${t.name}", null) } ?: Motion.Full }
        backs = Theme.entries.associateWith { t -> Back.entries.firstOrNull { it.name == p.getString("back.${t.name}", null) } ?: ownBack(t) }
        names = Theme.entries.associateWith { t -> Names.entries.firstOrNull { it.name == p.getString("names.${t.name}", null) } ?: ownNames(t) }
        arrows = Theme.entries.associateWith { t -> Arrows.entries.firstOrNull { it.name == p.getString("arrows.${t.name}", null) } ?: ownArrows(t) }
        sides = Theme.entries.associateWith { t -> Side.entries.firstOrNull { it.name == p.getString("side.${t.name}", null) } ?: Side.Curved }
        lists = Theme.entries.associateWith { t -> GameStyle.entries.firstOrNull { it.name == p.getString("list.${t.name}", null) } ?: ownList(t) }
        // Test switch "theme=Blades": shows a theme without changing the user's choice.
        Dev.flags.firstOrNull { it.startsWith("theme=") }?.let { f -> all.firstOrNull { it.name == f.drop(6) }?.let { theme = it } }
        Dev.flags.firstOrNull { it.startsWith("room=") }?.let { f -> Room.entries.firstOrNull { it.name == f.drop(5) }?.let { room = it } }
        Dev.flags.firstOrNull { it.startsWith("monitor=") }?.let { f -> Monitor.entries.firstOrNull { it.name == f.drop(8) }?.let { monitor = it } }
        // Test switch "back=Ribbon": the same for the background.
        Dev.flags.firstOrNull { it.startsWith("back=") }?.let { f -> Back.entries.firstOrNull { it.name == f.drop(5) }?.let { backs = backs + (theme to it) } }
        // Test switch "list=Steps": the same for the game list.
        Dev.flags.firstOrNull { it.startsWith("list=") }?.let { f -> GameStyle.entries.firstOrNull { it.name == f.drop(5) }?.let { lists = lists + (theme to it) } }
        Dev.flags.firstOrNull { it.startsWith("motion=") }?.let { f -> Motion.entries.firstOrNull { it.name == f.drop(7) }?.let { motions = motions + (theme to it) } }
        // Test switch: what each theme looks like now, to make them the defaults.
        if (Dev.on("dumplook")) { android.util.Log.i("FrontBlueLook", "in use: $theme"); Theme.entries.forEach { android.util.Log.i("FrontBlueLook", look(it).toString()) } }
    }

    /** Emotion could not draw (graphics fault, several times in a row): Tiles until frontBlue starts again; the choice stays. */
    fun stepAside() { if (theme == Theme.Emotion) { theme = Theme.Tiles; Nav.message = "Emotion had a problem, so this is Tiles for now" } }
    fun use(t: Theme) { theme = t; prefs?.edit()?.putString("theme", t.name)?.apply() }
    fun set(t: Theme, c: Corners) { corners = corners + (t to c); prefs?.edit()?.putString("corners.${t.name}", c.name)?.apply() }
    fun set(t: Theme, m: Motion) { motions = motions + (t to m); prefs?.edit()?.putString("motion.${t.name}", m.name)?.apply() }

    fun set(t: Theme, b: Back) { backs = backs + (t to b); prefs?.edit()?.putString("back.${t.name}", b.name)?.apply() }
    fun set(t: Theme, n: Names) { names = names + (t to n); prefs?.edit()?.putString("names.${t.name}", n.name)?.apply() }
    fun set(t: Theme, l: GameStyle) { lists = lists + (t to l); prefs?.edit()?.putString("list.${t.name}", l.name)?.apply() }
    fun set(t: Theme, a: Arrows) { arrows = arrows + (t to a); prefs?.edit()?.putString("arrows.${t.name}", a.name)?.apply() }

    fun use(o: Order) { if (o != order) { order = o; prefs?.edit()?.putString("order", o.name)?.apply(); Library.reorder() } }
    /** Other names and logos: everything with a name painted on it is made again. */
    fun use(s: Sega) { if (s != sega) { sega = s; prefs?.edit()?.putString("sega", s.name)?.apply(); Pics.changed(); if (order == Order.Name) Library.reorder() } }
    fun use(r: Room) { room = r; prefs?.edit()?.putString("room", r.name)?.apply() }
    fun use(m: Monitor) { monitor = m; prefs?.edit()?.putString("monitor", m.name)?.apply() }
    fun set(t: Theme, s: Side) { sides = sides + (t to s); prefs?.edit()?.putString("side.${t.name}", s.name)?.apply() }

    /** The rows of a theme's page: the corner designs, background, system name and arrows (Orbit, Rail), the animations. */
    fun rows(t: Theme = theme): List<Enum<*>> = if (t == Theme.Desk) Room.entries + Monitor.entries + Corners.entries + Motion.entries + Order.entries + Sega.entries else Corners.entries + (if (t == Theme.LiteBlue) emptyList() else if (t == Theme.Portal) Arrows.entries else if (t == Theme.Time || t == Theme.Emotion) emptyList() else if (t.ownBack) Names.entries else if (t == Theme.Tiles) Back.choices else Back.choices + Names.entries + (if (t == Theme.Hardware) Side.entries else Arrows.entries)) + Motion.entries + Order.entries + Sega.entries
    fun pick(i: Int) { when (val r = rows().getOrNull(i)) { is Corners -> set(theme, r); is Back -> set(theme, r); is Names -> set(theme, r); is Arrows -> set(theme, r); is Side -> set(theme, r); is Motion -> set(theme, r); is Order -> use(r); is Sega -> use(r); is Room -> use(r); is Monitor -> use(r) } }
}
/** The look everything below is drawn in: the chosen one, or the one a sample shows. */
val LocalLook = staticCompositionLocalOf { Look(Theme.LiteBlue, Corners.Clear, Motion.Full) }

// ---------------------------------------------------------------- corners

/** A corner of the screen (right, or bottom [left]) in the chosen design. [content] gets the text colour and weight. */
@Composable
internal fun Corner(u: Units, top: Boolean, m: Modifier = Modifier, alpha: () -> Float = { 1f }, left: Boolean = false, content: @Composable (Color, FontWeight) -> Unit) {
    if (Dev.on("nocorners")) return      // for the pictures of the themes page
    val c = LocalLook.current.corners
    Box(Modifier.fillMaxSize().graphicsLayer { this.alpha = alpha() }, contentAlignment = if (top) Alignment.TopEnd else if (left) Alignment.BottomStart else Alignment.BottomEnd) {
        // Emotion is black there, everything else has the app's dark grey.
        val shade = if (LocalLook.current.theme == Theme.Emotion && (Nav.tab == Tab.Systems || u.k < 1f)) Color.Black else C.canvas
        if (c == Corners.NoBox) Box(Modifier.size(u.dp(520f), u.dp(170f)).drawBehind {
            val at = Offset(if (left) 0f else size.width, if (top) 0f else size.height)
            scale(size.width / size.height, 1f, at) {
                drawCircle(Brush.radialGradient(0f to shade.copy(alpha = 0.88f), 1f to shade.copy(alpha = 0f), center = at, radius = size.height), size.height, at)
            }
        })
        val edge = u.dp(28f); val gap = u.dp(26f)
        val box = when (c) {
            Corners.NoBox -> Modifier.padding(start = u.dp(if (left) 40f else 0f), end = u.dp(if (left) 0f else 40f), top = if (top) u.dp(26f) else u.dp(0f), bottom = if (top) u.dp(0f) else u.dp(26f)).height(u.dp(42f))
            Corners.Tab -> {
                val r = u.dp(20f)
                Modifier.height(u.dp(54f)).clip(if (top) RoundedCornerShape(bottomStart = r) else if (left) RoundedCornerShape(topEnd = r) else RoundedCornerShape(topStart = r))
                    .background(C.bar).padding(start = u.dp(24f), end = u.dp(28f))
            }
            else -> {
                Modifier.padding(start = if (left) edge else u.dp(0f), end = if (left) u.dp(0f) else edge, top = if (top) gap else u.dp(0f), bottom = if (top) u.dp(0f) else gap).then(pill(u, c))
            }
        }
        Row(box.then(m), horizontalArrangement = Arrangement.spacedBy(u.dp(12f)), verticalAlignment = Alignment.CenterVertically) {
            content(if (c == Corners.Light) C.bar else Color.White, if (c == Corners.Light || c == Corners.NoBox) FontWeight.SemiBold else FontWeight.Normal)
        }
    }
}

/**
 * A game's name in the same design as the corners, in full: long names get smaller first, then a second line; only an extremely long one ends in "…".
 * [size] = text size of a short name, [maxW] = the widest the whole bubble may get.
 */
@Composable
internal fun TitleBubble(u: Units, name: String, size: Float, maxW: Float, align: TextAlign = TextAlign.Center) {
    val c = LocalLook.current.corners
    val none = c == Corners.NoBox
    val side = if (none) 0f else 20f
    val base = style(u, size, if (c == Corners.Light || none) FontWeight.SemiBold else FontWeight.Normal, if (c == Corners.Light) C.bar else Color.White, shadow = none).copy(textAlign = align)
    val m = androidx.compose.ui.text.rememberTextMeasurer(4)
    val fit = remember(name, size, maxW, u, c, align) {
        val room = u.px(maxW - 2 * side).toInt()
        fun at(s: Float) = base.copy(fontSize = u.sp(s), lineHeight = u.sp(s * 1.2f))
        fun run(s: Float, lines: Int, w: Int) = m.measure(name, at(s), maxLines = lines, overflow = TextOverflow.Ellipsis, constraints = androidx.compose.ui.unit.Constraints(maxWidth = w))
        var s = size; var lines = 1
        while (s > size * 0.75f && run(s, 1, room).hasVisualOverflow) s -= 1f
        if (run(s, 1, room).hasVisualOverflow) { s = size * 0.85f; lines = 2; while (s > 16f && run(s, lines, room).hasVisualOverflow) s -= 1f }
        // As narrow as it can be with the same lines: both lines about equally long.
        var lo = 1; var hi = room
        if (lines > 1) { while (hi - lo > 6) { val mid = (lo + hi) / 2; if (run(s, lines, mid).hasVisualOverflow) lo = mid else hi = mid } }
        val r = run(s, lines, hi)
        val w = (0 until r.lineCount).maxOf { r.getLineRight(it) - r.getLineLeft(it) }
        Triple(at(s), lines, kotlin.math.ceil(w).toInt() + 2)
    }
    val shape = RoundedCornerShape(u.dp(if (c == Corners.Tab) 20f else 21f))
    val box = if (none) Modifier else Modifier.clip(shape)
        .background(when (c) { Corners.Clear -> Color(0x2BFFFFFF); Corners.Light -> Color(0xE0F3F6FA); Corners.Dark -> Color(0xA6101217); Corners.Tab -> C.bar; else -> Color(0xB3101217) })
        .then(when (c) { Corners.Clear -> Modifier.border(u.dp(1f), Color(0x40FFFFFF), shape); Corners.Dark -> Modifier.border(u.dp(1f), Color(0x1FFFFFFF), shape); else -> Modifier })
        .padding(horizontal = u.dp(side), vertical = u.dp(9f))
    Box(box) { BasicText(name, Modifier.width(with(androidx.compose.ui.platform.LocalDensity.current) { fit.third.toDp() }), style = fit.first, maxLines = fit.second, overflow = TextOverflow.Ellipsis) }
}

@Composable
internal fun Heading(u: Units, x: Float, y: Float, t: String) {
    val c = LocalLook.current.corners
    Box(Modifier.offset(x = u.dp(x), y = u.dp(y)).widthIn(max = u.dp(640f)).then(if (c == Corners.NoBox) Modifier.height(u.dp(42f)) else pill(u, c)), contentAlignment = Alignment.CenterStart) {
        CornerText(u, t, if (c == Corners.Light) C.bar else Color.White, if (c == Corners.Light || c == Corners.NoBox) FontWeight.SemiBold else FontWeight.Normal)
    }
}

/** Top left on Recent (a clock whose hand runs back) and Faves (a star), opposite the clock and battery and in the same design. */
@Composable
internal fun TabMark(u: Units, x: Float, y: Float, clock: Boolean) {
    val c = LocalLook.current.corners
    val color = if (c == Corners.Light) C.bar else Color.White
    Box(Modifier.offset(x = u.dp(x), y = u.dp(y)).then(if (c == Corners.NoBox) Modifier.height(u.dp(42f)) else pill(u, c, 10f)), contentAlignment = Alignment.Center) {
        if (!clock) Star(Modifier.size(u.dp(22f))) else Canvas(Modifier.size(u.dp(22f))) {
            val w = u.px(2.4f); val r = size.width / 2 - w; val m = Offset(size.width / 2, size.height / 2)
            // Open ring with an arrow head at its start: "played before".
            drawArc(color, -150f, 300f, false, Offset(m.x - r, m.y - r), Size(2 * r, 2 * r), style = Stroke(w, cap = StrokeCap.Round))
            val a = Offset(m.x - r * 0.866f, m.y - r * 0.5f)
            drawLine(color, a, Offset(a.x, a.y - u.px(5.5f)), w, StrokeCap.Round)
            drawLine(color, a, Offset(a.x + u.px(5.5f), a.y), w, StrokeCap.Round)
            drawLine(color, m, Offset(m.x, m.y - r * 0.55f), w, StrokeCap.Round)
            drawLine(color, m, Offset(m.x + r * 0.42f, m.y + r * 0.24f), w, StrokeCap.Round)
        }
    }
}
/** The rounded box of the corner designs. */
private fun pill(u: Units, c: Corners, side: Float = 18f): Modifier {
    val shape = RoundedCornerShape(u.dp(21f))
    val fill = when (c) { Corners.Clear -> Color(0x2BFFFFFF); Corners.Light -> Color(0xE0F3F6FA); Corners.Dark -> Color(0xA6101217); else -> Color(0xB3101217) }
    return Modifier.height(u.dp(42f)).clip(shape).background(fill)
        .then(when (c) { Corners.Clear -> Modifier.border(u.dp(1f), Color(0x40FFFFFF), shape); Corners.Dark -> Modifier.border(u.dp(1f), Color(0x1FFFFFFF), shape); else -> Modifier })
        .padding(horizontal = u.dp(side))
}

@Composable
internal fun CornerText(u: Units, t: String, color: Color, weight: FontWeight) =
    BasicText(t, style = style(u, 20f, weight, color, shadow = LocalLook.current.corners == Corners.NoBox), maxLines = 1, overflow = TextOverflow.Ellipsis)

/** Battery: a small battery with the number, or a ring (Dots). */
@Composable
internal fun Battery(u: Units, level: Int, color: Color, weight: FontWeight) {
    if (LocalLook.current.corners == Corners.Dots) {
        Canvas(Modifier.size(u.dp(22f))) {
            val w = u.px(3f); val o = Offset(w, w); val s = Size(size.width - 2 * w, size.height - 2 * w)
            drawArc(Color(0x40FFFFFF), 0f, 360f, false, o, s, style = Stroke(w))
            drawArc(if (level <= 15) C.warn else color, -90f, 3.6f * level, false, o, s, style = Stroke(w, cap = StrokeCap.Round))
        }
        return
    }
    Canvas(Modifier.size(u.dp(30f), u.dp(16f))) {
        val sw = u.px(2f)
        drawRoundRect(color, Offset(sw / 2, sw / 2), Size(size.width - u.px(4f) - sw, size.height - sw), CornerRadius(u.px(4f)), style = Stroke(sw))
        drawRoundRect(color, Offset(size.width - u.px(3f), size.height * 0.3f), Size(u.px(3f), size.height * 0.4f), CornerRadius(u.px(1f)))
        val inner = size.width - u.px(4f) - sw * 2 - u.px(4f)
        drawRoundRect(color, Offset(sw + u.px(2f), sw + u.px(2f)), Size(inner * level / 100f, size.height - sw * 2 - u.px(4f)), CornerRadius(u.px(1.5f)))
    }
    CornerText(u, "$level%", color, weight)
}

/** Bottom right on the main screens: which screen this is. */
@Composable
internal fun TabCorner(u: Units, tab: Tab, m: Modifier = Modifier, more: String = "", alpha: () -> Float = { 1f }) {
    val dots = LocalLook.current.corners == Corners.Dots
    Corner(u, top = false, m, alpha) { color, weight ->
        if (dots) Row(horizontalArrangement = Arrangement.spacedBy(u.dp(9f)), verticalAlignment = Alignment.CenterVertically) {
            for (t in Tab.entries) Box(Modifier.size(u.dp(if (t == tab) 22f else 7f), u.dp(7f)).clip(RoundedCornerShape(u.dp(4f)))
                .background(if (t == tab) C.blue else Color(0x59FFFFFF)))
        }
        if (dots) { CornerText(u, tab.label + more, color, weight); return@Corner }
        // The tabs as dots, the one you are on written out in its place: Systems • • • •, then • Recent • • • ...
        for (t in Tab.entries) {
            if (t == tab) CornerText(u, tab.label + more, color, weight)
            else Box(Modifier.size(u.dp(7f)).clip(androidx.compose.foundation.shape.CircleShape).background(color.copy(alpha = 0.42f)))
        }
    }
}

/**
 * Our pictures of two systems have an added edge that only belongs off screen (DS: right, N64: above and below).
 * Where a picture is shown whole, these are framed tighter: how much bigger, and the side that stays put (0 = left).
 */
internal fun framing(id: String, own: Boolean): Pair<Float, Float> = if (own) 1f to 0.5f else when (id) { "ds" -> 1.13f to 0f; "n64" -> 1.48f to 0.5f; else -> 1f to 0.5f }
// ---------------------------------------------------------------- Settings > Themes

/** A small, living copy of liteBlue in [look]: the user moves it (Nav.sample*). */
@Composable
internal fun Sample(u: Units, x: Float, y: Float, w: Float, look: Look, all: List<SystemEntry> = Library.systems) {
    if (all.isEmpty()) return
    val shape = RoundedCornerShape(u.dp(14f))
    val k = w / SCREEN_W
    val small = remember(u, k) { u.scaled(k) }
    Box(Modifier.offset(u.dp(x), u.dp(y)).size(u.dp(w), u.dp(w * 0.75f)).clip(shape).background(C.canvas)) {
        CompositionLocalProvider(LocalLook provides look) { key(look.theme, all.map { it.def.id }) {
            val at = Nav.sampleSys.coerceIn(0, all.size - 1); val e = all[at]
            val enter by animateFloatAsState(if (Nav.sampleOpen) 1f else 0f, look.enter(Nav.sampleOpen), label = "sample")
            SystemsStage(small, all, at, touch = false, zoom = { enter }, go = {})
            TabCorner(small, Tab.Systems, alpha = { if (look.joined) 1f - step01(0f, 0.25f, enter) else 1f })
            if ((Nav.sampleOpen || enter > 0f) && e.games.isNotEmpty()) GameList(small, e.games, e, { Nav.sampleGame }) { enter }
            Status(small)
        } }
        Box(Modifier.fillMaxSize().border(u.dp(1f), C.divider, shape))
    }
}

/** Each theme as a still picture (screenshots; dev flag "nocorners" leaves out the clock). Live samples in a row this small cost frames, and nobody saw them move. */
private fun still(t: Theme) = when (t) { Theme.Tiles -> R.drawable.theme_tiles; Theme.Blades -> R.drawable.theme_blades; Theme.Portal -> R.drawable.theme_portal; Theme.Time -> R.drawable.theme_time; Theme.Emotion -> R.drawable.theme_emotion; Theme.Bubbles -> R.drawable.theme_bubbles; Theme.Boxes -> R.drawable.theme_boxes
    Theme.LiteBlue -> R.drawable.theme_liteblue; Theme.Orbit -> R.drawable.theme_orbit; Theme.Rail -> R.drawable.theme_rail; Theme.Hardware -> R.drawable.theme_hardware; Theme.Desk -> 0 }

/** All stills at the size they are shown, read once per visit. */
@Composable
private fun rememberStills(w: Int, h: Int): Map<Theme, ImageBitmap> {
    val ctx = LocalContext.current; val res = ctx.resources
    val all by produceState(emptyMap<Theme, ImageBitmap>(), w, h) {
        for (t in Themes.all.sortedBy { (it.ordinal - Nav.themeAt).let { d -> minOf(Math.floorMod(d, Themes.all.size), Math.floorMod(-d, Themes.all.size)) } }) withContext(Dispatchers.IO) {
            val o = BitmapFactory.Options().apply { inScaled = false }
            (if (t == Theme.Desk) BitmapFactory.decodeFile(File(DeskArt.dir(ctx), "theme.jpg").path, o) else BitmapFactory.decodeResource(res, still(t), o))?.let { b -> Bitmap.createScaledBitmap(b, w, h, true).asImageBitmap().also { it.prepareToDraw() } }
        }?.let { value = value + (t to it) }
    }
    return all
}

/** Settings > Themes: the themes in a row that goes round, the focused one big in the middle; the chosen one's options below. */
@Composable
internal fun ThemesPage(u: Units) {
    Heading(u, 40f, 26f, "Themes")
    val w = 372f; val top = 76f; val n = Themes.all.size
    val target = remember { mutableIntStateOf(Nav.themeAt) }
    val step = Math.floorMod(Nav.themeAt - target.intValue + n / 2, n) - n / 2        // the short way round
    if (step != 0) target.intValue += step
    val pos = remember { Animatable(target.intValue.toFloat()) }
    LaunchedEffect(target.intValue) { pos.animateTo(target.intValue.toFloat(), spring(dampingRatio = 0.86f, stiffness = 170f, visibilityThreshold = 0.0005f)) }
    fun away(i: Int): Float { val d = i - pos.value; return d - n * floor((d + n / 2f) / n) }
    val mid by remember { derivedStateOf { Math.floorMod(pos.value.roundToInt(), n) } }
    val stills = rememberStills(u.px(w).roundToInt(), u.px(w * 0.75f).roundToInt()); val shape = RoundedCornerShape(u.dp(14f))
    Themes.all.forEachIndexed { i, t -> key(t) {
        val on = Nav.themeRow == 0 && Nav.themeAt == i
        Box(Modifier.zIndex(if (i == mid) 1f else 0f).offset(u.dp((SCREEN_W - w) / 2), u.dp(top)).size(u.dp(w), u.dp(w * 0.75f)).graphicsLayer {
            val d = away(i); val a = abs(d); val c = a.coerceAtMost(1f)
            val s = 1f - 0.28f * c; scaleX = s; scaleY = s
            translationX = (if (d < 0f) -1f else 1f) * (334f * c + 260f * (a - c)) * density * (u.dp(1f).value)
            alpha = (1f - 0.42f * c) * ((1.9f - a) * 2.2f).coerceIn(0f, 1f)
        }) {
            Box(Modifier.fillMaxSize().clip(shape).background(C.panel)) { stills[t]?.let { Image(it, null, Modifier.fillMaxSize(), contentScale = ContentScale.FillBounds) } }
            Box(Modifier.fillMaxSize().border(u.dp(if (on) 3f else 1f), if (on) C.blue else C.divider, shape).clickable(interactionSource = null, indication = null) { if (on) Themes.use(t) else { Nav.themeRow = 0; Nav.themeAt = i } })
        }
        // Its name glides along and is readable in the middle only.
        Box(Modifier.offset(u.dp((SCREEN_W - w) / 2), u.dp(top + w * 0.75f + 8f)).size(u.dp(w), u.dp(58f)).graphicsLayer { val d = away(i); translationX = d * 130f * density * (u.dp(1f).value); alpha = ((0.5f - abs(d)) * 2f).coerceIn(0f, 1f) }) {
            Row(Modifier.align(Alignment.TopCenter), horizontalArrangement = Arrangement.spacedBy(u.dp(14f)), verticalAlignment = Alignment.CenterVertically) {
                BasicText(t.label, style = style(u, 27f, FontWeight.Bold))
                if (Themes.theme == t) Box(Modifier.size(u.dp(76f), u.dp(28f)).clip(RoundedCornerShape(u.dp(14f))).background(C.blue), contentAlignment = Alignment.Center) { BasicText("In use", style = style(u, 16f, FontWeight.SemiBold)) }
            }
            BasicText(t.line, Modifier.align(Alignment.BottomCenter), style = style(u, 18f, color = C.text2))
        }
    } }
    val now = Themes.look()
    // Emotion: nothing to set, choosing it is all (user).
    if (now.theme != Theme.Emotion) SettingRow(u, 438f, "${now.theme.label}: look and animation", (if (now.theme == Theme.Desk) "Room: ${now.room.label}  •  Monitor: ${now.monitor.label}  •  " else "") + "Corners: ${now.corners.label}${(if (now.cards && !now.theme.ownBack) "  •  Background: ${now.back.label}" else "") + (if (now.cards && now.theme != Theme.Tiles && !now.theme.logoOnly) "  •  Name: ${now.names.label}" else "")}  •  Animation: ${motionLabel(now.theme, now.motion)}", "A  Open", Nav.themeRow == 1, x = 40f, w = 880f) {
        if (Nav.themeRow == 1) Nav.openThemeOptions() else Nav.themeRow = 1 }
    if (now.cards && now.theme != Theme.Emotion && now.theme != Theme.Desk) SettingRow(u, 544f, "${now.theme.label}: game list", "${now.list.full}  •  ${now.list.line}", "A  Open", Nav.themeRow == 2, x = 40f, w = 880f) {
        if (Nav.themeRow == 2) Nav.openListOptions() else Nav.themeRow = 2 }
    val a = if (Nav.themeRow > 0) "A  Open" else if (Themes.all.getOrNull(Nav.themeAt) == Themes.theme) "" else "A  Use this theme"
    BasicText((if (a.isEmpty()) "" else "$a        ") + "B  Back", Modifier.offset(x = u.dp(40f), y = u.dp(660f)), style = style(u, 20f, color = C.text2))
}

private const val OPTIONS_H = 562f        // the part of the options list that shows
private const val OPTION_H = 54f
private const val OPTION_STEP = 60f

/** One theme's options. The sample shows the focused option at once; A keeps it. */
@Composable
internal fun ThemeOptionsPage(u: Units) {
    val now = Themes.look()
    val at = Nav.themeOption
    val rows = Themes.rows()
    val r = rows[at.coerceIn(0, rows.size - 1)]
    val shown = when (r) { is Corners -> now.copy(corners = r); is Back -> now.copy(back = r); is Names -> now.copy(names = r); is Arrows -> now.copy(arrows = r); is Side -> now.copy(side = r); is Motion -> now.copy(motion = r); is Room -> now.copy(room = r); is Monitor -> now.copy(monitor = r); else -> now }
    fun used(x: Enum<*>) = x == now.corners || x == now.back || x == now.motion || x == now.room || x == now.monitor || x == Themes.order || x == Themes.sega || (now.cards && (x == now.names || x == now.arrows || x == now.side))
    Heading(u, 40f, 26f, "${now.theme.label}: look and animation")
    // A list that scrolls: the row in focus stays near the middle.
    val tops = remember(rows.size) {
        var y = 0f
        rows.mapIndexed { i, x -> if (i == 0 || rows[i - 1].javaClass != x.javaClass) y += if (i == 0) 34f else 48f; val top = y; y += OPTION_STEP; top }
    }
    val scroll = androidx.compose.foundation.rememberScrollState()
    val first = remember { booleanArrayOf(true) }
    LaunchedEffect(at, rows.size) {
        val to = if (at == 0) 0 else u.px(tops[at.coerceIn(0, rows.size - 1)] + OPTION_H / 2 - OPTIONS_H / 2).roundToInt().coerceAtLeast(0)
        if (first[0]) { first[0] = false; snapshotFlow { scroll.maxValue }.first { it in 1 until Int.MAX_VALUE }; scroll.scrollTo(to) } else scroll.animateScrollTo(to, tween(260, easing = FastOutSlowInEasing))
    }
    Box(Modifier.offset(u.dp(40f), u.dp(82f)).size(u.dp(336f), u.dp(OPTIONS_H)).scrollFade(u, scroll).verticalScroll(scroll)) {
        Box(Modifier.size(u.dp(336f), u.dp(tops.last() + OPTION_H + 8f))) {
            rows.forEachIndexed { i, x ->
                if (i == 0 || rows[i - 1].javaClass != x.javaClass)
                    BasicText(when (x) { is Corners -> "Corners"; is Back -> "Background"; is Names -> "System name"; is Arrows -> "Arrows"; is Side -> "List"; is Order -> "Order of the systems"; is Sega -> "Sega names"; is Room -> "Room"; is Monitor -> "Monitor shows"; else -> "Animation" }, Modifier.offset(u.dp(4f), u.dp(tops[i] - 33f)), style = style(u, 20f, color = C.text2))
                val on = i == at; val inUse = used(x)
                val shape = RoundedCornerShape(u.dp(13f))
                Box(Modifier.offset(u.dp(0f), u.dp(tops[i])).size(u.dp(336f), u.dp(OPTION_H)).clip(shape).background(if (on) C.focus else C.panel)
                    .then(if (on) Modifier.border(u.dp(2f), C.blue, shape) else Modifier)
                    .clickable { if (on) Themes.pick(i) else Nav.focusOption(i) }.padding(horizontal = u.dp(20f)), contentAlignment = Alignment.CenterStart) {
                    BasicText(when (x) { is Corners -> x.label; is Back -> x.label; is Names -> x.label; is Arrows -> x.label; is Side -> x.label; is Motion -> motionLabel(now.theme, x); is Order -> x.label; is Sega -> x.label; is Room -> x.label; is Monitor -> x.label; else -> "" }, Modifier.width(u.dp(255f)),
                        style = style(u, 24f, if (inUse || on) FontWeight.Bold else FontWeight.Normal), maxLines = 1, overflow = TextOverflow.Ellipsis)
                    if (inUse) Tick(u, Modifier.align(Alignment.CenterEnd).size(u.dp(24f)))
                }
            }
        }
    }
    val sx = 400f; val sw = 520f; val sh = sw * 0.75f
    Sample(u, sx, 118f, sw, shown, all = remember(r as? Order, Library.systems) { Nav.sampleList() })
    // Finger: left / right half of the sample = the D-pad.
    for (s in 0..1) Box(Modifier.offset(u.dp(sx + s * sw / 2), u.dp(118f)).size(u.dp(sw / 2), u.dp(sh)).clickable(interactionSource = null, indication = null) { Nav.sampleMove(s * 2 - 1) })
    BasicText(when (r) { is Corners -> r.line; is Back -> r.line; is Names -> r.line; is Arrows -> r.line; is Side -> r.line; is Motion -> motionLine(now.theme, r); is Room -> r.line; is Monitor -> r.line; is Order -> r.line + " The same in every theme."; is Sega -> r.line + " The same in every theme."; else -> "" }, Modifier.offset(u.dp(sx + 4f), u.dp(526f)).width(u.dp(sw - 8f)), style = style(u, 21f).copy(lineHeight = u.sp(28f)))
    BasicText("◀ ▶  Try it        X  ${if (Nav.sampleOpen) "Systems" else "Games"}", Modifier.offset(u.dp(sx + 4f), u.dp(590f)), style = style(u, 20f, color = C.text2))
    BasicText((if (used(r)) "In use" else "A  Use this") + "        B  Back", Modifier.offset(x = u.dp(40f), y = u.dp(660f)), style = style(u, 20f, color = C.text2))
}
