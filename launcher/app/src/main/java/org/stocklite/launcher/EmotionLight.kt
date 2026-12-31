package org.stocklite.launcher

import android.graphics.Bitmap
import android.graphics.SurfaceTexture
import android.opengl.EGL14
import android.opengl.EGLConfig
import android.opengl.EGLContext
import android.opengl.EGLDisplay
import android.opengl.EGLSurface
import android.opengl.GLES30.*
import android.opengl.GLUtils
import android.os.Handler
import android.os.HandlerThread
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.Executors
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.floor
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sin

// The graphics of the Emotion theme: columns and a few glass cubes in deep blue mist, a logo that comes together out of smears of light, a circle of seven lights
// beside the name of a game, and all of it a little soft, like an old TV on its AV cable. Real 3D, so it has a drawing thread of its own (OpenGL).
// The numbers come from the approved mock-up (build/theme-demo/workshop6): 960 x 720 units, 0,0 = the middle, y goes up. Everything is drawn at 640 x 480.

/** A picture the light needs: [id] says which one, [load] reads it (on a background thread). */
internal class LightPic(val id: String, val load: () -> Bitmap?) { override fun equals(other: Any?) = other is LightPic && other.id == id; override fun hashCode() = id.hashCode() }

/** Writing (its picture is made at two thirds): the middle of it in units from the top left. */
internal data class LightWord(val pic: LightPic, val x: Float, val y: Float, val a: Float, val flip: Boolean = false, val snap: Boolean = true,
    /** On its way in or out: it breaks up into fine lines, and nothing of it shows outside [from]..[to] (units). */
    val comb: Float = 0f, val from: Float = 0f, val to: Float = 960f)

/** A column: one game that was started. [h] 0..1 = how high (the more often, the higher), [spot] = its place (0 = the first game started in that system). */
internal class LightColumn(val path: String, val h: Float, val spot: Int)
/** The columns of one system. Every system fills the places in an order of its own ([seed]), so each has its own pattern. */
internal class LightBoard(columns: List<LightColumn>, seed: Int) {
    /** What stands on each place of [GRID]; null = nothing. */
    val at = arrayOfNulls<LightColumn>(GRID.size)
    init { if (columns.isNotEmpty()) { val o = order(seed); for (c in columns) o.getOrNull(c.spot)?.let { at[it] = c } } }
    companion object {
        val NONE = LightBoard(emptyList(), 0)
        /** The places near the middle first. */
        private fun order(seed: Int) = GRID.indices.sortedBy { i -> val (x, y) = GRID[i]; hypot(x * 0.82f, y.toFloat()) + 1.7f * rnd(x * 7 + y * 13 + 90 + Math.floorMod(seed, 997)) }
    }
}

/** One moment. [logoForm] 0..1 = how far the logo has come together, [logoOut] = it is leaving (melts the other way round). */
internal data class LightShot(
    val t: Float, val go: Float, val act: Float,
    /** Seconds since a system was opened (0 = systems, [LIGHT_OPEN] = the games are there); [back] = on the way back. */
    val o: Float, val back: Boolean,
    val logo: LightPic?, val logoForm: Float, val logoA: Float, val logoOut: Boolean,
    val board: LightBoard,
    /** The game in front: its column shines. */
    val gameAct: Float, val pick: String?, val ring: Float, val ringX: Float, val words: List<LightWord>,
    /** 0 = dark .. 1: a page that has just been opened comes out of the dark. */
    val come: Float = 1f,
    /** Apps: the icon in the middle of the circle, how wide (units) and how bright. */
    val icon: LightPic? = null, val iconW: Float = 0f, val iconA: Float = 0f,
    /** Over every page: the writing that always stays (clock, battery) and the choice behind X; [menu] 0..1 = how dark everything else is, [dot] = the small light beside what is in use. */
    val menu: Float = 0f, val top: List<LightWord> = emptyList(), val dot: FloatArray? = null,
)
internal const val LIGHT_OPEN = 1.6f

private const val NOISE_ = """
const float PI=3.14159265;
float hash(vec2 p){ p=fract(p*vec2(123.34,456.21)); p+=dot(p,p+45.32); return fract(p.x*p.y); }
float noise(vec2 p){ vec2 i=floor(p), f=fract(p); f=f*f*f*(f*(f*6.-15.)+10.); return mix(mix(hash(i),hash(i+vec2(1,0)),f.x),mix(hash(i+vec2(0,1)),hash(i+vec2(1,1)),f.x),f.y); }
float fbm(vec2 p){ return noise(p)*.55+noise(p*2.1+7.)*.28+noise(p*4.3+3.)*.17; }
"""
private const val WHOLE = "out vec2 uv; void main(){ vec2 a=vec2(gl_VertexID&1,gl_VertexID>>1); uv=a; gl_Position=vec4(a*2.-1.,0.,1.); }"
private fun full(body: String, dith: Boolean = true) = "in vec2 uv; out vec4 o; uniform float t; uniform sampler2D A;\n$NOISE_$body\nvoid main(){ vec2 p=(uv-.5)*vec2(4./3.,1.); vec4 c=px(p); " +
    (if (dith) "c.rgb+=(hash(gl_FragCoord.xy+fract(t))-.5)/255.*1.5*c.a;" else "") + " o=vec4(max(c.rgb,0.),c.a); }"

// Columns and glass cubes: each kind is one single command, however many there are.
private const val BLOCK_V = """
layout(location=0) in vec4 c_l; layout(location=1) in vec4 h_a; layout(location=2) in vec3 r0; layout(location=3) in vec3 r1; layout(location=4) in vec3 r2;
uniform mat3 G; uniform vec3 sh; out vec3 q, nr, vw; out vec2 e; flat out int fc; flat out vec3 hs; flat out vec2 k_; flat out mat3 M;
void main(){ int i=gl_VertexID, f=i/6, k=i%6; vec2 s=vec2(k==1||k==2||k==4?1.:-1.,k==2||k==4||k==5?1.:-1.); vec3 n,v; hs=h_a.xyz; mat3 R=mat3(r0,r1,r2); float sg=f%2==0?1.:-1.; int ax=f/2;
  if(ax==0){ n=vec3(sg,0,0); v=vec3(sg,s); e=s*hs.yz; } else if(ax==1){ n=vec3(0,sg,0); v=vec3(s.x,sg,s.y); e=s*hs.xz; } else { n=vec3(0,0,sg); v=vec3(s,sg); e=s*hs.xy; }
  M=G*R; q=v; fc=ax; nr=M*n; bool end=ax==2&&sg>0.; vw=G*(R*(v*hs)+c_l.xyz)+sh; k_=vec2(c_l.w,h_a.w); float d=900.+vw.z; gl_Position=vec4(vw.x/480.,vw.y/360.,(d*(7040./6960.)-2.*7000.*40./6960.)/900.,d/900.); vec3 u=ax==0?vec3(sg,0,0):ax==1?vec3(0,sg,0):vec3(0,0,sg); if(dot(nr,G*(R*(u*hs)+c_l.xyz)+sh+vec3(0,0,900))>=-.5||(end&&hs.z>900.)) gl_Position=vec4(2,2,2,1); }"""
private const val BLOCK_IN = "in vec3 q, nr, vw; in vec2 e; flat in int fc; flat in vec3 hs; flat in vec2 k_; flat in mat3 M; out vec4 o;\n"
private const val COLUMN = BLOCK_IN + """
void main(){ float lum=k_.x, al=k_.y; vec3 n=normalize(nr), G_=vec3(.80,.83,1.), c; vec2 h=fc==0?hs.yz:fc==1?hs.xz:hs.xy, b=h-abs(e); float d=min(b.x,b.y), w=max(fwidth(d),.5), fog=exp(-max(vw.z,0.)/1500.);
  if(fc==2){ c=G_*lum*(.95+.05*q.y); c+=G_*.20*lum*smoothstep(3.+w,0.,d); c*=fog; }
  else { float dn=(q.z*.5+.5)*hs.z*2., k=exp(-dn/300.); vec2 L=normalize(-vw.xy+.001); float l=.16+.84*pow(max(dot(n.xy,L),0.),1.3); c=G_*vec3(.90,.92,1.)*lum*.60*l*k*fog+vec3(.020,.035,.16)*l*exp(-dn/900.)*fog; al*=smoothstep(.02,.30,k); }
  o=vec4(c*al,al); }"""
/** Glass: the light goes in, crosses the cube, leaves through another side, and shows a bent piece of what is behind. */
private const val GLASS = BLOCK_IN + """uniform sampler2D A;
void main(){ vec3 V=normalize(vw-vec3(0.,0.,-900.)), n=normalize(nr); float nv=max(-dot(n,V),0.); vec2 h=fc==0?hs.yz:fc==1?hs.xz:hs.xy, b=h-abs(e); float d=min(b.x,b.y), w=max(fwidth(d),.5);
  vec3 r=refract(V,n,.74), l=r*M, t=(sign(l)-q)/(l+sign(l)*1e-4); float x=min(t.x,min(t.y,t.z)); vec3 ne=t.x<=x?vec3(sign(l.x),0,0):t.y<=x?vec3(0,sign(l.y),0):vec3(0,0,sign(l.z)); vec3 m=M*ne, g=refract(r,-m,1.35); if(dot(g,g)<.01) g=reflect(r,-m);
  vec2 p=gl_FragCoord.xy/vec2(640,480)+clamp(g.xy/max(g.z,.35)-V.xy/V.z,-1.6,1.6)*vec2(.12,.16)+r.xy*x*hs.x*vec2(1./960.,1./720.);
  p=1.-abs(1.-abs(p)); vec3 c=textureLod(A,p,0.).rgb*.86; float f=.35+.65*abs(dot(m,normalize(vec3(.4,.7,-.55)))), k=.4+.6*abs(dot(n,normalize(vec3(-.35,.6,-.7))));
  c+=vec3(.95,.97,1.)*(.020*k+.016*f+.05*pow(1.-nv,3.)+.030*smoothstep(3.+w,0.,d))*k_.x; float al=k_.y*smoothstep(-.5,3.5+w,d); o=vec4(c*al,al); }"""

// The little lights and their tails: short round lines, all in one command.
private const val LINE_V = """
layout(location=0) in vec4 p_; layout(location=1) in vec4 w_c; layout(location=2) in vec3 a_; out vec2 l; flat out float half_, r, blur; flat out vec2 a; flat out vec3 c;
void main(){ vec2 k=vec2(gl_VertexID&1,gl_VertexID>>1)*2.-1., d=p_.zw-p_.xy; float L=length(d); d=L>.001?d/L:vec2(1,0); r=w_c.x*.5; half_=max(L*.5-r,0.); a=a_.xz; blur=a_.y; c=w_c.yzw; l=k*(vec2(max(L*.5,r),r)+max(2.,blur)); vec2 q=(p_.xy+p_.zw)*.5+d*l.x+vec2(-d.y,d.x)*l.y; gl_Position=vec4(q/vec2(480,360),0.,1.); }"""
/** a.y = 1: light that adds up. */
private const val LINE_F = "in vec2 l; flat in float half_, r, blur; flat in vec2 a; flat in vec3 c; out vec4 o; void main(){ float d=length(vec2(max(abs(l.x)-half_,0.),l.y))-r, w=blur>0.?blur:max(fwidth(d),.0001), k=smoothstep(w,-w,d)*a.x; o=vec4(c*k,k*(1.-a.y)); }"

/** The blue of a real console's start, measured in a recording of one. */
private val MIST = full("""uniform float act, go, lv; vec4 px(vec2 p){ vec2 q=p-vec2(-.03,.025); vec2 w=q*1.7+vec2(t*.012,-t*.008); float a=fbm(w+vec2(fbm(w*1.5+t*.022),fbm(w*1.4+4.-t*.018))*1.35+go*.25), b=fbm(w*2.6+9.-t*.03+a); float m=smoothstep(.30,.80,a*.70+b*.40);
  float e=smoothstep(.49,.08,length(q*vec2(.94,1.06))+(noise(p*3.1+7.+t*.015)-.5)*.27); if(e<=0.) return vec4(0,0,0,1); float v=fbm(p*5.2+vec2(a*1.6,b*1.3)+t*.02);
  vec3 c=vec3(.074,.125,.41)*e*(.34+.95*smoothstep(.25,.85,v))*(1.+.45*act)+vec3(.05,.07,.13)*pow(m,3.)*e*.5; return vec4(c*lv,1.); }""", false)

/** A dark edge round the logo: it has to stand out from many columns. */
private const val DARK_EDGE = "uniform vec2 c_, sz; float dark(vec2 p){ vec2 u=(p-c_)/sz+.5, v=clamp(u,.004,.996); return min(.80,(textureLod(A,vec2(v.x,1.-v.y),3.5).a+textureLod(A,vec2(v.x,1.-v.y),5.).a)*.75)*exp(-length((u-v)*sz)*38.); }\n"
/** The system's logo made of light: it comes together out of violet smears. */
private val SMEAR_LOGO = full(DARK_EDGE + """uniform float form, a_, out_; float lay(vec2 p, float lod){ vec2 u=(p-c_)/sz+.5, v=clamp(u,.004,.996); float o=length((u-v)*sz); return textureLod(A,vec2(v.x,1.-v.y),lod).a*exp(-o*(95./(1.+lod*1.3))); }
vec4 px(vec2 p){ vec2 q=(p-c_)/sz.y; vec3 W=vec3(.93,.95,1.), Vi=vec3(.15,.27,.78); float ux=(p.x-c_.x)/sz.x; vec3 c=vec3(0); float n=noise(vec2(q.x*1.5+7.+out_*5.,3.)), f1=clamp(form*1.75-.30*abs(ux)*2.-.45*n,0.,1.), s=1.-f1*f1*(3.-2.*f1); vec2 dir=vec2(noise(q*.8+3.)-.5,noise(q*.8+11.)-.5)*vec2(1.5,2.6)+vec2(-q.y*.5,q.x*.22)*(1.-2.*out_); float ns=0.; if(s<.003){ c=W*lay(p,0.); return vec4(c*smoothstep(0.,.20,form+f1)*a_,dark(p)*smoothstep(.55,1.,form)*a_); }
  float j=(hash(gl_FragCoord.xy)-.5)*.9; for(int i=0;i<14;i++){ float k=clamp((float(i)+j)/13.,0.,1.), g=1.-.62*k; vec2 pp=p+dir*s*(.05+k)*.62*sz.y; c+=mix(W,Vi,clamp(k*1.25*s+s*.25,0.,1.))*lay(pp,s*(2.6+1.9*k))*g; ns+=g; } c/=ns; c*=(1.+1.6*s)*smoothstep(0.,.20,form+f1); return vec4(c*a_,dark(p)*smoothstep(.55,1.,form)*a_); }""")
/** Standing still nothing has to melt: one look into the picture gives exactly the same. */
private val REST_LOGO = full(DARK_EDGE + "uniform float a_; vec4 px(vec2 p){ vec2 u=(p-c_)/sz+.5, v=clamp(u,.004,.996); return vec4(vec3(.93,.95,1.)*textureLod(A,vec2(v.x,1.-v.y),0.).a*exp(-length((u-v)*sz)*95.)*a_,dark(p)*a_); }")

private const val COPY = "in vec2 uv; out vec4 o; uniform sampler2D A; uniform float dith, t; float h(vec2 p){ p=fract(p*vec2(123.34,456.21)); p+=dot(p,p+45.32); return fract(p.x*p.y); } void main(){ o=texture(A,uv); o.rgb=max(o.rgb+(h(gl_FragCoord.xy+fract(t))-.5)*dith,0.); }"
/** Writing: a picture at its place (units). */
private const val STAMP_V = "uniform vec4 at_; out vec2 uv; void main(){ vec2 a=vec2(gl_VertexID&1,gl_VertexID>>1); uv=vec2(a.x,1.-a.y); gl_Position=vec4((at_.xy+(a-.5)*at_.zw)/vec2(480,360),0.,1.); }"
private const val STAMP_F = "in vec2 uv; out vec4 o; uniform sampler2D A; uniform float a_, comb; uniform vec2 cut; void main(){ float x=gl_FragCoord.x, s=.5+.5*sin(x*2.3+sin(floor(x/7.)*12.9)*3.); o=texture(A,uv)*a_*mix(1.,.30+.95*s*s,comb)*step(cut.x,x)*step(x,cut.y); }"
/** Eight by eight dots become one. */
private const val SMALL = "in vec2 uv; out vec4 o; uniform sampler2D A; void main(){ vec3 c=vec3(0); for(int y=0;y<4;y++) for(int x=0;x<4;x++) c+=textureLod(A,uv+(vec2(x,y)*2.-3.)/vec2(640,480),0.).rgb; o=vec4(c/16.,1.); }"
private const val GLOW = "in vec2 uv; out vec4 o; uniform sampler2D A; void main(){ vec3 b=vec3(0); for(int i=0;i<8;i++){ float a=float(i)*.785; vec2 q=uv+vec2(cos(a+.4),sin(a+.4)*1.33)*.05, d=vec2(.0125,.0167); b+=textureLod(A,uv+vec2(cos(a),sin(a)*1.33)*.016,0.).rgb+(textureLod(A,q+d,0.).rgb+textureLod(A,q-d,0.).rgb+textureLod(A,q+vec2(d.x,-d.y),0.).rgb+textureLod(A,q+vec2(-d.x,d.y),0.).rgb)*.2; } o=vec4(b/14.4,1.); }"
/** The AV cable: soft, colours softer than the light, black almost black. */
private const val CABLE = """in vec2 uv; out vec4 o_; uniform sampler2D A, B; uniform float t; float h(vec2 p){ p=fract(p*vec2(123.34,456.21)); p+=dot(p,p+45.32); return fract(p.x*p.y); }
const float soft=.85; void main(){ vec2 s=vec2(1./640.,1./480.); vec3 K=vec3(.299,.587,.114); float g1=exp(-.5/(soft*soft)), g2=exp(-2./(soft*soft)), w=g1+g2, x=1.+g2/w, y=.45*soft, l=0.;
  for(int i=-1;i<=1;i+=2){ float v=y*float(i); l+=dot(texture(A,uv+vec2(0.,v)*s).rgb+(texture(A,uv+vec2(-x,v)*s).rgb+texture(A,uv+vec2(x,v)*s).rgb)*w,K); } l/=2.*(1.+2.*w);
  vec3 c=texture(A,uv+vec2(1.5,0.)*s).rgb*.30+(texture(A,uv+vec2(-1.9,0.)*s).rgb+texture(A,uv+vec2(4.9,0.)*s).rgb)*.235+(texture(A,uv+vec2(-5.3,0.)*s).rgb+texture(A,uv+vec2(8.3,0.)*s).rgb)*.115;
  vec3 o=l+(c-dot(c,K))*.86+texture(B,uv).rgb*.30; o*=1.10; o=mix(o,.70+.30*(1.-exp(-(o-.70)/.30)),step(.70,o)); o=o*.977+vec3(.0064,.0064,.0067); vec2 p=(uv-.5)*vec2(4./3.,1.); o*=1.-.10*smoothstep(.45,.85,length(p)); o_=vec4(o+(h(gl_FragCoord.xy+fract(t))-.5)/255.*1.5,1.); }"""

private class Prog(vs: String, fs: String) {
    val p = glCreateProgram()
    private val at = HashMap<String, Int>()
    init {
        for ((k, s) in listOf(GL_VERTEX_SHADER to vs, GL_FRAGMENT_SHADER to fs)) {
            val o = glCreateShader(k); glShaderSource(o, "#version 300 es\nprecision highp float;\nprecision highp int;\n$s"); glCompileShader(o)
            val ok = IntArray(1); glGetShaderiv(o, GL_COMPILE_STATUS, ok, 0); if (ok[0] == 0) error(glGetShaderInfoLog(o)); glAttachShader(p, o)
        }
        glLinkProgram(p); val ok = IntArray(1); glGetProgramiv(p, GL_LINK_STATUS, ok, 0); if (ok[0] == 0) error(glGetProgramInfoLog(p))
    }
    fun u(n: String) = at.getOrPut(n) { glGetUniformLocation(p, n) }
    fun f(n: String, a: Float) = glUniform1f(u(n), a)
    fun f(n: String, a: Float, b: Float) = glUniform2f(u(n), a, b)
}

/** An OpenGL picture that can also be drawn into. */
private class Sheet(val w: Int, val h: Int, format: Int, mips: Boolean) {
    val t: Int; val b: Int
    init {
        val i = IntArray(1); glGenTextures(1, i, 0); t = i[0]; glGenFramebuffers(1, i, 0); b = i[0]
        glActiveTexture(GL_TEXTURE0); glBindTexture(GL_TEXTURE_2D, t); glTexStorage2D(GL_TEXTURE_2D, if (mips) 7 else 1, format, w, h); smooth(mips)
        glBindFramebuffer(GL_FRAMEBUFFER, b); glFramebufferTexture2D(GL_FRAMEBUFFER, GL_COLOR_ATTACHMENT0, GL_TEXTURE_2D, t, 0)
    }
}
private fun smooth(mips: Boolean) {
    glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MIN_FILTER, if (mips) GL_LINEAR_MIPMAP_LINEAR else GL_LINEAR); glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MAG_FILTER, GL_LINEAR)
    glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_WRAP_S, GL_CLAMP_TO_EDGE); glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_WRAP_T, GL_CLAMP_TO_EDGE)
}

private fun rnd(n: Int): Float { val s = sin(n * 127.1 + 11.7) * 43758.5453; return (s - floor(s)).toFloat() }
/** Turned around x, then y, then z (degrees), written column by column into [m] from [i] on. */
private fun turn(m: FloatArray, i: Int, rx: Float, ry: Float, rz: Float) {
    val d = (PI / 180).toFloat(); val sx = sin(rx * d); val cx = cos(rx * d); val sy = sin(ry * d); val cy = cos(ry * d); val sz = sin(rz * d); val cz = cos(rz * d)
    m[i] = cy * cz; m[i + 1] = cx * sz - sx * sy * cz; m[i + 2] = sx * sz + cx * sy * cz
    m[i + 3] = -cy * sz; m[i + 4] = cx * cz + sx * sy * sz; m[i + 5] = sx * cz - cx * sy * sz
    m[i + 6] = -sy; m[i + 7] = -sx * cy; m[i + 8] = cx * cy
}

/** Where columns can stand: a grid around the writing. */
internal val GRID: List<Pair<Int, Int>> = buildList { for (x in -5..5) for (y in -4..4) if (abs(x) > 2 || abs(y) > 1) add(x to y) }
/** The five glass cubes of a real first start: place (units), distance, half their size. */
private val CUBES = arrayOf(floatArrayOf(-80f, 128f, 520f, 54f), floatArrayOf(290f, -40f, 420f, 34f), floatArrayOf(-385f, 214f, 180f, 43f), floatArrayOf(290f, 262f, 180f, 42f), floatArrayOf(-310f, -240f, 150f, 44f))
/** Where the seven lights of the circle come from (units from its middle) and their first colours, as in the recording. */
private val APART = arrayOf(floatArrayOf(-304f, -58f, 0.42f, 0.38f, 0.95f), floatArrayOf(-63f, 153f, 0.30f, 0.85f, 0.42f), floatArrayOf(232f, 92f, 0.25f, 0.78f, 0.82f), floatArrayOf(272f, 98f, 0.90f, 0.78f, 0.50f), floatArrayOf(296f, 63f, 0.88f, 0.42f, 0.66f), floatArrayOf(251f, -74f, 0.92f, 0.42f, 0.42f), floatArrayOf(87f, -132f, 0.88f, 0.88f, 0.88f))
private val PALE = FloatArray(GRID.size) { rnd(GRID[it].first * 5 + GRID[it].second * 17 + 200) }
private val SPARKS = arrayOf(floatArrayOf(0.95f, 0.16f, 0.22f), floatArrayOf(0.18f, 0.85f, 0.42f), floatArrayOf(0.62f, 0.60f, 1f), floatArrayOf(0.95f, 0.16f, 0.22f))
/** Two threads read the pictures for every painter there is. */
private val readers = Executors.newFixedThreadPool(2) { r -> Thread(r, "emotion pictures").apply { priority = 3; isDaemon = true } }
/** At most this much memory for pictures on the graphics chip (the longest unused go first). */
private const val PICTURES = 24 * 1024 * 1024
/** Dev flag "break": a made-up fault every 120 pictures. */
private val BREAK get() = Dev.on("break")
private const val PER = 17      // numbers per block
/** Below the ground: no column. */
private const val FLAT = -0.4f
private const val DOT = 11      // numbers per line or dot of light

/** Draws [LightShot]s into a surface, on its own thread. The newest one counts; older ones that were not drawn yet are left out. */
internal class LightPainter(private val onFirst: () -> Unit, private val onDead: () -> Unit = {}) {
    /** Every place right now: its height, how fast it moves, where it goes, how long it still waits, its shine. They rise and sink while you watch. */
    private val high = FloatArray(GRID.size) { FLAT }; private val pace = FloatArray(GRID.size); private val goal = FloatArray(GRID.size) { FLAT }; private val wait = FloatArray(GRID.size); private val lit = FloatArray(GRID.size)
    private var board: LightBoard? = null
    private var was = -1f; private var dt = 0f
    /** The circle: how far its lights have run, the step from one light to the next, how far the ring has turned. */
    private var run = 0f; private var gap = 0.35f; private var spin = 0f
    /** Seconds since the games page came up: at first the lights gather from far apart. */
    private var gather = 0f
    private val thread = HandlerThread("emotion", android.os.Process.THREAD_PRIORITY_DISPLAY).apply { start() }
    private val hand = Handler(thread.looper)
    @Volatile private var next: LightShot? = null
    @Volatile private var gone = false
    private var last: LightShot? = null

    private var dpy: EGLDisplay = EGL14.EGL_NO_DISPLAY; private var ctx: EGLContext = EGL14.EGL_NO_CONTEXT; private var cfg: EGLConfig? = null; private var out: EGLSurface = EGL14.EGL_NO_SURFACE
    private var w = 0; private var h = 0; private var first = true
    private lateinit var block: Prog; private lateinit var glass: Prog; private lateinit var line: Prog; private lateinit var mist: Prog; private lateinit var smearL: Prog; private lateinit var restL: Prog
    private lateinit var copy: Prog; private lateinit var stamp: Prog; private lateinit var small: Prog; private lateinit var glow: Prog; private lateinit var cable: Prog
    private lateinit var sheet: Sheet; private lateinit var behind: Sheet; private lateinit var fog: Sheet; private lateinit var shine: Sheet; private lateinit var tiny: Sheet
    private var many = 0; private var vbo = 0; private var vbo2 = 0; private var blocks = 0; private var dots = 0

    private class Tex(var t: Int = 0, var w: Int = 1, var h: Int = 1)
    private val pics = LinkedHashMap<String, Tex>(32, 0.75f, true)

    // ---- the safety net: whatever goes wrong here never closes frontBlue. The painter throws everything away and starts again; if that
    // doesn't help either, it stops for good and says so ([onDead]).
    private class Place(val st: Any, val w: Int, val h: Int)
    private var place: Place? = null; private var faults = 0; private var faultAt = 0L; private var dead = false
    private fun post(f: () -> Unit) = hand.post { safe(f) }
    private fun safe(f: () -> Unit) { if (!dead) try { f() } catch (e: Throwable) { fault(e) } }
    private fun fault(e: Throwable) {
        android.util.Log.e("LiteBlue", "emotion: starting the picture again", e); drop()
        val now = android.os.SystemClock.uptimeMillis(); faults = if (now - faultAt > 60_000) 1 else faults + 1; faultAt = now
        if (faults > 4) { dead = true; onDead() } else hand.postDelayed({ safe { if (!gone && out == EGL14.EGL_NO_SURFACE) place?.let { p -> start(p.st, p.w, p.h); (next ?: last)?.let { paint(it) } } } }, 200L * faults)
    }
    /** Everything the graphics chip holds for us, gone. */
    private fun drop() { runCatching { leave() }; if (ctx != EGL14.EGL_NO_CONTEXT) runCatching { EGL14.eglDestroyContext(dpy, ctx) }; ctx = EGL14.EGL_NO_CONTEXT; pics.clear() }

    private val draw = Runnable { val s = next; next = null; if (s != null) { last = s; safe { paint(s) } } }
    fun show(s: LightShot) { val idle = next == null; next = s; if (idle && !gone) hand.post(draw) }
    /** These will be needed soon. */
    fun want(l: List<LightPic>) { if (!gone) post { if (ctx != EGL14.EGL_NO_CONTEXT && out != EGL14.EGL_NO_SURFACE) for (p in l) tex(p) } }

    /** [st] = a SurfaceTexture (inside the app's own picture) or a Surface (a layer of its own under the app). */
    fun open(st: Any, w: Int, h: Int) = hand.post { if (!gone) { place = Place(st, w, h); safe { start(st, w, h); (next ?: last)?.let { paint(it) } } } }
    fun close(st: SurfaceTexture) { if (!hand.post { place = null; runCatching { leave() }; st.release() }) st.release() }
    /** For a layer of its own: only comes back when nothing is drawn there any more (Android takes it away right after). */
    fun closeNow() { val d = java.util.concurrent.CountDownLatch(1); if (hand.post { place = null; runCatching { leave() }; d.countDown() }) d.await(500, java.util.concurrent.TimeUnit.MILLISECONDS) }
    private fun leave() { if (out != EGL14.EGL_NO_SURFACE) { EGL14.eglMakeCurrent(dpy, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_CONTEXT); EGL14.eglDestroySurface(dpy, out); out = EGL14.EGL_NO_SURFACE } }
    /** [f] once everything asked for so far is on the screen. */
    fun then(f: () -> Unit) { if (!hand.post { f() }) f() }
    fun end() { gone = true; hand.post { place = null; drop(); thread.quitSafely() } }

    private fun start(st: Any, sw: Int, sh: Int) {
        leave(); val fresh = ctx == EGL14.EGL_NO_CONTEXT
        if (fresh) {
            dpy = EGL14.eglGetDisplay(EGL14.EGL_DEFAULT_DISPLAY); val v = IntArray(2); EGL14.eglInitialize(dpy, v, 0, v, 1)
            val c = arrayOfNulls<EGLConfig>(1); val n = IntArray(1)
            EGL14.eglChooseConfig(dpy, intArrayOf(EGL14.EGL_RED_SIZE, 8, EGL14.EGL_GREEN_SIZE, 8, EGL14.EGL_BLUE_SIZE, 8, EGL14.EGL_RENDERABLE_TYPE, 0x40, EGL14.EGL_SURFACE_TYPE, EGL14.EGL_WINDOW_BIT, EGL14.EGL_NONE), 0, c, 0, 1, n, 0); cfg = checkNotNull(c[0]) { "no graphics" }
            ctx = EGL14.eglCreateContext(dpy, cfg, EGL14.EGL_NO_CONTEXT, intArrayOf(EGL14.EGL_CONTEXT_CLIENT_VERSION, 3, EGL14.EGL_NONE), 0)
        }
        // The picture is soft on purpose: more dots than 960 x 720 would not show, only cost.
        val k = min(1f, 960f / sw); w = (sw * k).toInt(); h = (sh * k).toInt(); (st as? SurfaceTexture)?.setDefaultBufferSize(w, h)
        out = EGL14.eglCreateWindowSurface(dpy, cfg, st, intArrayOf(EGL14.EGL_NONE), 0)
        check(EGL14.eglMakeCurrent(dpy, out, out, ctx)) { "no surface ${EGL14.eglGetError()}" }
        if (fresh) build()
    }

    private fun build() {
        val i = IntArray(2); glGenBuffers(2, i, 0); vbo = i[0]; vbo2 = i[1]; glGenVertexArrays(2, i, 0); blocks = i[0]; dots = i[1]
        fun parts(a: Int, b: Int, per: Int, sizes: IntArray) { glBindVertexArray(a); glBindBuffer(GL_ARRAY_BUFFER, b); var at = 0; for ((k, c) in sizes.withIndex()) { glEnableVertexAttribArray(k); glVertexAttribPointer(k, c, GL_FLOAT, false, per * 4, at * 4); glVertexAttribDivisor(k, 1); at += c }; glBindVertexArray(0) }
        parts(blocks, vbo, PER, intArrayOf(4, 4, 3, 3, 3)); parts(dots, vbo2, DOT, intArrayOf(4, 4, 3))
        block = Prog(BLOCK_V, COLUMN); glass = Prog(BLOCK_V, GLASS); line = Prog(LINE_V, LINE_F); mist = Prog(WHOLE, MIST); smearL = Prog(WHOLE, SMEAR_LOGO); restL = Prog(WHOLE, REST_LOGO)
        copy = Prog(WHOLE, COPY); stamp = Prog(STAMP_V, STAMP_F); small = Prog(WHOLE, SMALL); glow = Prog(WHOLE, GLOW); cable = Prog(WHOLE, CABLE)
        sheet = Sheet(640, 480, GL_RGBA8, false); tiny = Sheet(80, 60, GL_RGB10_A2, false); behind = Sheet(640, 480, GL_RGBA8, false); fog = Sheet(160, 120, GL_RGB10_A2, false); shine = Sheet(80, 60, GL_RGB10_A2, false)
        glGenFramebuffers(1, i, 0); many = i[0]; val r = IntArray(2); glGenRenderbuffers(2, r, 0); glBindFramebuffer(GL_FRAMEBUFFER, many)
        for ((k, f) in listOf(GL_RGBA8 to GL_COLOR_ATTACHMENT0, GL_DEPTH_COMPONENT24 to GL_DEPTH_ATTACHMENT).withIndex()) { glBindRenderbuffer(GL_RENDERBUFFER, r[k]); glRenderbufferStorageMultisample(GL_RENDERBUFFER, 4, f.first, 640, 480); glFramebufferRenderbuffer(GL_FRAMEBUFFER, f.second, GL_RENDERBUFFER, r[k]) }
        // The graphics chip finishes its programs at their first use: do that now, not in the middle of the first opening.
        glViewport(0, 0, 640, 480); glEnable(GL_BLEND); glBlendFunc(GL_ONE, GL_ONE_MINUS_SRC_ALPHA); glEnable(GL_SCISSOR_TEST); glScissor(0, 0, 8, 8)
        for (p in listOf(smearL, restL, stamp)) { glUseProgram(p.p); glUniform1i(p.u("A"), 0); p.f("sz", 1f, 1f); p.f("a_", 0f); p.f("form", 0.5f); glDrawArrays(GL_TRIANGLE_STRIP, 0, 4) }
        glDisable(GL_SCISSOR_TEST)
    }

    /** The picture as the graphics chip has it; null while it is being read (drawn again as soon as it is there). */
    private fun tex(p: LightPic?): Tex? {
        if (p == null) return null
        pics[p.id]?.let { return if (it.t != 0) it else null }
        pics[p.id] = Tex()
        readers.execute { val b = runCatching { p.load() }.getOrNull() ?: return@execute
            post {
                val e = pics[p.id] ?: return@post; if (ctx == EGL14.EGL_NO_CONTEXT || out == EGL14.EGL_NO_SURFACE) { pics.remove(p.id); return@post }
                val i = IntArray(1); glGenTextures(1, i, 0); glActiveTexture(GL_TEXTURE0); glBindTexture(GL_TEXTURE_2D, i[0]); GLUtils.texImage2D(GL_TEXTURE_2D, 0, b, 0); glGenerateMipmap(GL_TEXTURE_2D); smooth(true)
                e.w = b.width; e.h = b.height; e.t = i[0]; b.recycle()
                var full = pics.values.sumOf { it.w * it.h * 5 }
                val old = pics.entries.iterator(); while (full > PICTURES && old.hasNext()) { val x = old.next().value; if (x.t == 0 || x === e) continue; full -= x.w * x.h * 5; glDeleteTextures(1, intArrayOf(x.t), 0); old.remove() }
                if (next == null) last?.let { paint(it) }
            } }
        return null
    }

    // ---- one picture

    private val buf = ByteBuffer.allocateDirect(4 * PER * (GRID.size + CUBES.size)).order(ByteOrder.nativeOrder()).asFloatBuffer()
    private val one = FloatArray(PER); private val roll = FloatArray(9); private val lbuf = ByteBuffer.allocateDirect(4 * DOT * 160).order(ByteOrder.nativeOrder()).asFloatBuffer()

    private fun whole(p: Prog, t: Int) { glUseProgram(p.p); glActiveTexture(GL_TEXTURE0); glBindTexture(GL_TEXTURE_2D, t); glUniform1i(p.u("A"), 0) }
    private fun strip() = glDrawArrays(GL_TRIANGLE_STRIP, 0, 4)
    private fun into(b: Int, w: Int, h: Int) { glBindFramebuffer(GL_FRAMEBUFFER, b); glViewport(0, 0, w, h) }

    private fun paint(s: LightShot) {
        if (out == EGL14.EGL_NO_SURFACE || gone) return
        val o = s.o; val dive: Float; var a: Float; var b: Float; var act = s.act
        if (s.back) { a = step01(0.42f * LIGHT_OPEN, 0f, o); b = step01(0.55f * LIGHT_OPEN, LIGHT_OPEN, o); dive = (1 - a) * 260f }
        else { dive = clamp01(o / 0.80f).pow(2.4f) * 1500f; a = step01(0.82f, 0.38f, o); b = step01(0.86f, LIGHT_OPEN, o); act = max(act, step01(0f, 0.5f, o)) }
        a *= s.come; b *= s.come; val night = ease(s.menu); val rest = 1f - step01(0f, 0.6f, night)
        // [t] stands still with "No animation": then nothing grows or turns, it is simply there.
        val still = s.t == was && s.t == 20f; dt = if (was < 0f) 0f else (s.t - was).coerceIn(0f, 0.1f); was = s.t; val fast = dt * 1.25f * (1f + min(1.6f, 1.75f * s.gameAct))
        run += fast * 1.8f; gap += fast * 0.105f; spin += fast * 1.52f; grow(s.board, if (b > 0.003f && a <= 0.003f) s.pick else null, still)
        if (b <= 0.003f) { gather = 0f; run = 2.4f; gap = 0.30f; spin = 0.4f } else gather = if (still) 9f else gather + dt * 1.25f
        val l = tex(s.logo); val words = s.words.map { it to tex(it.pic) }
        glDisable(GL_SCISSOR_TEST)
        if (a > 0.003f) {
            world(s.t, s.go, act, a * (1f - 0.90f * night), dive, 1f, 1f, 1f, 1f, 1f)
            if (l != null && skip and 16 == 0) { val fl = clamp01(dive / 420f); melt(l, smearL, restL, min(s.logoForm, 1.04f - fl * 0.72f), a * rest * s.logoA * (1 - ease(fl)), 520f * (1f + dive * 0.0006f), 208f * (1f + dive * 0.0006f), 4f, s.logoOut, 0.16f, true, 0.05f, s.t) }
        } else if (b > 0.003f) {
            world(s.t, s.go + 0.8f, s.gameAct, b * 0.60f * (1f - 0.85f * night), (1 - b) * -500f, 0.95f, 0.8f, 1.12f, 0.62f, 0.7f)
            if (skip and 16 == 0) circle(s.ringX, 18f, 88f, s.ring * b * rest)
            if (s.iconA > 0.01f) tex(s.icon)?.let { glEnable(GL_BLEND); put(it, s.ringX, 18f, s.iconW, s.iconW, s.iconA * b * rest, PLAIN) }
        } else { begin(); done(false) }
        // The cable: first the glow, then the writing on top, then everything through it.
        glDisable(GL_BLEND)
        into(tiny.b, 80, 60); whole(small, sheet.t); strip()
        into(shine.b, 80, 60); whole(glow, tiny.t); if (skip and 32 == 0) strip()
        val over = s.top.map { it to tex(it.pic) }
        if (b > 0.01f || over.isNotEmpty()) {
            glEnable(GL_BLEND); into(sheet.b, 640, 480)
            for (k in 0..1) for ((word, p) in if (k == 0) (if (b > 0.01f) words else emptyList()) else over) if (p != null) {
                val pw = p.w * 1.5f; val ph = p.h * 1.5f; var x = word.x - pw / 2; var y = word.y - ph / 2; if (word.snap) { x = (x / 1.5f).roundToInt() * 1.5f; y = (y / 1.5f).roundToInt() * 1.5f }
                put(p, x + pw / 2 - 480f, 360f - y - ph / 2, if (word.flip) -pw else pw, ph, if (k == 0) word.a * b * b * rest else word.a, word)
            }
            s.dot?.let { candle(it) }
            glDisable(GL_BLEND)
        }
        into(0, w, h); whole(cable, sheet.t); glActiveTexture(GL_TEXTURE1); glBindTexture(GL_TEXTURE_2D, shine.t); glUniform1i(cable.u("B"), 1); cable.f("t", s.t % 7f); if (skip and 64 == 0) strip()
        if (benching) { if (skip and 1024 == 0) glFinish() else glFlush(); return }
        if (!EGL14.eglSwapBuffers(dpy, out)) error("no picture: ${Integer.toHexString(EGL14.eglGetError())}")
        // Now and then: did the graphics chip run out of memory?
        if (++painted % 120 == 0) { if (glGetError() == GL_OUT_OF_MEMORY) error("graphics memory full"); if (BREAK) error("test") }
        if (first) { first = false; onFirst(); if (Dev.on("bench")) hand.postDelayed({ bench() }, 4000) }
    }

    // Dev flag "bench": what each part costs the graphics chip at full speed (milliseconds), nothing shown meanwhile.
    private var painted = 0
    private var benching = false; private var skip = 0
    private fun bench() {
        val s0 = last ?: return; benching = true
        fun run(what: String, s: LightShot, k: Int): Float { skip = k; var i = 0; fun go(n: Int): Float { val a = System.nanoTime(); repeat(n) { paint(s.copy(t = s.t + (i++) * 0.016f)) }; return (System.nanoTime() - a) / 1e6f / n }; go(40); val ms = go(160); android.util.Log.i("LiteBlueBench", "%-22s %.2f ms".format(what, ms)); return ms }
        val games = s0.copy(o = LIGHT_OPEN, ring = 1f, ringX = -300f)
        run("warm up", s0, 0)
        for ((n, s) in listOf("systems" to s0, "logo moving" to s0.copy(logoForm = 0.5f), "games" to games)) { val all = run(n, s, 0); if (n == "logo moving") continue
            for ((k, p) in listOf(1 to "mist", 2 to "towers", 4 to "glass", 8 to "little lights", 16 to "logo / circle", 32 to "glow", 64 to "cable", 128 to "mipmaps", 256 to "resolve", 1024 to "waiting (glFinish)", 511 to "everything")) android.util.Log.i("LiteBlueBench", "   of that %-14s %.2f".format(p, all - run("   $n without $p", s, k))) }
        benching = false; skip = 0; paint(s0)
    }

    /** What stands so far becomes the picture everything else is drawn on; [twice] = and a copy for the glass to look through. */
    private fun done(twice: Boolean) {
        glDisable(GL_DEPTH_TEST); glDisable(GL_BLEND); glInvalidateFramebuffer(GL_FRAMEBUFFER, 1, DEPTH_ONLY, 0); glBindFramebuffer(GL_READ_FRAMEBUFFER, many)
        for (k in (if (twice) 0 else 1)..1) { val b = if (k == 0) behind.b else sheet.b; glBindFramebuffer(GL_DRAW_FRAMEBUFFER, b); if (skip and 256 == 0) glBlitFramebuffer(0, 0, 640, 480, 0, 0, 640, 480, GL_COLOR_BUFFER_BIT, GL_NEAREST) }
        glInvalidateFramebuffer(GL_READ_FRAMEBUFFER, 1, COLOUR_ONLY, 0); into(sheet.b, 640, 480); glEnable(GL_BLEND)
    }
    private val DEPTH_ONLY = intArrayOf(GL_DEPTH_ATTACHMENT); private val COLOUR_ONLY = intArrayOf(GL_COLOR_ATTACHMENT0)
    private fun begin() { into(many, 640, 480); glDepthMask(true); glClearColor(0f, 0f, 0f, 1f); glClear(GL_COLOR_BUFFER_BIT or GL_DEPTH_BUFFER_BIT) }
    private fun put(t: Tex, x: Float, y: Float, w: Float, h: Float, a: Float, l: LightWord) { if (a <= 0.01f) return; whole(stamp, t.t); glUniform4f(stamp.u("at_"), x, y, w, h); stamp.f("a_", a); stamp.f("comb", l.comb); stamp.f("cut", l.from / 1.5f, l.to / 1.5f); strip() }

    /** A logo or cover in the light: [form] 1 = whole, less = it melts. Only the part of the screen where something can be is worked out. */
    private fun melt(p: Tex, smear: Prog, rest: Prog, form: Float, a: Float, mw: Float, mh: Float, y: Float, out: Boolean, room: Float, tall: Boolean, close: Float, t: Float) {
        if (a <= 0.004f) return
        val k = min(mw / p.w, mh / p.h); val sw = p.w * k / 720f; val sh = p.h * k / 720f; val cy = y / 720f; val still = form >= 1f; val r = if (still) close else room + if (tall) sh else 0f
        glDisable(GL_DEPTH_TEST); val hw = (sw / 2 + r) * 480f; val hh = (sh / 2 + r) * 480f; val x0 = max(0f, 320f - hw).toInt(); val y0 = max(0f, 240f + cy * 480f - hh).toInt()
        glEnable(GL_SCISSOR_TEST); glScissor(x0, y0, (min(640f, 320f + hw).toInt() - x0).coerceAtLeast(1), (min(480f, 240f + cy * 480f + hh).toInt() - y0).coerceAtLeast(1))
        val q = if (still) rest else smear; whole(q, p.t); q.f("t", t % 7f); q.f("c_", 0f, cy); q.f("sz", sw, sh); q.f("a_", a); if (!still) { q.f("form", form); q.f("out_", if (out) 1f else 0f) }
        strip(); glDisable(GL_SCISSOR_TEST)
    }

    private fun instances(n: Int) {
        buf.flip(); glBindBuffer(GL_ARRAY_BUFFER, vbo); glBufferData(GL_ARRAY_BUFFER, buf.limit() * 4, buf, GL_STREAM_DRAW)
        glBindVertexArray(blocks); glDrawArraysInstanced(GL_TRIANGLES, 0, 36, n); glBindVertexArray(0)
    }

    private var mistL = -1f; private var mistA = 0f; private var mistG = 0f; private var odd = false
    /** The world around the middle. [lv] = light, [dive] = how far you have flown into it. */
    private fun world(t: Float, go: Float, act: Float, lv: Float, dive: Float, mistK: Float, sparks: Float, spread: Float, tw: Float, cubes: Float) {
        glDisable(GL_DEPTH_TEST); glDisable(GL_BLEND)
        val same = lv * mistK == mistL && act == mistA && go == mistG; mistL = lv * mistK; mistA = act; mistG = go; odd = !odd
        if (!same || odd) { into(fog.b, 160, 120); glUseProgram(mist.p); mist.f("t", t); mist.f("act", act); mist.f("go", go); mist.f("lv", lv * mistK); if (skip and 1 == 0) strip() }
        begin(); whole(copy, fog.t); copy.f("dith", 1.5f / 255f); copy.f("t", t % 7f); strip(); glEnable(GL_BLEND); glBlendFunc(GL_ONE, GL_ONE_MINUS_SRC_ALPHA)

        turn(roll, 0, 4f * sin(t * 0.11f), 5f * sin(t * 0.09f + 1f), -6f + t * 0.9f + go * 13f)
        glUseProgram(block.p); glUniformMatrix3fv(block.u("G"), 1, false, roll, 0); glUniform3f(block.u("sh"), 0f, 0f, -dive)
        glEnable(GL_DEPTH_TEST); glDepthFunc(GL_LEQUAL); buf.clear(); var n = 0
        for (p in GRID.indices) {
            val h = high[p]; if (h <= FLAT + 0.005f) continue; val (gx, gy) = GRID[p]; val up = lit[p]
            val z = 900f - 640f * h - 60f * up; val near = step01(-560f, -330f, z - dive) * clamp01(1f + 2.5f * h); if (near <= 0.004f) continue
            // Pale and dark ones side by side, all shimmering slowly.
            val l = (0.18f + 0.46f * PALE[p] + 0.16f * max(0f, h) + 0.09f * sin((gx * 3 + gy * 7) * 2.4f + t * 0.33f)) * (1 - up) + (if (tw < 1f) 0.95f else 1f) * up
            fill(one, gx * 118f * spread, gy * 118f * spread, z + 1000f, l * lv * tw, 48.5f, 48.5f, 1000f, near); one[8] = 1f; one[12] = 1f; one[16] = 1f; buf.put(one); n++
        }
        if (n > 0 && skip and 2 == 0) instances(n)

        glDisable(GL_DEPTH_TEST); if (skip and 8 == 0) sparks(lv * sparks, go, t)

        // The glass cubes, in front of all that and turning slowly.
        if (skip and 4 != 0) { done(false); return }
        done(true); buf.clear(); n = 0
        for ((i, c) in CUBES.withIndex()) {
            fill(one, (c[0] + 16f * sin(t * 0.10f + i * 2f)) * spread, (c[1] + 14f * sin(t * 0.083f + i * 1.3f)) * spread, c[2], lv, c[3], c[3], c[3], cubes * lv * step01(-560f, -330f, c[2] - dive))
            turn(one, 8, t * (9f + 2f * i) + i * 50f, t * (12f - 1.5f * i) + i * 70f, i * 40f + t * 4f); buf.put(one); n++
        }
        glUseProgram(glass.p); glUniformMatrix3fv(glass.u("G"), 1, false, roll, 0); glUniform3f(glass.u("sh"), 0f, 0f, -dive); glActiveTexture(GL_TEXTURE0); glBindTexture(GL_TEXTURE_2D, behind.t); glUniform1i(glass.u("A"), 0); instances(n)
    }
    private fun fill(m: FloatArray, x: Float, y: Float, z: Float, l: Float, hx: Float, hy: Float, hz: Float, a: Float) { m.fill(0f); m[0] = x; m[1] = y; m[2] = z; m[3] = l; m[4] = hx; m[5] = hy; m[6] = hz; m[7] = a }

    private fun sparks(a: Float, go: Float, t: Float) {
        if (a <= 0.02f) return
        lbuf.clear(); var n = 0
        for (i in 0..3) {
            val c = SPARKS[i]; val on = a * (0.35f + 0.65f * (0.5f + 0.5f * sin(t * 0.5f + i * 1.9f)).pow(2)); var x = 0f; var y = 0f; var hx = 0f; var hy = 0f; var hk = 1f
            for (k in 0..12) {
                val s = t * 0.42f + go * 0.9f - k * 0.045f + i * 2.1f; val w = 1.15f + 0.4f * sin(s * 0.9f + i); val nx = sin(s * 0.83f + i) * (330f - i * 30f) / w; val ny = sin(s * 0.64f + i * 1.7f) * (190f + i * 14f) / w
                if (k == 0) { hx = nx; hy = ny; hk = 1f / w } else { lbuf.put(x).put(y).put(nx).put(ny).put(1.5f * hk).put(c).put(on * 0.7f * (1f - k / 13f).pow(1.4f)).put(0f).put(0f); n++ }
                x = nx; y = ny
            }
            lbuf.put(hx).put(hy).put(hx).put(hy).put(5f * hk).put(0.35f + 0.8f * c[0]).put(0.35f + 0.8f * c[1]).put(0.35f + 0.8f * c[2]).put(on).put(0f).put(0f); n++
        }
        lines(n)
    }
    private fun lines(n: Int) {
        lbuf.flip(); glUseProgram(line.p); glBindBuffer(GL_ARRAY_BUFFER, vbo2); glBufferData(GL_ARRAY_BUFFER, lbuf.limit() * 4, lbuf, GL_STREAM_DRAW)
        glBindVertexArray(dots); glDrawArraysInstanced(GL_TRIANGLE_STRIP, 0, 4, n); glBindVertexArray(0)
    }

    /** The places go to the heights of the system in front, those near the middle first; the column of the game in front shines. */
    private fun grow(now: LightBoard, pick: String?, still: Boolean) {
        if (now !== board) {
            for (i in GRID.indices) { val g = now.at[i]?.h ?: FLAT; if (g != goal[i]) { goal[i] = g; wait[i] = (hypot(GRID[i].first.toFloat(), GRID[i].second.toFloat()) - 2f) * 0.045f } }
            if (board == null || still) for (i in GRID.indices) { high[i] = goal[i]; pace[i] = 0f }
            board = now
        }
        val glow = 1f - exp(-5f * dt)
        for (i in GRID.indices) {
            val on = if (pick != null && now.at[i]?.path == pick) 1f else 0f
            if (still) { high[i] = goal[i]; lit[i] = on; continue }
            lit[i] += (on - lit[i]) * glow
            if (wait[i] > 0f) { wait[i] -= dt; continue }
            if (high[i] == goal[i]) continue
            pace[i] += (56f * (goal[i] - high[i]) - 15f * pace[i]) * dt; high[i] += pace[i] * dt
            if (abs(goal[i] - high[i]) < 0.0008f && abs(pace[i]) < 0.004f) { high[i] = goal[i]; pace[i] = 0f }
        }
    }

    private val spot = FloatArray(3)
    /** Light [i], a little way [back] on its path: x and y (radius 1) and how near it is. The ring itself turns in space, the lights run along it. */
    private fun on(i: Int, back: Float) {
        val th = run - i * gap - back; val ps = spin - i * 0.24f * sin(gap) - back * 0.5f; val ga = -0.8f + spin * 0.11f
        val x = cos(th); val y = sin(th) * cos(ps); val z = sin(th) * sin(ps); val c = cos(ga); val s = sin(ga); val k = 1f / (1f + z * 0.24f)
        spot[0] = (x * c - y * s) * k; spot[1] = (x * s + y * c) * k; spot[2] = k
    }
    /** The first two seconds: seven lights of different colours, faint and far apart, drift together, find their places on the ring and turn blue-white. */
    private fun comeTogether(cx: Float, cy: Float, r: Float, a: Float) {
        glEnable(GL_BLEND); glDisable(GL_DEPTH_TEST); lbuf.clear(); var n = 0; val blue = step01(1.25f, 2.15f, gather)
        for (i in 0..6) {
            val c = APART[i]; val e = step01(0f, 1.55f + 0.05f * i, gather); on(i, 0f); val turn = 0.7f * e; val sx = c[0] * cos(turn) - c[1] * sin(turn); val sy = c[0] * sin(turn) + c[1] * cos(turn)
            val x = cx + blend(sx, spot[0] * r, e); val y = cy + blend(sy, spot[1] * r, e); val k = blend(0.8f, spot[2], e); val on = a * blend(0.42f, 1f, step01(0.5f, 1.8f, gather)) * step01(0f, 0.35f, gather)
            lbuf.put(x).put(y).put(x).put(y).put(14f * k).put(blend(c[2] * 0.42f, 0.11f, blue)).put(blend(c[3] * 0.42f, 0.27f, blue)).put(blend(c[4] * 0.42f, 0.43f, blue)).put(on * 0.95f).put(27f * k).put(1f)
            lbuf.put(x).put(y).put(x).put(y).put(8f * k).put(blend(0.25f + 0.6f * c[2], 0.60f, blue)).put(blend(0.25f + 0.6f * c[3], 0.80f, blue)).put(blend(0.25f + 0.6f * c[4], 0.90f, blue)).put(on).put(8f * k).put(1f); n += 2
        }
        lines(n)
    }
    /** One small light, drawn out while it glides. */
    private fun candle(d: FloatArray) {
        glEnable(GL_BLEND); glDisable(GL_DEPTH_TEST); lbuf.clear(); val s = d[2] / 2
        lbuf.put(d[0]).put(d[1] - s).put(d[0]).put(d[1] + s).put(13f).put(0.11f).put(0.27f).put(0.43f).put(d[3] * 0.95f).put(26f).put(1f)
        lbuf.put(d[0]).put(d[1] - s).put(d[0]).put(d[1] + s).put(7.5f).put(0.60f).put(0.80f).put(0.90f).put(d[3]).put(7.5f).put(1f); lines(2)
    }
    private val PLAIN = LightWord(LightPic("") { null }, 0f, 0f, 1f)
    /** Seven lights, one after the other round a ring. The step between them grows slowly: one dot, a chain, a full ring, two groups, and so on. */
    private fun circle(cx: Float, cy: Float, r: Float, a: Float) {
        if (a <= 0.01f) return
        glEnable(GL_BLEND); glDisable(GL_DEPTH_TEST); lbuf.clear(); var n = 0
        if (gather < 2.2f) { comeTogether(cx, cy, r, a); return }
        for (i in 0..6) {
            on(i, 0f); var x = cx + spot[0] * r; var y = cy + spot[1] * r
            for (j in 1..10) { on(i, j * 0.13f); val nx = cx + spot[0] * r; val ny = cy + spot[1] * r; lbuf.put(x).put(y).put(nx).put(ny).put(3.4f).put(0.05f).put(0.13f).put(0.34f).put(a * 0.34f * (1f - j / 11f).pow(1.2f)).put(0f).put(0f); n++; x = nx; y = ny }
        }
        for (i in 0..6) {
            on(i, 0f); val x = cx + spot[0] * r; val y = cy + spot[1] * r; val k = spot[2]
            lbuf.put(x).put(y).put(x).put(y).put(14f * k).put(0.11f).put(0.27f).put(0.43f).put(a * 0.95f).put(27f * k).put(1f)
            lbuf.put(x).put(y).put(x).put(y).put(8f * k).put(0.60f).put(0.80f).put(0.90f).put(a).put(8f * k).put(1f); n += 2
        }
        lines(n)
    }
}
