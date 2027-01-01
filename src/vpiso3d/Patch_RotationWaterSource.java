package vpiso3d;
import vpiso.*;
import me.zed_0xff.zombie_buddy.Patch;

@Patch(className="zombie.core.opengl.ShaderUnit", methodName="compile", strictMatch=true)
public final class Patch_RotationWaterSource {
    @Patch.OnExit
    public static void exit(@Patch.This Object unit, @Patch.Return boolean compiled) {
        if (compiled && vpiso.Main.compatible) RotationWater.onUnitCompiled(unit);
    }
}
