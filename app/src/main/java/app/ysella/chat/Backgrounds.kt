package app.ysella.chat

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.graphics.Bitmap
import android.graphics.BitmapShader
import android.graphics.BlendMode
import android.graphics.BlurMaskFilter
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PorterDuff
import android.graphics.PorterDuffXfermode
import android.graphics.RadialGradient
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Shader
import android.opengl.GLES20
import android.opengl.GLSurfaceView
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.os.SystemClock
import android.view.View
import android.widget.FrameLayout
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.FloatBuffer
import java.util.Random
import javax.microedition.khronos.egl.EGLConfig
import javax.microedition.khronos.opengles.GL10
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sign
import kotlin.math.sin

private val BG_SCENES: Set<String> = setOf("petals", "garden", "vine", "rain", "pond", "canopy", "snow")
private val GL_SCENES: Set<String> = setOf("rain", "snow")
private val CALM_ALPHAS: FloatArray = floatArrayOf(0f, 0.28f, 0.50f)

private const val FRAME_MS: Long = 33L // ~30 fps cap (1000 / 30)
private const val DPR_CAP: Float = 1.5f
private const val GL_SCALE: Float = 0.6f
private const val THEME_DUR_MS: Long = 500L

private const val VERT_SRC = """
attribute vec2 a_pos;
varying vec2 v_uv;
void main() {
  v_uv = a_pos * 0.5 + 0.5;
  gl_Position = vec4(a_pos, 0.0, 1.0);
}
"""

private const val GL_COMMON = """
#ifdef GL_FRAGMENT_PRECISION_HIGH
precision highp float;
#else
precision mediump float;
#endif
varying vec2 v_uv;
uniform vec2 u_res;
uniform float u_time;
uniform float u_dark;

float hash12(vec2 p) {
  vec3 p3 = fract(vec3(p.xyx) * 0.1031);
  p3 += dot(p3, p3.yzx + 33.33);
  return fract((p3.x + p3.y) * p3.z);
}

vec2 hash22(vec2 p) {
  vec3 p3 = fract(vec3(p.xyx) * vec3(0.1031, 0.1030, 0.0973));
  p3 += dot(p3, p3.yzx + 33.33);
  return fract((p3.xx + p3.yz) * p3.zy);
}

float vnoise(vec2 p) {
  vec2 i = floor(p);
  vec2 f = fract(p);
  f = f * f * (3.0 - 2.0 * f);
  float a = hash12(i);
  float b = hash12(i + vec2(1.0, 0.0));
  float c = hash12(i + vec2(0.0, 1.0));
  float d = hash12(i + vec2(1.0, 1.0));
  return mix(mix(a, b, f.x), mix(c, d, f.x), f.y);
}

float fbm(vec2 p) {
  float v = 0.0;
  float a = 0.5;
  mat2 rot = mat2(0.80, 0.60, -0.60, 0.80);
  for (int i = 0; i < 4; i++) {
    v += a * vnoise(p);
    p = rot * p * 2.02 + vec2(17.1, 31.7);
    a *= 0.5;
  }
  return v;
}

float filmGrain(vec2 uv, float t) {
  return (hash12(uv * u_res + fract(t) * 137.0) - 0.5) * 0.024;
}
"""

private const val RAIN_FRAG = GL_COMMON + """
vec3 backdrop(vec2 uv, float blurAmt) {
  vec3 topL = vec3(0.549, 0.627, 0.690);
  vec3 botL = vec3(0.812, 0.847, 0.871);
  vec3 gradL = mix(botL, topL, uv.y);

  vec3 topD = vec3(0.055, 0.075, 0.110);
  vec3 botD = vec3(0.102, 0.114, 0.125);
  vec3 gradD = mix(botD, topD, uv.y);

  vec3 col = mix(gradL, gradD, u_dark);

  float n1 = fbm(uv * vec2(2.6, 1.9) + vec2(0.2, 0.1));
  vec3 foliageL = vec3(0.36, 0.48, 0.43);
  vec3 foliageD = vec3(0.07, 0.13, 0.12);
  col = mix(col, mix(foliageL, foliageD, u_dark), smoothstep(0.34, 0.84, n1) * mix(0.45, 0.42, u_dark));

  float asp = u_res.x / max(1.0, u_res.y);
  for (int i = 0; i < 10; i++) {
    float fi = float(i);
    vec2 bp = vec2(
      fract(sin(fi * 127.1 + 1.3) * 43758.5),
      fract(sin(fi * 311.7 + 2.7) * 43758.5)
    );
    bp.x += sin(u_time * 0.08 + fi) * 0.02;
    vec2 d = (uv - bp) * vec2(asp, 1.0);
    float r = (0.062 + fract(fi * 0.37) * 0.080) * (0.82 + blurAmt * 0.45);
    float dist = length(d);
    float disc = smoothstep(r, r * (0.50 - blurAmt * 0.20), dist);
    float ring = smoothstep(r * 0.72, r * 0.94, dist) * smoothstep(r * 1.02, r * 0.90, dist) * 0.24;

    float m3 = mod(fi, 3.0);
    vec3 bColL = (m3 < 1.0) ? vec3(0.96, 0.85, 0.66) :
                 (m3 < 2.0) ? vec3(0.76, 0.85, 0.84) : vec3(0.94, 0.80, 0.62);
    vec3 bColD = (m3 < 1.0) ? vec3(0.96, 0.64, 0.34) :
                 (m3 < 2.0) ? vec3(0.36, 0.66, 0.62) : vec3(0.92, 0.74, 0.46);
    vec3 bCol = mix(bColL, bColD, u_dark);
    float strength = mix(0.28, 0.36, u_dark) * (1.0 - blurAmt * 0.22);
    col += bCol * (disc + ring) * strength;
  }
  return col;
}

vec3 dropLayer(vec2 uv, float t, float scale) {
  vec2 aspect = vec2(2.0, 1.0);
  vec2 st = uv * scale * aspect;
  st.y += t * 0.22;
  vec2 gv = fract(st) - 0.5;
  vec2 id = floor(st);
  float n = hash12(id);
  t += n * 6.2831;

  float w = uv.y * 10.0;
  float x = (n - 0.5) * 0.72;
  float sw = sin(w);
  x += (0.4 - abs(x)) * sin(3.0 * w) * (sw * sw * sw * sw * sw * sw) * 0.38;
  float y = -sin(t + sin(t + sin(t) * 0.5)) * 0.42;
  y -= (gv.x - x) * (gv.x - x);

  vec2 dropPos = (gv - vec2(x, y)) / aspect;
  float drop = smoothstep(0.056, 0.026, length(dropPos));

  vec2 trailPos = (gv - vec2(x, t * 0.22)) / aspect;
  trailPos.y = (fract(trailPos.y * 8.0) - 0.5) / 8.0;
  float trail = smoothstep(0.026, 0.008, length(trailPos));
  float fogTrail = smoothstep(-0.04, 0.04, dropPos.y);
  fogTrail *= smoothstep(0.5, y, gv.y);
  trail *= fogTrail;
  fogTrail *= smoothstep(0.046, 0.032, abs(dropPos.x));

  vec2 offs = drop * dropPos * 1.45 + trail * trailPos * 0.52;
  return vec3(offs, fogTrail + drop);
}

void main() {
  vec2 uv = v_uv;
  float asp = u_res.x / max(1.0, u_res.y);
  float t = u_time * 0.75;

  vec3 l1 = dropLayer(uv, t, 5.2);
  vec3 l2 = dropLayer(uv + vec2(0.37, 0.19), t * 0.85, 8.5);

  vec2 mGrid = uv * vec2(asp * 28.0, 28.0);
  vec2 mId = floor(mGrid);
  vec2 mGv = fract(mGrid) - 0.5;
  vec2 mRnd = hash22(mId);
  vec2 mOff = (mRnd - 0.5) * 0.55;
  float mR = 0.08 + mRnd.x * 0.14;
  float mDist = length(mGv - mOff);
  float mMask = smoothstep(mR, mR * 0.45, mDist) * step(0.42, mRnd.y);
  vec2 mNormal = (mGv - mOff) * mMask * 0.045;

  vec2 totalOff = l1.xy * 1.15 + l2.xy * 0.68 + mNormal;
  vec2 refractUV = uv - totalOff;
  float clearMask = clamp(l1.z * 0.92 + l2.z * 0.58 + mMask * 0.48, 0.0, 1.0);

  vec3 foggyBg = backdrop(uv, 1.0);
  vec3 clearBg = backdrop(refractUV, 0.12);

  vec3 mistTint = mix(vec3(0.84, 0.88, 0.90), vec3(0.16, 0.20, 0.24), u_dark);
  foggyBg = mix(foggyBg, mistTint, mix(0.28, 0.18, u_dark));

  vec3 col = mix(foggyBg, clearBg, clearMask * 0.92);

  float dropEdge = clamp(length(l1.xy) * 20.0 + length(l2.xy) * 15.0, 0.0, 1.0);
  float lowerRim = clamp(-totalOff.y * 28.0, 0.0, 1.0);
  col *= (1.0 - dropEdge * mix(0.24, 0.16, u_dark) - lowerRim * mix(0.16, 0.06, u_dark));

  vec3 nrm = normalize(vec3(totalOff * 1.4 + 0.0001, 0.055));
  float spec = pow(clamp(dot(nrm, normalize(vec3(-0.45, 0.68, 0.58))), 0.0, 1.0), 12.0);
  col += vec3(1.0, 0.99, 0.97) * (spec * dropEdge * mix(0.90, 0.62, u_dark));

  float vig = smoothstep(1.22, 0.34, length((uv - 0.5) * vec2(1.15, 1.0)));
  col *= mix(0.86, 1.0, vig);
  col += filmGrain(uv, u_time);

  gl_FragColor = vec4(clamp(col, 0.0, 1.0), 1.0);
}
"""

private const val SNOW_FRAG = GL_COMMON + """
vec2 snowPlane(vec2 uv, float t, float scale, float speed, float blur, float seed) {
  float asp = u_res.x / max(1.0, u_res.y);
  vec2 p = uv * vec2(asp, 1.0) * scale;
  p.y += t * speed;
  p.x += sin(p.y * 0.35 + t * 0.45 + seed) * 0.55 + t * speed * 0.22;

  vec2 id = floor(p);
  vec2 gv = fract(p) - 0.5;
  vec2 rnd = hash22(id + seed);

  vec2 off = (rnd - 0.5) * 0.62;
  off.x += sin(t * (0.7 + rnd.x) + rnd.y * 6.28) * 0.14;
  vec2 d = gv - off;

  d.y *= 0.86;
  float r = (0.048 + rnd.x * 0.088) * (1.0 + blur * 1.35);
  float mask = step(0.56, rnd.y);
  float flake = smoothstep(r, r * (0.14 - blur * 0.08), length(d)) * mask;
  float under = smoothstep(r * 1.12, r * 0.22, length(d + vec2(0.0, r * 0.28))) * mask;
  return vec2(flake, under);
}

void main() {
  vec2 uv = v_uv;
  float asp = u_res.x / max(1.0, u_res.y);
  float t = u_time;

  vec3 topL = vec3(0.651, 0.710, 0.761);
  vec3 botL = vec3(0.847, 0.875, 0.894);
  vec3 skyL = mix(botL, topL, uv.y);

  vec3 topD = vec3(0.051, 0.071, 0.102);
  vec3 botD = vec3(0.110, 0.149, 0.200);
  vec3 skyD = mix(botD, topD, uv.y);

  vec3 col = mix(skyL, skyD, u_dark);

  float mist = fbm(uv * vec2(2.0, 1.4) + vec2(t * 0.015, 0.0));
  col += mix(vec3(0.032, 0.038, 0.046), vec3(0.035, 0.048, 0.062), u_dark) * mist;

  vec2 s0 = snowPlane(uv, t, 26.0, 0.55, 0.05, 1.7);
  vec2 s1 = snowPlane(uv, t, 14.0, 0.85, 0.18, 4.3);
  vec2 s2 = snowPlane(uv, t, 7.5,  1.25, 0.42, 9.1);

  float bokeh = 0.0;
  for (int i = 0; i < 4; i++) {
    float fi = float(i);
    vec2 bp = vec2(
      fract(sin(fi * 173.1) * 43758.5 - t * (0.045 + fi * 0.01)),
      fract(sin(fi * 311.7) * 43758.5 - t * (0.14 + fi * 0.03))
    );
    bp.x += sin(t * 0.6 + fi * 2.1) * 0.06;
    float d = length((uv - bp) * vec2(asp, 1.0));
    float r = 0.055 + fi * 0.018;
    bokeh += smoothstep(r, r * 0.30, d) * 0.30;
  }

  float underSum = clamp(s1.y * 0.30 + s2.y * 0.36, 0.0, 0.58);
  col = mix(col, vec3(0.52, 0.60, 0.68), underSum * (1.0 - u_dark) * 0.45);

  vec3 snowCol = mix(vec3(1.0, 1.0, 1.0), vec3(0.92, 0.96, 1.0), u_dark);
  float totalSnow = clamp(s0.x * 0.45 + s1.x * 0.78 + s2.x * 0.86 + bokeh, 0.0, 1.0);
  col = mix(col, snowCol, totalSnow * mix(0.96, 0.84, u_dark));

  float corner = smoothstep(0.50, 0.96, length((uv - 0.5) * vec2(1.22, 1.18)));
  float frostTex = fbm(uv * vec2(asp * 24.0, 24.0));
  float frostMask = corner * smoothstep(0.30, 0.76, frostTex) * mix(0.42, 0.22, u_dark);
  col = mix(col, mix(vec3(0.96, 0.98, 1.0), vec3(0.68, 0.80, 0.90), u_dark), frostMask);

  col += filmGrain(uv, u_time);
  gl_FragColor = vec4(clamp(col, 0.0, 1.0), 1.0);
}
"""

private fun lerpF(a: Float, b: Float, t: Float): Float = a + (b - a) * t

private fun easeInOut(t: Float): Float =
    if (t < 0.5f) 2f * t * t else 1f - (-2f * t + 2f).pow(2) / 2f

private fun mixRgb(lR: Int, lG: Int, lB: Int, dR: Int, dG: Int, dB: Int, t: Float, alpha: Float = 1f): Int {
    val r = lerpF(lR.toFloat(), dR.toFloat(), t).roundToInt().coerceIn(0, 255)
    val g = lerpF(lG.toFloat(), dG.toFloat(), t).roundToInt().coerceIn(0, 255)
    val b = lerpF(lB.toFloat(), dB.toFloat(), t).roundToInt().coerceIn(0, 255)
    val a = (alpha.coerceIn(0f, 1f) * 255f).roundToInt().coerceIn(0, 255)
    return Color.argb(a, r, g, b)
}

private fun mixColors(cLight: Int, cDark: Int, t: Float, alpha: Float = 1f): Int =
    mixRgb(
        Color.red(cLight), Color.green(cLight), Color.blue(cLight),
        Color.red(cDark), Color.green(cDark), Color.blue(cDark),
        t, alpha
    )

/**
 * Native animated background view porting all 7 scenes from bg.js:
 * - Android Canvas scenes: petals, garden, vine, pond, canopy (with 1.5x DPR cap and film grain)
 * - OpenGL ES 2.0 GLSurfaceView scenes: rain, snow (exact GLSL shaders at 0.6x scale, with automatic 2D fallback)
 * - 30 fps cap, 500 ms light/dark palette transition, calm dim scrim, and auto-pause when hidden or on Battery saver.
 */
class BackgroundView(context: Context) : FrameLayout(context) {

    private val mainHandler = Handler(Looper.getMainLooper())
    private val powerManager: PowerManager? =
        context.getSystemService(Context.POWER_SERVICE) as? PowerManager
    private val reducedMotion: Boolean = isReducedMotion(context)

    private var scene: String = "petals"
    private var darkMode: Boolean = false
    private var calmLevel: Int = 1
    private var wantRun: Boolean = false
    private var powerSaverOn: Boolean = false
    private var stopOnPowerSave: Boolean = false
    private fun saverBlocks(): Boolean = powerSaverOn && stopOnPowerSave
    private var glFailed: Boolean = false
    private var glActive: Boolean = false
    private var glResumed: Boolean = false

    private var themeMix: Float = 0f
    private var themeStartMix: Float = 0f
    private var themeTargetMix: Float = 0f
    private var themeAnimStartMs: Long = 0L

    private var lastNowMs: Long = 0L
    private var elapsedSec: Float = 0f
    private var frameScheduled: Boolean = false

    private val canvasView: BgCanvasView
    private var glView: GLSurfaceView? = null
    private var glRenderer: BgGlRenderer? = null
    private val dimOverlay: View

    private var powerReceiverRegistered: Boolean = false
    private val powerReceiver = object : BroadcastReceiver() {
        override fun onReceive(c: Context?, intent: Intent?) {
            refreshPowerSave()
        }
    }

    private val frameRunnable = object : Runnable {
        override fun run() {
            frameScheduled = false
            if (!shouldAnimate()) return
            stepAndRender(SystemClock.uptimeMillis())
            if (!reducedMotion && shouldAnimate()) {
                frameScheduled = true
                mainHandler.postDelayed(this, if (powerSaverOn) FRAME_MS * 2 else FRAME_MS)
            }
        }
    }

    init {
        setBackgroundColor(Palette.LIGHT_BG)
        if (reducedMotion) alpha = 0.9f

        canvasView = BgCanvasView(context) { if (shouldAnimate()) renderSingleFrame() }
        addView(canvasView, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))

        dimOverlay = View(context)
        addView(dimOverlay, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))

        powerSaverOn = readPowerSave()
        updateDimOverlay()
        syncSurfaceMode()
    }

    /** Sets active scene ("petals", "garden", "vine", "rain", "pond", "canopy", "snow", or "" for off). */
    fun setScene(name: String) {
        if (name.isEmpty()) {
            scene = ""
            stopLoop()
            canvasView.visibility = GONE
            glView?.visibility = GONE
            updateDimOverlay()
            return
        }
        if (name !in BG_SCENES) return
        scene = name
        canvasView.sceneName = name
        glRenderer?.setScene(name)
        syncSurfaceMode()
        if (wantRun && !saverBlocks() && isVisibleNow()) {
            if (reducedMotion) {
                stepAndRender(SystemClock.uptimeMillis())
            } else {
                kickLoop()
            }
        }
    }

    /** Switches between light and dark palettes over 500 ms (or immediately when [instant] is true). */
    fun setDark(dark: Boolean, instant: Boolean = false) {
        darkMode = dark
        themeStartMix = themeMix
        themeTargetMix = if (dark) 1f else 0f
        themeAnimStartMs = SystemClock.uptimeMillis()
        if (instant || reducedMotion) {
            themeMix = themeTargetMix
            glRenderer?.setDarkMix(themeMix)
            canvasView.themeMix = themeMix
            updateDimOverlay()
            if (wantRun && !saverBlocks() && isVisibleNow()) {
                renderSingleFrame()
            }
        } else if (wantRun && !saverBlocks() && isVisibleNow()) {
            kickLoop()
        }
    }

    /** When true the animation stops in Battery saver. When false (default) it just runs at half speed. */
    fun setStopOnPowerSave(stop: Boolean) {
        if (stopOnPowerSave == stop) return
        stopOnPowerSave = stop
        syncRunState()
    }

    /** Sets overlay dim level: 0 = Vivid (0%), 1 = Balanced (28%), 2 = Calm (50%). */
    fun setCalm(calm: Int) {
        calmLevel = calm.coerceIn(0, 2)
        updateDimOverlay()
    }

    /** Starts animation (no-op while hidden, off, or in Battery saver; will auto-resume when conditions clear). */
    fun start() {
        wantRun = true
        powerSaverOn = readPowerSave()
        syncSurfaceMode()
        if (shouldAnimate()) {
            if (reducedMotion) {
                stepAndRender(SystemClock.uptimeMillis())
            } else {
                kickLoop()
            }
        }
    }

    /** Pauses rendering immediately to save CPU/GPU and battery. */
    fun stop() {
        wantRun = false
        stopLoop()
        pauseGlIfNeeded()
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        if (!powerReceiverRegistered) {
            try {
                context.registerReceiver(
                    powerReceiver,
                    IntentFilter(PowerManager.ACTION_POWER_SAVE_MODE_CHANGED)
                )
                powerReceiverRegistered = true
            } catch (_: Throwable) {}
        }
        refreshPowerSave()
    }

    override fun onDetachedFromWindow() {
        stopLoop()
        pauseGlIfNeeded()
        if (powerReceiverRegistered) {
            try { context.unregisterReceiver(powerReceiver) } catch (_: Throwable) {}
            powerReceiverRegistered = false
        }
        canvasView.releaseBitmaps()
        super.onDetachedFromWindow()
    }

    override fun onVisibilityChanged(changedView: View, visibility: Int) {
        super.onVisibilityChanged(changedView, visibility)
        syncRunState()
    }

    override fun onWindowVisibilityChanged(visibility: Int) {
        super.onWindowVisibilityChanged(visibility)
        syncRunState()
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        if (w < 10 || h < 10) return
        updateGlSurfaceResolution(w, h)
    }

    private fun readPowerSave(): Boolean = try {
        powerManager?.isPowerSaveMode == true
    } catch (_: Throwable) {
        false
    }

    private fun refreshPowerSave() {
        val next = readPowerSave()
        if (next != powerSaverOn) {
            powerSaverOn = next
        }
        syncRunState()
    }

    private fun isVisibleNow(): Boolean =
        isAttachedToWindow && windowVisibility == VISIBLE && visibility == VISIBLE && isShown

    private fun shouldAnimate(): Boolean =
        wantRun && scene.isNotEmpty() && !saverBlocks() && isVisibleNow()

    private fun syncRunState() {
        if (shouldAnimate()) {
            syncSurfaceMode()
            if (reducedMotion) {
                stepAndRender(SystemClock.uptimeMillis())
            } else {
                kickLoop()
            }
        } else {
            stopLoop()
            pauseGlIfNeeded()
        }
    }

    private fun ensureGlView(): GLSurfaceView? {
        if (glFailed) return null
        glView?.let { return it }
        return try {
            val renderer = BgGlRenderer(
                onGlError = {
                    mainHandler.post {
                        glFailed = true
                        syncSurfaceMode()
                        if (shouldAnimate()) renderSingleFrame()
                    }
                }
            )
            renderer.setScene(scene)
            renderer.setDarkMix(themeMix)
            val glv = GLSurfaceView(context).apply {
                setEGLContextClientVersion(2)
                setEGLConfigChooser(8, 8, 8, 0, 0, 0)
                setRenderer(renderer)
                renderMode = GLSurfaceView.RENDERMODE_WHEN_DIRTY
            }
            glRenderer = renderer
            glView = glv
            // Insert behind dimOverlay so the calm scrim covers GL scenes too
            addView(glv, indexOfChild(dimOverlay), LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))
            if (width >= 10 && height >= 10) {
                updateGlSurfaceResolution(width, height)
            }
            glv
        } catch (_: Throwable) {
            glFailed = true
            null
        }
    }

    private fun updateGlSurfaceResolution(viewW: Int, viewH: Int) {
        val glv = glView ?: return
        val density = resources.displayMetrics.density.coerceAtLeast(1f)
        val dpr = min(density, DPR_CAP)
        val scale = (dpr / density) * GL_SCALE
        val gw = (viewW * scale).roundToInt().coerceAtLeast(1)
        val gh = (viewH * scale).roundToInt().coerceAtLeast(1)
        try {
            glv.holder.setFixedSize(gw, gh)
        } catch (_: Throwable) {}
    }

    private fun syncSurfaceMode() {
        if (scene.isEmpty()) {
            glActive = false
            canvasView.visibility = GONE
            glView?.visibility = GONE
            pauseGlIfNeeded()
            return
        }
        val wantGl = scene in GL_SCENES && !glFailed
        if (wantGl) {
            val glv = ensureGlView()
            if (glv != null && !glFailed) {
                glActive = true
                canvasView.visibility = GONE
                glv.visibility = VISIBLE
                if (shouldAnimate()) resumeGlIfNeeded()
                return
            }
        }
        glActive = false
        glView?.visibility = GONE
        pauseGlIfNeeded()
        canvasView.visibility = VISIBLE
        canvasView.sceneName = scene
    }

    private fun resumeGlIfNeeded() {
        val glv = glView ?: return
        if (!glResumed && glActive) {
            try {
                glv.onResume()
                glResumed = true
            } catch (_: Throwable) {
                glFailed = true
                syncSurfaceMode()
            }
        }
    }

    private fun pauseGlIfNeeded() {
        val glv = glView ?: return
        if (glResumed) {
            try { glv.onPause() } catch (_: Throwable) {}
            glResumed = false
        }
    }

    private fun kickLoop() {
        if (frameScheduled || !shouldAnimate()) return
        lastNowMs = 0L
        if (glActive) resumeGlIfNeeded()
        frameScheduled = true
        mainHandler.post(frameRunnable)
    }

    private fun stopLoop() {
        if (frameScheduled) {
            mainHandler.removeCallbacks(frameRunnable)
            frameScheduled = false
        }
        lastNowMs = 0L
    }

    private fun stepAndRender(nowMs: Long) {
        if (lastNowMs == 0L) lastNowMs = nowMs
        val dt = ((nowMs - lastNowMs) / 1000f).coerceIn(0f, 0.05f)
        lastNowMs = nowMs
        elapsedSec += dt

        if (themeMix != themeTargetMix) {
            val p = ((nowMs - themeAnimStartMs).toFloat() / THEME_DUR_MS.toFloat()).coerceIn(0f, 1f)
            themeMix = lerpF(themeStartMix, themeTargetMix, easeInOut(p))
            updateDimOverlay()
        }

        if (glActive && !glFailed) {
            glRenderer?.updateFrame(scene, elapsedSec, themeMix)
            glView?.requestRender()
        } else {
            canvasView.renderStep(scene, elapsedSec, dt, themeMix, reducedMotion)
        }
    }

    private fun renderSingleFrame() {
        if (glActive && !glFailed) {
            glRenderer?.updateFrame(scene, elapsedSec, themeMix)
            glView?.requestRender()
        } else {
            canvasView.renderStep(scene, elapsedSec, 0f, themeMix, reducedMotion)
        }
    }

    private fun updateDimOverlay() {
        val bgBase = mixColors(Palette.LIGHT_BG, Palette.DARK_BG, themeMix, 1f)
        setBackgroundColor(bgBase)
        val dimAlpha = CALM_ALPHAS.getOrElse(calmLevel) { 0.28f }
        if (scene.isEmpty() || dimAlpha <= 0f) {
            dimOverlay.visibility = GONE
        } else {
            dimOverlay.visibility = VISIBLE
            dimOverlay.setBackgroundColor(mixColors(Palette.LIGHT_BG, Palette.DARK_BG, themeMix, dimAlpha))
        }
    }
}

/* ==========================================================================
   OPENGL ES 2.0 RENDERER FOR RAIN & SNOW SHADERS
   ========================================================================== */

private class BgGlRenderer(
    private val onGlError: () -> Unit
) : GLSurfaceView.Renderer {

    private data class GlProg(
        val program: Int,
        val aPos: Int,
        val uRes: Int,
        val uTime: Int,
        val uDark: Int
    )

    private val quadBuffer: FloatBuffer = ByteBuffer.allocateDirect(12 * 4)
        .order(ByteOrder.nativeOrder())
        .asFloatBuffer()
        .apply {
            put(floatArrayOf(-1f, -1f, 1f, -1f, -1f, 1f, -1f, 1f, 1f, -1f, 1f, 1f))
            position(0)
        }

    private var rainProg: GlProg? = null
    private var snowProg: GlProg? = null
    private var surfaceW: Int = 1
    private var surfaceH: Int = 1

    @Volatile private var scene: String = "rain"
    @Volatile private var timeSec: Float = 0f
    @Volatile private var darkMix: Float = 0f

    fun setScene(name: String) {
        if (name == "rain" || name == "snow") scene = name
    }

    fun setDarkMix(mix: Float) {
        darkMix = mix
    }

    fun updateFrame(sceneName: String, t: Float, dark: Float) {
        if (sceneName == "rain" || sceneName == "snow") scene = sceneName
        timeSec = t
        darkMix = dark
    }

    override fun onSurfaceCreated(gl: GL10?, config: EGLConfig?) {
        try {
            rainProg = buildProgram(RAIN_FRAG)
            snowProg = buildProgram(SNOW_FRAG)
            if (rainProg == null || snowProg == null) {
                onGlError()
            }
        } catch (_: Throwable) {
            onGlError()
        }
    }

    override fun onSurfaceChanged(gl: GL10?, width: Int, height: Int) {
        surfaceW = width.coerceAtLeast(1)
        surfaceH = height.coerceAtLeast(1)
        GLES20.glViewport(0, 0, surfaceW, surfaceH)
    }

    override fun onDrawFrame(gl: GL10?) {
        val prog = if (scene == "snow") snowProg else rainProg
        if (prog == null) {
            onGlError()
            return
        }
        try {
            GLES20.glViewport(0, 0, surfaceW, surfaceH)
            GLES20.glUseProgram(prog.program)
            GLES20.glEnableVertexAttribArray(prog.aPos)
            GLES20.glVertexAttribPointer(prog.aPos, 2, GLES20.GL_FLOAT, false, 0, quadBuffer)
            GLES20.glUniform2f(prog.uRes, surfaceW.toFloat(), surfaceH.toFloat())
            GLES20.glUniform1f(prog.uTime, timeSec)
            GLES20.glUniform1f(prog.uDark, darkMix)
            GLES20.glDrawArrays(GLES20.GL_TRIANGLES, 0, 6)
            GLES20.glDisableVertexAttribArray(prog.aPos)
        } catch (_: Throwable) {
            onGlError()
        }
    }

    private fun compileShader(type: Int, src: String): Int {
        val sh = GLES20.glCreateShader(type)
        if (sh == 0) return 0
        GLES20.glShaderSource(sh, src)
        GLES20.glCompileShader(sh)
        val status = IntArray(1)
        GLES20.glGetShaderiv(sh, GLES20.GL_COMPILE_STATUS, status, 0)
        if (status[0] == 0) {
            GLES20.glDeleteShader(sh)
            return 0
        }
        return sh
    }

    private fun buildProgram(fragSrc: String): GlProg? {
        val vs = compileShader(GLES20.GL_VERTEX_SHADER, VERT_SRC)
        val fs = compileShader(GLES20.GL_FRAGMENT_SHADER, fragSrc)
        if (vs == 0 || fs == 0) {
            if (vs != 0) GLES20.glDeleteShader(vs)
            if (fs != 0) GLES20.glDeleteShader(fs)
            return null
        }
        val prog = GLES20.glCreateProgram()
        GLES20.glAttachShader(prog, vs)
        GLES20.glAttachShader(prog, fs)
        GLES20.glLinkProgram(prog)
        GLES20.glDeleteShader(vs)
        GLES20.glDeleteShader(fs)
        val link = IntArray(1)
        GLES20.glGetProgramiv(prog, GLES20.GL_LINK_STATUS, link, 0)
        if (link[0] == 0) {
            GLES20.glDeleteProgram(prog)
            return null
        }
        return GlProg(
            program = prog,
            aPos = GLES20.glGetAttribLocation(prog, "a_pos"),
            uRes = GLES20.glGetUniformLocation(prog, "u_res"),
            uTime = GLES20.glGetUniformLocation(prog, "u_time"),
            uDark = GLES20.glGetUniformLocation(prog, "u_dark")
        )
    }
}

/* ==========================================================================
   2D CANVAS ENGINE: PETALS, GARDEN, VINE, POND, CANOPY + 2D FALLBACKS
   ========================================================================== */

private class BgCanvasView(context: Context, private val onSized: () -> Unit) : View(context) {

    private val rng = Random()
    private fun rand(a: Float, b: Float): Float = a + rng.nextFloat() * (b - a)

    var sceneName: String = "petals"
    var themeMix: Float = 0f

    private var logicalW: Float = 398f
    private var logicalH: Float = 560f
    private var dpr: Float = 1f

    private var bufferBitmap: Bitmap? = null
    private var bufferCanvas: Canvas? = null
    private val dstRect = Rect()
    private val blitPaint = Paint(Paint.FILTER_BITMAP_FLAG)

    private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val strokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
    }
    private val spritePaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    private val grainPaint = Paint()
    private val path = Path()
    private val tmpRect = RectF()
    private val screenXfer = PorterDuffXfermode(PorterDuff.Mode.SCREEN)

    private var grainBitmap: Bitmap? = null
    private val sharpPetals = ArrayList<Bitmap>(3)
    private val blurFarPetals = ArrayList<Bitmap>(3)
    private val blurNearPetals = ArrayList<Bitmap>(3)

    // Scene 1: Petals
    private class Petal(
        val plane: Int,
        val pal: Int,
        var x: Float,
        var y: Float,
        val s: Float,
        val vy: Float,
        val vx: Float,
        var rx: Float,
        var ry: Float,
        var rz: Float,
        val vrx: Float,
        val vry: Float,
        val vrz: Float,
        val ph: Float
    )
    private val petals = ArrayList<Petal>()

    // Scene 2: Garden
    private class GrassBlade(
        val layer: Int,
        val x: Float,
        val h: Float,
        val w: Float,
        val lean: Float,
        val ph: Float
    )
    private class MeadowFlower(
        val rx: Float,
        val h: Float,
        val r: Float,
        val n: Int,
        val col: String,
        val lean: Float,
        val ph: Float,
        val l1: Float,
        val l2: Float
    )
    private class PollenMote(
        var x: Float,
        var y: Float,
        val r: Float,
        val vx: Float,
        val vy: Float,
        val ph: Float
    )
    private val grass = ArrayList<GrassBlade>()
    private val flowers = ArrayList<MeadowFlower>()
    private val pollen = ArrayList<PollenMote>()

    // Scene 3: Vine
    private class PlasterPatch(val x: Float, val y: Float, val r: Float, val dark: Boolean)
    private class VinePt(val x: Float, val y: Float, val u: Float)
    private class IvyNode(
        val u: Float,
        val side: Int,
        val petioleLen: Float,
        val angle: Float,
        val size: Float,
        val tendril: Boolean,
        val dew: Boolean,
        val ph: Float
    )
    private class VineBranch(val u: Float, val dx: Float, val dy: Float, val ph: Float)
    private class IvyVine(
        val baseW: Float,
        val phase: Float,
        val amp: Float,
        val pts: List<VinePt>,
        val nodes: List<IvyNode>,
        val branch: VineBranch?
    )
    private val ivyVines = ArrayList<IvyVine>()
    private val plasterMottle = ArrayList<PlasterPatch>()

    // Scene 4: Pond
    private class PondPebble(val x: Float, val y: Float, val rx: Float, val ry: Float, val rot: Float, val tone: Int)
    private class PondFloater(
        val isLeaf: Boolean,
        var x: Float,
        var y: Float,
        val vx: Float,
        val vy: Float,
        var rot: Float,
        val vrot: Float,
        val s: Float,
        val ph: Float
    )
    private class PondRipple(val x: Float, val y: Float, var r: Float, val maxR: Float, var life: Float)
    private val pebbles = ArrayList<PondPebble>()
    private val floaters = ArrayList<PondFloater>()
    private val ripples = ArrayList<PondRipple>()
    private var nextRippleT: Float = 0f

    // Scene 5: Canopy
    private class WallShadow(val x: Float, val y: Float, val rx: Float, val ry: Float, val rot: Float, val ph: Float)
    private class CanopyLeaf(val f: Float, val side: Int, val len: Float, val wid: Float, val ph: Float)
    private class CanopyBranch(
        val x: Float,
        val y: Float,
        val len: Float,
        val ang: Float,
        val layer: Int,
        val ph: Float,
        val leaves: List<CanopyLeaf>
    )
    private class Firefly(
        var x: Float,
        var y: Float,
        val r: Float,
        val ph: Float,
        val sp: Float,
        val vx: Float,
        val vy: Float
    )
    private val wallShadows = ArrayList<WallShadow>()
    private val canopyBranches = ArrayList<CanopyBranch>()
    private val fireflies = ArrayList<Firefly>()

    init {
        buildAssets()
    }

    fun releaseBitmaps() {
        bufferBitmap?.recycle()
        bufferBitmap = null
        bufferCanvas = null
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        if (w < 10 || h < 10) return
        val density = resources.displayMetrics.density.coerceAtLeast(1f)
        logicalW = w / density
        logicalH = h / density
        dpr = min(density, DPR_CAP)

        val bw = (logicalW * dpr).roundToInt().coerceAtLeast(1)
        val bh = (logicalH * dpr).roundToInt().coerceAtLeast(1)
        if (bufferBitmap?.width != bw || bufferBitmap?.height != bh) {
            bufferBitmap?.recycle()
            bufferBitmap = Bitmap.createBitmap(bw, bh, Bitmap.Config.ARGB_8888)
            bufferCanvas = Canvas(bufferBitmap!!)
        }
        initPetals()
        initGarden()
        initVine()
        initPond()
        initCanopy()
        onSized()
    }

    fun renderStep(scene: String, t: Float, dt: Float, darkMix: Float, reducedMotion: Boolean) {
        sceneName = scene
        themeMix = darkMix
        val c = bufferCanvas ?: return
        c.save()
        c.scale(dpr, dpr)
        when (scene) {
            "petals" -> renderPetals(c, t, dt, reducedMotion)
            "garden" -> renderGarden(c, t, dt, reducedMotion)
            "vine" -> renderVine(c, t, reducedMotion)
            "pond" -> renderPond(c, t, dt, reducedMotion)
            "canopy" -> renderCanopy(c, t, dt, reducedMotion)
            "rain" -> renderRain2DFallback(c, t)
            "snow" -> renderSnow2DFallback(c, t)
        }
        if (grainBitmap != null) {
            grainPaint.alpha = (0.42f * 255f).roundToInt()
            c.drawRect(0f, 0f, logicalW, logicalH, grainPaint)
        }
        c.restore()
        invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        val bmp = bufferBitmap ?: return
        dstRect.set(0, 0, width, height)
        canvas.drawBitmap(bmp, null, dstRect, blitPaint)
    }

    private fun buildAssets() {
        // 96x96 subtle cinema/paper grain pattern
        val gc = Bitmap.createBitmap(96, 96, Bitmap.Config.ARGB_8888)
        val px = IntArray(96 * 96)
        for (i in px.indices) {
            val v = if (rng.nextBoolean()) 255 else 0
            val a = rng.nextInt(9)
            px[i] = Color.argb(a, v, v, v)
        }
        gc.setPixels(px, 0, 96, 0, 0, 96, 96)
        grainBitmap = gc
        grainPaint.shader = BitmapShader(gc, Shader.TileMode.REPEAT, Shader.TileMode.REPEAT)

        // Pre-rendered cupped botanical petal sprites
        val pals = listOf(
            Triple(0xFFC26A58.toInt(), 0xFFD98D82.toInt(), 0xFFFDF6F2.toInt()),
            Triple(0xFFB55E50.toInt(), 0xFFE8B2A8.toInt(), 0xFFFFFAF7.toInt()),
            Triple(0xFFA85449.toInt(), 0xFFD48278.toInt(), 0xFFF7ECE6.toInt())
        )
        for (pal in pals) {
            sharpPetals.add(makePetalSprite(pal.first, pal.second, pal.third, 0f, 64))
            blurFarPetals.add(makePetalSprite(pal.first, pal.second, pal.third, 3.5f, 48))
            blurNearPetals.add(makePetalSprite(pal.first, pal.second, pal.third, 7.5f, 96))
        }
    }

    private fun makePetalSprite(base: Int, mid: Int, tip: Int, blurPx: Float, size: Int): Bitmap {
        val bmp = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        val c = Canvas(bmp)
        c.translate(size * 0.5f, size * 0.5f)
        val s = size * 0.30f

        val p = Path().apply {
            moveTo(0f, s * 0.72f)
            cubicTo(-s * 0.62f, s * 0.36f, -s * 0.78f, -s * 0.38f, -s * 0.16f, -s * 0.68f)
            quadTo(s * 0.08f, -s * 0.78f, s * 0.34f, -s * 0.58f)
            cubicTo(s * 0.72f, -s * 0.24f, s * 0.54f, s * 0.42f, 0f, s * 0.72f)
            close()
        }

        val fp = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.FILL
            shader = RadialGradient(
                -s * 0.12f, s * 0.38f, s * 1.15f,
                intArrayOf(base, mid, tip),
                floatArrayOf(0f, 0.55f, 1f),
                Shader.TileMode.CLAMP
            )
            if (blurPx > 0f) maskFilter = BlurMaskFilter(blurPx, BlurMaskFilter.Blur.NORMAL)
        }
        c.drawPath(p, fp)

        if (blurPx == 0f) {
            val sp = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                style = Paint.Style.STROKE
                strokeCap = Paint.Cap.ROUND
                color = Color.argb((0.58f * 255f).roundToInt(), 255, 252, 248)
                strokeWidth = 0.9f
            }
            c.drawPath(p, sp)

            sp.color = Color.argb((0.22f * 255f).roundToInt(), 122, 58, 52)
            sp.strokeWidth = 0.75f
            val vp = Path()
            for (v in -2..2) {
                vp.reset()
                vp.moveTo(0f, s * 0.62f)
                vp.quadTo(v * s * 0.14f, 0f, v * s * 0.22f, -s * 0.48f)
                c.drawPath(vp, sp)
            }
        }
        return bmp
    }

    // ----- Shared botanical helpers -----

    private fun traceNotchedPetal(s: Float) {
        path.reset()
        path.moveTo(0f, s * 0.52f)
        path.cubicTo(-s * 0.54f, s * 0.22f, -s * 0.58f, -s * 0.34f, -s * 0.14f, -s * 0.52f)
        path.lineTo(0f, -s * 0.36f)
        path.lineTo(s * 0.14f, -s * 0.52f)
        path.cubicTo(s * 0.58f, -s * 0.34f, s * 0.54f, s * 0.22f, 0f, s * 0.52f)
        path.close()
    }

    private fun drawVeinedLeaf(
        c: Canvas,
        x: Float,
        y: Float,
        angleRad: Float,
        len: Float,
        wid: Float,
        scale: Float = 1f,
        hi: Boolean = true
    ) {
        if (scale <= 0.01f) return
        c.save()
        c.translate(x, y)
        c.rotate(Math.toDegrees(angleRad.toDouble()).toFloat())
        c.scale(scale, scale)

        fillPaint.shader = LinearGradient(
            0f, -wid, len, wid,
            intArrayOf(
                mixRgb(31, 71, 57, 28, 52, 44, themeMix),
                mixRgb(58, 110, 91, 76, 128, 106, themeMix),
                mixRgb(111, 161, 136, 136, 188, 164, themeMix)
            ),
            floatArrayOf(0f, 0.55f, 1f),
            Shader.TileMode.CLAMP
        )
        path.reset()
        path.moveTo(0f, 0f)
        path.cubicTo(len * 0.28f, -wid, len * 0.72f, -wid * 0.85f, len, 0f)
        path.cubicTo(len * 0.72f, wid * 0.85f, len * 0.28f, wid, 0f, 0f)
        path.close()
        c.drawPath(path, fillPaint)
        fillPaint.shader = null

        if (hi) {
            path.reset()
            path.moveTo(len * 0.12f, -wid * 0.14f)
            path.quadTo(len * 0.5f, -wid * 0.72f, len * 0.9f, -wid * 0.06f)
            strokePaint.color = mixRgb(162, 206, 178, 158, 208, 184, themeMix, 0.48f)
            strokePaint.strokeWidth = 0.85f
            c.drawPath(path, strokePaint)
        }

        path.reset()
        path.moveTo(1f, 0f)
        path.quadTo(len * 0.5f, -wid * 0.06f, len * 0.88f, 0f)
        strokePaint.color = Color.argb(((0.30f - themeMix * 0.08f) * 255f).roundToInt().coerceIn(0, 255), 255, 252, 240)
        strokePaint.strokeWidth = 0.7f
        c.drawPath(path, strokePaint)

        strokePaint.color = Color.argb(((0.18f - themeMix * 0.06f) * 255f).roundToInt().coerceIn(0, 255), 255, 252, 240)
        strokePaint.strokeWidth = 0.5f
        for (i in 1..2) {
            val f = i * 0.3f
            c.drawLine(len * f, 0f, len * (f + 0.16f), -wid * 0.42f, strokePaint)
            c.drawLine(len * f, 0f, len * (f + 0.16f), wid * 0.42f, strokePaint)
        }
        c.restore()
    }

    private fun drawDewdrop(c: Canvas, x: Float, y: Float, r: Float) {
        fillPaint.shader = null
        fillPaint.color = Color.argb((lerpF(0.32f, 0.52f, themeMix) * 255f).roundToInt(), 14, 28, 22)
        c.drawCircle(x - r * 0.35f, y + r * 0.45f, r * 1.05f, fillPaint)

        fillPaint.shader = RadialGradient(
            x, y + r * 0.35f, r.coerceAtLeast(0.5f),
            intArrayOf(
                Color.argb((lerpF(0.92f, 0.68f, themeMix) * 255f).roundToInt(), 255, 254, 246),
                Color.argb((lerpF(0.45f, 0.28f, themeMix) * 255f).roundToInt(), 196, 226, 206),
                Color.argb((lerpF(0.56f, 0.72f, themeMix) * 255f).roundToInt(), 22, 48, 38)
            ),
            floatArrayOf(0f, 0.55f, 1f),
            Shader.TileMode.CLAMP
        )
        c.drawCircle(x, y, r, fillPaint)
        fillPaint.shader = null

        fillPaint.color = Color.argb((0.96f * 255f).roundToInt(), 255, 255, 255)
        c.drawCircle(x + r * 0.28f, y - r * 0.32f, r * 0.26f, fillPaint)
    }

    private fun setBeamBlend(paint: Paint, useSoftLight: Boolean) {
        if (Build.VERSION.SDK_INT >= 29) {
            paint.blendMode = if (useSoftLight) BlendMode.SOFT_LIGHT else BlendMode.SCREEN
        } else {
            paint.xfermode = screenXfer
        }
    }

    private fun clearBeamBlend(paint: Paint) {
        if (Build.VERSION.SDK_INT >= 29) {
            paint.blendMode = null
        } else {
            paint.xfermode = null
        }
    }

    // ----- SCENE 1: PETALS -----

    private fun initPetals() {
        petals.clear()
        fun makeP(plane: Int): Petal = Petal(
            plane = plane,
            pal = rng.nextInt(3),
            x = rand(-30f, logicalW + 40f),
            y = rand(-20f, logicalH + 20f),
            s = when (plane) {
                0 -> rand(14f, 22f)
                1 -> rand(21f, 33f)
                else -> rand(48f, 72f)
            },
            vy = when (plane) {
                0 -> rand(10f, 18f)
                1 -> rand(18f, 28f)
                else -> rand(32f, 48f)
            },
            vx = rand(-10f, 4f),
            rx = rand(0f, 6.28f),
            ry = rand(0f, 6.28f),
            rz = rand(0f, 6.28f),
            vrx = rand(0.6f, 1.4f) * if (rng.nextBoolean()) 1f else -1f,
            vry = rand(0.5f, 1.2f) * if (rng.nextBoolean()) 1f else -1f,
            vrz = rand(0.25f, 0.7f) * if (rng.nextBoolean()) 1f else -1f,
            ph = rand(0f, 6.28f)
        )
        repeat(14) { petals.add(makeP(0)) }
        repeat(14) { petals.add(makeP(1)) }
        repeat(4) { petals.add(makeP(2)) }
    }

    private fun renderPetals(c: Canvas, t: Float, dt: Float, reducedMotion: Boolean) {
        val w = logicalW
        val h = logicalH

        fillPaint.shader = LinearGradient(
            0f, 0f, 0f, h,
            mixRgb(242, 230, 212, 14, 18, 17, themeMix),
            mixRgb(228, 213, 190, 22, 27, 25, themeMix),
            Shader.TileMode.CLAMP
        )
        c.drawRect(0f, 0f, w, h, fillPaint)

        fillPaint.shader = RadialGradient(
            w * 0.85f, h * 0.08f, (h * 0.92f).coerceAtLeast(1f),
            mixRgb(255, 245, 218, 136, 178, 162, themeMix, lerpF(0.54f, 0.16f, themeMix)),
            Color.TRANSPARENT,
            Shader.TileMode.CLAMP
        )
        c.drawRect(0f, 0f, w, h, fillPaint)

        val useSoft = themeMix <= 0.5f
        setBeamBlend(fillPaint, useSoft)
        val alphaBoost = if (useSoft && Build.VERSION.SDK_INT < 29) 0.55f else 1f
        for (i in 0 until 3) {
            val bx = w * (0.26f + i * 0.26f) + sin(t * 0.22f + i * 1.9f) * 18f
            c.save()
            c.translate(bx, -25f)
            c.rotate(Math.toDegrees(0.40).toFloat())
            val a = lerpF(0.34f, 0.10f, themeMix) * (0.7f + 0.3f * sin(t * 0.4f + i * 2.1f)) * alphaBoost
            fillPaint.shader = LinearGradient(
                0f, 0f, 0f, h * 1.2f,
                intArrayOf(
                    mixRgb(255, 246, 218, 176, 224, 204, themeMix, a),
                    mixRgb(255, 236, 192, 127, 181, 155, themeMix, a * 0.3f),
                    Color.TRANSPARENT
                ),
                floatArrayOf(0f, 0.65f, 1f),
                Shader.TileMode.CLAMP
            )
            val halfW = 22f + i * 8f
            c.drawRect(-halfW, 0f, halfW, h * 1.25f, fillPaint)
            c.restore()
        }
        clearBeamBlend(fillPaint)
        fillPaint.shader = null

        val gust = sin(t * 0.38f) * 14f + sin(t * 0.92f) * 5f - 5f
        for (p in petals) {
            if (!reducedMotion) {
                val gf = when (p.plane) {
                    0 -> 0.45f
                    1 -> 1.0f
                    else -> 1.5f
                }
                val lift = sin(p.ry) * 10f * gf
                p.x += (p.vx + (gust + lift) * gf) * dt
                p.y += (p.vy + cos(t * 0.8f + p.ph) * 3.5f) * dt
                p.rx += p.vrx * dt
                p.ry += p.vry * dt
                p.rz += p.vrz * dt
                if (p.y > h + 50f) { p.y = -45f; p.x = rand(-20f, w + 50f) }
                if (p.x < -60f) p.x = w + 50f
                if (p.x > w + 70f) p.x = -50f
            }

            val sx = cos(p.ry)
            val sy = cos(p.rx)
            val safeSX = (if (sx == 0f) 1f else sign(sx)) * max(0.18f, abs(sx))
            val safeSY = (if (sy == 0f) 1f else sign(sy)) * max(0.22f, abs(sy))
            val spr = when (p.plane) {
                0 -> blurFarPetals[p.pal]
                1 -> sharpPetals[p.pal]
                else -> blurNearPetals[p.pal]
            }

            c.save()
            c.translate(p.x, p.y)
            c.rotate(Math.toDegrees(p.rz.toDouble()).toFloat())
            c.scale(safeSX, safeSY)
            val underside = if (sx < 0f) 0.82f else 1.0f
            val baseAlpha = when (p.plane) {
                0 -> lerpF(0.64f, 0.38f, themeMix)
                1 -> lerpF(0.96f, 0.82f, themeMix)
                else -> lerpF(0.46f, 0.28f, themeMix)
            }
            spritePaint.alpha = (baseAlpha * underside * 255f).roundToInt().coerceIn(0, 255)
            tmpRect.set(-p.s * 0.5f, -p.s * 0.5f, p.s * 0.5f, p.s * 0.5f)
            c.drawBitmap(spr, null, tmpRect, spritePaint)
            c.restore()
        }
    }

    // ----- SCENE 2: GARDEN -----

    private fun initGarden() {
        grass.clear()
        flowers.clear()
        pollen.clear()
        for (i in 0 until 92) {
            val layer = if (i < 34) 0 else if (i < 64) 1 else 2
            grass.add(
                GrassBlade(
                    layer = layer,
                    x = (i / 91f) * (logicalW + 30f) - 15f + rand(-4f, 4f),
                    h = when (layer) {
                        0 -> rand(62f, 118f)
                        1 -> rand(44f, 86f)
                        else -> rand(26f, 56f)
                    },
                    w = when (layer) {
                        0 -> rand(2.0f, 3.2f)
                        1 -> rand(2.6f, 4.1f)
                        else -> rand(3.2f, 5.0f)
                    },
                    lean = rand(-14f, 14f),
                    ph = rand(0f, (PI * 2.0).toFloat())
                )
            )
        }
        val specs = listOf(
            MeadowFlower(0.12f, 225f, 22f, 8, "pet1", -12f, 0f, rand(0.32f, 0.44f), rand(0.56f, 0.68f)),
            MeadowFlower(0.29f, 158f, 17f, 6, "pet2", 10f, 1.2f, rand(0.32f, 0.44f), rand(0.56f, 0.68f)),
            MeadowFlower(0.47f, 124f, 15f, 5, "clay", -6f, 2.4f, rand(0.32f, 0.44f), rand(0.56f, 0.68f)),
            MeadowFlower(0.66f, 192f, 20f, 7, "ivory", 14f, 3.6f, rand(0.32f, 0.44f), rand(0.56f, 0.68f)),
            MeadowFlower(0.85f, 245f, 24f, 8, "pet2", -16f, 4.8f, rand(0.32f, 0.44f), rand(0.56f, 0.68f)),
            MeadowFlower(0.55f, 172f, 18f, 6, "pet1", 7f, 6.0f, rand(0.32f, 0.44f), rand(0.56f, 0.68f))
        )
        flowers.addAll(specs)
        repeat(22) {
            pollen.add(
                PollenMote(
                    x = rand(0f, logicalW),
                    y = rand(logicalH * 0.45f, logicalH),
                    r = rand(1.3f, 2.7f),
                    vx = rand(6f, 16f),
                    vy = rand(-16f, -6f),
                    ph = rand(0f, (PI * 2.0).toFloat())
                )
            )
        }
    }

    private fun drawMeadowBloom(c: Canvas, x: Float, y: Float, r: Float, count: Int, colKey: String, rotRad: Float, breathe: Float) {
        c.save()
        c.translate(x, y)
        c.rotate(Math.toDegrees(rotRad.toDouble()).toFloat())
        c.scale(breathe, breathe)

        val mainC = when (colKey) {
            "clay" -> mixRgb(194, 96, 56, 224, 138, 95, themeMix)
            "ivory" -> mixRgb(248, 240, 224, 218, 212, 200, themeMix)
            "pet1" -> mixRgb(224, 152, 146, 232, 179, 171, themeMix)
            else -> mixRgb(208, 128, 120, 207, 143, 132, themeMix)
        }
        val tipC = mixRgb(255, 249, 246, 250, 234, 230, themeMix)
        val centerC = mixRgb(172, 78, 44, 224, 138, 95, themeMix)

        fillPaint.shader = LinearGradient(
            0f, 0f, 0f, -r * 1.12f,
            intArrayOf(centerC, mainC, tipC),
            floatArrayOf(0f, 0.32f, 1f),
            Shader.TileMode.CLAMP
        )
        path.reset()
        path.moveTo(0f, 0f)
        path.cubicTo(-r * 0.35f, -r * 0.35f, -r * 0.4f, -r * 0.92f, 0f, -r * 1.1f)
        path.cubicTo(r * 0.4f, -r * 0.92f, r * 0.35f, -r * 0.35f, 0f, 0f)
        path.close()
        for (i in 0 until count) {
            c.save()
            c.rotate(i * (360f / count))
            c.drawPath(path, fillPaint)
            c.restore()
        }

        fillPaint.shader = null
        fillPaint.color = centerC
        c.drawCircle(0f, 0f, r * 0.22f, fillPaint)

        fillPaint.color = mixRgb(248, 218, 150, 242, 206, 132, themeMix)
        for (i in 0 until 6) {
            val a = (i / 6.0) * PI * 2.0
            c.drawCircle(cos(a).toFloat() * r * 0.12f, sin(a).toFloat() * r * 0.12f, r * 0.055f, fillPaint)
        }
        c.restore()
    }

    private fun drawGrassLayer(c: Canvas, layer: Int, t: Float, reducedMotion: Boolean) {
        val h = logicalH
        if (layer == 2) {
            fillPaint.shader = LinearGradient(
                0f, h - 60f, 0f, h,
                intArrayOf(
                    mixRgb(92, 124, 82, 58, 94, 78, themeMix, 0.95f),
                    mixRgb(31, 62, 50, 24, 44, 38, themeMix, 0.97f),
                    mixRgb(22, 46, 38, 16, 30, 26, themeMix, 0.99f)
                ),
                floatArrayOf(0f, 0.55f, 1f),
                Shader.TileMode.CLAMP
            )
        } else {
            fillPaint.shader = null
            fillPaint.color = if (layer == 1) {
                mixRgb(60, 98, 78, 44, 76, 64, themeMix, 0.85f)
            } else {
                mixRgb(132, 152, 136, 30, 48, 44, themeMix, 0.56f)
            }
        }

        for (g in grass) {
            if (g.layer != layer) continue
            val wave = if (reducedMotion) 0f else sin(t * 1.75f - g.x * 0.018f + g.ph * 0.25f) * (8f + g.h * 0.085f)
            val tipX = g.x + g.lean + wave
            val tipY = h - g.h
            val cpX = g.x + (g.lean + wave) * 0.4f
            val cpY = h - g.h * 0.55f
            path.reset()
            path.moveTo(g.x - g.w * 0.5f, h + 4f)
            path.quadTo(cpX - g.w * 0.2f, cpY, tipX, tipY)
            path.quadTo(cpX + g.w * 0.25f, cpY, g.x + g.w * 0.5f, h + 4f)
            path.close()
            c.drawPath(path, fillPaint)
        }
        fillPaint.shader = null
    }

    private fun renderGarden(c: Canvas, t: Float, dt: Float, reducedMotion: Boolean) {
        val w = logicalW
        val h = logicalH

        fillPaint.shader = LinearGradient(
            0f, 0f, 0f, h,
            mixRgb(234, 219, 196, 12, 16, 16, themeMix),
            mixRgb(215, 203, 178, 20, 28, 25, themeMix),
            Shader.TileMode.CLAMP
        )
        c.drawRect(0f, 0f, w, h, fillPaint)

        fillPaint.shader = LinearGradient(
            0f, h * 0.60f, 0f, h,
            intArrayOf(
                Color.TRANSPARENT,
                mixRgb(190, 204, 186, 28, 44, 38, themeMix, lerpF(0.45f, 0.24f, themeMix)),
                mixRgb(166, 184, 162, 18, 30, 26, themeMix, lerpF(0.58f, 0.35f, themeMix))
            ),
            floatArrayOf(0f, 0.5f, 1f),
            Shader.TileMode.CLAMP
        )
        c.drawRect(0f, h * 0.60f, w, h, fillPaint)
        fillPaint.shader = null

        drawGrassLayer(c, 0, t, reducedMotion)

        for (f in flowers) {
            val bx = f.rx * w
            val by = h + 6f
            val sway = if (reducedMotion) 0f else sin(t * 1.3f - bx * 0.014f + f.ph * 0.3f) * (8f + f.h * 0.032f)
            val tx = bx + f.lean + sway
            val ty = by - f.h
            val cx = bx + (f.lean + sway) * 0.42f
            val cy = by - f.h * 0.52f

            path.reset()
            path.moveTo(bx, by)
            path.quadTo(cx, cy, tx, ty)
            strokePaint.color = mixRgb(38, 76, 62, 116, 168, 144, themeMix)
            strokePaint.strokeWidth = 2.4f
            c.drawPath(path, strokePaint)

            fun qx(u: Float) = (1f - u) * (1f - u) * bx + 2f * (1f - u) * u * cx + u * u * tx
            fun qy(u: Float) = (1f - u) * (1f - u) * by + 2f * (1f - u) * u * cy + u * u * ty

            val p1x = qx(f.l1); val p1y = qy(f.l1)
            val p2x = qx(f.l2); val p2y = qy(f.l2)
            drawVeinedLeaf(c, p1x, p1y, -0.55f + sway * 0.008f, 24f, 7f, 1f, true)
            drawVeinedLeaf(c, p1x, p1y, PI.toFloat() + 0.55f + sway * 0.008f, 20f, 6f, 0.9f, false)
            drawVeinedLeaf(c, p2x, p2y, -0.75f + sway * 0.01f, 18f, 5.5f, 1f, true)

            val breathe = if (reducedMotion) 1f else 0.97f + 0.03f * sin(t * 1.8f + f.ph)
            drawMeadowBloom(c, tx, ty, f.r, f.n, f.col, sway * 0.012f, breathe)
        }

        drawGrassLayer(c, 1, t, reducedMotion)
        drawGrassLayer(c, 2, t, reducedMotion)

        for (s in pollen) {
            if (!reducedMotion) {
                s.x += (s.vx + sin(t * 1.1f + s.ph) * 7f) * dt
                s.y += s.vy * dt
                if (s.y < h * 0.15f || s.x > w + 15f) {
                    s.x = rand(-10f, w * 0.85f)
                    s.y = rand(h * 0.65f, h)
                }
            }
            val pulse = 0.35f + 0.65f * sin(t * 2.5f + s.ph)
            val rad = s.r * lerpF(1.1f, 1.9f, themeMix)
            val outer = (rad * 2.8f).coerceAtLeast(1f)
            fillPaint.shader = RadialGradient(
                s.x, s.y, outer,
                intArrayOf(
                    Color.argb((pulse * 0.92f * 255f).roundToInt().coerceIn(0, 255), 255, 253, 240),
                    mixRgb(238, 198, 108, 202, 238, 146, themeMix, pulse * 0.54f),
                    Color.TRANSPARENT
                ),
                floatArrayOf(0f, 0.45f, 1f),
                Shader.TileMode.CLAMP
            )
            c.drawCircle(s.x, s.y, outer, fillPaint)
        }
        fillPaint.shader = null
    }

    // ----- SCENE 3: VINE -----

    private fun cubicPt(x0: Float, y0: Float, x1: Float, y1: Float, x2: Float, y2: Float, x3: Float, y3: Float, u: Float): Pair<Float, Float> {
        val m = 1f - u
        val m2 = m * m
        val m3 = m2 * m
        val u2 = u * u
        val u3 = u2 * u
        return (m3 * x0 + 3f * m2 * u * x1 + 3f * m * u2 * x2 + u3 * x3) to
            (m3 * y0 + 3f * m2 * u * y1 + 3f * m * u2 * y2 + u3 * y3)
    }

    private fun initVine() {
        ivyVines.clear()
        plasterMottle.clear()
        for (i in 0 until 14) {
            plasterMottle.add(PlasterPatch(rand(0f, logicalW), rand(0f, logicalH), rand(45f, 130f), i % 2 == 0))
        }

        data class VineSpec(
            val x0: Float, val y0: Float, val x1: Float, val y1: Float,
            val x2: Float, val y2: Float, val x3: Float, val y3: Float,
            val baseW: Float, val leaves: Int, val phase: Float, val amp: Float
        )
        val specs = listOf(
            VineSpec(-10f, 18f, 46f, 82f, 24f, 245f, 44f, logicalH * 0.78f, 3.4f, 15, 0.0f, 13f),
            VineSpec(22f, -12f, 96f, 42f, 76f, 156f, 108f, logicalH * 0.44f, 2.6f, 11, 1.4f, 16f),
            VineSpec(92f, -14f, 162f, 26f, 215f, 44f, logicalW * 0.66f, 92f, 2.2f, 9, 2.6f, 11f)
        )

        val steps = 42
        specs.forEachIndexed { vIdx, sp ->
            val pts = ArrayList<VinePt>(steps + 1)
            for (i in 0..steps) {
                val u = i.toFloat() / steps
                val (px, py) = cubicPt(sp.x0, sp.y0, sp.x1, sp.y1, sp.x2, sp.y2, sp.x3, sp.y3, u)
                pts.add(VinePt(px, py, u))
            }
            val nodes = ArrayList<IvyNode>(sp.leaves)
            for (i in 0 until sp.leaves) {
                val u = 0.07f + (i.toFloat() / (sp.leaves - 1)) * 0.89f
                val idx = min(steps - 1, (u * steps).toInt())
                val pA = pts[idx]
                val pB = pts[idx + 1]
                val tan = atan2(pB.y - pA.y, pB.x - pA.x)
                val side = if ((i + vIdx) % 2 == 0) 1 else -1
                val sizeScale = lerpF(1.18f, 0.48f, u)
                nodes.add(
                    IvyNode(
                        u = u,
                        side = side,
                        petioleLen = rand(7f, 13f) * sizeScale,
                        angle = tan + side * rand(0.68f, 1.15f),
                        size = rand(19f, 27f) * sizeScale,
                        tendril = (i == 3 || i == 7 || i == 11) && vIdx < 2,
                        dew = (vIdx == 0 && (i == 2 || i == 6 || i == 10)) || (vIdx == 1 && (i == 3 || i == 7)),
                        ph = rand(0f, (PI * 2.0).toFloat())
                    )
                )
            }
            val branch = if (vIdx < 2) {
                VineBranch(
                    u = if (vIdx == 0) 0.36f else 0.48f,
                    dx = if (vIdx == 0) 52f else 42f,
                    dy = if (vIdx == 0) 64f else 48f,
                    ph = vIdx * 1.7f
                )
            } else null
            ivyVines.add(IvyVine(sp.baseW, sp.phase, sp.amp, pts, nodes, branch))
        }
    }

    private fun traceIvyLeafPath(s: Float) {
        path.reset()
        path.moveTo(0f, 0f)
        path.cubicTo(-s * 0.28f, -s * 0.42f, -s * 0.06f, -s * 0.82f, s * 0.32f, -s * 0.62f)
        path.cubicTo(s * 0.56f, -s * 0.72f, s * 0.82f, -s * 0.34f, s * 1.05f, 0f)
        path.cubicTo(s * 0.82f, s * 0.34f, s * 0.56f, s * 0.72f, s * 0.32f, s * 0.62f)
        path.cubicTo(-s * 0.06f, s * 0.82f, -s * 0.28f, s * 0.42f, 0f, 0f)
        path.close()
    }

    private fun drawIvyLeaf(c: Canvas, x: Float, y: Float, angleRad: Float, s: Float, shadowPaint: Paint? = null) {
        c.save()
        c.translate(x, y)
        c.rotate(Math.toDegrees(angleRad.toDouble()).toFloat())
        traceIvyLeafPath(s)

        if (shadowPaint != null) {
            c.drawPath(path, shadowPaint)
            c.restore()
            return
        }

        fillPaint.shader = LinearGradient(
            s * 0.1f, -s * 0.55f, s * 0.75f, s * 0.58f,
            intArrayOf(
                mixRgb(111, 161, 136, 116, 168, 140, themeMix),
                mixRgb(58, 110, 91, 62, 108, 88, themeMix),
                mixRgb(31, 71, 57, 22, 42, 36, themeMix)
            ),
            floatArrayOf(0f, 0.5f, 1f),
            Shader.TileMode.CLAMP
        )
        c.drawPath(path, fillPaint)
        fillPaint.shader = null

        path.reset()
        path.moveTo(s * 0.16f, -s * 0.18f)
        path.quadTo(s * 0.46f, -s * 0.48f, s * 0.82f, -s * 0.12f)
        strokePaint.color = Color.argb((lerpF(0.32f, 0.16f, themeMix) * 255f).roundToInt(), 255, 252, 236)
        strokePaint.strokeWidth = max(0.7f, s * 0.055f)
        c.drawPath(path, strokePaint)

        path.reset()
        path.moveTo(s * 0.04f, 0f)
        path.quadTo(s * 0.48f, -s * 0.05f, s * 0.94f, 0f)
        strokePaint.color = Color.argb((lerpF(0.34f, 0.22f, themeMix) * 255f).roundToInt(), 232, 242, 224)
        strokePaint.strokeWidth = max(0.55f, s * 0.036f)
        c.drawPath(path, strokePaint)

        strokePaint.color = Color.argb((lerpF(0.22f, 0.14f, themeMix) * 255f).roundToInt(), 232, 242, 224)
        strokePaint.strokeWidth = max(0.4f, s * 0.024f)
        val veins = arrayOf(
            floatArrayOf(0.22f, 0.48f, 0.36f),
            floatArrayOf(0.46f, 0.72f, 0.28f),
            floatArrayOf(0.68f, 0.86f, 0.16f)
        )
        for (vp in veins) {
            val f0 = vp[0]; val f1 = vp[1]; val spread = vp[2]
            val mid = (f0 + f1) * 0.5f
            path.reset()
            path.moveTo(s * f0, 0f)
            path.quadTo(s * mid, -s * spread * 0.55f, s * f1, -s * spread)
            path.moveTo(s * f0, 0f)
            path.quadTo(s * mid, s * spread * 0.55f, s * f1, s * spread)
            c.drawPath(path, strokePaint)
        }
        c.restore()
    }

    private fun renderVine(c: Canvas, t: Float, reducedMotion: Boolean) {
        val w = logicalW
        val h = logicalH

        fillPaint.shader = LinearGradient(
            0f, 0f, w, h,
            mixRgb(237, 228, 211, 19, 22, 21, themeMix),
            mixRgb(223, 211, 190, 27, 31, 29, themeMix),
            Shader.TileMode.CLAMP
        )
        c.drawRect(0f, 0f, w, h, fillPaint)

        for (m in plasterMottle) {
            val col = if (m.dark) {
                mixRgb(196, 184, 162, 8, 10, 10, themeMix, lerpF(0.14f, 0.22f, themeMix))
            } else {
                mixRgb(250, 244, 232, 34, 38, 36, themeMix, lerpF(0.22f, 0.14f, themeMix))
            }
            fillPaint.shader = RadialGradient(m.x, m.y, m.r, col, Color.TRANSPARENT, Shader.TileMode.CLAMP)
            c.drawRect(m.x - m.r, m.y - m.r, m.x + m.r, m.y + m.r, fillPaint)
        }

        fillPaint.shader = RadialGradient(
            w * 0.92f, h * 0.04f, (h * 0.95f).coerceAtLeast(1f),
            mixRgb(255, 246, 222, 128, 166, 152, themeMix, lerpF(0.46f, 0.14f, themeMix)),
            Color.TRANSPARENT,
            Shader.TileMode.CLAMP
        )
        c.drawRect(0f, 0f, w, h, fillPaint)
        fillPaint.shader = null

        fun swayAt(v: IvyVine, u: Float): Float =
            if (reducedMotion) 0f else sin(t * 0.95f - u * 2.4f + v.phase) * (u * u * v.amp)

        // PASS 1: Diagonal 3D wall cast shadows
        val shCol = mixRgb(54, 48, 38, 0, 0, 0, themeMix, lerpF(0.16f, 0.42f, themeMix))
        val shBlur = BlurMaskFilter(9f, BlurMaskFilter.Blur.NORMAL)
        val shStroke = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeCap = Paint.Cap.ROUND
            color = shCol
            maskFilter = shBlur
        }
        val shFill = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.FILL
            color = shCol
            maskFilter = shBlur
        }

        for (v in ivyVines) {
            path.reset()
            v.pts.forEachIndexed { idx, p ->
                val sw = swayAt(v, p.u)
                val off = 5f + p.u * 13f
                val sx = p.x + sw - off * 0.82f
                val sy = p.y + off
                if (idx == 0) path.moveTo(sx, sy) else path.lineTo(sx, sy)
            }
            shStroke.strokeWidth = v.baseW * 1.1f
            c.drawPath(path, shStroke)

            for (n in v.nodes) {
                val idx = min(v.pts.size - 1, (n.u * (v.pts.size - 1)).toInt())
                val p = v.pts[idx]
                val sw = swayAt(v, n.u)
                val fl = if (reducedMotion) 0f else sin(t * 1.8f + n.ph) * 0.06f * n.u
                val off = 5f + n.u * 14f
                val lx = p.x + sw + cos(n.angle + fl) * n.petioleLen - off * 0.82f
                val ly = p.y + sin(n.angle + fl) * n.petioleLen + off
                drawIvyLeaf(c, lx, ly, n.angle + fl, n.size, shadowPaint = shFill)
            }
        }

        // PASS 2: Woody stems, side shoots, tendrils, veined leaves & dewdrops
        val stemCol = mixRgb(54, 82, 62, 74, 112, 92, themeMix)
        val branchCol = mixRgb(66, 98, 72, 86, 128, 104, themeMix)
        val petioleCol = mixRgb(62, 92, 68, 82, 120, 98, themeMix)
        val tendrilCol = mixRgb(112, 144, 96, 108, 152, 126, themeMix, 0.85f)

        for (v in ivyVines) {
            strokePaint.color = stemCol
            for (i in 1 until v.pts.size) {
                val p0 = v.pts[i - 1]
                val p1 = v.pts[i]
                val s0 = swayAt(v, p0.u)
                val s1 = swayAt(v, p1.u)
                strokePaint.strokeWidth = lerpF(v.baseW, 1.1f, p1.u)
                c.drawLine(p0.x + s0, p0.y, p1.x + s1, p1.y, strokePaint)
            }

            v.branch?.let { br ->
                val idx = (br.u * (v.pts.size - 1)).toInt().coerceIn(0, v.pts.size - 1)
                val bp = v.pts[idx]
                val sw = swayAt(v, br.u)
                val tipSw = if (reducedMotion) 0f else sin(t * 1.15f + br.ph) * 7f
                val bx0 = bp.x + sw; val by0 = bp.y
                val bx1 = bx0 + br.dx + tipSw; val by1 = by0 + br.dy
                path.reset()
                path.moveTo(bx0, by0)
                path.quadTo(bx0 + br.dx * 0.6f, by0 + br.dy * 0.25f, bx1, by1)
                strokePaint.color = branchCol
                strokePaint.strokeWidth = 1.35f
                c.drawPath(path, strokePaint)
                drawIvyLeaf(c, bx1, by1, atan2(br.dy, br.dx), 11f)
            }

            for (n in v.nodes) {
                val idx = min(v.pts.size - 1, (n.u * (v.pts.size - 1)).toInt())
                val p = v.pts[idx]
                val sw = swayAt(v, n.u)
                val fl = if (reducedMotion) 0f else sin(t * 1.8f + n.ph) * 0.06f * n.u
                val bx = p.x + sw; val by = p.y
                val ang = n.angle + fl
                val lx = bx + cos(ang) * n.petioleLen
                val ly = by + sin(ang) * n.petioleLen

                strokePaint.color = petioleCol
                strokePaint.strokeWidth = 1.1f
                c.drawLine(bx, by, lx, ly, strokePaint)

                if (n.tendril) {
                    c.save()
                    c.translate(bx, by)
                    c.rotate(Math.toDegrees((ang + n.side * 0.5f + fl * 1.2f).toDouble()).toFloat())
                    path.reset()
                    for (k in 0..24) {
                        val f = k / 24f
                        val th = f * 2.2f * (PI * 2.0).toFloat() * n.side
                        val rad = 2.0f + f * 7.5f
                        val tx = f * 15f + cos(th) * rad * 0.5f
                        val ty = sin(th) * rad * 0.5f
                        if (k == 0) path.moveTo(tx, ty) else path.lineTo(tx, ty)
                    }
                    strokePaint.color = tendrilCol
                    strokePaint.strokeWidth = 1.0f
                    c.drawPath(path, strokePaint)
                    c.restore()
                }

                drawIvyLeaf(c, lx, ly, ang, n.size)

                if (n.dew) {
                    val dx = lx + cos(ang) * (n.size * 0.52f) - sin(ang) * (n.size * 0.14f)
                    val dy = ly + sin(ang) * (n.size * 0.52f) + cos(ang) * (n.size * 0.14f)
                    drawDewdrop(c, dx, dy, 2.7f)
                }
            }
        }
    }

    // ----- SCENE 4: POND -----

    private fun initPond() {
        ripples.clear()
        floaters.clear()
        pebbles.clear()
        val wSpan = max(1f, logicalW - 36f)
        val hSpan = max(1f, logicalH - 70f)
        for (i in 0 until 12) {
            pebbles.add(
                PondPebble(
                    x = ((i * 89 + 34) % wSpan) + 18f,
                    y = ((i * 127 + 52) % hSpan) + 35f,
                    rx = 18f + (i % 3) * 13f,
                    ry = 13f + (i % 2) * 9f,
                    rot = i * 0.65f,
                    tone = i % 3
                )
            )
        }
        for (i in 0 until 6) {
            floaters.add(
                PondFloater(
                    isLeaf = i == 0,
                    x = rand(30f, max(31f, logicalW - 30f)),
                    y = rand(60f, max(61f, logicalH - 60f)),
                    vx = rand(3f, 8f),
                    vy = rand(2f, 6f),
                    rot = rand(0f, (PI * 2.0).toFloat()),
                    vrot = rand(-0.2f, 0.2f),
                    s = if (i == 0) 22f else rand(10f, 15f),
                    ph = rand(0f, (PI * 2.0).toFloat())
                )
            )
        }
        ripples.add(PondRipple(logicalW * 0.65f, logicalH * 0.34f, 10f, 135f, 0.75f))
        nextRippleT = 0f
    }

    private fun spawnRipple(x: Float, y: Float) {
        ripples.add(PondRipple(x, y, 4f, rand(95f, 155f), 1f))
        if (ripples.size > 10) ripples.removeAt(0)
    }

    private fun renderPond(c: Canvas, t: Float, dt: Float, reducedMotion: Boolean) {
        val w = logicalW
        val h = logicalH

        fillPaint.shader = LinearGradient(
            0f, 0f, 0f, h,
            mixRgb(184, 204, 192, 12, 23, 22, themeMix),
            mixRgb(138, 166, 152, 19, 36, 34, themeMix),
            Shader.TileMode.CLAMP
        )
        c.drawRect(0f, 0f, w, h, fillPaint)

        for (pb in pebbles) {
            c.save()
            c.translate(pb.x, pb.y)
            c.rotate(Math.toDegrees(pb.rot.toDouble()).toFloat())
            val hi = when (pb.tone) {
                0 -> mixRgb(154, 162, 152, 32, 48, 44, themeMix, lerpF(0.56f, 0.42f, themeMix))
                1 -> mixRgb(146, 140, 130, 32, 48, 44, themeMix, lerpF(0.56f, 0.42f, themeMix))
                else -> mixRgb(118, 138, 128, 32, 48, 44, themeMix, lerpF(0.56f, 0.42f, themeMix))
            }
            val lo = when (pb.tone) {
                0 -> mixRgb(98, 114, 108, 16, 26, 24, themeMix, lerpF(0.42f, 0.34f, themeMix))
                1 -> mixRgb(94, 98, 92, 16, 26, 24, themeMix, lerpF(0.42f, 0.34f, themeMix))
                else -> mixRgb(76, 98, 90, 16, 26, 24, themeMix, lerpF(0.42f, 0.34f, themeMix))
            }
            fillPaint.shader = RadialGradient(-pb.rx * 0.25f, -pb.ry * 0.25f, pb.rx, hi, lo, Shader.TileMode.CLAMP)
            tmpRect.set(-pb.rx, -pb.ry, pb.rx, pb.ry)
            c.drawOval(tmpRect, fillPaint)
            c.restore()
        }
        fillPaint.shader = null

        setBeamBlend(strokePaint, useSoftLight = false)
        strokePaint.color = mixRgb(255, 248, 218, 156, 220, 198, themeMix, lerpF(0.28f, 0.16f, themeMix))
        strokePaint.strokeWidth = 2.0f
        for (row in 0 until 9) {
            path.reset()
            val baseY = (row / 8f) * h
            var x = 0f
            while (x <= w + 22f) {
                val y = baseY + sin(x * 0.022f + t * 0.9f + row * 1.1f) * 18f + cos(x * 0.015f - t * 0.65f + row) * 12f
                if (x == 0f) path.moveTo(x, y) else path.lineTo(x, y)
                x += 22f
            }
            c.drawPath(path, strokePaint)
        }
        clearBeamBlend(strokePaint)

        if (!reducedMotion && t > nextRippleT) {
            spawnRipple(rand(40f, max(41f, w - 40f)), rand(60f, max(61f, h - 80f)))
            nextRippleT = t + rand(2.2f, 4.2f)
        }

        for (i in ripples.size - 1 downTo 0) {
            val rp = ripples[i]
            if (!reducedMotion) {
                rp.life -= dt * 0.36f
                rp.r = lerpF(rp.maxR, 4f, rp.life)
            }
            if (rp.life <= 0f) {
                ripples.removeAt(i)
                continue
            }
            for (ring in 0 until 3) {
                val rr = rp.r - ring * 14f
                if (rr <= 2f) continue
                val a = rp.life * (1f - ring * 0.28f)
                strokePaint.color = mixRgb(38, 72, 62, 6, 12, 11, themeMix, a * 0.28f)
                strokePaint.strokeWidth = 1.8f
                c.drawCircle(rp.x, rp.y, rr + 1.6f, strokePaint)

                strokePaint.color = Color.argb((a * lerpF(0.76f, 0.42f, themeMix) * 255f).roundToInt().coerceIn(0, 255), 255, 254, 248)
                strokePaint.strokeWidth = 1.3f
                c.drawCircle(rp.x, rp.y, rr, strokePaint)
            }
        }

        for (f in floaters) {
            if (!reducedMotion) {
                f.x += f.vx * dt
                f.y += (f.vy + sin(t * 0.8f + f.ph) * 2.5f) * dt
                f.rot += f.vrot * dt
                if (f.x > w + 30f) f.x = -25f
                if (f.y > h + 30f) f.y = -25f
            }
            val bob = 1f + sin(t * 1.9f + f.ph) * 0.04f
            c.save()
            c.translate(f.x - 6f, f.y + 9f)
            c.rotate(Math.toDegrees(f.rot.toDouble()).toFloat())
            c.scale(bob, bob)
            fillPaint.color = Color.argb((lerpF(0.22f, 0.42f, themeMix) * 255f).roundToInt(), 18, 36, 30)
            if (f.isLeaf) {
                tmpRect.set(0f, -f.s * 0.24f, f.s, f.s * 0.24f)
                c.drawOval(tmpRect, fillPaint)
            } else {
                traceNotchedPetal(f.s)
                c.drawPath(path, fillPaint)
            }
            c.restore()

            if (f.isLeaf) {
                drawVeinedLeaf(c, f.x, f.y, f.rot, f.s, f.s * 0.32f, bob, true)
            } else {
                c.save()
                c.translate(f.x, f.y)
                c.rotate(Math.toDegrees(f.rot.toDouble()).toFloat())
                c.scale(bob, bob)
                traceNotchedPetal(f.s)
                fillPaint.color = mixRgb(244, 198, 192, 232, 179, 171, themeMix, 0.96f)
                c.drawPath(path, fillPaint)
                c.restore()
            }
        }
    }

    // ----- SCENE 5: CANOPY -----

    private fun initCanopy() {
        canopyBranches.clear()
        wallShadows.clear()
        fireflies.clear()

        for (i in 0 until 14) {
            wallShadows.add(
                WallShadow(
                    x = rand(20f, max(21f, logicalW - 20f)),
                    y = rand(90f, max(91f, logicalH - 60f)),
                    rx = rand(28f, 64f),
                    ry = rand(14f, 30f),
                    rot = rand(-0.7f, 0.7f),
                    ph = rand(0f, (PI * 2.0).toFloat())
                )
            )
        }

        data class BSpec(val x: Float, val y: Float, val len: Float, val ang: Float, val layer: Int)
        val bSpecs = listOf(
            BSpec(-10f, 26f, 155f, 0.28f, 0),
            BSpec(60f, -8f, 135f, 0.62f, 0),
            BSpec(logicalW + 10f, 18f, 165f, PI.toFloat() - 0.32f, 0),
            BSpec(-8f, 6f, 128f, 0.44f, 1),
            BSpec(logicalW + 8f, 42f, 132f, PI.toFloat() - 0.48f, 1)
        )
        bSpecs.forEachIndexed { bi, b ->
            val leaves = ArrayList<CanopyLeaf>(6)
            for (k in 0 until 6) {
                val f = 0.22f + (k / 5f) * 0.76f
                leaves.add(
                    CanopyLeaf(
                        f = f,
                        side = if (k % 2 == 0) 1 else -1,
                        len = rand(24f, 38f),
                        wid = rand(9f, 14f),
                        ph = bi + k * 0.7f
                    )
                )
            }
            canopyBranches.add(CanopyBranch(b.x, b.y, b.len, b.ang, b.layer, bi * 1.3f, leaves))
        }

        for (i in 0 until 26) {
            fireflies.add(
                Firefly(
                    x = rand(10f, max(11f, logicalW - 10f)),
                    y = rand(60f, max(61f, logicalH - 40f)),
                    r = rand(1.6f, 3.2f),
                    ph = rand(0f, (PI * 2.0).toFloat()),
                    sp = rand(0.7f, 1.6f),
                    vx = rand(-12f, 12f),
                    vy = rand(-14f, 6f)
                )
            )
        }
    }

    private fun renderCanopy(c: Canvas, t: Float, dt: Float, reducedMotion: Boolean) {
        val w = logicalW
        val h = logicalH

        fillPaint.shader = LinearGradient(
            0f, 0f, 0f, h,
            mixRgb(239, 231, 214, 12, 17, 15, themeMix),
            mixRgb(227, 215, 192, 18, 25, 22, themeMix),
            Shader.TileMode.CLAMP
        )
        c.drawRect(0f, 0f, w, h, fillPaint)
        fillPaint.shader = null

        if (themeMix < 0.98f) {
            val sAlpha = (1f - themeMix) * 0.12f
            val shPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                style = Paint.Style.FILL
                color = Color.argb((sAlpha * 255f).roundToInt().coerceIn(0, 255), 54, 68, 56)
                maskFilter = BlurMaskFilter(24f, BlurMaskFilter.Blur.NORMAL)
            }
            for (s in wallShadows) {
                val sw = if (reducedMotion) 0f else sin(t * 0.65f + s.ph) * 10f
                c.save()
                c.translate(s.x + sw, s.y + sw * 0.35f)
                c.rotate(Math.toDegrees((s.rot + sw * 0.004f).toDouble()).toFloat())
                tmpRect.set(-s.rx, -s.ry, s.rx, s.ry)
                c.drawOval(tmpRect, shPaint)
                c.restore()
            }
        }

        val useSoft = themeMix <= 0.5f
        setBeamBlend(fillPaint, useSoft)
        val alphaBoost = if (useSoft && Build.VERSION.SDK_INT < 29) 0.55f else 1f
        for (i in 0 until 5) {
            val bx = w * (0.14f + i * 0.20f) + sin(t * 0.35f + i * 1.7f) * 24f
            val bw = 28f + (i % 2) * 24f
            val pulse = 0.55f + 0.45f * sin(t * 0.55f + i * 2.1f)
            c.save()
            c.translate(bx, -10f)
            c.rotate(Math.toDegrees(0.32).toFloat())
            val a = lerpF(0.42f, 0.14f, themeMix) * pulse * alphaBoost
            fillPaint.shader = LinearGradient(
                0f, 0f, 0f, h * 1.15f,
                intArrayOf(
                    mixRgb(255, 248, 214, 160, 222, 198, themeMix, a),
                    mixRgb(255, 236, 184, 116, 178, 152, themeMix, a * 0.38f),
                    Color.TRANSPARENT
                ),
                floatArrayOf(0f, 0.6f, 1f),
                Shader.TileMode.CLAMP
            )
            c.drawRect(-bw * 0.5f, 0f, bw * 0.5f, h * 1.2f, fillPaint)
            c.restore()
        }
        clearBeamBlend(fillPaint)
        fillPaint.shader = null

        val branchCol = mixRgb(58, 84, 66, 28, 48, 40, themeMix)
        for (b in canopyBranches) {
            val sw = if (reducedMotion) 0f else sin(t * 0.8f + b.ph) * 0.04f
            val ang = b.ang + sw
            val ex = b.x + cos(ang) * b.len
            val ey = b.y + sin(ang) * b.len
            val layerAlpha = if (b.layer == 0) lerpF(0.55f, 0.62f, themeMix) else lerpF(0.94f, 0.88f, themeMix)
            val saveCount = c.saveLayerAlpha(0f, 0f, w, h, (layerAlpha * 255f).roundToInt().coerceIn(0, 255))

            strokePaint.color = branchCol
            strokePaint.strokeWidth = if (b.layer == 0) 1.6f else 2.2f
            c.drawLine(b.x, b.y, ex, ey, strokePaint)

            for (lf in b.leaves) {
                val lx = lerpF(b.x, ex, lf.f)
                val ly = lerpF(b.y, ey, lf.f)
                val lAng = ang + lf.side * 0.68f + if (reducedMotion) 0f else sin(t * 1.4f + lf.ph) * 0.06f
                drawVeinedLeaf(c, lx, ly, lAng, lf.len, lf.wid, if (b.layer == 0) 0.95f else 1.08f, b.layer == 1)
            }
            c.restoreToCount(saveCount)
        }

        for (f in fireflies) {
            if (!reducedMotion) {
                f.x += (f.vx + sin(t * 0.9f + f.ph) * 14f) * dt
                f.y += (f.vy + cos(t * 0.7f + f.ph) * 10f) * dt
                if (f.x < -15f) f.x = w + 15f
                if (f.x > w + 15f) f.x = -15f
                if (f.y < 30f) f.y = h - 20f
                if (f.y > h + 15f) f.y = 60f
            }
            val raw = sin(t * f.sp * 1.6f + f.ph)
            val pulse = max(0f, raw).pow(2) * 0.85f + 0.15f
            val rad = f.r * lerpF(0.9f, 2.2f, themeMix)
            val outer = (rad * 3.4f).coerceAtLeast(1f)
            val a = pulse * lerpF(0.55f, 0.92f, themeMix)
            fillPaint.shader = RadialGradient(
                f.x, f.y, outer,
                intArrayOf(
                    Color.argb((a * 255f).roundToInt().coerceIn(0, 255), 255, 254, 240),
                    mixRgb(244, 212, 134, 196, 238, 152, themeMix, a * 0.58f),
                    Color.TRANSPARENT
                ),
                floatArrayOf(0f, 0.35f, 1f),
                Shader.TileMode.CLAMP
            )
            c.drawCircle(f.x, f.y, outer, fillPaint)
        }
        fillPaint.shader = null
    }

    // ----- 2D FALLBACKS FOR RAIN & SNOW (USED AUTOMATICALLY IF GL FAILS) -----

    private fun renderRain2DFallback(c: Canvas, t: Float) {
        val w = logicalW
        val h = logicalH
        fillPaint.shader = LinearGradient(
            0f, 0f, 0f, h,
            mixRgb(140, 160, 176, 14, 19, 28, themeMix),
            mixRgb(207, 216, 222, 26, 29, 32, themeMix),
            Shader.TileMode.CLAMP
        )
        c.drawRect(0f, 0f, w, h, fillPaint)
        for (i in 0 until 10) {
            val bx = ((i * 79 + 30) % w.coerceAtLeast(1f))
            val by = ((i * 113 + 40) % h.coerceAtLeast(1f))
            val br = 36f + (i % 3) * 18f
            fillPaint.shader = RadialGradient(
                bx, by, br,
                mixRgb(242, 218, 172, 236, 162, 86, themeMix, 0.25f),
                Color.TRANSPARENT,
                Shader.TileMode.CLAMP
            )
            c.drawCircle(bx, by, br, fillPaint)
        }
        fillPaint.shader = null
        val xSpan = max(1f, w - 20f)
        val ySpan = h + 20f
        for (i in 0 until 34) {
            val rawX = i * 53f + sin(t + i) * 3f
            val x = ((rawX % xSpan) + xSpan) % xSpan + 10f
            val rawY = i * 71f + t * (28f + (i % 5) * 11f)
            val y = ((rawY % ySpan) + ySpan) % ySpan - 10f
            drawDewdrop(c, x, y, 2.5f + (i % 3) * 1.2f)
        }
    }

    private fun renderSnow2DFallback(c: Canvas, t: Float) {
        val w = logicalW.coerceAtLeast(1f)
        val h = logicalH.coerceAtLeast(1f)
        fillPaint.shader = LinearGradient(
            0f, 0f, 0f, h,
            mixRgb(166, 181, 194, 13, 18, 26, themeMix),
            mixRgb(216, 223, 228, 28, 38, 51, themeMix),
            Shader.TileMode.CLAMP
        )
        c.drawRect(0f, 0f, w, h, fillPaint)
        fillPaint.shader = null
        for (i in 0 until 52) {
            val x = (((i * 47f + sin(t * 0.8f + i) * 18f) % w) + w) % w
            val y = (((i * 63f + t * (20f + (i % 4) * 12f)) % h) + h) % h
            val r = 1.4f + (i % 3) * 1.3f
            if (themeMix < 0.5f) {
                fillPaint.color = Color.argb((0.35f * 255f).roundToInt(), 120, 140, 158)
                c.drawCircle(x, y + 1.2f, r, fillPaint)
            }
            fillPaint.color = Color.argb((0.92f * 255f).roundToInt(), 255, 255, 255)
            c.drawCircle(x, y, r, fillPaint)
        }
    }
}
