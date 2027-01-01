package vpiso;

import imgui.ImGui;
import java.util.ArrayList;
import java.util.List;
import viewpoint.platform.LiveSettings;
import viewpoint.platform.ShaderPack;
import viewpoint.platform.SettingsWindow;

/** Isometric controls live in VP's Options; activation follows the game mod list. */
public final class IsometricControls {
    public static final String PAGE = "Viewpoint Isometric Plus";
    public static final String PLACE = PAGE + "/General";
    public static final String CAMERA = PAGE + "/Models and camera";
    public static final String SHADOWS = PAGE + "/Shadows";
    public static final String COLOR = PAGE + "/Color";
    public static final String ENVIRONMENT = PAGE + "/Environment";
    private static SettingsWindow.Button prepareButton, resetDirectionButton;
    private static LiveSettings.Toggle enabledSetting, lighting, models, rotation, water, grass, snow, shadows, cloudShadows, sunbeams, lightweightShadows, shadowPreload, style, frameGeneration;
    private static LiveSettings.Number cutawayRange, shadowStrength, cloudShadowStrength, sunbeamStrength, softness, distance, styleStrength, exposure, saturation, contrast;
    private static LiveSettings.Choice quality, frameGenerationRate;
    private static volatile IsometricEffects effects = Main.lighting() ? IsometricEffects.DEFAULT : IsometricEffects.OFF;

    @SuppressWarnings("unchecked")
    public static void exposeLibrary() {
        List<ShaderPack> current = (List<ShaderPack>) GameAccess.field("viewpoint.platform.Graphics", "modern", null);
        if (current == null || current.stream().anyMatch(pack -> pack.id.equals("library"))) return;
        List<ShaderPack> expanded = new ArrayList<>(current);
        expanded.add((ShaderPack) GameAccess.call("viewpoint.platform.ShaderPacks", "find", null,
                new Class<?>[] { String.class }, "library"));
        GameAccess.set("viewpoint.platform.Graphics", "modern", null, List.copyOf(expanded));
    }

    public static IsometricEffects effects() { return effects; }
    public static boolean frameGeneration() { return frameGeneration != null && frameGeneration.get(); }
    public static boolean shadowPreload() { return effects != IsometricEffects.OFF && shadowPreload != null && shadowPreload.get(); }
    static boolean lightingEnabled() { return Main.lighting() && (lighting == null || lighting.get()); }
    private static boolean useModels() { return Main.models() && (!Main.lighting() || models.get()); }
    static String selectedMode() {
        if (enabledSetting == null || !enabledSetting.get()) return "Mod off";
        if (useModels()) return lightingEnabled() ? "Full 3D" : "Lightweight 3D";
        return lightingEnabled() ? "Original view with effects" : "Original view";
    }
    public static float cutawayScale() {
        float percent = cutawayRange == null ? 100f : cutawayRange.get();
        return Float.isFinite(percent) ? Math.max(.5f, Math.min(2f, percent / 100f)) : 1f;
    }
    public static int frameGenerationRate() {
        if(frameGenerationRate==null)return 30;
        return switch(frameGenerationRate.get()){case 1->30;case 2->40;case 3->50;case 4->60;default->0;};
    }

    public static void tick() {
        if (prepareButton == null) {
            Main.freeze();
            String place = PLACE;
            enabledSetting = toggle("enabled", "Enable mod", place, true);
            if (Main.models() && Main.lighting()) {
                models = toggle("models", "Enable 3D models", place, false);
                models.describe(IsometricText.localize("On: VP world models in isometric view. Off: original world appearance with optional shadows and color style. Saved automatically."));
            }
            if (Main.lighting()) {
                lighting = toggle("lighting", "Lighting and environment effects", place, true);
                lighting.describe(IsometricText.localize("Turn off for lightweight 3D or the original view. Keeps your effect settings. 3D still uses Viewpoint lighting, weather and snow."));
            }
            frameGeneration = toggle("frameGeneration", "Frame generation", place, false);
            frameGeneration.describe(IsometricText.localize("Generates intermediate display frames in both original and 3D model modes. Requires Viewpoint's frame generation library and compatible hardware. Does not change simulation speed or Viewpoint's other-view setting. Saved automatically."));
            frameGenerationRate = LiveSettings.choice("vpiso.frameGenerationRate", IsometricText.localize("Frame generation base rate"), place,
                    new String[]{"game","30","40","50","60"},1);
            frameGenerationRate.shownAs(new String[]{IsometricText.localize("Follow game limit"),"30","40","50","60"});
            frameGenerationRate.describe(IsometricText.localize("Limits real frames only while isometric frame generation is running. 30 targets about 60 displayed frames with interpolation. Follow game limit keeps your existing cap; lower limits are respected. This does not increase simulation speed or rendering resolution. Saved automatically."));
            if (Main.models()) {
                rotation = toggle("rotation", "Enable camera rotation", CAMERA, false);
                rotation.describe(IsometricText.localize("Requires 3D models. Hold the middle mouse button and move the mouse to rotate, like OldPoint. Release to keep the angle and restore the cursor. Direction is saved automatically."));
                cutawayRange = number("cutawayRange", "Rotated view cutaway range (%)", CAMERA, 50f, 200f, 10f, 100f);
                cutawayRange.describe(IsometricText.localize("Adjusts the oval that hides buildings in front of the character in rotated isometric view. Larger values reveal a wider area. 100% keeps the original range. Saved automatically."));
                RotationDrag.initialize();
            }
            if (Main.lighting()) {
                water = toggle("water", "VP water effects", ENVIRONMENT, false);
                water.describe(IsometricText.localize("Enable VP waves, reflections and sun sparkles in either view. With PoolPit or Real Water loaded, this preference is saved and the extra VP water layer automatically yields so their own water remains intact."));
                grass = toggle("grass", "VP grass in isometric view", ENVIRONMENT, false);
                grass.describe(IsometricText.localize("Shows VP's grass in either model mode, including wind and trampling. Uses VP World / Grass quality and style; Grass must not be Off. Saved automatically."));
                snow = toggle("snow", "Viewpoint snow and tracks", ENVIRONMENT, false);
                snow.describe(IsometricText.localize("Adds Viewpoint's accumulated ground snow and footprints to the original world appearance. Uses Viewpoint World / Snow quality; Snow must not be Off. 3D mode keeps its existing snow settings. Saved automatically."));
                shadows = toggle("shadows", "Sun, moon and lamp shadows", SHADOWS, true);
                shadows.describe(IsometricText.localize("With lighting and environment effects enabled, controls sun, moon, lamp, flashlight and headlight shadows in both views. Light quality follows the selected VP shader pack."));
                cloudShadows = toggle("cloudShadows", "Cloud shadows", SHADOWS, true);
                cloudShadows.describe(IsometricText.localize("Adds drifting wind-driven cloud shadows across outdoor ground, walls, roofs, vehicles and characters in both views, including packs without built-in cloud maps. Automatically yields if PZ Optimization's own cloud shadows are active in classic view. Saved automatically."));
                cloudShadowStrength = number("cloudShadowStrength", "Cloud shadow strength", SHADOWS, 0f, 1f, .05f, .65f);
                sunbeams = toggle("sunbeams", "Cloud sunbeams", SHADOWS, false);
                sunbeams.describe(IsometricText.localize("Optional atmospheric effect (off by default for maximum sharpness and performance). Adds 3D volumetric sunlight shafts breaking through moving cloud gaps onto outdoor ground, buildings, trees and water in both views. Automatically fades at night, in storms and indoors. Saved automatically."));
                sunbeamStrength = number("sunbeamStrength", "Sunbeam strength", SHADOWS, 0f, 1f, .05f, .55f);
                lightweightShadows = toggle("lightweightShadows", "Lightweight dynamic shadows", SHADOWS, false);
                lightweightShadows.describe(IsometricText.localize("Only characters, zombies, animals, vehicles, trees, buildings and placed inventory items cast dynamic shadows. Other surfaces still receive shadows. Works in both model modes; requires dynamic shadows. Saved automatically."));
                shadowPreload = toggle("shadowPreload", "Shadow preload optimization", SHADOWS, true);
                shadowPreload.describe(IsometricText.localize("Prioritizes Viewpoint preload for the native shadow capture area or the 3D viewport. Native shadow background building follows VP Game / Loading ahead / Its building a frame (ms), instead of expanding with the backlog. Nearby immediate builds and overdue multiplayer chunks keep priority. Saved automatically."));
                shadowStrength = number("shadowStrength", "Shadow strength", SHADOWS, 0f, 1f, .05f, .55f);
                softness = number("softness", "Shadow softness", SHADOWS, 0f, 3f, .25f, 1f);
                distance = number("distance", "Shadow distance (tiles)", SHADOWS, 16f, 128f, 8f, 64f);
                quality = LiveSettings.choice("vpiso.quality", IsometricText.localize("Shadow quality"), SHADOWS,
                        new String[] { "low", "medium", "high" }, 1);
                quality.shownAs(new String[] { IsometricText.localize("Low"), IsometricText.localize("Medium"), IsometricText.localize("High") });
                style = toggle("style", "VP color style", COLOR, true);
                style.describe(IsometricText.localize("In classic view, color follows the selected VP pack's exposure, contrast, saturation and vibrance when available. Use the sliders below to fine-tune the result. Set strength to zero to keep the original colors."));
                styleStrength = number("styleStrength", "Style strength", COLOR, 0f, 1f, .05f, 1f);
                exposure = number("exposure", "Exposure", COLOR, .25f, 3f, .05f, 1f);
                saturation = number("saturation", "Saturation", COLOR, 0f, 2f, .05f, 1f);
                contrast = number("contrast", "Contrast", COLOR, .5f, 2f, .05f, 1f);
            }
            prepareButton = SettingsWindow.button(place, IsometricText.localize("Enable compatible graphics"),
                    IsometricText.localize("Switches to Modern mode and selects Library only if the current pack is unsupported (such as Vanilla). Keeps supported Viewpoint packs, Minecraft/Iris packs, SSR, upscaling and frame generation settings."));
            prepareButton.beside("vpiso.enabled");
            if (Main.models()) {
                resetDirectionButton = SettingsWindow.button(CAMERA, IsometricText.localize("Restore original direction"),
                        IsometricText.localize("Resets the saved camera direction. Keeps the rotation, model and effect switches as selected."));
            }
            SettingsWindow.panel(place, IsometricControls::drawSettings);
            if (Main.models()) SettingsWindow.panel(CAMERA, () -> ImGui.textWrapped(IsometricText.localize("Camera rotation requires 3D models. Y Walk To, building, dismantling and placement keep the selected camera angle and use the mouse position in that view.")));
            if (Main.lighting()) SettingsWindow.panel(SHADOWS, () -> ImGui.textWrapped(IsometricText.localize("Native mode preserves indoor lamps and existing window light. Dynamic shadows replace separate native shadow blobs and known embedded sprite shadows while available.")));
        }
        if (resetDirectionButton != null && resetDirectionButton.take()) {
            RotationDrag.reset();
        }
        IsometricBridge.setEnabled(enabledSetting.get());
        IsometricBridge.setModelsEnabled(useModels());
        if (rotation != null) RotationCamera.configureYaw(rotation.get(), RotationDrag.yawDegrees());
        IsometricEffects current = effects;
        if (!lightingEnabled()) {
            if (current != IsometricEffects.OFF) effects = IsometricEffects.OFF;
        } else if (current == IsometricEffects.OFF || !matches(current)) {
            effects = new IsometricEffects(shadows.get(), shadowStrength.get(), softness.get(), distance.get(),
                    1024 << quality.get(), style.get(), styleStrength.get(), exposure.get(), saturation.get(), contrast.get(),
                    useWater(), grass.get(), lightweightShadows.get(), snow.get(),
                    cloudShadows.get(), cloudShadowStrength.get(), sunbeams.get(), sunbeamStrength.get());
        }
        if (prepareButton.take()) {
            try {
                ShaderPack inUse = (ShaderPack) GameAccess.call("viewpoint.platform.Graphics", "inUse", null);
                Object irisInUse = GameAccess.call("viewpoint.platform.Graphics", "irisInUse", null);
                put("graphics.mode", "Modern");
                if (irisInUse == null && !IsometricShaders.supports(inUse)) {
                    put("graphics.pack", "library");
                }
                enabledSetting.set(true);
                IsometricBridge.setEnabled(true);
                SettingsWindow.edited();
                prepareButton.status(IsometricText.localize("Graphics profile applied."));
            } catch (Throwable error) {
                prepareButton.status(IsometricText.localize("Cannot apply graphics settings. See the [VPISO] error in console.txt."));
                error.printStackTrace(System.out);
            }
        }
    }

    // Keep the saved toggle intact. Suppress duplicate water once at publication.
    private static boolean useWater() { return water.get() && !PoolPitCompatibility.loaded() && !RealWaterCompatibility.active(); }

    // A queued frame owns its immutable values. Only publish a new record after an edit.
    private static boolean matches(IsometricEffects e) {
        return e.shadows() == shadows.get() && e.shadowStrength() == shadowStrength.get()
                && e.softness() == softness.get() && e.distance() == distance.get() && e.resolution() == (1024 << quality.get())
                && e.style() == style.get() && e.styleStrength() == styleStrength.get() && e.exposure() == exposure.get()
                && e.saturation() == saturation.get() && e.contrast() == contrast.get() && e.water() == useWater()
                && e.grass() == grass.get() && e.lightweightShadows() == lightweightShadows.get() && e.snow() == snow.get()
                && e.cloudShadows() == cloudShadows.get() && e.cloudShadowStrength() == cloudShadowStrength.get()
                && e.sunbeams() == sunbeams.get() && e.sunbeamStrength() == sunbeamStrength.get();
    }

    private static LiveSettings.Toggle toggle(String key, String label, String place, boolean initial) {
        return LiveSettings.toggle("vpiso." + key, IsometricText.localize(label), place, initial);
    }

    private static LiveSettings.Number number(String key, String label, String place, float min, float max, float step, float initial) {
        return LiveSettings.number("vpiso." + key, IsometricText.localize(label), place, min, max, step, initial);
    }

    private static void put(String key, String value) {
        GameAccess.call("viewpoint.platform.LiveSettings", "put", null,
                new Class<?>[] { String.class, String.class }, key, value);
    }

    private static void drawSettings() {
        boolean pushed = IsometricText.pushFont();
        try {
            ImGui.separator();
            if (!Main.models()) ImGui.textWrapped(IsometricText.localize("For 3D models, enable Viewpoint Isometric 3D in the mod list and restart the game."));
            else if (!Main.lighting()) ImGui.textWrapped(IsometricText.localize("3D only. To add shadows, color and environmental effects, enable Viewpoint Isometric Plus and restart the game."));
            else ImGui.textWrapped(IsometricText.localize("3D models off keeps the original world. Grass, accumulated snow and tracks, water effects, shadows and color style have independent switches. Changes are saved automatically."));
            ImGui.textWrapped(IsometricText.localize("Shadows and 3D models support Viewpoint Modern shader packs (built-in and custom packs), SSR, FSR 3, XeSS and DLSS, and coexist with Minecraft/Iris shader packs (used in 1st/3rd person). Frame generation has its own switch here. Original world appearance stays at native resolution."));
        } finally {
            if (pushed) ImGui.popFont();
        }
    }

    private IsometricControls() {}
}
