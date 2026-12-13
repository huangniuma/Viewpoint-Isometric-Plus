package vpiso3d;
import me.zed_0xff.zombie_buddy.Patch;

/** Full cache resets and the layer toggle still use the original forget path. */
@Patch(className="viewpoint.models.CharacterLooks",methodName="forget",strictMatch=true)
public final class Patch_RetainLooks {
    @Patch.OnEnter(skipOn=true) public static boolean enter() { return Patch_IsoViewOff.retaining(); }
}
