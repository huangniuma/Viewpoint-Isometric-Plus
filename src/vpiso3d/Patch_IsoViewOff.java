package vpiso3d;
import me.zed_0xff.zombie_buddy.Patch;
import vpiso.IsometricBridge;

/** FP calls viewOff every isometric frame, even when the 3D drawer still needs zombie looks. */
@Patch(className="viewpoint.FP",methodName="viewOff",strictMatch=true)
public final class Patch_IsoViewOff {
    private static final ThreadLocal<Boolean> retain = new ThreadLocal<>();
    public static boolean retaining() { return retain.get() == Boolean.TRUE; }
    public static void begin() { if (IsometricBridge.active()) retain.set(true); }
    public static void end() { retain.remove(); }
    @Patch.OnEnter public static void enter(@Patch.Argument(0) zombie.iso.IsoCell cell,
            @Patch.Argument(1) zombie.characters.IsoGameCharacter player) { begin(); }
    @Patch.OnExit(onThrowable=Throwable.class) public static void exit() { end(); }
}
