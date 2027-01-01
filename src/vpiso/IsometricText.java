package vpiso;

import imgui.ImFont;
import imgui.ImFontConfig;
import imgui.ImFontGlyphRangesBuilder;
import imgui.ImGui;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Locale;
import java.util.Map;

/** Localized addon text and a small CJK atlas built before VP starts its ImGui frame. */
public final class IsometricText {
    private static final Map<String, String> CHINESE = Map.ofEntries(
        Map.entry("For 3D models, enable Viewpoint Isometric 3D in the mod list and restart the game.", "如需 3D 模型，请在模组列表中启用「Viewpoint 等距 3D」，然后完全重启游戏。"),
        Map.entry("3D only. To add shadows, color and environmental effects, enable Viewpoint Isometric Plus and restart the game.", "当前仅启用 3D。需要增强阴影、调色和环境效果时，请启用「Viewpoint 等距增强」，然后完全重启游戏。"),
        Map.entry("Viewpoint Isometric Plus", "Viewpoint 等距增强"),
        Map.entry("Options", "选项"),
        Map.entry("General", "常规"),
        Map.entry("Models and camera", "模型与视角"),
        Map.entry("Shadows", "阴影"),
        Map.entry("Color", "色彩"),
        Map.entry("Environment", "环境"),
        Map.entry("About", "关于"),
        Map.entry("Restore", "还原"),
        Map.entry("Minimize", "最小化"),
        Map.entry("Close", "关闭"),
        Map.entry("Authors: Hesin, GPT6", "作者：Hesin、GPT6"),
        Map.entry("Original isometric view with independent effects and optional Viewpoint 3D models.",
                "在原版等距视角下提供可独立开关的效果，并可选用 Viewpoint 3D 模型。"),
        Map.entry("Requires Project Zomboid 42.22.2 / 42.23.0, Viewpoint 0.1.7+ (ABI-compatible) and ZombieBuddy 2.3.4.",
                "需要《僵尸毁灭工程》42.22.2 / 42.23.0、Viewpoint 0.1.7+（兼容热更新）和 ZombieBuddy 2.3.4。"),
        Map.entry("Changes are saved automatically. The master switch turns all isometric enhancements on or off.",
                "设置自动保存；总开关可启用或关闭全部等距增强功能。"),
        Map.entry("Dynamic shadows: off.", "动态阴影：已关闭。"),
        Map.entry("Dynamic shadows: unsupported Viewpoint version.", "动态阴影：不支持当前 Viewpoint 版本。"),
        Map.entry("Dynamic shadows: active.", "动态阴影：正在运行。"),
        Map.entry("Dynamic shadows: waiting for scene.", "动态阴影：等待场景。"),
        Map.entry("Dynamic shadows: waiting for visible floor data.", "动态阴影：等待可见地面数据。"),
        Map.entry("Dynamic shadows: waiting for shadow maps.", "动态阴影：等待阴影贴图。"),
        Map.entry("Select a supported pack in VP Graphics. If shadows are unavailable, check the reason above or use Enable compatible graphics below.",
                "在 VP 图形设置中选择支持的着色器包。阴影不可用时，请查看上方原因，或点击下方的“启用兼容图形配置”。"),
        Map.entry("Enable mod", "启用模组"),
        Map.entry("Lighting and environment effects", "光影与环境增强"),
        Map.entry("Turn off for lightweight 3D or the original view. Keeps your effect settings. 3D still uses Viewpoint lighting, weather and snow.",
                "关闭后使用轻量 3D 或原版外观，保留各项设置。3D 仍使用 VP 基础光照、天气与积雪。"),
        Map.entry("Selected mode", "所选模式"),
        Map.entry("Mod off", "模组已关闭"),
        Map.entry("Original view", "原版外观"),
        Map.entry("Original view with effects", "原版外观＋光影"),
        Map.entry("Full 3D", "完整 3D"),
        Map.entry("Lightweight 3D", "轻量 3D"),
        Map.entry("Effects are off. Changes here apply when you turn effects back on in General.",
                "光影与环境增强已关闭。这里的设置会保存，在常规页重新开启增强后生效。"),
        Map.entry("Enable 3D models", "启用 3D 模型"),
        Map.entry("Enable camera rotation", "启用视角旋转"),
        Map.entry("Rotated view cutaway range (%)", "旋转视角隐藏范围（%）"),
        Map.entry("Adjusts the oval that hides buildings in front of the character in rotated isometric view. Larger values reveal a wider area. 100% keeps the original range. Saved automatically.",
                "调整旋转后的等距视角中，用于隐藏角色前方建筑的椭圆范围。数值越大，隐藏范围越大。100% 为原有范围。设置自动保存。"),
        Map.entry("Requires 3D models. Hold the middle mouse button and move the mouse to rotate, like OldPoint. Release to keep the angle and restore the cursor. Direction is saved automatically.",
                "需要开启 3D 模型。和 OldPoint 一样，按住鼠标中键并移动鼠标旋转；松开保留角度，鼠标返回按下前的位置。方向自动保存。"),
        Map.entry("VP 3D models: hold middle mouse and move to rotate.", "状态：VP 3D 模型，按住鼠标中键并移动鼠标旋转。"),
        Map.entry("Restore original direction", "恢复原版方向"),
        Map.entry("Resets the saved camera direction. Keeps the rotation, model and effect switches as selected.",
                "将保存的视角方向重置为原版方向，保留旋转、模型和各项效果开关的选择。"),
        Map.entry("Camera rotation requires 3D models. Y Walk To, building, dismantling and placement keep the selected camera angle and use the mouse position in that view.",
                "视角旋转需要开启 3D 模型。Y 移动至、建造、拆除和放置时保留当前视角，并按该视角下的鼠标位置选点。"),
        Map.entry("VP water effects", "VP 水面效果"),
        Map.entry("VP grass in isometric view", "原版视角显示 VP 草地"),
        Map.entry("Viewpoint snow and tracks", "Viewpoint 积雪与足迹"),
        Map.entry("Adds Viewpoint's accumulated ground snow and footprints to the original world appearance. Uses Viewpoint World / Snow quality; Snow must not be Off. 3D mode keeps its existing snow settings. Saved automatically.",
                "在原版外观中显示 Viewpoint 的地面积雪堆积和踩踏足迹。质量使用 Viewpoint“世界 / 积雪”设置，积雪不能设为关闭。3D 模式沿用现有积雪设置。设置自动保存。"),
        Map.entry("Shows VP's grass in either model mode, including wind and trampling. Uses VP World / Grass quality and style; Grass must not be Off. Saved automatically.",
                "在两种模型模式下显示 VP 草地，沿用风摆和踩踏效果。质量与外观使用 VP“世界 / 草地”设置，草地不能设为关闭。设置自动保存。"),
        Map.entry("3D models off keeps the original world. Grass, accumulated snow and tracks, water effects, shadows and color style have independent switches. Changes are saved automatically.",
                "关闭 3D 模型保留原版世界；草地、积雪与足迹、水面效果、阴影和色彩画风可分别开关，设置自动保存。"),
        Map.entry("Enable VP waves, reflections and sun sparkles in either view. With PoolPit or Real Water loaded, this preference is saved and the extra VP water layer automatically yields so their own water remains intact.",
                "两种视角均可开启 VP 波浪、水面倒影与阳光粼光。若同时加载了 PoolPit 或 Real Water 模组，将保留你的设置并自动避让，不覆盖其原生水面与物理水波。"),
        Map.entry("VP 3D models are active in isometric view.", "状态：正在等距视角下使用 VP 3D 模型。"),
        Map.entry("On: VP world models in isometric view. Off: original world appearance with optional shadows and color style. Saved automatically.",
                "开启：在等距视角下使用 VP 世界模型；关闭：保留原版外观，可单独叠加阴影和画风。设置自动保存。"),
        Map.entry("With lighting and environment effects enabled, controls sun, moon, lamp, flashlight and headlight shadows in both views. Light quality follows the selected VP shader pack.",
                "开启光影与环境增强后，可在原版外观和 3D 模型下调节日月、灯具、手电筒和车灯的阴影。灯光质量沿用 VP 光影包。"),
        Map.entry("Native mode preserves indoor lamps and existing window light. Dynamic shadows replace separate native shadow blobs and known embedded sprite shadows while available.",
                "原版外观模式保留室内灯光和原有窗边采光。动态阴影可用时，替换原版独立固定阴影及已识别的贴图内嵌阴影。"),
        Map.entry("Shadows and 3D models support Viewpoint Modern shader packs (built-in and custom packs), SSR, FSR 3, XeSS and DLSS, and coexist with Minecraft/Iris shader packs (used in 1st/3rd person). Frame generation has its own switch here. Original world appearance stays at native resolution.",
                "阴影和 3D 模型支持 Viewpoint 现代着色器包（内置及自定义光影包）、屏幕空间反射（SSR）、FSR 3、XeSS 与 DLSS，并可与 Minecraft/Iris 光影包共存（第一/第三人称保持 Iris 光影）。帧生成使用本页独立开关。原版外观保持原生分辨率。"),
        Map.entry("Frame generation","帧生成"),
        Map.entry("Frame generation base rate","帧生成基础帧率"),
        Map.entry("Follow game limit","跟随游戏上限"),
        Map.entry("Limits real frames only while isometric frame generation is running. 30 targets about 60 displayed frames with interpolation. Follow game limit keeps your existing cap; lower limits are respected. This does not increase simulation speed or rendering resolution. Saved automatically.",
                "仅在等距帧生成实际运行时限制真实帧率。选择 30 时，配合插帧目标约为 60 显示帧；“跟随游戏上限”保留原设置，更低的游戏上限仍会保留。不提高游戏速度或渲染分辨率。自动保存。"),
        Map.entry("Generates intermediate display frames in both original and 3D model modes. Requires Viewpoint's frame generation library and compatible hardware. Does not change simulation speed or Viewpoint's other-view setting. Saved automatically.",
                "为原版外观和 3D 模型生成中间显示帧。需要 Viewpoint 的帧生成库与兼容硬件；不改变游戏模拟速度，也不改变 Viewpoint 其他视角的帧生成设置。自动保存。"),
        Map.entry("Sun, moon and lamp shadows", "太阳/月亮/灯具阴影"),
        Map.entry("Cloud shadows", "云朵阴影"),
        Map.entry("Adds drifting wind-driven cloud shadows across outdoor ground, walls, roofs, vehicles and characters in both views, including packs without built-in cloud maps. Automatically yields if PZ Optimization's own cloud shadows are active in classic view. Saved automatically.",
                "在原版外观和 3D 模式下为室外地面、墙面、屋顶、车辆和角色叠加随风移动的动态云朵阴影，并兼容无内置云影的光影包。经典模式下若同时开启了 PZ Optimization 自带云朵阴影，会自动避让防止重复变暗。设置自动保存。"),
        Map.entry("Cloud shadow strength", "云朵阴影强度"),
        Map.entry("Cloud sunbeams", "云隙丁达尔光束"),
        Map.entry("Optional atmospheric effect (off by default for maximum sharpness and performance). Adds 3D volumetric sunlight shafts breaking through moving cloud gaps onto outdoor ground, buildings, trees and water in both views. Automatically fades at night, in storms and indoors. Saved automatically.",
                "可选氛围特效（默认关闭，以保持最高画面锐度与中低配帧数）。开启后在原版外观和 3D 模式下模拟阳光穿透流动云层缝隙照射到室外地面、建筑、树木与水面的 3D 体积光束（耶稣光），随风与云影同步移动；夜晚、暴雨和室内自动淡出。设置自动保存。"),
        Map.entry("Sunbeam strength", "光束强度"),
        Map.entry("Lightweight dynamic shadows", "轻量化动态阴影"),
        Map.entry("Shadow preload optimization", "阴影预载优化"),
        Map.entry("Prioritizes Viewpoint preload for the native shadow capture area or the 3D viewport. Native shadow background building follows VP Game / Loading ahead / Its building a frame (ms), instead of expanding with the backlog. Nearby immediate builds and overdue multiplayer chunks keep priority. Saved automatically.",
                "按原版阴影采集范围或3D屏幕范围优先预载。原版阴影的后台构建遵循VP游戏／提前加载中的每帧构建预算，不随积压扩大；近处即时构建与联机超时区块保持优先。设置自动保存。"),
        Map.entry("Only characters, zombies, animals, vehicles, trees, buildings and placed inventory items cast dynamic shadows. Other surfaces still receive shadows. Works in both model modes; requires dynamic shadows. Saved automatically.",
                "仅角色、僵尸、动物、汽车、树木、房屋，以及通过“放置”摆出的背包物品投射动态阴影。其他材质仍能接收阴影。支持两种模型模式，需开启动态阴影。设置自动保存。"),
        Map.entry("Shadow strength", "阴影强度"),
        Map.entry("Shadow softness", "阴影柔和度"),
        Map.entry("Shadow distance (tiles)", "阴影距离（格）"),
        Map.entry("Shadow quality", "阴影质量"),
        Map.entry("Low", "低"), Map.entry("Medium", "中"), Map.entry("High", "高"),
        Map.entry("VP color style", "VP 色彩画风"),
        Map.entry("In classic view, color follows the selected VP pack's exposure, contrast, saturation and vibrance when available. Use the sliders below to fine-tune the result. Set strength to zero to keep the original colors.",
                "原版外观会跟随所选 VP 着色器包提供的曝光、对比度、饱和度和自然饱和度。下方滑块可进一步微调，强度设为零即可保留原色。"),
        Map.entry("Style strength", "画风强度"),
        Map.entry("Exposure", "曝光"), Map.entry("Saturation", "饱和度"), Map.entry("Contrast", "对比度"),
        Map.entry("Graphics profile applied.", "已应用图形配置。"),
        Map.entry("Native world effects are active.", "状态：正在原版画面上叠加效果。"),
        Map.entry("Shadows unavailable: the native depth buffer is missing. Color style can still run.",
                "状态：未找到原版深度缓冲，暂不可叠加阴影；色彩画风仍可使用。"),
        Map.entry("All effects are off. Original rendering.", "状态：光影与环境增强已关闭，使用原版画面。"),
        Map.entry("Enable compatible graphics", "启用兼容图形配置"),
        Map.entry("Dismiss", "关闭提示"),
        Map.entry("Viewpoint Isometric Plus is ready.", "状态：已就绪，等待场景。"),
        Map.entry("Switches to Modern mode and selects Library only if the current pack is unsupported (such as Vanilla). Keeps supported Viewpoint packs, Minecraft/Iris packs, SSR, upscaling and frame generation settings.",
                "切换为现代模式，仅在当前着色器包不受支持（如原版模式）时切换到 Library。保留已支持的 Viewpoint 光影包、Minecraft/Iris 光影包、SSR、升频与帧生成设置。"),
        Map.entry("Cannot apply graphics settings. See the [VPISO] error in console.txt.",
                "无法应用图形配置，请查看 console.txt 中的 [VPISO] 错误。"),
        Map.entry("Viewpoint Isometric Plus: enhanced isometric rendering off", "状态：已关闭，使用原版画面。"),
        Map.entry("Viewpoint Isometric Plus stopped after a rendering error. Restart the game after checking console.txt.",
                "等距增强因渲染错误已停用。请检查 console.txt，然后重启游戏。"),
        Map.entry("Viewpoint Isometric Plus is armed. Return to isometric view with VP's O key.",
                "等距增强已待命，按 VP 的 O 键返回原版等距视角。")
    );
    private static final String EXTRA_GLYPHS = "等距增强正在等待：正在使用 Minecraft/Iris 着色器包为（请选择现代模式和支持的 VP 光影包）；升频已开启；不支持的升频模式；屏幕空间反射（SSR）已开启；补帧已开启；阴影需要启用原版区块渲染器；等距增强在捕获场景绘制场景时失败，已停用。请查看 console.txt 中的 [VPISO] 错误。";
    private static final String fontFile = findFont();
    private static ImFont chineseFont;
    private static long fontContext;

    public static boolean chinese() {
        try {
            // Main runs during ZB startup; avoid getLanguage(), which can initialize Core.
            Object language = GameAccess.field("zombie.core.Translator", "language", null);
            if (language == null) return Locale.getDefault().getLanguage().equals("zh");
            String name = (String) GameAccess.call("zombie.core.Language", "name", language);
            return name.equalsIgnoreCase("CN") || name.equalsIgnoreCase("CH") || name.toLowerCase(Locale.ROOT).startsWith("zh");
        } catch (Throwable unavailable) {
            return Locale.getDefault().getLanguage().equals("zh");
        }
    }

    public static String localize(String text) {
        if (!chinese() || fontFile == null) return text;
        String translated = CHINESE.get(text);
        if (translated != null) return translated;
        if (text.startsWith("Dynamic shadows unavailable: ")) {
            return "动态阴影不可用：" + localize("Viewpoint Isometric Plus is waiting: " + text.substring("Dynamic shadows unavailable: ".length()))
                    .substring("等距增强正在等待：".length());
        }
        if (text.startsWith("Viewpoint Isometric Plus is waiting: ")) {
            return "等距增强正在等待：" + text.substring("Viewpoint Isometric Plus is waiting: ".length())
                    .replace("Minecraft/Iris pack is active", "正在使用 Minecraft/Iris 着色器包")
                    .replace("shader pack is loading", "正在加载着色器包")
                    .replace("shader pack is ", "着色器包为 ")
                    .replace("(select Modern mode with a VP shader pack)", "（请选择现代模式和支持的 VP 光影包）")
                    .replace("(use Default, Vivid, Somber, Library or True Weathers)", "（请选择 Default、Vivid、Somber、Library 或 True Weathers）")
                    .replace("unsupported upscaling mode", "不支持的升频模式")
                    .replace("SSR is on", "屏幕空间反射（SSR）已开启")
                    .replace("frame generation is on", "补帧已开启")
                    .replace("native chunk renderer is required", "阴影需要启用原版区块渲染器")
                    .replace("; ", "；");
        }
        if (text.startsWith("Viewpoint Isometric Plus stopped while ")) {
            String stage = text.substring("Viewpoint Isometric Plus stopped while ".length()).split("\\.", 2)[0];
            stage = stage.replace("capturing", "捕获场景").replace("rendering", "绘制场景");
            return "等距增强在" + stage + "时失败，已停用。请查看 console.txt 中的 [VPISO] 错误。";
        }
        return text;
    }

    /** Theme.fonts has just rebuilt the atlas; Theme.fit uploads it immediately afterwards. */
    public static void afterThemeFonts() {
        chineseFont = null;
        fontContext = 0;
        if (fontFile == null) return;
        var atlas = ImGui.getIO().getFonts();
        var ranges = new ImFontGlyphRangesBuilder();
        ranges.addRanges(atlas.getGlyphRangesDefault());
        ranges.addText(EXTRA_GLYPHS);
        CHINESE.values().forEach(ranges::addText);
        ImFontConfig config = new ImFontConfig();
        try {
            config.setOversampleH(2);
            config.setOversampleV(1);
            float scale = Math.max(1f, ImGui.getIO().getDisplaySizeY() / 1080f);
            chineseFont = atlas.addFontFromFileTTF(fontFile, Math.round(15f * scale), config, ranges.buildRanges());
            fontContext = ImGui.getCurrentContext().ptr;
            if (chinese()) ImGui.getIO().setFontDefault(chineseFont);
        } finally {
            config.destroy();
        }
    }

    public static boolean pushFont() {
        if (!chinese() || chineseFont == null || fontContext != ImGui.getCurrentContext().ptr) return false;
        ImGui.pushFont(chineseFont);
        return true;
    }

    private static String findFont() {
        String windows = System.getenv("WINDIR");
        if (windows == null) windows = "C:/Windows";
        for (String file : new String[] { "msyh.ttc", "simsun.ttc" }) {
            Path candidate = Path.of(windows, "Fonts", file);
            if (Files.isRegularFile(candidate)) return candidate.toString();
        }
        return null;
    }

    private IsometricText() {}
}
