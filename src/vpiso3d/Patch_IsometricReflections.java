package vpiso3d;

import me.zed_0xff.zombie_buddy.Patch;
import viewpoint.render.FrameContext;
import vpiso.IsometricBridge;
import vpiso.Main;

/** Keep VP's SSR active in first/third person while letting 3D isometric frames use VP's built-in rest path. */
@Patch(className="viewpoint.render.ReflectionGate", methodName="open", strictMatch=true)
public final class Patch_IsometricReflections {
    @Patch.OnEnter(skipOn=true)
    public static boolean enter(@Patch.Argument(0) FrameContext frame,
                                @Patch.Local("vpIsoSkip") boolean skip) {
        skip = Main.compatible && IsometricBridge.modelRendering();
        return skip;
    }

    @Patch.OnExit
    public static void exit(@Patch.Local("vpIsoSkip") boolean skip,
                            @Patch.Return(readOnly=false) boolean result) {
        if (skip) result = false;
    }
}
