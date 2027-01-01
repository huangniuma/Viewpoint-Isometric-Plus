package vpiso;

import org.joml.Matrix4f;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL13;
import org.lwjgl.opengl.GL20;
import org.lwjgl.opengl.GL30;
import org.lwjgl.opengl.GL33;
import viewpoint.core.Frame;
import viewpoint.render.Retirement;
import zombie.core.textures.TextureDraw;

/** One receiver/scene/options snapshot per game sprite buffer. */
public final class NativeOverlayDrawer extends TextureDraw.GenericDrawer {
    private static final NativeOverlay overlay = new NativeOverlay();
    private static final NativeVPWaterOverlay waterOverlay = new NativeVPWaterOverlay();
    private static final NativeGrassOverlay grassOverlay = new NativeGrassOverlay();
    private static final NativeSnowOverlay snowOverlay = new NativeSnowOverlay();
    private static final Object UNKNOWN_PACK = new Object();
    private static volatile Object waterFailedPack, grassFailedPack, snowFailedPack, shadowMapFailedPack;
    private final int[] samplers = new int[19];

    public static void resetFaults() {
        waterFailedPack = grassFailedPack = snowFailedPack = shadowMapFailedPack = null;
        NativeOverlay.resetFaults();
    }

    private static Object packKey() {
        Object active = viewpoint.platform.GlProgram.pack();
        return active != null ? active : UNKNOWN_PACK;
    }

    private static String packLabel(Object key) {
        if (key instanceof viewpoint.platform.ShaderPacks.Active active && active.pack != null && active.pack.id != null) {
            return active.pack.id;
        }
        return "unknown";
    }

    private static void recoverGl(int drawFbo, int readFbo) {
        GL30.glBindFramebuffer(GL30.GL_DRAW_FRAMEBUFFER, drawFbo);
        GL30.glBindFramebuffer(GL30.GL_READ_FRAMEBUFFER, readFbo);
        GL11.glDisable(GL11.GL_SCISSOR_TEST);
        GL11.glColorMask(true, true, true, true);
        GL11.glDepthMask(false);
    }
    private final Matrix4f[] matrices = { new Matrix4f(), new Matrix4f(), new Matrix4f() };
    private final float[] texels = new float[3];
    private final Frame frame;
    public final NativeReceiver receiver = new NativeReceiver();
    public final NativeReceiver shadowReceiver = new NativeReceiver();
    public final Matrix4f handView = new Matrix4f();
    public final NativeVPWaterOverlay.Snapshot water = new NativeVPWaterOverlay.Snapshot();
    public final NativeRelightMask relightMask=new NativeRelightMask();
    public final NativeCloudShadows.State cloudShadows=new NativeCloudShadows.State();
    public final NativeSunbeams.State sunbeams=new NativeSunbeams.State();
    public IsometricEffects effects = IsometricEffects.DEFAULT;
    public NativeStyle.Grade grade = NativeStyle.NEUTRAL;
    public boolean releaseScene = true;
    public float waterDepthBias = .001f;
    public RotationCamera.Snapshot rotation;

    public NativeOverlayDrawer(Frame frame) { this.frame = frame; }

    @Override public void render() {
        Frame previous = RetirementBudget.enter(frame);
        try { drawFrame(); }
        finally { RetirementBudget.leave(previous); }
    }

    private void drawFrame() {
        int nativeGround=NativeGround.texture();
        int nativeOcclusion=NativeGround.occlusionTexture();
        int nativeFloor=NativeGround.floorTexture();
        overlay.ground(NativeGround.receiverSubmitted()?nativeGround:0);
        overlay.metadata(nativeOcclusion);
        overlay.floor(nativeFloor);
        overlay.relight(NativeGround.relightTexture(),NativeGround.relightValidity(),relightMask);
        overlay.cloudShadows(cloudShadows);
        overlay.sunbeams(sunbeams);
        NativeGround.finish();
        // A pack can be unloaded between capture and the queued draw. Keep the
        // original framebuffer intact and let the next ready frame resume.
        if (!IsometricBridge.shaderReady(viewpoint.platform.ShaderPacks.active())
                || !IsometricBridge.shaderReady(viewpoint.platform.GlProgram.pack())) {
            Retirement.drawn(frame.number);
            return;
        }
        int program = GL11.glGetInteger(GL20.GL_CURRENT_PROGRAM);
        int drawFbo = GL11.glGetInteger(GL30.GL_DRAW_FRAMEBUFFER_BINDING);
        int readFbo = GL11.glGetInteger(GL30.GL_READ_FRAMEBUFFER_BINDING);
        int vao = GL11.glGetInteger(GL30.GL_VERTEX_ARRAY_BINDING);
        int active = GL11.glGetInteger(GL13.GL_ACTIVE_TEXTURE);
        for (int i = 0; i < samplers.length; i++) samplers[i] = GL30.glGetIntegeri(GL33.GL_SAMPLER_BINDING, i < 3 ? i : i + 61);
        boolean defaultShader = (Boolean) GameAccess.field("zombie.core.DefaultShader", "isActive", null);
        Object shaderBinding = GameAccess.field("zombie.core.ShaderHelper", "currentlyBound", null);
        Object textureId = GameAccess.field("zombie.core.textures.Texture", "lastTextureID", null);
        GL11.glPushAttrib(GL11.GL_ALL_ATTRIB_BITS);
        GL11.glPushClientAttrib(GL11.GL_CLIENT_ALL_ATTRIB_BITS);
        try {
            Retirement.collect();
            Object currentPack = packKey();
            if (effects.water() && waterFailedPack != currentPack) {
                try {
                    waterOverlay.draw(frame, receiver, water, true, waterDepthBias, rotation, cloudShadows);
                } catch (Throwable error) {
                    waterFailedPack = currentPack;
                    recoverGl(drawFbo, readFbo);
                    System.out.println("[VPISO] VP water overlay disabled for shader pack '" + packLabel(currentPack)
                            + "' after error; core shadows remain active:");
                    error.printStackTrace(System.out);
                }
            }
            if (effects.grass() && nativeOcclusion != 0 && grassFailedPack != currentPack) {
                try {
                    grassOverlay.draw(frame, receiver, nativeGround, nativeOcclusion);
                } catch (Throwable error) {
                    grassFailedPack = currentPack;
                    recoverGl(drawFbo, readFbo);
                    System.out.println("[VPISO] VP grass overlay disabled for shader pack '" + packLabel(currentPack)
                            + "' after error; core shadows remain active:");
                    error.printStackTrace(System.out);
                }
            }
            if (effects.snow() && nativeOcclusion != 0 && snowFailedPack != currentPack) {
                try {
                    snowOverlay.draw(frame, shadowReceiver, nativeGround, nativeOcclusion, nativeFloor);
                } catch (Throwable error) {
                    snowFailedPack = currentPack;
                    recoverGl(drawFbo, readFbo);
                    System.out.println("[VPISO] VP snow overlay disabled for shader pack '" + packLabel(currentPack)
                            + "' after error; core shadows remain active:");
                    error.printStackTrace(System.out);
                }
            }
            if (!effects.needsShadows() && !effects.needsStyle()) {
                return;
            }
            overlay.capture(effects.needsShadows());
            if (effects.needsShadows()) IsometricBridge.nativeDepthAvailable(overlay.hasDepth());
            int count = 0, map = 0, size = 0;
            float range = 1f;
            for (Matrix4f matrix : matrices) matrix.identity();
            java.util.Arrays.fill(texels, 0f);
            if (effects.needsShadows() && overlay.hasDepth() && shadowMapFailedPack != currentPack) {
                try {
                    IsometricBridge.rendering(frame);
                    int layers = effects.distance() <= 22f ? 1 : effects.distance() <= 64f ? 2 : 3;
                    if (NativeShadowMaps.draw(frame.scene, effects.resolution(), layers, overlay.surfaces(shadowReceiver), effects, handView)) {
                        count = NativeShadowMaps.count(); map = NativeShadowMaps.texture(); size = NativeShadowMaps.size();
                        range = NativeShadowMaps.depthRange();
                        for (int i = 0; i < count; i++) {
                            matrices[i].set(NativeShadowMaps.matrix(i));
                            texels[i] = 2f * NativeShadowMaps.reach(i) / size;
                        }
                    }
                } catch (Throwable error) {
                    shadowMapFailedPack = currentPack;
                    count = 0; map = 0; size = 0;
                    recoverGl(drawFbo, readFbo);
                    System.out.println("[VPISO] dynamic shadow maps disabled for shader pack '" + packLabel(currentPack)
                            + "' after error; native color style remains active:");
                    error.printStackTrace(System.out);
                } finally {
                    IsometricBridge.rendering(null);
                }
            }
            overlay.grade(grade);
            overlay.draw(shadowReceiver, effects, map, matrices, texels, range, size, count, frame.scene.sunStrength);
        } catch (Throwable error) {
            IsometricBridge.fail("rendering", error);
        } finally {
            IsometricBridge.rendering(null);
            Retirement.drawn(frame.number);
            GL30.glBindFramebuffer(GL30.GL_DRAW_FRAMEBUFFER, drawFbo);
            GL30.glBindFramebuffer(GL30.GL_READ_FRAMEBUFFER, readFbo);
            GL30.glBindVertexArray(vao);
            GL11.glPopClientAttrib(); GL11.glPopAttrib();
            GL20.glUseProgram(program);
            for (int i = 0; i < samplers.length; i++) GL33.glBindSampler(i < 3 ? i : i + 61, samplers[i]);
            // The GPU program and its native cache must agree. Clearing the cache
            // makes the next native setModelViewProjection skip its zoom update.
            GameAccess.set("zombie.core.ShaderHelper", "currentlyBound", null, shaderBinding);
            GameAccess.set("zombie.core.DefaultShader", "isActive", null, defaultShader);
            GameAccess.set("zombie.core.textures.Texture", "lastTextureID", null, textureId);
            GL13.glActiveTexture(active);
            Object ring = GameAccess.field("zombie.core.SpriteRenderer", "ringBuffer", null);
            GameAccess.set(ring.getClass().getName(), "restoreVbos", ring, true);
            GameAccess.set(ring.getClass().getName(), "restoreBoundTextures", ring, true);
            GameAccess.staticCall("zombie.core.opengl.GLStateRenderThread", "startFrame");
        }
    }

    @Override public void postRender() { if (releaseScene) IsometricBridge.release(frame); }
}
