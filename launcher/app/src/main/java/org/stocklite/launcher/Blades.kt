package org.stocklite.launcher

import android.graphics.Bitmap
import android.graphics.BitmapShader
import android.graphics.BlurMaskFilter
import android.graphics.LightingColorFilter
import android.graphics.LinearGradient
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.RadialGradient
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.zIndex
import java.io.File
import kotlin.math.abs
import kotlin.math.floor
import kotlin.math.roundToInt
import kotlin.math.sign

// The Blades theme: slanted pictures side by side on our deep blue, the chosen one opens in the middle (from the user's
// mock-up, build/theme-demo/stripes). One canvas draws all of them from pictures painted once; at rest nothing is drawn.

/** A row of blades: how wide the open one and the closed ones are, and the part of a picture a blade can ever show. */
internal class BladeKind(val open: Float, val shut: Float, val picW: Float)
private val SYSTEM_BLADES = BladeKind(392f, 98f, 510f)
internal const val LEAN = 51.75f         // how far a blade's ends are moved sideways, at the top to the right, at the bottom to the left
private const val PIC_Z = 1.07f         // the open picture is this much higher than the screen, a closed one 1.02
private const val PIC_W = 510f
private const val SLIDE = 118f
internal const val PIC_H = SCREEN_H * PIC_Z
private const val FULL_W = SCREEN_W * PIC_Z
private const val SOFT = 102f           // the blue at the top and bottom edge
private const val LABEL_Y = 430f
private const val LABEL_W = 620f
private const val LABEL_H = 270f
private const val WRITING_X = 452f       // logo and facts: one straight line, the middle of the open blade at their height (user)
private const val WRITING_W = 356f       // what fits between its blue edges there
internal const val DEEP_BLUE = 0xFF081A50.toInt()

/** Where the interesting part of our system pictures is (0 = left, 1 = right). */
private val FOCUS = mapOf("psp" to .6f, "ds" to .63f, "gba" to .32f, "ps2" to .55f, "ngpc" to .58f, "mame" to .35f, "n64" to .666f, "32x" to .48f, "ps1" to .38f, "sat" to .47f, "model2" to .47f,
    "3do" to .55f, "mcd" to .36f, "gg" to .35f, "gb" to .58f, "pccd" to .62f, "md" to .45f, "pce" to .55f, "sms" to .6f, "ast" to .47f, "amiga" to .43f, "nes" to .47f, "c64" to .62f, "dos" to .4f,
    "atari800" to .6f, "2600" to .42f, "5200" to .3f, "7800" to .62f, "coleco" to .45f, "vectrex" to .56f, "dc" to .33f, "gc" to .43f, "android" to .46f, "wii" to .54f)

internal class Blade(val pic: State<ImageBitmap?>, val label: State<ImageBitmap?>?, /** Of the interesting part, in the painted picture (units). */ val focus: () -> Float)

private fun mix(a: Float, b: Float, t: Float) = a + (b - a) * t
internal fun openness(d: Float) = ease((1f - abs(d)).coerceIn(0f, 1f))
private fun focusOf(e: SystemEntry, file: File?) = PicSpot.of(file)?.x ?: ourSpot(e.def.id)
internal fun ourSpot(id: String) = FOCUS[id] ?: 0.5f
/** The left edge of the painted part in the whole picture (units). */
private fun partOf(focus: Float) = (focus * FULL_W - PIC_W / 2).coerceIn(0f, FULL_W - PIC_W)

/** Where parts [first]..[last] of a row (or column) start when it stands at [p], and how long they are: the open one stays at [mid]. */
internal inline fun places(p: Float, first: Int, last: Int, open: Float, shut: Float, mid: Float, use: (Int, Float, Float) -> Unit) {
    val f = floor(p).toInt(); val fr = p - f
    // Part f starts a closed part further on with every step: so all closed parts glide at one even speed, only the edge between the
    // closing and the opening one runs ahead. (Keeping the middle of the open one in place made the others stop and go at every step.)
    val start = mid - open / 2 - fr * (shut + 5f)
    var x = start
    for (i in f..last) { val w = lengthOf(i - p, open, shut); use(i, x, w); x += w + 5f }
    x = start
    for (i in f - 1 downTo first) { val w = lengthOf(i - p, open, shut); x -= w + 5f; use(i, x, w) }
}
internal fun lengthOf(d: Float, open: Float, shut: Float) = shut + (open - shut) * openness(d)

/** The blade under a finger. */
internal fun bladeAt(x: Float, y: Float, g: Glider, kind: BladeKind): Int? {
    val q = x - LEAN * (1f - 2f * y / SCREEN_H); var hit: Int? = null; val t = g.target.intValue
    places(g.at(), t - 6, t + 6, kind.open, kind.shut, SCREEN_W / 2) { i, l, w -> if (q in l..l + w) hit = i }
    return hit?.takeIf(g::real)
}

/** The closed parts step back into the blue: the colour is mixed in while the picture is drawn, not laid over it. */
internal val DIM = Array(33) { val a = 0.5f * it / 32; val k = ((1 - a) * 255).roundToInt()
    LightingColorFilter((k shl 16) or (k shl 8) or k, ((8 * a).roundToInt() shl 16) or ((26 * a).roundToInt() shl 8) or (80 * a).roundToInt()) }

/** The glowing edge of the open part, 48 units across. */
internal fun edgePaint(lying: Boolean): Paint {
    val glow = 0x006EFF; val core = 0xFF3D93FF.toInt()
    fun g(a: Int) = (a shl 24) or glow
    return Paint().apply { shader = LinearGradient(if (lying) 0f else -24f, if (lying) -24f else 0f, if (lying) 0f else 24f, if (lying) 24f else 0f, intArrayOf(g(0), g(0x2A), g(0x86), core, core, g(0x86), g(0x2A), g(0)), floatArrayOf(0f, .26f, .45f, .475f, .525f, .55f, .74f, 1f), Shader.TileMode.CLAMP) }
}

/** The blue at the top and bottom edge. */
internal class Ends {
    private fun fade(from: Float, to: Float) = Paint(Paint.DITHER_FLAG).apply { shader = LinearGradient(0f, from, 0f, to, intArrayOf(blue(.73f), blue(.38f), blue(.11f), blue(0f)), floatArrayOf(0f, .38f, .72f, 1f), Shader.TileMode.CLAMP) }
    private val top = fade(0f, SOFT); private val bottom = fade(SCREEN_H, SCREEN_H - SOFT)
    fun draw(c: android.graphics.Canvas) { c.drawRect(0f, 0f, SCREEN_W, SOFT, top); c.drawRect(0f, SCREEN_H - SOFT, SCREEN_W, SCREEN_H, bottom) }
}

/** Animation "Fade": two whole sets, each standing still, fading over each other. Else one that moves. */
@Composable
internal fun TwoSets(look: Look, g: Glider, base: Int, set: @Composable (() -> Float) -> Unit) {
    if (look.motion != Motion.Fade) { set(g.at); return }
    val ahead = if (g.dir.intValue > 0) base + 1 else base
    for (p in 0..1) key(p) {
        val c = remember(g) { derivedStateOf { floor(g.at()).toInt().let { if (Math.floorMod(it, 2) == p) it else it + 1 } } }
        Box(Modifier.fillMaxSize().zIndex(if (c.value == ahead) 0.2f else 0.1f).graphicsLayer { alpha = crossfade(c.value - g.at(), g.dir.intValue) }.background(Color(DEEP_BLUE))) { set { c.value.toFloat() } }
    }
}

internal class BladePainter(private val kind: BladeKind, /** Blue at the bottom of the open blade, for the text on it. */ private val foot: Boolean = false) {
    private val dusk = Paint(Paint.DITHER_FLAG).apply { shader = LinearGradient(0f, 700f, 0f, 380f, intArrayOf(blue(.95f), blue(.80f), blue(.36f), blue(0f)), floatArrayOf(0f, .42f, .74f, 1f), Shader.TileMode.CLAMP) }
    private val shaders = HashMap<ImageBitmap, BitmapShader>()
    private val p = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    private val plain = Paint(Paint.ANTI_ALIAS_FLAG)
    private val label = Paint(Paint.FILTER_BITMAP_FLAG)
    private val slant = Matrix().apply { setSkew(-2 * LEAN / SCREEN_H, 0f); postTranslate(LEAN, 0f) }
    private val back = Matrix().also { slant.invert(it) }
    private val m = Matrix(); private val to = RectF()
    private val edge = edgePaint(false); private val ends = Ends()

    fun blades(c: android.graphics.Canvas, all: Map<Int, Blade>, p0: Float, k: Float, into: Float) {
        if (all.isEmpty()) return
        val first = all.keys.min(); val last = all.keys.max(); val apart = ease(into.coerceIn(0f, 1f)) * 620f
        c.save(); c.concat(slant)
        places(p0, first, last, kind.open, kind.shut, SCREEN_W / 2) { i, x0, w ->
            val b = all[i]; val d = i - p0
            // Opening a system: the others slide away to both sides.
            val x = x0 + (if (abs(d) < 0.5f) 0f else sign(d) * apart)
            if (b != null && x < SCREEN_W + LEAN && x + w > -LEAN) one(c, b, x, w, d, k)
        }
        places(p0, first, last, kind.open, kind.shut, SCREEN_W / 2) { i, x, w ->
            val o = openness(i - p0)
            if (o > 0.02f && all[i] != null) { edge.alpha = (o * 255).roundToInt(); for (e in 0..1) { c.save(); c.translate(x + e * w, 0f); c.drawRect(-24f, 0f, 24f, SCREEN_H, edge); c.restore() } }
        }
        c.restore()
        ends.draw(c)
    }

    private fun one(c: android.graphics.Canvas, b: Blade, x: Float, w: Float, d: Float, k: Float) {
        val open = openness(d); val pic = b.pic.value
        if (pic == null) { plain.color = 0xFF102A6B.toInt(); c.drawRect(x, 0f, x + w, SCREEN_H, plain); return }
        if (shaders.size > 40) shaders.clear()
        val sh = shaders.getOrPut(pic) { BitmapShader(pic.asAndroidBitmap(), Shader.TileMode.CLAMP, Shader.TileMode.CLAMP) }
        val z = mix(1.02f, PIC_Z, open) / PIC_Z; val cx = x + w / 2; val need = w / 2 + LEAN
        // The interesting part in the middle of the blade, as long as the picture still fills it.
        // On its way the picture is a little to the side it comes from (at most SLIDE / 4) and glides into the middle as the blade opens.
        val a = abs(d); val slide = if (a < 1f) SLIDE * d * (1f - a) else 0f
        val px = (cx + slide - b.focus() * z).coerceIn(minOf(cx + need - kind.picW * z, cx - need), cx - need)
        m.setScale(z / k, z / k); m.postTranslate(px, (SCREEN_H - PIC_H * z) / 2); m.postConcat(back); sh.setLocalMatrix(m)
        p.shader = sh; p.colorFilter = if (open > 0.99f) null else DIM[((1 - open) * 32).roundToInt()]
        c.drawRect(x, 0f, x + w, SCREEN_H, p)
        if (foot && open > 0f) { dusk.alpha = (open * 255).roundToInt(); c.drawRect(x, 380f, x + w, SCREEN_H, dusk) }
    }

    /** Logo and facts: the old ones are gone before the new ones come. */
    fun label(c: android.graphics.Canvas, b: ImageBitmap, d: Float, gone: Float, slide: Boolean, x0: Float, y: Float, w: Float, h: Float) {
        val a = ease((1f - abs(d) / 0.48f).coerceIn(0f, 1f)) * gone
        if (a <= 0f) return
        val x = x0 + if (slide) d * 150f else 0f
        label.alpha = (a * 255).roundToInt(); to.set(x, y, x + w, y + h)
        c.drawBitmap(b.asAndroidBitmap(), null, to, label)
    }
}
internal fun blue(a: Float) = ((a * 255).roundToInt() shl 24) or (DEEP_BLUE and 0xFFFFFF)

@Composable
internal fun BladesStage(u: Units, systems: List<SystemEntry>, v: Int, touch: Boolean, artDir: File?, zoom: () -> Float, go: (Int) -> Unit) {
    val look = LocalLook.current
    val n = systems.size
    val g = rememberGlider(n, n, v, n > 9, look, 0.17f)
    val base by remember(g) { derivedStateOf { floor(g.at()).toInt() } }
    val into: () -> Float = { if (look.full) zoom() else 0f }
    val logoDir = remember(artDir) { artDir?.parentFile?.let { File(it, "logos") } }
    val k = u.pxPerUnit / u.fine
    val t = g.target.intValue
    val blades = HashMap<Int, Blade>()
    for (i in ((base - 4)..(base + 5)) + ((t - 1)..(t + 1))) if (i !in blades && g.real(i)) key(i) { blades[i] = blade(u, systems[g.wrap(i)], artDir, logoDir, abs(i - base) <= 2 || abs(i - t) <= 1, i == t) }
    val now = rememberUpdatedState(blades as Map<Int, Blade>)

    @Composable
    fun Row(at: () -> Float) {
        val painter = remember { BladePainter(SYSTEM_BLADES) }
        Canvas(Modifier.fillMaxSize()) {
            val p = at(); val c = drawContext.canvas.nativeCanvas; val open = into(); val gone = 1f - ease((open * 1.6f).coerceIn(0f, 1f))
            c.save(); c.scale(u.pxPerUnit, u.pxPerUnit)
            painter.blades(c, now.value, p, k, open)
            for (i in floor(p).toInt().let { it..it + 1 }) now.value[i]?.label?.value?.let { painter.label(c, it, i - p, gone, look.full, (SCREEN_W - LABEL_W) / 2, LABEL_Y, LABEL_W, LABEL_H) }
            c.restore()
        }
    }
    Box(Modifier.fillMaxSize().clipToBounds().background(Color(DEEP_BLUE)).then(if (!touch) Modifier else Modifier.glide(g, u, 170f, go,
        tap = { x, y -> bladeAt(x, y, g, SYSTEM_BLADES)?.let { if (it == g.target.intValue) Nav.open(g.wrap(it)) else go(g.wrap(it)) } },
        hold = { x, y -> if (bladeAt(x, y, g, SYSTEM_BLADES) == g.target.intValue) CorePick.open(systems[g.wrap(g.target.intValue)].def) }))) {
        TwoSets(look, g, base) { Row(it) }
    }
}

@Composable
private fun blade(u: Units, e: SystemEntry, artDir: File?, logoDir: File?, near: Boolean, front: Boolean): Blade {
    val k = u.pxPerUnit / u.fine
    val file = remember(e.def.id, Pics.version) { Art.system(artDir, e.def.id) }
    val pic = rememberMade(bladeId(e, file, k)) { read -> paintBlade(e, file, k, read) }
    if (front && !Startup.reported && pic.value != null) {
        val act = LocalContext.current as? android.app.Activity
        LaunchedEffect(Unit) { withFrameNanos { }; Startup.report(act) }
    }
    val text = LocalLook.current.names == Names.Text
    val label = if (!near) null else {
        val ctx = LocalContext.current
        val logo = remember(e.def.id, Pics.version, text) { if (text) null else Pics.find(logoDir, e.def.id) }
        val facts = e.def.since() + e.count + if (e.def.id in Bios.without) "  •  BIOS missing" else ""
        rememberMade("bladelabel|$k|${e.def.id}|${logo?.path}|$facts") { read -> paintLabel(ctx, e.def.name, facts, logo, k, read) }
    }
    val focus = focusOf(e, file).let { it * FULL_W - partOf(it) }
    return remember(pic, label, focus) { Blade(pic, label) { focus } }
}
private fun bladeId(e: SystemEntry, file: File?, k: Float) = "blade|$k|${e.def.id}|${file?.path}"

/** Start-up: the first blades, ready before the screen is. */
internal suspend fun preloadBlade(e: SystemEntry, file: File?, u: Units) { Pics.make(bladeId(e, file, u.pxPerUnit)) { read -> paintBlade(e, file, u.pxPerUnit, read) } }

private fun paintBlade(e: SystemEntry, file: File?, k: Float, read: (File, Int, Int) -> Bitmap?): Bitmap {
    val w = (PIC_W * k).roundToInt(); val h = (PIC_H * k).roundToInt()
    val out = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888); val c = android.graphics.Canvas(out)
    val src = file?.let { read(it, (FULL_W * k).toInt(), h) }
    if (src == null) { c.drawPaint(Paint(Paint.DITHER_FLAG).apply { shader = LinearGradient(0f, 0f, 0f, h.toFloat(), 0xFF17388A.toInt(), 0xFF0C2566.toInt(), Shader.TileMode.CLAMP) }); return out }
    // The N64 picture has mirrored edges above and below: framed tighter, so they never show.
    val all = Scene.window(src, 4, 3, if (e.def.id == "n64" && file.path?.contains("/mine/") != true) 1.42f to 0.7f else 1f to 0.5f); val s = all.width() / FULL_W; val x = all.left + partOf(focusOf(e, file)) * s
    c.drawBitmap(src, Rect(x.roundToInt(), all.top, (x + PIC_W * s).roundToInt(), all.bottom), RectF(0f, 0f, w.toFloat(), h.toFloat()), Paint(Paint.FILTER_BITMAP_FLAG))
    return out
}

/** Logo (or name) and facts in one picture, on a soft blue glow that keeps them readable on bright art. */
private fun paintLabel(ctx: android.content.Context, name: String, facts: String, logo: File?, k: Float, read: (File, Int, Int) -> Bitmap?): Bitmap {
    val out = Bitmap.createBitmap((LABEL_W * k).roundToInt(), (LABEL_H * k).roundToInt(), Bitmap.Config.ARGB_8888); val c = android.graphics.Canvas(out)
    c.scale(k, k)
    val mid = LABEL_W / 2 - (SCREEN_W / 2 - WRITING_X)
    c.save(); c.translate(mid, 566f - LABEL_Y); c.scale(1f, 0.42f)
    c.drawCircle(0f, 0f, 300f, Paint(Paint.DITHER_FLAG).apply { shader = RadialGradient(0f, 0f, 300f, intArrayOf(blue(.62f), blue(.36f), blue(0f)), floatArrayOf(0f, .5f, 1f), Shader.TileMode.CLAMP) }); c.restore()
    val src = logo?.let { read(it, (900 * k).toInt(), (300 * k).toInt()) }
    if (src != null && drawLogo(c, src, mid, 532f - LABEL_Y, 41000f, WRITING_W, 146f, k, 14f)) {
    } else {
        val p = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = android.graphics.Color.WHITE; typeface = selawik(ctx, R.font.selawik_bold); textAlign = Paint.Align.CENTER; textSize = 50f; setShadowLayer(12f, 0f, 5f, 0xD9000824.toInt()) }
        while (p.textSize > 20f && p.measureText(name) > WRITING_W) p.textSize -= 1f
        c.drawText(name, mid, 550f - LABEL_Y, p)
    }
    c.drawText(facts, mid, 626f - LABEL_Y, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFFD5E0F5.toInt(); typeface = selawik(ctx, R.font.selawik_semibold); textAlign = Paint.Align.CENTER; textSize = 21f; setShadowLayer(6f, 0f, 3f, 0xD9000824.toInt()) })
    return out
}

internal fun selawik(ctx: android.content.Context, id: Int): Typeface = runCatching { ctx.resources.getFont(id) }.getOrDefault(Typeface.DEFAULT_BOLD)

/** The part of a logo that has something in it. */
internal fun inked(b: Bitmap): Rect? {
    val px = IntArray(b.width * b.height); b.getPixels(px, 0, b.width, 0, 0, b.width, b.height)
    var l = b.width; var t = b.height; var r = -1; var o = -1
    for (y in 0 until b.height) for (x in 0 until b.width) if (px[y * b.width + x] ushr 24 > 24) { if (x < l) l = x; if (x > r) r = x; if (y < t) t = y; if (y > o) o = y }
    return if (r < 0) null else Rect(l, t, r + 1, o + 1)
}
