package vpisolight;
import vpiso.*;
import me.zed_0xff.zombie_buddy.Patch;
import org.joml.Vector3f;

/** Skip native shadow-blob pool allocation and slope math when VP dynamic shadows suppress blobs. */
@Patch(className="zombie.iso.fboRenderChunk.FBORenderShadows", methodName="addShadow", strictMatch=true)
public final class Patch_NativeShadowAddSkip {
    @Patch.OnEnter(skipOn=true)
    public static boolean enter(
            @Patch.Argument(0) float ox, @Patch.Argument(1) float oy, @Patch.Argument(2) float oz,
            @Patch.Argument(3) Vector3f dir, @Patch.Argument(4) float w, @Patch.Argument(5) float fm,
            @Patch.Argument(6) float bm, @Patch.Argument(7) float r, @Patch.Argument(8) float g,
            @Patch.Argument(9) float b, @Patch.Argument(10) float a, @Patch.Argument(11) boolean isVehicle) {
        return NativeSpriteShadows.suppress();
    }
}
