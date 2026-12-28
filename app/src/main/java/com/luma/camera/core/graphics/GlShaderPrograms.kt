package com.luma.camera.core.graphics

import android.opengl.GLES20

/**
 * Dual-tier OpenGL ES 2.0 / GLSL shader pipeline:
 *
 * 1. [FRAGMENT_SHADER_OES_PASSTHROUGH] — 1 texture fetch, zero math (used when Original is active).
 * 2. [FRAGMENT_SHADER_OES] — Ultra-lean single-tap shader for live preview & video recording:
 *    zero synthetic noise (prevents FP16 square-block artifacts AND H.264/HEVC encoder choke),
 *    zero extra YUV->RGB taps, purely CPU-precomputed color grading + vignette.
 * 3. [FRAGMENT_SHADER_2D] — Full multi-tap cinematic shader with `highp` pixel-accurate grain
 *    (bloom, halation, sharpness, chromatic aberration, distortion, dust, scratches, leaks)
 *    for single-frame still photos, photo editor preview, and full-resolution export.
 */
object GlShaderPrograms {

    const val VERTEX_SHADER = """
        attribute vec4 aPosition;
        attribute vec4 aTexCoord;
        uniform mat4 uTexMatrix;
        varying vec2 vTexCoord;
        varying vec2 vScreenCoord;

        void main() {
            gl_Position = aPosition;
            vTexCoord = (uTexMatrix * aTexCoord).xy;
            vScreenCoord = aTexCoord.xy;
        }
    """

    const val FRAGMENT_SHADER_OES_PASSTHROUGH = """
        #extension GL_OES_EGL_image_external : require
        precision mediump float;
        uniform samplerExternalOES uTexture;
        varying vec2 vTexCoord;
        void main() {
            gl_FragColor = texture2D(uTexture, vTexCoord);
        }
    """

    /**
     * Quarter-res bright-pass extract for live bloom + halation.
     * Packs bloom highlight RGB into `rgb` and halation edge mask into `a`
     * so both effects share a single separable Gaussian ping-pong FBO pair.
     */
    const val FRAGMENT_SHADER_OES_GLOW_EXTRACT = """
        #extension GL_OES_EGL_image_external : require
        #ifdef GL_FRAGMENT_PRECISION_HIGH
        precision highp float;
        #else
        precision mediump float;
        #endif

        uniform samplerExternalOES uTexture;
        varying vec2 vTexCoord;

        const vec3 LUMA_W = vec3(0.2126, 0.7152, 0.0722);

        void main() {
            vec3 rgb = clamp(texture2D(uTexture, vTexCoord).rgb, 0.0, 1.0);
            float lum = dot(rgb, LUMA_W);
            float bloomMask = smoothstep(0.32, 0.95, lum);
            float halationMask = smoothstep(0.62, 0.98, lum);
            gl_FragColor = vec4(rgb * bloomMask, halationMask);
        }
    """

    /**
     * Quarter-res bright-pass extract for still-image bloom + halation (`sampler2D`).
     * Companion to [FRAGMENT_SHADER_OES_GLOW_EXTRACT] so photo preview/export reuses the exact
     * same separable Gaussian ping-pong blur architecture ([FRAGMENT_SHADER_BLUR_1D]).
     */
    const val FRAGMENT_SHADER_2D_GLOW_EXTRACT = """
        #ifdef GL_FRAGMENT_PRECISION_HIGH
        precision highp float;
        #else
        precision mediump float;
        #endif

        uniform sampler2D uTexture;
        varying vec2 vTexCoord;

        const vec3 LUMA_W = vec3(0.2126, 0.7152, 0.0722);

        void main() {
            vec3 rgb = clamp(texture2D(uTexture, vTexCoord).rgb, 0.0, 1.0);
            float lum = dot(rgb, LUMA_W);
            float bloomMask = smoothstep(0.32, 0.95, lum);
            float halationMask = smoothstep(0.62, 0.98, lum);
            gl_FragColor = vec4(rgb * bloomMask, halationMask);
        }
    """

    /**
     * Separable 1D Gaussian blur using linear-tap offsets (effective 9-tap blur
     * in 5 bilinear texture fetches). Blurs RGBA simultaneously (RGB bloom + A halation).
     */
    const val FRAGMENT_SHADER_BLUR_1D = """
        #ifdef GL_FRAGMENT_PRECISION_HIGH
        precision highp float;
        #else
        precision mediump float;
        #endif

        uniform sampler2D uTexture;
        uniform vec2 uDirection;
        varying vec2 vScreenCoord;

        void main() {
            vec4 sum = texture2D(uTexture, vScreenCoord) * 0.227027;
            vec2 off1 = uDirection * 1.384615;
            vec2 off2 = uDirection * 3.230769;
            sum += texture2D(uTexture, clamp(vScreenCoord + off1, 0.0, 1.0)) * 0.316216;
            sum += texture2D(uTexture, clamp(vScreenCoord - off1, 0.0, 1.0)) * 0.316216;
            sum += texture2D(uTexture, clamp(vScreenCoord + off2, 0.0, 1.0)) * 0.070270;
            sum += texture2D(uTexture, clamp(vScreenCoord - off2, 0.0, 1.0)) * 0.070270;
            gl_FragColor = sum;
        }
    """

    /**
     * Single-tap real-time OES shader for live preview & video recording.
     * Matches [FRAGMENT_SHADER_2D]'s exact colour-grading operation order, smoothstep masks,
     * cubic S-curve, vignette curve, dual light leaks, optional 3D `.cube` LUT strip atlas,
     * tileable monochrome film-grain texture, and quarter-res bloom/halation composite.
     */
    const val FRAGMENT_SHADER_OES = """
        #extension GL_OES_EGL_image_external : require
        #ifdef GL_FRAGMENT_PRECISION_HIGH
        precision highp float;
        #else
        precision mediump float;
        #endif

        uniform samplerExternalOES uTexture;
        varying vec2 vTexCoord;
        varying vec2 vScreenCoord;

        uniform float uIntensity;
        uniform float uExposureMult;
        uniform float uBrightnessAdd;
        uniform float uContrast;
        uniform float uCurveContrast;
        uniform float uSaturation;
        uniform float uShadows;
        uniform float uHighlights;
        uniform float uFadeScale;
        uniform float uFadeOffset;
        uniform vec3 uWbOffset;
        uniform float uMonoMix;
        uniform vec3 uShadowTint;
        uniform vec3 uHighlightTint;
        uniform float uVignette;
        uniform float uLightLeak;
        uniform vec2 uAspectScale;
        uniform vec2 uEffectCropScale;
        uniform sampler2D uLutTexture;
        uniform float uLutSize;
        uniform float uLutIntensity;
        uniform vec3 uLutDomainMin;
        uniform vec3 uLutDomainMax;
        uniform sampler2D uGrainTexture;
        uniform float uGrain;
        uniform vec2 uGrainScale;
        uniform vec2 uGrainOffset;
        uniform sampler2D uGlowTexture;
        uniform float uBloom;
        uniform float uHalation;
        uniform vec3 uHalationTint;
        uniform float uWhites;
        uniform float uBlacks;
        uniform float uVibrance;
        uniform float uGrainColor;
        uniform float uUseGrading;
        uniform vec3 uGradeShadowTint;
        uniform vec3 uGradeMidTint;
        uniform vec3 uGradeHighTint;
        uniform vec3 uGradeLum;
        uniform float uGradeBalance;
        uniform float uGradeBlending;
        uniform sampler2D uCurveTexture;
        uniform float uUseCurveTexture;
        uniform float uUseHslMixer;
        uniform vec3 uHslShifts[8];

        const vec3 LUMA_W = vec3(0.2126, 0.7152, 0.0722);

        vec3 applyCurveLut(vec3 c, sampler2D curveTex) {
            vec3 cc = clamp(c, 0.0, 1.0);
            float mr = texture2D(curveTex, vec2((0.5 + cc.r * 255.0) / 256.0, 0.5)).a;
            float mg = texture2D(curveTex, vec2((0.5 + cc.g * 255.0) / 256.0, 0.5)).a;
            float mb = texture2D(curveTex, vec2((0.5 + cc.b * 255.0) / 256.0, 0.5)).a;
            return vec3(
                texture2D(curveTex, vec2((0.5 + mr * 255.0) / 256.0, 0.5)).r,
                texture2D(curveTex, vec2((0.5 + mg * 255.0) / 256.0, 0.5)).g,
                texture2D(curveTex, vec2((0.5 + mb * 255.0) / 256.0, 0.5)).b
            );
        }

        void accumHslBand(float hueDeg, float center, float width, vec3 shift, inout vec3 sumS, inout float sumW) {
            float d = abs(mod(hueDeg - center + 540.0, 360.0) - 180.0);
            float w = max(0.0, 1.0 - d / width);
            float sw = w * w * (3.0 - 2.0 * w);
            sumS += shift * sw;
            sumW += sw;
        }

        vec3 hslToRgb(float hueDeg, float sat, float lum) {
            float c = (1.0 - abs(2.0 * lum - 1.0)) * sat;
            float hp = hueDeg / 60.0;
            float x = c * (1.0 - abs(mod(hp, 2.0) - 1.0));
            vec3 rgb1;
            if (hp < 1.0) rgb1 = vec3(c, x, 0.0);
            else if (hp < 2.0) rgb1 = vec3(x, c, 0.0);
            else if (hp < 3.0) rgb1 = vec3(0.0, c, x);
            else if (hp < 4.0) rgb1 = vec3(0.0, x, c);
            else if (hp < 5.0) rgb1 = vec3(x, 0.0, c);
            else rgb1 = vec3(c, 0.0, x);
            return rgb1 + vec3(lum - 0.5 * c);
        }

        vec3 applyHslMixer(vec3 color) {
            vec3 cc = clamp(color, 0.0, 1.0);
            float maxC = max(cc.r, max(cc.g, cc.b));
            float minC = min(cc.r, min(cc.g, cc.b));
            float delta = maxC - minC;
            float lum = 0.5 * (maxC + minC);
            if (delta < 0.0001) return color;
            float sat = delta / max(0.0001, 1.0 - abs(2.0 * lum - 1.0));
            float hueDeg;
            if (maxC == cc.r) hueDeg = (cc.g - cc.b) / delta + (cc.g < cc.b ? 6.0 : 0.0);
            else if (maxC == cc.g) hueDeg = (cc.b - cc.r) / delta + 2.0;
            else hueDeg = (cc.r - cc.g) / delta + 4.0;
            hueDeg *= 60.0;
            vec3 sumS = vec3(0.0);
            float sumW = 0.0;
            accumHslBand(hueDeg, 0.0, 34.0, uHslShifts[0], sumS, sumW);
            accumHslBand(hueDeg, 30.0, 34.0, uHslShifts[1], sumS, sumW);
            accumHslBand(hueDeg, 60.0, 34.0, uHslShifts[2], sumS, sumW);
            accumHslBand(hueDeg, 120.0, 52.0, uHslShifts[3], sumS, sumW);
            accumHslBand(hueDeg, 180.0, 52.0, uHslShifts[4], sumS, sumW);
            accumHslBand(hueDeg, 220.0, 52.0, uHslShifts[5], sumS, sumW);
            accumHslBand(hueDeg, 270.0, 52.0, uHslShifts[6], sumS, sumW);
            accumHslBand(hueDeg, 320.0, 52.0, uHslShifts[7], sumS, sumW);
            vec3 avg = sumS / max(sumW, 1.0);
            float satMask = smoothstep(0.03, 0.18, sat);
            float newHue = mod(hueDeg + avg.x * 28.0 * satMask + 360.0, 360.0);
            float newSat = clamp(sat * (1.0 + avg.y * 0.85 * satMask), 0.0, 1.0);
            float newLum = clamp(lum + avg.z * 0.25 * satMask, 0.0, 1.0);
            return hslToRgb(newHue, newSat, newLum);
        }

        vec3 applyLut3D(vec3 color, sampler2D lutTex, float lutSize, vec3 dMin, vec3 dMax) {
            vec3 span = max(dMax - dMin, vec3(0.000001));
            vec3 c = clamp((color - dMin) / span, 0.0, 1.0);
            float maxIdx = lutSize - 1.0;
            float blueSlice = c.b * maxIdx;
            float slice0 = floor(blueSlice);
            float slice1 = min(slice0 + 1.0, maxIdx);
            float fracB = blueSlice - slice0;

            float atlasW = lutSize * lutSize;
            float rCoord = 0.5 + c.r * maxIdx;
            float u0 = (slice0 * lutSize + rCoord) / atlasW;
            float u1 = (slice1 * lutSize + rCoord) / atlasW;
            float v = (0.5 + c.g * maxIdx) / lutSize;

            vec3 low = texture2D(lutTex, vec2(u0, v)).rgb;
            vec3 high = texture2D(lutTex, vec2(u1, v)).rgb;
            return mix(low, high, fracB);
        }

        void main() {
            vec4 texel = texture2D(uTexture, vTexCoord);
            if (uIntensity <= 0.001) {
                gl_FragColor = texel;
                return;
            }

            vec3 color = texel.rgb;

            // 0. Quarter-res blurred bloom (RGB) & halation (A) composite (matching 2D pre-exposure order)
            if (uBloom > 0.001 || uHalation > 0.001) {
                vec4 glowSample = texture2D(uGlowTexture, vScreenCoord);
                if (uBloom > 0.001) {
                    color += glowSample.rgb * uBloom * 0.52;
                }
                if (uHalation > 0.001) {
                    color += uHalationTint * glowSample.a * uHalation * 0.48;
                }
            }

            // 1. Exposure (2^exposure precomputed on CPU)
            color *= uExposureMult;

            // 2. Brightness (clean look.brightness * 0.35; no bloom lift)
            color += vec3(uBrightnessAdd);

            // 3. Shadows & highlights (smoothstep masks matching FRAGMENT_SHADER_2D)
            float lumBase = dot(clamp(color, 0.0, 1.0), LUMA_W);
            float shadowMask = 1.0 - smoothstep(0.0, 0.55, lumBase);
            float highMask = smoothstep(0.45, 1.0, lumBase);
            color += vec3(uShadows * shadowMask + uHighlights * highMask);

            // 3b. Whites & blacks endpoint shaping (matching ProColorMath.applyWhitesBlacks)
            if (abs(uWhites) > 0.001 || abs(uBlacks) > 0.001) {
                float lumWb = dot(clamp(color, 0.0, 1.0), LUMA_W);
                float whiteMask = smoothstep(0.55, 1.0, lumWb);
                float blackMask = 1.0 - smoothstep(0.0, 0.35, lumWb);
                color += vec3(uWhites * 0.28 * whiteMask + uBlacks * 0.28 * blackMask);
            }

            // 4. White balance (precomputed temperature + tint offset)
            color += uWbOffset;

            // 5. Contrast (clean look.contrast; no curveContrast folded in)
            color = (color - 0.5) * uContrast + 0.5;

            // 6. Curve contrast (exact cubic Hermite S-curve matching FRAGMENT_SHADER_2D)
            if (uCurveContrast > 0.001) {
                vec3 cClamp = clamp(color, 0.0, 1.0);
                vec3 sCurve = cClamp * cClamp * (3.0 - 2.0 * cClamp);
                color = mix(color, sCurve, uCurveContrast);
            }

            // 6b. RGB tone curves (1D RGBA8888 LUT on GL_TEXTURE4)
            if (uUseCurveTexture > 0.5) {
                color = applyCurveLut(color, uCurveTexture);
            }

            // 7. Split toning (smoothstep masks after S-curve; clean tint, no halation)
            float lum = dot(clamp(color, 0.0, 1.0), LUMA_W);
            float sWeight = 1.0 - smoothstep(0.0, 0.55, lum);
            float hWeight = smoothstep(0.45, 1.0, lum);
            color += uShadowTint * sWeight;
            color += uHighlightTint * hWeight;

            // 7b. 3-way colour grading wheels (matching ProColorMath.applyThreeWayGrading)
            if (uUseGrading > 0.5) {
                float lumG = dot(clamp(color, 0.0, 1.0), LUMA_W);
                float pivot = clamp(0.5 - uGradeBalance * 0.25, 0.2, 0.8);
                float spread = 0.18 + clamp(uGradeBlending, 0.0, 1.0) * 0.34;
                float gs = 1.0 - smoothstep(clamp(pivot - spread, 0.0, 1.0), pivot, lumG);
                float gh = smoothstep(pivot, clamp(pivot + spread, 0.0, 1.0), lumG);
                float gm = max(0.0, 1.0 - gs - gh);
                float gLumShift = (uGradeLum.x * gs + uGradeLum.y * gm + uGradeLum.z * gh) * 0.18;
                color += (uGradeShadowTint * gs + uGradeMidTint * gm + uGradeHighTint * gh) * 0.22 + vec3(gLumShift);
            }

            // 8. Fade
            color = color * uFadeScale + vec3(uFadeOffset);

            // 9. Clamped luminance
            float gradedLum = dot(clamp(color, 0.0, 1.0), LUMA_W);

            // 10. Saturation
            color = mix(vec3(gradedLum), color, uSaturation);

            // 10b. Vibrance (chroma-weighted with gentle skin protection)
            if (abs(uVibrance) > 0.001) {
                float vMax = max(color.r, max(color.g, color.b));
                float vMin = min(color.r, min(color.g, color.b));
                float chroma = clamp(vMax - vMin, 0.0, 1.0);
                float skinProtect = (color.r > color.g && color.g > color.b) ? 0.65 : 1.0;
                float vAmt = uVibrance * (1.0 - chroma) * skinProtect;
                float vLum = dot(clamp(color, 0.0, 1.0), LUMA_W);
                color = mix(vec3(vLum), color, max(0.0, 1.0 + vAmt));
            }

            // 10c. 8-band HSL mixer
            if (uUseHslMixer > 0.5) {
                color = applyHslMixer(color);
            }

            // 11. Monochrome mix
            if (uMonoMix > 0.001) {
                vec3 mono = vec3((gradedLum - 0.5) * 1.06 + 0.5);
                color = mix(color, mono, uMonoMix);
            }

            // 12. Optional 3D .cube LUT (2D strip atlas: 2 bilinear taps + 1 mix)
            if (uLutIntensity > 0.001) {
                vec3 lutColor = applyLut3D(color, uLutTexture, uLutSize, uLutDomainMin, uLutDomainMax);
                color = mix(clamp(color, 0.0, 1.0), lutColor, uLutIntensity);
            }

            // Map EGL window coords (y=0 bottom) to visual top-left origin (y=0 top) matching 2D,
            // then remap into the active cropped composition (e.g. 2.39:1) so vignette & light leaks
            // align with the final visible edges instead of getting sliced off by cropping.
            vec2 rawEffectUv = vec2(vScreenCoord.x, 1.0 - vScreenCoord.y);
            vec2 effectUv = clamp((rawEffectUv - 0.5) / max(uEffectCropScale, vec2(0.001)) + 0.5, 0.0, 1.0);

            // Dual light leaks (aspect-aware Euclidean distance matching FRAGMENT_SHADER_2D)
            if (uLightLeak > 0.001) {
                float edgeLeft = exp(-length((effectUv - vec2(0.04, 0.22)) * uAspectScale) * 2.5);
                float edgeRight = exp(-length((effectUv - vec2(0.96, 0.78)) * uAspectScale) * 3.0);
                vec3 leakColor = vec3(1.0, 0.42, 0.14) * edgeLeft + vec3(0.95, 0.24, 0.36) * edgeRight * 0.65;
                color += leakColor * uLightLeak * 0.55;
            }

            // Circular aspect-aware vignette using exact 2D smoothstep curve
            if (uVignette > 0.001) {
                vec2 dist = (effectUv - vec2(0.5, 0.5)) * uAspectScale;
                float vig = smoothstep(0.32, 0.90, length(dist) * 1.25);
                color *= 1.0 - (vig * uVignette);
            }

            // Tileable analog film grain (1 cached fetch normally; optional dye-cloud chroma offset when uGrainColor > 0)
            if (uGrain > 0.001) {
                vec2 grainUv = effectUv * uGrainScale + uGrainOffset;
                float noise = (texture2D(uGrainTexture, grainUv).r - 0.5) * 2.0;
                float midWeight = 0.45 + 0.55 * (1.0 - abs(gradedLum - 0.5) * 2.0);
                vec3 grainVec = vec3(noise);
                if (uGrainColor > 0.001) {
                    float nR = (texture2D(uGrainTexture, grainUv + vec2(0.37, 0.17)).r - 0.5) * 2.0;
                    float nB = (texture2D(uGrainTexture, grainUv + vec2(0.71, 0.53)).r - 0.5) * 2.0;
                    grainVec = mix(grainVec, vec3(nR, noise, nB), uGrainColor * 0.65);
                }
                color += grainVec * (uGrain * 0.75 * midWeight);
            }

            gl_FragColor = vec4(mix(texel.rgb, clamp(color, 0.0, 1.0), uIntensity), texel.a);
        }
    """

    /**
     * Full multi-tap cinematic shader for still photo capture, editor preview, and export.
     * Uses `highp` pixel coordinates for grain/dust/scratches so there are zero square artifacts.
     */
    val FRAGMENT_SHADER_2D = """
        #ifdef GL_FRAGMENT_PRECISION_HIGH
        precision highp float;
        #else
        precision mediump float;
        #endif

        uniform sampler2D uTexture;
        varying vec2 vTexCoord;
        varying vec2 vScreenCoord;

        uniform float uIntensity;
        uniform float uExposure;
        uniform float uBrightness;
        uniform float uContrast;
        uniform float uSaturation;
        uniform float uHighlights;
        uniform float uShadows;
        uniform float uFade;
        uniform float uCurveContrast;
        uniform float uSharpness;
        uniform float uTemperature;
        uniform float uTint;
        uniform float uMonoMix;
        uniform vec3 uShadowTint;
        uniform vec3 uHighlightTint;
        uniform float uGrain;
        uniform float uGrainColor;
        uniform sampler2D uGrainTexture;
        uniform vec2 uGrainScale;
        uniform float uUseGrainTexture;
        uniform float uVignette;
        uniform float uBloom;
        uniform float uHalation;
        uniform vec3 uHalationTint;
        uniform sampler2D uGlowTexture;
        uniform float uUseGlowTexture;
        uniform float uChromatic;
        uniform float uLightLeak;
        uniform float uDust;
        uniform float uScratches;
        uniform float uLensDistortion;
        uniform float uScanline;
        uniform float uTimeSeed;
        uniform vec2 uTexelSize;
        uniform vec2 uImageSize;
        uniform sampler2D uLutTexture;
        uniform float uLutSize;
        uniform float uLutIntensity;
        uniform vec3 uLutDomainMin;
        uniform vec3 uLutDomainMax;
        uniform float uWhites;
        uniform float uBlacks;
        uniform float uVibrance;
        uniform float uUseGrading;
        uniform vec3 uGradeShadowTint;
        uniform vec3 uGradeMidTint;
        uniform vec3 uGradeHighTint;
        uniform vec3 uGradeLum;
        uniform float uGradeBalance;
        uniform float uGradeBlending;
        uniform sampler2D uCurveTexture;
        uniform float uUseCurveTexture;
        uniform float uUseHslMixer;
        uniform vec3 uHslShifts[8];

        vec3 applyCurveLut2D(vec3 c, sampler2D curveTex) {
            vec3 cc = clamp(c, 0.0, 1.0);
            float mr = texture2D(curveTex, vec2((0.5 + cc.r * 255.0) / 256.0, 0.5)).a;
            float mg = texture2D(curveTex, vec2((0.5 + cc.g * 255.0) / 256.0, 0.5)).a;
            float mb = texture2D(curveTex, vec2((0.5 + cc.b * 255.0) / 256.0, 0.5)).a;
            return vec3(
                texture2D(curveTex, vec2((0.5 + mr * 255.0) / 256.0, 0.5)).r,
                texture2D(curveTex, vec2((0.5 + mg * 255.0) / 256.0, 0.5)).g,
                texture2D(curveTex, vec2((0.5 + mb * 255.0) / 256.0, 0.5)).b
            );
        }

        void accumHslBand2D(float hueDeg, float center, float width, vec3 shift, inout vec3 sumS, inout float sumW) {
            float d = abs(mod(hueDeg - center + 540.0, 360.0) - 180.0);
            float w = max(0.0, 1.0 - d / width);
            float sw = w * w * (3.0 - 2.0 * w);
            sumS += shift * sw;
            sumW += sw;
        }

        vec3 hslToRgb2D(float hueDeg, float sat, float lum) {
            float c = (1.0 - abs(2.0 * lum - 1.0)) * sat;
            float hp = hueDeg / 60.0;
            float x = c * (1.0 - abs(mod(hp, 2.0) - 1.0));
            vec3 rgb1;
            if (hp < 1.0) rgb1 = vec3(c, x, 0.0);
            else if (hp < 2.0) rgb1 = vec3(x, c, 0.0);
            else if (hp < 3.0) rgb1 = vec3(0.0, c, x);
            else if (hp < 4.0) rgb1 = vec3(0.0, x, c);
            else if (hp < 5.0) rgb1 = vec3(x, 0.0, c);
            else rgb1 = vec3(c, 0.0, x);
            return rgb1 + vec3(lum - 0.5 * c);
        }

        vec3 applyHslMixer2D(vec3 color) {
            vec3 cc = clamp(color, 0.0, 1.0);
            float maxC = max(cc.r, max(cc.g, cc.b));
            float minC = min(cc.r, min(cc.g, cc.b));
            float delta = maxC - minC;
            float lum = 0.5 * (maxC + minC);
            if (delta < 0.0001) return color;
            float sat = delta / max(0.0001, 1.0 - abs(2.0 * lum - 1.0));
            float hueDeg;
            if (maxC == cc.r) hueDeg = (cc.g - cc.b) / delta + (cc.g < cc.b ? 6.0 : 0.0);
            else if (maxC == cc.g) hueDeg = (cc.b - cc.r) / delta + 2.0;
            else hueDeg = (cc.r - cc.g) / delta + 4.0;
            hueDeg *= 60.0;
            vec3 sumS = vec3(0.0);
            float sumW = 0.0;
            accumHslBand2D(hueDeg, 0.0, 34.0, uHslShifts[0], sumS, sumW);
            accumHslBand2D(hueDeg, 30.0, 34.0, uHslShifts[1], sumS, sumW);
            accumHslBand2D(hueDeg, 60.0, 34.0, uHslShifts[2], sumS, sumW);
            accumHslBand2D(hueDeg, 120.0, 52.0, uHslShifts[3], sumS, sumW);
            accumHslBand2D(hueDeg, 180.0, 52.0, uHslShifts[4], sumS, sumW);
            accumHslBand2D(hueDeg, 220.0, 52.0, uHslShifts[5], sumS, sumW);
            accumHslBand2D(hueDeg, 270.0, 52.0, uHslShifts[6], sumS, sumW);
            accumHslBand2D(hueDeg, 320.0, 52.0, uHslShifts[7], sumS, sumW);
            vec3 avg = sumS / max(sumW, 1.0);
            float satMask = smoothstep(0.03, 0.18, sat);
            float newHue = mod(hueDeg + avg.x * 28.0 * satMask + 360.0, 360.0);
            float newSat = clamp(sat * (1.0 + avg.y * 0.85 * satMask), 0.0, 1.0);
            float newLum = clamp(lum + avg.z * 0.25 * satMask, 0.0, 1.0);
            return hslToRgb2D(newHue, newSat, newLum);
        }

        vec3 applyLut3D(vec3 color, sampler2D lutTex, float lutSize, vec3 dMin, vec3 dMax) {
            vec3 span = max(dMax - dMin, vec3(0.000001));
            vec3 c = clamp((color - dMin) / span, 0.0, 1.0);
            float maxIdx = lutSize - 1.0;
            float blueSlice = c.b * maxIdx;
            float slice0 = floor(blueSlice);
            float slice1 = min(slice0 + 1.0, maxIdx);
            float fracB = blueSlice - slice0;

            float atlasW = lutSize * lutSize;
            float rCoord = 0.5 + c.r * maxIdx;
            float u0 = (slice0 * lutSize + rCoord) / atlasW;
            float u1 = (slice1 * lutSize + rCoord) / atlasW;
            float v = (0.5 + c.g * maxIdx) / lutSize;

            vec3 low = texture2D(lutTex, vec2(u0, v)).rgb;
            vec3 high = texture2D(lutTex, vec2(u1, v)).rgb;
            return mix(low, high, fracB);
        }

        // Pixel-accurate trig-free hash in highp (no square block tiling)
        float finePixelHash(vec2 coord, float seed) {
            vec3 p3 = fract(vec3(coord.xyx + seed * 17.0) * 0.1031);
            p3 += dot(p3, p3.yzx + 33.33);
            return fract((p3.x + p3.y) * p3.z);
        }

        vec2 distortUv(vec2 uv, float amount) {
            if (abs(amount) <= 0.001) return uv;
            vec2 centered = uv - 0.5;
            float r2 = dot(centered, centered);
            return centered * (1.0 + amount * r2 * 2.4) + 0.5;
        }

        vec3 applyColorGrade(vec3 src, vec3 blurSample, vec2 screenUv, vec2 refCoord) {
            vec3 color = src;

            if (uSharpness > 0.001) {
                color = mix(color, color + (color - blurSample) * 1.4, uSharpness);
            }
            if (uBloom > 0.001 || uHalation > 0.001) {
                // Blend bloom & halation in approximate linear light (c^2 -> add -> sqrt)
                // for natural photographic highlight roll-off without muddy midtones.
                // Uses quarter-res separable Gaussian FBO texture when available; falls back
                // to the 4-tap box blur sample if glow FBO allocation failed.
                vec3 linBase = max(color, vec3(0.0));
                linBase *= linBase;
                if (uUseGlowTexture > 0.5) {
                    vec4 glowSample = texture2D(uGlowTexture, screenUv);
                    if (uBloom > 0.001) {
                        vec3 gRgb = max(glowSample.rgb, vec3(0.0));
                        linBase += (gRgb * gRgb) * uBloom * 0.65;
                    }
                    if (uHalation > 0.001) {
                        linBase += uHalationTint * glowSample.a * uHalation * 0.55;
                    }
                } else {
                    vec3 linBlur = max(blurSample, vec3(0.0));
                    linBlur *= linBlur;
                    float blurLum = dot(clamp(blurSample, 0.0, 1.0), vec3(0.2126, 0.7152, 0.0722));
                    if (uBloom > 0.001) {
                        float glowMask = smoothstep(0.32, 0.95, blurLum);
                        linBase += linBlur * glowMask * uBloom * 0.65;
                    }
                    if (uHalation > 0.001) {
                        float hMask = smoothstep(0.62, 0.98, blurLum);
                        linBase += uHalationTint * hMask * uHalation * 0.55;
                    }
                }
                color = sqrt(max(linBase, vec3(0.0)));
            }

            color *= exp2(uExposure);
            color += vec3(uBrightness * 0.35);

            float lumBase = dot(clamp(color, 0.0, 1.0), vec3(0.2126, 0.7152, 0.0722));
            float shadowMask = 1.0 - smoothstep(0.0, 0.55, lumBase);
            float highMask = smoothstep(0.45, 1.0, lumBase);
            color += vec3(uShadows * 0.24 * shadowMask + uHighlights * 0.24 * highMask);

            if (abs(uWhites) > 0.001 || abs(uBlacks) > 0.001) {
                float lumWb = dot(clamp(color, 0.0, 1.0), vec3(0.2126, 0.7152, 0.0722));
                float whiteMask = smoothstep(0.55, 1.0, lumWb);
                float blackMask = 1.0 - smoothstep(0.0, 0.35, lumWb);
                color += vec3(uWhites * 0.28 * whiteMask + uBlacks * 0.28 * blackMask);
            }

            color.r += uTemperature * 0.095 + uTint * 0.03;
            color.g -= uTint * 0.055;
            color.b -= uTemperature * 0.095 - uTint * 0.03;

            color = (color - 0.5) * uContrast + 0.5;
            if (uCurveContrast > 0.001) {
                vec3 cClamp = clamp(color, 0.0, 1.0);
                vec3 sCurve = cClamp * cClamp * (3.0 - 2.0 * cClamp);
                color = mix(color, sCurve, uCurveContrast);
            }
            if (uUseCurveTexture > 0.5) {
                color = applyCurveLut2D(color, uCurveTexture);
            }

            float lum = dot(clamp(color, 0.0, 1.0), vec3(0.2126, 0.7152, 0.0722));
            float sWeight = 1.0 - smoothstep(0.0, 0.55, lum);
            float hWeight = smoothstep(0.45, 1.0, lum);
            color += uShadowTint * sWeight * 0.22;
            color += uHighlightTint * hWeight * 0.22;

            if (uUseGrading > 0.5) {
                float lumG = dot(clamp(color, 0.0, 1.0), vec3(0.2126, 0.7152, 0.0722));
                float pivot = clamp(0.5 - uGradeBalance * 0.25, 0.2, 0.8);
                float spread = 0.18 + clamp(uGradeBlending, 0.0, 1.0) * 0.34;
                float gs = 1.0 - smoothstep(clamp(pivot - spread, 0.0, 1.0), pivot, lumG);
                float gh = smoothstep(pivot, clamp(pivot + spread, 0.0, 1.0), lumG);
                float gm = max(0.0, 1.0 - gs - gh);
                float gLumShift = (uGradeLum.x * gs + uGradeLum.y * gm + uGradeLum.z * gh) * 0.18;
                color += (uGradeShadowTint * gs + uGradeMidTint * gm + uGradeHighTint * gh) * 0.22 + vec3(gLumShift);
            }

            color = color * (1.0 - uFade) + vec3(uFade * 0.90);

            float gradedLum = dot(clamp(color, 0.0, 1.0), vec3(0.2126, 0.7152, 0.0722));
            color = mix(vec3(gradedLum), color, uSaturation);
            if (abs(uVibrance) > 0.001) {
                float vMax = max(color.r, max(color.g, color.b));
                float vMin = min(color.r, min(color.g, color.b));
                float chroma = clamp(vMax - vMin, 0.0, 1.0);
                float skinProtect = (color.r > color.g && color.g > color.b) ? 0.65 : 1.0;
                float vAmt = uVibrance * (1.0 - chroma) * skinProtect;
                float vLum = dot(clamp(color, 0.0, 1.0), vec3(0.2126, 0.7152, 0.0722));
                color = mix(vec3(vLum), color, max(0.0, 1.0 + vAmt));
            }
            if (uUseHslMixer > 0.5) {
                color = applyHslMixer2D(color);
            }
            if (uMonoMix > 0.001) {
                vec3 mono = vec3((gradedLum - 0.5) * 1.06 + 0.5);
                color = mix(color, mono, uMonoMix);
            }
            if (uLutIntensity > 0.001) {
                vec3 lutColor = applyLut3D(color, uLutTexture, uLutSize, uLutDomainMin, uLutDomainMax);
                color = mix(clamp(color, 0.0, 1.0), lutColor, uLutIntensity);
            }

            if (uLightLeak > 0.001) {
                float edgeLeft = exp(-distance(screenUv, vec2(0.04, 0.22)) * 2.5);
                float edgeRight = exp(-distance(screenUv, vec2(0.96, 0.78)) * 3.0);
                vec3 leakColor = vec3(1.0, 0.42, 0.14) * edgeLeft + vec3(0.95, 0.24, 0.36) * edgeRight * 0.65;
                color += leakColor * uLightLeak * 0.55;
            }
            if (uScanline > 0.001) {
                float band = sin(refCoord.y * 1.57) * 0.5 + 0.5;
                color *= 1.0 - (band * uScanline * 0.14);
            }
            if (uVignette > 0.001) {
                vec2 dist = screenUv - vec2(0.5, 0.5);
                float vig = smoothstep(0.32, 0.90, length(dist) * 1.25);
                color *= 1.0 - (vig * uVignette);
            }
            if (uGrain > 0.001) {
                float noise;
                vec3 grainVec;
                if (uUseGrainTexture > 0.5) {
                    vec2 gUv = screenUv * uGrainScale;
                    noise = (texture2D(uGrainTexture, gUv).r - 0.5) * 2.0;
                    grainVec = vec3(noise);
                    if (uGrainColor > 0.001) {
                        float nR = (texture2D(uGrainTexture, gUv + vec2(0.37, 0.17)).r - 0.5) * 2.0;
                        float nB = (texture2D(uGrainTexture, gUv + vec2(0.71, 0.53)).r - 0.5) * 2.0;
                        grainVec = mix(grainVec, vec3(nR, noise, nB), uGrainColor * 0.65);
                    }
                } else {
                    noise = (finePixelHash(floor(refCoord * 1.333), uTimeSeed) - 0.5) * 2.0;
                    grainVec = vec3(noise);
                }
                float midWeight = 0.45 + 0.55 * (1.0 - abs(gradedLum - 0.5) * 2.0);
                color += grainVec * (uGrain * 0.75 * midWeight);
            }
            if (uDust > 0.001) {
                // Organic soft-edged analog dust specks (cell-jittered radial falloff)
                vec2 dustGrid = refCoord * 0.18;
                vec2 cellId = floor(dustGrid);
                vec2 cellUv = fract(dustGrid);
                float spawn = finePixelHash(cellId, uTimeSeed + 3.1);
                if (spawn > 0.986) {
                    vec2 center = vec2(
                        0.25 + 0.5 * finePixelHash(cellId + 11.7, uTimeSeed + 1.3),
                        0.25 + 0.5 * finePixelHash(cellId + 23.3, uTimeSeed + 5.7)
                    );
                    float radius = mix(0.09, 0.24, finePixelHash(cellId + 7.1, uTimeSeed + 9.2));
                    float speck = 1.0 - smoothstep(radius * 0.25, radius, length(cellUv - center));
                    color = mix(color, vec3(0.93, 0.90, 0.84), speck * uDust * 0.58);
                }
            }
            if (uScratches > 0.001) {
                // Broken, subtly drifting vertical celluloid scratches (not full-height solid stripes)
                float drift = sin(refCoord.y * 0.011 + uTimeSeed * 2.1) * 1.6;
                float colId = floor((refCoord.x + drift) * 0.55);
                float colActive = step(0.992, finePixelHash(vec2(colId, 7.0), uTimeSeed));
                float segMask = smoothstep(0.38, 0.86, finePixelHash(vec2(colId, floor(refCoord.y * 0.007)), uTimeSeed + 4.4));
                float fadeBand = 0.5 + 0.5 * sin(refCoord.y * 0.023 + colId * 3.1);
                color += vec3(colActive * segMask * fadeBand * uScratches * 0.24);
            }

            return clamp(color, 0.0, 1.0);
        }

        void main() {
            if (uIntensity <= 0.001) {
                gl_FragColor = texture2D(uTexture, vTexCoord);
                return;
            }

            vec2 baseUv = distortUv(vTexCoord, uLensDistortion);
            vec4 texel = texture2D(uTexture, clamp(baseUv, 0.0, 1.0));

            float shortDim = max(1.0, min(uImageSize.x, uImageSize.y));
            vec2 refAspect = uImageSize / shortDim;
            vec2 refCoord = vScreenCoord * refAspect * 1080.0;
            vec2 refTexel = vec2(shortDim / (uImageSize.x * 1080.0), shortDim / (uImageSize.y * 1080.0));

            vec3 sampled = texel.rgb;
            if (uChromatic > 0.001) {
                vec2 dir = (vScreenCoord - 0.5) * uChromatic * 0.011;
                sampled.r = texture2D(uTexture, clamp(baseUv + dir, 0.0, 1.0)).r;
                sampled.b = texture2D(uTexture, clamp(baseUv - dir, 0.0, 1.0)).b;
            }

            vec3 blurSample = sampled;
            if ((uBloom > 0.001 && uUseGlowTexture <= 0.5) ||
                (uHalation > 0.001 && uUseGlowTexture <= 0.5) ||
                uSharpness > 0.001
            ) {
                vec2 off = refTexel * (2.5 + uBloom * 4.5);
                vec3 s1 = texture2D(uTexture, clamp(baseUv + vec2(off.x, off.y), 0.0, 1.0)).rgb;
                vec3 s2 = texture2D(uTexture, clamp(baseUv + vec2(-off.x, off.y), 0.0, 1.0)).rgb;
                vec3 s3 = texture2D(uTexture, clamp(baseUv + vec2(off.x, -off.y), 0.0, 1.0)).rgb;
                vec3 s4 = texture2D(uTexture, clamp(baseUv + vec2(-off.x, -off.y), 0.0, 1.0)).rgb;
                blurSample = (s1 + s2 + s3 + s4) * 0.25;
            }

            vec3 graded = applyColorGrade(sampled, blurSample, vScreenCoord, refCoord);
            gl_FragColor = vec4(mix(texel.rgb, graded, uIntensity), texel.a);
        }
    """.trimIndent()

    fun compileProgram(vertexSource: String, fragmentSource: String): Int {
        val vertexShader = compileShader(GLES20.GL_VERTEX_SHADER, vertexSource)
        val fragmentShader = compileShader(GLES20.GL_FRAGMENT_SHADER, fragmentSource)
        val program = GLES20.glCreateProgram()
        check(program != 0) { "Failed to create OpenGL program." }
        GLES20.glAttachShader(program, vertexShader)
        GLES20.glAttachShader(program, fragmentShader)
        GLES20.glLinkProgram(program)

        val linkStatus = IntArray(1)
        GLES20.glGetProgramiv(program, GLES20.GL_LINK_STATUS, linkStatus, 0)
        GLES20.glDeleteShader(vertexShader)
        GLES20.glDeleteShader(fragmentShader)
        if (linkStatus[0] != GLES20.GL_TRUE) {
            val log = GLES20.glGetProgramInfoLog(program)
            GLES20.glDeleteProgram(program)
            throw IllegalStateException("OpenGL program link failed: $log")
        }
        return program
    }

    private fun compileShader(type: Int, source: String): Int {
        val shader = GLES20.glCreateShader(type)
        check(shader != 0) { "Failed to create OpenGL shader type $type." }
        GLES20.glShaderSource(shader, source)
        GLES20.glCompileShader(shader)
        val status = IntArray(1)
        GLES20.glGetShaderiv(shader, GLES20.GL_COMPILE_STATUS, status, 0)
        if (status[0] != GLES20.GL_TRUE) {
            val log = GLES20.glGetShaderInfoLog(shader)
            GLES20.glDeleteShader(shader)
            throw IllegalStateException("OpenGL shader compile failed: $log")
        }
        return shader
    }
}
