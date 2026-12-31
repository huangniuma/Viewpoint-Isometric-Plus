package vpiso3d;

import me.zed_0xff.zombie_buddy.Patch;
import vpiso.IsometricBridge;
import vpiso.Main;

/** Keep a linked Minecraft/Iris shader pack warm for first/third person while 3D isometric frames use VP's native world path. */
@Patch(className="viewpoint.render.IrisMode", methodName="draw")
public final class Patch_IsometricIrisMode {
    @Patch.OnEnter(skipOn=true)
    public static boolean enter(@Patch.Local("vpIsoSkip") boolean skip) {
        skip = Main.compatible && IsometricBridge.modelRendering();
        return skip;
    }

    @Patch.OnExit
    public static void exit(@Patch.Local("vpIsoSkip") boolean skip,
                            @Patch.Return(readOnly=false) boolean result) {
        if (skip) result = false;
    }
}
