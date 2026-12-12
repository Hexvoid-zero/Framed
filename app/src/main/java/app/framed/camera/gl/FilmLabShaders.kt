package app.framed.camera.gl

/**
 * OpenGL ES 3.00 linear-light multi-pass film emulation shaders.
 *
 * Execution order (authentic analog darkroom physics):
 *   Pass 1 (GL_RGBA16F): sRGB->Linear, White Balance, Exposure, Calibration,
 *                        Tone Recovery (Highlights/Shadows/Whites/Blacks/Contrast),
 *                        33x33x33 3D Film LUT, RGB+Master 1D Curves,
 *                        8-Hue HSL Mixer, 3-Way Color Wheels, Sat/Vibrance
 *   Pass 2 (GL_RGBA16F): Highlight threshold extraction (pre-Fade)
 *   Pass 3 (GL_RGBA16F): Separable Horizontal + Vertical Gaussian blur
 *   Pass 4 (Display/Export): Motion blur, Red-Orange Halation, Neutral Glow,
 *                            Light Leaks, Scratches, Dust, Luminance-Scaled Grain,
 *                            Fade (black floor lift), Optical Vignette, Linear->sRGB
 */
object FilmLabShaders {

    const val FULLSCREEN_VERT = """#version 300 es
layout(location = 0) in vec2 aPos;
layout(location = 1) in vec2 aUv;
out vec2 vUv;
void main() {
    vUv = aUv;
    gl_Position = vec4(aPos, 0.0, 1.0);
}
"""

    const val PASS1_COLOR_FRAG = """#version 300 es
precision highp float;

in vec2 vUv;
out vec4 fragColor;

uniform highp sampler2D uSourceTex;
uniform mat3 uSourceMap;
uniform int uEnlarge;
uniform vec4 uDetail; // sharpening, luminance noise, chroma noise, texture
uniform vec4 uPresence; // clarity, dehaze, midtones, highlight compression
uniform sampler2D uLutTex;   // 1089 x 33 packed 33^3 3D LUT
uniform sampler2D uCurveTex; // 256 x 1 RGBA (R,G,B,Master)

uniform int uCompareOriginal;
uniform float uLookIntensity;

// Light
uniform float uExposure;
uniform float uContrast;
uniform float uHighlights;
uniform float uShadows;
uniform float uWhites;
uniform float uBlacks;
uniform float uTemperature;
uniform float uTint;

// Calibration (hue, sat)
uniform vec2 uRedCal;
uniform vec2 uGreenCal;
uniform vec2 uBlueCal;

// Global Sat / Vibrance
uniform float uSaturation;
uniform float uVibrance;

// 8-Hue HSL mixer: [Red, Orange, Yellow, Green, Aqua, Blue, Purple, Magenta]
uniform float uHslHue[8];
uniform float uHslSat[8];
uniform float uHslLum[8];

// 3-Way color grading wheels (rgb tint vector, w = luminance offset)
uniform vec4 uShadowWheel;
uniform vec4 uMidtoneWheel;
uniform vec4 uHighlightWheel;
uniform float uWheelBalance;

vec3 srgbToLinear(vec3 c) {
    vec3 low = c / 12.92;
    vec3 high = pow((c + 0.055) / 1.055, vec3(2.4));
    return mix(low, high, step(vec3(0.04045), c));
}

vec3 linearToSrgb(vec3 c) {
    vec3 clamped = max(c, vec3(0.0));
    vec3 low = clamped * 12.92;
    vec3 high = 1.055 * pow(clamped, vec3(1.0 / 2.4)) - 0.055;
    return mix(low, high, step(vec3(0.0031308), clamped));
}

float luma(vec3 c) {
    return dot(c, vec3(0.2126, 0.7152, 0.0722));
}

vec3 rgbToHsl(vec3 c) {
    float maxC = max(max(c.r, c.g), c.b);
    float minC = min(min(c.r, c.g), c.b);
    float l = (maxC + minC) * 0.5;
    float d = maxC - minC;
    if (d < 1e-5) return vec3(0.0, 0.0, l);
    float s = l > 0.5 ? d / max(2.0 - maxC - minC, 1e-5) : d / max(maxC + minC, 1e-5);
    float h;
    if (maxC == c.r) {
        h = (c.g - c.b) / d + (c.g < c.b ? 6.0 : 0.0);
    } else if (maxC == c.g) {
        h = (c.b - c.r) / d + 2.0;
    } else {
        h = (c.r - c.g) / d + 4.0;
    }
    return vec3(h / 6.0, s, l);
}

float hue2rgb(float p, float q, float t) {
    float tt = fract(t);
    if (tt < 1.0 / 6.0) return p + (q - p) * 6.0 * tt;
    if (tt < 0.5) return q;
    if (tt < 2.0 / 3.0) return p + (q - p) * (2.0 / 3.0 - tt) * 6.0;
    return p;
}

vec3 hslToRgb(vec3 hsl) {
    if (hsl.y <= 1e-4) return vec3(hsl.z);
    float q = hsl.z < 0.5 ? hsl.z * (1.0 + hsl.y) : hsl.z + hsl.y - hsl.z * hsl.y;
    float p = 2.0 * hsl.z - q;
    return vec3(
        hue2rgb(p, q, hsl.x + 1.0 / 3.0),
        hue2rgb(p, q, hsl.x),
        hue2rgb(p, q, hsl.x - 1.0 / 3.0)
    );
}

vec3 sampleLut3D(vec3 srgb) {
    const float N = 33.0;
    vec3 c = clamp(srgb, 0.0, 1.0);
    float bScaled = c.b * (N - 1.0);
    float b0 = floor(bScaled);
    float b1 = min(b0 + 1.0, N - 1.0);
    float bFrac = bScaled - b0;

    float rCoord = c.r * (N - 1.0);
    float gCoord = (c.g * (N - 1.0) + 0.5) / N;

    float u0 = (b0 * N + rCoord + 0.5) / (N * N);
    float u1 = (b1 * N + rCoord + 0.5) / (N * N);

    vec3 col0 = texture(uLutTex, vec2(u0, gCoord)).rgb;
    vec3 col1 = texture(uLutTex, vec2(u1, gCoord)).rgb;
    return mix(col0, col1, bFrac);
}

float hueSectorWeight(float hueDeg, float centerDeg, float widthDeg) {
    float diff = abs(mod(hueDeg - centerDeg + 540.0, 360.0) - 180.0);
    return clamp(1.0 - diff / widthDeg, 0.0, 1.0);
}

// Catmull-Rom interpolation combines the central two samples using hardware filtering.
// Clamp ringing against the four adjacent original pixels to protect high-contrast edges.
vec3 enlarge(vec2 uv, vec2 size) {
    vec2 pos = uv * size - 0.5;
    vec2 base = floor(pos) + 0.5;
    vec2 f = fract(pos);
    vec2 a = -0.5 * f * (1.0 - f) * (1.0 - f);
    vec2 d = -0.5 * f * f * (1.0 - f);
    vec2 c = f * (0.5 + f * (2.0 - 1.5 * f));
    vec2 mid = 1.0 - a - d;
    vec2 p = (base + c / mid) / size;
    vec2 lo = (base - 1.0) / size;
    vec2 hi = (base + 2.0) / size;
    vec3 result =
        (texture(uSourceTex, lo).rgb * a.x + texture(uSourceTex, vec2(p.x, lo.y)).rgb * mid.x +
         texture(uSourceTex, vec2(hi.x, lo.y)).rgb * d.x) * a.y +
        (texture(uSourceTex, vec2(lo.x, p.y)).rgb * a.x + texture(uSourceTex, p).rgb * mid.x +
         texture(uSourceTex, vec2(hi.x, p.y)).rgb * d.x) * mid.y +
        (texture(uSourceTex, vec2(lo.x, hi.y)).rgb * a.x + texture(uSourceTex, vec2(p.x, hi.y)).rgb * mid.x +
         texture(uSourceTex, hi).rgb * d.x) * d.y;
    vec3 v0 = texture(uSourceTex, base / size).rgb;
    vec3 v1 = texture(uSourceTex, (base + vec2(1,0)) / size).rgb;
    vec3 v2 = texture(uSourceTex, (base + vec2(0,1)) / size).rgb;
    vec3 v3 = texture(uSourceTex, (base + 1.0) / size).rgb;
    return clamp(result, min(min(v0,v1),min(v2,v3)), max(max(v0,v1),max(v2,v3)));
}

vec3 neighbors(vec2 uv, vec2 stepSize) {
    vec2 dx = vec2(stepSize.x, 0.0);
    vec2 dy = vec2(0.0, stepSize.y);
    return 0.25 * (texture(uSourceTex, uv+dx).rgb + texture(uSourceTex, uv-dx).rgb +
                   texture(uSourceTex, uv+dy).rgb + texture(uSourceTex, uv-dy).rgb);
}

void main() {
    vec2 uv = (uSourceMap * vec3(vUv, 1.0)).xy;
    vec2 size = vec2(textureSize(uSourceTex, 0));
    vec4 src = vec4(uEnlarge == 1 ? enlarge(uv, size) : texture(uSourceTex, uv).rgb, 1.0);
    if (uCompareOriginal == 1) {
        fragColor = vec4(srgbToLinear(src.rgb), 1.0);
        return;
    }

    if (any(greaterThan(abs(uDetail), vec4(0.001))) || abs(uPresence.x) > 0.001) {
        vec3 delta = src.rgb - neighbors(uv, 1.0 / size);
        float fine = luma(delta);
        float smoothArea = 1.0 - smoothstep(0.012, 0.085, abs(fine));
        src.rgb -= smoothArea * (fine * uDetail.y * 0.8 + (delta - fine) * uDetail.z * 0.9);
        float edge = smoothstep(0.006, 0.04, abs(fine));
        float boost = clamp(fine, -0.055, 0.055) * edge * uDetail.x;
        if (abs(uDetail.w) > 0.001) {
            float local = luma(src.rgb - neighbors(uv, 2.5 / size));
            boost += clamp(local, -0.1, 0.1) * uDetail.w * 0.62;
        }
        if (abs(uPresence.x) > 0.001) {
            float wide = luma(src.rgb - neighbors(uv, 7.5 / size));
            boost += clamp(wide, -0.16, 0.16) * uPresence.x * 0.46;
        }
        src.rgb = clamp(src.rgb + boost, 0.0, 1.0);
    }
    // 1. Decode to linear light
    vec3 col = srgbToLinear(src.rgb);

    // 2. White Balance (Bradford-style warm/cool & green/magenta matrix)
    float t = uTemperature * 0.28;
    float gTint = uTint * 0.20;
    vec3 wbGain = vec3(
        exp2(t + gTint * 0.45),
        exp2(-gTint * 0.65),
        exp2(-t + gTint * 0.45)
    );
    col *= wbGain;

    // 3. Linear Exposure
    col *= exp2(uExposure);

    // 4. Camera Primary Calibration (R/G/B hue & saturation matrix)
    mat3 calMat = mat3(
        1.0 + uRedCal.y * 0.22,   uRedCal.x * 0.16,          -uRedCal.x * 0.08,
        -uGreenCal.x * 0.12,      1.0 + uGreenCal.y * 0.22,   uGreenCal.x * 0.14,
        uBlueCal.x * 0.14,       -uBlueCal.x * 0.10,          1.0 + uBlueCal.y * 0.22
    );
    col = max(calMat * col, vec3(0.0));

    // 5. Tone Recovery (Highlights, Shadows, Whites, Blacks) in linear light
    float y = luma(col);
    float shadowMask = pow(clamp(1.0 - y * 1.4, 0.0, 1.0), 2.0);
    float highMask = smoothstep(0.35, 1.15, y);
    float whiteMask = smoothstep(0.65, 1.35, y);
    float blackMask = pow(clamp(1.0 - y * 3.0, 0.0, 1.0), 2.2);

    float toneEv = uShadows * 0.95 * shadowMask
                 + uHighlights * 0.85 * highMask
                 + uWhites * 0.65 * whiteMask
                 + uBlacks * 0.65 * blackMask;
    col *= exp2(toneEv);

    float peak = max(col.r, max(col.g, col.b));
    float shoulder = max(peak - 0.55, 0.0);
    col *= 1.0 - uPresence.w * shoulder * shoulder / (max(0.001, peak) * (0.45 + shoulder));
    // Soft highlight rolloff before perceptual operations
    col = col / (1.0 + max(col - vec3(1.25), vec3(0.0)) * 0.35);

    // 6. Perceptual grading stage (sRGB space for LUT, Contrast, Curves, HSL, Wheels)
    vec3 srgb = clamp(linearToSrgb(col), 0.0, 1.0);

    float middle = clamp(luma(srgb), 0.0, 1.0);
    srgb += uPresence.z * middle * (1.0 - middle) * 0.58;
    srgb = clamp(srgb + uPresence.y * (srgb - 0.72) * (1.0 - middle) * 0.38, 0.0, 1.0);

    // S-Curve Contrast
    if (abs(uContrast) > 0.001) {
        vec3 mid = srgb - 0.5;
        float k = 1.0 + uContrast * 0.72;
        vec3 sc = clamp(0.5 + mid * k, 0.0, 1.0);
        vec3 smoothS = srgb * srgb * (3.0 - 2.0 * srgb);
        srgb = uContrast > 0.0
            ? mix(sc, smoothS, uContrast * 0.28)
            : mix(srgb, vec3(0.5), -uContrast * 0.35);
    }

    // 7. 3D Film Look LUT
    if (uLookIntensity > 0.001) {
        vec3 lutCol = sampleLut3D(srgb);
        srgb = mix(srgb, lutCol, uLookIntensity);
    }

    // 8. RGB + Master 1D Tone Curves
    float mr = texture(uCurveTex, vec2(srgb.r, 0.5)).a;
    float mg = texture(uCurveTex, vec2(srgb.g, 0.5)).a;
    float mb = texture(uCurveTex, vec2(srgb.b, 0.5)).a;
    srgb = vec3(
        texture(uCurveTex, vec2(mr, 0.5)).r,
        texture(uCurveTex, vec2(mg, 0.5)).g,
        texture(uCurveTex, vec2(mb, 0.5)).b
    );

    // 9. 8-Hue HSL Mixer
    vec3 hsl = rgbToHsl(srgb);
    if (hsl.y > 0.015) {
        float hDeg = hsl.x * 360.0;
        const float centers[8] = float[8](0.0, 30.0, 60.0, 120.0, 180.0, 225.0, 275.0, 320.0);
        const float widths[8]  = float[8](32.0, 32.0, 42.0, 58.0, 52.0, 48.0, 46.0, 42.0);
        float dH = 0.0;
        float dS = 0.0;
        float dL = 0.0;
        for (int i = 0; i < 8; i++) {
            float w = hueSectorWeight(hDeg, centers[i], widths[i]);
            dH += w * uHslHue[i];
            dS += w * uHslSat[i];
            dL += w * uHslLum[i];
        }
        hsl.x = fract(hsl.x + dH * (30.0 / 360.0));
        hsl.y = clamp(hsl.y * (1.0 + dS * 0.85), 0.0, 1.0);
        hsl.z = clamp(hsl.z + dL * 0.22 * hsl.y, 0.0, 1.0);
        srgb = hslToRgb(hsl);
    }

    // 10. 3-Way Color Grading Wheels (Shadows / Midtones / Highlights)
    float l = clamp(luma(srgb) + uWheelBalance * 0.18, 0.0, 1.0);
    float wShad = pow(1.0 - l, 2.0);
    float wHigh = pow(l, 2.0);
    float wMid  = clamp(1.0 - abs(l - 0.5) * 2.0, 0.0, 1.0);

    srgb += uShadowWheel.rgb * wShad * 0.22 + vec3(uShadowWheel.w * wShad * 0.12);
    srgb += uMidtoneWheel.rgb * wMid * 0.20 + vec3(uMidtoneWheel.w * wMid * 0.12);
    srgb += uHighlightWheel.rgb * wHigh * 0.22 + vec3(uHighlightWheel.w * wHigh * 0.12);
    srgb = clamp(srgb, 0.0, 1.0);

    // 11. Global Vibrance & Saturation
    float lumS = luma(srgb);
    float satCur = max(max(srgb.r, srgb.g), srgb.b) - min(min(srgb.r, srgb.g), srgb.b);
    float vibBoost = uVibrance * (1.0 - satCur) * 0.65;
    float satFactor = max(0.0, 1.0 + uSaturation + vibBoost);
    srgb = clamp(mix(vec3(lumS), srgb, satFactor), 0.0, 1.0);

    // Output back to linear 16F for physically accurate Halation & Glow passes
    fragColor = vec4(srgbToLinear(srgb), 1.0);
}
"""

    const val PASS2_BRIGHT_EXTRACT_FRAG = """#version 300 es
precision highp float;

in vec2 vUv;
out vec4 fragColor;

uniform sampler2D uLinearTex;
uniform float uHalation;
uniform float uGlow;

void main() {
    vec3 c = texture(uLinearTex, vUv).rgb;
    float lum = dot(c, vec3(0.2126, 0.7152, 0.0722));
    // Soft specular threshold so bright edges scatter naturally
    float hMask = smoothstep(0.45, 0.98, lum);
    float gMask = smoothstep(0.32, 0.92, lum);
    vec3 halationSrc = c * hMask * uHalation;
    vec3 glowSrc = c * gMask * uGlow;
    fragColor = vec4(max(halationSrc, glowSrc), hMask);
}
"""

    const val PASS3_GAUSSIAN_BLUR_FRAG = """#version 300 es
precision highp float;

in vec2 vUv;
out vec4 fragColor;

uniform sampler2D uTex;
uniform vec2 uTexelStep;

void main() {
    const float w0 = 0.227027;
    const float w1 = 0.1945946;
    const float w2 = 0.1216216;
    const float w3 = 0.054054;
    const float w4 = 0.016216;

    vec4 sum = texture(uTex, vUv) * w0;
    sum += texture(uTex, vUv + uTexelStep * 1.0) * w1;
    sum += texture(uTex, vUv - uTexelStep * 1.0) * w1;
    sum += texture(uTex, vUv + uTexelStep * 2.0) * w2;
    sum += texture(uTex, vUv - uTexelStep * 2.0) * w2;
    sum += texture(uTex, vUv + uTexelStep * 3.0) * w3;
    sum += texture(uTex, vUv - uTexelStep * 3.0) * w3;
    sum += texture(uTex, vUv + uTexelStep * 4.0) * w4;
    sum += texture(uTex, vUv - uTexelStep * 4.0) * w4;
    fragColor = sum;
}
"""

    const val PASS4_FINAL_COMPOSITE_FRAG = """#version 300 es
precision highp float;

in vec2 vUv;
out vec4 fragColor;

uniform sampler2D uLinearTex;
uniform sampler2D uBlurTex;
uniform vec2 uResolution;
uniform vec4 uTile;

uniform int uCompareOriginal;
uniform float uHalation;
uniform float uGlow;
uniform float uMotion;
uniform float uLightLeaks;
uniform float uLightLeakSeed;
uniform float uScratches;
uniform float uDust;
uniform float uGrainAmount;
uniform float uGrainSize;
uniform float uFade;
uniform float uVignette;
uniform vec4 uPrint; // bleach bypass, sepia, prism, spotlight
uniform vec2 uAtmosphere; // mist, edge light

vec3 linearToSrgb(vec3 c) {
    vec3 clamped = max(c, vec3(0.0));
    vec3 low = clamped * 12.92;
    vec3 high = 1.055 * pow(clamped, vec3(1.0 / 2.4)) - 0.055;
    return mix(low, high, step(vec3(0.0031308), clamped));
}

float hash12(vec2 p) {
    vec3 p3 = fract(vec3(p.xyx) * 0.1031);
    p3 += dot(p3, p3.yzx + 33.33);
    return fract((p3.x + p3.y) * p3.z);
}

float valueNoise(vec2 p) {
    vec2 i = floor(p);
    vec2 f = fract(p);
    vec2 u = f * f * (3.0 - 2.0 * f);
    float a = hash12(i);
    float b = hash12(i + vec2(1.0, 0.0));
    float c = hash12(i + vec2(0.0, 1.0));
    float d = hash12(i + vec2(1.0, 1.0));
    return mix(mix(a, b, u.x), mix(c, d, u.x), u.y);
}

void main() {
    vec3 col = texture(uLinearTex, vUv).rgb;
    if (uCompareOriginal == 1) {
        fragColor = vec4(clamp(linearToSrgb(col), 0.0, 1.0), 1.0);
        return;
    }

    vec2 photoUv = uTile.xy + vUv * uTile.zw;
    if (uPrint.z > 0.001) {
        vec2 shift = (photoUv - 0.5) * 0.005 * uPrint.z / uTile.zw;
        col.r = texture(uLinearTex, vUv + shift).r;
        col.b = texture(uLinearTex, vUv - shift).b;
    }
    // 1. Directional Motion Blur (shutter drag)
    if (uMotion > 0.005) {
        vec2 dir = vec2(0.006 * uMotion, 0.002 * uMotion) / uTile.zw;
        vec3 acc = col * 0.36;
        acc += texture(uLinearTex, vUv + dir * 1.0).rgb * 0.18;
        acc += texture(uLinearTex, vUv - dir * 1.0).rgb * 0.18;
        acc += texture(uLinearTex, vUv + dir * 2.0).rgb * 0.10;
        acc += texture(uLinearTex, vUv - dir * 2.0).rgb * 0.10;
        acc += texture(uLinearTex, vUv + dir * 3.0).rgb * 0.04;
        acc += texture(uLinearTex, vUv - dir * 3.0).rgb * 0.04;
        col = acc;
    }

    // 2. Halation (red-orange specular scatter) & Neutral Glow
    if (uHalation > 0.005 || uGlow > 0.005) {
        vec4 bloom = texture(uBlurTex, vUv);
        // Halation strongly favors red/amber anti-halation backing scatter
        vec3 halTint = vec3(1.0, 0.24, 0.06) * bloom.rgb * uHalation * 1.15;
        vec3 glowTint = bloom.rgb * uGlow * 0.65;
        // Screen-like additive rolloff in linear light
        col = col + (halTint + glowTint) * (1.0 / (1.0 + col * 0.6));
    }

    // 3. Organic Film Light Leaks (edge amber / ruby flare)
    if (uLightLeaks > 0.005) {
        float seed = uLightLeakSeed * 6.2831;
        vec2 edgeAnchor = vec2(
            mix(0.02, 0.98, step(0.5, fract(uLightLeakSeed * 3.7))),
            0.25 + 0.5 * sin(seed)
        );
        float d1 = length((photoUv - edgeAnchor) * vec2(1.4, 0.65));
        float flare1 = exp(-d1 * d1 * 6.5);
        float streak = exp(-pow((photoUv.x - (0.08 + 0.84 * fract(uLightLeakSeed * 1.9))) * 5.2, 2.0))
                     * (0.45 + 0.55 * valueNoise(vec2(photoUv.y * 4.0, seed)));
        vec3 leakColor = vec3(1.15, 0.36, 0.08) * flare1 + vec3(1.0, 0.58, 0.14) * streak * 0.55;
        col += leakColor * uLightLeaks * 0.55;
    }

    // 4. Emulsion Scratches (fine vertical gate lines)
    if (uScratches > 0.005) {
        float xCell = floor(photoUv.x * 160.0);
        float lineRand = hash12(vec2(xCell, 19.7));
        float isLine = step(0.978 - uScratches * 0.028, lineRand);
        float xFract = abs(fract(photoUv.x * 160.0) - 0.5) * 2.0;
        float lineMask = isLine * smoothstep(0.32, 0.0, xFract);
        float yMod = smoothstep(0.15, 0.85, valueNoise(vec2(xCell * 3.1, photoUv.y * 5.5)));
        float scratchAmt = lineMask * yMod * uScratches * 0.35;
        col = mix(col, vec3(0.92, 0.88, 0.82), scratchAmt);
    }

    // 5. Film Dust Specks
    if (uDust > 0.005) {
        vec2 grid = photoUv * vec2(85.0, 110.0);
        vec2 cell = floor(grid);
        vec2 local = fract(grid) - 0.5;
        float r = hash12(cell + vec2(41.2, 13.8));
        if (r > 0.992 - uDust * 0.015) {
            vec2 jitter = vec2(hash12(cell + 1.3), hash12(cell + 7.9)) - 0.5;
            float dist = length(local - jitter * 0.45);
            float speck = smoothstep(0.14, 0.03, dist) * uDust * 0.65;
            col = mix(col, vec3(0.95, 0.92, 0.88), speck);
        }
    }

    // Encode back to perceptual sRGB for Film Grain, Fade, Vignette
    vec3 srgb = clamp(linearToSrgb(col), 0.0, 1.0);

    float gray = dot(srgb, vec3(0.2126, 0.7152, 0.0722));
    vec3 silver = mix(srgb, vec3(gray), 0.70);
    srgb = mix(srgb, clamp((silver - 0.5) * 1.42 + 0.5, 0.0, 1.0), uPrint.x);
    srgb = mix(srgb, gray * vec3(1.13, 0.96, 0.73) + vec3(0.04,0.02,0.01), uPrint.y);
    float radius = length((photoUv - 0.5) * 2.0);
    srgb *= 1.0 + uPrint.w * (0.25 - 0.48 * smoothstep(0.15, 1.15, radius));
    srgb = mix(srgb, vec3(0.83,0.89,0.94), uAtmosphere.x * (0.10 + 0.23 * photoUv.y));
    srgb += uAtmosphere.y * smoothstep(0.48, 1.38, radius) * (1.0 - srgb) * vec3(0.58,0.53,0.44);
    // 6. Luminance-Attenuated Analog Film Grain
    if (uGrainAmount > 0.005) {
        float lum = dot(srgb, vec3(0.2126, 0.7152, 0.0722));
        // Strongest in midtones, gently attenuated in deep shadows and blown highlights
        float midWeight = 4.0 * lum * (1.0 - lum);
        float atten = mix(0.32, 1.0, clamp(midWeight * 1.15, 0.0, 1.0));
        float scale = mix(1.35, 0.48, uGrainSize);
        vec2 px = photoUv * uResolution * scale;
        float n1 = valueNoise(px) - 0.5;
        float n2 = hash12(floor(px * 1.7)) - 0.5;
        float grain = (n1 * 0.62 + n2 * 0.38) * uGrainAmount * 0.24 * atten;
        // Subtle organic color chroma grain component
        vec3 chromaGrain = vec3(
            grain,
            grain * 0.96,
            grain * 1.04
        );
        srgb = clamp(srgb + chromaGrain, 0.0, 1.0);
    }

    // 7. Analog Fade (black-floor lift)
    if (uFade > 0.002) {
        float floorLift = uFade * 0.16;
        srgb = floorLift + srgb * (1.0 - floorLift * 0.65);
    }

    // 8. Optical Radial Vignette
    if (uVignette > 0.002) {
        vec2 d = (photoUv - 0.5) * vec2(1.0, uResolution.y / max(uResolution.x, 1.0));
        float dist = length(d) * 1.38;
        float vig = 1.0 - smoothstep(0.45, 1.35, dist) * uVignette * 0.72;
        srgb *= vig;
    }

    fragColor = vec4(clamp(srgb, 0.0, 1.0), 1.0);
}
"""
}
