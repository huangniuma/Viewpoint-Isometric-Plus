package vpiso3d;
import vpiso.*;
import me.zed_0xff.zombie_buddy.Patch;
import viewpoint.render.FrameContext;

@Patch(className="viewpoint.render.TemporalPass",methodName="resolve",strictMatch=true)
public final class Patch_VisibilityTemporal {
    @Patch.OnEnter
    public static void enter(@Patch.This Object pass,@Patch.Argument(0) FrameContext context,
            @Patch.Argument(1) int texture,@Patch.Local("vpIsoVisibilityTemporal") Object scope) {
        scope=VisibilityTemporal.begin(pass,context);
    }
    @Patch.OnExit(onThrowable=Throwable.class)
    public static void exit(@Patch.Local("vpIsoVisibilityTemporal") Object scope) {VisibilityTemporal.end(scope);}
}
