package vpisolight;
import vpiso.*;
import me.zed_0xff.zombie_buddy.Patch;
@Patch(className="zombie.gameStates.IngameState", methodName="exit", strictMatch=true)
public final class Patch_NativeShadowExit {
    @Patch.OnEnter
    public static void enter() { if (vpiso.Main.compatible) NativeSpriteShadows.endWorld(); }
}
