package com.androedit.model

/**
 * Writes the shader for a project. Only the effects that are used go in, which keeps it small enough for older phones.
 * In the snippets, `@` stands for the picture being drawn: A is the clip playing, B is a still of its neighbour in a transition.
 */
object StageGlsl {
    const val MASK = """
float shown(vec2 uv, vec4 a, vec4 b, float aspect) {
  // The same shapes as Mask.at(), with y pointing down.
  if (b.z < 0.5) return 1.0;
  float shortSide = min(1.0, aspect);
  vec2 d = vec2((uv.x - a.x) * aspect, uv.y - a.y) / shortSide;
  float c = cos(b.x);
  float s = sin(b.x);
  vec2 q = vec2((c * d.x + s * d.y) / a.w, -s * d.x + c * d.y) / (a.z * 0.5);
  float r;
  if (b.z < 1.5) r = max(abs(q.x), abs(q.y));
  else if (b.z < 2.5) r = length(q);
  else if (b.z < 3.5) r = 1.0 + q.y;
  else if (b.z < 4.5) r = abs(q.y);
  else if (b.z < 5.5) { vec2 h = vec2(abs(q.x) * 1.15, -q.y * 1.15 + 0.15); r = length(vec2(h.x, h.y - 0.62 * sqrt(h.x))); }
  else if (b.z < 6.5) {
    float part = 1.2566371;
    float g = atan(q.x, -q.y);
    float t = abs(g - part * floor(g / part + 0.5));
    r = length(q) * (0.46 * sin(part * 0.5 - t) + sin(t)) / 0.27038237;
  }
  else if (b.z < 7.5) r = abs(q.x) + abs(q.y);
  else r = max(abs(q.x), abs(q.x) * 0.5 + abs(q.y) * 0.8660254);
  float soft = max(0.004, b.y) * 1.5;
  float k = smoothstep(0.0, 1.0, (1.0 + soft - r) / (2.0 * soft));
  return b.w > 0.5 ? 1.0 - k : k;
}
"""

    private const val HELPERS = """
float hash(vec2 p) {
  p = fract(p * vec2(123.34, 456.21));
  p += dot(p, p + 45.32);
  return fract(p.x * p.y);
}
float noise(vec2 p) {
  vec2 i = floor(p);
  vec2 f = p - i;
  f = f * f * (3.0 - 2.0 * f);
  return mix(mix(hash(i), hash(i + vec2(1.0, 0.0)), f.x), mix(hash(i + vec2(0.0, 1.0)), hash(i + vec2(1.0, 1.0)), f.x), f.y);
}
bool is(float v, float k) { return abs(v - k) < 0.5; }
float luma(vec3 c) { return dot(c, vec3(0.2126, 0.7152, 0.0722)); }
"""

    private const val PICTURE = """
vec3 tex@(vec2 p) {
  // Zoom, pan and turn from the clip's keyframes.
  float shape = uSize.x / uSize.y;
  vec2 q = (p - uPose@.xy) * vec2(shape, 1.0);
  float s = sin(uPose@.w);
  float c = cos(uPose@.w);
  q = vec2(c * q.x - s * q.y, s * q.x + c * q.y) / uPose@.z / vec2(shape, 1.0) + 0.5;
  vec2 inside = step(vec2(-0.0005), q) * step(q, vec2(1.0005));
  return mix(uBack, texture2D(uTex@, clamp(q, 0.0, 1.0)).rgb, inside.x * inside.y%MASK%);
}
vec3 held@(vec2 p) { return tex@(clamp(p, 0.0, 1.0)); }
vec3 blur@(vec2 p, float radius) {
  vec2 r = vec2(radius, radius * uSize.x / uSize.y);
  vec3 s = vec3(0.0);
  float t = 0.0;
  for (int j = -3; j <= 3; j++) {
    for (int i = -3; i <= 3; i++) {
      vec2 o = vec2(float(i), float(j)) / 3.0;
      float w = exp(-dot(o, o) * 1.6);
      s += w * held@(p + o * r);
      t += w;
    }
  }
  return s / t;
}
"""

    private val FX = mapOf(
        VideoFx.VIGNETTE to """
    vec2 d = (p - 0.5) * vec2(min(aspect, 1.0), min(1.0 / aspect, 1.0));
    return held@(p) * (1.0 - amt * smoothstep(0.22, 0.78, length(d) * 1.25));""",
        VideoFx.GRAIN to """
    vec3 c = held@(p);
    float g = hash(floor(p * uSize * 0.5) + floor(uTime * 24.0) * 7.13) - 0.5;
    return c + g * 0.34 * amt * (1.0 - 0.6 * luma(c));""",
        VideoFx.GLITCH to """
    float beat = step(0.62, hash(vec2(floor(uTime * 7.0), 3.1)));
    float band = floor(p.y * 26.0);
    float jump = (hash(vec2(band, floor(uTime * 14.0))) - 0.5) * step(0.72, hash(vec2(band * 1.7, floor(uTime * 11.0))));
    vec2 q = p + vec2(jump * 0.22 * amt * beat, 0.0);
    float s = 0.012 * amt * beat;
    return vec3(held@(q + vec2(s, 0.0)).r, held@(q).g, held@(q - vec2(s, 0.0)).b);""",
        VideoFx.VHS to """
    vec2 q = p;
    q.x += (hash(vec2(floor(p.y * uSize.y * 0.5), floor(uTime * 20.0))) - 0.5) * 0.004 * amt;
    q.x += sin(p.y * 9.0 + uTime * 2.0) * 0.002 * amt;
    vec3 c = vec3(held@(q + vec2(0.005 * amt, 0.0)).r, held@(q).g, held@(q - vec2(0.006 * amt, 0.0)).b);
    c *= 1.0 - 0.16 * amt * step(0.5, fract(p.y * uSize.y / 4.0));
    return mix(c, vec3(luma(c)) * vec3(1.04, 1.0, 0.94) + 0.03, 0.35 * amt);""",
        VideoFx.SPLIT to """
    vec2 s = vec2(0.012 * amt, 0.004 * amt);
    return vec3(held@(p + s).r, held@(p).g, held@(p - s).b);""",
        VideoFx.SHAKE to """
    vec2 o = vec2(sin(uTime * 41.0) + sin(uTime * 27.0), cos(uTime * 37.0) + sin(uTime * 19.0));
    return held@((p - 0.5) * (1.0 - 0.05 * amt) + 0.5 + o * 0.011 * amt);""",
        VideoFx.PULSE to """
    float b = pow(0.5 + 0.5 * cos(uTime * 6.2832 * 1.6), 6.0);
    return held@((p - 0.5) * (1.0 - 0.13 * amt * b) + 0.5) * (1.0 + 0.12 * amt * b);""",
        VideoFx.MIRROR to """
    return held@(vec2(p.x < 0.5 ? p.x : 1.0 - p.x, p.y));""",
        VideoFx.KALEIDO to """
    vec2 q = (p - 0.5) * vec2(aspect, 1.0);
    float r = length(q);
    float a = atan(q.y, q.x) + uTime * 0.15;
    float seg = 6.2832 / (4.0 + floor(amt * 6.0) * 2.0);
    a = abs(mod(a, seg) - seg * 0.5);
    return held@(1.0 - abs(mod(vec2(cos(a), sin(a)) * r / vec2(aspect, 1.0) + 0.5, 2.0) - 1.0));""",
        VideoFx.PIXEL to """
    vec2 cell = vec2(mix(0.004, 0.05, amt)) * vec2(1.0, aspect);
    return held@((floor(p / cell) + 0.5) * cell);""",
        VideoFx.SOFT to """
    vec3 c = held@(p);
    vec3 b = blur@(p, 0.02);
    return mix(c, 1.0 - (1.0 - c) * (1.0 - b * 0.7), amt);""",
        VideoFx.SHARPEN to """
    vec2 e = 1.0 / uSize;
    vec3 c = held@(p);
    vec3 n = held@(p + vec2(e.x, 0.0)) + held@(p - vec2(e.x, 0.0)) + held@(p + vec2(0.0, e.y)) + held@(p - vec2(0.0, e.y));
    return c + (c * 4.0 - n) * 0.7 * amt;""",
        VideoFx.SKETCH to """
    vec2 e = 1.4 / uSize;
    float gx = luma(held@(p + vec2(e.x, 0.0))) - luma(held@(p - vec2(e.x, 0.0)));
    float gy = luma(held@(p + vec2(0.0, e.y))) - luma(held@(p - vec2(0.0, e.y)));
    vec3 ink = vec3(1.0 - smoothstep(0.03, 0.30, length(vec2(gx, gy)) * 1.6));
    return mix(held@(p), ink * vec3(0.98, 0.96, 0.92), amt);""",
        VideoFx.INVERT to """
    vec3 c = held@(p);
    return mix(c, 1.0 - c, amt);""",
        VideoFx.LETTERBOX to """
    return held@(p) * step(0.16 * amt, min(p.y, 1.0 - p.y));""",
        VideoFx.RUSH to """
    vec3 s = vec3(0.0);
    float o = hash(p * 91.7) / 14.0;
    for (int i = 0; i < 14; i++) s += held@((p - 0.5) * (1.0 - 0.3 * amt * (float(i) / 14.0 + o)) + 0.5);
    return s / 14.0;""",
        VideoFx.WAVES to """
    return held@((p - 0.5) * (1.0 - 0.04 * amt) + 0.5 + vec2(sin(p.y * 20.0 + uTime * 3.2) * 0.016, cos(p.x * 16.0 + uTime * 2.6) * 0.012) * amt);""",
        VideoFx.LEAK to """
    vec3 c = held@(p);
    float a = uTime * 0.45;
    vec2 u = (p - vec2(0.5 + 0.62 * sin(a), 0.95 + 0.2 * cos(a * 1.3))) * vec2(aspect, 1.0);
    vec2 v = (p - vec2(0.5 + 0.7 * cos(a * 0.8 + 1.0), 0.05 + 0.2 * sin(a))) * vec2(aspect, 1.0);
    vec3 g = vec3(1.0, 0.45, 0.12) * exp(-dot(u, u) * 5.0) + vec3(0.95, 0.15, 0.42) * exp(-dot(v, v) * 6.0) * 0.8;
    return 1.0 - (1.0 - c) * (1.0 - g * amt * 1.1);""",
        VideoFx.CRT to """
    vec2 d = p - 0.5;
    vec2 q = 0.5 + d * (1.0 + dot(d, d) * 0.32 * amt);
    float inside = step(0.0, q.x) * step(q.x, 1.0) * step(0.0, q.y) * step(q.y, 1.0);
    vec3 c = vec3(held@(q + vec2(0.0022 * amt, 0.0)).r, held@(q).g, held@(q - vec2(0.0022 * amt, 0.0)).b);
    float line = 0.5 + 0.5 * cos(q.y * min(uSize.y, 540.0) * 1.5708 * 1.6);
    c *= 1.0 - 0.32 * amt * line;
    c *= 1.0 + 0.10 * amt * sin(q.y * 7.0 - uTime * 4.0);
    c = c * (1.0 + 0.28 * amt) * (1.0 - amt * smoothstep(0.35, 0.8, length(d)));
    return c * inside;""",
        VideoFx.POSTER to """
    vec3 c = held@(p);
    float n = floor(mix(9.0, 3.0, amt) + 0.5);
    float y = luma(c);
    vec3 v = y + (c - y) * (1.0 + 0.7 * amt);
    return mix(c, floor(clamp(v, 0.0, 1.0) * n + 0.5) / n, min(1.0, amt * 3.0));""",
        VideoFx.HALFTONE to """
    float cells = mix(150.0, 60.0, amt);
    vec2 g = mat2(0.7071, -0.7071, 0.7071, 0.7071) * (p * vec2(aspect, 1.0)) * cells;
    vec2 f = fract(g) - 0.5;
    vec2 m = mat2(0.7071, 0.7071, -0.7071, 0.7071) * (floor(g) + 0.5) / cells / vec2(aspect, 1.0);
    vec3 c = held@(m);
    float dot_ = smoothstep(0.06, -0.06, length(f) - 0.72 * sqrt(1.0 - luma(c)));
    vec3 ink = clamp(c * 0.95 - 0.12, 0.0, 1.0);
    return mix(held@(p), mix(vec3(0.99, 0.96, 0.89), ink, dot_), min(1.0, 0.35 + amt));""",
        VideoFx.NEON to """
    vec2 e = 1.6 / uSize;
    vec3 gx = held@(p + vec2(e.x, 0.0)) - held@(p - vec2(e.x, 0.0));
    vec3 gy = held@(p + vec2(0.0, e.y)) - held@(p - vec2(0.0, e.y));
    float k = smoothstep(0.06, 0.45, length(vec2(luma(abs(gx)), luma(abs(gy)))) * 2.4);
    vec3 hue = 0.5 + 0.5 * cos(6.2832 * (p.x * 0.6 + p.y * 0.4 + uTime * 0.08) + vec3(0.0, 2.1, 4.2));
    vec3 c = held@(p);
    return mix(c, c * 0.12 + hue * k * 1.7, amt);""",
        VideoFx.FISHEYE to """
    vec2 d = (p - 0.5) * vec2(aspect, 1.0) / min(aspect, 1.0);
    float r = length(d) * 2.0;
    float k = mix(1.0, 0.45 + 0.55 * r * r * 0.7, amt);
    return held@(0.5 + (p - 0.5) * k);""",
        VideoFx.STROBE to """
    // Never faster than three flashes a second, which is the limit for people sensitive to light.
    float b = pow(max(0.0, 1.0 - fract(uTime * 2.4) * 2.6), 2.0);
    return mix(held@(p) * (1.0 - 0.35 * amt), vec3(1.0), b * amt * 0.85);""",
        VideoFx.SNOW to """
    vec3 c = held@(p);
    float s = 0.0;
    for (int i = 0; i < 5; i++) {
      float k = float(i);
      float scale = 7.0 + k * 5.0;
      vec2 q = p * vec2(aspect, 1.0) * scale + vec2(sin(uTime * 0.6 + k * 2.0) * 0.7 + k * 3.7, uTime * (2.1 - k * 0.22));
      vec2 id = floor(q);
      vec2 f = fract(q) - 0.5;
      vec2 o = vec2(hash(id + k), hash(id + k + 7.7)) - 0.5;
      float size = 0.05 + 0.09 * hash(id + 3.3);
      s += smoothstep(size, size * 0.2, length(f - o * 0.6)) * step(1.0 - 0.75 * amt, hash(id + 9.1)) * (1.0 - k * 0.13);
    }
    return 1.0 - (1.0 - c) * (1.0 - min(1.0, s) * 0.92);""",
        VideoFx.TILT to """
    float k = smoothstep(0.10, 0.46, abs(p.y - 0.5));
    vec3 c = blur@(p, 0.002 + 0.026 * amt * k);
    float y = luma(c);
    return (y + (c - y) * (1.0 + 0.45 * amt) - 0.5) * (1.0 + 0.08 * amt) + 0.5;""",
        VideoFx.OLD_FILM to """
    float f = floor(uTime * 16.0);
    vec2 q = p + vec2(hash(vec2(f, 1.0)) - 0.5, hash(vec2(f, 2.0)) - 0.5) * 0.006 * amt;
    vec3 c = held@(q);
    float y = luma(c);
    vec3 v = y * vec3(1.08, 0.94, 0.74) + vec3(0.05, 0.03, 0.0);
    v *= 0.92 + 0.12 * hash(vec2(f, 5.0));
    v += (hash(floor(p * uSize * 0.5) + f * 3.7) - 0.5) * 0.24;
    float x = hash(vec2(f * 0.37, 8.0));
    v += 0.35 * smoothstep(0.0016, 0.0, abs(p.x - x)) * step(0.45, hash(vec2(f, 9.0))) * noise(vec2(p.y * 9.0, f));
    vec2 b = vec2(hash(vec2(f, 11.0)), hash(vec2(f, 12.0)));
    v *= 1.0 - 0.8 * smoothstep(0.012, 0.006, length((p - b) * vec2(aspect, 1.0) + 0.006 * noise(p * 60.0))) * step(0.5, hash(vec2(f, 13.0)));
    v *= 1.0 - 0.7 * smoothstep(0.35, 0.85, length(p - 0.5) * 1.15);
    return mix(c, v, min(1.0, amt * 1.4));""",
        VideoFx.QUAD to """
    vec2 q = p * 2.0;
    return held@(1.0 - abs(q - 1.0));""",
        VideoFx.DREAM to """
    vec3 c = held@(p);
    vec3 b = blur@(p, 0.045);
    vec3 v = 1.0 - (1.0 - c * 0.86) * (1.0 - b * 0.62);
    v = mix(vec3(luma(v)), v, 0.85) * vec3(1.05, 0.98, 1.04) + vec3(0.03, 0.01, 0.045);
    float e = smoothstep(0.3, 0.8, length(p - 0.5));
    return mix(c, mix(v, b * vec3(1.05, 0.95, 1.1) + 0.05, e * 0.7), amt);""",
        VideoFx.HEAT to """
    float n = noise(vec2(p.x * 14.0, p.y * 9.0 - uTime * 2.4)) + 0.5 * noise(vec2(p.x * 31.0, p.y * 20.0 - uTime * 4.1));
    float m = noise(vec2(p.x * 13.0 + 7.0, p.y * 10.0 - uTime * 2.1));
    return held@(p + (vec2(n - 0.75, m - 0.5)) * 0.028 * amt * (1.0 - 0.55 * p.y));""",
        VideoFx.THERMAL to """
    vec3 c = held@(p);
    float y = clamp(luma(c) * 1.05, 0.0, 1.0) * 4.0;
    vec3 v = mix(vec3(0.03, 0.02, 0.18), vec3(0.42, 0.04, 0.55), clamp(y, 0.0, 1.0));
    v = mix(v, vec3(0.92, 0.22, 0.28), clamp(y - 1.0, 0.0, 1.0));
    v = mix(v, vec3(0.99, 0.72, 0.16), clamp(y - 2.0, 0.0, 1.0));
    v = mix(v, vec3(1.0, 0.99, 0.86), clamp(y - 3.0, 0.0, 1.0));
    return mix(c, v, amt);""",
    )

    private val BLENDS = mapOf(
        Transition.DISSOLVE to "return mix(from(p), to(p), q);",
        Transition.WIPE to "return mix(from(p), to(p), smoothstep(-0.03, 0.03, q * 1.06 - 0.03 - p.x));",
        Transition.WIPE_UP to "return mix(from(p), to(p), smoothstep(-0.03, 0.03, q * 1.06 - 0.03 - p.y));",
        Transition.PUSH to "float x = p.x + q; if (x < 1.0) return from(vec2(x, p.y)); return to(vec2(x - 1.0, p.y));",
        Transition.PUSH_UP to "float y = p.y - q; if (y > 0.0) return from(vec2(p.x, y)); return to(vec2(p.x, y + 1.0));",
        Transition.IRIS to "float r = length((p - 0.5) * vec2(aspect, 1.0)) / length(vec2(aspect, 1.0) * 0.5); return mix(from(p), to(p), smoothstep(-0.012, 0.012, q * 1.03 - 0.012 - r));",
        Transition.CLOCK to "vec2 d = (p - 0.5) * vec2(aspect, 1.0); float a = fract(atan(d.x, d.y) / 6.2831853 + 1.0); return mix(from(p), to(p), smoothstep(-0.006, 0.006, q * 1.014 - 0.007 - a));",
        Transition.BLINDS to "float x = fract(p.x * 7.0); return mix(from(p), to(p), smoothstep(-0.02, 0.02, q * 1.4 - 0.02 - x - 0.35 * p.x));",
        Transition.MOSAIC to "float s = sin(q * 3.14159); vec2 cell = vec2(max(0.0015, 0.075 * s)) * vec2(1.0, aspect); vec2 m = (floor((p - 0.5) / cell) + 0.5) * cell + 0.5; float k = smoothstep(0.38, 0.62, q); return mix(from(m), to(m), k);",
        Transition.MELT to "float x = floor(p.x * 56.0); float d = max(0.0, q * 1.7 - (0.45 * hash(vec2(x, 2.0)) + 0.25 * noise(vec2(x * 0.13, 5.0)))); if (p.y + d < 1.0) return from(vec2(p.x, p.y + d)); return to(p);",
        Transition.WARP to "vec2 d = p - 0.5; float r = length(d * vec2(aspect, 1.0)); float a = sin(q * 3.14159) * 1.7 * exp(-r * 2.4); mat2 m = mat2(cos(a), -sin(a), sin(a), cos(a)); vec2 e = m * (d * vec2(aspect, 1.0)) / vec2(aspect, 1.0); return mix(from(e * (1.0 - 0.6 * q) + 0.5), to(e * (1.0 + 0.6 * (1.0 - q) * 0.5) * (1.0 - 0.2 * (1.0 - q)) + 0.5), smoothstep(0.25, 0.75, q));",
        Transition.SPLIT to "float x = p.x - 0.5; if (abs(x) < q * 0.5) return to((p - 0.5) * (1.0 - 0.12 * (1.0 - q)) + 0.5); return from(vec2(p.x - sign(x) * q * 0.5, p.y));",
    )

    private fun styled(used: Set<VideoFx>) = buildString {
        append("vec3 styled@(vec2 p) {\n  float aspect = uSize.x / uSize.y;\n  float amt = uAmt@;\n")
        for (f in used) FX[f]?.let { append("  if (is(uFx@, ${f.ordinal}.0)) {$it\n  }\n") }
        append("  return held@(p);\n}\n")
    }

    /** [blur] and [blends] are left out when nothing needs them. */
    fun fragment(fx: Set<VideoFx>, transitions: Set<Transition> = emptySet(), covers: Int = 0, masks: Boolean = false, tint: Boolean = false): String {
        val blends = transitions.filter { it.blends }
        val sides = if (blends.isEmpty()) listOf("A") else listOf("A", "B")
        return buildString {
            append("precision highp float;\nuniform vec2 uSize;\nuniform float uTime, uTrans, uPhase, uSide, uQ;\nuniform vec3 uBack;\n")
            if (tint) append("uniform mat4 uTint;\n")
            for (s in sides) {
                append("uniform sampler2D uTex$s;\nuniform vec4 uPose$s;\nuniform float uFx$s, uAmt$s;\n")
                if (masks) append("uniform vec4 uMaskP$s, uMaskQ$s;\n")
            }
            repeat(covers) { append("uniform vec4 uCover$it;\nuniform vec3 uStyle$it;\nuniform vec3 uInk$it;\n") }
            append("varying highp vec2 vUv;\n")
            append(HELPERS)
            if (masks) append(MASK)
            val picture = PICTURE.replace("%MASK%", if (masks) " * shown(vec2(q.x, 1.0 - q.y), uMaskP@, uMaskQ@, shape)" else "") + styled(fx)
            for (s in sides) append(picture.replace("@", s))
            if (blends.isNotEmpty()) {
                append("vec3 from(vec2 p) { if (uSide > 0.0) return styledA(p); return styledB(p); }\nvec3 to(vec2 p) { if (uSide > 0.0) return styledB(p); return styledA(p); }\n")
                append("vec3 blended(vec2 p, float q) {\n  float aspect = uSize.x / uSize.y;\n")
                for (t in blends) append("  if (is(uTrans, ${t.ordinal}.0)) { ${BLENDS.getValue(t)} }\n")
                append("  return styledA(p);\n}\n")
            }
            if (covers > 0) append(COVER)
            append("void main() {\n  vec2 p = vUv;\n  vec3 c;\n")
            if (blends.isNotEmpty()) append("  if (uSide != 0.0 && uTrans > ${Transition.SPIN.ordinal}.5) c = blended(p, uQ);\n  else {\n")
            append(ONE_SIDED)
            if (blends.isNotEmpty()) append("  }\n")
            repeat(covers) { append("  c = cover(c, vUv, uCover$it, uStyle$it, uInk$it);\n") }
            if (tint) append("  c = (uTint * vec4(clamp(c, 0.0, 1.0), 1.0)).rgb;\n")
            append("  gl_FragColor = vec4(clamp(c, 0.0, 1.0), 1.0);\n}\n")
        }
    }

    private const val COVER = """
vec3 cover(vec3 c, vec2 p, vec4 k, vec3 style, vec3 ink) {
  if (k.z <= 0.0) return c;
  vec2 d = abs(p - k.xy) / k.zw;
  float edge = style.y > 0.5 ? length(d) : max(d.x, d.y);
  if (edge >= 1.0) return c;
  if (style.z > 0.5) return ink;
  if (style.x > 0.5) {
    vec2 cell = vec2(max(k.z, k.w * uSize.y / uSize.x) / 5.0);
    cell.y *= uSize.x / uSize.y;
    return heldA((floor((p - k.xy) / cell) + 0.5) * cell + k.xy);
  }
  return mix(blurA(p, max(k.z, k.w * uSize.y / uSize.x) * 0.55), c, smoothstep(0.86, 1.0, edge));
}
"""

    private val ONE_SIDED = """
  if (is(uTrans, 3.0)) p = (p - 0.5) * (uSide > 0.0 ? 1.0 - 0.75 * uPhase : 1.0 + 0.6 * uPhase) + 0.5;
  if (is(uTrans, 4.0)) p.x += uPhase * uSide;
  if (is(uTrans, 6.0)) {
    float a = uPhase * uSide * 1.9;
    vec2 q = (p - 0.5) * vec2(uSize.x / uSize.y, 1.0);
    q = mat2(cos(a), -sin(a), sin(a), cos(a)) * q * (1.0 - 0.4 * uPhase);
    p = 1.0 - abs(mod(q / vec2(uSize.x / uSize.y, 1.0) + 0.5, 2.0) - 1.0);
  }
  if (is(uTrans, 5.0) && uPhase > 0.01) c = blurA(p, 0.09 * uPhase);
  else c = styledA(p);
  if (is(uTrans, 4.0) && (p.x < 0.0 || p.x > 1.0)) c = vec3(0.0);
  if (is(uTrans, 3.0)) c *= 1.0 - 0.35 * uPhase;
  if (is(uTrans, 1.0)) c *= 1.0 - uPhase;
  if (is(uTrans, 2.0)) c = mix(c, vec3(1.0), uPhase);
"""

    fun maskUniforms(m: Mask) = floatArrayOf(m.x, m.y, m.size, m.stretch) to floatArrayOf(Math.toRadians(m.rotation.toDouble()).toFloat(), m.feather, m.shape.ordinal.toFloat(), if (m.invert) 1f else 0f)
}
