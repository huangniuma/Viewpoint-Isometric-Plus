package vpisolight;
import vpiso.*;
import me.zed_0xff.zombie_buddy.Patch;
import zombie.iso.IsoObject;
import zombie.iso.IsoDirections;
import zombie.iso.sprite.IsoSprite;

@Patch(className="zombie.iso.sprite.IsoSprite",methodName="renderCurrentAnim_FBORender",strictMatch=true)
public final class Patch_NativeSourceSprite {
    @Patch.OnEnter
    public static void enter(@Patch.This IsoSprite sprite,@Patch.Argument(0) Object instance,@Patch.Argument(1) IsoObject object,
            @Patch.Argument(2) float x,@Patch.Argument(3) float y,@Patch.Argument(4) float z,
            @Patch.Argument(5) IsoDirections direction,@Patch.Argument(10) Object shaper,
            @Patch.Local("vpIsoSource") int token) {
        token=NativeGround.queueSprite(sprite,instance,object,x,y,z,direction,shaper);
    }
    @Patch.OnExit(onThrowable=Throwable.class)
    public static void exit(@Patch.Local("vpIsoSource") int token) {if(token!=0)NativeGround.queueSpriteEnd(token);}
}
