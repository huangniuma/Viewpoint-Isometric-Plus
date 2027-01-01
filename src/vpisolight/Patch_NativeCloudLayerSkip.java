package vpisolight;
import vpiso.*;
import me.zed_0xff.zombie_buddy.Patch;

/** Skip PZ's full-screen blurry cloud-sprite overdraw when world-projected classic cloud shadows run. */
@Patch(className="zombie.iso.weather.fx.IsoWeatherFX", methodName="renderClouds", strictMatch=true)
public final class Patch_NativeCloudLayerSkip {
    @Patch.OnEnter(skipOn=true)
    public static boolean enter() {
        return NativeCloudShadows.suppressStockCloudLayer();
    }
}
