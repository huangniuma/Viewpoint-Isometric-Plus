package vpiso;

import org.lwjgl.opengl.*;
import viewpoint.core.Frame;
import viewpoint.platform.GlProgram;
import viewpoint.render.FrameContext;
import viewpoint.render.WorldRenderer;

/** Draws VP's real generated blades into native colour/depth, without replacing the native world. */
public final class NativeGrassOverlay extends NativeTerrainOverlay {
    private static final String PASS="viewpoint.render.GrassPass";
    private static final int[] UNITS={BASE_UNIT,144,145};
    private static Class<?>[] argsGrassDraw;
    private static NativeGrassOverlay active;
    private int[] drawTargets;
    public static final String GLSL="""
        uniform float vpIsoNativeGrass;
        uniform sampler2D vpIsoGrassBase;
        uniform sampler2D vpIsoGrassFloor, vpIsoGrassOcclusion;
        uniform float vpIsoGrassMasked;
        uniform vec4 vpIsoGrassScreen;
        layout(location=7) out vec4 vpIsoGrassGround;
        layout(location=6) out vec4 vpIsoGrassMetadata;
        """;
    public static final String OUTPUT="""
        if (vpIsoNativeGrass > 0.5) {
          vec2 uv=(gl_FragCoord.xy-vpIsoGrassScreen.xy)/vpIsoGrassScreen.zw;
          vec4 base=texture(vpIsoGrassBase,uv);
          // The displayed pixel includes the floor's material detail, not just light.
          // Use VP's captured root light; sample native colour only for blackout.
          if (max(base.r,max(base.g,base.b)) < .004) discard;
          vec3 grass=gAlbedo.rgb * clamp(vLight.rgb,0.0,1.0);
          if(vpIsoGrassMasked > .5) {
            vec4 owner=texture(vpIsoGrassOcclusion,uv);
            vec2 mean=owner.rg/max(owner.a,1.0e-6),point=round(mean);
            float variance=abs(owner.b/max(owner.a,1.0e-6)-dot(mean,mean));
            bool pure=all(lessThan(abs(mean-point),vec2(.002))) && variance<.25;
            bool blade=pure && point==vec2(-1,0);
            float blocked=owner.r;
            if(owner.r<0.0) {
              // Pure source over transparency has a known coverage. Mixed
              // foreground has no safe split for inserting another grass layer.
              blocked=blade?1.0:pure?owner.a:1.0;
              // Preserve the native level-zero wall/floor fade. Its X=-1
              // identifies coverage; both remaining moments must match that
              // wall. A source with a different X cannot pass this check.
              float weight=-owner.r,wall=owner.g/max(weight,1.0e-6);
              if(!pure && weight<=owner.a && abs(wall-round(wall))<.002
                  && wall>=1.0 && wall<1024.0
                  && abs(owner.b/weight-1.0-wall*wall)<.25)blocked=weight;
            }
            // The native ground contribution now contains floors only. Walls and
            // furniture remain in base-floor, including their translucent edges.
            float open=1.0-clamp(blocked,0.0,1.0);
            if(open < .004) discard;
            // Native sprites may share the floor's depth. Keep their original
            // premultiplied RGB, including translucent leaf/furniture edges.
            vec3 floor=texture(vpIsoGrassFloor,uv).rgb;
            grass*=open;
            gAlbedo=vec4(max(base.rgb-floor,vec3(0.0))+grass,base.a);
            // The existing native shadow compositor must receive the grass
            // colour at its actual blade depth, after this geometry pass.
            vpIsoGrassGround=vec4(grass,base.a);
            // Blades have real native depth, rather than a flat floor owner.
            vpIsoGrassMetadata=vec4(-1.0,0.0,1.0,1.0);
          } else gAlbedo=vec4(grass,base.a);
        }
        """;

    public static void onUse(GlProgram program) {
        if (!program.has("vpIsoNativeGrass")) return;
        program.set("vpIsoNativeGrass",active==null?0f:1f);
        if (active!=null) {
            int unit=GL11.glGetInteger(GL13.GL_ACTIVE_TEXTURE);
            GL13.glActiveTexture(GL13.GL_TEXTURE0+BASE_UNIT);
            GL11.glBindTexture(GL11.GL_TEXTURE_2D,active.color);GL33.glBindSampler(BASE_UNIT,0);
            GL13.glActiveTexture(GL13.GL_TEXTURE0+144);
            GL11.glBindTexture(GL11.GL_TEXTURE_2D,active.ground);GL33.glBindSampler(144,0);
            GL13.glActiveTexture(GL13.GL_TEXTURE0+145);
            GL11.glBindTexture(GL11.GL_TEXTURE_2D,active.occlusion);GL33.glBindSampler(145,0);
            GL13.glActiveTexture(unit);
            GL11.glEnable(GL11.GL_DEPTH_TEST);GL11.glDepthFunc(GL11.GL_LEQUAL);GL11.glDepthMask(true);
            program.setInt("vpIsoGrassBase",BASE_UNIT);
            program.setInt("vpIsoGrassFloor",UNITS[1]);program.setInt("vpIsoGrassOcclusion",UNITS[2]);
            program.set("vpIsoGrassMasked",active.masked?1f:0f);
            program.set("vpIsoGrassScreen",(float)active.viewport[0],(float)active.viewport[1],
                    (float)active.width,(float)active.height);
        }
    }

    /** Caller owns native GL attributes, caches, and retirement. */
    public void draw(Frame frame,NativeReceiver receiver) {
        draw(frame,receiver,0,0);
    }
    public void draw(Frame frame,NativeReceiver receiver,int floorTexture,int occlusionTexture) {
        if (viewpoint.render.Grass.reach()==0) return;
        if (!ready()) return;
        Bindings saved=saveBindings(UNITS,2,false);
        Object models=GameAccess.field("viewpoint.render.WorldRenderer","models",null);
        boolean prepared=false;
        IsometricBridge.rendering(frame);
        active=this;
        masked=floorTexture!=0 && occlusionTexture!=0;
        try {
            capture(saved,false,frame,receiver);
            prepare(frame,models);
            prepared=true;
            GL30.glBindFramebuffer(GL30.GL_FRAMEBUFFER,saved.draw);
            if(drawTargets==null || drawTargets.length!=saved.buffers.length) drawTargets=new int[saved.buffers.length];
            else java.util.Arrays.fill(drawTargets,0);
            drawTargets[0]=saved.draw==0?saved.buffers[0]:GL30.GL_COLOR_ATTACHMENT0;
            if(masked) { drawTargets[7]=GL30.GL_COLOR_ATTACHMENT0+7; drawTargets[6]=GL30.GL_COLOR_ATTACHMENT0+6; }
            saved.select(drawTargets);
            GL11.glViewport(viewport[0],viewport[1],width,height);
            bindBase();
            Object surfaces=GameAccess.field("viewpoint.render.WorldRenderer","surfaces",null);
            Object grass=GameAccess.field("viewpoint.render.SurfacePass","grass",surfaces);
            if(argsGrassDraw==null) argsGrassDraw=new Class<?>[]{FrameContext.class,GameAccess.type("viewpoint.render.Targets")};
            GameAccess.call(PASS,"draw",grass,argsGrassDraw,
                    context,GameAccess.field("viewpoint.render.WorldRenderer","targets",null));
        } finally {
            if (prepared) GameAccess.call("viewpoint.render.ModelPass","endFrame",models);
            active=null;IsometricBridge.rendering(null);WorldRenderer.cullFromPlayer=saved.cull;
            saved.restore(viewport);
        }
    }
}
