package vpiso;

import viewpoint.platform.GlProgram;
import viewpoint.render.SceneData;

/**
 * Clean-room 3D volumetric cloud-break sunbeams (crepuscular rays) shared by classic
 * and 3D isometric modes. Reuses NativeCloudShadows' drifting cumulus cloud field
 * (unit 140 / Gl.UNIT_ADDON_0) with zero extra texture units or extra render passes,
 * locking light shafts 1:1 to sunlit openings between moving cloud shadows.
 */
public final class NativeSunbeams {
    public static final String GLSL = """
        #ifndef VP_ISOMETRIC_SUNBEAM_HELPERS
        #define VP_ISOMETRIC_SUNBEAM_HELPERS
        uniform int vpIsoSunbeamsOn;
        uniform vec4 vpIsoSunbeamColor;
        uniform vec4 vpIsoSunbeamRight;
        uniform vec4 vpIsoSunbeamUp;

        vec3 vpIsoSunbeam(vec3 pos, vec3 toEye, float outdoors, float groundLit) {
          if (vpIsoSunbeamsOn == 0 || vpIsoSunbeamColor.a <= 0.001 || outdoors <= 0.01) return vec3(0.0);
          float cover = vpIsoSunbeamRight.w;
          float jitter = fract(52.9829189 * fract(dot(gl_FragCoord.xy, vec2(0.06711056, 0.00583715))));
          float invEyeY = 1.0 / max(toEye.y, 0.35);
          const int STEPS = 6;
          const float MAX_H = 48.0;
          float accum = 0.0;
          float wSum = 0.0;
          float cloudDrive = smoothstep(0.08, 0.34, cover);
          float baseY = vpIsoCloudOrigin.y;
          float thresh = 1.0 - cover;
          for (int i = 0; i < STEPS; i++) {
            float t0 = (float(i) + jitter) / float(STEPS);
            float h = MAX_H * (0.14 * t0 + 0.86 * t0 * t0);
            vec3 p = pos + toEye * (h * invEyeY);

            // 2 taps: fast cumulus opening + warm silver-lining burst right along cloud breaks
            vec2 wXZ = -(vpIsoCloudOrigin.xz + p.xz);
            float lowH = (p.y + baseY) + vpIsoCloudParams.w;
            vec2 lowXZ = wXZ + vpIsoCloudProj * lowH;
            vec4 cb = texture(vpIsoCloudField, lowXZ * vpIsoCloudParams.z + vpIsoCloudDrift.xy);
            vec4 cm = texture(vpIsoCloudField, lowXZ * (vpIsoCloudParams.z * 2.65) + vpIsoCloudDrift.zw);
            float baseCov = smoothstep(thresh - 0.18, thresh + 0.22, cb.r);
            float rimErode = (1.0 - (cm.g * 0.64 + cb.a * 0.36)) * 0.44 * (1.0 - baseCov * 0.62);
            float cum = clamp((baseCov - rimErode) / 0.88, 0.0, 1.0);
            float open = 1.0 - cum;
            // Focus warm golden shafts along cumulus openings & silver-lined rims rather than washing out wide clear sky
            float rimBoost = 1.0 + 1.15 * smoothstep(0.06, 0.56, baseCov) * smoothstep(0.12, 0.72, open);
            float edgeFocus = mix(0.36, 1.32, smoothstep(0.04, 0.50, baseCov));
            float gap = mix(0.34, smoothstep(0.20, 0.80, open) * rimBoost * edgeFocus, cloudDrive);

            // 1 tap: broad, silky world-locked 3D sun-aligned light columns (crisp shafts, minimal flat haze floor)
            vec3 worldP = vec3(wXZ.x, p.y + baseY, wXZ.y);
            vec2 beamCoord = vec2(dot(worldP, vpIsoSunbeamRight.xyz), dot(worldP, vpIsoSunbeamUp.xyz));
            vec4 raySample = texture(vpIsoCloudField, vec2(beamCoord.x * 0.0066, beamCoord.y * 0.0046) + vpIsoCloudDrift.xy * 1.15);
            float shaftCol = smoothstep(0.32, 0.88, raySample.r * 0.58 + raySample.g * 0.42);
            float ray = gap * mix(0.04, 1.0, shaftCol * shaftCol * shaftCol);

            float altWeight = exp(-h * 0.048) * smoothstep(0.0, 2.5, h);
            accum += ray * altWeight;
            wSum += altWeight;
          }
          float shaft = wSum > 1.0e-5 ? (accum / wSum) : 0.0;
          float landing = mix(0.46, 1.24, clamp(groundLit, 0.0, 1.0));
          return vpIsoSunbeamColor.rgb * (vpIsoSunbeamColor.a * shaft * landing * clamp(outdoors, 0.0, 1.0));
        }
        #endif
        """;

    /** Immutable per-frame sunbeam state carried from capture thread to render thread. */
    public static final class State {
        public boolean active;
        public float intensity;
        public float colorR, colorG, colorB;
        public float rightX, rightY, rightZ;
        public float upX, upY, upZ;
        public float cover;

        public void copyFrom(State other) {
            active = other.active;
            intensity = other.intensity;
            colorR = other.colorR; colorG = other.colorG; colorB = other.colorB;
            rightX = other.rightX; rightY = other.rightY; rightZ = other.rightZ;
            upX = other.upX; upY = other.upY; upZ = other.upZ;
            cover = other.cover;
        }
    }

    /** Capture-thread snapshot builder synchronized with NativeCloudShadows' cloud cover. */
    public static void capture(SceneData scene, IsometricEffects effects, NativeCloudShadows.State cloudState,
                               boolean hdr3D, State out) {
        out.active = false;
        out.intensity = 0f;
        if (scene == null || effects == null || !effects.needsSunbeams()) return;
        float cover = cloudState != null && cloudState.fieldReady ? cloudState.cover : clamp01(scene.cloudCover);
        float intensity = computeIntensity(scene.sunY, scene.sunStrength, cover, scene.rain, scene.overcast,
                effects.sunbeamStrength(), hdr3D);
        if (intensity <= 0.001f) return;

        // World-space sun vector (scene X and Z are negated relative to PZ world X and Y).
        float wx = -scene.sunX, wy = scene.sunY, wz = -scene.sunZ;
        float wLen = (float) Math.sqrt(wx * wx + wy * wy + wz * wz);
        if (wLen < 1e-4f) return;
        wx /= wLen; wy /= wLen; wz /= wLen;

        // Orthonormal basis perpendicular to worldSun: right = normalize(cross((0,1,0), worldSun)).
        float rx = wz, ry = 0f, rz = -wx;
        float rLen = (float) Math.sqrt(rx * rx + rz * rz);
        if (rLen < 1e-4f) {
            rx = 1f; ry = 0f; rz = 0f;
        } else {
            rx /= rLen; rz /= rLen;
        }
        // up = cross(worldSun, right)
        float ux = wy * rz - wz * ry;
        float uy = wz * rx - wx * rz;
        float uz = wx * ry - wy * rx;

        // Warm golden-hour Mie scattering tint blended with Viewpoint's actual sun color.
        float golden = 1f - smoothstep(0.18f, 0.62f, wy);
        float sunR = clamp(scene.sunR, 0.4f, 1.8f);
        float sunG = clamp(scene.sunG, 0.35f, 1.8f);
        float sunB = clamp(scene.sunB, 0.25f, 1.8f);
        float sunMax = Math.max(sunR, Math.max(sunG, sunB));
        if (sunMax > 1e-4f) { sunR /= sunMax; sunG /= sunMax; sunB /= sunMax; }
        float tintR = 1.00f;
        float tintG = 0.90f - 0.16f * golden;
        float tintB = 0.70f - 0.30f * golden;

        out.active = true;
        out.intensity = intensity;
        out.colorR = sunR * 0.45f + tintR * 0.55f;
        out.colorG = sunG * 0.45f + tintG * 0.55f;
        out.colorB = sunB * 0.45f + tintB * 0.55f;
        out.rightX = rx; out.rightY = ry; out.rightZ = rz;
        out.upX = ux; out.upY = uy; out.upZ = uz;
        out.cover = cover;
    }

    /** Fallback render-thread builder when a caller supplies SceneData directly. */
    public static State resolveForRender(SceneData scene, IsometricEffects effects, NativeCloudShadows.State cloudState,
                                         boolean hdr3D, State scratch) {
        capture(scene, effects, cloudState, hdr3D, scratch);
        return scratch;
    }

    /** Uploads all sunbeam uniforms to the currently bound program. */
    public static void applyUniforms(GlProgram program, State state) {
        boolean on = state != null && state.active && state.intensity > 0.001f;
        if (program.has("vpIsoSunbeamsOn")) program.setInt("vpIsoSunbeamsOn", on ? 1 : 0);
        if (program.has("vpIsoSunbeamColor")) {
            if (on) program.set("vpIsoSunbeamColor", state.colorR, state.colorG, state.colorB, state.intensity);
            else program.set("vpIsoSunbeamColor", 0f, 0f, 0f, 0f);
        }
        if (on) {
            if (program.has("vpIsoSunbeamRight"))
                program.set("vpIsoSunbeamRight", state.rightX, state.rightY, state.rightZ, state.cover);
            if (program.has("vpIsoSunbeamUp"))
                program.set("vpIsoSunbeamUp", state.upX, state.upY, state.upZ, 1f);
        }
    }

    /** Pure intensity curve for unit testing and runtime shading. */
    public static float computeIntensity(float sunY, float sunStrength, float cloudCover,
                                         float rain, float overcast, float userStrength, boolean hdr3D) {
        if (!(userStrength > 0f) || !(sunStrength > 0.04f) || !(sunY > 0.04f)) return 0f;
        float sunFade = smoothstep(0.04f, 0.14f, sunStrength) * smoothstep(0.04f, 0.13f, sunY);
        // Strongest during golden morning/afternoon angles; gentler at overhead noon.
        float angleProfile = 1.0f - 0.36f * smoothstep(0.58f, 0.92f, sunY);
        // Dramatic shafts when clouds break (0.20..0.75); delicate rays on clear days; muted in solid storms.
        float cloudBoost = 0.42f + 0.58f * smoothstep(0.08f, 0.34f, cloudCover);
        float overcastMute = 1.0f - 0.72f * smoothstep(0.84f, 1.0f, Math.max(cloudCover, overcast));
        float rainMute = 1.0f - 0.78f * smoothstep(0.35f, 0.90f, rain);
        float scale = hdr3D ? 0.30f : 0.20f;
        return clamp01(userStrength) * scale * sunFade * angleProfile * cloudBoost * overcastMute * rainMute;
    }

    private static float clamp(float v, float lo, float hi) {
        return Float.isFinite(v) ? Math.max(lo, Math.min(hi, v)) : lo;
    }
    private static float clamp01(float v) { return clamp(v, 0f, 1f); }
    private static float smoothstep(float a, float b, float x) {
        float t = clamp01((x - a) / (b - a));
        return t * t * (3f - 2f * t);
    }

    private NativeSunbeams() {}
}
