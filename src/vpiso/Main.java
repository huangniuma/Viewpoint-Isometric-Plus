package vpiso;

public final class Main {
    public static final String VERSION = "0.3.6";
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
        compatible = false;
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
            // The building hotfix kept the same mod version. Verify the loaded bytes,
            // including when more than one copy of Viewpoint is installed.
            String build = switch (hash) {
                case "8d0d5a73227d3ba0724cab076f621435ebaed8ed2c73bfaf7d32a90b0a249e1f" -> "0.1.7";
                case "5094c574ec906308dfdad8fbba67c63ba7dbbb2364f1647093fa43772082c485" -> "0.1.7.2";
                case "2acbefd11a7676c28efa661d440967c75ae992156b6ea52b2b35b38597f7f4bc" -> "0.1.7.2";
                default -> null;
            };
            if (build != null) {
                compatible = true;
                System.out.println("[VPISO] Viewpoint Isometric Plus " + VERSION + " / Viewpoint " + build + " verified. SHA-256 " + hash);
            } else {
                String mismatch = verifyViewpointAbi();
                compatible = mismatch == null;
                System.out.println(compatible
                    ? "[VPISO] Viewpoint Isometric Plus " + VERSION + " / Viewpoint ABI-verified (unpinned SHA-256 " + hash + ")"
                    : "[VPISO] inactive: unsupported Viewpoint.jar SHA-256 " + hash + " (" + mismatch + ")");
            }
        } catch (Exception error) {
            System.out.println("[VPISO] inactive: " + error);
        }
    }

    /** Structural ABI gate for Viewpoint hotfixes whose JAR SHA-256 is not yet pinned. Never initializes Viewpoint classes. */
    private static String verifyViewpointAbi() {
        ClassLoader loader = Main.class.getClassLoader();
        String[][] methods = {
            {"viewpoint.FP", "renderWorld", "resetCaches", "viewOff"},
            {"viewpoint.Hooks", "cursorRendering", "framerateUncapped", "gameLoaded", "lockFps", "skipWeatherFx"},
            {"viewpoint.IsoUpkeep", "frame"},
            {"viewpoint.IsoUpkeep$Job", "render"},
            {"viewpoint.LootLua", "viewOn"},
            {"viewpoint.MouseLua", "worldX", "worldY"},
            {"viewpoint.building.BuildDriver", "frame"},
            {"viewpoint.camera.MovePose", "turn"},
            {"viewpoint.far.FarWorld", "update"},
            {"viewpoint.far.Relief", "frame"},
            {"viewpoint.game.ChunkQueue", "entered"},
            {"viewpoint.game.WorldText", "snapshot"},
            {"viewpoint.input.Look", "onUpdateMouseCursor"},
            {"viewpoint.interact.LootMenu", "snapshot"},
            {"viewpoint.interact.MouseTargets", "fresh", "object"},
            {"viewpoint.light.Headlights", "seen"},
            {"viewpoint.models.CharacterLooks", "forget"},
            {"viewpoint.models.Characters", "behind", "flag", "inRange"},
            {"viewpoint.models.Models", "own"},
            {"viewpoint.platform.AheadPlan", "settings"},
            {"viewpoint.platform.BuildPin", "supported"},
            {"viewpoint.platform.GlProgram", "set", "use", "pack", "has"},
            {"viewpoint.platform.Graphics", "declarePack", "inUse", "irisInUse"},
            {"viewpoint.platform.IrisPacks", "active"},
            {"viewpoint.platform.LiveSettings$Toggle", "get"},
            {"viewpoint.platform.SettingsPages", "body", "header", "more", "section"},
            {"viewpoint.platform.SettingsWindow", "update"},
            {"viewpoint.platform.ShaderPacks", "active", "find", "live"},
            {"viewpoint.platform.Shaders", "read"},
            {"viewpoint.platform.Theme", "fonts"},
            {"viewpoint.render.CameraClear", "frame"},
            {"viewpoint.render.FrameGenPass", "capture"},
            {"viewpoint.render.FrameStream", "reserve"},
            {"viewpoint.render.GrassPass", "draw", "grownFor", "viewing"},
            {"viewpoint.render.IrisMode", "draw"},
            {"viewpoint.render.KeptPicture", "keep"},
            {"viewpoint.render.MeshArena", "allocate", "takeSlot"},
            {"viewpoint.render.Meshes", "bucket", "collect", "collectPlants", "draw", "drawPlanned", "prepare"},
            {"viewpoint.render.ModelPass", "<init>", "glass"},
            {"viewpoint.render.PackDraws", "collect", "collected", "draw"},
            {"viewpoint.render.PackModels", "upload"},
            {"viewpoint.render.ReflectionGate", "open"},
            {"viewpoint.render.Retirement", "freePassed", "collect", "drawn"},
            {"viewpoint.render.ShadowPass", "draw", "drawCascades", "resize", "sunUniforms"},
            {"viewpoint.render.TargetOutline", "mask"},
            {"viewpoint.render.TemporalPass", "begin", "resolve"},
            {"viewpoint.render.VendorInputs", "describe", "draw"},
            {"viewpoint.render.WaveTile", "draw"},
            {"viewpoint.render.WorldRenderer", "begin", "prepare", "drawOutlines", "drawTranslucent", "drawWeather", "finish", "off"},
            {"viewpoint.sim.SkeletonPort", "animated", "updating", "updatingUnmodelled"},
            {"viewpoint.upscale.UpscaleNeeds", "of"},
            {"viewpoint.world.ChunkBuilds", "buildBudget"},
            {"viewpoint.world.ChunkWalk", "inView"},
            {"viewpoint.world.Cook", "mesh"},
            {"viewpoint.world.Cook$Cooker", "claim", "models", "page", "plant", "run"},
            {"viewpoint.world.PackGather", "object"},
            {"viewpoint.world.PlantGather", "plantPart"},
            {"viewpoint.world.Recipe", "model"},
            {"viewpoint.world.WorldMesher", "drawnElsewhere"}
        };
        String[][] fields = {
            {"viewpoint.FP", "frameNumber"},
            {"viewpoint.core.Frame", "camX", "camY", "camZ", "scene", "number"},
            {"viewpoint.core.View", "enabled"},
            {"viewpoint.platform.Graphics", "modern", "FRAME_GENERATION"},
            {"viewpoint.platform.Pipeline", "upscaler", "reflections", "water", "clouds", "atmosphere"},
            {"viewpoint.platform.ShaderPack", "id", "base", "builtIn", "options"},
            {"viewpoint.render.FrameContext", "scene", "pipeline", "viewProjection", "invViewProjection"},
            {"viewpoint.render.SceneData", "sunStrength", "originX", "originY", "originZ", "models"},
            {"viewpoint.render.ShadowPass", "cascades", "matrix", "reach", "size", "layers", "valid"},
            {"viewpoint.render.WorldRenderer", "ready", "shadows", "models", "targets", "floors", "nearLight", "weatherMap", "frame"}
        };
        try {
            for (String[] entry : methods) {
                Class<?> type = Class.forName(entry[0], false, loader);
                var declared = type.getDeclaredMethods();
                for (int i = 1; i < entry.length; i++) {
                    String member = entry[i];
                    if ("<init>".equals(member)) {
                        if (type.getDeclaredConstructors().length == 0) return "missing " + entry[0] + ".<init>";
                        continue;
                    }
                    boolean found = false;
                    for (var m : declared) {
                        if (m.getName().equals(member)) { found = true; break; }
                    }
                    if (!found) return "missing " + entry[0] + "." + member;
                }
            }
            for (String[] entry : fields) {
                Class<?> type = Class.forName(entry[0], false, loader);
                for (int i = 1; i < entry.length; i++) {
                    type.getDeclaredField(entry[i]);
                }
            }
            return null;
        } catch (Throwable error) {
            return error.getClass().getSimpleName() + ": " + error.getMessage();
        }
    }
}
