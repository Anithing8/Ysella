/* Ysella animated backgrounds: petals, garden, vine, rain, pond, canopy, snow.
   Adapted from the user's preview engine. API: YBG.mount(el) / set(name) / dark(bool,instant) / run(bool). */
(() => {
  'use strict';
  const glCanvas = document.createElement('canvas');
  const c2dCanvas = document.createElement('canvas');
  [glCanvas, c2dCanvas].forEach(c => { c.style.cssText = 'position:absolute;inset:0;width:100%;height:100%;display:block'; });
  const SCENES = ['petals', 'garden', 'vine', 'rain', 'pond', 'canopy', 'snow'];
  const GL_SCENES = new Set(['rain', 'snow']);
  const reducedMotion = !!(window.matchMedia && window.matchMedia('(prefers-reduced-motion: reduce)').matches);
  let FRAME_MS = 1000 / 24;          // 30 fps is plenty for slow ambient motion and halves the battery use
  const DPR_CAP = 1.0;               // sharp enough behind text, much lighter than full density
  const GL_SCALE = 0.55;              // shader scenes are soft, so they render smaller and are scaled up

  let host = null, opt = 'petals', isDark = false, wantRun = false, rafId = 0;
  let themeMix = 0, themeStartMix = 0, themeTargetMix = 0, themeAnimStart = 0;
  const THEME_DUR = 500;
  let glReady = false;
  let W = 398, H = 560, DPR = 1;

  function syncCanvasDisplay() {
    const useGL = GL_SCENES.has(opt) && glReady;
    glCanvas.style.display = useGL ? 'block' : 'none';
    c2dCanvas.style.display = useGL ? 'none' : 'block';
  }

  /* ==========================================================================
     2. MATH & COLOR UTILITIES
     ========================================================================== */
  const rand = (a, b) => a + Math.random() * (b - a);
  const clamp = (v, lo, hi) => Math.max(lo, Math.min(hi, v));
  const lerp = (a, b, t) => a + (b - a) * t;
  const easeInOut = t => (t < 0.5 ? 2 * t * t : 1 - Math.pow(-2 * t + 2, 2) / 2);

  function rgb(cL, cD, t, a = 1) {
    const r = Math.round(lerp(cL[0], cD[0], t));
    const g = Math.round(lerp(cL[1], cD[1], t));
    const b = Math.round(lerp(cL[2], cD[2], t));
    return a >= 1 ? `rgb(${r},${g},${b})` : `rgba(${r},${g},${b},${a.toFixed(3)})`;
  }

  /* ==========================================================================
     3. STRICT WEBGL1 (GLSL ES 1.00) SHADER ENGINE FOR RAIN & SNOW
     ========================================================================== */
  let gl = null;
  let glQuadBuf = null;
  const glPrograms = {};

  const VERT_SRC = `
    attribute vec2 a_pos;
    varying vec2 v_uv;
    void main() {
      v_uv = a_pos * 0.5 + 0.5;
      gl_Position = vec4(a_pos, 0.0, 1.0);
    }
  `;

  const GL_COMMON = `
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
  `;

  // SHADER 1: RAIN ON MISTY GLASS
  const RAIN_FRAG = GL_COMMON + `
    vec3 backdrop(vec2 uv, float blurAmt) {
      // Light mode: cool slate-blue/silver overcast sky (#8ca0b0 -> #cfd8de) + sage foliage
      vec3 topL = vec3(0.549, 0.627, 0.690);
      vec3 botL = vec3(0.812, 0.847, 0.871);
      vec3 gradL = mix(botL, topL, uv.y);

      // Dark mode: deep indigo-charcoal rainy night sky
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

      // Crisp dark Fresnel lower edge + bright white sky specular highlight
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
  `;

  // SHADER 2: QUIET WINTER SNOWFALL (4 DEPTH PLANES + APERTURE BOKEH)
  const SNOW_FRAG = GL_COMMON + `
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

      // Light mode: cool overcast winter sky (#a6b5c2 -> #d8dfe4)
      vec3 topL = vec3(0.651, 0.710, 0.761);
      vec3 botL = vec3(0.847, 0.875, 0.894);
      vec3 skyL = mix(botL, topL, uv.y);

      // Dark mode: twilight-navy winter night (#0d121a -> #1c2633)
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

      // Cool-slate underside shading in Light Mode so pure-white flakes pop
      float underSum = clamp(s1.y * 0.30 + s2.y * 0.36, 0.0, 0.58);
      col = mix(col, vec3(0.52, 0.60, 0.68), underSum * (1.0 - u_dark) * 0.45);

      vec3 snowCol = mix(vec3(1.0, 1.0, 1.0), vec3(0.92, 0.96, 1.0), u_dark);
      float totalSnow = clamp(s0.x * 0.45 + s1.x * 0.78 + s2.x * 0.86 + bokeh, 0.0, 1.0);
      col = mix(col, snowCol, totalSnow * mix(0.96, 0.84, u_dark));

      // Delicate frosted corner vignette
      float corner = smoothstep(0.50, 0.96, length((uv - 0.5) * vec2(1.22, 1.18)));
      float frostTex = fbm(uv * vec2(asp * 24.0, 24.0));
      float frostMask = corner * smoothstep(0.30, 0.76, frostTex) * mix(0.42, 0.22, u_dark);
      col = mix(col, mix(vec3(0.96, 0.98, 1.0), vec3(0.68, 0.80, 0.90), u_dark), frostMask);

      col += filmGrain(uv, u_time);
      gl_FragColor = vec4(clamp(col, 0.0, 1.0), 1.0);
    }
  `;

  function compileShader(type, src) {
    const sh = gl.createShader(type);
    gl.shaderSource(sh, src);
    gl.compileShader(sh);
    if (!gl.getShaderParameter(sh, gl.COMPILE_STATUS)) {
      console.error('WebGL shader compile error:', gl.getShaderInfoLog(sh));
      gl.deleteShader(sh);
      return null;
    }
    return sh;
  }

  function createProgram(fragSrc) {
    const vs = compileShader(gl.VERTEX_SHADER, VERT_SRC);
    const fs = compileShader(gl.FRAGMENT_SHADER, fragSrc);
    if (!vs || !fs) return null;
    const prog = gl.createProgram();
    gl.attachShader(prog, vs);
    gl.attachShader(prog, fs);
    gl.linkProgram(prog);
    if (!gl.getProgramParameter(prog, gl.LINK_STATUS)) {
      console.error('WebGL program link error:', gl.getProgramInfoLog(prog));
      gl.deleteProgram(prog);
      return null;
    }
    return {
      prog,
      a_pos: gl.getAttribLocation(prog, 'a_pos'),
      u_res: gl.getUniformLocation(prog, 'u_res'),
      u_time: gl.getUniformLocation(prog, 'u_time'),
      u_dark: gl.getUniformLocation(prog, 'u_dark')
    };
  }

  function initWebGL() {
    try {
      gl = glCanvas.getContext('webgl', { alpha: false, antialias: false, preserveDrawingBuffer: false })
        || glCanvas.getContext('experimental-webgl');
      if (!gl) { glReady = false; return; }
      glQuadBuf = gl.createBuffer();
      gl.bindBuffer(gl.ARRAY_BUFFER, glQuadBuf);
      gl.bufferData(gl.ARRAY_BUFFER, new Float32Array([-1, -1, 1, -1, -1, 1, -1, 1, 1, -1, 1, 1]), gl.STATIC_DRAW);
      glPrograms.rain = createProgram(RAIN_FRAG);
      glPrograms.snow = createProgram(SNOW_FRAG);
      glReady = !!(glPrograms.rain && glPrograms.snow);
    } catch (err) {
      console.error('WebGL init failed, using 2D fallback:', err);
      glReady = false;
    }
  }

  function renderWebGL(sceneName, t) {
    try {
      const p = glPrograms[sceneName];
      if (!gl || !p) { glReady = false; syncCanvasDisplay(); return; }
      gl.viewport(0, 0, glCanvas.width, glCanvas.height);
      gl.useProgram(p.prog);
      gl.bindBuffer(gl.ARRAY_BUFFER, glQuadBuf);
      gl.enableVertexAttribArray(p.a_pos);
      gl.vertexAttribPointer(p.a_pos, 2, gl.FLOAT, false, 0, 0);
      gl.uniform2f(p.u_res, glCanvas.width, glCanvas.height);
      gl.uniform1f(p.u_time, t);
      gl.uniform1f(p.u_dark, themeMix);
      gl.drawArrays(gl.TRIANGLES, 0, 6);
    } catch (err) {
      console.error('WebGL render error, falling back to 2D:', err);
      glReady = false;
      syncCanvasDisplay();
    }
  }

  /* ==========================================================================
     4. 2D CANVAS CONTEXT, FILM GRAIN & PRE-RENDERED PETAL SPRITES
     ========================================================================== */
  const ctx = c2dCanvas.getContext('2d', { alpha: false });
  let grainPat = null;
  const petalSprites = { sharp: [], blurFar: [], blurNear: [] };

  function build2DAssets() {
    // Subtle cinema/paper grain pattern
    const gc = document.createElement('canvas');
    gc.width = 96; gc.height = 96;
    const gctx = gc.getContext('2d');
    const img = gctx.createImageData(96, 96);
    const d = img.data;
    for (let i = 0; i < d.length; i += 4) {
      const v = Math.random() > 0.5 ? 255 : 0;
      d[i] = d[i + 1] = d[i + 2] = v;
      d[i + 3] = Math.floor(Math.random() * 9);
    }
    gctx.putImageData(img, 0, 0);
    grainPat = ctx.createPattern(gc, 'repeat');

    // Rich rose-blush & dusty-terracotta cupped botanical petal sprites
    const palettes = [
      { base: '#c26a58', mid: '#d98d82', tip: '#fdf6f2' },
      { base: '#b55e50', mid: '#e8b2a8', tip: '#fffaf7' },
      { base: '#a85449', mid: '#d48278', tip: '#f7ece6' }
    ];

    function makeSprite(pal, blurPx, size) {
      const c = document.createElement('canvas');
      c.width = c.height = size;
      const pctx = c.getContext('2d');
      pctx.translate(size / 2, size / 2);
      if (blurPx > 0 && 'filter' in pctx) pctx.filter = `blur(${blurPx}px)`;
      const s = size * 0.30;

      pctx.beginPath();
      pctx.moveTo(0, s * 0.72);
      pctx.bezierCurveTo(-s * 0.62, s * 0.36, -s * 0.78, -s * 0.38, -s * 0.16, -s * 0.68);
      pctx.quadraticCurveTo(s * 0.08, -s * 0.78, s * 0.34, -s * 0.58);
      pctx.bezierCurveTo(s * 0.72, -s * 0.24, s * 0.54, s * 0.42, 0, s * 0.72);
      pctx.closePath();

      const g = pctx.createRadialGradient(-s * 0.12, s * 0.38, s * 0.08, 0, -s * 0.1, s * 1.15);
      g.addColorStop(0, pal.base);
      g.addColorStop(0.55, pal.mid);
      g.addColorStop(1, pal.tip);
      pctx.fillStyle = g;
      pctx.fill();

      if (blurPx === 0) {
        pctx.strokeStyle = 'rgba(255, 252, 248, 0.58)';
        pctx.lineWidth = 0.9;
        pctx.stroke();

        // Central mid-vein & subtle lateral veins
        pctx.strokeStyle = 'rgba(122, 58, 52, 0.22)';
        pctx.lineWidth = 0.75;
        for (let v = -2; v <= 2; v++) {
          pctx.beginPath();
          pctx.moveTo(0, s * 0.62);
          pctx.quadraticCurveTo(v * s * 0.14, 0, v * s * 0.22, -s * 0.48);
          pctx.stroke();
        }
      }
      return c;
    }

    petalSprites.sharp = palettes.map(p => makeSprite(p, 0, 64));
    petalSprites.blurFar = palettes.map(p => makeSprite(p, 3.5, 48));
    petalSprites.blurNear = palettes.map(p => makeSprite(p, 7.5, 96));
  }

  /* ==========================================================================
     SHARED BOTANICAL HELPERS
     ========================================================================== */
  function drawNotchedPetal(s) {
    ctx.beginPath();
    ctx.moveTo(0, s * 0.52);
    ctx.bezierCurveTo(-s * 0.54, s * 0.22, -s * 0.58, -s * 0.34, -s * 0.14, -s * 0.52);
    ctx.lineTo(0, -s * 0.36);
    ctx.lineTo(s * 0.14, -s * 0.52);
    ctx.bezierCurveTo(s * 0.58, -s * 0.34, s * 0.54, s * 0.22, 0, s * 0.52);
    ctx.closePath();
  }

  function drawVeinedLeaf(x, y, angle, len, wid, scale = 1, hi = true) {
    if (scale <= 0.01) return;
    ctx.save();
    ctx.translate(x, y);
    ctx.rotate(angle);
    ctx.scale(scale, scale);

    const g = ctx.createLinearGradient(0, -wid, len, wid);
    g.addColorStop(0, rgb([31, 71, 57], [28, 52, 44], themeMix));
    g.addColorStop(0.55, rgb([58, 110, 91], [76, 128, 106], themeMix));
    g.addColorStop(1, rgb([111, 161, 136], [136, 188, 164], themeMix));

    ctx.beginPath();
    ctx.moveTo(0, 0);
    ctx.bezierCurveTo(len * 0.28, -wid, len * 0.72, -wid * 0.85, len, 0);
    ctx.bezierCurveTo(len * 0.72, wid * 0.85, len * 0.28, wid, 0, 0);
    ctx.closePath();
    ctx.fillStyle = g;
    ctx.fill();

    if (hi) {
      ctx.beginPath();
      ctx.moveTo(len * 0.12, -wid * 0.14);
      ctx.quadraticCurveTo(len * 0.5, -wid * 0.72, len * 0.9, -wid * 0.06);
      ctx.strokeStyle = rgb([162, 206, 178], [158, 208, 184], themeMix, 0.48);
      ctx.lineWidth = 0.85;
      ctx.stroke();
    }

    ctx.beginPath();
    ctx.moveTo(1, 0);
    ctx.quadraticCurveTo(len * 0.5, -wid * 0.06, len * 0.88, 0);
    ctx.strokeStyle = `rgba(255, 252, 240, ${(0.30 - themeMix * 0.08).toFixed(3)})`;
    ctx.lineWidth = 0.7;
    ctx.stroke();

    for (let i = 1; i <= 2; i++) {
      const f = i * 0.3;
      ctx.beginPath();
      ctx.moveTo(len * f, 0);
      ctx.lineTo(len * (f + 0.16), -wid * 0.42);
      ctx.moveTo(len * f, 0);
      ctx.lineTo(len * (f + 0.16), wid * 0.42);
      ctx.strokeStyle = `rgba(255, 252, 240, ${(0.18 - themeMix * 0.06).toFixed(3)})`;
      ctx.lineWidth = 0.5;
      ctx.stroke();
    }
    ctx.restore();
  }

  function drawDewdrop(x, y, r) {
    ctx.save();
    ctx.beginPath();
    ctx.arc(x - r * 0.35, y + r * 0.45, r * 1.05, 0, Math.PI * 2);
    ctx.fillStyle = `rgba(14, 28, 22, ${lerp(0.32, 0.52, themeMix).toFixed(3)})`;
    ctx.fill();

    const dg = ctx.createRadialGradient(x, y + r * 0.35, r * 0.1, x, y, r);
    dg.addColorStop(0, `rgba(255, 254, 246, ${lerp(0.92, 0.68, themeMix).toFixed(3)})`);
    dg.addColorStop(0.55, `rgba(196, 226, 206, ${lerp(0.45, 0.28, themeMix).toFixed(3)})`);
    dg.addColorStop(1, `rgba(22, 48, 38, ${lerp(0.56, 0.72, themeMix).toFixed(3)})`);
    ctx.beginPath();
    ctx.arc(x, y, r, 0, Math.PI * 2);
    ctx.fillStyle = dg;
    ctx.fill();

    ctx.beginPath();
    ctx.arc(x + r * 0.28, y - r * 0.32, r * 0.26, 0, Math.PI * 2);
    ctx.fillStyle = 'rgba(255, 255, 255, 0.96)';
    ctx.fill();
    ctx.restore();
  }

  /* ==========================================================================
     SCENE 1: PETALS (Photographic 3-Plane Botanical Drift)
     ========================================================================== */
  const petals = [];
  function initPetals() {
    petals.length = 0;
    const makeP = (plane) => ({
      plane,
      pal: Math.floor(Math.random() * 3),
      x: rand(-30, W + 40), y: rand(-20, H + 20),
      s: plane === 0 ? rand(14, 22) : plane === 1 ? rand(21, 33) : rand(48, 72),
      vy: plane === 0 ? rand(10, 18) : plane === 1 ? rand(18, 28) : rand(32, 48),
      vx: rand(-10, 4),
      rx: rand(0, 6.28), ry: rand(0, 6.28), rz: rand(0, 6.28),
      vrx: rand(0.6, 1.4) * (Math.random() < 0.5 ? 1 : -1),
      vry: rand(0.5, 1.2) * (Math.random() < 0.5 ? 1 : -1),
      vrz: rand(0.25, 0.7) * (Math.random() < 0.5 ? 1 : -1),
      ph: rand(0, 6.28)
    });
    for (let i = 0; i < 14; i++) petals.push(makeP(0));
    for (let i = 0; i < 14; i++) petals.push(makeP(1));
    for (let i = 0; i < 4; i++) petals.push(makeP(2));
  }

  function renderPetals(t, dt) {
    // Light: warm sunlit plaster/spring sky (#f2e6d4 -> #e4d5be); Dark: moonlit forest-charcoal
    const bg = ctx.createLinearGradient(0, 0, 0, H);
    bg.addColorStop(0, rgb([242, 230, 212], [14, 18, 17], themeMix));
    bg.addColorStop(1, rgb([228, 213, 190], [22, 27, 25], themeMix));
    ctx.fillStyle = bg;
    ctx.fillRect(0, 0, W, H);

    // Upper-right golden-hour / silver-sage atmospheric bloom
    const wash = ctx.createRadialGradient(W * 0.85, H * 0.08, 10, W * 0.7, H * 0.25, H * 0.92);
    wash.addColorStop(0, rgb([255, 245, 218], [136, 178, 162], themeMix, lerp(0.54, 0.16, themeMix)));
    wash.addColorStop(1, 'rgba(255,255,255,0)');
    ctx.fillStyle = wash;
    ctx.fillRect(0, 0, W, H);

    // Gentle diagonal golden-hour sunbeams
    ctx.save();
    ctx.globalCompositeOperation = themeMix > 0.5 ? 'screen' : 'soft-light';
    for (let i = 0; i < 3; i++) {
      const bx = W * (0.26 + i * 0.26) + Math.sin(t * 0.22 + i * 1.9) * 18;
      ctx.save();
      ctx.translate(bx, -25);
      ctx.rotate(0.40);
      const rg = ctx.createLinearGradient(0, 0, 0, H * 1.2);
      const a = lerp(0.34, 0.10, themeMix) * (0.7 + 0.3 * Math.sin(t * 0.4 + i * 2.1));
      rg.addColorStop(0, rgb([255, 246, 218], [176, 224, 204], themeMix, a));
      rg.addColorStop(0.65, rgb([255, 236, 192], [127, 181, 155], themeMix, a * 0.3));
      rg.addColorStop(1, 'rgba(255,255,255,0)');
      ctx.fillStyle = rg;
      ctx.fillRect(-(22 + i * 8), 0, 44 + i * 16, H * 1.25);
      ctx.restore();
    }
    ctx.restore();

    const gust = Math.sin(t * 0.38) * 14 + Math.sin(t * 0.92) * 5 - 5;

    for (const p of petals) {
      if (!reducedMotion) {
        const gf = [0.45, 1.0, 1.5][p.plane];
        const lift = Math.sin(p.ry) * 10 * gf;
        p.x += (p.vx + (gust + lift) * gf) * dt;
        p.y += (p.vy + Math.cos(t * 0.8 + p.ph) * 3.5) * dt;
        p.rx += p.vrx * dt;
        p.ry += p.vry * dt;
        p.rz += p.vrz * dt;
        if (p.y > H + 50) { p.y = -45; p.x = rand(-20, W + 50); }
        if (p.x < -60) p.x = W + 50;
        if (p.x > W + 70) p.x = -50;
      }

      const sx = Math.cos(p.ry), sy = Math.cos(p.rx);
      const safeSX = Math.sign(sx || 1) * Math.max(0.18, Math.abs(sx));
      const safeSY = Math.sign(sy || 1) * Math.max(0.22, Math.abs(sy));
      const spr = p.plane === 0 ? petalSprites.blurFar[p.pal]
        : p.plane === 1 ? petalSprites.sharp[p.pal] : petalSprites.blurNear[p.pal];

      ctx.save();
      ctx.translate(p.x, p.y);
      ctx.rotate(p.rz);
      ctx.scale(safeSX, safeSY);
      const underside = (sx < 0) ? 0.82 : 1.0;
      ctx.globalAlpha = (p.plane === 0 ? lerp(0.64, 0.38, themeMix)
        : p.plane === 1 ? lerp(0.96, 0.82, themeMix) : lerp(0.46, 0.28, themeMix)) * underside;
      ctx.drawImage(spr, -p.s * 0.5, -p.s * 0.5, p.s, p.s);
      ctx.restore();
    }
  }

  /* ==========================================================================
     SCENE 2: GARDEN (Wind-Swept Realistic Meadow)
     ========================================================================== */
  const grass = [], flowers = [], pollen = [];
  function initGarden() {
    grass.length = 0; flowers.length = 0; pollen.length = 0;
    for (let i = 0; i < 92; i++) {
      const layer = i < 34 ? 0 : i < 64 ? 1 : 2;
      grass.push({
        layer,
        x: (i / 91) * (W + 30) - 15 + rand(-4, 4),
        h: layer === 0 ? rand(62, 118) : layer === 1 ? rand(44, 86) : rand(26, 56),
        w: layer === 0 ? rand(2.0, 3.2) : layer === 1 ? rand(2.6, 4.1) : rand(3.2, 5.0),
        lean: rand(-14, 14), ph: rand(0, Math.PI * 2)
      });
    }
    const specs = [
      { rx: 0.12, h: 225, r: 22, n: 8, col: 'pet1', lean: -12 },
      { rx: 0.29, h: 158, r: 17, n: 6, col: 'pet2', lean: 10 },
      { rx: 0.47, h: 124, r: 15, n: 5, col: 'clay', lean: -6 },
      { rx: 0.66, h: 192, r: 20, n: 7, col: 'ivory', lean: 14 },
      { rx: 0.85, h: 245, r: 24, n: 8, col: 'pet2', lean: -16 },
      { rx: 0.55, h: 172, r: 18, n: 6, col: 'pet1', lean: 7 }
    ];
    specs.forEach((s, i) => flowers.push({ ...s, ph: i * 1.2, l1: rand(0.32, 0.44), l2: rand(0.56, 0.68) }));
    for (let i = 0; i < 22; i++) {
      pollen.push({ x: rand(0, W), y: rand(H * 0.45, H), r: rand(1.3, 2.7), vx: rand(6, 16), vy: rand(-16, -6), ph: rand(0, Math.PI * 2) });
    }
  }

  function drawMeadowBloom(x, y, r, count, colKey, rot, breathe) {
    ctx.save();
    ctx.translate(x, y);
    ctx.rotate(rot);
    ctx.scale(breathe, breathe);
    const mainC = colKey === 'clay' ? rgb([194, 96, 56], [224, 138, 95], themeMix)
      : colKey === 'ivory' ? rgb([248, 240, 224], [218, 212, 200], themeMix)
      : colKey === 'pet1' ? rgb([224, 152, 146], [232, 179, 171], themeMix) : rgb([208, 128, 120], [207, 143, 132], themeMix);
    const tipC = rgb([255, 249, 246], [250, 234, 230], themeMix);
    const centerC = rgb([172, 78, 44], [224, 138, 95], themeMix);

    for (let i = 0; i < count; i++) {
      ctx.save();
      ctx.rotate((i / count) * Math.PI * 2);
      const pg = ctx.createLinearGradient(0, 0, 0, -r * 1.12);
      pg.addColorStop(0, centerC);
      pg.addColorStop(0.32, mainC);
      pg.addColorStop(1, tipC);
      ctx.beginPath();
      ctx.moveTo(0, 0);
      ctx.bezierCurveTo(-r * 0.35, -r * 0.35, -r * 0.4, -r * 0.92, 0, -r * 1.1);
      ctx.bezierCurveTo(r * 0.4, -r * 0.92, r * 0.35, -r * 0.35, 0, 0);
      ctx.closePath();
      ctx.fillStyle = pg;
      ctx.fill();
      ctx.restore();
    }
    ctx.beginPath();
    ctx.arc(0, 0, r * 0.22, 0, Math.PI * 2);
    ctx.fillStyle = centerC;
    ctx.fill();
    for (let i = 0; i < 6; i++) {
      const a = (i / 6) * Math.PI * 2;
      ctx.beginPath();
      ctx.arc(Math.cos(a) * r * 0.12, Math.sin(a) * r * 0.12, r * 0.055, 0, Math.PI * 2);
      ctx.fillStyle = rgb([248, 218, 150], [242, 206, 132], themeMix);
      ctx.fill();
    }
    ctx.restore();
  }

  function drawGrassLayer(layer, t) {
    if (layer === 2) {
      const fgGrad = ctx.createLinearGradient(0, H - 60, 0, H);
      fgGrad.addColorStop(0, rgb([92, 124, 82], [58, 94, 78], themeMix, 0.95));
      fgGrad.addColorStop(0.55, rgb([31, 62, 50], [24, 44, 38], themeMix, 0.97));
      fgGrad.addColorStop(1, rgb([22, 46, 38], [16, 30, 26], themeMix, 0.99));
      ctx.fillStyle = fgGrad;
    } else if (layer === 1) {
      ctx.fillStyle = rgb([60, 98, 78], [44, 76, 64], themeMix, 0.85);
    } else {
      ctx.fillStyle = rgb([132, 152, 136], [30, 48, 44], themeMix, 0.56);
    }

    for (const g of grass) {
      if (g.layer !== layer) continue;
      const wave = reducedMotion ? 0 : Math.sin(t * 1.75 - g.x * 0.018 + g.ph * 0.25) * (8 + g.h * 0.085);
      const tipX = g.x + g.lean + wave;
      const tipY = H - g.h;
      const cpX = g.x + (g.lean + wave) * 0.4;
      const cpY = H - g.h * 0.55;
      ctx.beginPath();
      ctx.moveTo(g.x - g.w * 0.5, H + 4);
      ctx.quadraticCurveTo(cpX - g.w * 0.2, cpY, tipX, tipY);
      ctx.quadraticCurveTo(cpX + g.w * 0.25, cpY, g.x + g.w * 0.5, H + 4);
      ctx.closePath();
      ctx.fill();
    }
  }

  function renderGarden(t, dt) {
    // High-contrast golden-hour sky (#eadbc4 -> #d7cbb2) in Light; deep twilight meadow in Dark
    const sky = ctx.createLinearGradient(0, 0, 0, H);
    sky.addColorStop(0, rgb([234, 219, 196], [12, 16, 16], themeMix));
    sky.addColorStop(1, rgb([215, 203, 178], [20, 28, 25], themeMix));
    ctx.fillStyle = sky;
    ctx.fillRect(0, 0, W, H);

    // Misty sage horizon haze
    const haze = ctx.createLinearGradient(0, H * 0.60, 0, H);
    haze.addColorStop(0, 'rgba(255,255,255,0)');
    haze.addColorStop(0.5, rgb([190, 204, 186], [28, 44, 38], themeMix, lerp(0.45, 0.24, themeMix)));
    haze.addColorStop(1, rgb([166, 184, 162], [18, 30, 26], themeMix, lerp(0.58, 0.35, themeMix)));
    ctx.fillStyle = haze;
    ctx.fillRect(0, H * 0.60, W, H * 0.40);

    drawGrassLayer(0, t);

    for (const f of flowers) {
      const bx = f.rx * W, by = H + 6;
      const sway = reducedMotion ? 0 : Math.sin(t * 1.3 - bx * 0.014 + f.ph * 0.3) * (8 + f.h * 0.032);
      const tx = bx + f.lean + sway, ty = by - f.h;
      const cx = bx + (f.lean + sway) * 0.42, cy = by - f.h * 0.52;

      ctx.beginPath();
      ctx.moveTo(bx, by);
      ctx.quadraticCurveTo(cx, cy, tx, ty);
      ctx.strokeStyle = rgb([38, 76, 62], [116, 168, 144], themeMix);
      ctx.lineWidth = 2.4;
      ctx.lineCap = 'round';
      ctx.stroke();

      const q = u => ({
        x: (1 - u) * (1 - u) * bx + 2 * (1 - u) * u * cx + u * u * tx,
        y: (1 - u) * (1 - u) * by + 2 * (1 - u) * u * cy + u * u * ty
      });
      const p1 = q(f.l1), p2 = q(f.l2);
      drawVeinedLeaf(p1.x, p1.y, -0.55 + sway * 0.008, 24, 7, 1, true);
      drawVeinedLeaf(p1.x, p1.y, Math.PI + 0.55 + sway * 0.008, 20, 6, 0.9, false);
      drawVeinedLeaf(p2.x, p2.y, -0.75 + sway * 0.01, 18, 5.5, 1, true);

      const breathe = reducedMotion ? 1 : 0.97 + 0.03 * Math.sin(t * 1.8 + f.ph);
      drawMeadowBloom(tx, ty, f.r, f.n, f.col, sway * 0.012, breathe);
    }

    drawGrassLayer(1, t);
    drawGrassLayer(2, t);

    for (const s of pollen) {
      if (!reducedMotion) {
        s.x += (s.vx + Math.sin(t * 1.1 + s.ph) * 7) * dt;
        s.y += s.vy * dt;
        if (s.y < H * 0.15 || s.x > W + 15) { s.x = rand(-10, W * 0.85); s.y = rand(H * 0.65, H); }
      }
      const pulse = 0.35 + 0.65 * Math.sin(t * 2.5 + s.ph);
      const rad = s.r * lerp(1.1, 1.9, themeMix);
      const g = ctx.createRadialGradient(s.x, s.y, 0, s.x, s.y, rad * 2.8);
      g.addColorStop(0, `rgba(255, 253, 240, ${(pulse * 0.92).toFixed(3)})`);
      g.addColorStop(0.45, rgb([238, 198, 108], [202, 238, 146], themeMix, pulse * 0.54));
      g.addColorStop(1, 'rgba(255,255,255,0)');
      ctx.fillStyle = g;
      ctx.beginPath();
      ctx.arc(s.x, s.y, rad * 2.8, 0, Math.PI * 2);
      ctx.fill();
    }
  }

  /* ==========================================================================
     SCENE 3: VINE (COMPLETELY REDESIGNED — CASCADING ENGLISH IVY ON PLASTER)
     ========================================================================== */
  const ivyVines = [];
  let plasterMottle = [];

  function cubicPt(p0, p1, p2, p3, u) {
    const m = 1 - u;
    return {
      x: m * m * m * p0.x + 3 * m * m * u * p1.x + 3 * m * u * u * p2.x + u * u * u * p3.x,
      y: m * m * m * p0.y + 3 * m * m * u * p1.y + 3 * m * u * u * p2.y + u * u * u * p3.y
    };
  }

  function initVine() {
    ivyVines.length = 0;
    plasterMottle = [];
    for (let i = 0; i < 14; i++) {
      plasterMottle.push({ x: rand(0, W), y: rand(0, H), r: rand(45, 130), dark: i % 2 === 0 });
    }

    const specs = [
      {
        p0: { x: -10, y: 18 },
        p1: { x: 46, y: 82 },
        p2: { x: 24, y: 245 },
        p3: { x: 44, y: H * 0.78 },
        baseW: 3.4, leaves: 15, phase: 0.0, amp: 13
      },
      {
        p0: { x: 22, y: -12 },
        p1: { x: 96, y: 42 },
        p2: { x: 76, y: 156 },
        p3: { x: 108, y: H * 0.44 },
        baseW: 2.6, leaves: 11, phase: 1.4, amp: 16
      },
      {
        p0: { x: 92, y: -14 },
        p1: { x: 162, y: 26 },
        p2: { x: 215, y: 44 },
        p3: { x: W * 0.66, y: 92 },
        baseW: 2.2, leaves: 9, phase: 2.6, amp: 11
      }
    ];

    specs.forEach((sp, vIdx) => {
      const pts = [];
      const steps = 42;
      for (let i = 0; i <= steps; i++) {
        const u = i / steps;
        const pt = cubicPt(sp.p0, sp.p1, sp.p2, sp.p3, u);
        pts.push({ x: pt.x, y: pt.y, u });
      }

      const nodes = [];
      for (let i = 0; i < sp.leaves; i++) {
        const u = 0.07 + (i / (sp.leaves - 1)) * 0.89;
        const idx = Math.min(steps - 1, Math.floor(u * steps));
        const pA = pts[idx], pB = pts[idx + 1];
        const tan = Math.atan2(pB.y - pA.y, pB.x - pA.x);
        const side = (i + vIdx) % 2 === 0 ? 1 : -1;
        const sizeScale = lerp(1.18, 0.48, u);
        nodes.push({
          u, side,
          petioleLen: rand(7, 13) * sizeScale,
          angle: tan + side * rand(0.68, 1.15),
          size: rand(19, 27) * sizeScale,
          tendril: (i === 3 || i === 7 || i === 11) && vIdx < 2,
          dew: (vIdx === 0 && (i === 2 || i === 6 || i === 10)) || (vIdx === 1 && (i === 3 || i === 7)),
          ph: rand(0, Math.PI * 2)
        });
      }

      const branch = vIdx < 2 ? {
        u: vIdx === 0 ? 0.36 : 0.48,
        dx: vIdx === 0 ? 52 : 42,
        dy: vIdx === 0 ? 64 : 48,
        ph: vIdx * 1.7
      } : null;

      ivyVines.push({ ...sp, pts, nodes, branch });
    });
  }

  function traceIvyLeafPath(s) {
    // 3-lobed heart-shaped English ivy silhouette
    ctx.beginPath();
    ctx.moveTo(0, 0);
    ctx.bezierCurveTo(-s * 0.28, -s * 0.42, -s * 0.06, -s * 0.82, s * 0.32, -s * 0.62);
    ctx.bezierCurveTo(s * 0.56, -s * 0.72, s * 0.82, -s * 0.34, s * 1.05, 0);
    ctx.bezierCurveTo(s * 0.82, s * 0.34, s * 0.56, s * 0.72, s * 0.32, s * 0.62);
    ctx.bezierCurveTo(-s * 0.06, s * 0.82, -s * 0.28, s * 0.42, 0, 0);
    ctx.closePath();
  }

  function drawIvyLeaf(x, y, angle, s, u, shadowOnly = false) {
    ctx.save();
    ctx.translate(x, y);
    ctx.rotate(angle);
    traceIvyLeafPath(s);

    if (shadowOnly) {
      ctx.fill();
      ctx.restore();
      return;
    }

    // Rich forest-green gradient (#1f4739 -> #3a6e5b -> #6fa188)
    const g = ctx.createLinearGradient(s * 0.1, -s * 0.55, s * 0.75, s * 0.58);
    g.addColorStop(0, rgb([111, 161, 136], [116, 168, 140], themeMix));
    g.addColorStop(0.5, rgb([58, 110, 91], [62, 108, 88], themeMix));
    g.addColorStop(1, rgb([31, 71, 57], [22, 42, 36], themeMix));
    ctx.fillStyle = g;
    ctx.fill();

    // Subtle waxy specular highlight
    ctx.beginPath();
    ctx.moveTo(s * 0.16, -s * 0.18);
    ctx.quadraticCurveTo(s * 0.46, -s * 0.48, s * 0.82, -s * 0.12);
    ctx.strokeStyle = `rgba(255, 252, 236, ${lerp(0.32, 0.16, themeMix).toFixed(3)})`;
    ctx.lineWidth = Math.max(0.7, s * 0.055);
    ctx.lineCap = 'round';
    ctx.stroke();

    // Pale radiating midrib & lateral veins
    ctx.beginPath();
    ctx.moveTo(s * 0.04, 0);
    ctx.quadraticCurveTo(s * 0.48, -s * 0.05, s * 0.94, 0);
    ctx.strokeStyle = `rgba(232, 242, 224, ${lerp(0.34, 0.22, themeMix).toFixed(3)})`;
    ctx.lineWidth = Math.max(0.55, s * 0.036);
    ctx.stroke();

    const veinPairs = [[0.22, 0.48, 0.36], [0.46, 0.72, 0.28], [0.68, 0.86, 0.16]];
    ctx.strokeStyle = `rgba(232, 242, 224, ${lerp(0.22, 0.14, themeMix).toFixed(3)})`;
    ctx.lineWidth = Math.max(0.4, s * 0.024);
    for (const [f0, f1, spread] of veinPairs) {
      ctx.beginPath();
      ctx.moveTo(s * f0, 0);
      ctx.quadraticCurveTo(s * (f0 + f1) * 0.5, -s * spread * 0.55, s * f1, -s * spread);
      ctx.moveTo(s * f0, 0);
      ctx.quadraticCurveTo(s * (f0 + f1) * 0.5, s * spread * 0.55, s * f1, s * spread);
      ctx.stroke();
    }
    ctx.restore();
  }

  function renderVine(t) {
    // Textured warm sunlit lime-plaster wall (#ede4d3 -> #dfd3be) in Light; moonlit slate-plaster in Dark
    const wall = ctx.createLinearGradient(0, 0, W, H);
    wall.addColorStop(0, rgb([237, 228, 211], [19, 22, 21], themeMix));
    wall.addColorStop(1, rgb([223, 211, 190], [27, 31, 29], themeMix));
    ctx.fillStyle = wall;
    ctx.fillRect(0, 0, W, H);

    for (const m of plasterMottle) {
      const mg = ctx.createRadialGradient(m.x, m.y, 4, m.x, m.y, m.r);
      const col = m.dark ? rgb([196, 184, 162], [8, 10, 10], themeMix, lerp(0.14, 0.22, themeMix))
        : rgb([250, 244, 232], [34, 38, 36], themeMix, lerp(0.22, 0.14, themeMix));
      mg.addColorStop(0, col);
      mg.addColorStop(1, 'rgba(0,0,0,0)');
      ctx.fillStyle = mg;
      ctx.fillRect(m.x - m.r, m.y - m.r, m.r * 2, m.r * 2);
    }

    const sun = ctx.createRadialGradient(W * 0.92, H * 0.04, 10, W * 0.72, H * 0.22, H * 0.95);
    sun.addColorStop(0, rgb([255, 246, 222], [128, 166, 152], themeMix, lerp(0.46, 0.14, themeMix)));
    sun.addColorStop(1, 'rgba(255,255,255,0)');
    ctx.fillStyle = sun;
    ctx.fillRect(0, 0, W, H);

    const swayAt = (v, u) => reducedMotion ? 0 : Math.sin(t * 0.95 - u * 2.4 + v.phase) * (u * u * v.amp);

    // PASS 1: Realistic diagonal 3D wall cast shadows
    ctx.save();
    const shCol = rgb([54, 48, 38], [0, 0, 0], themeMix, lerp(0.16, 0.42, themeMix));
    ctx.strokeStyle = shCol;
    ctx.fillStyle = shCol;
    ctx.shadowColor = shCol;
    ctx.shadowBlur = 9;
    ctx.lineCap = 'round';

    for (const v of ivyVines) {
      ctx.beginPath();
      for (let i = 0; i < v.pts.length; i++) {
        const p = v.pts[i];
        const sw = swayAt(v, p.u);
        const off = 5 + p.u * 13;
        const sx = p.x + sw - off * 0.82;
        const sy = p.y + off;
        if (i === 0) ctx.moveTo(sx, sy); else ctx.lineTo(sx, sy);
      }
      ctx.lineWidth = v.baseW * 1.1;
      ctx.stroke();

      for (const n of v.nodes) {
        const idx = Math.min(v.pts.length - 1, Math.floor(n.u * (v.pts.length - 1)));
        const p = v.pts[idx];
        const sw = swayAt(v, n.u);
        const fl = reducedMotion ? 0 : Math.sin(t * 1.8 + n.ph) * 0.06 * n.u;
        const off = 5 + n.u * 14;
        const lx = p.x + sw + Math.cos(n.angle + fl) * n.petioleLen - off * 0.82;
        const ly = p.y + Math.sin(n.angle + fl) * n.petioleLen + off;
        drawIvyLeaf(lx, ly, n.angle + fl, n.size, n.u, true);
      }
    }
    ctx.restore();

    // PASS 2: Woody stems, branching side-shoots, tendrils, veined leaves & dewdrops
    for (const v of ivyVines) {
      for (let i = 1; i < v.pts.length; i++) {
        const p0 = v.pts[i - 1], p1 = v.pts[i];
        const s0 = swayAt(v, p0.u), s1 = swayAt(v, p1.u);
        ctx.beginPath();
        ctx.moveTo(p0.x + s0, p0.y);
        ctx.lineTo(p1.x + s1, p1.y);
        ctx.strokeStyle = rgb([54, 82, 62], [74, 112, 92], themeMix);
        ctx.lineWidth = lerp(v.baseW, 1.1, p1.u);
        ctx.lineCap = 'round';
        ctx.stroke();
      }

      if (v.branch) {
        const idx = Math.floor(v.branch.u * (v.pts.length - 1));
        const bp = v.pts[idx];
        const sw = swayAt(v, v.branch.u);
        const tipSw = reducedMotion ? 0 : Math.sin(t * 1.15 + v.branch.ph) * 7;
        const bx0 = bp.x + sw, by0 = bp.y;
        const bx1 = bx0 + v.branch.dx + tipSw, by1 = by0 + v.branch.dy;
        ctx.beginPath();
        ctx.moveTo(bx0, by0);
        ctx.quadraticCurveTo(bx0 + v.branch.dx * 0.6, by0 + v.branch.dy * 0.25, bx1, by1);
        ctx.strokeStyle = rgb([66, 98, 72], [86, 128, 104], themeMix);
        ctx.lineWidth = 1.35;
        ctx.stroke();
        drawIvyLeaf(bx1, by1, Math.atan2(v.branch.dy, v.branch.dx), 11, 0.9, false);
      }

      for (const n of v.nodes) {
        const idx = Math.min(v.pts.length - 1, Math.floor(n.u * (v.pts.length - 1)));
        const p = v.pts[idx];
        const sw = swayAt(v, n.u);
        const fl = reducedMotion ? 0 : Math.sin(t * 1.8 + n.ph) * 0.06 * n.u;
        const bx = p.x + sw, by = p.y;
        const ang = n.angle + fl;
        const lx = bx + Math.cos(ang) * n.petioleLen;
        const ly = by + Math.sin(ang) * n.petioleLen;

        ctx.beginPath();
        ctx.moveTo(bx, by);
        ctx.lineTo(lx, ly);
        ctx.strokeStyle = rgb([62, 92, 68], [82, 120, 98], themeMix);
        ctx.lineWidth = 1.1;
        ctx.stroke();

        if (n.tendril) {
          ctx.save();
          ctx.translate(bx, by);
          ctx.rotate(ang + n.side * 0.5 + fl * 1.2);
          ctx.beginPath();
          for (let k = 0; k <= 24; k++) {
            const f = k / 24, th = f * 2.2 * Math.PI * 2 * n.side, rad = 2.0 + f * 7.5;
            const tx = f * 15 + Math.cos(th) * rad * 0.5, ty = Math.sin(th) * rad * 0.5;
            if (k === 0) ctx.moveTo(tx, ty); else ctx.lineTo(tx, ty);
          }
          ctx.strokeStyle = rgb([112, 144, 96], [108, 152, 126], themeMix, 0.85);
          ctx.lineWidth = 1.0;
          ctx.stroke();
          ctx.restore();
        }

        drawIvyLeaf(lx, ly, ang, n.size, n.u, false);

        if (n.dew) {
          const dx = lx + Math.cos(ang) * (n.size * 0.52) - Math.sin(ang) * (n.size * 0.14);
          const dy = ly + Math.sin(ang) * (n.size * 0.52) + Math.cos(ang) * (n.size * 0.14);
          drawDewdrop(dx, dy, 2.7);
        }
      }
    }
  }

  /* ==========================================================================
     SCENE 4: POND (Shallow Celadon-Jade / Moonlit Water, Caustics & Ripples)
     ========================================================================== */
  const ripples = [], floaters = [], pebbles = [];
  let nextRippleT = 0;

  function initPond() {
    ripples.length = 0; floaters.length = 0; pebbles.length = 0;
    for (let i = 0; i < 12; i++) {
      pebbles.push({
        x: ((i * 89 + 34) % (W - 36)) + 18,
        y: ((i * 127 + 52) % (H - 70)) + 35,
        rx: 18 + (i % 3) * 13, ry: 13 + (i % 2) * 9,
        rot: i * 0.65, tone: i % 3
      });
    }
    for (let i = 0; i < 6; i++) {
      floaters.push({
        isLeaf: i === 0,
        x: rand(30, W - 30), y: rand(60, H - 60),
        vx: rand(3, 8), vy: rand(2, 6),
        rot: rand(0, Math.PI * 2), vrot: rand(-0.2, 0.2),
        s: i === 0 ? 22 : rand(10, 15), ph: rand(0, Math.PI * 2)
      });
    }
    ripples.push({ x: W * 0.65, y: H * 0.34, r: 10, maxR: 135, life: 0.75 });
  }

  function spawnRipple(x, y) {
    ripples.push({ x, y, r: 4, maxR: rand(95, 155), life: 1 });
    if (ripples.length > 10) ripples.shift();
  }

  function renderPond(t, dt) {
    // Light: rich mineral celadon-jade (#b8ccc0 -> #8aa698); Dark: deep jade-black (#0c1716 -> #132422)
    const water = ctx.createLinearGradient(0, 0, 0, H);
    water.addColorStop(0, rgb([184, 204, 192], [12, 23, 22], themeMix));
    water.addColorStop(1, rgb([138, 166, 152], [19, 36, 34], themeMix));
    ctx.fillStyle = water;
    ctx.fillRect(0, 0, W, H);

    for (const pb of pebbles) {
      ctx.save();
      ctx.translate(pb.x, pb.y);
      ctx.rotate(pb.rot);
      const pg = ctx.createRadialGradient(-pb.rx * 0.25, -pb.ry * 0.25, 2, 0, 0, pb.rx);
      const hiL = pb.tone === 0 ? [154, 162, 152] : pb.tone === 1 ? [146, 140, 130] : [118, 138, 128];
      const loL = pb.tone === 0 ? [98, 114, 108] : pb.tone === 1 ? [94, 98, 92] : [76, 98, 90];
      pg.addColorStop(0, rgb(hiL, [32, 48, 44], themeMix, lerp(0.56, 0.42, themeMix)));
      pg.addColorStop(1, rgb(loL, [16, 26, 24], themeMix, lerp(0.42, 0.34, themeMix)));
      ctx.fillStyle = pg;
      ctx.beginPath();
      ctx.ellipse(0, 0, pb.rx, pb.ry, 0, 0, Math.PI * 2);
      ctx.fill();
      ctx.restore();
    }

    ctx.save();
    ctx.globalCompositeOperation = 'screen';
    ctx.strokeStyle = rgb([255, 248, 218], [156, 220, 198], themeMix, lerp(0.28, 0.16, themeMix));
    ctx.lineWidth = 2.0;
    for (let row = 0; row < 9; row++) {
      ctx.beginPath();
      const baseY = (row / 8) * H;
      for (let x = 0; x <= W; x += 22) {
        const y = baseY + Math.sin(x * 0.022 + t * 0.9 + row * 1.1) * 18 + Math.cos(x * 0.015 - t * 0.65 + row) * 12;
        if (x === 0) ctx.moveTo(x, y); else ctx.lineTo(x, y);
      }
      ctx.stroke();
    }
    ctx.restore();

    if (!reducedMotion && t > nextRippleT) {
      spawnRipple(rand(40, W - 40), rand(60, H - 80));
      nextRippleT = t + rand(2.2, 4.2);
    }

    for (let i = ripples.length - 1; i >= 0; i--) {
      const rp = ripples[i];
      if (!reducedMotion) {
        rp.life -= dt * 0.36;
        rp.r = lerp(rp.maxR, 4, rp.life);
      }
      if (rp.life <= 0) { ripples.splice(i, 1); continue; }

      for (let ring = 0; ring < 3; ring++) {
        const rr = rp.r - ring * 14;
        if (rr <= 2) continue;
        const a = rp.life * (1 - ring * 0.28);
        ctx.beginPath();
        ctx.arc(rp.x, rp.y, rr + 1.6, 0, Math.PI * 2);
        ctx.strokeStyle = rgb([38, 72, 62], [6, 12, 11], themeMix, a * 0.28);
        ctx.lineWidth = 1.8;
        ctx.stroke();
        ctx.beginPath();
        ctx.arc(rp.x, rp.y, rr, 0, Math.PI * 2);
        ctx.strokeStyle = `rgba(255, 254, 248, ${(a * lerp(0.76, 0.42, themeMix)).toFixed(3)})`;
        ctx.lineWidth = 1.3;
        ctx.stroke();
      }
    }

    for (const f of floaters) {
      if (!reducedMotion) {
        f.x += f.vx * dt;
        f.y += (f.vy + Math.sin(t * 0.8 + f.ph) * 2.5) * dt;
        f.rot += f.vrot * dt;
        if (f.x > W + 30) f.x = -25;
        if (f.y > H + 30) f.y = -25;
      }
      const bob = 1 + Math.sin(t * 1.9 + f.ph) * 0.04;
      ctx.save();
      ctx.translate(f.x - 6, f.y + 9);
      ctx.rotate(f.rot);
      ctx.scale(bob, bob);
      ctx.fillStyle = `rgba(18, 36, 30, ${lerp(0.22, 0.42, themeMix).toFixed(3)})`;
      if (f.isLeaf) {
        ctx.beginPath(); ctx.ellipse(f.s * 0.5, 0, f.s * 0.5, f.s * 0.24, 0, 0, Math.PI * 2); ctx.fill();
      } else {
        drawNotchedPetal(f.s); ctx.fill();
      }
      ctx.restore();

      if (f.isLeaf) {
        drawVeinedLeaf(f.x, f.y, f.rot, f.s, f.s * 0.32, bob, true);
      } else {
        ctx.save();
        ctx.translate(f.x, f.y);
        ctx.rotate(f.rot);
        ctx.scale(bob, bob);
        drawNotchedPetal(f.s);
        ctx.fillStyle = rgb([244, 198, 192], [232, 179, 171], themeMix, 0.96);
        ctx.fill();
        ctx.restore();
      }
    }
  }

  /* ==========================================================================
     SCENE 5: CANOPY (Sunlit Plaster Komorebi & Moonlit Fireflies)
     ========================================================================== */
  const canopyBranches = [], wallShadows = [], fireflies = [];
  function initCanopy() {
    canopyBranches.length = 0; wallShadows.length = 0; fireflies.length = 0;
    for (let i = 0; i < 14; i++) {
      wallShadows.push({
        x: rand(20, W - 20), y: rand(90, H - 60),
        rx: rand(28, 64), ry: rand(14, 30),
        rot: rand(-0.7, 0.7), ph: rand(0, Math.PI * 2)
      });
    }
    const bSpecs = [
      { x: -10, y: 26, len: 155, ang: 0.28, layer: 0 },
      { x: 60, y: -8, len: 135, ang: 0.62, layer: 0 },
      { x: W + 10, y: 18, len: 165, ang: Math.PI - 0.32, layer: 0 },
      { x: -8, y: 6, len: 128, ang: 0.44, layer: 1 },
      { x: W + 8, y: 42, len: 132, ang: Math.PI - 0.48, layer: 1 }
    ];
    bSpecs.forEach((b, bi) => {
      const leaves = [];
      for (let k = 0; k < 6; k++) {
        const f = 0.22 + (k / 5) * 0.76;
        leaves.push({ f, side: k % 2 === 0 ? 1 : -1, len: rand(24, 38), wid: rand(9, 14), ph: bi + k * 0.7 });
      }
      canopyBranches.push({ ...b, ph: bi * 1.3, leaves });
    });
    for (let i = 0; i < 26; i++) {
      fireflies.push({
        x: rand(10, W - 10), y: rand(60, H - 40),
        r: rand(1.6, 3.2), ph: rand(0, Math.PI * 2),
        sp: rand(0.7, 1.6), vx: rand(-12, 12), vy: rand(-14, 6)
      });
    }
  }

  function renderCanopy(t, dt) {
    const bg = ctx.createLinearGradient(0, 0, 0, H);
    bg.addColorStop(0, rgb([239, 231, 214], [12, 17, 15], themeMix));
    bg.addColorStop(1, rgb([227, 215, 192], [18, 25, 22], themeMix));
    ctx.fillStyle = bg;
    ctx.fillRect(0, 0, W, H);

    if (themeMix < 0.98) {
      ctx.save();
      const sAlpha = (1 - themeMix) * 0.12;
      ctx.fillStyle = `rgba(54, 68, 56, ${sAlpha.toFixed(3)})`;
      ctx.shadowColor = `rgba(54, 68, 56, ${(sAlpha * 1.2).toFixed(3)})`;
      ctx.shadowBlur = 24;
      for (const s of wallShadows) {
        const sw = reducedMotion ? 0 : Math.sin(t * 0.65 + s.ph) * 10;
        ctx.save();
        ctx.translate(s.x + sw, s.y + sw * 0.35);
        ctx.rotate(s.rot + sw * 0.004);
        ctx.beginPath();
        ctx.ellipse(0, 0, s.rx, s.ry, 0, 0, Math.PI * 2);
        ctx.fill();
        ctx.restore();
      }
      ctx.restore();
    }

    ctx.save();
    ctx.globalCompositeOperation = themeMix > 0.5 ? 'screen' : 'soft-light';
    for (let i = 0; i < 5; i++) {
      const bx = W * (0.14 + i * 0.20) + Math.sin(t * 0.35 + i * 1.7) * 24;
      const bw = 28 + (i % 2) * 24;
      const pulse = 0.55 + 0.45 * Math.sin(t * 0.55 + i * 2.1);
      ctx.save();
      ctx.translate(bx, -10);
      ctx.rotate(0.32);
      const rg = ctx.createLinearGradient(0, 0, 0, H * 1.15);
      const a = lerp(0.42, 0.14, themeMix) * pulse;
      rg.addColorStop(0, rgb([255, 248, 214], [160, 222, 198], themeMix, a));
      rg.addColorStop(0.6, rgb([255, 236, 184], [116, 178, 152], themeMix, a * 0.38));
      rg.addColorStop(1, 'rgba(255,255,255,0)');
      ctx.fillStyle = rg;
      ctx.fillRect(-bw * 0.5, 0, bw, H * 1.2);
      ctx.restore();
    }
    ctx.restore();

    for (const b of canopyBranches) {
      const sw = reducedMotion ? 0 : Math.sin(t * 0.8 + b.ph) * 0.04;
      const ang = b.ang + sw;
      const ex = b.x + Math.cos(ang) * b.len;
      const ey = b.y + Math.sin(ang) * b.len;

      ctx.save();
      ctx.globalAlpha = b.layer === 0 ? lerp(0.55, 0.62, themeMix) : lerp(0.94, 0.88, themeMix);
      ctx.beginPath();
      ctx.moveTo(b.x, b.y);
      ctx.lineTo(ex, ey);
      ctx.strokeStyle = rgb([58, 84, 66], [28, 48, 40], themeMix);
      ctx.lineWidth = b.layer === 0 ? 1.6 : 2.2;
      ctx.stroke();

      for (const lf of b.leaves) {
        const lx = lerp(b.x, ex, lf.f);
        const ly = lerp(b.y, ey, lf.f);
        const lAng = ang + lf.side * 0.68 + (reducedMotion ? 0 : Math.sin(t * 1.4 + lf.ph) * 0.06);
        drawVeinedLeaf(lx, ly, lAng, lf.len, lf.wid, b.layer === 0 ? 0.95 : 1.08, b.layer === 1);
      }
      ctx.restore();
    }

    for (const f of fireflies) {
      if (!reducedMotion) {
        f.x += (f.vx + Math.sin(t * 0.9 + f.ph) * 14) * dt;
        f.y += (f.vy + Math.cos(t * 0.7 + f.ph) * 10) * dt;
        if (f.x < -15) f.x = W + 15; if (f.x > W + 15) f.x = -15;
        if (f.y < 30) f.y = H - 20; if (f.y > H + 15) f.y = 60;
      }
      const raw = Math.sin(t * f.sp * 1.6 + f.ph);
      const pulse = Math.pow(Math.max(0, raw), 2) * 0.85 + 0.15;
      const rad = f.r * lerp(0.9, 2.2, themeMix);
      const g = ctx.createRadialGradient(f.x, f.y, 0, f.x, f.y, rad * 3.4);
      const a = pulse * lerp(0.55, 0.92, themeMix);
      g.addColorStop(0, `rgba(255, 254, 240, ${a.toFixed(3)})`);
      g.addColorStop(0.35, rgb([244, 212, 134], [196, 238, 152], themeMix, a * 0.58));
      g.addColorStop(1, 'rgba(255,255,255,0)');
      ctx.fillStyle = g;
      ctx.beginPath();
      ctx.arc(f.x, f.y, rad * 3.4, 0, Math.PI * 2);
      ctx.fill();
    }
  }

  /* ==========================================================================
     RICH 2D FALLBACKS FOR RAIN & SNOW (AUTOMATIC IF WEBGL1 IS UNAVAILABLE)
     ========================================================================== */
  function renderRain2DFallback(t) {
    const bg = ctx.createLinearGradient(0, 0, 0, H);
    bg.addColorStop(0, rgb([140, 160, 176], [14, 19, 28], themeMix));
    bg.addColorStop(1, rgb([207, 216, 222], [26, 29, 32], themeMix));
    ctx.fillStyle = bg;
    ctx.fillRect(0, 0, W, H);
    for (let i = 0; i < 10; i++) {
      const bx = ((i * 79 + 30) % W);
      const by = ((i * 113 + 40) % H);
      const br = 36 + (i % 3) * 18;
      const g = ctx.createRadialGradient(bx, by, 4, bx, by, br);
      g.addColorStop(0, rgb([242, 218, 172], [236, 162, 86], themeMix, 0.25));
      g.addColorStop(1, 'rgba(255,255,255,0)');
      ctx.fillStyle = g;
      ctx.beginPath();
      ctx.arc(bx, by, br, 0, Math.PI * 2);
      ctx.fill();
    }
    for (let i = 0; i < 34; i++) {
      const x = ((i * 53 + Math.sin(t + i) * 3) % (W - 20)) + 10;
      const y = ((i * 71 + t * (28 + (i % 5) * 11)) % (H + 20)) - 10;
      drawDewdrop(x, y, 2.5 + (i % 3) * 1.2);
    }
  }

  function renderSnow2DFallback(t) {
    const bg = ctx.createLinearGradient(0, 0, 0, H);
    bg.addColorStop(0, rgb([166, 181, 194], [13, 18, 26], themeMix));
    bg.addColorStop(1, rgb([216, 223, 228], [28, 38, 51], themeMix));
    ctx.fillStyle = bg;
    ctx.fillRect(0, 0, W, H);
    for (let i = 0; i < 52; i++) {
      const x = ((i * 47 + Math.sin(t * 0.8 + i) * 18) % W + W) % W;
      const y = ((i * 63 + t * (20 + (i % 4) * 12)) % H);
      const r = 1.4 + (i % 3) * 1.3;
      if (themeMix < 0.5) {
        ctx.fillStyle = 'rgba(120, 140, 158, 0.35)';
        ctx.beginPath();
        ctx.arc(x, y + 1.2, r, 0, Math.PI * 2);
        ctx.fill();
      }
      ctx.fillStyle = 'rgba(255, 255, 255, 0.92)';
      ctx.beginPath();
      ctx.arc(x, y, r, 0, Math.PI * 2);
      ctx.fill();
    }
  }


  /* ==========================================================================
     5. LOOP, RESIZE AND PUBLIC API
     ========================================================================== */
  let lastNow = 0, elapsed = 0, lastDraw = 0;

  function renderFrame(now) {
    if (!lastNow) lastNow = now;
    const dt = Math.min((now - lastNow) / 1000, 0.05);
    lastNow = now;
    elapsed += dt;

    if (themeMix !== themeTargetMix) {
      const p = clamp((now - themeAnimStart) / THEME_DUR, 0, 1);
      themeMix = lerp(themeStartMix, themeTargetMix, easeInOut(p));
    }

    if (GL_SCENES.has(opt) && glReady) {
      renderWebGL(opt, elapsed);
    } else {
      if (opt === 'petals') renderPetals(elapsed, dt);
      else if (opt === 'garden') renderGarden(elapsed, dt);
      else if (opt === 'vine') renderVine(elapsed);
      else if (opt === 'pond') renderPond(elapsed, dt);
      else if (opt === 'canopy') renderCanopy(elapsed, dt);
      else if (opt === 'rain') renderRain2DFallback(elapsed);
      else if (opt === 'snow') renderSnow2DFallback(elapsed);

      if (grainPat && false) {   // grain cost a full-screen pass every frame and was barely visible
        ctx.save();
        ctx.globalAlpha = 0.42;
        ctx.fillStyle = grainPat;
        ctx.fillRect(0, 0, W, H);
        ctx.restore();
      }
    }
  }

  function tick(now) {
    rafId = 0;
    if (!wantRun || document.hidden) return;
    if (now - lastDraw >= FRAME_MS - 2) { lastDraw = now; renderFrame(now); }
    if (!reducedMotion) rafId = requestAnimationFrame(tick);
  }

  function kick() {
    if (!host || !wantRun || document.hidden || rafId) return;
    lastNow = 0;
    rafId = requestAnimationFrame(tick);
  }

  function resize() {
    if (!host) return;
    const rect = host.getBoundingClientRect();
    if (rect.width < 10 || rect.height < 10) return;   // hidden: keep the last size
    if (Math.abs(rect.width - lastW) < 2 && Math.abs(rect.height - lastH) < 2) return;   // same size, nothing to redo
    lastW = rect.width; lastH = rect.height;
    W = rect.width; H = rect.height;
    DPR = Math.min(window.devicePixelRatio || 1, DPR_CAP);

    c2dCanvas.width = Math.round(W * DPR);
    c2dCanvas.height = Math.round(H * DPR);
    ctx.setTransform(DPR, 0, 0, DPR, 0, 0);

    glCanvas.width = Math.round(W * DPR * GL_SCALE);
    glCanvas.height = Math.round(H * DPR * GL_SCALE);

    prepared = {}; prepare(opt);
    if (reducedMotion && wantRun) renderFrame(performance.now());
  }

  initWebGL();
  build2DAssets();
  syncCanvasDisplay();
  let ro = null, rzT = 0, lastW = 0, lastH = 0;
  let prepared = {};
  // building every scene up front made the app slow to open, so each is built the first time it is shown
  function prepare(name) {
    if (prepared[name] || !lastW) return;
    prepared[name] = true;
    const f = { petals: initPetals, garden: initGarden, vine: initVine, pond: initPond, canopy: initCanopy }[name];
    if (f) f();
  }
  document.addEventListener('visibilitychange', () => { if (!document.hidden) kick(); });
  window.addEventListener('resize', resize);

  window.YBG = {
    scenes: SCENES,
    mount(el) {
      host = el;
      host.append(c2dCanvas, glCanvas);
      if (ro) ro.disconnect();
      if (typeof ResizeObserver !== 'undefined') { ro = new ResizeObserver(() => { clearTimeout(rzT); rzT = setTimeout(resize, 160); }); ro.observe(host); }
      resize(); syncCanvasDisplay(); kick();
    },
    set(name) {
      if (SCENES.indexOf(name) < 0) return;
      opt = name; prepare(name); syncCanvasDisplay();
      if (reducedMotion && wantRun) renderFrame(performance.now());
      kick();
    },
    dark(on, instant) {
      isDark = !!on;
      themeStartMix = themeMix;
      themeTargetMix = isDark ? 1 : 0;
      themeAnimStart = performance.now();
      if (instant || reducedMotion) { themeMix = themeTargetMix; if (reducedMotion && wantRun) renderFrame(performance.now()); }
    },
    slow(on) { FRAME_MS = on ? 1000 / 12 : 1000 / 24; },   // Battery saver: half speed instead of stopping
    run(on) { wantRun = !!on; if (wantRun) kick(); }
  };
})();
