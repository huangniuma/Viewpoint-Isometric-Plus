package vpiso;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.nio.ByteBuffer;
import java.util.Arrays;
import org.lwjgl.BufferUtils;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL13;
import org.lwjgl.opengl.GL15;
import org.lwjgl.opengl.GL21;
import org.lwjgl.opengl.GL33;
import viewpoint.platform.GlProgram;
import viewpoint.render.SceneData;

/**
 * Clean-room volumetric two-deck drifting cloud shadow field shared by classic and 3D isometric modes.
 * Uses a single seamless 512x512 RGBA8 field (1 MiB VRAM, unit 140 / Gl.UNIT_ADDON_0):
 *   R = domain-warped Perlin-Worley cumulus macro body (cauliflower clusters + clean sky clearings)
 *   G = wind-sheared Worley billow & edge-erosion puffs (clouds continuously morph as they drift)
 *   B = high-altitude fibrous cirrus / altocumulus veil (1.9x deck height parallax)
 *   A = high-frequency curl & optical micro-detail (wispy cloud edges + anisotropic sunbeam shafts)
 * Automatically yields when PZ Optimization's own cloud shadows are active on the classic composite.
 */
public final class NativeCloudShadows {
    /** Dedicated texture unit (Viewpoint Gl.UNIT_ADDON_0), distinct from NativeViewData (142). */
    public static final int UNIT = 140;
    public static final int FIELD_SIZE = 512;
    private static final float WORLD_PERIOD = 440f;
    private static final float CLOUD_DECK_HEIGHT = 165f;
    private static final float MAX_CLOUD_OPACITY = 0.76f;
    private static final long FIELD_SEED = 0x3A5F9C217E4B8D13L;

    public static final String GLSL = """
        #ifndef VP_ISOMETRIC_CLOUD_HELPERS
        #define VP_ISOMETRIC_CLOUD_HELPERS
        uniform int vpIsoCloudShadowsOn;
        uniform sampler2D vpIsoCloudField;
        uniform vec4 vpIsoCloudParams;
        uniform vec4 vpIsoCloudDrift;
        uniform vec4 vpIsoCloudHigh;
        uniform vec2 vpIsoCloudProj;
        uniform vec3 vpIsoCloudOrigin;

        vec2 vpIsoCloudSample(vec3 pos) {
          float cover = vpIsoCloudParams.x;
          if (cover <= 0.01) return vec2(0.0);
          vec2 worldXZ = -(vpIsoCloudOrigin.xz + pos.xz);
          float baseY = pos.y + vpIsoCloudOrigin.y;

          // 1. Low puffy cumulus deck (~165 tiles)
          float lowH = baseY + vpIsoCloudParams.w;
          vec2 lowXZ = worldXZ + vpIsoCloudProj * lowH;
          vec4 cBase = texture(vpIsoCloudField, lowXZ * vpIsoCloudParams.z + vpIsoCloudDrift.xy);

          // 2. Wind-sheared Worley cauliflower morph layer (organic billowing & dissolving edges)
          vec4 cMorph = texture(vpIsoCloudField, lowXZ * (vpIsoCloudParams.z * 2.65) + vpIsoCloudDrift.zw);

          // Penumbra softens naturally at low golden-hour sun elevation and tightens near midday
          float sunEl = vpIsoCloudHigh.z;
          float penumbra = mix(0.28, 0.16, smoothstep(0.10, 0.68, sunEl)) * mix(1.12, 0.78, cover);
          float thresh = 1.0 - cover;

          float baseCov = smoothstep(thresh - penumbra, thresh + penumbra * 1.25, cBase.r);
          float billow = cMorph.g * 0.64 + cBase.a * 0.36;
          // Cauliflower edge erosion: delicate wispy puffs on the rim, sculptural relief inside the body
          float rimErode = (1.0 - billow) * 0.44 * (1.0 - baseCov * 0.62);
          float cumulus = clamp((baseCov - rimErode) / 0.88, 0.0, 1.0);
          // Beer-Lambert optical thickness: translucent fringes, billowing domes, deep dense cores
          float dome = max(smoothstep(thresh, min(0.98, thresh + 0.42), cBase.r),
                           smoothstep(0.75, 0.98, cover) * 0.78);
          float thickness = cumulus * (0.48 + 0.34 * billow + 0.38 * dome);
          float opticalCumulus = clamp(1.0 - exp(-2.15 * thickness * (0.65 + 0.55 * thickness)), 0.0, 1.0);

          // 3. High-altitude fibrous cirrus/altocumulus veil (~1.9x deck height parallax)
          float highH = baseY + vpIsoCloudParams.w * 1.9;
          vec2 highXZ = worldXZ + vpIsoCloudProj * highH;
          float cirrusRaw = texture(vpIsoCloudField, highXZ * (vpIsoCloudParams.z * 0.72) + vpIsoCloudHigh.xy).b;
          float cirrus = smoothstep(0.48 - cover * 0.24, 0.92 - cover * 0.12, cirrusRaw) * vpIsoCloudHigh.w;

          float totalDensity = 1.0 - (1.0 - opticalCumulus) * (1.0 - cirrus * 0.36);
          return vec2(totalDensity, opticalCumulus);
        }

        float vpIsoCloudDensity(vec3 pos) {
          return vpIsoCloudSample(pos).x;
        }

        float vpIsoCloudFactor(vec3 pos) {
          if (vpIsoCloudShadowsOn == 0 || vpIsoCloudParams.y <= 0.001) return 1.0;
          return 1.0 - vpIsoCloudParams.y * vpIsoCloudSample(pos).x;
        }
        #endif
        """;

    /** Immutable per-frame cloud state carried from capture thread to render thread. */
    public static final class State {
        public boolean active;
        public boolean fieldReady;
        public float cover;
        public float opacity;
        public float invPeriod = 1f / WORLD_PERIOD;
        public float deckHeight = CLOUD_DECK_HEIGHT;
        public float baseDriftX, baseDriftZ;
        public float detailDriftX, detailDriftZ;
        public float highDriftX, highDriftZ;
        public float sunElevation = 0.6f;
        public float cirrusWeight = 0.45f;
        public float projX, projZ;
        public float originX, originY, originZ;

        public void copyFrom(State other) {
            active = other.active;
            fieldReady = other.fieldReady;
            cover = other.cover;
            opacity = other.opacity;
            invPeriod = other.invPeriod;
            deckHeight = other.deckHeight;
            baseDriftX = other.baseDriftX;
            baseDriftZ = other.baseDriftZ;
            detailDriftX = other.detailDriftX;
            detailDriftZ = other.detailDriftZ;
            highDriftX = other.highDriftX;
            highDriftZ = other.highDriftZ;
            sunElevation = other.sunElevation;
            cirrusWeight = other.cirrusWeight;
            projX = other.projX;
            projZ = other.projZ;
            originX = other.originX;
            originY = other.originY;
            originZ = other.originZ;
        }
    }

    private static final State LIVE = new State();
    private static double driftX, driftZ, detailX, detailZ, highX, highZ;
    private static double lastWorldHours = Double.NaN;
    private static float smoothedProjX, smoothedProjZ;
    private static boolean projInitialized;

    private static volatile byte[] fieldBytes;
    private static volatile boolean fieldStarting;
    private static int textureId;

    // Optional reflective detection of PZ Optimization's own cloud-shadow pass in classic mode.
    private static volatile int pzoProbeState; // 0=unchecked, 1=present, -1=absent
    private static Method pzoCloudEnabled;
    private static Field pzoCloudCover, pzoCloudStrength;

    /** Kick off off-thread seamless 512x512 RGBA8 cloud field synthesis without stalling startup. */
    public static void prefetch() {
        if (fieldBytes != null || fieldStarting) return;
        fieldStarting = true;
        Thread worker = new Thread(() -> {
            if (fieldBytes == null) fieldBytes = buildCloudField(FIELD_SIZE, FIELD_SEED);
        }, "VPISO cloud field");
        worker.setDaemon(true);
        worker.start();
    }

    public static void newSession() {
        lastWorldHours = Double.NaN;
        projInitialized = false;
        pzoProbeState = 0;
        LIVE.active = false;
        LIVE.fieldReady = false;
        LIVE.opacity = 0f;
    }

    /** True only when PZ Optimization's own classic cloud shadows are actively shading chunks. */
    public static boolean pzoCloudShadowsActive() {
        int state = pzoProbeState;
        if (state == -1) return false;
        if (state == 0) {
            try {
                Class<?> cls = Class.forName("pzopt.CloudShadow", false, NativeCloudShadows.class.getClassLoader());
                Method enabled = cls.getDeclaredMethod("enabled");
                enabled.setAccessible(true);
                Field cover = cls.getDeclaredField("cover");
                cover.setAccessible(true);
                Field strength = cls.getDeclaredField("strength");
                strength.setAccessible(true);
                pzoCloudEnabled = enabled;
                pzoCloudCover = cover;
                pzoCloudStrength = strength;
                pzoProbeState = 1;
            } catch (Throwable absent) {
                pzoProbeState = -1;
                return false;
            }
        }
        try {
            if (!Boolean.TRUE.equals(pzoCloudEnabled.invoke(null))) return false;
            return pzoCloudCover.getFloat(null) > 0.01f && pzoCloudStrength.getFloat(null) > 0.004f;
        } catch (Throwable ignored) {
            return false;
        }
    }

    /** Suppress PZ's blurry full-screen cloud quads when world-projected classic cloud shadows run. */
    public static boolean suppressStockCloudLayer() {
        if (!Main.compatible || !IsometricBridge.nativeGroundActive()) return false;
        IsometricEffects effects = IsometricControls.effects();
        if (!effects.needsCloudShadows()) return false;
        return !pzoCloudShadowsActive();
    }

    /** Advances drift on the game/capture thread and fills an immutable per-frame snapshot. */
    public static void capture(SceneData scene, IsometricEffects effects, boolean classicMode, State out) {
        out.active = false;
        out.fieldReady = false;
        out.opacity = 0f;
        if (scene == null || effects == null) return;
        boolean wantsClouds = effects.needsCloudShadows() && !(classicMode && pzoCloudShadowsActive());
        boolean wantsBeams = effects.needsSunbeams();
        if (!wantsClouds && !wantsBeams) return;
        prefetch();

        float cover = readCloudCover(scene);
        float strength = wantsClouds ? clamp01(effects.cloudShadowStrength()) : 0f;
        float opacity = wantsClouds ? computeOpacity(cover, strength, scene.sunStrength) : 0f;
        float sunEl = clamp01(scene.sunY);
        float cirrus = 0.28f + 0.42f * (1f - smoothstep(0.65f, 0.95f, cover)) * (1f - 0.5f * clamp01(scene.rain));

        advanceDrift(scene);
        updateProjection(scene);

        out.active = wantsClouds && opacity > 0.001f;
        out.fieldReady = true;
        out.cover = cover;
        out.opacity = opacity;
        out.invPeriod = 1f / WORLD_PERIOD;
        out.deckHeight = CLOUD_DECK_HEIGHT;
        out.baseDriftX = (float) driftX;
        out.baseDriftZ = (float) driftZ;
        out.detailDriftX = (float) detailX;
        out.detailDriftZ = (float) detailZ;
        out.highDriftX = (float) highX;
        out.highDriftZ = (float) highZ;
        out.sunElevation = sunEl;
        out.cirrusWeight = cirrus;
        out.projX = smoothedProjX;
        out.projZ = smoothedProjZ;
        out.originX = (float) scene.originX;
        out.originY = (float) scene.originY;
        out.originZ = (float) scene.originZ;
        LIVE.copyFrom(out);
    }

    /** Fallback state builder for render-thread/offline callers that supply SceneData directly. */
    public static State resolveForRender(SceneData scene, IsometricEffects effects, boolean classicMode, State scratch) {
        if (scene == null || effects == null) {
            scratch.active = false;
            scratch.fieldReady = false;
            scratch.opacity = 0f;
            return scratch;
        }
        boolean wantsClouds = effects.needsCloudShadows() && !(classicMode && pzoCloudShadowsActive());
        boolean wantsBeams = effects.needsSunbeams();
        if (!wantsClouds && !wantsBeams) {
            scratch.active = false;
            scratch.fieldReady = false;
            scratch.opacity = 0f;
            return scratch;
        }
        float cover = Math.max(LIVE.cover, clamp01(scene.cloudCover));
        float opacity = wantsClouds ? computeOpacity(cover, clamp01(effects.cloudShadowStrength()), scene.sunStrength) : 0f;
        scratch.copyFrom(LIVE);
        scratch.cover = cover;
        scratch.opacity = opacity;
        scratch.active = wantsClouds && opacity > 0.001f;
        scratch.fieldReady = true;
        scratch.invPeriod = 1f / WORLD_PERIOD;
        scratch.deckHeight = CLOUD_DECK_HEIGHT;
        scratch.sunElevation = clamp01(scene.sunY);
        scratch.cirrusWeight = 0.28f + 0.42f * (1f - smoothstep(0.65f, 0.95f, cover));
        scratch.originX = (float) scene.originX;
        scratch.originY = (float) scene.originY;
        scratch.originZ = (float) scene.originZ;
        if (!projInitialized) {
            float invY = 1f / Math.max(scene.sunY, 0.25f);
            scratch.projX = -scene.sunX * invY;
            scratch.projZ = -scene.sunZ * invY;
        }
        return scratch;
    }

    /** Render-thread only: ensures the seamless 512x512 RGBA8 field texture is uploaded. */
    public static int ensureTexture() {
        if (textureId != 0) return textureId;
        byte[] data = fieldBytes;
        if (data == null) {
            data = buildCloudField(FIELD_SIZE, FIELD_SEED);
            fieldBytes = data;
        }
        ByteBuffer buf = BufferUtils.createByteBuffer(data.length);
        buf.put(data).flip();
        int active = GL11.glGetInteger(GL13.GL_ACTIVE_TEXTURE);
        int unpack = GL11.glGetInteger(GL21.GL_PIXEL_UNPACK_BUFFER_BINDING);
        GL11.glPushClientAttrib(GL11.GL_CLIENT_PIXEL_STORE_BIT);
        try {
            GL15.glBindBuffer(GL21.GL_PIXEL_UNPACK_BUFFER, 0);
            GL11.glPixelStorei(GL11.GL_UNPACK_ALIGNMENT, 1);
            GL11.glPixelStorei(GL11.GL_UNPACK_ROW_LENGTH, 0);
            GL11.glPixelStorei(GL11.GL_UNPACK_SKIP_ROWS, 0);
            GL11.glPixelStorei(GL11.GL_UNPACK_SKIP_PIXELS, 0);
            GL13.glActiveTexture(GL13.GL_TEXTURE0 + UNIT);
            int prevTex = GL11.glGetInteger(GL11.GL_TEXTURE_BINDING_2D);
            int tex = GL11.glGenTextures();
            GL11.glBindTexture(GL11.GL_TEXTURE_2D, tex);
            GL11.glTexImage2D(GL11.GL_TEXTURE_2D, 0, GL11.GL_RGBA8, FIELD_SIZE, FIELD_SIZE, 0,
                    GL11.GL_RGBA, GL11.GL_UNSIGNED_BYTE, buf);
            GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_MIN_FILTER, GL11.GL_LINEAR);
            GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_MAG_FILTER, GL11.GL_LINEAR);
            GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_WRAP_S, GL11.GL_REPEAT);
            GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_WRAP_T, GL11.GL_REPEAT);
            GL11.glBindTexture(GL11.GL_TEXTURE_2D, prevTex);
            textureId = tex;
            return tex;
        } finally {
            GL11.glPopClientAttrib();
            GL15.glBindBuffer(GL21.GL_PIXEL_UNPACK_BUFFER, unpack);
            GL13.glActiveTexture(active);
        }
    }

    /** Render-thread only: binds the cloud field texture onto UNIT (caller owns UNIT binding restore). */
    public static void bind() {
        int tex = ensureTexture();
        GL13.glActiveTexture(GL13.GL_TEXTURE0 + UNIT);
        GL33.glBindSampler(UNIT, 0);
        GL11.glBindTexture(GL11.GL_TEXTURE_2D, tex);
        GL13.glActiveTexture(GL13.GL_TEXTURE0);
    }

    /** Uploads all cloud-shadow uniforms to the currently bound program. */
    public static void applyUniforms(GlProgram program, State state) {
        if (program.has("vpIsoCloudField")) program.setInt("vpIsoCloudField", UNIT);
        boolean on = state != null && state.active && state.opacity > 0.001f;
        boolean uploadField = on || (state != null && state.fieldReady);
        if (program.has("vpIsoCloudShadowsOn")) program.setInt("vpIsoCloudShadowsOn", on ? 1 : 0);
        if (program.has("vpIsoCloudParams")) {
            if (uploadField) program.set("vpIsoCloudParams", state.cover, on ? state.opacity : 0f, state.invPeriod, state.deckHeight);
            else program.set("vpIsoCloudParams", 0f, 0f, 1f / WORLD_PERIOD, CLOUD_DECK_HEIGHT);
        }
        if (uploadField) {
            if (program.has("vpIsoCloudDrift"))
                program.set("vpIsoCloudDrift", state.baseDriftX, state.baseDriftZ, state.detailDriftX, state.detailDriftZ);
            if (program.has("vpIsoCloudHigh"))
                program.set("vpIsoCloudHigh", state.highDriftX, state.highDriftZ, state.sunElevation, state.cirrusWeight);
            if (program.has("vpIsoCloudProj"))
                program.set("vpIsoCloudProj", state.projX, state.projZ);
            if (program.has("vpIsoCloudOrigin"))
                program.set("vpIsoCloudOrigin", state.originX, state.originY, state.originZ);
        } else if (program.has("vpIsoCloudHigh")) {
            program.set("vpIsoCloudHigh", 0f, 0f, 0.6f, 0f);
        }
    }

    /** Pure opacity curve for unit verification and runtime use. */
    public static float computeOpacity(float cover, float strength, float sunStrength) {
        if (!(cover > 0.02f) || !(strength > 0f) || !(sunStrength > 0.02f)) return 0f;
        float rampIn = smoothstep(0.02f, 0.20f, cover);
        // Solid flat overcast weakens direct sun contrast; keep broken cumulus crispest.
        float overcastEase = 1f - 0.55f * smoothstep(0.88f, 1.0f, cover);
        float sunFade = smoothstep(0.02f, 0.08f, sunStrength);
        return clamp01(strength * MAX_CLOUD_OPACITY * rampIn * overcastEase * sunFade);
    }

    private static float readCloudCover(SceneData scene) {
        float cover = clamp01(scene.cloudCover);
        try {
            zombie.iso.weather.ClimateManager cm = zombie.iso.weather.ClimateManager.getInstance();
            if (cm != null) cover = Math.max(cover, clamp01(cm.getCloudIntensity()));
        } catch (Throwable ignored) {}
        return cover;
    }

    private static void advanceDrift(SceneData scene) {
        double dt = 0.0;
        try {
            zombie.GameTime gt = zombie.GameTime.getInstance();
            if (gt != null) {
                double hours = gt.getWorldAgeHours();
                if (!Double.isNaN(lastWorldHours) && hours >= lastWorldHours) {
                    double gamePerReal = 1440.0 / Math.max(1.0, gt.getMinutesPerDay());
                    dt = Math.max(0.0, Math.min(5.0, (hours - lastWorldHours) * 3600.0 / gamePerReal));
                }
                lastWorldHours = hours;
            }
        } catch (Throwable ignored) {}
        if (dt <= 0.0) return;

        double vx, vz;
        try {
            zombie.iso.weather.ClimateManager cm = zombie.iso.weather.ClimateManager.getInstance();
            if (cm != null) {
                float kph = Math.max(4f, cm.getWindspeedKph());
                double angle = Math.toRadians(cm.getWindAngleDegrees() - 45.0);
                double speed = (kph / 3.6) * 1.5;
                vx = Math.sin(angle) * speed;
                vz = -Math.cos(angle) * speed;
            } else {
                vx = scene.windX * 4.0;
                vz = scene.windZ * 4.0;
            }
        } catch (Throwable ignored) {
            vx = scene.windX * 4.0;
            vz = scene.windZ * 4.0;
        }
        // Low cumulus deck drift
        driftX = wrapUnit(driftX - (vx * dt) / WORLD_PERIOD);
        driftZ = wrapUnit(driftZ - (vz * dt) / WORLD_PERIOD);
        // Wind-sheared cauliflower morph drift (~22 deg shear, 1.25x speed) so cloud fringes live & evolve
        double mvx = 1.15 * vx - 0.45 * vz;
        double mvz = 1.15 * vz + 0.45 * vx;
        detailX = wrapUnit(detailX - (mvx * dt) / (WORLD_PERIOD / 2.65));
        detailZ = wrapUnit(detailZ - (mvz * dt) / (WORLD_PERIOD / 2.65));
        // High-altitude cirrus jet-stream drift (gentler speed, subtle upper-air cross-shear)
        double hvx = 0.62 * vx + 0.26 * vz;
        double hvz = 0.62 * vz - 0.26 * vx;
        highX = wrapUnit(highX - (hvx * dt) / (WORLD_PERIOD / 0.78));
        highZ = wrapUnit(highZ - (hvz * dt) / (WORLD_PERIOD / 0.78));
    }

    private static void updateProjection(SceneData scene) {
        float invY = 1f / Math.max(scene.sunY, 0.25f);
        float targetX = -scene.sunX * invY;
        float targetZ = -scene.sunZ * invY;
        if (!projInitialized) {
            smoothedProjX = targetX;
            smoothedProjZ = targetZ;
            projInitialized = true;
        } else {
            smoothedProjX += (targetX - smoothedProjX) * 0.02f;
            smoothedProjZ += (targetZ - smoothedProjZ) * 0.02f;
        }
    }

    /** Legacy 2-channel RG8 view for unit tests verifying macro/morph quantile balance. */
    public static byte[] buildField(int size, long seed) {
        byte[] rgba = buildCloudField(size, seed);
        byte[] rg = new byte[size * size * 2];
        for (int i = 0; i < size * size; i++) {
            rg[i * 2] = rgba[i * 4];
            rg[i * 2 + 1] = rgba[i * 4 + 1];
        }
        return rg;
    }

    /**
     * Clean-room seamless RGBA8 volumetric cloud field generator (fast precomputed lattice tables):
     *   R = domain-warped Perlin-Worley cumulus clusters
     *   G = cellular Worley cauliflower billow & edge-erosion puffs
     *   B = anisotropically sheared high-altitude fibrous cirrus veil
     *   A = multi-scale curl & optical micro-detail for wispy rims & sunbeam streaks
     */
    public static byte[] buildCloudField(int size, long seed) {
        int total = size * size;
        float[] chR = new float[total];
        float[] chG = new float[total];
        float[] chB = new float[total];
        float[] chA = new float[total];

        // Precompute periodic gradient & Worley feature lattices once (0 hashes in the 512x512 inner loop!).
        GradGrid warpX = new GradGrid(4, seed ^ 0x10101L);
        GradGrid warpY = new GradGrid(4, seed ^ 0x20202L);
        GradGrid p4 = new GradGrid(4, seed + 0x9E3779B9L);
        GradGrid p8 = new GradGrid(8, seed + 0x9E3779B9L * 2);
        GradGrid p16 = new GradGrid(16, seed + 0x9E3779B9L * 3);
        GradGrid p32 = new GradGrid(32, seed + 0x9E3779B9L * 4);

        WorleyGrid w4 = new WorleyGrid(4, seed ^ 0x1111L);
        WorleyGrid w8 = new WorleyGrid(8, seed ^ 0x2222L);
        WorleyGrid w16 = new WorleyGrid(16, seed ^ 0x3333L);
        WorleyGrid w24 = new WorleyGrid(24, seed ^ 0x4444L);

        GradGrid cA = new GradGrid(4, seed ^ 0x5555L);
        GradGrid cB = new GradGrid(8, seed ^ 0x6666L);
        GradGrid cC = new GradGrid(16, seed ^ 0x7777L);
        GradGrid d12 = new GradGrid(12, seed ^ 0x8888L);
        GradGrid d24 = new GradGrid(24, seed ^ 0x9999L);
        GradGrid d48 = new GradGrid(48, seed ^ 0xAAAAL);

        float invSize = 1f / size;
        for (int y = 0; y < size; y++) {
            float v = (y + 0.5f) * invSize;
            int row = y * size;
            for (int x = 0; x < size; x++) {
                float u = (x + 0.5f) * invSize;

                // Gentle periodic domain warp for natural flowing cumulus clusters
                float du = warpX.sample(u, v) * 0.048f;
                float dv = warpY.sample(u, v) * 0.048f;
                float wu = wrapUnitF(u + du);
                float wv = wrapUnitF(v + dv);

                // R: Perlin-Worley cumulus macro body (billowing domes + clean open clearings)
                float perlin = 0.5f + 0.5f * (
                        0.52f * p4.sample(wu, wv)
                      + 0.27f * p8.sample(wu, wv)
                      + 0.14f * p16.sample(wu, wv)
                      + 0.07f * p32.sample(wu, wv));
                float worleyMacro = 0.55f * w4.sample(wu, wv)
                                  + 0.30f * w8.sample(wu, wv)
                                  + 0.15f * w16.sample(wu, wv);
                float low = 1.0f - worleyMacro;
                float pw = (perlin - low * 0.48f) / Math.max(0.25f, 1.0f - low * 0.48f);
                chR[row + x] = 0.68f * clamp01(pw) + 0.32f * worleyMacro;

                // G: Medium cellular Worley cauliflower billow puffs for living morphing rims
                float billow = 0.48f * w8.sample(u, v)
                             + 0.34f * w16.sample(u, v)
                             + 0.18f * w24.sample(u, v);
                float puffGrad = 0.5f + 0.5f * d12.sample(wu, wv);
                chG[row + x] = 0.78f * billow + 0.22f * puffGrad;

                // B: High-altitude fibrous cirrus / mares'-tail veil (integer-matrix torus shear [[1,1],[-2,3]] -> 100% seamless!)
                float su = wrapUnitF(u + v + dv * 0.85f);
                float sv = wrapUnitF(3.0f * v - 2.0f * u + du * 1.25f);
                float ridgeA = 1.0f - Math.abs(cA.sample(su, sv));
                float ridgeB = 1.0f - Math.abs(cB.sample(su, sv));
                float cirrusFbm = 0.50f * (ridgeA * ridgeA)
                                + 0.34f * (ridgeB * ridgeB)
                                + 0.16f * (0.5f + 0.5f * cC.sample(su, sv));
                float streakMask = 0.5f + 0.5f * p4.sample(u, v);
                chB[row + x] = cirrusFbm * (0.48f + 0.52f * streakMask);

                // A: High-frequency curl & crisp filament detail for cloud edges & crepuscular shafts
                float det = 0.45f * (0.5f + 0.5f * d12.sample(u, v))
                          + 0.35f * (0.5f + 0.5f * d24.sample(wu, wv))
                          + 0.20f * (0.5f + 0.5f * d48.sample(u, v));
                chA[row + x] = 0.65f * det + 0.35f * w24.sample(wu, wv);
            }
        }

        byte[] out = new byte[total * 4];
        normalizeRank(chR, out, 0, 4);
        normalizeRank(chG, out, 1, 4);
        normalizeRank(chB, out, 2, 4);
        normalizeRank(chA, out, 3, 4);
        return out;
    }

    private static void normalizeRank(float[] values, byte[] out, int channel, int stride) {
        int n = values.length;
        long[] pairs = new long[n];
        for (int i = 0; i < n; i++) {
            int bits = Float.floatToIntBits(values[i] + 32f);
            pairs[i] = ((long) bits << 32) | (i & 0xFFFFFFFFL);
        }
        Arrays.sort(pairs);
        int denom = Math.max(1, n - 1);
        for (int rank = 0; rank < n; rank++) {
            int idx = (int) pairs[rank];
            int q = (int) ((rank * 255L) / denom);
            out[idx * stride + channel] = (byte) q;
        }
    }

    /** Fast periodic 2D gradient lattice with precomputed unit gradient vectors. */
    private static final class GradGrid {
        final int period;
        final float[] gx, gy;
        GradGrid(int period, long seed) {
            this.period = period;
            int n = period * period;
            gx = new float[n];
            gy = new float[n];
            for (int y = 0; y < period; y++) {
                for (int x = 0; x < period; x++) {
                    long h = mix64(x, y, seed);
                    double ang = ((h >>> 32) & 0xFFFFL) * (Math.PI * 2.0 / 65536.0);
                    int i = y * period + x;
                    gx[i] = (float) Math.cos(ang);
                    gy[i] = (float) Math.sin(ang);
                }
            }
        }
        float sample(float u, float v) {
            float x = u * period, y = v * period;
            int x0 = (int) x, y0 = (int) y;
            float fx = x - x0, fy = y - y0;
            int ix0 = x0 % period; if (ix0 < 0) ix0 += period;
            int iy0 = y0 % period; if (iy0 < 0) iy0 += period;
            int ix1 = ix0 + 1; if (ix1 == period) ix1 = 0;
            int iy1 = iy0 + 1; if (iy1 == period) iy1 = 0;
            int r0 = iy0 * period, r1 = iy1 * period;
            float g00 = gx[r0 + ix0] * fx + gy[r0 + ix0] * fy;
            float g10 = gx[r0 + ix1] * (fx - 1f) + gy[r0 + ix1] * fy;
            float g01 = gx[r1 + ix0] * fx + gy[r1 + ix0] * (fy - 1f);
            float g11 = gx[r1 + ix1] * (fx - 1f) + gy[r1 + ix1] * (fy - 1f);
            float sx = quintic(fx), sy = quintic(fy);
            float a = g00 + sx * (g10 - g00);
            float b = g01 + sx * (g11 - g01);
            return (a + sy * (b - a)) * 1.35f;
        }
    }

    /** Fast periodic 2D cellular Worley billow lattice with precomputed feature points. */
    private static final class WorleyGrid {
        final int period;
        final float[] px, py;
        WorleyGrid(int period, long seed) {
            this.period = period;
            int n = period * period;
            px = new float[n];
            py = new float[n];
            for (int y = 0; y < period; y++) {
                for (int x = 0; x < period; x++) {
                    long h = mix64(x, y, seed);
                    int i = y * period + x;
                    px[i] = (h & 0xFFFFL) / 65536f;
                    py[i] = ((h >>> 16) & 0xFFFFL) / 65536f;
                }
            }
        }
        float sample(float u, float v) {
            float x = u * period, y = v * period;
            int cx = (int) x, cy = (int) y;
            float fx = x - cx, fy = y - cy;
            float minSq = 2.0f;
            for (int dy = -1; dy <= 1; dy++) {
                int gy = cy + dy;
                int my = gy % period; if (my < 0) my += period;
                int row = my * period;
                float offY = dy - fy;
                for (int dx = -1; dx <= 1; dx++) {
                    int gx = cx + dx;
                    int mx = gx % period; if (mx < 0) mx += period;
                    int idx = row + mx;
                    float rx = dx - fx + px[idx];
                    float ry = offY + py[idx];
                    float sq = rx * rx + ry * ry;
                    if (sq < minSq) minSq = sq;
                }
            }
            float d = Math.min(1f, (float) Math.sqrt(minSq));
            return 1f - d * d * (3f - 2f * d);
        }
    }

    private static long mix64(int x, int y, long seed) {
        long z = seed + x * 0x9E3779B97F4A7C15L + y * 0xBF58476D1CE4E5B9L;
        z = (z ^ (z >>> 30)) * 0xBF58476D1CE4E5B9L;
        z = (z ^ (z >>> 27)) * 0x94D049BB133111EBL;
        return z ^ (z >>> 31);
    }

    private static float quintic(float t) { return t * t * t * (t * (t * 6f - 15f) + 10f); }
    private static float clamp01(float v) { return Float.isFinite(v) ? Math.max(0f, Math.min(1f, v)) : 0f; }
    private static float smoothstep(float a, float b, float x) {
        float t = clamp01((x - a) / (b - a));
        return t * t * (3f - 2f * t);
    }
    private static double wrapUnit(double v) {
        double r = v % 1.0;
        return r < 0.0 ? r + 1.0 : r;
    }
    private static float wrapUnitF(float v) {
        float r = v - (float) Math.floor(v);
        return r >= 1f ? 0f : r;
    }

    private NativeCloudShadows() {}
}
