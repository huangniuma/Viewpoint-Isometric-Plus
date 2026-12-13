package vpisolight;
import vpiso.*;
import me.zed_0xff.zombie_buddy.Patch;

/** Native shadow capture queues extra building with the same budget as VP preload. */
@Patch(className="viewpoint.world.ChunkBuilds", methodName="buildBudget", strictMatch=true)
public final class Patch_ShadowPreloadBudget {
    @Patch.OnExit
    public static void exit(@Patch.Argument(0) int waiting, @Patch.Argument(1) boolean behind,
                            @Patch.Return(readOnly=false) long budget) {
        budget = ShadowPreload.buildBudget(budget);
    }
}
