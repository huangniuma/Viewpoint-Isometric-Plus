package vpisolight;

import me.zed_0xff.zombie_buddy.Patch;
import vpiso.IsometricBridge;

/** PZO's indirect composite has no per-chunk depth/sampler callback. Let the
 * renderer take its own regular path for this cell, without changing Config. */
@Patch(className="pzopt.GlModern", methodName="mdiNow", strictMatch=true)
public final class Patch_NativeGroundPZOMdi {
    @Patch.OnExit
    public static void exit(@Patch.Return(readOnly=false) boolean mdi) {
        if (mdi && vpiso.Main.compatible && IsometricBridge.requiresChunkDraws()) mdi=false;
    }
}
