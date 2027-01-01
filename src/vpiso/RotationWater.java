package vpiso;

import java.lang.reflect.Field;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;
import org.joml.Matrix4f;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL20;

/** Reprojects native water geometry and its world-anchored pattern, preserving the native shader. */
public final class RotationWater {
    private static final String WATER = "zombie.iso.IsoWater";
    private static final String DATA = "zombie.iso.IsoWater$RenderData";
    private static final String SQUARE = "zombie.iso.IsoGridSquare";
    private static final String UNIT = "zombie.core.opengl.ShaderUnit";
    private static final Map<Object, List<Batch>> BATCHES = new IdentityHashMap<>();
    private static final ThreadLocal<Batch> DRAWING = new ThreadLocal<>();
    private static final Set<String> ANNOUNCED = new HashSet<>();
    private static volatile boolean pzoCacheChecked;
    private static volatile Field pzoCacheCount, pzoCacheIds, pzoCacheSources;
    private static final Pattern ENTRY = Pattern.compile("mainImage\\(\\s*[^,]+\\s*,\\s*vec2\\(\\s*gl_FragCoord\\.x\\s*/\\s*WViewport\\.z\\s*,\\s*1\\.0\\s*-\\s*gl_FragCoord\\.y\\s*/\\s*WViewport\\.w\\s*\\)\\s*\\)\\s*;");
    private static final Pattern SURFACE_UV = Pattern.compile("vec2\\s+uv\\s*=\\s*vec2\\(\\s*fragCoord\\.x\\s*\\*\\s*WOffset\\.z\\s*\\*\\s*0\\.0008\\s*,\\s*fragCoord\\.y\\s*\\*\\s*WOffset\\.a\\s*\\*\\s*0\\.0008\\s*\\)\\s*\\+\\s*WOffset\\.xy\\s*\\*\\s*0\\.0008\\s*;");
    private static final String HEADER_ANCHOR = "uniform float WParamRainIntensity;";
    private static final String GLSL = """
        // VPISO_ROTATED_NATIVE_WATER
        uniform float vpIsoWaterRotation;
        uniform mat4 vpIsoWaterInverse;
        uniform vec4 vpIsoWaterNativeX, vpIsoWaterNativeY;
        uniform vec4 vpIsoWaterViewport;
        uniform float vpIsoWaterLevel;
        uniform vec2 vpIsoWaterCam;
        uniform vec2 vpIsoWaterRight;
        vec3 vpIsoWaterScene() {
          vec2 uv=(gl_FragCoord.xy-vpIsoWaterViewport.xy)/vpIsoWaterViewport.zw;
          vec4 a=vpIsoWaterInverse*vec4(uv*2.0-1.0,-1.0,1.0);
          vec4 b=vpIsoWaterInverse*vec4(uv*2.0-1.0, 1.0,1.0);
          a/=a.w; b/=b.w;
          return mix(a.xyz,b.xyz,(vpIsoWaterLevel-a.y)/(b.y-a.y));
        }
        vec2 vpIsoWaterWorld() {
          vec3 scene=vpIsoWaterScene();
          return vpIsoWaterCam-scene.xz;
        }
        vec2 vpIsoWaterToScreen(vec2 w) {
          if (vpIsoWaterRotation < 0.5) return vec2(w.x-w.y,w.x+w.y)*0.70710678;
          vec2 downW=vec2(-vpIsoWaterRight.y,vpIsoWaterRight.x);
          return vec2(dot(w,vpIsoWaterRight),dot(w,downW));
        }
        vec2 vpIsoWaterFromScreen(vec2 s) {
          if (vpIsoWaterRotation < 0.5) return vec2(s.x*0.5+s.y,s.y-s.x*0.5);
          vec2 downW=vec2(-vpIsoWaterRight.y,vpIsoWaterRight.x);
          return vpIsoWaterRight*(s.x*0.70710678)+downW*(s.y*1.41421356);
        }
        vec2 vpIsoWaterTowardCam() {
          if (vpIsoWaterRotation < 0.5) return vec2(1.0,1.0);
          return vec2(-vpIsoWaterRight.y,vpIsoWaterRight.x)*1.41421356;
        }
        vec4 vpIsoWaterLight(vec4 l) {
          if (vpIsoWaterRotation < 0.5) return l;
          vec2 xz=vpIsoWaterToScreen(vec2(l.x+l.z,l.z-l.x)*0.70710678);
          return vec4(xz.x,l.y,xz.y,l.w);
        }
        vec2 vpIsoWaterSurfaceUV(vec2 fragCoord) {
          if (vpIsoWaterRotation < 0.5)
            return vec2(fragCoord.x*WOffset.z*0.0008,fragCoord.y*WOffset.a*0.0008)+WOffset.xy*0.0008;
          vec3 scene=vpIsoWaterScene();
          vec4 delta=vec4(-scene.x,-scene.z,scene.y/2.4494896,1.0);
          // The native shader's final water coordinates are absolute isometric pixels.
          // Do not convert through another viewport/zoom and apply WOffset a second time.
          return vec2(dot(vpIsoWaterNativeX,delta),dot(vpIsoWaterNativeY,delta))*0.0008;
        }
        """;

    private record Batch(int start, int end, RotationCamera.Snapshot camera, float plane,
                         float[] nativeX, float[] nativeY, float rightX, float rightY) {}

    /** Native RenderData.clear marks buffer reuse even after the addon stops producing water. */
    public static void clear(Object data) {
        synchronized (BATCHES) { BATCHES.remove(data); }
    }

    /** Call for every native producer append, including unrotated frames (camera == null). */
    public static void reproject(Object data, List<?> squares, int start, int end, RotationCamera.Snapshot camera) {
        if (start == 0 || camera == null) clear(data);
        if (camera == null || end <= start) return;
        if (end - start != squares.size())
            throw new IllegalStateException("Native water append no longer matches its source squares");
        float[] vertices = (float[]) GameAccess.field(DATA, "data", data);
        float[] point = new float[3];
        for (int square = start; square < end; square++) {
            Object original = squares.get(square - start);
            double x = number(GameAccess.field(SQUARE, "x", original));
            double y = number(GameAccess.field(SQUARE, "y", original));
            double z = number(GameAccess.field(SQUARE, "z", original));
            Object geometry = GameAccess.call(SQUARE, "getWater", original);
            float[] geometryX = (float[]) GameAccess.field("zombie.iso.IsoWaterGeometry", "x", geometry);
            float[] geometryY = (float[]) GameAccess.field("zombie.iso.IsoWaterGeometry", "y", geometry);
            double bx = nativeScreen("XToScreen", (float)x, (float)y, (float)z);
            double by = nativeScreen("YToScreen", (float)x, (float)y, (float)z);
            double ex = nativeScreen("XToScreen", (float)x + 1, (float)y, (float)z) - bx;
            double ey = nativeScreen("YToScreen", (float)x + 1, (float)y, (float)z) - by;
            double sx = nativeScreen("XToScreen", (float)x, (float)y + 1, (float)z) - bx;
            double sy = nativeScreen("YToScreen", (float)x, (float)y + 1, (float)z) - by;
            double determinant = ex * sy - sx * ey;
            if (Math.abs(determinant) < 1e-7) throw new IllegalStateException("Native water projection is singular");
            for (int corner = 0; corner < 4; corner++) {
                // Follow the actual native geometry order and its small shoreline overlaps.
                double dx = geometryX[corner] - bx, dy = geometryY[corner] - by;
                double wx = x + (dx * sy - sx * dy) / determinant;
                double wy = y + (ex * dy - dx * ey) / determinant;
                if (!camera.project(wx, wy, z, point))
                    throw new IllegalStateException("Cannot project native water corner");
                int offset = square * 32 + corner * 8;
                // Keep raster coordinates local. Adding and cancelling native map offsets
                // loses subpixel precision, enough to reverse the coplanar shore depth test.
                vertices[offset + 4] = point[0] * camera.zoom();
                vertices[offset + 5] = point[1] * camera.zoom();
                // Original depth biases use another depth encoding. The rotated path uses VP depth.
                vertices[offset + 7] = point[2] + .000001f;
            }
        }
        float[] nx = new float[4], ny = new float[4];
        float baseX = nativeScreen("XToScreen", camera.camX(), camera.camY(), camera.camZ());
        float baseY = nativeScreen("YToScreen", camera.camX(), camera.camY(), camera.camZ());
        // These are the fixed offsets applied by the original WaterShader.updateWaterParams.
        nx[3] = baseX - 90000f; ny[3] = baseY - 640000f;
        for (int axis = 0; axis < 3; axis++) {
            float x = camera.camX() + (axis == 0 ? 1 : 0);
            float y = camera.camY() + (axis == 1 ? 1 : 0);
            float z = camera.camZ() + (axis == 2 ? 1 : 0);
            nx[axis] = nativeScreen("XToScreen", x, y, z) - baseX;
            ny[axis] = nativeScreen("YToScreen", x, y, z) - baseY;
        }
        float level = number(GameAccess.field(SQUARE, "z", squares.get(0)));
        Matrix4f view = camera.view();
        double rx = -view.m00(), ry = -view.m20();
        double rlen = Math.hypot(rx, ry);
        float rightX = rlen > 1e-6 ? (float) (rx / rlen) : 0.70710678f;
        float rightY = rlen > 1e-6 ? (float) (ry / rlen) : -0.70710678f;
        Batch batch = new Batch(start, end, camera, (level - camera.camZ()) * 2.4494896f, nx, ny, rightX, rightY);
        synchronized (BATCHES) { BATCHES.computeIfAbsent(data, ignored -> new ArrayList<>()).add(batch); }
    }

    public static Object enter(int player, int start, boolean shore) {
        Batch previous = DRAWING.get(), next = null;
        Object sprites = GameAccess.field("zombie.core.SpriteRenderer", "instance", null);
        int state = ((Number) GameAccess.call("zombie.core.SpriteRenderer", "getRenderStateIndex", sprites)).intValue();
        Object water = GameAccess.staticCall(WATER, "getInstance");
        Object data = ((Object[][]) GameAccess.field(WATER, shore ? "renderDataShore" : "renderData", water))[state][player];
        synchronized (BATCHES) {
            List<Batch> batches = BATCHES.get(data);
            if (batches != null) for (Batch batch : batches) if (start >= batch.start && start < batch.end) {
                next = batch;
                break;
            }
        }
        if (next == null) DRAWING.remove(); else DRAWING.set(next);
        return previous;
    }

    public static void leave(Object previous) {
        if (previous == null) DRAWING.remove(); else DRAWING.set((Batch) previous);
    }

    /** Paired with local vertices, only inside the queued rotated native water draw. */
    public static void projection(Matrix4f matrix) {
        Batch batch = DRAWING.get();
        if (batch == null) return;
        matrix.setOrtho(0f, batch.camera.width() * batch.camera.zoom(),
                batch.camera.height() * batch.camera.zoom(), 0f, -1f, 1f);
    }

    /** The original renderer has bound its shader and uploaded all normal water uniforms. */
    public static void uniforms() {
        int program = GL11.glGetInteger(GL20.GL_CURRENT_PROGRAM);
        if (program == 0) return;
        int enabled = GL20.glGetUniformLocation(program, "vpIsoWaterRotation");
        if (enabled < 0) return;
        Batch batch = DRAWING.get();
        GL20.glUniform1f(enabled, batch == null ? 0f : 1f);
        if (batch == null) return;
        GL20.glUniformMatrix4fv(GL20.glGetUniformLocation(program, "vpIsoWaterInverse"), false,
                batch.camera.inverse().get(new float[16]));
        vector(program, "vpIsoWaterNativeX", batch.nativeX);
        vector(program, "vpIsoWaterNativeY", batch.nativeY);
        int[] viewport = new int[4]; GL11.glGetIntegerv(GL11.GL_VIEWPORT, viewport);
        GL20.glUniform4f(GL20.glGetUniformLocation(program, "vpIsoWaterViewport"),
                viewport[0], viewport[1], viewport[2], viewport[3]);
        GL20.glUniform1f(GL20.glGetUniformLocation(program, "vpIsoWaterLevel"), batch.plane);
        int camLoc = GL20.glGetUniformLocation(program, "vpIsoWaterCam");
        if (camLoc >= 0) GL20.glUniform2f(camLoc, batch.camera.camX(), batch.camera.camY());
        int rightLoc = GL20.glGetUniformLocation(program, "vpIsoWaterRight");
        if (rightLoc >= 0) GL20.glUniform2f(rightLoc, batch.rightX, batch.rightY);
    }

    /**
     * Runs right after ShaderUnit.compile finishes so any loadShaderFile water hook
     * (such as Real Water) has already emitted its fragment source regardless of load order.
     */
    public static void onUnitCompiled(Object unit) {
        if (unit == null) return;
        String path = (String) GameAccess.call(UNIT, "getFileName", unit);
        if (!isWaterFragment(path)) return;
        int glId = ((Number) GameAccess.call(UNIT, "getGLID", unit)).intValue();
        if (glId == 0) return;
        String original = GL20.glGetShaderSource(glId);
        if (original == null || original.isEmpty()) return;
        String adapted = rewrite(path, original);
        if (adapted.equals(original)) return;
        GL20.glShaderSource(glId, adapted);
        GL20.glCompileShader(glId);
        if (GL20.glGetShaderi(glId, GL20.GL_COMPILE_STATUS) == 0) {
            String log = GL20.glGetShaderInfoLog(glId);
            System.out.println("[VPISO] rotated water shader adaptation failed for " + path
                    + "; restoring original shader:\n" + log);
            GL20.glShaderSource(glId, original);
            GL20.glCompileShader(glId);
            return;
        }
        syncPzoProgramCache(glId, adapted);
    }

    /**
     * If PZO's ProgramCache deferred compilation during ShaderUnit.compile, update its buffered
     * source string so ProgramCache.load hashes the adapted shader instead of loading a stale binary.
     */
    private static void syncPzoProgramCache(int glId, String adapted) {
        if (!pzoCacheChecked) {
            try {
                Class<?> cache = Class.forName("pzopt.ProgramCache", false, RotationWater.class.getClassLoader());
                Field count = cache.getDeclaredField("count");
                Field ids = cache.getDeclaredField("ids");
                Field sources = cache.getDeclaredField("sources");
                count.setAccessible(true);
                ids.setAccessible(true);
                sources.setAccessible(true);
                pzoCacheCount = count;
                pzoCacheIds = ids;
                pzoCacheSources = sources;
            } catch (Throwable ignored) {
                pzoCacheCount = null;
                pzoCacheIds = null;
                pzoCacheSources = null;
            }
            pzoCacheChecked = true;
        }
        Field countField = pzoCacheCount, idsField = pzoCacheIds, sourcesField = pzoCacheSources;
        if (countField == null || idsField == null || sourcesField == null) return;
        try {
            int count = countField.getInt(null);
            int[] ids = (int[]) idsField.get(null);
            String[] sources = (String[]) sourcesField.get(null);
            if (ids == null || sources == null) return;
            int limit = Math.min(count, Math.min(ids.length, sources.length));
            for (int i = limit - 1; i >= 0; i--) {
                if (ids[i] == glId) {
                    sources[i] = adapted;
                    break;
                }
            }
        } catch (Throwable ignored) {}
    }

    private static boolean isWaterFragment(String path) {
        if (path == null) return false;
        String file = path.replace('\\', '/').toLowerCase(Locale.ROOT);
        return file.equals("water.frag") || file.equals("water_hq.frag")
                || file.endsWith("/water.frag") || file.endsWith("/water_hq.frag");
    }

    public static String rewrite(String path, String source) {
        if (source == null || !isWaterFragment(path)) return source;
        String changed = source;
        if (!changed.contains("VPISO_ROTATED_NATIVE_WATER")) {
            if (!ENTRY.matcher(changed).find()) return source;
            var surface = SURFACE_UV.matcher(changed);
            if (!surface.find()) return source;
            changed = surface.replaceFirst("vec2 uv = vpIsoWaterSurfaceUV(fragCoord);");
            // Place rotation helpers before WParamRainIntensity so third-party water hooks
            // that inject functions right after WParamRainIntensity can call them cleanly.
            int anchor = changed.indexOf(HEADER_ANCHOR);
            if (anchor < 0) anchor = changed.indexOf("void mainImage");
            if (anchor < 0) return source;
            changed = changed.substring(0, anchor) + GLSL + '\n' + changed.substring(anchor);
        }
        changed = adaptRealWater(changed);
        changed = adaptPzoWater(changed);
        if (!changed.equals(source)) {
            boolean realWater = changed.contains("VPISO_ROTATED_REAL_WATER");
            String key = path.replace('\\', '/').toLowerCase(Locale.ROOT) + ":" + realWater;
            boolean report;
            synchronized (ANNOUNCED) { report = ANNOUNCED.add(key); }
            if (report) {
                System.out.println("[VPISO] rotated water shader adapted: " + path
                        + " (realWater=" + realWater + ")");
            }
        }
        return changed;
    }

    /** Guards optional PZO screen-space water passes that assume unrotated gl_FragCoord mapping. */
    private static String adaptPzoWater(String source) {
        if (source.contains("VPISO_ROTATED_PZO_WATER")) return source;
        boolean hasLq = source.contains("void pzLqRead() {");
        boolean hasCloud = source.contains("float pzCloudWater() {");
        if (!hasLq && !hasCloud) return source;
        String s = source;
        String marker = "// VPISO_ROTATED_PZO_WATER\n";
        if (hasLq) {
            s = s.replace("void pzLqRead() {",
                    marker + "void pzLqRead() {\n\tif (vpIsoWaterRotation > 0.5) return;");
            marker = "";
        }
        if (hasCloud) {
            s = s.replace("float pzCloudWater() {",
                    marker + "float pzCloudWater() {\n\tif (vpIsoWaterRotation > 0.5) return 1.0;");
        }
        return s;
    }

    /** Adapts Real Water's world-position decoders, directional vectors, and depth math for rotated 3D view. */
    private static String adaptRealWater(String source) {
        if (source.contains("VPISO_ROTATED_REAL_WATER")) return source;
        boolean hasSurface = source.contains("vec2 rwGround()");
        boolean hasLake = source.contains("vec2 vxW = vec2(vxV + vxU, vxV - vxU) * 0.5;");
        if (!hasSurface && !hasLake) return source;
        String s = source;
        if (hasSurface) {
            s = s.replace("vec2 rwGround() {",
                    "// VPISO_ROTATED_REAL_WATER\nvec2 rwGround() {\n\tif (vpIsoWaterRotation > 0.5) return vpIsoWaterWorld();");
            s = s.replace("vec2(0.9798 * t)", "(vpIsoWaterTowardCam() * (0.9798 * t))");
            s = s.replace("vec2(0.9798 * t2)", "(vpIsoWaterTowardCam() * (0.9798 * t2))");
            s = s.replace("vec2(0.9798 * hit)", "(vpIsoWaterTowardCam() * (0.9798 * hit))");
            s = s.replace("vec2 sl = vec2(rwSlope.x - rwSlope.y, rwSlope.x + rwSlope.y) * 0.70710678;",
                    "vec2 sl = vpIsoWaterToScreen(rwSlope);");
            s = s.replace("vec3 rwNf = normalize(vec3((rwSlope.y - rwSlope.x) * 0.70710678, 1.0, -(rwSlope.x + rwSlope.y) * 0.70710678));",
                    "vec2 vpRwSlF = vpIsoWaterToScreen(rwSlope); vec3 rwNf = normalize(vec3(-vpRwSlF.x, 1.0, -vpRwSlF.y));");
            s = s.replace("vec2(-rwSlope.x + rwSlope.y, rwSlope.x + rwSlope.y) * 12.0",
                    "(vpIsoWaterToScreen(rwSlope) * vec2(-1.41421356, 1.41421356)) * 12.0");
            s = s.replace("vec2 rwQf = rwP - vec2(0.9 * rwBedM);",
                    "vec2 rwQf = rwP - vpIsoWaterTowardCam() * (0.9 * rwBedM);");
            s = s.replace("vec2 rwQ = rwP - vec2(0.49 * rwL2 / 1.6);",
                    "vec2 rwQ = rwP - vpIsoWaterTowardCam() * (0.49 * rwL2 / 1.6);");
            s = s.replace("rwD = vDepth - 0.001 + 0.00004 - clamp(rwH, -0.3, 0.3) * 0.0037712;",
                    "rwD = vpIsoWaterRotation > 0.5 ? vDepth : (vDepth - 0.001 + 0.00004 - clamp(rwH, -0.3, 0.3) * 0.0037712);");
            s = s.replace("float rwL = (rwBack - rwD) / 0.0023570226;",
                    "float vpRwDepthK = vpIsoWaterRotation > 0.5 ? 0.0019497 : 0.0023570226;\n\tfloat rwL = (rwBack - rwD) / vpRwDepthK;");
            s = s.replace("float rwL2 = (texture2D(RwDepth, rwUV2).r - rwD) / 0.0023570226;",
                    "float rwL2 = (texture2D(RwDepth, rwUV2).r - rwD) / vpRwDepthK;");
            s = s.replace("float k = 0.0023570226;",
                    "float k = vpIsoWaterRotation > 0.5 ? 0.0019497 : 0.0023570226;");
            s = s.replace("float d0 = vDepth - 0.001 - clamp(rwH, -0.3, 0.3) * 0.0037712;",
                    "float d0 = vpIsoWaterRotation > 0.5 ? vDepth : (vDepth - 0.001 - clamp(rwH, -0.3, 0.3) * 0.0037712);");
            s = s.replace("vec2 s = vec2(2.0 * (o.x - o.y), o.x + o.y) * k;",
                    "vec2 s = (vpIsoWaterToScreen(o) * vec2(2.82842712, 1.41421356)) * k;");
            s = s.replace("rwGlLight(RwGlSun,", "rwGlLight(vpIsoWaterLight(RwGlSun),");
            s = s.replace("rwGlLight(RwGlMoon,", "rwGlLight(vpIsoWaterLight(RwGlMoon),");
            s = s.replace("dot(RwGlSun.xyz, -v)", "dot(vpIsoWaterLight(RwGlSun).xyz, -v)");
            s = s.replace("dot(RwGlMoon.xyz, -v)", "dot(vpIsoWaterLight(RwGlMoon).xyz, -v)");
        }
        if (hasLake) {
            String marker = hasSurface ? "" : "// VPISO_ROTATED_REAL_WATER\n\t";
            s = s.replace("vec2 vxW = vec2(vxV + vxU, vxV - vxU) * 0.5;",
                    marker + "vec2 vxW = vpIsoWaterRotation > 0.5 ? vpIsoWaterWorld() : vec2(vxV + vxU, vxV - vxU) * 0.5;");
            s = s.replace("vec2 vxB = vxP - vec2(0.9) * vxDepth + vxBend;",
                    "vec2 vxB = vxP - vpIsoWaterTowardCam() * (0.9 * vxDepth) + vxBend;");
            s = s.replace("vec2 vxBend = vec2(gm.x * 0.5 + gm.z, gm.z - gm.x * 0.5) * vxDepth * 1.5;",
                    "vec2 vxBend = vpIsoWaterFromScreen(vec2(gm.x, gm.z)) * vxDepth * 1.5;");
            s = s.replace("vec2 dir = vec2(n.x * 0.5 + n.z, n.z - n.x * 0.5) * 0.6 - 0.9;",
                    "vec2 dir = vpIsoWaterFromScreen(vec2(n.x, n.z)) * 0.6 - vpIsoWaterTowardCam() * 0.9;");
        }
        return s;
    }

    private static void vector(int program, String name, float[] value) {
        GL20.glUniform4f(GL20.glGetUniformLocation(program, name), value[0], value[1], value[2], value[3]);
    }
    private static float nativeScreen(String method, float x, float y, float z) {
        return number(GameAccess.call("zombie.iso.IsoUtils", method, null,
                new Class<?>[] { float.class, float.class, float.class, int.class }, x, y, z, 0));
    }
    private static float number(Object value) { return ((Number) value).floatValue(); }
    private RotationWater() {}
}
