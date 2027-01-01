package vpiso3d;
import vpiso.*;
import me.zed_0xff.zombie_buddy.Patch;

@Patch(className="zombie.core.physics.BallisticsController", methodName="update", strictMatch=true)
public final class Patch_RotationBallistics {
    @Patch.OnEnter
    public static void enter(@Patch.This Object controller,
            @Patch.Local("vpIsoBallisticsState") int state) {
        state = RotationInteraction.enterBallistics(controller);
    }
    @Patch.OnExit(onThrowable=Throwable.class)
    public static void exit(@Patch.This Object controller,
            @Patch.Local("vpIsoBallisticsState") int state,
            @Patch.Thrown Throwable thrown) {
        RotationInteraction.exitBallistics(controller, state, thrown);
    }
}
