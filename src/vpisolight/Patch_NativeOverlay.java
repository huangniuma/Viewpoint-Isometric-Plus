package vpisolight;
import vpiso.*;

import me.zed_0xff.zombie_buddy.Patch;

/** Original world, cutaways, trees, visibility and interaction finish before the overlay. */
@Patch(className="zombie.iso.IsoCell", methodName="render", strictMatch=true)
public final class Patch_NativeOverlay {
    @Patch.OnEnter
    public static void enter(@Patch.This Object cell) { IsometricBridge.beforeNativeWorld(cell); }
    @Patch.OnExit(onThrowable=Throwable.class)
    public static void exit(@Patch.This Object cell, @Patch.Thrown Throwable error) {
        try { if (error == null && vpiso.Main.compatible) IsometricBridge.afterNativeWorld(cell); }
        finally { IsometricBridge.finishNativeWorld(); }
    }
}
