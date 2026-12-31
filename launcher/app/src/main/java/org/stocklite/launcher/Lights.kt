package org.stocklite.launcher

import android.graphics.Bitmap
import android.graphics.BitmapShader
import android.graphics.BlendMode
import android.graphics.ColorFilter
import android.graphics.LightingColorFilter
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.RuntimeShader
import android.graphics.Shader
import android.text.Layout
import android.text.StaticLayout
import android.text.TextPaint
import android.text.TextUtils
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.FloatState
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.nativeCanvas
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.sync.withLock
import java.io.File
import java.util.concurrent.ConcurrentHashMap
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.floor
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin

// What the Portal and Time machine themes and the "Liquid light" background share: light worked out by the graphics chip
// (small programs, AGSL), one clock for all of them, and flat pictures standing in 3D space.
// The numbers come from the approved mock-up (build/theme-demo/workshop); there 0,0 is the middle of the screen and y goes up.

internal fun clamp01(x: Float) = x.coerceIn(0f, 1f)
internal fun step01(a: Float, b: Float, x: Float) = ease(clamp01((x - a) / (b - a)))
internal fun blend(a: Float, b: Float, t: Float) = a + (b - a) * t

/** The clock of all moving light: one for every copy on screen, so nothing jumps when a game list opens. 60 steps a second, also on a 120 Hz screen. */
internal object Beat {
    val t = mutableFloatStateOf(20f)
    private var last = 0L
    @Volatile private var touched = 0L
    /** A button or a finger. */
    fun wake() { touched = System.nanoTime() }
    /** Nothing pressed for [ms]: every movement is long over. The lights then drift at 30 pictures a second, which saves half the work. */
    fun calm(ms: Long = 2600) = System.nanoTime() - touched > ms * 1_000_000L
    /** The shortest time between two steps: 60 a second, 30 when calm. [NAP] = how long to sleep first when calm (then the next picture of a 60, 90 or 120 Hz screen is the right one). */
    fun step() = if (calm()) 30_000_000L else 14_000_000L
    const val NAP = 26L
    private val turn = kotlinx.coroutines.sync.Mutex()
    /** One clock for everybody: whoever comes first keeps the time, when it goes the next one takes over. */
    suspend fun run() = turn.withLock {
        while (true) {
            while (!Rest.due()) { if (calm()) delay(NAP); withFrameNanos { tick(it) } }
            snapshotFlow { Rest.last.longValue }.first { !Rest.due() }
        }
    }
    fun tick(now: Long) {
        val dt = now - last
        if (dt in 0 until step()) return
        last = now
        t.floatValue = (t.floatValue + min(max(dt, 0L), 50_000_000L) / 1e9f).let { if (it > 7200f) 20f else it }
    }
}

/** Runs the clock while frontBlue is in front. [moving] false ("No animation"): the light stands still. */
@Composable
internal fun rememberBeat(moving: Boolean): FloatState {
    LaunchedEffect(moving) {
        if (moving) Beat.run()
    }
    return Beat.t
}

/** The way travelled so far, over systems and games together: the lights behind run on it and never start again. */
internal object Way {
    private var go = 0f
    private val was = HashMap<String, Float>()
    fun step(who: String, at: Float): Float {
        val d = at - (was.put(who, at) ?: at)
        go += d.coerceIn(-0.12f, 0.12f)      // never faster than a normal move: at more the lights only flicker
        return go
    }
}

/**
 * Draws once, in small steps and hidden under the lights, what opening a system needs. The graphics chip has to prepare its programs before their
 * first use (after an install that took 5 late pictures); this way it does so while the systems screen stands still.
 */
@Composable
internal fun Rehearse(name: String, steps: Int, free: () -> Boolean, ready: suspend () -> Unit, draw: DrawScope.(Int) -> Unit) {
    if (name in rehearsed) return
    val step = remember { mutableIntStateOf(-1) }
    LaunchedEffect(name) {
        delay(450); ready()
        for (s in 0 until steps) { while (!free() || !Beat.calm(900)) delay(150); step.intValue = s; withFrameNanos { }; withFrameNanos { }; step.intValue = -1; delay(70) }
        rehearsed += name
    }
    Canvas(Modifier.fillMaxSize()) { val s = step.intValue; if (s >= 0 && free()) draw(s) }
}
private val rehearsed = HashSet<String>()

// ---------------------------------------------------------------- the programs

/** Smooth noise as a ready-made picture (32 x 32 cells): reading it is far cheaper than working it out at every dot. */
private val noise: BitmapShader by lazy {
    val s = 512; val c = 32; val r = java.util.Random(7); val h = FloatArray(c * c) { r.nextFloat() }; val px = IntArray(s * s)
    fun soft(f: Float) = f * f * f * (f * (f * 6 - 15) + 10)
    for (y in 0 until s) for (x in 0 until s) {
        val fx = (x + 0.5f) * c / s; val fy = (y + 0.5f) * c / s; val ix = fx.toInt(); val iy = fy.toInt(); val a = soft(fx - ix); val b = soft(fy - iy)
        val v = blend(blend(h[iy * c + ix], h[iy * c + (ix + 1) % c], a), blend(h[(iy + 1) % c * c + ix], h[(iy + 1) % c * c + (ix + 1) % c], a), b)
        val i = (v * 255).roundToInt(); px[y * s + x] = (255 shl 24) or (i shl 16) or (i shl 8) or i
    }
    val b = Bitmap.createBitmap(px, s, s, Bitmap.Config.ARGB_8888)
    BitmapShader(b, Shader.TileMode.REPEAT, Shader.TileMode.REPEAT).apply { filterMode = BitmapShader.FILTER_MODE_LINEAR }
}

private const val HEAD = """
uniform float2 size; uniform float t; uniform shader NT;
const float PI = 3.14159265;
float hash(float2 p){ p=fract(p*float2(123.34,456.21)); p+=dot(p,p+45.32); return fract(p.x*p.y); }
float noise(float2 p){ return NT.eval(p*16.0).r; }
float fbm(float2 p){ return noise(p)*0.55+noise(p*2.1+7.0)*0.28+noise(p*4.3+3.0)*0.17; }
"""
private const val TAIL = """
half4 main(float2 xy){ float2 p=float2((xy.x/size.x-0.5)*1.3333333,0.5-xy.y/size.y); float3 c=px(p); c+=(hash(floor(xy)+fract(t))-0.5)/255.0*1.5; return half4(half3(clamp(c,0.0,1.0)),1.0); }
"""

/** The gate: picture A turns into picture B from the middle outwards (f), the light around it in the pictures' own colours (ca, cb). [soft] 1 = only a fade. */
// The lines of light are only worked out where they can be seen. Tried and dropped: the soft part around the gate at half size (less for the graphics chip, more for the processor).
private const val GATE = HEAD + """
uniform shader A; uniform shader B; uniform shader Af; uniform shader Bf; uniform float2 as, bs, afs, bfs, ao, bo; uniform float3 ca, cb;
uniform float f, at, pr, calm, soft; uniform float2 pc;
float3 picA(float2 q){ q+=ao; return A.eval(float2(q.x,1.0-q.y)*as).rgb; }
float3 picB(float2 q){ q+=bo; return B.eval(float2(q.x,1.0-q.y)*bs).rgb; }
float3 px(float2 p){
  float3 ac=mix(ca,cb,smoothstep(0.2,0.8,f)); float2 q=(p-pc)/pr; float d=length(q), act=sin(PI*f)*(1.0-soft), aa=0.0022/pr; float2 dir=q/max(d,0.001), ring=dir*1.7; float wob=(noise(ring*1.3+t*0.35)-0.5)*0.013+(noise(ring*3.5-t*0.7+4.0)-0.5)*0.004;
  float w=wob*(1.0+act*2.6)*(1.0-calm*0.5), R=(0.350+w)*(1.0+0.05*act), an=0.0;
  float3 col=float3(0.0);
  if(d>R-aa*2.0){ an=atan(q.y,q.x); float2 st=float2(0.5)+p*float2(0.75,1.0)*0.7; st.y=1.0-st.y; float3 far=Af.eval(st*afs).rgb; if(f>0.001) far=mix(far,float3(Bf.eval(st*bfs).rgb),smoothstep(0.0,1.0,f)); col=far*0.17*exp(-d*1.1)+ac*0.020+float3(0.003,0.005,0.014);
    col+=ac*pow(fbm(ring*2.2+float2(t*0.10-d*0.6)),2.2)*2.0*0.34*exp(-max(d-R,0.0)*3.4);
    { float cu=an+(d-R)*0.55, n=17.0, u=(cu/PI*0.5+0.5)*n, id=floor(u), h=hash(float2(id,3.0));
      if(h>0.18){ float h2=hash(float2(id,8.0)), da=(fract(u)-0.5-(h2-0.5)*0.5)/n*2.0*PI*d;
        if(abs(da)<0.075){ float go=fract(h*7.0+t*(0.030+0.025*h2)+at*0.32), y=d-(R+0.012+(1.0-go)*(1.0-go)*0.72), L=0.16+0.20*h2+0.16*act;
          if(y>-0.09&&y<L){ float s=y/L, tail=step(0.0,s)*pow(clamp(1.0-s,0.0,1.0),1.8), vis=smoothstep(0.0,0.18,go)*(1.0-smoothstep(0.86,1.0,go))*(0.55+0.75*act); float3 neon=mix(ac,mix(float3(0.10,0.85,1.0),float3(1.0,0.25,0.85),h2),0.50);
            if(s>0.0) col+=(mix(neon,float3(1.0),0.75*tail)*exp(-da*da*190000.0)*1.25+neon*exp(-abs(da)*95.0)*0.42)*tail*vis;
            if(y<0.09) col+=mix(neon,float3(1.0),0.6)*(exp(-(da*da+y*y)*30000.0)*1.1+exp(-abs(da)*420.0-abs(y)*60.0)*0.5+exp(-abs(y)*520.0-abs(da)*55.0)*0.55)*vis; } } } }
  }
  if(d<R){ float e=d/R, bulge=1.0-0.10*(1.0-e*e), rip=sin(d*52.0-t*7.0)*0.010*act*smoothstep(0.0,0.1,d); float2 u=q*bulge+dir*rip, su=float2(0.5)+u*float2(0.75,1.0)*1.18+float2(sin(t*0.17),cos(t*0.13))*0.006; float3 c;
    if(f<0.001) c=picA(su);
    else { float front=smoothstep(0.0,1.0,f)*1.45-0.18+(fbm(ring+t*0.5)-0.5)*0.2*act, g=mix(smoothstep(front-0.02,front+0.02,e),1.0-smoothstep(0.0,1.0,f),soft), push=act*0.22*exp(-pow((e-front)/0.16,2.0)); c=mix(picB(su-q*push),picA(su+q*push),g); c+=mix(cb,float3(1.0),0.5)*exp(-abs(e-front)*26.0)*1.5*act; }
    c*=mix(1.0,0.55,smoothstep(0.72,1.0,e)); c+=ac*pow(e,9.0)*0.75; col=mix(col,c,1.0-smoothstep(R-aa*2.0,R,d)); }
  float k=abs(d-R), hot=0.75+0.5*noise(ring*3.0+t*1.1); col+=(mix(ac,float3(1.0),0.82)*exp(-k*k*52000.0)*1.1+mix(ac,float3(1.0),0.25)*exp(-k*95.0)*0.75+ac*exp(-k*20.0)*0.34)*hot*(1.0+act*0.7);
  if(k<0.045){ an=atan(q.y,q.x); float k2=abs(d-R*1.055-0.006*sin(an*3.0+t)); col+=ac*exp(-k2*k2*60000.0)*0.35; }
  col*=1.0-0.35*smoothstep(0.45,0.85,length(p)); float3 hi=max(col-0.78,0.0); return min(col,0.78)+0.22*(1.0-exp(-hi*2.2)); }
""" + TAIL

/** Stars rushing out of the far point [eye]: dots at rest, long lines while you travel (v). [go] = how far you have come. */
private const val RUSH = HEAD + """
uniform float2 eye; uniform float go, v, rest;
float3 px(float2 p){ float2 q=p-eye; float d=length(q), an=atan(q.y,q.x); float3 c=mix(float3(0.010,0.022,0.060),float3(0.014,0.046,0.150),smoothstep(-0.6,0.5,p.y)); c+=float3(0.016,0.075,0.250)*exp(-d*2.0)+float3(0.04,0.16,0.42)*exp(-d*7.0)*0.55; c*=0.72+0.56*fbm(p*1.6+float2(t*0.012,3.0));
  for(int i=0;i<4;i++){ float fi=float(i), n=46.0+17.0*fi, u=(an/PI*0.5+0.5)*n, sec=floor(u), h=hash(float2(sec,fi+1.0)), h2=hash(float2(sec,fi+9.0)); if(h>=0.25){ float z=fract(h2*9.0+rest*0.035*(1.0+h)+go*(0.55+0.4*h)), r=0.05+z*z*1.55, len=mix(0.012,0.42,v)*z+0.004, a=(fract(u)-0.5-(h-0.5)*0.6)/n*2.0*PI*d, dr=d-r;
    c+=mix(float3(0.35,0.60,1.0),float3(0.72,0.86,1.0),h)*smoothstep(-len,0.0,dr)*(1.0-smoothstep(0.0,0.006,dr))*exp(-a*a*mix(170000.0,420000.0,h2))*z*1.5; } }
  return c; }
""" + TAIL

/** Two soft strings of light on blue, a darker half above and a brighter one below (the user's numbers: thickness 1.30, background 0.75). */
private const val FLOW = HEAD + """
float wv(float x,float a,float b,float s){ return 0.5+0.5*sin(x*a+t*b+1.7*sin(x*a*0.53-t*b*0.61+s)+s*2.3); }
float3 px(float2 p){ float x=p.x, y=p.y; float L=0.0, W=0.0, w=wv(x-y*0.9,1.5,-0.11,4.0)-0.5, yy=y+0.034*sin(x*1.5-t*0.12)+w*0.05;
  float3 lo=mix(float3(0.055,0.235,0.780),float3(0.034,0.150,0.520),smoothstep(0.0,0.55,-yy)), hi=mix(float3(0.024,0.108,0.385),float3(0.015,0.064,0.225),smoothstep(0.0,0.5,yy)), c=mix(lo,hi,smoothstep(-0.22,0.176,yy));
  float env=exp(-(yy/0.190)*(yy/0.190));
  for(int i=0;i<2;i++){ float n=float(i), sg=1.0-2.0*n, a=sg*0.62*sin(x*(2.05+0.5*n)+t*(0.17-0.29*n)+n*1.3)+0.40*(wv(x,1.3+0.55*n,0.13-0.25*n,n*1.7+0.6)-0.5), f2=wv(x,1.1+0.5*n,0.11+0.03*n,n*4.0+5.0), th=(0.017+0.030*f2)*1.30, d=yy-a*0.125;
    L+=env*exp(-pow(abs(d/(th*0.97)),2.7))*(0.50+0.38*(1.0-f2)); W+=env*exp(-pow(abs(d/(th*0.60)),2.5))*(0.13+0.27*(1.0-f2)); }
  L+=env*0.20; c*=0.75; c+=float3(0.028,0.170,0.690)*L+float3(0.10,0.30,0.55)*L*L*0.55+float3(0.55,0.80,1.0)*W*0.62; return 1.0-exp(-c*1.15); }
""" + TAIL

/** One program, made when it is first needed. */
internal class Program(private val source: String, private val hasNoise: Boolean = true) {
    val shader: RuntimeShader by lazy { RuntimeShader(source).also { if (hasNoise) it.setInputShader("NT", noise) } }
    private val paint = Paint()
    fun draw(c: android.graphics.Canvas, w: Float, h: Float, t: Float) {
        shader.setFloatUniform("size", w, h); shader.setFloatUniform("t", t)
        paint.shader = shader; c.drawRect(0f, 0f, w, h, paint)
    }
}
private val gateLight = Program(GATE)
private val rushLight = Program(RUSH)
private val flowLight = Program(FLOW)

/** "Liquid light", the new Vita stripe. Worked out at half size and stretched: it is soft anyway, and that costs half. */
@Composable
internal fun LiquidLight(u: Units) {
    val moving = LocalLook.current.motion != Motion.None
    val beat = rememberBeat(moving)
    Box(Modifier.fillMaxSize()) {
        Canvas(Modifier.size(u.dp(SCREEN_W / 2), u.dp(SCREEN_H / 2)).graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen; scaleX = 2f; scaleY = 2f; transformOrigin = TransformOrigin(0f, 0f) }) {
            flowLight.draw(drawContext.canvas.nativeCanvas, size.width, size.height, if (moving) beat.floatValue else 20f)
        }
    }
}

/** The dark blue sky of the Time machine. [go] = the way travelled, [rush] 0..1 = how fast. */
@Composable
internal fun RushSky(eyeX: Float, eyeY: Float, go: () -> Float, rush: () -> Float) {
    val moving = LocalLook.current.motion != Motion.None
    val beat = rememberBeat(moving)
    Canvas(Modifier.fillMaxSize()) {
        val t = if (moving) beat.floatValue else 20f; val s = rushLight.shader
        s.setFloatUniform("eye", eyeX / SCREEN_H, eyeY / SCREEN_H); s.setFloatUniform("go", go()); s.setFloatUniform("v", clamp01(rush())); s.setFloatUniform("rest", t)
        rushLight.draw(drawContext.canvas.nativeCanvas, size.width, size.height, t)
    }
}

// ---------------------------------------------------------------- the gate's pictures

/** What belongs to a painted picture besides the picture itself: its light, a tiny soft copy, and where its important part is. */
internal class Extra(val accent: FloatArray, val far: Bitmap?, val ox: Float = 0f, val oy: Float = 0f)
internal val extras = ConcurrentHashMap<String, Extra>()

/** The strongest colour of a picture: its light. */
internal fun accentOf(b: Bitmap): FloatArray {
    val w = 32; val h = 24; val s = Bitmap.createScaledBitmap(b, w, h, true).let { if (it.config == Bitmap.Config.HARDWARE) it.copy(Bitmap.Config.ARGB_8888, false) else it }
    val px = IntArray(w * h); s.getPixels(px, 0, w, 0, 0, w, h); val v = FloatArray(3)
    for (p in px) { val r = p shr 16 and 255; val g = p shr 8 and 255; val l = p and 255; val q = (maxOf(r, g, l) - minOf(r, g, l)) / 255f; val k = q * q + 0.0005f; v[0] += r * k; v[1] += g * k; v[2] += l * k }
    val top = max(0.001f, maxOf(v[0], v[1], v[2])); val floor = floatArrayOf(0.013f, 0.176f, 0.42f)
    return FloatArray(3) { min(1f, v[it] / top * 0.58f + floor[it]) }
}

/** A picture as the gate shows it. */
internal class GatePic(b: Bitmap, e: Extra) {
    val w = b.width.toFloat(); val h = b.height.toFloat(); val accent = e.accent; val ox = e.ox; val oy = e.oy
    val big = BitmapShader(b, Shader.TileMode.MIRROR, Shader.TileMode.MIRROR).apply { filterMode = BitmapShader.FILTER_MODE_LINEAR }
    val fw = (e.far?.width ?: b.width).toFloat(); val fh = (e.far?.height ?: b.height).toFloat()
    val far = BitmapShader(e.far ?: b, Shader.TileMode.MIRROR, Shader.TileMode.MIRROR).apply { filterMode = BitmapShader.FILTER_MODE_LINEAR }
}

/** A moment of the gate: [a] turning into [b] by [f]; [up] 0 = systems (lower, a little bigger), 1 = games. */
internal class GateShot(val a: GatePic?, val b: GatePic?, val f: Float, val up: Float)

internal object Gates {
    /** The picture shown last: changing the system inside a game list goes from it to the new one. */
    var last: GatePic? = null
    private val dark by lazy { Bitmap.createBitmap(intArrayOf(0xFF0A142E.toInt(), 0xFF0A142E.toInt(), 0xFF0A142E.toInt(), 0xFF0A142E.toInt()), 2, 2, Bitmap.Config.ARGB_8888).let { GatePic(it, Extra(floatArrayOf(0.10f, 0.40f, 1f), it)) } }
    private val ready = HashMap<ImageBitmap, GatePic>()
    fun of(b: ImageBitmap?, id: String): GatePic? {
        if (b == null) return null
        if (ready.size > 30) ready.clear()
        return ready.getOrPut(b) { GatePic(b.asAndroidBitmap(), extras[id] ?: Extra(floatArrayOf(0.12f, 0.45f, 1f), null)) }
    }

    fun draw(c: android.graphics.Canvas, w: Float, h: Float, t: Float, s: GateShot, go: Float, soft: Boolean) {
        // A picture that isn't there yet: only the other one.
        var a = s.a; var b = s.b; var f = s.f
        if (b == null || f <= 0f) { b = a; f = 0f }
        if (a == null) { a = b ?: dark; b = a; f = 0f }
        if (f >= 1f) { a = b; f = 0f }
        val p = gateLight.shader; val x = a!!; val y = b!!; val up = ease(clamp01(s.up * 1.6f))
        p.setInputShader("A", x.big); p.setInputShader("B", y.big); p.setInputShader("Af", x.far); p.setInputShader("Bf", y.far)
        p.setFloatUniform("as", x.w, x.h); p.setFloatUniform("bs", y.w, y.h); p.setFloatUniform("afs", x.fw, x.fh); p.setFloatUniform("bfs", y.fw, y.fh); p.setFloatUniform("ao", x.ox, x.oy); p.setFloatUniform("bo", y.ox, y.oy)
        p.setFloatUniform("ca", x.accent); p.setFloatUniform("cb", y.accent)
        p.setFloatUniform("f", f); p.setFloatUniform("at", go); p.setFloatUniform("pr", blend(1f, 0.98f, up)); p.setFloatUniform("calm", s.up); p.setFloatUniform("soft", if (soft) 1f else 0f); p.setFloatUniform("pc", 0f, blend(0.055f, 0.108f, up))
        gateLight.draw(c, w, h, t)
    }
}

/** The gate over the whole screen. [shot] null = nothing to draw (something covers it). */
@Composable
internal fun GateView(go: () -> Float, shot: () -> GateShot?) {
    val look = LocalLook.current; val moving = look.motion != Motion.None
    val beat = rememberBeat(moving)
    Canvas(Modifier.fillMaxSize()) {
        val t = if (moving) beat.floatValue else 20f; val s = shot() ?: return@Canvas
        Gates.draw(drawContext.canvas.nativeCanvas, size.width, size.height, t, s, go(), look.motion == Motion.Fade)
    }
}

// ---------------------------------------------------------------- pictures

/** A picture with round corners and a fine light edge already in it, with a see-through margin (smooth edges when it is turned). */
internal fun framed(src: Bitmap, from: RectF, w: Int, h: Int, k: Float, r: Float, edge: Float): Bitmap {
    Halo.prepare(w / k, h / k, r)
    val out = Bitmap.createBitmap(w + 2 * MARGIN, h + 2 * MARGIN, Bitmap.Config.ARGB_8888); val c = android.graphics.Canvas(out); val m = MARGIN.toFloat()
    val all = RectF(m, m, m + w, m + h); val p = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    p.shader = BitmapShader(src, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP).apply { setLocalMatrix(Matrix().apply { setRectToRect(from, all, Matrix.ScaleToFit.FILL) }) }
    c.drawRoundRect(all, r * k, r * k, p)
    for ((wide, a) in listOf(3.2f to 0.30f, 1.4f to 0.55f)) { val i = wide * k / 2; c.drawRoundRect(RectF(all.left + i, all.top + i, all.right - i, all.bottom - i), r * k - i, r * k - i, Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = wide * k; color = 0xFF99CCFF.toInt(); alpha = (a * edge * 255).roundToInt() }) }
    return out
}

/** No picture: the name on dark blue. */
internal fun nameCard(name: String, w: Int, h: Int, k: Float): Bitmap = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888).also {
    val c = android.graphics.Canvas(it)
    c.drawPaint(Paint(Paint.DITHER_FLAG).apply { shader = android.graphics.LinearGradient(0f, 0f, 0f, h.toFloat(), 0xFF24427F.toInt(), 0xFF0C1A3C.toInt(), Shader.TileMode.CLAMP) })
    if (name.isEmpty()) return@also
    val t = TextPaint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFFF5F7FC.toInt(); textSize = min(26f * k, h / 8f); typeface = android.graphics.Typeface.DEFAULT_BOLD }
    val l = StaticLayout.Builder.obtain(name, 0, name.length, t, (w * 0.84f).toInt()).setAlignment(Layout.Alignment.ALIGN_CENTER).setMaxLines(6).setEllipsize(TextUtils.TruncateAt.END).build()
    c.translate(w * 0.08f, (h - l.height) / 2f); l.draw(c)
}

/** A system's picture filling [w] x [h] dots (4:3), and the part of it to use. */
internal fun systemArt(e: SystemEntry, file: File?, w: Int, h: Int, k: Float, read: (File, Int, Int) -> Bitmap?): Pair<Bitmap, RectF> {
    val frame = framing(e.def.id, file?.path?.contains("/mine/") == true)
    val src = file?.let { read(it, (w * frame.first).toInt(), (h * frame.first).toInt()) } ?: return nameCard(e.def.name, w, h, k * 1.6f).let { it to RectF(0f, 0f, w.toFloat(), h.toFloat()) }
    return src to RectF(Scene.window(src, w, h, frame))
}

/** A game's picture filling [w] x [h] dots; without one its cover, darkened; without that plain blue. */
internal fun gameArt(f: GameFiles, w: Int, h: Int, read: (File, Int, Int) -> Bitmap?): Pair<Bitmap, RectF> {
    val art = f.back?.let { read(it, w, h) }
    if (art != null) return art to RectF(Scene.window(art, w, h, 1f to 0.5f))
    val all = RectF(0f, 0f, w.toFloat(), h.toFloat())
    val cover = f.cover?.let { read(it, w, h) } ?: return nameCard("", w, h, 1f) to all
    return Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888).also { val c = android.graphics.Canvas(it); c.drawBitmap(cover, Scene.window(cover, w, h, 1f to 0.5f), all, Paint(Paint.FILTER_BITMAP_FLAG)); c.drawColor(0x8C06122E.toInt()) } to all
}

/** A cover as it stands in space: its own shape, as big as fits in [maxW] x [maxH] units. */
internal fun coverPic(g: Game, f: GameFiles, maxW: Float, maxH: Float, k: Float, read: (File, Int, Int) -> Bitmap?): Bitmap {
    val b = f.cover?.let { read(it, (maxW * k).roundToInt(), (maxH * k * 0.75f).roundToInt()) }
    val shape = if (b != null) b.width.toFloat() / b.height else 0.72f; val s = min(maxW / shape, maxH); val w = (s * shape * k).roundToInt(); val h = (s * k).roundToInt()
    val src = b ?: nameCard(g.name, w, h, k)
    return framed(src, RectF(0f, 0f, src.width.toFloat(), src.height.toFloat()), w, h, k, 5f, 0.45f)
}

// ---------------------------------------------------------------- flat things in 3D space

/** Where a thing stands: its middle, size, turn around its own upright axis (degrees). z = away from you. */
internal class Spot3 { var x = 0f; var y = 0f; var z = 0f; var w = 0f; var h = 0f; var ry = 0f; var a = 1f; var dim = 1f; var fog = 0f }

/** Draws them. [vx], [vy] = the far point everything runs to. */
internal class Space3 {
    var vx = 0f; var vy = 0f
    private val m = Matrix(); private val from = FloatArray(8); private val to = FloatArray(8); private val r1 = RectF(); private val r2 = RectF()
    private val p = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    private val filters = HashMap<Int, ColorFilter>()

    /** Darker, and further into the dark blue haze. */
    private fun haze(dim: Float, fog: Float): ColorFilter? {
        val d = (dim * (1f - fog) * 63).roundToInt().coerceIn(0, 63); val g = (fog * 63).roundToInt().coerceIn(0, 63)
        if (d == 63 && g == 0) return null
        return filters.getOrPut(d * 64 + g) { val v = d * 255 / 63; val k = g / 63f; val a = { c: Float -> (c * k * 255).roundToInt() }; LightingColorFilter((v shl 16) or (v shl 8) or v, (a(0.012f) shl 16) or (a(0.035f) shl 8) or a(0.115f)) }
    }
    private fun tint(c: FloatArray): ColorFilter = filters.getOrPut(-1 - (((c[0] * 31).toInt() shl 10) or ((c[1] * 31).toInt() shl 5) or (c[2] * 31).toInt())) { LightingColorFilter(((c[0] * 255).toInt() shl 16) or ((c[1] * 255).toInt() shl 8) or (c[2] * 255).toInt(), 0) }

    private fun put(c: android.graphics.Canvas, b: Bitmap, s: Spot3, dy: Float, px: Float, py: Float) {
        val hw = s.w / 2 + px; val hh = s.h / 2 + py; val y = s.y + dy
        if (s.ry == 0f) {
            val k = SPACE / (SPACE + s.z); val cx = SCREEN_W / 2 + vx + (s.x - vx) * k; val cy = SCREEN_H / 2 - (vy + (y - vy) * k)
            r1.set(cx - hw * k, cy - hh * k, cx + hw * k, cy + hh * k); c.drawBitmap(b, null, r1, p); return
        }
        val a = Math.toRadians(s.ry.toDouble()); val co = cos(a).toFloat(); val si = sin(a).toFloat()
        for (i in 0..3) { val lx = if (i == 0 || i == 3) -hw else hw; val ly = if (i < 2) hh else -hh; val k = SPACE / (SPACE + s.z - lx * si)
            to[2 * i] = SCREEN_W / 2 + vx + (s.x + lx * co - vx) * k; to[2 * i + 1] = SCREEN_H / 2 - (vy + (y + ly - vy) * k); from[2 * i] = if (lx < 0) 0f else b.width.toFloat(); from[2 * i + 1] = if (i < 2) 0f else b.height.toFloat() }
        if (m.setPolyToPoly(from, 0, to, 0, 4)) c.drawBitmap(b, m, p)
    }

    /** A picture made by [framed], with a soft shadow and light around it. */
    fun panel(c: android.graphics.Canvas, b: Bitmap?, s: Spot3, corner: Float, shadow: Float, light: Float, colour: FloatArray, /** Its usual size: the shadow is made for that one and stretched. */ w: Float = s.w, h: Float = s.h) {
        if (s.a <= 0.004f || s.z < -SPACE * 0.94f || b == null) return
        p.colorFilter = null; p.blendMode = BlendMode.SRC_OVER
        if (shadow > 0f) { p.alpha = (s.a * shadow * 255).roundToInt(); put(c, Halo.shadow(w, h, corner), s, -10f, Halo.SOFT, Halo.SOFT) }
        if (light > 0.01f) { p.alpha = (s.a * light * 255).roundToInt(); p.colorFilter = tint(colour); p.blendMode = BlendMode.PLUS; put(c, Halo.light(w, h, corner), s, 0f, Halo.WIDE, Halo.WIDE); p.blendMode = BlendMode.SRC_OVER }
        p.colorFilter = haze(s.dim, s.fog); p.alpha = (s.a * 255).roundToInt()
        put(c, b, s, 0f, s.w * MARGIN / (b.width - 2 * MARGIN), s.h * MARGIN / (b.height - 2 * MARGIN))
    }
}
internal const val SPACE = 900f

/** Shadows and light around a rounded box: small soft pictures, made once per size and stretched. */
internal object Halo {
    const val SOFT = 26f; const val WIDE = 96f
    private val made = ConcurrentHashMap<Int, Bitmap>()
    /** Made while its picture is painted (not on the screen's own thread, where it would cost a frame). */
    fun prepare(w: Float, h: Float, r: Float) { get(w, h, r, false); get(w, h, r, true) }
    fun shadow(w: Float, h: Float, r: Float) = get(w, h, r, false)
    fun light(w: Float, h: Float, r: Float) = get(w, h, r, true)
    /** Sizes in steps of 16 units: the pictures are soft and get stretched. */
    private fun get(w: Float, h: Float, r: Float, light: Boolean): Bitmap {
        val a = (w / 16).roundToInt(); val b = (h / 16).roundToInt()
        return made.getOrPut((a shl 12) or (b shl 2) or (if (light) 1 else 0) or (if (r > 8f) 2 else 0)) { paint(a * 16f, b * 16f, r, light) }
    }
    private fun paint(w: Float, h: Float, r: Float, light: Boolean): Bitmap {
        val pad = if (light) WIDE else SOFT; val q = 5f; val bw = ((w + 2 * pad) / q).roundToInt(); val bh = ((h + 2 * pad) / q).roundToInt(); val px = IntArray(bw * bh)
        for (y in 0 until bh) for (x in 0 until bw) {
            val dx = abs((x + 0.5f) / bw - 0.5f) * (w + 2 * pad) - w / 2 + r; val dy = abs((y + 0.5f) / bh - 0.5f) * (h + 2 * pad) - h / 2 + r
            val d = hypot(max(dx, 0f), max(dy, 0f)) + min(max(dx, dy), 0f) - r
            // Under the picture itself the light goes on: no dark line where the stretched picture ends.
            val v = if (light) exp(-max(d, 0f) / 22f) * clamp01((WIDE - d) / 30f) * step01(-14f, -2f, d) else step01(SOFT, -SOFT, d)
            val i = (v * 255).roundToInt(); px[y * bw + x] = if (light) (i shl 24) or 0xFFFFFF else i shl 24
        }
        return Bitmap.createBitmap(px, bw, bh, Bitmap.Config.ARGB_8888).also { it.prepareToDraw() }
    }
}

/** Animation "Fade": two whole sets, each standing still, one fading out while the other fades in. Else one that moves. */
@Composable
internal fun Sets(look: Look, g: Glider, set: @Composable (() -> Float) -> Unit) {
    if (look.motion != Motion.Fade) { set(g.at); return }
    for (p in 0..1) key(p) {
        val c = remember(g) { derivedStateOf { floor(g.at()).toInt().let { if (Math.floorMod(it, 2) == p) it else it + 1 } } }
        Box(Modifier.fillMaxSize().graphicsLayer { alpha = ease(clamp01(1f - abs(c.value - g.at()))) }) { set { c.value.toFloat() } }
    }
}

/** 1 = standing on something, 0 = on the way: for the writing that belongs to it. */
internal fun near(d: Float) = clamp01(1f - abs(d) * 2.4f)
