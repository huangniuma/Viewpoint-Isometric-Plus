package vpiso;

public final class Main {
    public static final String VERSION = "0.3.2";
    public static volatile boolean compatible;
    private static volatile int modules;
    private static boolean started, fixed;
    static synchronized void freeze() { fixed = true; }
    static boolean lighting() { return (modules & 1) != 0; }
    static boolean models() { return (modules & 2) != 0; }

    // ZombieBuddy appends each approved JAR to the system loader before calling its Main.
    // Its automatic scan covers only the exact entry package. Register our common package once.
    public static synchronized void install(String version, int module) {
        if (!VERSION.equals(version) || (module != 1 && module != 2)) {
            started = true;
            compatible = false;
            modules = 0;
            System.err.println("[VPISO] Module mismatch. Update both modules together and restart.");
            return;
        }
        if (fixed && (modules & module) == 0) {
            System.err.println("[VPISO] Mod list changed after settings initialization. Restart the game.");
            return;
        }
        if (!started) {
            started = true;
            main(null);
            if (!compatible) return;
            compatible = false;
            me.zed_0xff.zombie_buddy.PatchEngine.applyPatches("vpiso", null);
            compatible = true;
        }
        if (compatible) modules |= module;
    }
    public static void main(String[] args) {
        try {
            var resource = ClassLoader.getSystemResource("viewpoint/FP.class");
            if (resource == null || !(resource.openConnection() instanceof java.net.JarURLConnection connection)) {
                throw new IllegalStateException("Viewpoint.jar resource unavailable");
            }
            var digest = java.security.MessageDigest.getInstance("SHA-256");
            try (var input = connection.getJarFileURL().openStream()) {
                byte[] bytes = new byte[65536];
                int size;
                while ((size = input.read(bytes)) > 0) digest.update(bytes, 0, size);
            }
            String hash = java.util.HexFormat.of().formatHex(digest.digest());
            boolean original = hash.equals("8d0d5a73227d3ba0724cab076f621435ebaed8ed2c73bfaf7d32a90b0a249e1f");
            compatible = original || hash.equals("5094c574ec906308dfdad8fbba67c63ba7dbbb2364f1647093fa43772082c485");
            System.out.println(compatible
                ? "[VPISO] Viewpoint Isometric Plus " + VERSION + " / Viewpoint " + (original ? "0.1.7" : "0.1.7.2") + " verified."
                : "[VPISO] inactive: unsupported Viewpoint.jar SHA-256 " + hash);
        } catch (Exception error) {
            System.out.println("[VPISO] inactive: " + error);
        }
    }
}
