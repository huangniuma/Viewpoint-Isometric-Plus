package vpiso;

/** Immutable settings travel with each queued frame, rather than changing mid-draw. */
public record IsometricEffects(boolean shadows, float shadowStrength, float softness, float distance,
                               int resolution, boolean style, float styleStrength, float exposure,
                               float saturation, float contrast, boolean water, boolean grass, boolean lightweightShadows,
                               boolean snow, boolean cloudShadows, float cloudShadowStrength,
                               boolean sunbeams, float sunbeamStrength) {
    public static final IsometricEffects DEFAULT = new IsometricEffects(true, .55f, 1f, 64f, 2048, true, 1f, 1f, 1f, 1f);
    // Neutral uniforms for a queued frame. Never copy these values back into LiveSettings.
    static final IsometricEffects OFF = new IsometricEffects(false, 0f, 1f, 64f, 2048, false, 0f, 1f, 1f, 1f);
    public IsometricEffects(boolean shadows, float shadowStrength, float softness, float distance,
                            int resolution, boolean style, float styleStrength, float exposure,
                            float saturation, float contrast, boolean water, boolean grass, boolean lightweightShadows,
                            boolean snow, boolean cloudShadows, float cloudShadowStrength) {
        this(shadows, shadowStrength, softness, distance, resolution, style, styleStrength, exposure,
                saturation, contrast, water, grass, lightweightShadows, snow, cloudShadows, cloudShadowStrength, false, 0f);
    }
    public IsometricEffects(boolean shadows, float shadowStrength, float softness, float distance,
                            int resolution, boolean style, float styleStrength, float exposure,
                            float saturation, float contrast, boolean water, boolean grass, boolean lightweightShadows, boolean snow) {
        this(shadows, shadowStrength, softness, distance, resolution, style, styleStrength, exposure,
                saturation, contrast, water, grass, lightweightShadows, snow, false, 0f, false, 0f);
    }
    public IsometricEffects(boolean shadows, float shadowStrength, float softness, float distance,
                            int resolution, boolean style, float styleStrength, float exposure,
                            float saturation, float contrast, boolean water, boolean grass, boolean lightweightShadows) {
        this(shadows, shadowStrength, softness, distance, resolution, style, styleStrength, exposure,
                saturation, contrast, water, grass, lightweightShadows, false, false, 0f, false, 0f);
    }
    public IsometricEffects(boolean shadows, float shadowStrength, float softness, float distance,
                            int resolution, boolean style, float styleStrength, float exposure,
                            float saturation, float contrast, boolean water, boolean grass) {
        this(shadows, shadowStrength, softness, distance, resolution, style, styleStrength, exposure,
                saturation, contrast, water, grass, false, false, false, 0f, false, 0f);
    }
    public IsometricEffects(boolean shadows, float shadowStrength, float softness, float distance,
                            int resolution, boolean style, float styleStrength, float exposure,
                            float saturation, float contrast, boolean water) {
        this(shadows, shadowStrength, softness, distance, resolution, style, styleStrength, exposure,
                saturation, contrast, water, false, false, false, false, 0f, false, 0f);
    }
    public IsometricEffects(boolean shadows, float shadowStrength, float softness, float distance,
                            int resolution, boolean style, float styleStrength, float exposure,
                            float saturation, float contrast) {
        this(shadows, shadowStrength, softness, distance, resolution, style, styleStrength, exposure,
                saturation, contrast, false, false, false, false, false, 0f, false, 0f);
    }
    public boolean needsShadows() { return shadows && shadowStrength > 0f; }
    public boolean needsCloudShadows() { return needsShadows() && cloudShadows && cloudShadowStrength > 0f; }
    public boolean needsSunbeams() { return needsShadows() && sunbeams && sunbeamStrength > 0f; }
    public boolean needsStyle() { return style && styleStrength > 0f; }
    public boolean needsUnshiftedReceiver() { return water || grass; }
    public boolean any() { return needsShadows() || needsStyle() || water || grass || snow; }
    public IsometricEffects withWater(boolean value) {
        return value == water ? this : new IsometricEffects(shadows, shadowStrength, softness, distance,
                resolution, style, styleStrength, exposure, saturation, contrast, value, grass, lightweightShadows,
                snow, cloudShadows, cloudShadowStrength, sunbeams, sunbeamStrength);
    }
    public IsometricEffects waterOnly() {
        return new IsometricEffects(false, 0f, softness, distance, resolution, false, 0f,
                exposure, saturation, contrast, water);
    }
}
