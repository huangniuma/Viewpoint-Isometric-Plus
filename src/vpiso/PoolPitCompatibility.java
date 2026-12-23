package vpiso;

/** Optional PoolPit integration; its own mesh/shader hooks remain authoritative. */
public final class PoolPitCompatibility {
    private static volatile boolean found = present();

    private static boolean present() {
        try {
            Class.forName("poolpitvp.PoolPitVP", false, PoolPitCompatibility.class.getClassLoader());
            return true;
        } catch (ClassNotFoundException | NoClassDefFoundError absent) { return false; }
    }

    // ZombieBuddy can attach the optional JAR after our settings are registered.
    // Only retry a miss at a session boundary, never for every rendered chunk.
    static void newSession() { if (!found) found = present(); }
    public static boolean loaded() { return found; }
    public static boolean nativeWater(boolean available) { return available && !found; }
    public static IsometricEffects effects(IsometricEffects selected) {
        return found ? selected.withWater(false) : selected;
    }
    private PoolPitCompatibility() {}
}
