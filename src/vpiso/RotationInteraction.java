package vpiso;

import java.util.ArrayDeque;
import java.util.IdentityHashMap;
import org.joml.Quaternionf;
import viewpoint.interact.MouseTargets;
import viewpoint.render.MousePick;
import zombie.iso.Vector2;

/** Camera-coordinate adapters; native cursor actions and their previews remain game-owned. */
public final class RotationInteraction {
    private static final String BALLISTICS = "zombie.core.physics.BallisticsController";
    private static final String BULLET = "zombie.core.physics.Bullet";
    private static final String LINES = "zombie.debug.LineDrawer";
    private static final float BALLISTICS_BASE_YAW = 0.7853982f;
    private static final float BALLISTICS_PITCH = -0.5235988f;
    private static final ThreadLocal<Boolean> PLAYER_SCOPE = ThreadLocal.withInitial(() -> false);
    private static final ThreadLocal<double[]> GROUND = ThreadLocal.withInitial(() -> new double[2]);
    private static final ThreadLocal<float[]> SCREEN = ThreadLocal.withInitial(() -> new float[2]);
    private static final ThreadLocal<float[]> LINE_FROM = ThreadLocal.withInitial(() -> new float[3]);
    private static final ThreadLocal<float[]> LINE_TO = ThreadLocal.withInitial(() -> new float[3]);
    private static final ThreadLocal<Quaternionf> BALLISTICS_QUAT = ThreadLocal.withInitial(Quaternionf::new);
    private static final ThreadLocal<Vector2> TILE = ThreadLocal.withInitial(Vector2::new);
    private static final ThreadLocal<Vector2> LOCAL_TILE = ThreadLocal.withInitial(Vector2::new);
    private static final IdentityHashMap<MousePick.Ask, Boolean> ACCEPTED_ASKS = new IdentityHashMap<>();
    private static final ArrayDeque<MousePick.Ask> ASK_ORDER = new ArrayDeque<>();
    private static volatile boolean pickingPrepared;
    private static float preparedYaw = Float.NaN;
    private static int lastBallisticsId = Integer.MIN_VALUE;
    private static float lastBallisticsYaw = 0f;
    private static final Class<?>[] NO_ARGS = new Class<?>[0];
    private static final Class<?>[] INT = { int.class };
    private static final Class<?>[] BALLISTICS_QUAT_ARGS = {
            int.class, float.class, float.class, float.class, float.class };
    private static final Class<?>[] DRAW_LINE_FLOAT_ARGS = {
            float.class, float.class, float.class, float.class,
            float.class, float.class, float.class, float.class, float.class, float.class };
    private static final Class<?>[] DRAW_LINE_INT_ARGS = {
            float.class, float.class, float.class, float.class,
            float.class, float.class, float.class, float.class, int.class };

    public static boolean nativeCursorActive() {
        Object world = GameAccess.field("zombie.iso.IsoWorld", "instance", null);
        if (world == null) return false;
        Object cell = GameAccess.call("zombie.iso.IsoWorld", "getCell", world, NO_ARGS);
        return cell != null && GameAccess.call("zombie.iso.IsoCell", "getDrag", cell, INT, 0) != null;
    }

    public static void cameraChanged() {
        NativeObjectState.resetPick();
        synchronized (ACCEPTED_ASKS) {
            ACCEPTED_ASKS.clear();
            ASK_ORDER.clear();
            MousePick.ask = null;
            MousePick.hit = null;
            preparedYaw = Float.NaN;
        }
    }

    /** Call after configuring the camera and before submitting its VP world draw. */
    public static void prepareFrame() {
        float yaw = RotationCamera.yawDegrees();
        synchronized (ACCEPTED_ASKS) {
            if (preparedYaw != yaw) {
                // Pending GPU reads retain their original Ask object. Reusing only its pixel
                // coordinates would accept a hit produced by the previous camera direction.
                ACCEPTED_ASKS.clear();
                ASK_ORDER.clear();
                MousePick.ask = null;
                MousePick.hit = null;
                preparedYaw = yaw;
            }
            MouseTargets.frame(true);
            MousePick.Ask ask = MousePick.ask;
            if (ask != null && !ACCEPTED_ASKS.containsKey(ask)) {
                ACCEPTED_ASKS.put(ask, Boolean.TRUE);
                ASK_ORDER.addLast(ask);
                while (ASK_ORDER.size() > 16) ACCEPTED_ASKS.remove(ASK_ORDER.removeFirst());
            }
            pickingPrepared = true;
        }
    }

    public static MousePick.Hit currentHit(MousePick.Hit hit) {
        if (hit == null || !pickingPrepared || !IsometricBridge.active()) return hit;
        synchronized (ACCEPTED_ASKS) {
            return ACCEPTED_ASKS.containsKey(hit.ask()) ? hit : null;
        }
    }

    public static float screenToWorld(int player, float x, float y, float z, boolean axisX, float original) {
        if (player != 0 || !RotationCamera.active()) return original;
        double[] point = GROUND.get();
        return RotationCamera.ground(x, y, z, point) ? (float) point[axisX ? 0 : 1] : original;
    }

    public static float worldToScreen(int player, float x, float y, float z, boolean axisX, float original) {
        if (player != 0 || !RotationCamera.active()) return original;
        float[] point = SCREEN.get();
        return RotationCamera.project(x, y, z, point) ? point[axisX ? 0 : 1] : original;
    }

    public static Vector2 pickedTile(Vector2 original, boolean local) {
        if (!RotationCamera.active()) return original;
        double[] point = GROUND.get();
        int xScreen = ((Number) GameAccess.staticCall("zombie.input.Mouse", "getXA")).intValue();
        int yScreen = ((Number) GameAccess.staticCall("zombie.input.Mouse", "getYA")).intValue();
        float z = ((Number) GameAccess.staticCall("zombie.iso.IsoCamera", "getCameraCharacterZ")).floatValue();
        if (!RotationCamera.ground(xScreen, yScreen, Math.floor(z), point)) return original;
        double x = Math.floor(point[0]), y = Math.floor(point[1]);
        Vector2 result = (local ? LOCAL_TILE : TILE).get();
        return result.set((float) (local ? point[0] - x : x), (float) (local ? point[1] - y : y));
    }

    /** Restrict IsoUtils overrides to the local player's own input/aim calculations. */
    public static boolean enterPlayer(Object player) {
        boolean previous = PLAYER_SCOPE.get();
        PLAYER_SCOPE.set(previous || RotationCamera.active() && localPlayer(player));
        return previous;
    }

    public static void restorePlayer(boolean previous) { PLAYER_SCOPE.set(previous); }

    public static void newSession() {
        lastBallisticsId = Integer.MIN_VALUE;
        lastBallisticsYaw = 0f;
    }

    /** Bullet physics uses (+wx, +wz*sqrt(6), +wy). Rotating IsoCameraMath by yawDegrees
     *  shifts the camera's Y-angle in Bullet space from +pi/4 to +pi/4 - yaw. */
    public static Quaternionf ballisticsQuaternion(float yawDegrees, Quaternionf out) {
        float yaw = RotationCamera.normalizeYaw(yawDegrees);
        float angleY = yaw == 0f ? BALLISTICS_BASE_YAW
                : (float) (Math.PI * 0.25 - Math.toRadians(yaw));
        return out.rotationYXZ(angleY, BALLISTICS_PITCH, 0f);
    }

    /** Enter rotated IsoUtils scope for local player's BallisticsController.update(). */
    public static int enterBallistics(Object controller) {
        Object character = controller == null ? null : GameAccess.field(BALLISTICS, "isoGameCharacter", controller);
        boolean wasInitialized = controller != null && (Boolean) GameAccess.field(BALLISTICS, "isInitialized", controller);
        boolean previous = enterPlayer(character);
        return (previous ? 1 : 0) | (wasInitialized ? 2 : 0);
    }

    /** Restore scope and keep native Bullet's camera-ray quaternion synchronized with yaw. */
    public static void exitBallistics(Object controller, int state, Throwable thrown) {
        PLAYER_SCOPE.set((state & 1) != 0);
        if (thrown != null || controller == null) return;
        Object character = GameAccess.field(BALLISTICS, "isoGameCharacter", controller);
        if (!localPlayer(character)) return;
        if (!(Boolean) GameAccess.field(BALLISTICS, "isInitialized", controller)) return;
        if ((Boolean) GameAccess.field("zombie.network.GameServer", "server", null)) return;
        int id = ((Number) GameAccess.call(BALLISTICS, "getID", controller, NO_ARGS)).intValue();
        float yaw = RotationCamera.yawDegrees();
        boolean justInitialized = (state & 2) == 0;
        if (yaw == lastBallisticsYaw && (yaw == 0f || (!justInitialized && id == lastBallisticsId))) return;
        Quaternionf q = ballisticsQuaternion(yaw, BALLISTICS_QUAT.get());
        GameAccess.call(BULLET, "updateBallisticsAimReticleQuaternion", null, BALLISTICS_QUAT_ARGS,
                id, q.x, q.y, q.z, q.w);
        lastBallisticsId = id;
        lastBallisticsYaw = yaw;
    }

    /** Reproject LineDrawer.DrawIsoLine bullet tracers and world lines when rotated. */
    public static boolean drawIsoLine(float x0, float y0, float z0, float x1, float y1, float z1,
                                      float r, float g, float b, float a, float startThickness, float endThickness) {
        RotationCamera.Snapshot rotation = lineRotation();
        if (rotation == null) return false;
        float[] from = LINE_FROM.get(), to = LINE_TO.get();
        if (!rotation.project(x0, y0, z0, from) || !rotation.project(x1, y1, z1, to)) return true;
        float zoom = rotation.zoom();
        GameAccess.call(LINES, "drawLine", null, DRAW_LINE_FLOAT_ARGS,
                from[0] * zoom, from[1] * zoom, to[0] * zoom, to[1] * zoom,
                r, g, b, a, startThickness, endThickness);
        return true;
    }

    public static boolean drawIsoLine(float x0, float y0, float z0, float x1, float y1, float z1,
                                      float r, float g, float b, float a, int thickness) {
        RotationCamera.Snapshot rotation = lineRotation();
        if (rotation == null) return false;
        float[] from = LINE_FROM.get(), to = LINE_TO.get();
        if (!rotation.project(x0, y0, z0, from) || !rotation.project(x1, y1, z1, to)) return true;
        float zoom = rotation.zoom();
        GameAccess.call(LINES, "drawLine", null, DRAW_LINE_INT_ARGS,
                from[0] * zoom, from[1] * zoom, to[0] * zoom, to[1] * zoom,
                r, g, b, a, thickness);
        return true;
    }

    private static RotationCamera.Snapshot lineRotation() {
        RotationCamera.Snapshot rotation = RotationLayers.current();
        if (rotation != null) return rotation;
        if (!RotationCamera.active() || IsometricBridge.capturing() || IsometricBridge.rendering()) return null;
        Object frameState = GameAccess.field("zombie.iso.IsoCamera", "frameState", null);
        if (frameState != null
                && ((Number) GameAccess.field(frameState.getClass().getName(), "playerIndex", frameState)).intValue() != 0)
            return null;
        return RotationCamera.displaySnapshot();
    }

    public static float aimCoordinate(int player, float x, float y, float z, boolean axisX, float original) {
        if (player != 0 || !PLAYER_SCOPE.get() || !RotationCamera.active() || IsometricBridge.capturing()) return original;
        Object core = GameAccess.staticCall("zombie.core.Core", "getInstance");
        float zoom = ((Number) GameAccess.call("zombie.core.Core", "getZoom", core, INT, player)).floatValue();
        if (!(zoom > 0f)) return original;
        // AimingReticle.getX/Y and IsoUtils consume offscreen pixels; ground consumes screen pixels.
        return screenToWorld(player, x / zoom, y / zoom, z, axisX, original);
    }

    public static void movement(Object player, Vector2 direction) {
        if (!RotationCamera.active() || direction == null || !localPlayer(player)
                || GameAccess.call("zombie.characters.IsoGameCharacter", "getVehicle", player, NO_ARGS) != null) return;
        float x = direction.x, y = direction.y;
        double angle = Math.toRadians(RotationCamera.yawDegrees());
        direction.set((float) (Math.cos(angle) * x - Math.sin(angle) * y),
                (float) (Math.sin(angle) * x + Math.cos(angle) * y));
    }

    private static boolean localPlayer(Object player) {
        Object[] players = (Object[]) GameAccess.field("zombie.characters.IsoPlayer", "players", null);
        return players != null && players.length > 0 && player != null && player == players[0];
    }

    private RotationInteraction() {}
}
