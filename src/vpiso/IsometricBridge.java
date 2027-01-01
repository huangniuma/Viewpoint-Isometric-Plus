package vpiso;

import viewpoint.core.Frame;
import viewpoint.core.SplitScreen;
import viewpoint.core.View;
import viewpoint.environment.Atmosphere;
import viewpoint.light.Daylight;
import viewpoint.models.Characters;
import viewpoint.models.Corpses;
import viewpoint.models.Models;
import viewpoint.platform.BuildPin;
import viewpoint.platform.Graphics;
import viewpoint.platform.IrisPacks;
import viewpoint.platform.Settings;
import viewpoint.platform.ShaderPacks;

/** Optional VP world drawing, or effects over the native world, never both in one frame. */
public final class IsometricBridge {
    public static final float DISTANCE = IsoCameraMath.DISTANCE;
    public static final float NEAR = IsoCameraMath.NEAR;
    public static final float FAR = IsoCameraMath.FAR;
    private static final class FlagLocal<T> extends ThreadLocal<T> {
        private final java.util.concurrent.atomic.AtomicInteger active = new java.util.concurrent.atomic.AtomicInteger();
        @SuppressWarnings("unchecked")
        @Override protected T initialValue() { return (T) Boolean.FALSE; }
        @Override public void set(T value) {
            boolean prev = Boolean.TRUE.equals(super.get());
            boolean next = Boolean.TRUE.equals(value);
            super.set(value);
            if (prev != next) active.addAndGet(next ? 1 : -1);
        }
        @Override public void remove() {
            if (Boolean.TRUE.equals(super.get())) active.decrementAndGet();
            super.remove();
        }
        boolean isSet() { return active.get() != 0 && Boolean.TRUE.equals(super.get()); }
    }
    private static final class RefLocal<T> extends ThreadLocal<T> {
        private final java.util.concurrent.atomic.AtomicInteger active = new java.util.concurrent.atomic.AtomicInteger();
        @Override public void set(T value) {
            boolean prev = super.get() != null;
            boolean next = value != null;
            super.set(value);
            if (prev != next) active.addAndGet(next ? 1 : -1);
        }
        @Override public void remove() {
            if (super.get() != null) active.decrementAndGet();
            super.remove();
        }
        boolean isSet() { return active.get() != 0 && super.get() != null; }
        T fastGet() { return active.get() == 0 ? null : super.get(); }
    }
    private static final FlagLocal<Boolean> CAPTURING = new FlagLocal<>();
    private static final FlagLocal<Boolean> NATIVE_SHADOW_CAPTURE = new FlagLocal<>();
    private static final RefLocal<Frame> RENDERING = new RefLocal<>();
    private static final RefLocal<IsometricEffects> MODEL_EFFECTS = new RefLocal<>();
    private static final RefLocal<NativeCloudShadows.State> MODEL_CLOUDS = new RefLocal<>();
    private static final RefLocal<NativeSunbeams.State> MODEL_SUNBEAMS = new RefLocal<>();
    private static final ThreadLocal<Boolean> NATIVE_WATER = new ThreadLocal<>();
    private static final ThreadLocal<Object> SELF = new ThreadLocal<>();
    private static final Frame[] FRAMES = { new Frame(), new Frame(), new Frame() };
    private static final NativeOverlayDrawer[] DRAWERS = new NativeOverlayDrawer[FRAMES.length];
    private static final IsoDrawer[] MODEL_DRAWERS = new IsoDrawer[FRAMES.length];
    // Owned by the capture thread. Already queued drawers must survive mode switches.
    private static IsoDrawer modelDrawer(int index) {
        IsoDrawer drawer = MODEL_DRAWERS[index];
        if (drawer == null) MODEL_DRAWERS[index] = drawer = new IsoDrawer(FRAMES[index]);
        return drawer;
    }
    private static NativeOverlayDrawer overlayDrawer(int index) {
        NativeOverlayDrawer drawer = DRAWERS[index];
        if (drawer == null) DRAWERS[index] = drawer = new NativeOverlayDrawer(FRAMES[index]);
        return drawer;
    }
    private static final Class<?>[] ARGS_FRAME_CELL = { Frame.class, zombie.iso.IsoCell.class };
    private static final Class<?>[] ARGS_FRAME_CHAR = { Frame.class, zombie.characters.IsoGameCharacter.class };
    private static final Class<?>[] ARGS_CAPTURE_WORLD = { Frame.class, zombie.iso.IsoCell.class, zombie.characters.IsoGameCharacter.class, int.class };
    private static final Class<?>[] ARGS_BOOL = { boolean.class };

    private static int bufferIndex(zombie.core.SpriteRenderer sprites) {
        int index = sprites.getMainStateIndex();
        if (index < 0 || index >= FRAMES.length) throw new IllegalStateException("Unexpected sprite buffer " + index);
        return index;
    }
    private static volatile boolean enabled = true;
    private static volatile boolean modelsEnabled;
    private static volatile boolean failed;
    private static volatile boolean nativeDepthMissing;
    private static volatile String nativeShadowStatus = "Dynamic shadows: waiting for scene.";
    private static volatile boolean nativeShadowsReady;
    private static volatile String publishedStatus = "Viewpoint Isometric Plus is ready.";
    private static float captureRadius = 96f;
    private static boolean submitted;
    // UI readers must not observe the transient reset at the start of afterWorld.
    private static volatile boolean modelSceneReady;
    private static long lastCapturedFrame = -2;
    private static float lastHalfHeight;
    private static IsoCameraMath.Fit captureFit;
    private static float captureCamX, captureCamY;
    private static int captureWidth, captureHeight;
    private static float captureYaw, lastYaw;
    private static final ThreadLocal<Boolean> NATIVE_GROUND = ThreadLocal.withInitial(() -> false);
    private static boolean groundPrepared;
    private static boolean groundGrass;
    private static volatile boolean groundRequested;
    private static final String LOADING_PACK = "shader pack is loading";
    // 42.23 renders IsoCell through FBORenderCell unconditionally. On 42.22
    // the setting is mutable, so cache the field only, never its value.
    private static final class ChunkRenderer {
        static final java.lang.reflect.Field OPTION = option();
        private static java.lang.reflect.Field option() {
            try { return zombie.core.PerformanceSettings.class.getField("fboRenderChunk"); }
            catch (NoSuchFieldException removed) { return null; }
        }
    }
    static boolean chunkRendererEnabled() {
        try { return ChunkRenderer.OPTION == null || ChunkRenderer.OPTION.getBoolean(null); }
        catch (IllegalAccessException error) { throw new IllegalStateException(error); }
    }

    public static boolean shadowPreloadAllowed() {
        return Main.compatible && enabled && !failed && !View.enabled && IsometricControls.shadowPreload()
                && IsometricControls.effects().needsShadows() && BuildPin.supported()
                && requestedBlockReason() == null
                && (modelsEnabled || chunkRendererEnabled())
                && SplitScreen.count((Object[]) GameAccess.field("zombie.characters.IsoPlayer", "players", null)) <= 1;
    }
    public static float shadowPreloadYaw() { return modelsEnabled ? RotationCamera.yawDegrees() : 0f; }
    /** Native capture is radial, including offscreen casters; model capture uses the viewport. */
    public static float shadowPreloadRadius() {
        if (modelsEnabled) return 0f;
        IsometricEffects effects = IsometricControls.effects();
        float reach = effects.grass() ? Math.max(effects.distance(), viewpoint.render.Grass.reach()) : effects.distance();
        if (effects.snow()) reach = Math.max(reach, 96f);
        return reach + 40f; // captureShadows' 32-tile margin plus one 8-tile chunk ahead.
    }
    public static boolean frameGenerationAllowed() { return Main.compatible && enabled && !failed && !View.enabled
            && BuildPin.supported() && requestedBlockReason()==null
            && SplitScreen.count((Object[])GameAccess.field("zombie.characters.IsoPlayer","players",null))<=1; }

    public static boolean nativeGroundActive() { return groundRequested; }
    /** Only the cell submission that queued the native receiver needs per-chunk draws. */
    public static boolean requiresChunkDraws() {
        return NATIVE_GROUND.get() && !capturing() && !rendering();
    }
    public static void beforeNativeWorld() {
        beforeNativeWorld(NativeIsoState.currentCell());
    }
    public static void beforeNativeWorld(Object cell) {
        if (!Main.compatible) return;
        checkSession();
        int player = zombie.iso.IsoCamera.frameState.playerIndex;
        IsometricEffects effects=IsometricControls.effects();
        boolean active=enabled && !modelsEnabled && !failed && !View.enabled && player == 0
                && (effects.needsShadows() || effects.grass() || effects.snow())
                && NativeIsoState.ready(cell, player)
                && BuildPin.supported() && requestedBlockReason()==null
                && SplitScreen.count(zombie.characters.IsoPlayer.players) <= 1
                && zombie.iso.IsoCamera.getCameraCharacter()!=null
                && chunkRendererEnabled();
        if (!active) nativeShadowsReady=false;
        boolean vegetation = effects.grass() || effects.snow();
        boolean ready = NativeSpriteShadows.prepare(active && effects.needsShadows() && nativeShadowsReady,
                cell, player, active && (!groundPrepared || groundGrass != vegetation));
        groundPrepared = active && ready;
        groundGrass = vegetation;
        // A fresh renderer can begin recording the new cell immediately. Retry
        // the rebake after vanilla has updated renderer.cell on this first frame.
        NATIVE_GROUND.set(active);
        groundRequested=active;
        if (active) NativeGround.queueBegin(true);
    }
    public static void finishNativeWorld() {
        if(NATIVE_GROUND.get()) NativeGround.queueEnd();
        NATIVE_GROUND.remove();
    }

    public static boolean inView(float x, float y, float z) {
        if (SELF.get() != null && !NATIVE_SHADOW_CAPTURE.get()) return captureFit == null || IsoCameraMath.visible(captureFit,
                captureCamX, captureCamY, captureWidth, captureHeight, x, y, z, 12f, captureYaw);
        return x * x + z * z <= captureRadius * captureRadius;
    }
    public static boolean capturing() { return CAPTURING.isSet(); }
    public static boolean nativeShadowCapture() { return Main.compatible && NATIVE_SHADOW_CAPTURE.isSet(); }
    public static boolean rendering() { return RENDERING.isSet(); }
    public static Frame renderFrame() { return RENDERING.fastGet(); }
    public static void rendering(Frame frame) {
        MODEL_EFFECTS.remove();
        MODEL_CLOUDS.remove();
        MODEL_SUNBEAMS.remove();
        NATIVE_WATER.remove();
        if (frame == null) RENDERING.remove(); else RENDERING.set(frame);
    }
    public static void modelRendering(Frame frame, IsometricEffects effects) {
        RENDERING.set(frame);
        MODEL_EFFECTS.set(effects);
        MODEL_CLOUDS.remove();
        MODEL_SUNBEAMS.remove();
        NATIVE_WATER.remove();
    }
    public static void modelWorldRendering(Frame frame, IsometricEffects effects) {
        modelWorldRendering(frame, effects, true, null, null);
    }
    public static void modelWorldRendering(Frame frame, IsometricEffects effects, boolean nativeWater) {
        modelWorldRendering(frame, effects, nativeWater, null, null);
    }
    public static void modelWorldRendering(Frame frame, IsometricEffects effects, boolean nativeWater, NativeCloudShadows.State clouds) {
        modelWorldRendering(frame, effects, nativeWater, clouds, null);
    }
    public static void modelWorldRendering(Frame frame, IsometricEffects effects, boolean nativeWater,
                                           NativeCloudShadows.State clouds, NativeSunbeams.State sunbeams) {
        modelRendering(frame, effects.withWater(false));
        if (clouds != null) MODEL_CLOUDS.set(clouds);
        if (sunbeams != null) MODEL_SUNBEAMS.set(sunbeams);
        NATIVE_WATER.set(PoolPitCompatibility.nativeWater(nativeWater));
    }
    public static NativeCloudShadows.State renderCloudShadows() { return MODEL_CLOUDS.fastGet(); }
    public static NativeSunbeams.State renderSunbeams() { return MODEL_SUNBEAMS.fastGet(); }
    public static boolean usesNativeWater() { return Boolean.TRUE.equals(NATIVE_WATER.get()); }
    public static boolean modelRendering() { return MODEL_EFFECTS.isSet(); }
    public static IsometricEffects renderEffects() { return MODEL_EFFECTS.fastGet(); }
    public static boolean waterRendering() {
        IsometricEffects effects = MODEL_EFFECTS.fastGet();
        return effects != null && effects.water();
    }
    public static boolean suppressWeather() { return active(); }
    public static boolean active() { return modelsEnabled && submitted && !View.enabled && enabled && !failed; }
    public static boolean rotationAllowed() { return !View.enabled && rotationConfigured(); }
    /** VP sets View.enabled before its transition draws the isometric endpoint. */
    public static boolean rotationConfigured() { return modelsEnabled && enabled && !failed && Main.compatible
            && BuildPin.supported() && requestedBlockReason() == null
            && SplitScreen.count((Object[]) GameAccess.field("zombie.characters.IsoPlayer", "players", null)) <= 1; }
    public static boolean characterHidden(Object moving) {
        Object observer = SELF.get();
        // Native rendering already refreshes this in shadow-only mode. Model mode
        // replaces IsoPlayer.render, so retain its client-player target decision once.
        if (observer != null && moving != observer && !NATIVE_SHADOW_CAPTURE.get()
                && GameAccess.type("zombie.characters.IsoPlayer").isInstance(moving)
                && !GameAccess.type("zombie.characters.animals.IsoAnimal").isInstance(moving)
                && (Boolean) GameAccess.field("zombie.network.GameClient", "client", null)) {
            boolean seen = (Boolean) GameAccess.call("zombie.characters.IsoPlayer", "checkCanSeeClient", observer,
                    new Class<?>[] { GameAccess.type("zombie.characters.IsoPlayer") }, moving);
            GameAccess.call("zombie.iso.IsoObject", "setTargetAlpha", moving,
                    new Class<?>[] { int.class, float.class }, 0, seen ? 1f : 0f);
            if (!seen) ((java.util.Map<?, ?>) GameAccess.field("zombie.characters.IsoPlayer", "spottedPlayerTimer", observer))
                    .remove(GameAccess.call("zombie.characters.IsoPlayer", "getRemoteID", moving));
        }
        return characterAlpha(moving) <= 0f;
    }
    /** The simulation owns visibility targets and alpha stepping, including animals. */
    public static float characterAlpha(Object moving) {
        if (SELF.get() == null || moving == SELF.get() || !GameAccess.type("zombie.characters.IsoGameCharacter").isInstance(moving)) return 1f;
        Object square = GameAccess.call("zombie.iso.IsoMovingObject", "getCurrentSquare", moving);
        if (square == null) return 0f;
        float alpha = ((Number) GameAccess.call("zombie.iso.IsoObject", "getAlpha", moving, new Class<?>[] { int.class }, 0)).floatValue();
        return Float.isFinite(alpha) && alpha > .001f ? Math.min(1f, alpha) : 0f;
    }
    /** Preserve the character's look/texture record while fading every captured body part. */
    public static void characterFade(Frame frame, Object moving, int first) {
        float alpha = characterAlpha(moving);
        if (alpha >= 1f) return;
        if (!NATIVE_SHADOW_CAPTURE.get()) NativeObjectState.characterFade(frame,moving,first,alpha);
        float[] values = (float[]) GameAccess.field("viewpoint.render.ModelDraws", "values", frame.scene.models);
        for (int i = first; i < frame.scene.models.count(); i++) {
            int at = i * 68 + 56;
            float lo = Math.max(0f, Math.min(1f, values[at]));
            float hi = Math.max(lo, Math.min(1f, values[at + 1]));
            values[at + 1] = lo + (hi - lo) * alpha;
        }
    }

    public static void setModelsEnabled(boolean value) {
        value &= Main.models();
        if (modelsEnabled == value) return;
        modelsEnabled = value;
        resetMode();
        System.out.println("[VPISO] isometric 3D models " + (value ? "on" : "off"));
    }
    private static void resetMode() {
        NativeObjectState.resetPick();
        NativeCursorInput.reset();
        groundRequested=false;
        submitted = false;
        modelSceneReady = false;
        lastCapturedFrame = -2;
        publishedStatus = "Viewpoint Isometric Plus is ready.";
        nativeShadowStatus = "Dynamic shadows: waiting for scene.";
        nativeShadowsReady=false;
    }

    /** A reconnect/new save owns fresh transient state, while user preferences stay intact. */
    public static void newSession() {
        PoolPitCompatibility.newSession();
        RealWaterCompatibility.newSession();
        NativeSpriteShadows.endWorld();
        NativeCloudShadows.newSession();
        NativeLighting.invalidateCaches();
        NativeOverlayDrawer.resetFaults();
        IsoDrawer.resetFaults();
        resetMode();
        IsometricFrameGeneration.newSession();
        failed = nativeDepthMissing = false;
        groundPrepared = false;
        lastHalfHeight = 0f; captureFit = null;
        RotationCamera.clearSnapshot();
        RotationInteraction.cameraChanged();
        RotationInteraction.newSession();
        NativeIsoState.newSession();
    }

    private static void checkSession() {
        Object cell = NativeIsoState.currentCell();
        Object[] players = zombie.characters.IsoPlayer.players;
        Object player = players == null || players.length == 0 ? null : players[0];
        if (ClientSession.observe(cell, player)) newSession();
    }

    public static void setEnabled(boolean value) {
        if (enabled == value) return;
        enabled = value;
        resetMode();
        System.out.println("[VPISO] isometric lighting " + (value ? "on" : "off"));
    }
    public static String status() {
        if (!enabled) return "Viewpoint Isometric Plus: enhanced isometric rendering off";
        if (failed) return "Viewpoint Isometric Plus stopped after a rendering error. Restart the game after checking console.txt.";
        if (View.enabled) return "Viewpoint Isometric Plus is armed. Return to isometric view with VP's O key.";
        if (!modelsEnabled && nativeDepthMissing && IsometricControls.effects().needsShadows() && !publishedStatus.startsWith("Viewpoint Isometric Plus is waiting: "))
            return "Shadows unavailable: the native depth buffer is missing. Color style can still run.";
        if (modelSceneReady && modelsEnabled && RotationCamera.requested()) return "VP 3D models: hold middle mouse and move to rotate.";
        return publishedStatus;
    }
    public static String shadowStatus() {
        if (!enabled || !IsometricControls.effects().needsShadows()) return "Dynamic shadows: off.";
        if (!Main.compatible) return "Dynamic shadows: unsupported Viewpoint version.";
        if (failed) return "Viewpoint Isometric Plus stopped after a rendering error. Restart the game after checking console.txt.";
        if (View.enabled) return "Viewpoint Isometric Plus is armed. Return to isometric view with VP's O key.";
        String blocked = requestedBlockReason();
        if (blocked == null && !modelsEnabled && !chunkRendererEnabled())
            blocked = "native chunk renderer is required";
        if (blocked != null) return "Dynamic shadows unavailable: " + blocked;
        return modelsEnabled ? (modelSceneReady ? "Dynamic shadows: active." : "Dynamic shadows: waiting for scene.") : nativeShadowStatus;
    }
    public static void nativeShadowStatus(boolean depth, boolean ground, boolean maps) {
        nativeShadowsReady=depth && ground && maps;
        nativeShadowStatus = !depth ? "Shadows unavailable: the native depth buffer is missing. Color style can still run."
                : !ground ? "Dynamic shadows: waiting for visible floor data."
                : !maps ? "Dynamic shadows: waiting for shadow maps." : "Dynamic shadows: active.";
    }
    public static boolean afterWorld(Object cell, boolean handled) {
        submitted = false;
        if (!Main.compatible) { modelSceneReady = false; return handled; }
        checkSession();
        boolean committed = handled;
        try {
            if (handled) { NativeIsoState.original(); return true; }
            if (!enabled || !modelsEnabled || failed || View.enabled || !BuildPin.supported()) return NativeIsoState.original();
            int player = zombie.iso.IsoCamera.frameState.playerIndex;
            if (player != 0 || !NativeIsoState.ready(cell, player)) return NativeIsoState.original();
            Object character = zombie.iso.IsoCamera.getCameraCharacter();
            if (character == null || SplitScreen.count(zombie.characters.IsoPlayer.players) > 1) return NativeIsoState.original();
            String blocked = requestedBlockReason();
            if (blocked != null) {
                publishedStatus = "Viewpoint Isometric Plus is waiting: " + blocked;
                return NativeIsoState.original();
            }
            zombie.core.SpriteRenderer sprites = zombie.core.SpriteRenderer.instance;
            int index = bufferIndex(sprites);
            IsoDrawer drawer = modelDrawer(index);
            drawer.effects = RealWaterCompatibility.effects(PoolPitCompatibility.effects(IsometricControls.effects()));
            RotationCamera.refresh();
            RotationInteraction.prepareFrame();
            Object nativeRenderer;
            try {
                nativeRenderer = capture(FRAMES[index], drawer, cell, character, player);
                drawer.nativeWater = !PoolPitCompatibility.loaded() && NativeWater.available();
                if (drawer.effects.water()) {
                    NativeOverlayDrawer waterDrawer = overlayDrawer(index);
                    waterDrawer.effects = drawer.effects.waterOnly();
                    waterDrawer.cloudShadows.copyFrom(drawer.cloudShadows);
                    waterDrawer.releaseScene = false;
                    waterDrawer.waterDepthBias = drawer.rotation == null ? -.001f : -.00001f;
                    waterDrawer.rotation = drawer.rotation;
                    waterDrawer.receiver.capture(FRAMES[index], player);
                    waterDrawer.water.capture(FRAMES[index], cell, player, drawer.rotation);
                }
            } catch (Throwable error) {
                drawer.nativeTrees.release();
                release(FRAMES[index]);
                throw error;
            }
            sprites.glDepthMask(true);
            sprites.glStencilMask(255);
            NativeTreeCutaway.drawStencilMask(cell, sprites);
            sprites.drawGeneric(drawer);
            committed = submitted = true;
            if (drawer.nativeWater) NativeWater.queue(nativeRenderer, player, drawer.rotation);
            if (drawer.effects.water()) sprites.drawGeneric(DRAWERS[index]);
            drawer.nativeVision.queue(player);
            GameAccess.call("viewpoint.interact.MouseTargets", "frame", null, ARGS_BOOL, true);
            RotationCamera.Snapshot previousRotation = RotationLayers.begin(drawer.rotation);
            try { NativeIsoState.renderInteraction(cell, player); }
            finally { RotationLayers.end(previousRotation); }
            NativeVehicleHints.render(cell, drawer.rotation);
            publishedStatus = "VP 3D models are active in isometric view.";
            return true;
        } catch (Throwable error) {
            return captureFailed(committed, error);
        } finally {
            modelSceneReady = submitted;
        }
    }
    // A queued model drawer owns this frame even if water or interaction setup fails later.
    private static boolean captureFailed(boolean committed, Throwable error) {
        fail("capturing", error);
        return committed || NativeIsoState.original();
    }
    public static void nativeDepthAvailable(boolean available) { nativeDepthMissing = !available; }

    public static void afterNativeWorld(Object cell) {
        if (Main.compatible) checkSession();
        if (!Main.compatible || !enabled || modelsEnabled || failed || View.enabled || !BuildPin.supported()) return;
        Frame captured = null;
        try {
            IsometricEffects selected = RealWaterCompatibility.effects(PoolPitCompatibility.effects(IsometricControls.effects()));
            boolean wantsGeneration = IsometricControls.frameGeneration();
            if (!selected.any() && !wantsGeneration) { publishedStatus = "All effects are off. Original rendering."; return; }
            int player = zombie.iso.IsoCamera.frameState.playerIndex;
            if (player != 0 || !NativeIsoState.ready(cell, player)) return;
            Object character = zombie.iso.IsoCamera.getCameraCharacter();
            if (character == null || SplitScreen.count(zombie.characters.IsoPlayer.players) > 1) return;
            ShaderPacks.Active activePack = ShaderPacks.active();
            if (!shaderReady(activePack)) {
                publishedStatus = "Viewpoint Isometric Plus is waiting: " + LOADING_PACK;
                return;
            }
            boolean generation = wantsGeneration && frameGenerationAllowed();
            String blocked = selected.needsShadows() || selected.grass() || selected.snow() ? requestedBlockReason() : null;
            if (selected.needsShadows() && !chunkRendererEnabled()) {
                blocked = "native chunk renderer is required";
            }
            IsometricEffects effects = blocked == null ? selected : new IsometricEffects(false, selected.shadowStrength(),
                    selected.softness(), selected.distance(), selected.resolution(), selected.style(), selected.styleStrength(),
                    selected.exposure(), selected.saturation(), selected.contrast(), selected.water(), false);
            publishedStatus = blocked != null ? "Viewpoint Isometric Plus is waiting: " + blocked
                    : effects.any() ? "Native world effects are active." : "All effects are off. Original rendering.";
            if (!effects.any() && !generation) return;
            zombie.core.SpriteRenderer sprites = zombie.core.SpriteRenderer.instance;
            int index = bufferIndex(sprites);
            Frame frame = FRAMES[index];
            captured = frame;
            beginFrame(frame, character);
            frame.number = ((Number) GameAccess.field("viewpoint.FP", "frameNumber", null)).longValue();
            if(effects.snow()) frame.simNanos=((Number)GameAccess.staticCall("viewpoint.game.SimClock","simulated")).longValue();
            NativeOverlayDrawer drawer = overlayDrawer(index);
            drawer.rotation = null;
            drawer.effects = effects;
            drawer.grade = effects.needsStyle() ? NativeStyle.capture(activePack) : NativeStyle.NEUTRAL;
            drawer.releaseScene = true;
            drawer.waterDepthBias = .001f;
            if (effects.needsShadows()) {
                float heading=((zombie.characters.IsoGameCharacter)character).getDirectionAngleRadians();
                drawer.handView.setLookAt(0,1.5f,0,-(float)Math.cos(heading),1.5f,-(float)Math.sin(heading),0,1,0);
            }
            if (effects.needsUnshiftedReceiver()) drawer.receiver.capture(frame, player);
            if (effects.needsShadows() || effects.snow() || generation) drawer.shadowReceiver.captureWorld(frame, player);
            if (effects.needsShadows() || effects.grass() || effects.snow()) {
                float reach=effects.grass()?Math.max(effects.distance(),viewpoint.render.Grass.reach()):effects.distance();
                captureShadows(frame, cell, character, player,effects.snow()?Math.max(reach,96f):reach);
            } else if(generation) captureMotion(frame,cell,character);
            NativeCloudShadows.capture(frame.scene, effects, true, drawer.cloudShadows);
            NativeSunbeams.capture(frame.scene, effects, drawer.cloudShadows, false, drawer.sunbeams);
            if(effects.needsShadows())drawer.relightMask.capture(frame,cell,player);
            if (effects.water()) {
                if (!effects.needsShadows() && !effects.grass() && !effects.snow()) {
                    prepareEnvironment(frame, cell);
                    // Water-only frames still need VP's normal asynchronous body map.
                    // Keep its optical data while retaining native flat geometry.
                    viewpoint.far.Relief.frame(frame);
                    frame.scene.relief(null);
                }
                drawer.water.capture(frame, cell, player);
            }
            sprites.drawGeneric(drawer);
            if(generation) IsometricFrameGeneration.queueNative(frame,drawer.shadowReceiver,sprites,index);
        } catch (Throwable error) {
            if (captured != null) release(captured);
            fail("capturing", error);
        }
    }

    private static void beginFrame(Frame frame, Object character) {
        release(frame);
        frame.scene.reset();
        frame.modelObjects.clear();
        frame.modelItems.clear();
        frame.cameraShot.clear();
        frame.cameraShot.on = true; // Capture the player's complete body.
        frame.onCamera = false;
        frame.camX = GameAccess.coordinate(character, "getX");
        frame.camY = GameAccess.coordinate(character, "getY");
        frame.camZ = GameAccess.coordinate(character, "getZ");
    }

    private static Object capture(Frame frame, IsoDrawer drawer, Object cell, Object character, int player) {
        beginFrame(frame, character);
        frame.viewYaw = IsoCameraMath.YAW;
        frame.viewPitch = IsoCameraMath.PITCH;
        frame.eyeX = 0f; frame.eyeY = 1.5f; frame.eyeZ = 0f; frame.eyeLean = 0f;
        frame.scene.originX = -frame.camX;
        frame.scene.originY = frame.camZ * 2.4494896f;
        frame.scene.originZ = -frame.camY;
        frame.scene.viewerX = 0f; frame.scene.viewerY = 1.5f; frame.scene.viewerZ = 0f;
        frame.scene.panini = 0f;
        frame.number = ((Number) GameAccess.field("viewpoint.FP", "frameNumber", null)).longValue();
        buildCamera(frame, drawer, player);
        try (PoolPitNativeView nativeView=PoolPitNativeView.begin(cell,character)) {
            Object nativeRenderer = NativeIsoState.refresh(cell, character, player);
            frame.viewYaw += (float) Math.toRadians(captureYaw);
            NativeHandView.capture(drawer.handView, character);
            boolean roomsBefore = Settings.rooms;
            CAPTURING.set(true);
            SELF.set(character);
            drawer.containerHighlight.begin();
            drawer.objects.beginCapture(frame);
            try {
                Settings.rooms = false; // Portal visibility is meant for a camera inside the room.
                prepareWeather(frame, cell);
                captureWorld(frame, cell, character, player, drawer.effects.distance());
                NativeCloudShadows.capture(frame.scene, drawer.effects, false, drawer.cloudShadows);
                NativeSunbeams.capture(frame.scene, drawer.effects, drawer.cloudShadows, true, drawer.sunbeams);
                IsometricVisibility.apply(frame, cell, player);
                drawer.reflections.capture(frame, cell, player);
                drawer.nativeTrees.reset();
                drawer.nativeTrees.prepare(frame);
                drawer.nativeView.capture(frame, cell, player, nativeRenderer,drawer.nativeTrees);
                drawer.nativeTrees.rotation = drawer.rotation;
                drawer.nativeTrees.capture(nativeRenderer,player);
                drawer.nativeVision.capture(frame);
                drawer.nativeVision.rotation = drawer.rotation;
                NativeCursorPreview.capture(frame, cell, player);
                NativeIsoState.complete(nativeRenderer, player);
                drawer.containerHighlight.resolve(frame);
            } finally {
                NativeObjectState.endCapture();
                NativeContainerHighlight.end();
                Settings.rooms = roomsBefore;
                CAPTURING.remove();
                SELF.remove();
            }
            return nativeRenderer;
        }
    }

    private static void buildCamera(Frame frame, IsoDrawer drawer, int player) {
        int w = zombie.iso.IsoCamera.getScreenWidth(player);
        int h = zombie.iso.IsoCamera.getScreenHeight(player);
        float zoom = zombie.core.Core.getInstance().getZoom(player);
        double px = zombie.iso.IsoUtils.XToScreenExact(frame.camX, frame.camY, frame.camZ, player) / zoom;
        double py = zombie.iso.IsoUtils.YToScreenExact(frame.camX, frame.camY, frame.camZ, player) / zoom;
        double ex = zombie.iso.IsoUtils.XToScreenExact(frame.camX + 1, frame.camY, frame.camZ, player) / zoom - px;
        double ey = zombie.iso.IsoUtils.YToScreenExact(frame.camX + 1, frame.camY, frame.camZ, player) / zoom - py;
        double sx = zombie.iso.IsoUtils.XToScreenExact(frame.camX, frame.camY + 1, frame.camZ, player) / zoom - px;
        double sy = zombie.iso.IsoUtils.YToScreenExact(frame.camX, frame.camY + 1, frame.camZ, player) / zoom - py;
        float yaw = RotationCamera.yawDegrees();
        IsoCameraMath.Fit fit = RotationCamera.rotateFit(IsoCameraMath.fit(frame.camX, frame.camY,
                px, py, ex, ey, sx, sy, w, h), frame.camX, frame.camY, yaw);
        captureFit = fit; captureCamX = frame.camX; captureCamY = frame.camY;
        captureWidth = w; captureHeight = h;
        captureYaw = yaw;
        IsoCameraMath.matrices(fit, frame.camX, frame.camY, w, h, frame.scene.projection, drawer.view, drawer.eye, yaw);
        drawer.rotation = RotationCamera.capture(frame, drawer.view, w, h, zoom);
        frame.scene.cameraCut = frame.number != lastCapturedFrame + 1
                || IsometricFrameGeneration.rotationCut(lastYaw,yaw,IsometricControls.frameGeneration())
                || Math.abs(fit.halfHeight() - lastHalfHeight) > .005f * fit.halfHeight();
        lastYaw = yaw;
        lastCapturedFrame = frame.number;
        lastHalfHeight = fit.halfHeight();
    }

    private static void captureMotion(Frame frame,Object cell,Object character) {
        frame.scene.originX=-frame.camX;frame.scene.originY=frame.camZ*2.4494896f;frame.scene.originZ=-frame.camY;
        CAPTURING.set(true);NATIVE_SHADOW_CAPTURE.set(true);SELF.set(character);
        try {
            viewpoint.models.ModelMotion.begin(frame.scene.models);
            Characters.snapshot(frame,(zombie.iso.IsoCell)cell,(zombie.characters.IsoGameCharacter)character);
            Characters.vehicles(frame,(zombie.iso.IsoCell)cell,(zombie.characters.IsoGameCharacter)character);
            frame.scene.models.sealBaked();
            viewpoint.models.ModelMotion.end(frame.scene.models);
        } finally {CAPTURING.remove();NATIVE_SHADOW_CAPTURE.remove();SELF.remove();}
    }

    private static void captureShadows(Frame frame, Object cell, Object character, int player, float distance) {
        frame.scene.shadowReach = Math.max(64f, distance);
        frame.scene.projection.identity();
        boolean roomsBefore = Settings.rooms;
        captureRadius = distance + 32f;
        CAPTURING.set(true);
        NATIVE_SHADOW_CAPTURE.set(true);
        SELF.set(character);
        try {
            Settings.rooms = false;
            prepareEnvironment(frame, cell);
            captureWorld(frame, cell, character, player, distance);
        } finally {
            Settings.rooms = roomsBefore;
            CAPTURING.remove();
            NATIVE_SHADOW_CAPTURE.remove();
            SELF.remove();
        }
    }

    private static void prepareEnvironment(Frame frame, Object cell) {
        frame.scene.originX = -frame.camX;
        frame.scene.originY = frame.camZ * 2.4494896f;
        frame.scene.originZ = -frame.camY;
        frame.scene.viewerX = 0f; frame.scene.viewerY = 1.5f; frame.scene.viewerZ = 0f;
        frame.eyeX = 0f; frame.eyeY = 1.5f; frame.eyeZ = 0f;
        prepareWeather(frame, cell);
        Daylight.snapshot(frame.scene);
    }

    private static void prepareWeather(Frame frame, Object cell) {
        GameAccess.call("viewpoint.environment.Weather", "snapshot", null, ARGS_FRAME_CELL, frame, cell);
        Atmosphere.apply(frame.scene);
        Daylight.prepare(frame.scene);
    }

    private static void captureWorld(Frame frame, Object cell, Object character, int player, float distance) {
        GameAccess.call("viewpoint.light.Flashlight", "snapshot", null, ARGS_FRAME_CHAR, frame, character);
        GameAccess.call("viewpoint.FrameFill", "captureWorld", null, ARGS_CAPTURE_WORLD, frame, cell, character, player);
        frame.scene.shadowReach = Math.max(64f, distance);
        frame.scene.farCount = 0;
        frame.scene.shellCount = 0;
    }

    public static void release(Frame frame) {
        Characters.release(frame); Corpses.release(frame); Models.release(frame);
    }
    public static String blockedReason(String pack, boolean iris, int upscaler, boolean reflections, boolean generation) {
        boolean packOk = IsometricShaders.supports(pack);
        if (packOk && upscaler >= 0 && upscaler <= 3) return null;
        java.util.ArrayList<String> blockers = new java.util.ArrayList<>();
        if (!packOk) blockers.add("shader pack is " + pack + " (select Modern mode with a VP shader pack)");
        if (upscaler < 0 || upscaler > 3) blockers.add("unsupported upscaling mode");
        return blockers.isEmpty() ? null : String.join("; ", blockers);
    }
    public static String requestedBlockReason() {
        ShaderPacks.Active active = ShaderPacks.active();
        if (!shaderReady(active)) return LOADING_PACK;
        if (IsometricShaders.supports(active.pack) && active.pipeline.upscaler >= 0 && active.pipeline.upscaler <= 3)
            return null;
        return blockedReason(active.pack.id, IrisPacks.active() != null, active.pipeline.upscaler,
                active.pipeline.reflections, Graphics.FRAME_GENERATION.get());
    }
    static boolean shaderReady(ShaderPacks.Active active) {
        return active != null && active.pack != null && active.pack.id != null && active.pipeline != null;
    }
    public static void fail(String stage, Throwable error) {
        if (failed) return;
        failed = true;
        nativeShadowsReady=false;
        submitted = false;
        modelSceneReady = false;
        System.out.println("[VPISO] effects stopped while " + stage + "; native world remains active:");
        error.printStackTrace(System.out);
    }
    private IsometricBridge() {}
}
