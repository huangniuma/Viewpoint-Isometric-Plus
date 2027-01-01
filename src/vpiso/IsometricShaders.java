package vpiso;

import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import viewpoint.platform.GlProgram;
import viewpoint.platform.ShaderPack;

/** Small runtime adaptations of VP's own loaded shaders; contains no VP shader sources. */
public final class IsometricShaders {
    private static final String HEADER = """
        #ifndef VP_ISOMETRIC_SHADER_HELPERS
        #define VP_ISOMETRIC_SHADER_HELPERS
        uniform float vpIsoEnabled;
        uniform vec3 vpIsoEye;
        uniform float vpIsoModels;
        uniform float vpIsoWater;
        uniform float vpIsoNativeWater;
        uniform float vpIsoShadowStrength;
        uniform float vpIsoShadowDistance;
        uniform float vpIsoShadowSoftness;
        uniform int vpIsoShadowLayers;
        vec3 vpIsoOrigin(vec3 ordinaryEye) {
          return vpIsoEnabled > 0.5 ? vpIsoEye : ordinaryEye;
        }
        float vpIsoDistance(float ordinaryDistance, vec3 pos) {
          return vpIsoEnabled > 0.5 ? length(pos - vpIsoEye) : ordinaryDistance;
        }
        float vpIsoPullDistance(float ordinaryDistance, vec3 pos) {
          return vpIsoEnabled > 0.5 ? min(length(pos - vpIsoEye), 64.0) : ordinaryDistance;
        }
        float vpIsoShadowAmount(vec3 pos) {
          float fade = 1.0 - smoothstep(vpIsoShadowDistance * 0.8, vpIsoShadowDistance, length(pos.xz));
          return clamp(vpIsoShadowStrength * fade, 0.0, 1.0);
        }
        #endif
        """;

    private static final Set<String> DISTANCE_CLIENTS = Set.of(
        "light.frag", "lib/reflective.glsl");
    private static final Set<String> ATMOSPHERE = Set.of(
        "sky.frag", "cloud.frag", "lib/cloud_depth.glsl");
    private static final Pattern EYE_DISTANCE = Pattern.compile(
        "distance\\(\\s*(pos|vPos|p)\\s*,\\s*uEye\\s*\\)");
    private static final Pattern EYE_LENGTH = Pattern.compile(
        "length\\(\\s*(pos|vPos|p)\\s*-\\s*uEye\\s*\\)");
    private static final Pattern SHARE_BODY = Pattern.compile(
        "(float\\s+distanceShare\\([^\\r\\n]*\\)\\s*\\{)");
    private static final Pattern FOG_BODY = Pattern.compile(
        "(vec3\\s+distanceFog\\([^\\r\\n]*\\)\\s*\\{)");
    private static final Pattern MAIN_BODY = Pattern.compile("(void\\s+main\\(\\)\\s*\\{)");
    private static final Pattern POST_OUTPUT = Pattern.compile("(?m)^([ \\t]*)fragColor\\s*=\\s*vec4\\(([^;]+)\\);");
    private static final Set<String> CUSTOM_FALLBACK_LOGGED = ConcurrentHashMap.newKeySet();

    private IsometricShaders() { }

    /** Verified built-in VP Modern packs and known IDs; custom packs are resolved via ShaderPack.base inheritance. */
    private static final Set<String> SUPPORTED = Set.of("library", "default", "vivid", "somber", "trueweathers");
    private static final Class<?>[] FIND_ARGS = { String.class };

    public static boolean supports(String pack) {
        if (pack == null || "normal".equals(pack)) return false;
        if (SUPPORTED.contains(pack)) return true;
        ShaderPack found = findPack(pack);
        return found != null && supports(found);
    }

    public static boolean supports(ShaderPack pack) {
        ShaderPack current = pack;
        for (int depth = 0; depth < 16 && current != null; depth++) {
            if (current.id == null || "normal".equals(current.id)) return false;
            if (SUPPORTED.contains(current.id)) return true;
            if (current.base == null) return !current.builtIn;
            current = current.base;
        }
        return false;
    }

    public static boolean inheritsFrom(ShaderPack pack, String ancestorId) {
        if (pack == null || ancestorId == null) return false;
        ShaderPack current = pack;
        for (int depth = 0; depth < 16 && current != null; depth++) {
            if (ancestorId.equals(current.id)) return true;
            current = current.base;
        }
        return false;
    }

    public static ShaderPack builtInBase(ShaderPack pack) {
        ShaderPack current = pack;
        for (int depth = 0; depth < 16 && current != null; depth++) {
            if (current.builtIn && current.id != null && !"normal".equals(current.id)) return current;
            current = current.base;
        }
        return findPack("library");
    }

    static ShaderPack findPack(String id) {
        if (id == null) return null;
        try {
            return (ShaderPack) GameAccess.call("viewpoint.platform.ShaderPacks", "find", null, FIND_ARGS, id);
        } catch (Throwable unavailable) {
            return null;
        }
    }

    /** Called after Shaders.read(String, ShaderPack, boolean[]) selects a resource. */
    public static String rewrite(String path, String source) {
        return rewrite(path, source, null);
    }

    /** Strict on built-in packs; graceful on custom non-built-in shader pack overrides so VP never fails to link. */
    public static String rewrite(String path, String source, ShaderPack pack) {
        if (path == null || source == null || source.contains("VP_ISOMETRIC_SHADER_HELPERS")) {
            return source;
        }
        boolean custom = pack != null && !pack.builtIn;
        if (!custom) return rewriteCore(path, source, false);
        try {
            return rewriteCore(path, source, true);
        } catch (IllegalStateException error) {
            String key = (pack.id == null ? "custom" : pack.id) + ":" + path;
            if (CUSTOM_FALLBACK_LOGGED.add(key)) {
                System.out.println("[VPISO] custom shader pack '" + pack.id + "' modified " + path
                        + " (" + error.getMessage() + "); keeping pack shader unmodified.");
            }
            return source;
        }
    }

    private static String rewriteCore(String path, String source, boolean custom) {
        String changed = NativeObjectShaders.rewrite(path, NativeWaterShader.rewrite(path, source));
        if (path.equals("snow_layer.frag") || path.equals("snow_wake.frag")) {
            int end=changed.lastIndexOf('}');
            if(end<0)throw new IllegalStateException("Unsupported snow shader in "+path);
            String under=path.equals("snow_layer.frag")?"vPos-vec3(0.0,vThick,0.0)":"vPos";
            changed=changed.substring(0,end)+"\n  vpIsoSnowOutput(gNormalUnpack(gNormal).xyz, gLight, "+under+");\n"+changed.substring(end);
            int body=changed.indexOf("void main()");
            if(body<0)throw new IllegalStateException("Unsupported snow entry in "+path);
            changed=changed.substring(0,body)+NativeSnowOverlay.GLSL+changed.substring(body);
        } else if (path.equals("grass.frag")) {
            changed = replaceExactlyOnce(changed, "gLight = vLight;", "gLight = vLight;\n" + NativeGrassOverlay.OUTPUT, path);
            changed = addNativeHeader(changed, NativeGrassOverlay.GLSL);
        } else if (path.equals("grass.vert")) {
            changed = replaceEyeReads(changed);
        } else if (path.equals("contact_shadows.comp")) {
            changed = replaceExactlyOnce(changed, "thicknessScale[i] = abs(FAR_DEPTH - depths.x);",
                    "thicknessScale[i] = vpIsoContactShell(read, depths.x, textureSize(uDepth, 0));", path);
            changed = addNativeHeader(changed, """
                uniform float vpIsoContactOn;
                uniform mat4 vpIsoContactInverse;
                uniform vec2 vpIsoContactClips;
                float vpIsoContactShell(ivec2 pixel, float depth, ivec2 size) {
                  if (vpIsoContactOn < 0.5) return abs(1.0 - depth);
                  vec2 uv = (vec2(pixel) + 0.5) / vec2(size);
                  vec4 p = vpIsoContactInverse * vec4(uv * 2.0 - 1.0, depth * 2.0 - 1.0, 1.0);
                  float away = max(length(p.xyz / p.w - vec3(0.0, 1.5, 0.0)), 1.0);
                  float nearClip = vpIsoContactClips.x, farClip = vpIsoContactClips.y;
                  float viewDepth = nearClip * farClip / (farClip - depth * (farClip - nearClip));
                  // d(GL depth)/d(metres), with the same relative shell thickness as
                  // VP's near camera. The remote isometric eye must not inflate it.
                  return (nearClip * farClip / (farClip - nearClip)) * away / (viewDepth * viewDepth);
                }
                """);
        } else if (path.equals("lib/mesh_vertex.glsl")) {
            changed = "vec3 vpIsoPlantRoot;\n" + changed;
            changed = replaceExactlyOnce(changed,"vec3 foot = vec3(0.0);",
                    "vec3 foot = vec3(0.0); vpIsoPlantRoot = vec3(0.0);",path);
            changed = replaceExactlyOnce(changed,"foot = plant.foot; standing = true;",
                    "foot = plant.foot; vpIsoPlantRoot = plant.foot + v.mesh.xyz; standing = true;",path);
            changed = replaceExactlyOnce(changed, "d * d * 6.0e-6",
                "vpIsoPullDistance(d, v.pos) * vpIsoPullDistance(d, v.pos) * 6.0e-6", path);
            // Native shore depth follows the physical plane. A distance-dependent base-floor
            // pull makes whole land triangles cut through it, even with temporal jitter off.
            changed = replaceExactlyOnce(changed, "0.5 * float(floorTile)",
                "(vpIsoEnabled > 0.5 && vpIsoModels > 0.5 && vpIsoNativeWater > 0.5 ? 0.0 : 0.5) * float(floorTile)", path);
        } else if (path.equals("mesh.vert")) {
            changed = insertBody(changed, MAIN_BODY,
                    "\n  // The native tree lookup follows the instance foot, including all attached leaves.\n",path);
            changed = replaceExactlyOnce(changed,"MeshVertex v = meshVertex(uEye);",
                    "MeshVertex v = meshVertex(uEye);\n  vpIsoTreeRoot = vpIsoPlantRoot; vpIsoPlants = uModels != 0 ? 2 : uPlants;",path);
            changed = addNativeHeader(changed,"flat out vec3 vpIsoTreeRoot;\nflat out int vpIsoPlants;\n");
        } else if (path.equals("lib/distance.glsl")) {
            changed = replaceEyeReads(changed);
            changed = insertBody(changed, SHARE_BODY,
                "\n  if (vpIsoEnabled > 0.5) { d = length(pos - vpIsoEye); fogDepth = d; }\n", path);
            changed = insertBody(changed, FOG_BODY,
                "\n  if (vpIsoEnabled > 0.5) { d = length(pos - vpIsoEye); fogDepth = d;"
                + " view = (pos - vpIsoEye) / max(d, 1.0e-4); }\n", path);
        } else if (ATMOSPHERE.contains(path)) {
            changed = replaceEyeReads(changed);
        } else if (path.equals("precip.vert")) {
            // Keep weather around the player. Its cards must still face the render camera.
            changed = replaceEyeReads(changed)
                .replace("normalize(vpIsoOrigin(uEye) - p)", "normalize(uEye - p)")
                .replace("normalize(vpIsoOrigin(uEye) - pos)", "normalize(uEye - pos)");
            // Particle placement/fade follows the player, but its screen footprint
            // and facing must use the physical camera that projects it.
            changed = replaceExactlyOnce(changed, "vec3 toEye = -rel / max(dist, 0.001);",
                    "vec3 toEye = vpIsoModels > 0.5 ? normalize(uEye - pos) : -rel / max(dist, 0.001);", path);
            for (String pixels : new String[]{"FLAKE_PIXELS", "MIN_PIXELS"})
                changed = replaceExactlyOnce(changed, "dist * uPixel * " + pixels,
                        "(vpIsoModels > 0.5 ? abs((uViewProjection * vec4(pos, 1.0)).w) : dist) * uPixel * " + pixels, path);
            // VP's near-eye rain visibility otherwise suppresses almost every drop
            // in the broad isometric view unless a nearby lamp lights it.
            changed = replaceExactlyOnce(changed, "vSeen = snow ? 1.0 : precipSeen(dist, lamps);",
                    "vSeen = snow ? 1.0 : precipSeen(vpIsoModels > 0.5 ? min(dist, SEEN_NEAR) : dist, lamps);", path);
        } else if (path.equals("distant_rain_table.frag")) {
            // The distant-rain integral starts at the observer, not the remote
            // isometric eye thousands of units behind the scene.
            changed = changed.replaceAll("\\buEye\\b", "(vpIsoModels > 0.5 ? vpIsoEye : uEye)")
                    .replace("uniform vec3 (vpIsoModels > 0.5 ? vpIsoEye : uEye);", "uniform vec3 uEye;");
        } else if (path.equals("distant_rain.frag")) {
            changed = replaceExactlyOnce(changed, "along = distance(scenePos(vUv, depth), uEye);",
                    "vec3 vpIsoRainPos = scenePos(vUv, depth);\n"
                    + "    if (vpIsoModels > 0.5) {\n"
                    + "      vec3 delta = vpIsoRainPos - vpIsoEye;\n"
                    + "      along = length(delta); r = delta / max(along, 1.0e-4);\n"
                    + "    } else along = distance(vpIsoRainPos, uEye);", path);
        } else if (path.equals("rain_over.frag")) {
            changed = replaceExactlyOnce(changed,"fragColor = texture(uRain, paniniFrame(vUv));",
                    "fragColor = texture(uRain, paniniFrame(vUv));\n"
                    + "  if (vpIsoRainSheltered(paniniFrame(vUv))) fragColor = vec4(0.0);",path);
            changed = addNativeHeader(changed,NativeWeather.GLSL);
        } else if (path.equals("lib/sun.glsl")) {
            changed = NativeCloudShadows.GLSL + changed;
            changed = replaceExactlyOnce(changed, "bool sunMap(int c) {",
                "bool sunMap(int c) {\n  if (vpIsoModels > 0.5 && c >= vpIsoShadowLayers) return false;", path);
            changed = replaceExactlyOnce(changed,
                "float lit = uShadowsOff > 0.5 ? 1.0 : sunVisibility(pos, n, facing);",
                "float lit = uShadowsOff > 0.5 ? 1.0 : sunVisibility(pos, n, facing);\n"
                + "  if (vpIsoModels > 0.5) {\n"
                + "    lit = mix(1.0, lit, vpIsoShadowAmount(pos));\n"
                + "  }", path);
            changed = replaceExactlyOnce(changed,
                "return lit * smoothstep(0.0, 0.3, facing) * cloudShadow(pos);",
                "float vpIsoPackCloud = cloudShadow(pos);\n"
                + "  float vpIsoCloud = (vpIsoModels > 0.5 && vpIsoCloudShadowsOn != 0) ? min(vpIsoPackCloud, vpIsoCloudFactor(pos)) : vpIsoPackCloud;\n"
                + "  return lit * smoothstep(0.0, 0.3, facing) * vpIsoCloud;", path);
            changed = replaceExactlyOnce(changed, "float clouds = cloudShadow(p);",
                "float clouds = cloudShadow(p);\n"
                + "  if (vpIsoModels > 0.5 && vpIsoCloudShadowsOn != 0) clouds = min(clouds, vpIsoCloudFactor(p));\n"
                + "  if (vpIsoModels > 0.5 && vpIsoShadowAmount(p) <= 0.0) return clouds;", path);
            changed = replaceExactlyOnce(changed, "return clouds * (z >= 1.0 ? 1.0 : shadowTap(c, vec3(sc.xy, z)));",
                "float lit = z >= 1.0 ? 1.0 : shadowTap(c, vec3(sc.xy, z));\n"
                + "      return clouds * (vpIsoModels > 0.5 ? mix(1.0, lit, vpIsoShadowAmount(p)) : lit);", path);
        } else if (path.equals("lib/sun_filter.glsl")) {
            // Library uses a square PCF kernel; the other built-ins use a disc.
            // True Weathers retains that filter and adds a weather filter with its own
            // texel step. Scale every footprint, retaining both filters and their fallback.
            if (!changed.contains("uShadowMaps[c].z")) {
                throw new IllegalStateException("Unsupported VP shader layout in " + path);
            }
            changed = changed.replace("uShadowMaps[c].z",
                "(uShadowMaps[c].z * (vpIsoModels > 0.5 ? vpIsoShadowSoftness : 1.0))");
        }
        if (path.equals("light.frag")) {
            changed = addNativeHeader(changed, NativeCloudShadows.GLSL + NativeSunbeams.GLSL);
            changed = replaceExactlyOnce(changed, "fragColor = vec4(full, 1.0);",
                    "if (vpIsoModels > 0.5 && vpIsoSunbeamsOn != 0 && uDebugView == 0) {\n"
                    + "    vec3 vpIsoBeamEye = normalize(uEye - pos);\n"
                    + "    full += vpIsoSunbeam(pos, vpIsoBeamEye, light.a, lit);\n"
                    + "  }\n"
                    + "  fragColor = vec4(full, 1.0);", path);
        }
        if (DISTANCE_CLIENTS.contains(path)) {
            changed = distanceCalls(changed, EYE_DISTANCE);
            changed = distanceCalls(changed, EYE_LENGTH);
        }
        // OIT distances locate surfaces along the physical render-camera ray. Replacing
        // them with player distances reconstructs nearby alpha surfaces behind that eye,
        // thousands of units from the player, and makes their fog fully opaque/blue.
        // Only fog evaluation uses the logical eye (also in lib/distance.glsl above).
        if (path.equals("post.frag")) {
            changed = changed.replace("fogAt(linearDepth(depth), uFogRange)",
                "fogAt(vpIsoDistance(linearDepth(depth), scenePos(vUv, depth)), uFogRange)");
        } else if (path.equals("forward.frag")) {
            changed = changed.replace("fogAt(vDistance, uFogRange)",
                "fogAt(vpIsoDistance(vDistance, vPos), uFogRange)");
        }
        if (path.equals("tw_grade.frag")) {
            // Keep True Weathers' own grade and options, respecting the addon's model
            // style switch. Ordinary VP still receives the unattenuated weather grade.
            changed = replaceExactlyOnce(changed, "fragColor = vec4(max(c, vec3(0.0)), 1.0);",
                    "float vpIsoGrade = vpIsoModels > 0.5 ? (vpIsoStyleOn > 0.5 ? vpIsoStyleStrength : 0.0) : 1.0;\n"
                    + "  fragColor = vec4(mix(texture(uColor, vUv).rgb, max(c, vec3(0.0)), clamp(vpIsoGrade, 0.0, 1.0)), 1.0);", path);
            changed = addNativeHeader(changed, "uniform float vpIsoStyleOn;\nuniform float vpIsoStyleStrength;\n");
        }
        if (path.equals("gbuffer.frag") || path.equals("forward.frag")) {
            changed = insertBody(changed, MAIN_BODY,
                "\n  if (vpIsoNativeWater > 0.5 && (vFlags & FLAG_WATER) != 0) discard;\n"
                + "  vpIsoCutTree(vpIsoTreeRoot, vpIsoPlants, vFlags);\n"
                + "  if ((vFlags & (8192 | 32768)) == 0) vpIsoCutWall(vPos, vLocal, vNormal, vFlags, vpIsoWallParent);\n", path);
            changed = addNativeHeader(changed, "flat in vec3 vpIsoTreeRoot;\nflat in int vpIsoPlants;\n"
                    + "flat in vec4 vpIsoWallParent;\n"
                    + NativeViewData.GLSL + NativeWallCutaway.GLSL + NativeTreeCutaway.GLSL);
        } else if (path.equals("post.frag")) {
            if (changed.contains("color = grade(") && changed.contains("color += (ign(gl_FragCoord.xy + 17.0) - 0.5) / 255.0;")) {
                // Keep the selected pack's tone curve, night colours and (Somber) ink.
                changed = replaceExactlyOnce(changed, "color = grade(",
                    "vec3 vpIsoBase = clamp(max(color, vec3(0.0)) * uExposure, 0.0, 1.0);\n"
                    + "  if (vpIsoModels > 0.5) color *= vpIsoStyleExposure;\n"
                    + "  color = grade(", path);
                changed = replaceExactlyOnce(changed,
                    "color += (ign(gl_FragCoord.xy + 17.0) - 0.5) / 255.0;",
                    "if (vpIsoModels > 0.5) {\n"
                    + "    float luma = dot(color, vec3(0.2126, 0.7152, 0.0722));\n"
                    + "    vec3 graded = max(mix(vec3(luma), color, vpIsoStyleSaturation), vec3(0.0));\n"
                    + "    graded = pow(graded, vec3(vpIsoStyleContrast));\n"
                    + "    color = vpIsoStyleOn > 0.5 ? mix(vpIsoBase, graded, vpIsoStyleStrength) : vpIsoBase;\n"
                    + "  }\n"
                    + "  if (depth < 1.0) color *= vpIsoNativeDark(pos);\n"
                    + "  color += (ign(gl_FragCoord.xy + 17.0) - 0.5) / 255.0;", path);
            } else if (changed.contains("color = shoulder(max(color, vec3(0.0)) * uExposure);")) {
                changed = replaceExactlyOnce(changed,
                    "color = shoulder(max(color, vec3(0.0)) * uExposure);",
                    "vec3 vpIsoLinear = max(color, vec3(0.0)) * uExposure;\n"
                    + "  color = shoulder(vpIsoLinear);\n"
                    + "  if (vpIsoModels > 0.5) {\n"
                    + "    vec3 base = clamp(vpIsoLinear, 0.0, 1.0);\n"
                    + "    vec3 graded = vpIsoLinear * vpIsoStyleExposure;\n"
                    + "    float luma = dot(graded, vec3(0.2126, 0.7152, 0.0722));\n"
                    + "    graded = max(mix(vec3(luma), graded, vpIsoStyleSaturation), vec3(0.0));\n"
                    + "    graded = pow(graded, vec3(vpIsoStyleContrast));\n"
                    + "    color = vpIsoStyleOn > 0.5 ? mix(base, shoulder(graded), vpIsoStyleStrength) : base;\n"
                    + "  }\n"
                    + "  if (depth < 1.0) color *= vpIsoNativeDark(pos);", path);
            } else if (custom) {
                changed = rewriteCustomPost(changed, path);
            } else {
                throw new IllegalStateException("Unsupported VP shader layout in " + path);
            }
            // Keep #version the first directive, as with the ordinary helper header.
            changed = addNativeHeader(changed, NativeViewData.GLSL + NativeStyle.GLSL);
        }
        return changed.equals(source) ? source : header(changed);
    }

    /** Fallback for custom VP shader packs that customize post.frag grading/dithering. */
    private static String rewriteCustomPost(String source, String path) {
        int mainAt = source.indexOf("void main()");
        if (mainAt < 0) throw new IllegalStateException("Unsupported custom post.frag layout in " + path);
        String body = source.substring(mainAt);
        Matcher m = POST_OUTPUT.matcher(body);
        int lastStart = -1, lastEnd = -1;
        String indent = "  ";
        while (m.find()) {
            lastStart = m.start();
            lastEnd = m.end();
            indent = m.group(1);
        }
        if (lastStart < 0) throw new IllegalStateException("Unsupported custom post.frag output in " + path);
        boolean hasDark = body.contains("float depth") && body.contains("vec3 pos");
        String originalLine = body.substring(lastStart, lastEnd);
        String inject = indent + "{\n"
                + indent + "  " + originalLine.trim() + "\n"
                + indent + "  vec3 vpIsoOut = max(fragColor.rgb, vec3(0.0));\n"
                + indent + "  if (vpIsoModels > 0.5 && vpIsoStyleOn > 0.5) {\n"
                + indent + "    vec3 graded = vpIsoOut * vpIsoStyleExposure;\n"
                + indent + "    float luma = dot(graded, vec3(0.2126, 0.7152, 0.0722));\n"
                + indent + "    graded = max(mix(vec3(luma), graded, vpIsoStyleSaturation), vec3(0.0));\n"
                + indent + "    graded = pow(graded, vec3(vpIsoStyleContrast));\n"
                + indent + "    vpIsoOut = mix(vpIsoOut, graded, vpIsoStyleStrength);\n"
                + indent + "  }\n"
                + (hasDark ? indent + "  if (depth < 1.0) vpIsoOut *= vpIsoNativeDark(pos);\n" : "")
                + indent + "  fragColor = vec4(vpIsoOut, fragColor.a);\n"
                + indent + "}";
        return source.substring(0, mainAt + lastStart) + inject + source.substring(mainAt + lastEnd);
    }

    private static final int BIT_OBJECTS = 1 << 0, BIT_NATIVE_VIEW = 1 << 1, BIT_WALL_MASK = 1 << 2,
            BIT_GRASS = 1 << 3, BIT_SNOW = 1 << 4, BIT_RAIN = 1 << 5, BIT_ENABLED = 1 << 6,
            BIT_EYE = 1 << 7, BIT_CONTACT = 1 << 8, BIT_MODELS = 1 << 9, BIT_WATER = 1 << 10,
            BIT_NATIVE_WATER = 1 << 11, BIT_SHADOW_STR = 1 << 12, BIT_SHADOW_DIST = 1 << 13,
            BIT_SHADOW_SOFT = 1 << 14, BIT_SHADOW_LAYERS = 1 << 15, BIT_STYLE_ON = 1 << 16,
            BIT_STYLE_STR = 1 << 17, BIT_STYLE_EXP = 1 << 18, BIT_STYLE_SAT = 1 << 19,
            BIT_STYLE_CON = 1 << 20, BIT_CLOUD_SHADOWS = 1 << 21, BIT_SUNBEAMS = 1 << 22;
    private static final int MODEL_BITS = BIT_SHADOW_STR | BIT_SHADOW_DIST | BIT_SHADOW_SOFT | BIT_SHADOW_LAYERS
            | BIT_STYLE_ON | BIT_STYLE_STR | BIT_STYLE_EXP | BIT_STYLE_SAT | BIT_STYLE_CON | BIT_CLOUD_SHADOWS | BIT_SUNBEAMS;
    private record ProgramMask(GlProgram program, int mask) {}
    private static final java.util.WeakHashMap<GlProgram, Integer> PROGRAM_MASKS = new java.util.WeakHashMap<>();
    private static volatile ProgramMask lastProgramMask;

    private static int uniformMask(GlProgram program) {
        ProgramMask cached = lastProgramMask;
        if (cached != null && cached.program == program) return cached.mask;
        int mask;
        synchronized (PROGRAM_MASKS) {
            Integer found = PROGRAM_MASKS.get(program);
            if (found != null) {
                mask = found;
            } else {
                mask = 0;
                if (program.has("vpIsoObjectsOn")) mask |= BIT_OBJECTS;
                if (program.has("vpIsoNativeOn")) mask |= BIT_NATIVE_VIEW;
                if (program.has("vpIsoWallMask")) mask |= BIT_WALL_MASK;
                if (program.has("vpIsoNativeGrass")) mask |= BIT_GRASS;
                if (program.has("vpIsoNativeSnow")) mask |= BIT_SNOW;
                if (program.has("vpIsoRainOn")) mask |= BIT_RAIN;
                if (program.has("vpIsoEnabled")) mask |= BIT_ENABLED;
                if (program.has("vpIsoEye")) mask |= BIT_EYE;
                if (program.has("vpIsoContactOn")) mask |= BIT_CONTACT;
                if (program.has("vpIsoModels")) mask |= BIT_MODELS;
                if (program.has("vpIsoWater")) mask |= BIT_WATER;
                if (program.has("vpIsoNativeWater")) mask |= BIT_NATIVE_WATER;
                if (program.has("vpIsoShadowStrength")) mask |= BIT_SHADOW_STR;
                if (program.has("vpIsoShadowDistance")) mask |= BIT_SHADOW_DIST;
                if (program.has("vpIsoShadowSoftness")) mask |= BIT_SHADOW_SOFT;
                if (program.has("vpIsoShadowLayers")) mask |= BIT_SHADOW_LAYERS;
                if (program.has("vpIsoStyleOn")) mask |= BIT_STYLE_ON;
                if (program.has("vpIsoStyleStrength")) mask |= BIT_STYLE_STR;
                if (program.has("vpIsoStyleExposure")) mask |= BIT_STYLE_EXP;
                if (program.has("vpIsoStyleSaturation")) mask |= BIT_STYLE_SAT;
                if (program.has("vpIsoStyleContrast")) mask |= BIT_STYLE_CON;
                if (program.has("vpIsoCloudShadowsOn")) mask |= BIT_CLOUD_SHADOWS;
                if (program.has("vpIsoSunbeamsOn")) mask |= BIT_SUNBEAMS;
                PROGRAM_MASKS.put(program, mask);
            }
        }
        lastProgramMask = new ProgramMask(program, mask);
        return mask;
    }

    /** Called after GlProgram.use; only own uniforms are written here. */
    public static void onUse(GlProgram program) {
        int mask = uniformMask(program);
        if (mask == 0 && !NativeSnowOverlay.isPreparing()) return;
        if ((mask & BIT_OBJECTS) != 0) NativeObjectState.onUse(program);
        if ((mask & BIT_NATIVE_VIEW) != 0) NativeViewData.onUse(program);
        if ((mask & BIT_WALL_MASK) != 0) NativeWallCutaway.onUse(program);
        if ((mask & BIT_GRASS) != 0) NativeGrassOverlay.onUse(program);
        if ((mask & BIT_SNOW) != 0 || NativeSnowOverlay.isPreparing()) NativeSnowOverlay.onUse(program);
        if ((mask & BIT_RAIN) != 0) NativeWeather.onUse(program);
        if ((mask & ~(BIT_OBJECTS | BIT_NATIVE_VIEW | BIT_WALL_MASK | BIT_GRASS | BIT_SNOW | BIT_RAIN)) == 0) return;
        boolean enabled = IsometricBridge.rendering();
        if ((mask & BIT_ENABLED) != 0) {
            program.set("vpIsoEnabled", enabled ? 1.0f : 0.0f);
        }
        if (enabled && (mask & BIT_EYE) != 0) {
            // All scene geometry is relative to Frame.camX/Y/Z, not the remote render eye.
            program.set("vpIsoEye", 0.0f, 1.5f, 0.0f);
        }
        boolean models = IsometricBridge.modelRendering();
        if ((mask & BIT_CONTACT) != 0) {
            var context = (viewpoint.render.FrameContext) GameAccess.field("viewpoint.render.WorldRenderer", "frame", null);
            boolean contact = models && context.scene == IsometricBridge.renderFrame().scene;
            program.set("vpIsoContactOn", contact ? 1f : 0f);
            if (contact) {
                program.set("vpIsoContactInverse", context.invViewProjection);
                program.set("vpIsoContactClips", IsometricBridge.NEAR, IsometricBridge.FAR);
            }
        }
        if ((mask & BIT_MODELS) != 0) program.set("vpIsoModels", models ? 1f : 0f);
        if ((mask & BIT_WATER) != 0) program.set("vpIsoWater", IsometricBridge.waterRendering() ? 1f : 0f);
        if ((mask & BIT_NATIVE_WATER) != 0) program.set("vpIsoNativeWater", IsometricBridge.usesNativeWater() ? 1f : 0f);
        if (models && (mask & MODEL_BITS) != 0) {
            IsometricEffects effects = IsometricBridge.renderEffects();
            if ((mask & BIT_SHADOW_STR) != 0) program.set("vpIsoShadowStrength", effects.needsShadows() ? effects.shadowStrength() : 0f);
            if ((mask & BIT_SHADOW_DIST) != 0) program.set("vpIsoShadowDistance", effects.distance());
            if ((mask & BIT_SHADOW_SOFT) != 0) program.set("vpIsoShadowSoftness", effects.softness());
            if ((mask & BIT_SHADOW_LAYERS) != 0) program.setInt("vpIsoShadowLayers",
                    effects.distance() <= 22f ? 1 : effects.distance() <= 64f ? 2 : 3);
            if ((mask & BIT_STYLE_ON) != 0) program.set("vpIsoStyleOn", effects.needsStyle() ? 1f : 0f);
            if ((mask & BIT_STYLE_STR) != 0) program.set("vpIsoStyleStrength", effects.styleStrength());
            if ((mask & BIT_STYLE_EXP) != 0) program.set("vpIsoStyleExposure", effects.exposure());
            if ((mask & BIT_STYLE_SAT) != 0) program.set("vpIsoStyleSaturation", effects.saturation());
            if ((mask & BIT_STYLE_CON) != 0) program.set("vpIsoStyleContrast", effects.contrast());
            if ((mask & BIT_CLOUD_SHADOWS) != 0) {
                NativeCloudShadows.applyUniforms(program,
                        (effects.needsCloudShadows() || effects.needsSunbeams()) ? IsometricBridge.renderCloudShadows() : null);
            }
            if ((mask & BIT_SUNBEAMS) != 0) {
                NativeSunbeams.applyUniforms(program, effects.needsSunbeams() ? IsometricBridge.renderSunbeams() : null);
            }
        } else {
            if ((mask & BIT_CLOUD_SHADOWS) != 0) NativeCloudShadows.applyUniforms(program, null);
            if ((mask & BIT_SUNBEAMS) != 0) NativeSunbeams.applyUniforms(program, null);
        }
    }

    private static String addNativeHeader(String source, String helpers) {
        if (!source.startsWith("#version")) return helpers + source;
        int line = source.indexOf('\n');
        return source.substring(0, line + 1) + helpers + source.substring(line + 1);
    }

    private static String distanceCalls(String source, Pattern expression) {
        Matcher matches = expression.matcher(source);
        StringBuffer out = new StringBuffer();
        while (matches.find()) {
            matches.appendReplacement(out, Matcher.quoteReplacement(
                "vpIsoDistance(" + matches.group() + ", " + matches.group(1) + ")"));
        }
        matches.appendTail(out);
        return out.toString();
    }

    private static String replaceEyeReads(String source) {
        // The declaration is retained; only expressions use the independent logical eye.
        String changed = source.replaceAll("\\buEye\\b", "vpIsoOrigin(uEye)");
        return changed.replaceAll("uniform\\s+vec3\\s+vpIsoOrigin\\(uEye\\)\\s*;", "uniform vec3 uEye;");
    }

    private static String insertBody(String source, Pattern signature, String insertion, String path) {
        Matcher body = signature.matcher(source);
        if (!body.find()) {
            throw new IllegalStateException("Unsupported VP shader function in " + path);
        }
        int at = body.end();
        if (body.find()) {
            throw new IllegalStateException("Ambiguous VP shader function in " + path);
        }
        return source.substring(0, at) + insertion + source.substring(at);
    }

    private static String replaceExactlyOnce(String source, String expected, String replacement, String path) {
        int at = source.indexOf(expected);
        if (at < 0 || source.indexOf(expected, at + expected.length()) >= 0) {
            throw new IllegalStateException("Unsupported VP shader layout in " + path);
        }
        return source.substring(0, at) + replacement + source.substring(at + expected.length());
    }

    private static String header(String source) {
        if (source.startsWith("#version")) {
            int line = source.indexOf('\n');
            return line < 0 ? source + "\n" + HEADER
                : source.substring(0, line + 1) + HEADER + source.substring(line + 1);
        }
        return HEADER + source;
    }
}
