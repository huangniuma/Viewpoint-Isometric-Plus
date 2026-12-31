package vpiso;

import org.joml.Matrix4f;
import org.lwjgl.opengl.*;
import viewpoint.core.Frame;
import viewpoint.platform.ShaderPacks;
import viewpoint.render.FrameContext;
import viewpoint.render.SceneData;
import viewpoint.render.WorldRenderer;

/** Grass and snow share the native target layout. Each owns its textures, context and clock. */
abstract class NativeTerrainOverlay {
    private static final Class<?>[] SCENE={SceneData.class}, FLOOR={SceneData.class,boolean.class}, TIME={long.class};
    private static final Class<?>[] MODEL={SceneData.class,long.class,float.class,float.class,float.class,float.class};
    static final int BASE_UNIT=143;
    final FrameContext context=new FrameContext();
    private final Matrix4f identityView=new Matrix4f();
    final int[] viewport=new int[4];
    private Bindings cachedBindings;
    int color,ground,occlusion,width,height,nativeDepth;
    boolean masked;
    private long previousDraw;

    final boolean ready() {
        if (!IsometricShaders.supports(ShaderPacks.active().pack)) return false;
        WorldRenderer.prepare(Long.MAX_VALUE);
        if (!(Boolean)GameAccess.field("viewpoint.render.WorldRenderer","ready",null)) return false;
        GameAccess.staticCall("viewpoint.render.PackLinks","follow");
        GL11.glGetIntegerv(GL11.GL_VIEWPORT,viewport);
        return viewport[2]>0 && viewport[3]>0 && GL11.glGetInteger(GL11.GL_DEPTH_BITS)!=0;
    }

    private void allocate(int texture,int format) {
        GL11.glBindTexture(GL11.GL_TEXTURE_2D,texture);
        GL11.glTexImage2D(GL11.GL_TEXTURE_2D,0,format,width,height,0,
                format==GL30.GL_DEPTH_COMPONENT32F?GL11.GL_DEPTH_COMPONENT:GL11.GL_RGBA,
                format==GL11.GL_RGBA8?GL11.GL_UNSIGNED_BYTE:GL11.GL_FLOAT,0L);
        GL11.glTexParameteri(GL11.GL_TEXTURE_2D,GL11.GL_TEXTURE_MIN_FILTER,GL11.GL_NEAREST);
        GL11.glTexParameteri(GL11.GL_TEXTURE_2D,GL11.GL_TEXTURE_MAG_FILTER,GL11.GL_NEAREST);
        GL11.glTexParameteri(GL11.GL_TEXTURE_2D,GL11.GL_TEXTURE_WRAP_S,GL12.GL_CLAMP_TO_EDGE);
        GL11.glTexParameteri(GL11.GL_TEXTURE_2D,GL11.GL_TEXTURE_WRAP_T,GL12.GL_CLAMP_TO_EDGE);
    }

    private void copy(int texture) {
        GL11.glBindTexture(GL11.GL_TEXTURE_2D,texture);
        GL11.glCopyTexSubImage2D(GL11.GL_TEXTURE_2D,0,0,0,viewport[0],viewport[1],width,height);
    }

    final void capture(Bindings saved,boolean depth,Frame frame,NativeReceiver receiver) {
        if(color==0)color=GL11.glGenTextures();
        if(ground==0)ground=GL11.glGenTextures();
        if(occlusion==0)occlusion=GL11.glGenTextures();
        if(depth && nativeDepth==0)nativeDepth=GL11.glGenTextures();
        if(width!=viewport[2] || height!=viewport[3]) {
            width=viewport[2];height=viewport[3];
            allocate(color,GL11.GL_RGBA8);
            allocate(ground,GL11.GL_RGBA8);
            allocate(occlusion,GL30.GL_RGBA32F);
            if(depth)allocate(nativeDepth,GL30.GL_DEPTH_COMPONENT32F);
        }
        GL30.glBindFramebuffer(GL30.GL_READ_FRAMEBUFFER,saved.draw);
        int buffer=GL11.glGetInteger(GL11.GL_READ_BUFFER);
        try {
            if(saved.draw!=0)GL11.glReadBuffer(GL30.GL_COLOR_ATTACHMENT0);
            copy(color);
            if(depth)copy(nativeDepth);
            if(masked) {
                GL11.glReadBuffer(GL30.GL_COLOR_ATTACHMENT0+7);copy(ground);
                GL11.glReadBuffer(GL30.GL_COLOR_ATTACHMENT0+6);copy(occlusion);
            }
        } finally { GL11.glReadBuffer(buffer);GL30.glBindFramebuffer(GL30.GL_READ_FRAMEBUFFER,saved.read); }
        context.scene=frame.scene;context.pipeline=ShaderPacks.active().pipeline;
        context.width=context.outputWidth=width;context.height=context.outputHeight=height;
        context.halfWidth=(width+1)/2;context.halfHeight=(height+1)/2;
        context.view=identityView.identity();context.eyeX=0;context.eyeY=1.5f;context.eyeZ=0;
        context.viewProjection.set(NativeSurfaces.projection(receiver));
        context.invViewProjection.set(context.viewProjection).invert();
        context.jitteredProjection.set(context.viewProjection);
        context.time=frame.scene.time;context.cloudTime=frame.scene.cloudTime;
        GameAccess.set("viewpoint.render.FrameContext","index",context,frame.number);
        long now=System.nanoTime();
        float seconds=previousDraw==0?0f:Math.min(.1f,Math.max(0f,(now-previousDraw)*1e-9f));
        previousDraw=now;
        GameAccess.set("viewpoint.render.FrameContext","frameSeconds",context,seconds);
    }

    static void prepare(Frame frame,Object models) {
        WorldRenderer.cullFromPlayer=false;
        GameAccess.staticCall("viewpoint.render.FrameStream","frameStarted");
        GameAccess.call("viewpoint.render.FarRelief","frame",null,SCENE,frame.scene);
        GameAccess.call("viewpoint.render.FloorBakes","update",GameAccess.field("viewpoint.render.WorldRenderer","floors",null),FLOOR,frame.scene,false);
        GameAccess.call("viewpoint.render.PackModels","upload",null,TIME,System.nanoTime());
        GameAccess.call("viewpoint.render.Meshes","prepare",null,SCENE,frame.scene);
        GameAccess.call("viewpoint.render.NearLight","update",GameAccess.field("viewpoint.render.WorldRenderer","nearLight",null),SCENE,frame.scene);
        GameAccess.staticCall("viewpoint.render.TilePalette","update");
        GameAccess.staticCall("viewpoint.render.TilePalette","bind");
        GameAccess.call("viewpoint.render.ModelPass","prepare",models,MODEL,frame.scene,frame.number,1f,0f,0f,0f);
    }

    final void bindBase() {
        GL11.glDisable(GL11.GL_BLEND);GL11.glDisable(GL11.GL_ALPHA_TEST);
        GL11.glDisable(GL11.GL_STENCIL_TEST);GL11.glDisable(GL11.GL_SCISSOR_TEST);
        GL11.glEnable(GL11.GL_DEPTH_TEST);GL11.glDepthFunc(GL11.GL_LEQUAL);GL11.glDepthMask(true);
        GL11.glColorMask(true,true,true,true);
        GL13.glActiveTexture(GL13.GL_TEXTURE0+BASE_UNIT);GL11.glBindTexture(GL11.GL_TEXTURE_2D,color);GL33.glBindSampler(BASE_UNIT,0);
    }

    final Bindings saveBindings(int[] units, int slots, boolean extended) {
        if (cachedBindings == null) cachedBindings = new Bindings(units, slots, extended);
        else cachedBindings.capture();
        return cachedBindings;
    }

    /** One snapshot per draw. Snow also uses array, 3D and buffer textures. */
    static final class Bindings {
        private static final int[] IMAGE_KEYS={GL42.GL_IMAGE_BINDING_NAME,GL42.GL_IMAGE_BINDING_LEVEL,GL42.GL_IMAGE_BINDING_LAYERED,
                GL42.GL_IMAGE_BINDING_LAYER,GL42.GL_IMAGE_BINDING_ACCESS,GL42.GL_IMAGE_BINDING_FORMAT};
        int draw, read;
        private int active;
        private final int[] units,textures,samplers,storage,image=new int[IMAGE_KEYS.length];
        private final long[] start,size;
        private final int stride;
        private int ssbo,indirect,copyRead,copyWrite;
        final int[] buffers;
        boolean cull;

        Bindings(int[] units,int slots,boolean extended) {
            this.units=units;stride=extended?4:1;
            textures=new int[units.length*stride];samplers=new int[units.length];
            buffers=new int[Math.min(8,GL11.glGetInteger(GL20.GL_MAX_DRAW_BUFFERS))];
            storage=new int[slots];start=new long[slots];size=new long[slots];
            capture();
        }

        void capture() {
            draw=GL11.glGetInteger(GL30.GL_DRAW_FRAMEBUFFER_BINDING);read=GL11.glGetInteger(GL30.GL_READ_FRAMEBUFFER_BINDING);
            active=GL11.glGetInteger(GL13.GL_ACTIVE_TEXTURE);
            for(int i=0;i<units.length;i++) {
                GL13.glActiveTexture(GL13.GL_TEXTURE0+units[i]);
                int p=i*stride;
                textures[p]=GL11.glGetInteger(GL11.GL_TEXTURE_BINDING_2D);
                if(stride==4) {
                    textures[p+1]=GL11.glGetInteger(GL30.GL_TEXTURE_BINDING_2D_ARRAY);
                    textures[p+2]=GL11.glGetInteger(GL12.GL_TEXTURE_BINDING_3D);
                    textures[p+3]=GL11.glGetInteger(GL31.GL_TEXTURE_BINDING_BUFFER);
                }
                samplers[i]=GL30.glGetIntegeri(GL33.GL_SAMPLER_BINDING,units[i]);
            }
            for(int i=0;i<buffers.length;i++)buffers[i]=GL11.glGetInteger(GL20.GL_DRAW_BUFFER0+i);
            ssbo=GL11.glGetInteger(GL43.GL_SHADER_STORAGE_BUFFER_BINDING);
            for(int i=0;i<storage.length;i++) {
                storage[i]=GL30.glGetIntegeri(GL43.GL_SHADER_STORAGE_BUFFER_BINDING,i);
                start[i]=GL32.glGetInteger64i(GL43.GL_SHADER_STORAGE_BUFFER_START,i);
                size[i]=GL32.glGetInteger64i(GL43.GL_SHADER_STORAGE_BUFFER_SIZE,i);
            }
            indirect=GL11.glGetInteger(GL40.GL_DRAW_INDIRECT_BUFFER_BINDING);
            copyRead=GL11.glGetInteger(GL31.GL_COPY_READ_BUFFER);copyWrite=GL11.glGetInteger(GL31.GL_COPY_WRITE_BUFFER);
            for(int i=0;i<image.length;i++)image[i]=GL30.glGetIntegeri(IMAGE_KEYS[i],0);
            cull=WorldRenderer.cullFromPlayer;
        }

        void select(int[] targets) {
            // A default framebuffer can report GL_BACK, valid only for a single draw target.
            if(draw==0) {
                int count=targets.length;
                while(count>1 && targets[count-1]==GL11.GL_NONE)count--;
                if(count==1) { GL11.glDrawBuffer(targets[0]);return; }
            }
            GL20.glDrawBuffers(targets);
        }

        void restore(int[] viewport) {
            for(int i=0;i<storage.length;i++) {
                if(storage[i]!=0 && size[i]>0)GL30.glBindBufferRange(GL43.GL_SHADER_STORAGE_BUFFER,i,storage[i],start[i],size[i]);
                else GL30.glBindBufferBase(GL43.GL_SHADER_STORAGE_BUFFER,i,storage[i]);
            }
            GL15.glBindBuffer(GL43.GL_SHADER_STORAGE_BUFFER,ssbo);
            GL15.glBindBuffer(GL40.GL_DRAW_INDIRECT_BUFFER,indirect);
            GL15.glBindBuffer(GL31.GL_COPY_READ_BUFFER,copyRead);GL15.glBindBuffer(GL31.GL_COPY_WRITE_BUFFER,copyWrite);
            GL42.glBindImageTexture(0,image[0],image[1],image[2]!=0,image[3],image[4],image[5]);
            GL30.glBindFramebuffer(GL30.GL_DRAW_FRAMEBUFFER,draw);GL30.glBindFramebuffer(GL30.GL_READ_FRAMEBUFFER,read);
            select(buffers);
            GL11.glViewport(viewport[0],viewport[1],viewport[2],viewport[3]);
            for(int i=0;i<units.length;i++) {
                GL13.glActiveTexture(GL13.GL_TEXTURE0+units[i]);
                int p=i*stride;
                GL11.glBindTexture(GL11.GL_TEXTURE_2D,textures[p]);
                if(stride==4) {
                    GL11.glBindTexture(GL30.GL_TEXTURE_2D_ARRAY,textures[p+1]);
                    GL11.glBindTexture(GL12.GL_TEXTURE_3D,textures[p+2]);
                    GL11.glBindTexture(GL31.GL_TEXTURE_BUFFER,textures[p+3]);
                }
                GL33.glBindSampler(units[i],samplers[i]);
            }
            GL13.glActiveTexture(active);
        }
    }
}
