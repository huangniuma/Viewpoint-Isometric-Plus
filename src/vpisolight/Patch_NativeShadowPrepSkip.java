package vpisolight;
import vpiso.*;
import me.zed_0xff.zombie_buddy.Patch;

/** Skip skeletal shadow-blob bone projection when VP dynamic shadows suppress native blobs. */
@Patch(className="zombie.characters.IsoGameCharacter", methodName="renderShadow", strictMatch=true)
public final class Patch_NativeShadowPrepSkip {
    @Patch.OnEnter(skipOn=true)
    public static boolean enter(@Patch.Argument(0) float x, @Patch.Argument(1) float y, @Patch.Argument(2) float z) {
        return NativeSpriteShadows.suppress();
    }
}
