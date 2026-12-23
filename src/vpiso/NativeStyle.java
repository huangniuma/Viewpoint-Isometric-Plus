package vpiso;

import viewpoint.platform.PackOption;
import viewpoint.platform.ShaderPack;
import viewpoint.platform.ShaderPacks;

/** Optional color grading of the native LDR picture, independent of geometry and shadows.
 * Preserves native low light before Library's shoulder; native LDR input does not reconstruct HDR lighting.
 */
public final class NativeStyle {
    /** One immutable grade travels with a native frame. VP counts only numeric
     * options in its live array. Indices differ across packs and may change. */
    public record Grade(float exposure, float contrast, float saturation, float vibrance) {}
    public static final Grade NEUTRAL = new Grade(1f, 0f, 1f, 0f);
    private static ShaderPack lastPack;
    private static float[] lastValues;
    private static Grade lastGrade;

    /** Capture thread only. VP publishes a new value array on numeric edits,
     * including edits which leave the linked OpenGL program unchanged. */
    public static Grade capture(ShaderPacks.Active active) {
        if (active == null || active.pack == null || active.pack.id == null
                || !IsometricShaders.supports(active.pack.id)) return NEUTRAL;
        float[] values = ShaderPacks.live();
        if (values == null || active != ShaderPacks.active()) return NEUTRAL;
        if (lastPack == active.pack && lastValues == values) return lastGrade;
        float exposure = 1f, contrast = 1f, saturation = 1f, vibrance = 0f;
        int index = 0;
        for (PackOption option : active.pack.options) {
            if (option.kind != PackOption.Kind.NUMBER) continue;
            if (index >= values.length) break;
            float value = values[index++];
            if (!Float.isFinite(value)) continue;
            switch (option.id) {
                case "exposure" -> exposure = Math.max(.5f, Math.min(2f, value));
                case "contrast" -> contrast = Math.max(.5f, Math.min(1.5f, value));
                case "saturation" -> saturation = Math.max(0f, Math.min(2f, value));
                case "vibrance" -> vibrance = Math.max(0f, Math.min(1f, value));
            }
        }
        // Already-lit SDR pixels need a gentler exposure adjustment than HDR.
        lastGrade = new Grade((float)Math.sqrt(exposure), 1.6f*(contrast-1f), saturation, .5f*vibrance);
        lastPack = active.pack;
        lastValues = values;
        return lastGrade;
    }

    public static final String GLSL = """
        uniform float vpIsoStyleOn;
        uniform float vpIsoStyleStrength;
        uniform float vpIsoStyleExposure;
        uniform float vpIsoStyleSaturation;
        uniform float vpIsoStyleContrast;
        #ifdef VPISO_CLASSIC_STYLE
        uniform vec4 vpIsoPackGrade;
        #endif

        vec4 vpIsoStyle(vec4 nativeColor) {
          float amount = clamp(vpIsoStyleStrength, 0.0, 1.0);
          if (vpIsoStyleOn < 0.5 || amount == 0.0) return nativeColor;
          vec3 graded = max(nativeColor.rgb, vec3(0.0)) * clamp(vpIsoStyleExposure, 0.0, 8.0);
          #ifdef VPISO_CLASSIC_STYLE
          graded *= vpIsoPackGrade.x;
          #endif
          float luma = dot(graded, vec3(0.2126, 0.7152, 0.0722));
          float saturation = clamp(vpIsoStyleSaturation, 0.0, 2.0);
          #ifdef VPISO_CLASSIC_STYLE
          float chroma = max(max(graded.r,graded.g),graded.b) - min(min(graded.r,graded.g),graded.b);
          saturation *= vpIsoPackGrade.z * (1.0 + vpIsoPackGrade.w * max(0.0, 1.0 - chroma));
          #endif
          graded = max(mix(vec3(luma), graded, saturation), vec3(0.0));
          // Power contrast keeps a zero visibility pixel at zero, with no additive lift.
          graded = pow(graded, vec3(clamp(vpIsoStyleContrast, 0.25, 3.0)));
          // Native room and lamp shading is already baked into this SDR picture.
          // Shape the brighter midtones without crushing its low-light detail again.
          vec3 sdr = min(graded, vec3(1.0));
          vec3 curve = sdr * sdr * (3.0 - 2.0 * sdr) - sdr;
          #ifdef VPISO_CLASSIC_STYLE
          graded += vpIsoPackGrade.y * curve;
          #endif
          graded += 0.5 * max(curve, vec3(0.0));
          const float knee = 0.8;
          vec3 excess = max(graded - knee, vec3(0.0));
          graded = min(graded, vec3(knee)) + (1.0 - knee) * (1.0 - exp(-excess / (1.0 - knee)));
          return vec4(mix(nativeColor.rgb, graded, amount), nativeColor.a);
        }
        """;

    private NativeStyle() {}
}
