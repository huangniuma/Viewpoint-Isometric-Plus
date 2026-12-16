package vpiso;

import viewpoint.core.Frame;
import zombie.iso.IsoCell;
import zombie.iso.IsoGridSquare;

/** Native sight/fade snapshot, owned by the same sprite buffer as its receiver. */
public final class NativeRelightMask {
    public static final int SIZE=64;
    public final byte[] pixels=new byte[SIZE*SIZE];
    public final byte[] exterior=new byte[SIZE*SIZE];
    public int x,y,z;

    public void capture(Frame frame,Object cell,int player) {
        x=(int)Math.floor(frame.camX)-SIZE/2;y=(int)Math.floor(frame.camY)-SIZE/2;z=(int)Math.floor(frame.camZ);
        IsoCell world=(IsoCell)cell;
        // Each row has 66 samples including the halo. Bit i represents the
        // three horizontal samples centred at output i. Intersect three rows
        // to keep the native 3x3 visibility test, even at columns 0 and 63.
        long older=0, previous=0;
        for(int row=0;row<SIZE+2;row++) {
            int window=0;
            long current=0;
            for(int col=0;col<SIZE+2;col++) {
                IsoGridSquare square=world.getGridSquare(x+col-1,y+row-1,z);
                // Roofed yards without rooms still receive physical sunlight.
                if(row>0 && row<=SIZE && col>0 && col<=SIZE)
                    exterior[(row-1)*SIZE+col-1]=square!=null && square.getRoomID()==-1L && !square.isInARoom()?(byte)255:0;
                var light=square==null?null:square.lighting[player];
                window=(window<<1 | (light!=null && light.bCanSee() && light.darkMulti()>=1f ? 1 : 0)) & 7;
                if(window==7)current|=1L<<(col-2);
            }
            if(row>=2) {
                long valid=older & previous & current;
                int start=(row-2)*SIZE;
                for(int col=0;col<SIZE;col++)pixels[start+col]=(byte)-((valid>>>col)&1L);
            }
            older=previous;
            previous=current;
        }
    }
}
