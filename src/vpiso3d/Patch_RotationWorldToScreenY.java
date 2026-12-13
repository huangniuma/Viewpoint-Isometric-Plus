package vpiso3d;
import vpiso.*;
import me.zed_0xff.zombie_buddy.Patch;

@Patch(className="zombie.Lua.LuaManager$GlobalObject", methodName="isoToScreenY", strictMatch=true)
public final class Patch_RotationWorldToScreenY {
    @Patch.OnExit
    public static void exit(@Patch.Argument(0) int player, @Patch.Argument(1) float x,
            @Patch.Argument(2) float y, @Patch.Argument(3) float z, @Patch.Return(readOnly=false) float result) {
        result = RotationInteraction.worldToScreen(player, x, y, z, false, result);
    }
}
