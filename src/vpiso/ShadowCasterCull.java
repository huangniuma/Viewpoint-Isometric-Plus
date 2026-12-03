package vpiso;

import java.util.ArrayList;
import viewpoint.platform.GlProgram;
import viewpoint.render.SceneData;

/** Reject ordinary triangles outside the actual solar map, retaining every unknown/displaced source. */
public final class ShadowCasterCull {
    private static final ArrayList<Scope> scopes=new ArrayList<>();
    private static int depth;

    public static Object begin(SceneData scene,GlProgram program,byte mask) {
        if(!Main.compatible || scene==null || scene.relief!=null || IsometricBridge.renderFrame()==null
                || IsometricBridge.renderFrame().scene!=scene
                || (mask&(SceneData.CASTS_SHADOW|SceneData.CASTS_MID|SceneData.CASTS_FAR))==0)return null;
        Object shadows=GameAccess.field("viewpoint.render.WorldRenderer","shadows",null);
        if(shadows==null || program!=GameAccess.field("viewpoint.render.ShadowPass","program",shadows))return null;
        int size=((Number)GameAccess.field("viewpoint.render.ShadowPass","size",shadows)).intValue();
        if(size<=0)return null;
        // VP's matrix setter records the exact uploaded values; the pinned solar path
        // sets this matrix immediately before each map draw. Never read it from the GPU.
        int location=program.location("uViewProjection");
        Object values=GameAccess.field("viewpoint.platform.GlProgram","values",program);
        float[][] uniforms=(float[][])GameAccess.field("viewpoint.platform.Uniforms","floats",values);
        if(location<0 || location>=uniforms.length || uniforms[location]==null || uniforms[location].length!=16)return null;
        if(depth==scopes.size())scopes.add(new Scope());
        Scope scope=scopes.get(depth);
        scope.previous=scope.cull.enterShadow(scene,uniforms[location],size,size);
        depth++;
        return scope;
    }

    public static void end(Object saved) {
        if(!(saved instanceof Scope scope))return;
        NativeReceiverCull.restore(scope.previous);
        scope.previous=null;
        depth--;
    }

    private static final class Scope {
        final NativeReceiverCull cull=new NativeReceiverCull();
        NativeReceiverCull previous;
    }
    private ShadowCasterCull() {}
}
