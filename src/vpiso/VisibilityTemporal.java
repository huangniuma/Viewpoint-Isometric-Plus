package vpiso;

import java.util.*;
import org.joml.Matrix4f;
import org.lwjgl.opengl.*;
import viewpoint.platform.GlProgram;
import viewpoint.render.FrameContext;
import viewpoint.render.SceneData;

/** Nearest fading surfaces supply temporal depth/motion without changing colour or physical depth. */
public final class VisibilityTemporal {
    private static GlProgram mesh,model;
    private static Object pack,targetsOwner;
    private static int depth,velocity,fbo,width,height;
    private static long index=Long.MIN_VALUE;
    private static SceneData scene;
    private static boolean scoped;

    public static Object begin(Object consumer,FrameContext context) {
        if(scoped || !Main.compatible || !IsometricBridge.modelRendering()
                || IsometricBridge.renderFrame().scene!=context.scene
                || !NativeObjectState.temporalFade(context.scene))return null;
        Object targets=GameAccess.field(consumer.getClass().getName(),"targets",consumer);
        int originalDepth=number(targets,"depth"),originalVelocity=number(targets,"velocity");
        long current=((Number)GameAccess.field("viewpoint.render.FrameContext","index",context)).longValue();
        if(targetsOwner!=targets || scene!=context.scene || index!=current
                || width!=context.width || height!=context.height) {
            draw(context,targets);
            targetsOwner=targets;scene=context.scene;index=current;
        }
        GameAccess.set("viewpoint.render.Targets","depth",targets,depth);
        GameAccess.set("viewpoint.render.Targets","velocity",targets,velocity);
        scoped=true;
        return new Scope(targets,originalDepth,originalVelocity);
    }

    public static void end(Object saved) {
        if(!(saved instanceof Scope scope))return;
        try {
            GameAccess.set("viewpoint.render.Targets","depth",scope.targets,scope.depth);
            GameAccess.set("viewpoint.render.Targets","velocity",scope.targets,scope.velocity);
        } finally {scoped=false;}
    }

    private static void draw(FrameContext context,Object targets) {
        int program=GL11.glGetInteger(GL20.GL_CURRENT_PROGRAM);
        int draw=GL11.glGetInteger(GL30.GL_DRAW_FRAMEBUFFER_BINDING);
        int read=GL11.glGetInteger(GL30.GL_READ_FRAMEBUFFER_BINDING);
        int vao=GL11.glGetInteger(GL30.GL_VERTEX_ARRAY_BINDING);
        int active=GL11.glGetInteger(GL13.GL_ACTIVE_TEXTURE);
        int[] units=new int[42],samplers=new int[42],textures=new int[42],arrays=new int[42],buffers=new int[42];
        for(int i=0;i<35;i++)units[i]=i<19?i:i+45;
        System.arraycopy(new int[]{29,39,41,48,82,136,147},0,units,35,7);
        for(int i=0;i<units.length;i++) {
            samplers[i]=GL30.glGetIntegeri(GL33.GL_SAMPLER_BINDING,units[i]);
            GL13.glActiveTexture(GL13.GL_TEXTURE0+units[i]);
            textures[i]=GL11.glGetInteger(GL11.GL_TEXTURE_BINDING_2D);
            arrays[i]=GL11.glGetInteger(GL30.GL_TEXTURE_BINDING_2D_ARRAY);
            buffers[i]=GL11.glGetInteger(GL31.GL_TEXTURE_BINDING_BUFFER);
        }
        GL13.glActiveTexture(GL13.GL_TEXTURE0);
        GL11.glPushAttrib(GL11.GL_ALL_ATTRIB_BITS);
        try {
            ensure(context.width,context.height);
            int source=number(targets,"gbufferFbo");
            GL30.glBindFramebuffer(GL30.GL_READ_FRAMEBUFFER,source);
            int sourceRead=GL11.glGetInteger(GL11.GL_READ_BUFFER);
            try {
                GL11.glReadBuffer(GL30.GL_COLOR_ATTACHMENT3);
                GL30.glBindFramebuffer(GL30.GL_DRAW_FRAMEBUFFER,fbo);
                GL11.glDrawBuffer(GL30.GL_COLOR_ATTACHMENT3);
                GL11.glDisable(GL11.GL_SCISSOR_TEST);
                GL30.glBlitFramebuffer(0,0,width,height,0,0,width,height,
                        GL11.GL_DEPTH_BUFFER_BIT|GL11.GL_COLOR_BUFFER_BIT,GL11.GL_NEAREST);
            } finally {
                GL30.glBindFramebuffer(GL30.GL_READ_FRAMEBUFFER,source);
                GL11.glReadBuffer(sourceRead);
            }
            programs();
            GL30.glBindFramebuffer(GL30.GL_FRAMEBUFFER,fbo);
            GL20.glDrawBuffers(new int[]{GL11.GL_NONE,GL11.GL_NONE,GL11.GL_NONE,GL30.GL_COLOR_ATTACHMENT3});
            GL11.glViewport(0,0,width,height);
            GL11.glDisable(GL11.GL_BLEND);GL11.glDisable(GL11.GL_STENCIL_TEST);
            GL11.glDisable(GL11.GL_ALPHA_TEST);GL11.glDisable(GL11.GL_CULL_FACE);
            GL11.glEnable(GL11.GL_DEPTH_TEST);GL11.glDepthFunc(GL11.GL_LESS);GL11.glDepthMask(true);
            GL11.glColorMask(true,true,true,true);
            mesh.use();uniforms(mesh,context);
            mesh.set("uAlphaRange",.85f,2f);
            mesh.setInt("uAlphaHash",(Boolean)GameAccess.call("viewpoint.render.FrameContext","plantsHashed",context,new Class<?>[0])?1:0);
            mesh.set("uSkyLevel",context.scene.skyR,context.scene.skyG,context.scene.skyB);
            GameAccess.call("viewpoint.render.SurfacePass","glass",null,new Class<?>[]{GlProgram.class,SceneData.class},mesh,context.scene);
            GameAccess.call("viewpoint.render.Meshes","drawPlanned",null,
                    new Class<?>[]{SceneData.class,GlProgram.class,byte.class,boolean.class},context.scene,mesh,SceneData.VISIBLE,true);
            Object models=GameAccess.field("viewpoint.render.WorldRenderer","models",null);
            model.use();uniforms(model,context);
            model.set("uGlassOpaque",.85f);
            GameAccess.call("viewpoint.render.ModelPass","views",null,new Class<?>[]{GlProgram.class,FrameContext.class},model,context);
            for(boolean rigid:new boolean[]{false,true})
                GameAccess.call("viewpoint.render.ModelPass","iris",models,
                        new Class<?>[]{GlProgram.class,Matrix4f.class,float.class,boolean.class},model,context.viewProjection,0f,rigid);
        } finally {
            GL30.glBindFramebuffer(GL30.GL_DRAW_FRAMEBUFFER,draw);
            GL30.glBindFramebuffer(GL30.GL_READ_FRAMEBUFFER,read);
            GL30.glBindVertexArray(vao);
            GL11.glPopAttrib();
            for(int i=0;i<units.length;i++) {
                GL33.glBindSampler(units[i],samplers[i]);GL13.glActiveTexture(GL13.GL_TEXTURE0+units[i]);
                GL11.glBindTexture(GL11.GL_TEXTURE_2D,textures[i]);GL11.glBindTexture(GL30.GL_TEXTURE_2D_ARRAY,arrays[i]);
                GL11.glBindTexture(GL31.GL_TEXTURE_BUFFER,buffers[i]);
            }
            GL13.glActiveTexture(active);GL20.glUseProgram(program);
        }
    }

    private static void uniforms(GlProgram program,FrameContext context) {
        program.set("uViewProjection",context.viewProjection);
        program.set("uEye",context.eyeX,context.eyeY,context.eyeZ);
        program.set("uFadeNoise",((Number)GameAccess.call("viewpoint.render.FrameContext","fadeNoise",context,new Class<?>[0])).floatValue());
        program.set("uAlphaHashShift",((Number)GameAccess.call("viewpoint.render.FrameContext","alphaHashShift",context,new Class<?>[0])).floatValue());
        GameAccess.call("viewpoint.render.CameraClear","apply",null,new Class<?>[]{GlProgram.class},program);
    }

    private static void ensure(int w,int h) {
        if(depth!=0 && width==w && height==h)return;
        if(fbo!=0)GL30.glDeleteFramebuffers(fbo);
        if(depth!=0)GL11.glDeleteTextures(depth);
        if(velocity!=0)GL11.glDeleteTextures(velocity);
        int unpack=GL11.glGetInteger(GL21.GL_PIXEL_UNPACK_BUFFER_BINDING);
        GL15.glBindBuffer(GL21.GL_PIXEL_UNPACK_BUFFER,0);
        try {
            depth=texture(GL30.GL_DEPTH24_STENCIL8,GL30.GL_DEPTH_STENCIL,GL30.GL_UNSIGNED_INT_24_8,w,h);
            velocity=texture(GL30.GL_RGBA16F,GL11.GL_RGBA,GL11.GL_FLOAT,w,h);
        } finally {GL15.glBindBuffer(GL21.GL_PIXEL_UNPACK_BUFFER,unpack);}
        fbo=GL30.glGenFramebuffers();GL30.glBindFramebuffer(GL30.GL_FRAMEBUFFER,fbo);
        GL30.glFramebufferTexture2D(GL30.GL_FRAMEBUFFER,GL30.GL_DEPTH_STENCIL_ATTACHMENT,GL11.GL_TEXTURE_2D,depth,0);
        GL30.glFramebufferTexture2D(GL30.GL_FRAMEBUFFER,GL30.GL_COLOR_ATTACHMENT3,GL11.GL_TEXTURE_2D,velocity,0);
        GL11.glDrawBuffer(GL30.GL_COLOR_ATTACHMENT3);GL11.glReadBuffer(GL30.GL_COLOR_ATTACHMENT3);
        if(GL30.glCheckFramebufferStatus(GL30.GL_FRAMEBUFFER)!=GL30.GL_FRAMEBUFFER_COMPLETE)
            throw new IllegalStateException("Visibility temporal framebuffer incomplete");
        width=w;height=h;
    }

    private static int texture(int internal,int format,int type,int w,int h) {
        int value=GL11.glGenTextures();GL11.glBindTexture(GL11.GL_TEXTURE_2D,value);
        GL11.glTexImage2D(GL11.GL_TEXTURE_2D,0,internal,w,h,0,format,type,0L);
        GL11.glTexParameteri(GL11.GL_TEXTURE_2D,GL11.GL_TEXTURE_MIN_FILTER,GL11.GL_NEAREST);
        GL11.glTexParameteri(GL11.GL_TEXTURE_2D,GL11.GL_TEXTURE_MAG_FILTER,GL11.GL_NEAREST);
        GL11.glTexParameteri(GL11.GL_TEXTURE_2D,GL11.GL_TEXTURE_WRAP_S,GL12.GL_CLAMP_TO_EDGE);
        GL11.glTexParameteri(GL11.GL_TEXTURE_2D,GL11.GL_TEXTURE_WRAP_T,GL12.GL_CLAMP_TO_EDGE);
        return value;
    }

    private static void programs() {
        if(mesh!=null && pack==GlProgram.pack())return;
        Object surfaces=GameAccess.field("viewpoint.render.WorldRenderer","surfaces",null);
        Object models=GameAccess.field("viewpoint.render.WorldRenderer","models",null);
        GlProgram nextMesh=program("mesh.vert","gbuffer.frag",GameAccess.field("viewpoint.render.SurfacePass","gbuffer",surfaces));
        GlProgram nextModel;
        try {nextModel=program("model.vert","model_gbuffer.frag",GameAccess.field("viewpoint.render.ModelPass","gbuffer",models));}
        catch(Throwable error){nextMesh.delete();throw error;}
        if(mesh!=null){mesh.delete();model.delete();}
        mesh=nextMesh;model=nextModel;
        pack=GlProgram.pack();
    }

    /** Uses the actual selected material/visibility code; only its temporal output differs. */
    static String fragment(String path,String source) {
        String original=path.equals("gbuffer.frag")
                ?"if (vpIsoObjectPartial() && (vFlags & FLAG_BAKED_FLOOR) == 0) discard;"
                :"if (vpIsoObjectPartial()) discard;";
        int at=source.indexOf(original);
        if(at<0 || source.indexOf(original,at+original.length())>=0)
            throw new IllegalStateException("Unsupported visibility temporal fragment: "+path);
        source=source.substring(0,at)
                +"if (!vpIsoObjectPartial() || vpIsoObjectOpacity() * vpIsoGeometryOpacity() <= 1.0 / 255.0) discard;"
                +source.substring(at+original.length());
        if(path.equals("gbuffer.frag")) {
            int line=source.indexOf('\n')+1;
            source=source.substring(0,line)+"layout(location=3) out vec4 vpIsoFadeVelocity;\n"+source.substring(line);
            int end=source.indexOf("\n}",source.indexOf("void main()"));
            if(end<0)throw new IllegalStateException("Visibility mesh main missing");
            source=source.substring(0,end)+"\n  vpIsoFadeVelocity=vec4(0.0);"+source.substring(end);
        }
        return source;
    }

    @SuppressWarnings("unchecked")
    private static GlProgram program(String vertex,String fragment,Object original) {
        String source=fragment(fragment,expand(fragment));
        GlProgram result=GlProgram.fromSources("Visibility temporal "+fragment,
                new GlProgram.Sources(expand(vertex),null,null,null,source),Map.of(),Map.of(),List.of("visibility temporal inputs"));
        ((Map<String,Integer>)GameAccess.field("viewpoint.platform.GlProgram","samplers",original)).forEach(result::sampler);
        return result;
    }
    private static String expand(String path) {
        Object source=GameAccess.call("viewpoint.platform.Shaders","load",null,new Class<?>[]{String.class},path);
        return (String)GameAccess.field("viewpoint.platform.Shaders$Source","text",source);
    }
    private static int number(Object targets,String field) {
        return ((Number)GameAccess.field("viewpoint.render.Targets",field,targets)).intValue();
    }
    private record Scope(Object targets,int depth,int velocity) {}
    private VisibilityTemporal() {}
}
