package org.stocklite.launcher

import android.content.Intent
import android.content.IntentFilter
import android.os.BatteryManager
import androidx.compose.animation.Crossfade
import androidx.compose.animation.togetherWith
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animateFloat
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
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.foundation.verticalScroll
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.zIndex
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.util.VelocityTracker
import kotlinx.coroutines.launch
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.first
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.abs
import kotlin.math.roundToInt

internal fun style(u: Units, size: Float, weight: FontWeight = FontWeight.Normal, color: Color = C.text, shadow: Boolean = false) =
    TextStyle(
        fontFamily = Selawik, fontWeight = weight, fontSize = u.sp(size), color = color,
        shadow = if (shadow) Shadow(Color(0xCC000000), Offset(0f, u.px(2f)), u.px(10f)) else null,
    )

@Composable
fun App() {
    val u = LocalUnits.current
    val look = Themes.look()
    androidx.compose.runtime.CompositionLocalProvider(LocalLook provides look) {
    Box(Modifier.fillMaxSize().background(C.canvas)) {
        val systems = Library.systems
        when {
            !Library.ready -> {}
            else -> {
                // The systems screen stays underneath; a game list fades in over it. The system logo sits in the
                // same spot on both, so entering a system only changes the picture and the writing around it.
                val inGames = Nav.screen == Screen.Games
                val enter by androidx.compose.animation.core.animateFloatAsState(if (inGames) 1f else 0f,
                    look.enter(inGames), label = "enter")
                if (look.theme == Theme.Emotion) EmotionUnder(systems)
                SystemsScreen(u, systems) { enter }
                if (systems.isNotEmpty() && (inGames || enter > 0f)) Box(Modifier.fillMaxSize().pointerInput(Unit) { detectTapGestures { } }) {
                    GamesScreen(u, systems[Nav.sys.coerceIn(0, systems.size - 1)]) { enter }
                }
                // Once, over both: it stays where it is while a game list opens. Emotion draws a clock of its own (not in Settings).
                val plain by androidx.compose.animation.core.animateFloatAsState(if (emotionScreen) 0f else 1f, tween(200), label = "clock")
                if (plain > 0f) Box(Modifier.fillMaxSize().graphicsLayer { alpha = plain }) { Status(u) }
            }
        }
        Overlays(u)
        // Files copied over USB while liteBlue is on screen: a cheap look at the folder times now and then.
        LaunchedEffect(Unit) { while (true) { delay(20_000); if (Videos.front) Library.refresh() } }
        Nav.message?.let { msg ->
            LaunchedEffect(msg) { delay(2500); Nav.message = null }
            Box(Modifier.fillMaxSize(), contentAlignment = if (Overlay.high) Alignment.TopCenter else Alignment.BottomCenter) {
                BasicText(msg, Modifier.padding(top = u.dp(96f), bottom = u.dp(if (Overlay.open) 96f else 32f)).clip(RoundedCornerShape(u.dp(12f)))
                    .background(C.panel).padding(horizontal = u.dp(24f), vertical = u.dp(12f)), style = style(u, 20f))
            }
        }
    }
    }
}

@Composable
fun Centered(u: Units, title: String, line: String) {
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        Box(contentAlignment = Alignment.Center) {
            BasicText(title, Modifier.offset(y = u.dp(-24f)), style = style(u, 32f, FontWeight.Bold))
            BasicText(line, Modifier.offset(y = u.dp(24f)), style = style(u, 22f, color = C.text2))
        }
    }
}

// ---------------------------------------------------------------- top bar pieces

/** The time, 12 or 24 hours as set in Android right now (asked every time: frontBlue keeps running while the user changes it). */
internal fun clock(ctx: android.content.Context): String =
    SimpleDateFormat(if (android.text.format.DateFormat.is24HourFormat(ctx)) "HH:mm" else "h:mm", Locale.getDefault()).format(Date())

@Composable
internal fun Status(u: Units) {
    val ctx = LocalContext.current
    var time by remember { mutableStateOf("") }
    var level by remember { mutableIntStateOf(-1) }
    // Android says so when the clock, the time zone or 12 / 24 hours is changed.
    androidx.compose.runtime.DisposableEffect(Unit) {
        val heard = object : android.content.BroadcastReceiver() { override fun onReceive(c: android.content.Context, i: android.content.Intent) { time = clock(ctx) } }
        ctx.registerReceiver(heard, IntentFilter(Intent.ACTION_TIME_CHANGED).apply { addAction(Intent.ACTION_TIMEZONE_CHANGED) })
        onDispose { ctx.unregisterReceiver(heard) }
    }
    LaunchedEffect(Unit) {
        while (true) {
            time = clock(ctx)
            val b = ctx.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
            if (b != null) {
                val l = b.getIntExtra(BatteryManager.EXTRA_LEVEL, -1); val s = b.getIntExtra(BatteryManager.EXTRA_SCALE, 100)
                level = if (l >= 0) l * 100 / s else -1
            }
            delay(60_000L - System.currentTimeMillis() % 60_000L + 50)
        }
    }
    val desk = LocalLook.current.theme == Theme.Desk      // flying into its monitor: the clock steps aside
    if (time.isNotEmpty()) Corner(u, top = true, alpha = { if (desk) 1f - clamp01(Desk.dive.floatValue * 4f) else 1f }) { color, weight ->
        CornerText(u, time, color, weight)
        if (level >= 0) Battery(u, level, color, weight)
    }
}
private val DESK_TABS = setOf(Tab.Systems, Tab.Recent, Tab.Faves)
// ---------------------------------------------------------------- systems

// Full-screen system picture (art/systems/<id>.*, 4:3, subject on the left), a wide soft grey shade from the right,
// and the white system logo (art/logos/<id>.*) at 76% across / 69% down. All put there by the installer.
internal const val SCREEN_W = 960f
internal const val SCREEN_H = 720f
internal const val LOGO_W = 300f        // logo box (logo fitted inside, centred)
internal const val LOGO_H = 116f
private const val LOGO_CX = 730f
private const val LOGO_CY = 497f
private const val SCENE_TURN = 26f     // degrees the scene (picture + logo) is turned one system away
private const val SCENE_SLIDE = 0.06f  // picture shift one system away, share of the screen width
private const val SCENE_CAMERA = 5.5f    // perspective (smaller = stronger)
internal const val ART_OVERSCAN = 1.5f // the picture is bigger than the screen: turning never shows its edges
private const val LOGO_FADE = 0.45f   // a logo is visible only while its scene is this close to the middle
internal fun ease(x: Float) = x * x * (3f - 2f * x)   // smoothstep
private const val LOGO_FRONT = 0.10f   // extra logo shift = it floats in front of the picture (parallax)

/** Two pictures on top of each other: the one ahead fades in over the one being left, which stays whole until covered. */
internal fun crossfade(x: Float, dir: Int) = if (abs(x) >= 1f) 0f else if (x * dir > 0f) ease(1f - abs(x)) else 1f

/**
 * A full-screen picture that belongs to one system or game, [x] steps away. The theme's own animation turns the whole
 * scene in 3D (needs a picture bigger than the screen); the other two show the whole picture and only fade or cut.
 */
private fun androidx.compose.ui.graphics.GraphicsLayerScope.sceneBack(look: Look, u: Units, x: Float, dir: Int, zoom: Float = 0f) {
    alpha = crossfade(x, dir)
    if (!look.full) return
    val dd = x.coerceIn(-1.5f, 1.5f); val a = abs(dd).coerceAtMost(1f)
    cameraDistance = SCENE_CAMERA * density * u.k
    rotationY = -dd * SCENE_TURN; translationX = dd * size.width * SCENE_SLIDE
    val s = (ART_OVERSCAN + 0.04f * a) * (1f + ENTER_ZOOM * zoom)      // entering a system: the picture grows (flying in)
    scaleX = s; scaleY = s
}
// 116 deg soft shade in our grey over the art: (position along the gradient line, opacity), from the style guide.
private val SHADE = listOf(0f to 0f, 0.20f to 0f, 0.40f to 0.20f, 0.50f to 0.44f, 0.58f to 0.68f, 0.67f to 0.85f, 0.75f to 0.91f, 1f to 0.91f)

internal fun Modifier.shadeAt(strength: Float) = graphicsLayer { alpha = strength }.systemShade()

/** The grey diagonal shade behind the logo (right side), the same on the systems screen and in game lists. */
private fun Modifier.systemShade() = drawBehind {
    val a = Math.toRadians(116.0); val dx = Math.sin(a).toFloat(); val dy = -Math.cos(a).toFloat()
    val half = (abs(size.width * dx) + abs(size.height * dy)) / 2
    val c = Offset(size.width / 2, size.height / 2)
    drawRect(Brush.linearGradient(*SHADE.map { (p, o) -> p to C.canvas.copy(alpha = o) }.toTypedArray(),
        start = c - Offset(dx * half, dy * half), end = c + Offset(dx * half, dy * half)))
}

@Composable
fun SystemsScreen(u: Units, systems: List<SystemEntry>, zoom: () -> Float = { 0f }) {
    val v = Nav.sys.coerceIn(0, (systems.size - 1).coerceAtLeast(0))
    Box(Modifier.fillMaxSize()) {
        // Changing tab: the new one slides in a little from the side it comes from while the old one slides away (R1 = from the right).
        val motion = LocalLook.current.motion; val desk = LocalLook.current.theme == Theme.Desk
        androidx.compose.animation.AnimatedContent(Nav.tab, Modifier.fillMaxSize(), label = "tab", transitionSpec = {
            val dir = Nav.tabDir
            // Home computer: the desk stays, only what stands on it changes.
            if (desk && initialState in DESK_TABS && targetState in DESK_TABS && motion != Motion.None) androidx.compose.animation.fadeIn(tween(260)) togetherWith androidx.compose.animation.ExitTransition.KeepUntilTransitionsFinished
            else when (motion) {
                Motion.None -> androidx.compose.animation.EnterTransition.None togetherWith androidx.compose.animation.ExitTransition.None
                Motion.Fade -> androidx.compose.animation.fadeIn(tween(200)) togetherWith androidx.compose.animation.fadeOut(tween(160))
                Motion.Full -> (androidx.compose.animation.slideInHorizontally(tween(260, easing = FastOutSlowInEasing)) { it * dir / 5 } + androidx.compose.animation.fadeIn(tween(200, 40))) togetherWith
                    (androidx.compose.animation.slideOutHorizontally(tween(260, easing = FastOutSlowInEasing)) { -it * dir / 5 } + androidx.compose.animation.fadeOut(tween(150)))
            }
        }) { tab ->
            when (tab) {
                Tab.Recent -> RecentTab(u)
                Tab.Faves -> FavesTab(u)
                Tab.Apps -> if (LocalLook.current.theme == Theme.Emotion) EmotionApps(u) else AppsTab(u)
                Tab.Settings -> SettingsTab(u)
                // No games at all (none yet, or the card is out): the other tabs still work.
                Tab.Systems -> if (systems.isEmpty()) Centered(u, "No games yet", if (Setup.patched) "Put them in the ROMs folder on your SD card. They show up here by themselves." else "Settings > Games and emulators finds them.")
                    else SystemsStage(u, systems, v, touch = true, zoom = zoom) { Nav.sys = it }
            }
        }
        // Portal, Time machine, Emotion: the game list lies over this screen without a background of its own, so the tab name has to step aside.
        val joined = LocalLook.current.joined
        // No tab bar: the current tab's name sits bottom right (L1/R1 or a tap switch it).
        // Only the name: a count (Faves 12 / 140) made the corner too long with the dots (user).
        // Emotion: no names on the screen; a finger down there still turns the page.
        if (emotionScreen) Box(Modifier.align(Alignment.BottomEnd).size(u.dp(300f), u.dp(80f)).pointerInput(Unit) { detectTapGestures { Nav.turnTab(1) } })
        else if (!Nav.details) TabCorner(u, Nav.tab, Modifier.pointerInput(Unit) { detectTapGestures { Nav.turnTab(1) } }, alpha = { (if (joined) 1f - step01(0f, 0.25f, zoom()) else 1f) * (1f - clamp01(Desk.dive.floatValue * 4f)) })
    }
}

/** The systems, moving to system [v] in the current look. With [touch], fingers work too ([go] = move there). */
@Composable
internal fun SystemsStage(u: Units, systems: List<SystemEntry>, v: Int, touch: Boolean, zoom: () -> Float = { 0f }, go: (Int) -> Unit) {
    val ctx = LocalContext.current
    val look = LocalLook.current
    val artDir = remember { ctx.getExternalFilesDir("art")?.let { File(it, "systems") } }
    if (look.theme == Theme.Hardware) { HardwareStage(u, systems, v, touch, artDir, zoom, go); return }
    if (look.theme == Theme.Bubbles) { BubbleStage(u, systems, v, touch, artDir, zoom, go); return }
    if (look.theme == Theme.Boxes) { BoxesStage(u, systems, v, touch, artDir, zoom, go); return }
    if (look.theme == Theme.Tiles) { TilesStage(u, systems, v, touch, artDir, zoom, go); return }
    if (look.theme == Theme.Blades) { BladesStage(u, systems, v, touch, artDir, zoom, go); return }
    if (look.theme == Theme.Portal) { PortalStage(u, systems, v, touch, artDir, zoom, go); return }
    if (look.theme == Theme.Emotion) { EmotionStage(u, systems, v, touch, artDir, zoom, go); return }
    if (look.theme == Theme.Desk) { DeskStage(u, systems, v, touch, artDir, go); return }
    if (look.theme == Theme.Time) { TimeStage(u, systems, v, touch, artDir, zoom, go); return }
    if (look.cards) { Carousel(u, systems, v, touch, artDir, zoom, go); return }
    val logoDir = remember { artDir?.parentFile?.let { File(it, "logos") } }
    // The animated position is read only while drawing (graphicsLayer lambdas), so moving never rebuilds the
    // screen. No wrap-around: systems run from the newest (first) to the oldest (last) and stop at both ends.
    val n = systems.size
    val pos = remember { Animatable(v.toFloat()) }
    val drag = remember { mutableFloatStateOf(0f) }
    var dragging by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    val stepPx = u.px(SCREEN_W) * 0.5f       // finger: half a screen = one system
    LaunchedEffect(v) { if (!dragging) pos.animateTo(v.toFloat(), look.systemMove) }
    val still = look.motion == Motion.None
    val at: () -> Float = remember(still) { { (pos.value + drag.floatValue).let { if (still) it.roundToInt().toFloat() else it } } }
    // Direction of travel (+1 = towards older systems): the picture ahead fades in on top of the one behind.
    val dir = remember { mutableIntStateOf(1) }
    val lastV = remember { mutableIntStateOf(v) }
    if (v != lastV.intValue) { dir.intValue = if (v > lastV.intValue) 1 else -1; lastV.intValue = v }
    // Which systems are drawn follows the MOVING position (holding a direction can run ahead of the animation),
    // recomposed only when it crosses a whole system.
    val base by remember(at) { androidx.compose.runtime.derivedStateOf { kotlin.math.floor(at()).toInt() } }
    val now = androidx.compose.runtime.rememberUpdatedState(v)
    fun goTo(i: Int) = go(i.coerceIn(0, n - 1))

    Box(Modifier.fillMaxSize().clipToBounds().then(if (!touch) Modifier else Modifier        .pointerInput(n, look) {
            val vt = VelocityTracker()
            detectHorizontalDragGestures(
                onDragStart = { vt.resetTracking(); dragging = true },
                onHorizontalDrag = { change, dx ->
                    vt.addPosition(change.uptimeMillis, change.position)
                    // Past either end the scene only gives a little (rubber band).
                    val over = (pos.value + drag.floatValue - dx / stepPx).let { if (it < 0f) it * 0.3f else if (it > n - 1f) n - 1f + (it - n + 1f) * 0.3f else it }
                    if (dx != 0f) dir.intValue = if (dx < 0f) 1 else -1
                    drag.floatValue = over - pos.value
                    goTo(at().roundToInt())
                },
                onDragEnd = {
                    val sp = vt.calculateVelocity().x / stepPx
                    val end = (at() - sp * 0.12f).roundToInt().coerceIn(0, n - 1)
                    scope.launch {
                        pos.snapTo(at()); drag.floatValue = 0f; dragging = false
                        goTo(end)
                        pos.animateTo(end.toFloat(), look.systemMove)
                    }
                },
                onDragCancel = {
                    scope.launch {
                        pos.snapTo(at()); drag.floatValue = 0f; dragging = false
                        pos.animateTo(now.value.toFloat(), look.systemMove)
                    }
                },
            )
        }
        .pointerInput(n, look) {
            // Tap: left edge = previous, right edge = next, anywhere else opens the system.
            detectTapGestures(onLongPress = { systems.getOrNull(now.value)?.let { CorePick.open(it.def) } }) { o ->
                val x = o.x / u.pxPerUnit
                val (left, right) = SCREEN_W * 0.18f to SCREEN_W * 0.93f
                when {
                    x < left -> goTo(now.value - 1)
                    x > right -> goTo(now.value + 1)
                    else -> Nav.open(now.value)
                }
            }
        })) {
        // Pictures: the one ahead (direction of travel) fades in on top while the scene turns; the one behind stays
        // opaque underneath until covered, so the screen never shows a gap or a hard cut, also while a button is held.
        val ahead = if (dir.intValue > 0) base + 1 else base
        for (i in (minOf(base, v) - 2).coerceAtLeast(0)..(maxOf(base + 1, v) + 2).coerceAtMost(n - 1)) {
            val entry = systems[i]
            key(i) { Box(Modifier.zIndex(if (i == ahead) -1f else -2f)   /* always under the shade + logos (z 0) */) { SystemArt(u, entry, artDir, centre = i == v, dir = { dir.intValue }, zoom = zoom) { i - at() } } }
        }
        // The grey shade, the same for every system (drawn once, never moves).
        if (!Dev.on("noshade")) Box(Modifier.fillMaxSize().systemShade())
        for (i in (minOf(base, v) - 2).coerceAtLeast(0)..(maxOf(base + 1, v) + 2).coerceAtMost(n - 1)) {
            val entry = systems[i]
            key("logo$i") { SystemLogo(u, entry, logoDir, centre = i == v, note = if (entry.def.id in Bios.without) "BIOS missing" else null) { i - at() } }
        }
    }
}

@Composable
private fun SystemArt(u: Units, entry: SystemEntry, artDir: File?, centre: Boolean, dir: () -> Int, zoom: () -> Float = { 0f }, d: () -> Float) {
    val artFile = remember(entry.def.id, Pics.version) { Art.system(artDir, entry.def.id) }
    val look = LocalLook.current
    val art by rememberPic(artFile, u.px(SCREEN_W * ART_OVERSCAN / u.fine).roundToInt(),
        u.px(SCREEN_H * ART_OVERSCAN / u.fine).roundToInt())   // the size it is really shown at: one picture dot = one screen dot
    // Start-up is "done" when the centre picture is on screen: tell Android (am start -W / logcat).
    if (centre && !Startup.reported && (art != null || artFile == null)) {
        val act = LocalContext.current as? android.app.Activity
        LaunchedEffect(Unit) { androidx.compose.runtime.withFrameNanos { }; Startup.report(act) }
    }
    val frame = remember(artFile) { framing(entry.def.id, Art.isOwn(artDir, entry.def.id)) }
    val low = look.full && entry.def.id == "vectrex" && artFile?.path?.contains("/mine/") != true
    if (Dev.on("noart")) return
    val pic = art
    if (pic == null && artFile != null) return     // still loading
    if (pic == null) {
        // No picture for this system (yet): a plain dark fill that crossfades like a picture would.
        Box(Modifier.fillMaxSize().graphicsLayer { alpha = crossfade(d(), dir()) }.background(C.canvas))
        return
    }
    // The picture and its logo are ONE scene (same turn, same camera); the logo sits a little in front.
    Image(pic, null, Modifier.fillMaxSize().graphicsLayer {
        if (!look.full) { scaleX = frame.first; scaleY = frame.first; transformOrigin = androidx.compose.ui.graphics.TransformOrigin(frame.second, 0.5f) }
        sceneBack(look, u, d(), dir(), zoom = zoom())
        // The Vectrex hero's head is at the top of his picture: at rest it comes down into view (never while the scene turns).
        if (low) { val r = (1f - kotlin.math.abs(d()) * 2.5f).coerceIn(0f, 1f); translationY += size.height * 0.2f * r * r * (3f - 2f * r) }
    }, contentScale = ContentScale.Crop)
}
@Composable
private fun SystemLogo(u: Units, entry: SystemEntry, logoDir: File?, centre: Boolean, shadow: Boolean = true, note: String? = null, fade: () -> Float = { 1f }, d: () -> Float) {
    val logoFile = remember(entry.def.id, Pics.version) { Pics.find(logoDir, entry.def.id) }
    val look = LocalLook.current
    val logo by rememberPic(logoFile, u.px(LOGO_W / u.fine).roundToInt(), u.px(LOGO_H / u.fine).roundToInt())
    // Full-screen layer turned exactly like its picture (same pivot, angle and camera), so the logo sits IN the
    // same 3D scene; it shifts a little more than the picture, which puts it in front. Nothing moves at rest.
    Box(Modifier.fillMaxSize().graphicsLayer { sceneFront(look, u, d()); alpha *= fade() }) {
      Box(Modifier.offset(u.dp(LOGO_CX - LOGO_W / 2), u.dp(LOGO_CY - LOGO_H / 2)).size(u.dp(LOGO_W), u.dp(LOGO_H + 40f))) {
        val box = Modifier.size(u.dp(LOGO_W), u.dp(LOGO_H))
        val lg = logo
        if (lg != null && !Dev.on("notext")) {
            if (shadow) Image(lg, null, box.offset(u.dp(2f), u.dp(5f)).blur(u.dp(10f), androidx.compose.ui.draw.BlurredEdgeTreatment.Unbounded),
                contentScale = ContentScale.Fit, colorFilter = androidx.compose.ui.graphics.ColorFilter.tint(Color.Black), alpha = 0.7f)
            Image(lg, null, box, contentScale = ContentScale.Fit)
        } else if (!Dev.on("notext")) Box(box, contentAlignment = Alignment.Center) {
            BasicText(entry.def.name, style = style(u, 46f, FontWeight.Bold, shadow = true).copy(textAlign = TextAlign.Center, lineHeight = u.sp(52f)))
        }
        note?.let { BasicText(it, Modifier.offset(y = u.dp(LOGO_H + 12f)).width(u.dp(LOGO_W)), style = style(u, 18f, color = C.text2, shadow = true).copy(textAlign = TextAlign.Center)) }
      }
}
}

// ---------------------------------------------------------------- games

// Scraped media per game, in <app files>/media/<system id>/<kind>/<ROM file name>.<ext> (kinds as ScreenScraper /
// NeoStation: fanarts = background, box2d = cover, videos = short clip).
private const val SIDE_CX = 290f              // cover/video centre (left side); the system logo stays on the right
private const val SIDE_CY = 330f

/** Where the cover and the video sit, and how big they get. */
private class Place(val cx: Float, val cy: Float, val coverW: Float, val coverH: Float, val videoW: Float, val videoH: Float)
/** A system's game list: on the left, the system logo on the right. */
private val LIST_PLACE = Place(SIDE_CX, SIDE_CY, 400f, 460f, 500f, 440f)
/** Faves: big, in the middle; no logo and no shade, so it can't be mistaken for a system's list. */
private val FAVES_PLACE = Place(SCREEN_W / 2, SCREEN_H / 2, 480f, 540f, 600f, 520f)
private const val ENTER_ZOOM = 0.20f           // the system picture zooms this much while entering / leaving
private const val ENTER_SLIDE = 70f            // cover/video and name slide in from the left by this much
internal const val BACK_DIM = 0.30f
private const val LONG_JUMP = 3                // further than this (letter jump): snap, then animate the last step
internal class GameFiles(val back: File?, val cover: File?, val video: File?)

/** A game's details (from the scraper's info/<ROM name>.json), null = none saved. */
internal class GameInfo(val name: String?, val year: String?, val genre: String?, val players: String?,
                       val developer: String?, val publisher: String?, val rating: Float?, val description: String?)

internal fun infoOf(mediaRoot: File?, e: SystemEntry, g: Game): GameInfo? = try {
    val f = File(File(File(mediaRoot ?: throw java.io.IOException(), e.def.media), "info"), artBase(g.path) + ".json")
    if (!f.isFile) null else Art.readInfo(f).let { o ->
        fun t(k: String) = o.optString(k).takeIf { it.isNotBlank() }
        GameInfo(t("name"), t("year"), t("genre"), t("players"), t("developer"), t("publisher"), t("rating")?.toFloatOrNull(), t("description"))
    }
} catch (e: Exception) { null }

internal fun filesOf(mediaRoot: File?, e: SystemEntry, g: Game): GameFiles {
    val base = artBase(g.path)
    val m = mediaRoot?.let { File(it, e.def.media) }
    return GameFiles(
        Pics.find(m?.let { File(it, "fanarts") }, base) ?: g.app?.let { Pics.find(mediaRoot?.parentFile?.let { f -> File(f, "art/systems") }, "x-$it") },      // an app: its icon in front of its colours       // none: plain dark grey, never the system's picture
        Pics.find(m?.let { File(it, "box2d") }, base),
        m?.let { File(File(it, "videos"), "$base.mp4") }?.takeIf { it.isFile },
    )
}

/**
 * A wheel: the selected game always sits in the middle and the list loops (Z above A). Background (fanart) and
 * cover move like the systems screen, turned up/down instead of sideways. D-pad right = the game's video.
 * Shared by a system's game list and the Faves tab ([corner] = with the label bottom right, [asList] = with logo and shade, cover on the left).
 */
@Composable
internal fun GameBrowser(u: Units, games: List<Game>, entryOf: (Int) -> SystemEntry, focus: () -> Int, title: (Int) -> String,
                        corner: Boolean = true, asList: Boolean = corner, fade: () -> Float = { 1f }) {
    val ctx = LocalContext.current
    val look = LocalLook.current
    val place = if (asList) LIST_PLACE else FAVES_PLACE
    val artDir = remember { ctx.getExternalFilesDir("art")?.let { File(it, "systems") } }
    val logoDir = remember { artDir?.parentFile?.let { File(it, "logos") } }
    val mediaRoot = remember { ctx.getExternalFilesDir("media") }
    val n = games.size
    fun wrap(i: Int) = Math.floorMod(i, n)

    // Virtual position: grows past the end instead of jumping back, so a wrap moves one step like any other.
    val f = focus().coerceIn(0, n - 1)
    val target = remember(games) { mutableIntStateOf(f) }
    val dir = remember(games) { mutableIntStateOf(1) }
    val pos = remember(games) { Animatable(f.toFloat()) }
    val scope = rememberCoroutineScope()
    if (wrap(target.intValue) != f) {
        var dl = f - wrap(target.intValue)
        if (dl > n / 2) dl -= n
        if (dl < -(n - 1) / 2) dl += n
        dir.intValue = if (dl > 0) 1 else -1
        target.intValue += dl
        if (abs(dl) > LONG_JUMP) { val t = target.intValue; scope.launch { pos.snapTo((t - dir.intValue).toFloat()) } }
    }
    val v = target.intValue
    // The game being left (for video mode: only it and the target are drawn, never the games slid past).
    val prevV = remember(games) { mutableIntStateOf(v) }
    val lastV = remember(games) { mutableIntStateOf(v) }
    if (lastV.intValue != v) { prevV.intValue = lastV.intValue; lastV.intValue = v }
    LaunchedEffect(games, v) { pos.animateTo(v.toFloat(), look.gameMove) }
    val base by remember(games) { androidx.compose.runtime.derivedStateOf { kotlin.math.floor(pos.value).toInt() } }
    val files = remember(games, Pics.version) { HashMap<Int, GameFiles>() }
    fun filesAt(i: Int) = files.getOrPut(wrap(i)) { filesOf(mediaRoot, entryOf(wrap(i)), games[wrap(i)]) }
    // Games drawn: around the moving position and around the target (holding a direction runs ahead).
    val drawn = (listOf(base, base + 1, v - 1, v, v + 1)).distinct().sorted()
    val ahead = if (dir.intValue > 0) base + 1 else base
    // Video mode (D-pad right): each video belongs to one game (virtual index) and turns with it. Moving on starts
    // the arriving game's clip at once, while the leaving one stays drawn until it has faded out = video to video.
    // At most 2 players: holding a direction drops the older one. A game's cover stays under its clip until the
    // clip's first frame has faded in.
    val vids = remember(games) { androidx.compose.runtime.mutableStateListOf<Int>() }
    val ready = remember(games) { androidx.compose.runtime.mutableStateMapOf<Int, Boolean>() }
    LaunchedEffect(games, v, Nav.page) {
        if (Nav.page == 1 && filesAt(v).video != null) { if (v !in vids) vids.add(v) }
        else { vids.remove(v); ready.remove(v) }               // D-pad left: back to the cover at once
        while (vids.size > 2) { val old = vids.first { it != v }; vids.remove(old); ready.remove(old) }
    }
    Box(Modifier.fillMaxSize().clipToBounds().graphicsLayer { alpha = ease(((fade() - 0.15f) / 0.85f).coerceIn(0f, 1f)) }.background(C.canvas)) {
        for (i in drawn) key(i) {
            Box(Modifier.zIndex(if (i == ahead) -1f else -2f)) { GameBack(u, filesAt(i), dir = { dir.intValue }) { i - pos.value } }
        }
        if (asList) Box(Modifier.fillMaxSize().graphicsLayer { alpha = 0.5f }.systemShade())      // systems screen's shade, half as strong, under the logo
    }
    for (i in drawn) key("cover$i") {
        // Video mode: a game with a clip never shows its cover (video to video); the clip fades in once ready.
        val asVideo = filesAt(i).video != null && ((Nav.page == 1 && (i in vids || i == v)) || ready[i] == true)
        // Video mode: games slid past on a letter jump show nothing (no covers flashing between two clips).
        val passing = Nav.page == 1 && i != v && i != prevV.intValue
        if (!asVideo && !passing && !Nav.details) GameCover(u, place, filesAt(i), fade) { i - pos.value }
    }
    if (asList) StillLogo(u, entryOf(f).def, logoDir)
    for (vi in vids.toList()) key("video$vi") {
        val file = filesAt(vi).video
        if (file != null && !Nav.details) GameVideo(u, place, file, fade, onReady = { if (vi in vids) ready[vi] = true }) { vi - pos.value }
        if (vi != v) LaunchedEffect(vi) {
            snapshotFlow { abs(vi - pos.value) }.first { it > LOGO_FADE }
            if (vi != target.intValue) { vids.remove(vi); ready.remove(vi) }
        }
    }
    JumpLetter(u)
    if (Nav.details) { val gi = wrap(v); GameDetails(u, games[gi], entryOf(gi), filesAt(v), mediaRoot); return }
    // Under the cover: the selected game's name, in the same design as the corners.
    Box(Modifier.fillMaxSize().padding(bottom = u.dp(26f)).graphicsLayer { alpha = fade(); if (look.full) translationX = -(1f - fade()) * u.px(ENTER_SLIDE) }, contentAlignment = Alignment.BottomStart) {
        Box(Modifier.offset(x = u.dp(place.cx - 250f)).width(u.dp(500f)), contentAlignment = Alignment.BottomCenter) { TitleBubble(u, games[f].name, 20f, 500f) }
    }

    // Bottom right: what this list is and where you are in it, in the clock's style.
    // (Faves: the tab name already sits there.)
    if (corner) Corner(u, top = false, alpha = fade) { color, weight -> CornerText(u, "${title(f)}   ${f + 1} / $n", color, weight) }
}
@Composable
private fun GameBack(u: Units, f: GameFiles, dir: () -> Int, d: () -> Float) {
    val look = LocalLook.current
    // No background: plain dark grey, fading in over the game being left just like a picture does.
    if (f.back == null) {
        Box(Modifier.fillMaxSize().graphicsLayer { alpha = crossfade(d(), dir()) }.background(C.canvas))
        return
    }
    val back by rememberPic(f.back, u.px(SCREEN_W / u.fine).roundToInt(), u.px(SCREEN_H / u.fine).roundToInt(), dim = BACK_DIM)
    val pic = back ?: return
    Image(pic, null, Modifier.fillMaxSize().graphicsLayer { sceneBack(look, u, d(), dir()) }, contentScale = ContentScale.Crop)
}
/** The cover, on the left; in the same 3D scene as its background, a little in front (like the system logo). */
@Composable
private fun GameCover(u: Units, at: Place, f: GameFiles, fade: () -> Float, d: () -> Float) {
    val look = LocalLook.current
    val cover by rememberPic(f.cover, u.px(at.coverW / u.fine).roundToInt(), u.px(at.coverH / u.fine).roundToInt())
    val c = cover ?: return
    val k = minOf(at.coverW / c.width, at.coverH / c.height)
    val w = c.width * k; val h = c.height * k
    Box(Modifier.fillMaxSize().graphicsLayer { sceneFront(look, u, d(), fade()) }) {
        Image(c, null, Modifier.offset(u.dp(at.cx - w / 2), u.dp(at.cy - h / 2)).size(u.dp(w), u.dp(h))
            .clip(RoundedCornerShape(u.dp(6f))), contentScale = ContentScale.Fit)
    }
}

/** A layer in front of the picture, moving like the systems screen's logo (same turn, a little more shift). */
private fun androidx.compose.ui.graphics.GraphicsLayerScope.sceneFront(look: Look, u: Units, d: Float, fade: Float = 1f) {
    val dd = d.coerceIn(-1.5f, 1.5f); val a = abs(dd).coerceAtMost(1f)
    // Never two on top of each other: the old one is gone before the new one starts to appear.
    alpha = ease(((LOGO_FADE - abs(dd)) / LOGO_FADE).coerceIn(0f, 1f)) * fade
    if (!look.full) return
    cameraDistance = SCENE_CAMERA * density * u.k
    rotationY = -dd * SCENE_TURN; translationX = dd * size.width * (SCENE_SLIDE + LOGO_FRONT)
    val s = 1f + 0.04f * a
    scaleX = s; scaleY = s
    translationX += -(1f - fade) * ENTER_SLIDE * size.width / SCREEN_W
}
/** The system logo, still, where the systems screen has it (game lists: it never moves, no shadow needed). */
@Composable
internal fun StillLogo(u: Units, def: SystemDef, logoDir: File?) {
    val logoFile = remember(def.id, Pics.version) { Pics.find(logoDir, def.id) }
    val logo by rememberPic(logoFile, u.px(LOGO_W / u.fine).roundToInt(), u.px(LOGO_H / u.fine).roundToInt())
    val box = Modifier.offset(u.dp(LOGO_CX - LOGO_W / 2), u.dp(LOGO_CY - LOGO_H / 2)).size(u.dp(LOGO_W), u.dp(LOGO_H))
    val lg = logo
    if (lg != null) {
        Image(lg, null, box.offset(u.dp(2f), u.dp(5f)).blur(u.dp(10f), androidx.compose.ui.draw.BlurredEdgeTreatment.Unbounded),
            contentScale = ContentScale.Fit, colorFilter = androidx.compose.ui.graphics.ColorFilter.tint(Color.Black), alpha = 0.7f)
        Image(lg, null, box, contentScale = ContentScale.Fit)
    } else if (logoFile == null) Box(box, contentAlignment = Alignment.Center) {
        BasicText(def.name, style = style(u, 46f, FontWeight.Bold, shadow = true).copy(textAlign = TextAlign.Center, lineHeight = u.sp(52f)))
    }
}

/** The running game clips, told directly (not through Compose, which stops drawing in the background) to pause / resume. */
object Videos {
    @Volatile var front = true
        private set
    val players = mutableListOf<(Boolean) -> Unit>()
    fun setFront(on: Boolean) { front = on; players.toList().forEach { it(on) } }
    /** All players live on this thread, one after the other: closing a clip takes about 70 ms, opening one 10 (a frame at 120 Hz: 8). */
    val thread by lazy { android.os.Handler(android.os.HandlerThread("clips").apply { start() }.looper) }
}

/** One running clip. Called from the main thread; the player itself is only touched on [Videos.thread], its callbacks come there too. */
private class ClipPlayer(val file: File, val sound: Boolean, val onShape: (Float) -> Unit, val onFrame: () -> Unit) {
    private val main = android.os.Handler(android.os.Looper.getMainLooper())
    @Volatile private var gone = false
    private var mp: android.media.MediaPlayer? = null
    private var surface: android.view.Surface? = null
    private var prepared = false
    // Only plays while liteBlue is in front (a game or app on top pauses it, coming back resumes it).
    private val onFront: (Boolean) -> Unit = { front -> Videos.thread.post { if (prepared && !gone) runCatching { if (front) mp?.start() else mp?.pause() } } }
    init { Videos.players.add(onFront) }

    private fun tell(f: () -> Unit) { main.post { if (!gone) f() } }

    fun open(st: android.graphics.SurfaceTexture) {
        Videos.thread.post {
            if (!gone) runCatching {
                val p = android.media.MediaPlayer(); mp = p
                val s = android.view.Surface(st); surface = s
                p.setSurface(s)
                p.setDataSource(file.path)
                p.isLooping = true
                if (!sound) p.setVolume(0f, 0f)
                p.setOnVideoSizeChangedListener { _, vw, vh -> if (vw > 0 && vh > 0) tell { onShape(vw.toFloat() / vh) } }
                p.setOnInfoListener { _, what, _ -> if (what == android.media.MediaPlayer.MEDIA_INFO_VIDEO_RENDERING_START) tell(onFrame); false }
                p.setOnErrorListener { _, _, _ -> true }
                p.setOnPreparedListener { prepared = true; if (Videos.front && !gone) runCatching { it.start() } }
                p.prepareAsync()
            }
        }
    }

    fun close() {
        if (gone) return
        gone = true
        Videos.players.remove(onFront)
        Videos.thread.post { runCatching { mp?.release() }; mp = null; runCatching { surface?.release() }; surface = null }
    }
}

/**
 * The game's clip, looping, centred on the right. Drawn through the GPU (TextureView), like NeoStation: a
 * SurfaceView/VideoView goes straight to the display hardware, which shows it washed out on this chip.
 */
@Composable
private fun GameVideo(u: Units, at: Place, file: File, fade: () -> Float, onReady: () -> Unit, d: () -> Float) {
    // Same 3D scene as the cover it replaces: turns and fades with its game.
    val look = LocalLook.current
    Box(Modifier.fillMaxSize().graphicsLayer { sceneFront(look, u, d(), fade()) }) {
    Box(Modifier.offset(u.dp(at.cx - at.videoW / 2), u.dp(at.cy - at.videoH / 2)).size(u.dp(at.videoW), u.dp(at.videoH)), contentAlignment = Alignment.Center) {
        Clip(u, file, at.videoW, at.videoH, onReady)
    }
    }
}

/** A clip, looping, as big as fits into [maxW] x [maxH]; [fill] = covers all of it (clips much taller or wider than the screen still fit in). */
@Composable
internal fun Clip(u: Units, file: File, maxW: Float, maxH: Float, onReady: () -> Unit = {}, fill: Boolean = false, sound: Boolean = true, /** Shapes (width / height) that may be cut to fill the place. */ cut: ClosedFloatingPointRange<Float> = 1.2f..1.85f) {
        var shape by remember(file.path) { mutableStateOf(0f) }        // width / height, once the clip says
        val cover = fill && shape in cut
        val (w, h) = if (shape <= 0f) maxW to maxW * 0.75f
            else if (cover) { if (maxW / shape >= maxH) maxW to maxW / shape else maxH * shape to maxH }
            else if (maxW / shape <= maxH) maxW to maxW / shape else maxH * shape to maxH
        key(file.path) {
            androidx.compose.ui.viewinterop.AndroidView(
                factory = { c ->
                    android.view.TextureView(c).apply {
                        val clip = ClipPlayer(file, sound, { shape = it }) { animate().alpha(1f).setDuration(180).withEndAction { onReady() }.start() }
                        tag = Runnable { clip.close() }
                        alpha = 0f    // shown once the first frame is ready (no black flash)
                        surfaceTextureListener = object : android.view.TextureView.SurfaceTextureListener {
                            override fun onSurfaceTextureAvailable(st: android.graphics.SurfaceTexture, width: Int, height: Int) { clip.open(st) }
                            override fun onSurfaceTextureSizeChanged(st: android.graphics.SurfaceTexture, width: Int, height: Int) {}
                            // false = freed by us, after the player that still draws into it.
                            override fun onSurfaceTextureDestroyed(st: android.graphics.SurfaceTexture): Boolean { clip.close(); Videos.thread.post { runCatching { st.release() } }; return false }
                            override fun onSurfaceTextureUpdated(st: android.graphics.SurfaceTexture) {}
                        }
                    }
                },
                onRelease = { (it.tag as? Runnable)?.run() },
                modifier = Modifier.requiredSize(u.dp(w), u.dp(h)),
            )
        }
}

@Composable
fun GamesScreen(u: Units, entry: SystemEntry, fade: () -> Float = { 1f }) {
    Box(Modifier.fillMaxSize()) {
        if (entry.games.isEmpty()) Box(Modifier.fillMaxSize().graphicsLayer { alpha = fade() }.background(C.canvas)) {
            Centered(u, entry.def.name, if (Setup.patched) "No games yet. Put them in ROMs/${entry.def.folder} on your SD card." else "No games yet. Settings > Games and emulators finds them.") }
        else GameList(u, entry.games, entry, { Nav.game }, fade)
    }
}
/** Favourite mark (drawn, so it doesn't depend on the font having a star). */
@Composable
internal fun Star(m: Modifier) = Canvas(m) {
    val p = androidx.compose.ui.graphics.Path()
    val cx = size.width / 2; val cy = size.height / 2 + size.height * 0.04f
    val ro = size.minDimension / 2; val ri = ro * 0.45f
    for (k in 0 until 10) {
        val r = if (k % 2 == 0) ro else ri
        val a = Math.toRadians(-90.0 + k * 36.0)
        val x = cx + (r * Math.cos(a)).toFloat(); val y = cy + (r * Math.sin(a)).toFloat()
        if (k == 0) p.moveTo(x, y) else p.lineTo(x, y)
    }
    p.close()
    drawPath(p, Color(0xFFFFC83D))
}

// ---------------------------------------------------------------- faves + apps tabs

@Composable
private fun FavesTab(u: Units) {
    val items = Library.faveItems
    if (items.isEmpty()) if (LocalLook.current.theme == Theme.Emotion) EmotionEmpty("No favourites yet") else Centered(u, "No faves yet", "Press Y on a game to add it here.") else ManySystems(u, items, Tab.Faves) { Nav.fave }
}

/** The last played games, newest first. Another order = built anew, so nothing runs across the screen. */
@Composable
private fun RecentTab(u: Units) {
    val items = Library.recentItems
    if (items.isEmpty()) if (LocalLook.current.theme == Theme.Emotion) EmotionEmpty("Nothing played yet") else Centered(u, "Nothing played yet", "Games you play show up here.") else key(Library.recent) { ManySystems(u, items, Tab.Recent) { Nav.recent } }
}

/** A list of games of many systems (Recent, Faves). */
@Composable
private fun ManySystems(u: Units, items: List<Pair<SystemEntry, Game>>, tab: Tab, focus: () -> Int) {
    val games = remember(items) { items.map { it.second } }
    // liteBlue has its own page for them; the other themes show them in the game list style the user chose.
    if (LocalLook.current.cards) {
        FaveList(u, games, { items[it.coerceIn(0, items.size - 1)].first }, focus)
        if (LocalLook.current.theme != Theme.Emotion && (LocalLook.current.list == GameStyle.Tiles || LocalLook.current.list.slanted || LocalLook.current.list.deep) && !Nav.details) Box(Modifier.fillMaxSize()) { TabMark(u, 40f, 26f, clock = tab == Tab.Recent) }
    }
    else GameBrowser(u, games, { items[it].first }, focus, { items[it].first.def.name }, corner = false)
}

private const val TILE_W = 144f
private const val TILE_H = 184f
private const val TILE_GAP = 8f
private const val GRID_Y = 86f        // first row lines up with the top of the Tiles card (94)
private const val GRID_ROWS = 3        // fully visible rows

@Composable
private fun AppsTab(u: Units) {
    val apps = Apps.list
    if (!Apps.ready) return
    if (apps.isEmpty()) { Centered(u, "No apps", ""); return }
    val cols = Nav.APP_COLS
    val focus = Nav.app.coerceIn(0, apps.size - 1)
    val row = focus / cols
    val rows = (apps.size + cols - 1) / cols
    // First visible row: keep the focused row on screen.
    val top = remember { mutableIntStateOf(0) }
    var want = top.intValue
    if (row < want) want = row
    if (row > want + GRID_ROWS - 1) want = row - GRID_ROWS + 1
    want = want.coerceIn(0, (rows - GRID_ROWS).coerceAtLeast(0))
    val scroll = remember { Animatable(want.toFloat()) }
    LaunchedEffect(want) {
        val jump = abs(want - top.intValue) > 2
        top.intValue = want
        if (jump) scroll.snapTo(want.toFloat()) else scroll.animateTo(want.toFloat(), tween(140, easing = FastOutSlowInEasing))
    }
    val gridX = (960f - cols * TILE_W - (cols - 1) * TILE_GAP) / 2
    val pitch = TILE_H + TILE_GAP
    val ctx = LocalContext.current
    Box(Modifier.offset(y = u.dp(GRID_Y)).fillMaxWidth().height(u.dp(720f - GRID_Y)).clipToBounds()) {
        val from = ((want - 1) * cols).coerceAtLeast(0)
        val to = minOf(apps.size, (want + GRID_ROWS + 1) * cols)
        for (i in from until to) key(apps[i].component) {
            val a = apps[i]
            val f = i == focus
            val shape = RoundedCornerShape(u.dp(14f))
            Box(Modifier
                .offset { IntOffset(u.px(gridX + (i % cols) * (TILE_W + TILE_GAP)).roundToInt(),
                    (u.px(TILE_GAP) + (i / cols - scroll.value) * u.px(pitch)).roundToInt()) }
                .size(u.dp(TILE_W), u.dp(TILE_H))
                .then(if (f) Modifier.clip(shape).background(C.focus).border(u.dp(3f), C.blue, shape) else Modifier)
                .pointerInput(a, i) {       // [i] too: installing or removing an app moves the others
                    detectTapGestures(
                        onLongPress = { Nav.app = i; (ctx as? android.app.Activity)?.let { Apps.menu(it, a) } },
                        // One tap opens it (user); holding a finger on it = its menu.
                        onTap = { Nav.app = i; Apps.launch(ctx, a)?.let { Nav.message = it } })
                }) {
                a.icon?.let { Image(it, null, Modifier.align(Alignment.TopCenter).padding(top = u.dp(22f)).size(u.dp(84f))) }
                BasicText(a.label, Modifier.align(Alignment.TopCenter).padding(top = u.dp(118f), start = u.dp(6f), end = u.dp(6f)),
                    style = style(u, 18f, if (f) FontWeight.Bold else FontWeight.Normal, if (f) C.text else C.text2)
                        .copy(textAlign = TextAlign.Center, lineHeight = u.sp(22f)),
                    maxLines = 2, overflow = TextOverflow.Ellipsis)
            }
        }
    }
}

@Composable
private fun Badge(u: Units, t: String, round: Boolean = false, blue: Boolean = false) {
    val shape = if (round) CircleShape else RoundedCornerShape(u.dp(8f))
    Box(Modifier.size(if (round) u.dp(34f) else u.dp(42f), u.dp(34f)).clip(shape).background(if (blue) C.blue else C.key)
        .then(if (blue) Modifier else Modifier.border(u.dp(1f), C.divider, shape)), contentAlignment = Alignment.Center) {
        BasicText(t, style = style(u, 18f, FontWeight.Bold))
    }
}


// ---------------------------------------------------------------- settings

/** One settings row: title, a line under it, the A action on the right when focused; greyed = can't be used. */
@Composable
internal fun SettingRow(u: Units, y: Float, title: String, line: String, action: String, on: Boolean, greyed: Boolean = false,
                       lineColor: Color = C.text2, lit: Boolean = false, x: Float = 80f, w: Float = 800f, h: Float = 96f, fill: Float? = null, onTap: () -> Unit) {
    val shape = RoundedCornerShape(u.dp(14f))
    // [fill] 0..1: the row itself is a progress bar, filling with blue from left to right.
    val bar = androidx.compose.animation.core.animateFloatAsState(fill ?: 0f, tween(700, easing = androidx.compose.animation.core.LinearEasing), label = "fill")
    val textW = if (action.isEmpty()) w - (if (w < 700f) 44f else 56f) else w - 190f
    Box(Modifier.offset(x = u.dp(x), y = u.dp(y)).size(u.dp(w), u.dp(h))
        .graphicsLayer { alpha = if (greyed) 0.38f else 1f }
        .clip(shape).background(if (lit) C.blue else if (on) C.focus else C.panel)          // lit = solid blue (signed in)
        .then(if (fill != null) Modifier.drawBehind { drawRect(C.blue, size = androidx.compose.ui.geometry.Size(size.width * bar.value, size.height)) } else Modifier)
        .then(if (on) Modifier.border(u.dp(if (lit) 3f else 2f), if (lit || fill != null) C.text else C.blue, shape) else Modifier)
        .clickable(enabled = !greyed) { onTap() }
        .padding(horizontal = u.dp(if (w < 700f) 22f else 28f), vertical = u.dp(((h - 64f) / 2).coerceAtLeast(0f)))) {
        if (h < 60f) {          // one line: the text on the right, the action takes its place when focused
            BasicText(title, Modifier.align(Alignment.CenterStart), style = style(u, 22f, FontWeight.Bold), maxLines = 1)
            val act = on && action.isNotEmpty() && lineColor != C.warn          // a warning stays readable
            BasicText(if (act) action else line, Modifier.align(Alignment.CenterEnd).width(u.dp(w * 0.6f)), style = style(u, if (act) 20f else 17f, color = lineColor).copy(textAlign = androidx.compose.ui.text.style.TextAlign.End), maxLines = 1, overflow = TextOverflow.Ellipsis)
            return@Box
        }
        BasicText(title, Modifier.width(u.dp(textW)), style = style(u, 24f, FontWeight.Bold), maxLines = 1, overflow = TextOverflow.Ellipsis)
        BasicText(line, Modifier.offset(y = u.dp(36f)).width(u.dp(textW)), style = style(u, 18f, color = lineColor), maxLines = 1, overflow = TextOverflow.Ellipsis)
        if (on && action.isNotEmpty()) BasicText(action, Modifier.align(Alignment.CenterEnd), style = style(u, 20f, color = if (lit || fill != null) C.text else C.text2))
    }
}

/** Settings tab: the sections in groups (A opens one, B goes back). */
@Composable
private fun SettingsTab(u: Units) {
    Box(Modifier.fillMaxSize().background(C.canvas)) {
        if (Nav.settingsPage == 0) {
            val ctx = LocalContext.current
            val st = Scraper.status
            // Groups with a small heading in the clock's style. More than six rows: the short ones get one line each, more than seven: all of them.
            val list = Nav.settings - Nav.Row.Credits; val tight = list.size > 6
            val slim = list.size > 7; val pitch = if (list.size > 8) 51f else 57f          // slim = one line in every row
            val small = if (slim) list.toSet() else if (tight) setOf(Nav.Row.Updates) else emptySet()
            val tops = HashMap<Nav.Row, Float>(); var y = 26f
            list.forEachIndexed { i, r ->
                if (i == 0 || list[i - 1].group != r.group) { Heading(u, 80f, y, r.group); y += 50f }
                tops[r] = y; y += if (slim) pitch else if (r in small) 48f else if (tight) 70f else 76f
            }
            @Composable fun row(r: Nav.Row, title: String, line: String, action: String, fill: Float? = null, color: Color? = null) {
                val i = list.indexOf(r); if (i < 0) return
                SettingRow(u, tops[r] ?: 0f, title, line, action, Nav.setting == i, h = if (slim) pitch - 6f else if (r in small) 42f else if (tight) 64f else 68f, fill = fill, lineColor = color ?: if (fill != null) C.text else C.text2) {
                    Nav.setting = i; Nav.openSetting(ctx) }
            }
            row(Nav.Row.Artwork, "Artwork", if (st.running) "Downloading  •  ${st.done} of ${st.total} games" else "Covers, backgrounds and videos for your games", "A  Open",
                fill = if (st.running) st.part else null)
            row(Nav.Row.Themes, "Themes", if (Themes.theme == Theme.Emotion) "Emotion" else "${Themes.theme.label}  •  ${Themes.look().corners.label}  •  ${if (Themes.look().cards && !Themes.theme.ownBack) Themes.look().back.label + "  •  " else ""}${motionLabel(Themes.theme, Themes.look().motion)}", "A  Open")
            row(Nav.Row.Lights, "Screen and lights", "Screen brightness, stick lights and their colours", "A  Open")
            row(Nav.Row.Setup, "Games and emulators", "Your games folders, RetroArch's cores, BIOS files, Home screen", "A  Open")
            row(Nav.Row.RetroArch, "RetroArch settings", "Retro look, fast-forward, carry on where you left off", "A  Open")
            row(Nav.Row.Hotkeys, "Hotkeys", "Quick save, quick load, fast-forward: choose the buttons", "A  Open")
            row(Nav.Row.Controls, "Controls", "Preview controls for each system", "A  Open")
            // Bottom left, small, on the line of the tab's name: Credits, the last stop of the D-pad.
            val credits = Nav.settings.indexOf(Nav.Row.Credits); val lit = Nav.setting == credits; val shape = RoundedCornerShape(u.dp(21f))
            Box(Modifier.offset(x = u.dp(80f), y = u.dp(652f)).height(u.dp(42f)).clip(shape).background(if (lit) C.focus else C.panel)
                .then(if (lit) Modifier.border(u.dp(2f), C.blue, shape) else Modifier)
                .clickable { Nav.setting = credits; Nav.openSetting(ctx) }.padding(horizontal = u.dp(18f)), contentAlignment = Alignment.CenterStart) {
                BasicText("Credits", style = style(u, 18f, FontWeight.SemiBold, if (lit) C.text else C.text2))
            }
            val news = Updates.new
            if (news != null && Setup.patched) row(Nav.Row.Updates, "liteBlue ${news.version} is out", "Update it from your PC: download it there and run install.bat", "")
            else when (val up = Updates.state) {
                is Updates.State.Looking -> row(Nav.Row.Updates, "Updates", "Looking for a new version…", "")
                is Updates.State.Latest -> row(Nav.Row.Updates, "Updates", "You have the latest version (${BuildConfig.VERSION_NAME})", "A  Check")
                is Updates.State.Loading -> row(Nav.Row.Updates, "Getting frontBlue ${news?.version.orEmpty()}   ${(up.part * 100).toInt()}%", "Android asks before it is installed", "A  Stop", fill = up.part)
                is Updates.State.Installing -> row(Nav.Row.Updates, "Installing…", "frontBlue closes for a moment", "")
                is Updates.State.Failed -> row(Nav.Row.Updates, if (news != null) "frontBlue ${news.version} is out" else "Updates", up.why, "A  Try again", color = C.warn)
                else -> if (news != null) row(Nav.Row.Updates, "frontBlue ${news.version} is out", news.news.ifEmpty { "Your settings, art and Faves stay" }, "A  Update")
                    else row(Nav.Row.Updates, "Updates", "You have version ${BuildConfig.VERSION_NAME}", "A  Check")
            }
        } else when (Nav.settingsPage) {
            1 -> ArtworkPage(u)
            3 -> OverviewPage(u)
            4 -> GamesPage(u)
            5 -> SystemPicturesPage(u)
            6 -> ThemesPage(u)
            7 -> ThemeOptionsPage(u)
            8 -> GameListPage(u)
            9 -> SetupPage(u)
            10 -> ScreenLightsPage(u)
            11 -> RetroSetPage(u)
            12 -> ControlsPage(u)
            13 -> HotkeysPage(u)
            else -> CreditsPage(u)
        }
    }
}

/** L1/R1 letter jump: the letter you landed on, popping in and fading after a moment. [cx] = its middle. */
@Composable
internal fun JumpLetter(u: Units, cx: Float = SIDE_CX) {
    val j = Nav.jump ?: return
    val look = LocalLook.current; val still = look.motion == Motion.None
    val a = remember { Animatable(0f) }
    val pop = remember { Animatable(1f) }
    LaunchedEffect(j) {
        if (look.full) launch { pop.snapTo(0.82f); pop.animateTo(1f, spring(dampingRatio = 0.55f, stiffness = 700f)) }
        a.animateTo(1f, tween(if (still) 0 else 90))
        delay(650)
        a.animateTo(0f, tween(if (still) 0 else 300))
        if (Nav.jump == j) Nav.jump = null
    }
    // Small, on the clock and battery's line.
    val shape = RoundedCornerShape(u.dp(12f))
    Box(Modifier.fillMaxSize()) {
        Box(Modifier.offset(x = u.dp(cx - 29f), y = u.dp(18f)).size(u.dp(58f)).graphicsLayer { alpha = a.value; scaleX = pop.value; scaleY = pop.value }
            .clip(shape).background(C.canvas.copy(alpha = 0.82f)).border(u.dp(2f), C.blue, shape),
            contentAlignment = Alignment.Center) {
            BasicText(j.first.toString(), style = style(u, 34f, FontWeight.Bold))
        }
    }
}

/**
 * X in a game list: the game's details over a dark veil. Cover left, name + facts + description right.
 * D-pad up/down scrolls the description, A plays, X or B closes.
 */
@Composable
internal fun GameDetails(u: Units, g: Game, e: SystemEntry, files: GameFiles, mediaRoot: File?) {
    val info = remember(g.path, Pics.version) { infoOf(mediaRoot, e, g) }
    val still = LocalLook.current.motion == Motion.None
    val fade = remember { Animatable(if (still) 1f else 0f) }
    LaunchedEffect(Unit) { if (!still) fade.animateTo(1f, tween(180)) }
    val scroll = androidx.compose.foundation.rememberScrollState()
    SmoothScroll(u, scroll)
    Box(Modifier.fillMaxSize().graphicsLayer { alpha = fade.value }.background(C.canvas.copy(alpha = 0.90f))) {
        // Cover
        val cw = 280f; val ch = 380f
        val cover by rememberPic(files.cover, u.px(cw).roundToInt(), u.px(ch).roundToInt())
        cover?.let { c ->
            val k = minOf(cw / c.width, ch / c.height)
            Image(c, null, Modifier.offset(x = u.dp(60f + (cw - c.width * k) / 2f), y = u.dp(100f))
                .size(u.dp(c.width * k), u.dp(c.height * k)).clip(RoundedCornerShape(u.dp(8f))), contentScale = ContentScale.FillBounds)
        }
        val x = if (cover != null) 380f else 60f
        val w = 900f - x
        val facts = listOfNotNull(info?.year, info?.genre, info?.players?.let { if (it == "1") "1 player" else "$it players" }).joinToString("   •   ")
        val who = listOfNotNull(info?.developer, info?.publisher?.takeIf { it != info.developer }).joinToString("  /  ")
        androidx.compose.foundation.layout.Column(Modifier.offset(x = u.dp(x), y = u.dp(96f)).size(u.dp(w), u.dp(590f))) {
            // The user's own name first, then the official title, then the file name.
            val own = g.name.takeIf { it != Library.cleanName(File(g.path).nameWithoutExtension) }
            BasicText(own ?: info?.name ?: g.name, style = style(u, 32f, FontWeight.Bold), maxLines = 2, overflow = TextOverflow.Ellipsis)
            Box(Modifier.size(u.dp(1f), u.dp(10f)))
            if (facts.isNotEmpty()) BasicText(facts, style = style(u, 20f, color = C.text2), maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (who.isNotEmpty()) BasicText(who, Modifier.padding(top = u.dp(4f)), style = style(u, 20f, color = C.text2), maxLines = 1, overflow = TextOverflow.Ellipsis)
            info?.rating?.let { r -> Box(Modifier.padding(top = u.dp(10f))) { Stars(u, 0f, 0f, r / 4f) } }
            Box(Modifier.size(u.dp(1f), u.dp(18f)))
            Box(Modifier.fillMaxWidth().weight(1f).clipToBounds().scrollFade(u, scroll)
                .verticalScroll(scroll)) {
                BasicText(info?.description ?: "No details yet. Press Start to find or type them.",
                    style = style(u, 23f, color = if (info?.description != null) C.text else C.text2).copy(lineHeight = u.sp(33f)))
            }
        }
    }
}

/** 0-5 stars (halves too), from ScreenScraper's 0-20 rating. */
@Composable
private fun Stars(u: Units, x: Float, y: Float, of5: Float) {
    val full = of5.coerceIn(0f, 5f)
    androidx.compose.foundation.Canvas(Modifier.offset(x = u.dp(x), y = u.dp(y)).size(u.dp(5 * 30f), u.dp(26f))) {
        val r = u.px(12f); val ri = r * 0.45f
        for (k in 0 until 5) {
            val cx = u.px(13f + k * 30f); val cy = u.px(13f)
            val path = androidx.compose.ui.graphics.Path().apply {
                for (p in 0 until 10) {
                    val ang = Math.PI / 2 + p * Math.PI / 5
                    val rr = if (p % 2 == 0) r else ri
                    val px = cx + (rr * kotlin.math.cos(ang)).toFloat(); val py = cy - (rr * kotlin.math.sin(ang)).toFloat()
                    if (p == 0) moveTo(px, py) else lineTo(px, py)
                }
                close()
            }
            drawPath(path, C.divider)
            val part = (full - k).coerceIn(0f, 1f)
            if (part > 0f) clipRect(right = cx - r + 2 * r * part) { drawPath(path, C.blue) }
        }
    }
}

/** Smooth scrolling for long text: speed eases up while D-pad up/down is held (Nav.scrollHeld) and glides out after. */
@Composable
private fun SmoothScroll(u: Units, scroll: androidx.compose.foundation.ScrollState) {
    val speed = u.px(850f)          // per second at full speed
    LaunchedEffect(scroll) {
        var v = 0f
        var last = androidx.compose.runtime.withFrameNanos { it }
        while (true) {
            androidx.compose.runtime.withFrameNanos { now: Long ->
                val dt = ((now - last) / 1e9f).coerceAtMost(0.05f); last = now
                val want = Nav.scrollHeld * speed
                v += (want - v) * (dt * (if (want == 0f) 7f else 10f)).coerceAtMost(1f)
                if (abs(v) < 2f && want == 0f) v = 0f
                if (v != 0f) scroll.dispatchRawDelta(v * dt)
            }
        }
    }
}

/** Soft fade at the top (once scrolled) and bottom (while more is below) of a scrolling text box. */
internal fun Modifier.scrollFade(u: Units, scroll: androidx.compose.foundation.ScrollState) = this
    .graphicsLayer { compositingStrategy = androidx.compose.ui.graphics.CompositingStrategy.Offscreen }
    .drawWithContent {
        drawContent()
        val edge = u.px(36f)
        val top = (scroll.value / edge).coerceIn(0f, 1f)
        val bottom = ((scroll.maxValue - scroll.value) / edge).coerceIn(0f, 1f)
        val h = size.height
        drawRect(Brush.verticalGradient(0f to Color.Black.copy(alpha = 1f - top), edge / h to Color.Black,
            1f - edge / h to Color.Black, 1f to Color.Black.copy(alpha = 1f - bottom)),
            blendMode = androidx.compose.ui.graphics.BlendMode.DstIn)
    }

/** One credits line: system, game and artist from the system-art recipe (assets/system-cards.txt). */
private class ArtCredit(val system: String, val game: String, val artist: String)

private fun artCredits(ctx: android.content.Context): List<ArtCredit> = try {
    ctx.assets.open("system-cards.txt").bufferedReader().readLines()
        .filter { it.isNotBlank() && !it.startsWith("#") }
        .mapNotNull { l -> l.split('|').map { it.trim() }.takeIf { it.size >= 5 }?.let { ArtCredit(it[1], it[2], it[4]) } }
        .sortedBy { it.system.lowercase() }
} catch (e: Exception) { emptyList() }

/** Machine photo credits (assets/hardware-credits.txt): "system  •  file  •  by artist  •  licence". */
private fun machineCredits(ctx: android.content.Context): List<String> = try {
    ctx.assets.open("hardware-credits.txt").bufferedReader().readLines()
        .filter { it.isNotBlank() && !it.startsWith("#") }
        .mapNotNull { l -> l.split('|').map { it.trim() }.takeIf { it.size >= 5 }?.let {
            "${it[1]}  •  ${it[2]}  •  by ${it[3]}  •  ${it[4]}" + (it.getOrNull(5)?.takeIf { s -> s.isNotEmpty() }?.let { s -> " ($s)" } ?: "") } }
} catch (e: Exception) { emptyList() }

@Composable
private fun CreditsPage(u: Units) {
    val ctx = LocalContext.current
    val art = remember { artCredits(ctx) }
    val machines = remember { machineCredits(ctx) }
    val scroll = androidx.compose.foundation.rememberScrollState()
    SmoothScroll(u, scroll)
    Heading(u, 80f, 26f, "Credits")
    Box(Modifier.offset(x = u.dp(80f), y = u.dp(90f)).size(u.dp(800f), u.dp(560f)).clipToBounds().scrollFade(u, scroll).verticalScroll(scroll)) {
        androidx.compose.foundation.layout.Column {
            @Composable fun head(t: String) = Box(Modifier.padding(top = u.dp(22f), bottom = u.dp(12f))) { Heading(u, 0f, 0f, t) }
            @Composable fun line(t: String) = BasicText(t, Modifier.padding(bottom = u.dp(6f)), style = style(u, 20f, color = C.text2).copy(lineHeight = u.sp(27f)))
            BasicText("Thank you to everyone whose work makes frontBlue look and work the way it does.",
                style = style(u, 20f).copy(lineHeight = u.sp(27f)))
            head("System pictures")
            line("Artwork from SteamGridDB (steamgriddb.com), made by its community artists; Nintendo DS from ScreenScraper. We cropped the pictures to the screen " +
                "(two got a wider edge), upscaled them and gave them a Kodak film look. Nothing else was changed.")
            for (c in art) line("${c.system}  •  ${c.game}  •  by ${c.artist}")
            if (machines.isNotEmpty()) {
                head("Machine photos (Hardware theme)")
                line("From Wikimedia Commons (commons.wikimedia.org). We cut them out from their background and resized them; nothing else " +
                    "was changed. The CC BY-SA photos keep that licence.")
                for (m in machines) line(m)
            }
            head("System logos")
            line("With respect and thanks to the companies, teams and artists who created these logos and the machines behind them. The logos belong to their owners. We only made white versions of them, most of them from public domain files on Wikimedia Commons.")
            line("FinalBurn Neo logo by the FBNeo team.")
            line("The Android robot is modified from work created and shared by Google and used according to terms described in the Creative Commons 3.0 Attribution License.")
            line("liteBlue is a free fan project, made for fun and never for profit.")
            head("Game art, videos and details")
            line("ScreenScraper (screenscraper.fr) and its contributors, downloaded with your own account.")
            head("Arcade game lists")
            line("The public game lists of FinalBurn Neo, MAME 2003, MAME 2003-Plus and MAME 2010, by their teams and libretro.")
            head("Font")
            line("Selawik, and Arimo by The Arimo Project Authors in the theme Emotion. Both SIL Open Font License 1.1.")
            head("Games and systems")
            line("All game and system names are trademarks of their owners. frontBlue is not affiliated with any of them.")
            Box(Modifier.size(u.dp(1f), u.dp(24f)))
        }
    }
    BasicText("B  Back", Modifier.offset(x = u.dp(80f), y = u.dp(660f)), style = style(u, 20f, color = C.text2))
}
