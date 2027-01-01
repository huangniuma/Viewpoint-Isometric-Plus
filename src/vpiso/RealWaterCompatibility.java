package vpiso;

import java.lang.reflect.Field;
import java.lang.reflect.Method;

/**
 * Optional Real Water (com.realwater, Workshop 3832474484) integration.
 * Real Water renders live shallow-water waves, swimming refraction, wakes, fish,
 * reflections, glints, caustics, foam and spray through PZ's native WaterShader.
 * Keep the user's VP water toggle saved while automatically yielding the extra VP
 * water overlay so Real Water's surface is never overwritten in classic or 3D mode.
 */
public final class RealWaterCompatibility {
    private static volatile boolean found = present();
    private static volatile Field surfaceField, seeThroughField;
    private static volatile boolean fieldsResolved;
    private static volatile Method sprayQueue;
    private static volatile boolean sprayResolved;
    private static volatile boolean announced;

    private static boolean present() {
        try {
            Class.forName("com.realwater.Rw", false, RealWaterCompatibility.class.getClassLoader());
            return true;
        } catch (ClassNotFoundException | NoClassDefFoundError absent) {
            return false;
        }
    }

    static void newSession() {
        if (!found) found = present();
    }

    public static boolean loaded() { return found; }

    /** True when Real Water is loaded and actively rendering its surface or see-through pass. */
    public static boolean active() {
        if (!found) return false;
        if (!fieldsResolved) {
            try {
                Class<?> rw = Class.forName("com.realwater.Rw", false, RealWaterCompatibility.class.getClassLoader());
                Field s = rw.getDeclaredField("surface");
                s.setAccessible(true);
                Field st = rw.getDeclaredField("seeThrough");
                st.setAccessible(true);
                surfaceField = s;
                seeThroughField = st;
            } catch (Throwable ignored) {
                surfaceField = null;
                seeThroughField = null;
            }
            fieldsResolved = true;
        }
        try {
            if (surfaceField != null && seeThroughField != null) {
                return surfaceField.getBoolean(null) || seeThroughField.getBoolean(null);
            }
        } catch (Throwable ignored) {}
        return true;
    }

    /** Suppress VP's separate water overlay when Real Water owns the water surface. */
    public static IsometricEffects effects(IsometricEffects selected) {
        if (!active()) return selected;
        if (selected.water() && !announced) {
            announced = true;
            System.out.println("[VPISO] Real Water detected; preserving Real Water surface and suppressing duplicate VP water overlay.");
        }
        return selected.withWater(false);
    }

    /**
     * In unrotated 3D model mode, NativeWater replaces FBORenderCell.renderWater so
     * Real Water's Patch_RwSpray hook on renderWater is bypassed; bridge RwSpray.queue()
     * cleanly when Real Water is active so splash droplets and bubbles still appear.
     */
    public static void queueSpray(RotationCamera.Snapshot rotation) {
        if (rotation != null || !active()) return;
        if (!sprayResolved) {
            try {
                Class<?> cls = Class.forName("com.realwater.RwSpray", false, RealWaterCompatibility.class.getClassLoader());
                Method m = cls.getDeclaredMethod("queue");
                m.setAccessible(true);
                sprayQueue = m;
            } catch (Throwable ignored) {
                sprayQueue = null;
            }
            sprayResolved = true;
        }
        Method m = sprayQueue;
        if (m == null) return;
        try {
            m.invoke(null);
        } catch (Throwable ignored) {
            sprayQueue = null;
        }
    }

    private RealWaterCompatibility() {}
}
