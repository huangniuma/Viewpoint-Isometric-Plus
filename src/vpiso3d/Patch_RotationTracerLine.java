package vpiso3d;
import vpiso.*;
import me.zed_0xff.zombie_buddy.Patch;

@Patch(className="zombie.debug.LineDrawer", methodName="DrawIsoLine", strictMatch=true)
public final class Patch_RotationTracerLine {
    @Patch.OnEnter(skipOn=true)
    public static boolean enter(
            @Patch.Argument(0) float x0, @Patch.Argument(1) float y0, @Patch.Argument(2) float z0,
            @Patch.Argument(3) float x1, @Patch.Argument(4) float y1, @Patch.Argument(5) float z1,
            @Patch.Argument(6) float r, @Patch.Argument(7) float g, @Patch.Argument(8) float b,
            @Patch.Argument(9) float a, @Patch.Argument(10) float startThickness, @Patch.Argument(11) float endThickness) {
        return RotationInteraction.drawIsoLine(x0, y0, z0, x1, y1, z1, r, g, b, a, startThickness, endThickness);
    }
}
