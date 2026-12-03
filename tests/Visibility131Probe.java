import java.lang.reflect.*;
import java.nio.file.*;
import java.util.*;
import org.joml.Matrix4f;
import org.joml.Vector4f;
import org.lwjgl.glfw.GLFW;
import org.lwjgl.opengl.*;
import viewpoint.core.Frame;
import viewpoint.models.ModelMotion;
import viewpoint.platform.*;
import viewpoint.render.*;
import vpiso.*;

/** Real VP prepared skinned models and temporal/vendor input consumers in a hidden GL context. */
public final class Visibility131Probe {
 static final int W=192;static int checks;
 static void require(boolean value,String why){checks++;if(!value)throw new AssertionError(why);}
 public static void main(String[] args)throws Exception {
  require(GLFW.glfwInit(),"GLFW");GLFW.glfwWindowHint(GLFW.GLFW_VISIBLE,0);
  GLFW.glfwWindowHint(GLFW.GLFW_CONTEXT_VERSION_MAJOR,4);GLFW.glfwWindowHint(GLFW.GLFW_CONTEXT_VERSION_MINOR,5);
  long window=GLFW.glfwCreateWindow(W,W,"visibility131",0,0);require(window!=0,"hidden window");
  try {
   GLFW.glfwMakeContextCurrent(window);GL.createCapabilities();Main.compatible=true;
   GameAccess.call("viewpoint.platform.ShaderPacks","discover",null,new Class<?>[]{java.io.File.class},(Object)null);
   String pack=System.getProperty("visibility.pack","default");
   TestShaderPacks.select(pack,pack.equals("somber")?"quality":"high",Map.of("upscaling","off","reflections","off","antialiasing","taaPlus","volumetrics","false"));
   int output=GL30.glGenFramebuffers();GL30.glBindFramebuffer(GL30.GL_FRAMEBUFFER,output);
   int colour=NativeGroundProbe.texture(W,W,null);GL30.glFramebufferTexture2D(GL30.GL_FRAMEBUFFER,GL30.GL_COLOR_ATTACHMENT0,GL11.GL_TEXTURE_2D,colour,0);
   Frame seed=NativeSurfaceReceiverProbe.frame();NativeSurfaceReceiverProbe.addModel(seed.scene,NativeSurfaceReceiverProbe.horizontal(0,1),true,false);
   Object meshes=GameAccess.field("viewpoint.render.ModelDraws","meshes",seed.scene.models),textures=GameAccess.field("viewpoint.render.ModelDraws","textures",seed.scene.models);
   Method follow=ModelMotion.class.getDeclaredMethod("follow",ModelDraws.class,int.class,Object.class,int.class);follow.setAccessible(true);
   Object identity=new Object();long[] clock={1_000_000_000L};GameAccess.set("viewpoint.render.WorldRenderer","clock",null,(java.util.function.LongSupplier)()->clock[0]);
   int partial=0,negativePixels=0,correctedPixels=0;
   for(int n=0;n<12;n++) {
    float alpha=n<2||n==11?1:n==10?0:.5f;
    Frame frame=NativeSurfaceReceiverProbe.frame();frame.number=6000+n;frame.camX=1000;frame.camY=2000;frame.scene.originX=-1000;frame.scene.originZ=-2000;
    frame.scene.cameraCut=n==0;frame.scene.fogStart=10000;frame.scene.fogEnd=20000;
    ModelDraws draws=frame.scene.models;ModelMotion.begin(draws);
    int palette=draws.palette(new float[]{1,0,0,n*.06f,0,1,0,0,0,0,1,0},1);
    int slot=draws.add((zombie.core.skinnedmodel.model.ModelMesh)Array.get(meshes,0),null,(zombie.core.textures.Texture)Array.get(textures,0),new Matrix4f(),palette,palette,GL11.GL_NONE,ModelDraws.COLOUR|ModelDraws.SHADOW);
    draws.bounds(slot,0,0,0,3);draws.material(slot,1,1,1,1);draws.light(slot,1,1,1,1);follow.invoke(null,draws,slot,identity,1);ModelMotion.end(draws);
    if(alpha<1){float[] values=(float[])GameAccess.field("viewpoint.render.ModelDraws","values",draws);values[57]=alpha;}
    NativeObjectState state=new NativeObjectState();MousePick.ask=null;state.beginCapture(frame);
    try{if(alpha<1)NativeObjectState.characterFade(frame,identity,0,alpha);}finally{NativeObjectState.endCapture();}
    Matrix4f view=new Matrix4f();float[] eye=new float[3];IsoCameraMath.matrices(new IsoCameraMath.Fit(1000,2000,4),1000,2000,W,W,frame.scene.projection,view,eye);
    GL30.glBindFramebuffer(GL30.GL_FRAMEBUFFER,output);GL11.glViewport(0,0,W,W);GL11.glDisable(GL11.GL_SCISSOR_TEST);
    IsometricBridge.modelWorldRendering(frame,IsometricEffects.DEFAULT,true);state.beginRender();clock[0]+=33_333_333L;
    try {
     require(WorldRenderer.begin(frame.scene,frame.number,1,view,eye[0],eye[1],eye[2]),"world begin");
     Object targets=GameAccess.field("viewpoint.render.WorldRenderer","targets",null),temporal=GameAccess.field("viewpoint.render.WorldRenderer","temporal",null);
     int originalDepth=integer(targets,"depth"),originalMotion=integer(targets,"velocity");
     float[] physicalDepth=texture(originalDepth,1),physicalMotion=texture(originalMotion,4);
     FrameContext context=(FrameContext)GameAccess.field("viewpoint.render.WorldRenderer","frame",null);
     if(n==2)for(String path:new String[]{"gbuffer.frag","model_gbuffer.frag"}) {
      Object loaded=GameAccess.call("viewpoint.platform.Shaders","load",null,new Class<?>[]{String.class},path);
      String expanded=(String)GameAccess.field("viewpoint.platform.Shaders$Source","text",loaded);
      Files.writeString(Path.of(args[0]).resolve("actual-"+path),expanded);
     }
     Object scope=VisibilityTemporal.begin(temporal,context);
     if(alpha>0&&alpha<1) {
      partial++;require(scope!=null,"partial model had no temporal scope");
      float[] motion=texture(integer(targets,"velocity"),4),depth=texture(integer(targets,"depth"),1);
      int hits=0,baseline=0;double vx=0,vy=0;
      for(int i=0;i<W*W;i++) {
       if(physicalMotion[i*4+3]>.5)baseline++;
       if(motion[i*4+3]>.5){hits++;vx+=motion[i*4];vy+=motion[i*4+1];require(depth[i]<physicalDepth[i],"fading motion does not have its surface depth");}
      }
      require(baseline==0,"negative control unexpectedly has faded-model motion");require(hits>100,"no corrected posed pixels");
      Matrix4f current=(Matrix4f)GameAccess.field("viewpoint.render.FrameContext","plainViewProjection",context),previous=(Matrix4f)GameAccess.field("viewpoint.render.FrameContext","previousViewProjection",context);
      Vector4f a=current.transform(new Vector4f(n*.06f,0,0,1)),b=previous.transform(new Vector4f((n-1)*.06f,0,0,1));
      require(Math.abs(vx/hits-(a.x/a.w-b.x/b.w)*.5f)<.0001,"posed X motion wrong");
      require(Math.abs(vy/hits-(a.y/a.w-b.y/b.w)*.5f)<.0001,"posed Y motion wrong");
      negativePixels+=baseline;correctedPixels+=hits;
      require(VisibilityTemporal.begin(temporal,context)==null,"nested scope replaced original ownership");
     } else require(scope==null,"opaque/zero model allocated temporal scope");
     VisibilityTemporal.end(scope);
     require(integer(targets,"depth")==originalDepth && integer(targets,"velocity")==originalMotion,"input handles not restored");
     require(Arrays.equals(physicalDepth,texture(originalDepth,1)),"physical depth changed");require(Arrays.equals(physicalMotion,texture(originalMotion,4)),"opaque motion changed");
     if(n==4)vendor(context,targets);
     WorldRenderer.drawTranslucent(frame.scene);WorldRenderer.finish(frame.scene);
     require(integer(targets,"depth")==originalDepth && integer(targets,"velocity")==originalMotion,"woven temporal consumer leaked targets");
     require(GL11.glGetError()==0,"OpenGL error at frame "+n);
    } finally {state.endRender();IsometricBridge.rendering(null);}
   }
   int meshPixels=meshes(output,clock);
   System.out.println("VISIBILITY131 GPU PASS pack="+pack+" checks="+checks+" partialFrames="+partial+" baselineFadedMotionPixels="+negativePixels+" correctedFadedMotionPixels="+correctedPixels+" meshTemporalPixels="+meshPixels+"; actual posed geometry + world/TAA, native mesh source table, zero/opaque endpoints, foreground occlusion; physical depth/motion unchanged, nested scope and woven consumer restoration; no game attach");
  }finally {NativeObjectState.endCapture();IsometricBridge.rendering(null);GLFW.glfwDestroyWindow(window);GLFW.glfwTerminate();}
 }
 @SuppressWarnings("unchecked")
 static int meshes(int output,long[] clock)throws Exception {
  int total=0;
  for(int n=0;n<8;n++) {
   float alpha=new float[]{0,.25f,.5f,1}[n%4];boolean occluded=n>=4;
   Frame frame=NativeSurfaceReceiverProbe.frame();frame.number=6100+n;frame.camX=1000;frame.camY=2000;
   frame.scene.originX=-1000;frame.scene.originZ=-2000;frame.scene.fogStart=10000;frame.scene.fogEnd=20000;
   Object mesh=NativeSurfaceReceiverProbe.mesh(frame.scene,0,NativeSurfaceReceiverProbe.horizontal(0,1));
   GameAccess.set("viewpoint.render.ChunkMeshData","spans",mesh,new int[]{0,0,6});
   frame.scene.meshFlags[0]|=SceneData.VISIBLE;
   frame.scene.meshPlan[0]=-1;
   if(occluded)NativeSurfaceReceiverProbe.addModel(frame.scene,NativeSurfaceReceiverProbe.horizontal(1,2),false,false);
   Object source=NativeSurfaceReceiverProbe.allocate(zombie.iso.IsoObject.class);
   NativeObjectState state=new NativeObjectState();MousePick.ask=null;state.beginCapture(frame);
   try {
    NativeObjectState.model(frame,source,frame.scene.models.count(),alpha);
    Map<Object,Object> sources=(Map<Object,Object>)GameAccess.field("vpiso.NativeObjectState","sources",state);
    Map<Integer,Object> meshes=(Map<Integer,Object>)GameAccess.field("vpiso.NativeObjectState","meshes",state);
    meshes.put(0,Map.of(0,sources.get(source)));
   }finally{NativeObjectState.endCapture();}
   Matrix4f view=new Matrix4f();float[] eye=new float[3];IsoCameraMath.matrices(new IsoCameraMath.Fit(1000,2000,4),1000,2000,W,W,frame.scene.projection,view,eye);
   GL30.glBindFramebuffer(GL30.GL_FRAMEBUFFER,output);GL11.glViewport(0,0,W,W);IsometricBridge.modelWorldRendering(frame,IsometricEffects.DEFAULT,true);
   state.beginRender();clock[0]+=33_333_333L;
   try {
    require(WorldRenderer.begin(frame.scene,frame.number,1,view,eye[0],eye[1],eye[2]),"mesh begin");
    Object targets=GameAccess.field("viewpoint.render.WorldRenderer","targets",null),temporal=GameAccess.field("viewpoint.render.WorldRenderer","temporal",null);
    int originalDepth=integer(targets,"depth"),originalMotion=integer(targets,"velocity");
    float[] old=texture(originalDepth,1),oldMotion=texture(originalMotion,4);
    FrameContext context=(FrameContext)GameAccess.field("viewpoint.render.WorldRenderer","frame",null);
    Object scope=VisibilityTemporal.begin(temporal,context);
    if(alpha>0&&alpha<1) {
     require(scope!=null,"mesh partial scope missing");float[] corrected=texture(integer(targets,"depth"),1),motion=texture(integer(targets,"velocity"),4);
     int hits=0;
     for(int i=0;i<W*W;i++) {
      if(occluded && old[i]<1)require(corrected[i]==old[i],"hidden mesh temporal inputs leaked through foreground");
      if(corrected[i]<old[i]){hits++;require(motion[i*4+3]==0,"static mesh copied background actor motion");}
     }
     System.out.println("MESH131 n="+n+" alpha="+alpha+" flags="+frame.scene.meshFlags[0]+" VISIBLE="+SceneData.VISIBLE+" arena="+GameAccess.field("viewpoint.render.ChunkMeshData","arenaFirst",mesh)+" counts="+Arrays.toString((int[])GameAccess.field("vpiso.NativeObjectState","counts",state))+" originalDepthPixels="+countDepth(old)+" correctedPixels="+hits);
     if(occluded)require(countDepth(old)>100,"foreground fixture missing");
     else require(hits>100,"fading mesh surface missing from temporal inputs");
     total+=hits;
    }else require(scope==null,"mesh endpoint scope");
    VisibilityTemporal.end(scope);
    require(Arrays.equals(old,texture(originalDepth,1)),"mesh pass altered physical depth");require(Arrays.equals(oldMotion,texture(originalMotion,4)),"mesh pass altered opaque motion");
    WorldRenderer.drawTranslucent(frame.scene);WorldRenderer.finish(frame.scene);
    require(integer(targets,"depth")==originalDepth && integer(targets,"velocity")==originalMotion,"mesh temporal consumer leaked targets");
    require(GL11.glGetError()==0,"mesh GL error "+n);
   }finally{state.endRender();IsometricBridge.rendering(null);NativeSurfaceReceiverProbe.retire(mesh);}
  }
  return total;
 }
 static int countDepth(float[] values){int count=0;for(float value:values)if(value<1)count++;return count;}
 static void vendor(FrameContext context,Object targets)throws Exception {
  Constructor<?> constructor=GameAccess.type("viewpoint.render.VendorInputs").getDeclaredConstructor(GameAccess.type("viewpoint.render.Targets"));constructor.setAccessible(true);
  Object vendor=constructor.newInstance(targets);
  int framebuffer=GL30.glGenFramebuffers();GL30.glBindFramebuffer(GL30.GL_FRAMEBUFFER,framebuffer);
  int d=GL11.glGenTextures();GL11.glBindTexture(GL11.GL_TEXTURE_2D,d);GL11.glTexImage2D(GL11.GL_TEXTURE_2D,0,GL30.GL_R32F,W,W,0,GL11.GL_RED,GL11.GL_FLOAT,0L);
  GL30.glFramebufferTexture2D(GL30.GL_FRAMEBUFFER,GL30.GL_COLOR_ATTACHMENT0,GL11.GL_TEXTURE_2D,d,0);
  int v=GL11.glGenTextures();GL11.glBindTexture(GL11.GL_TEXTURE_2D,v);GL11.glTexImage2D(GL11.GL_TEXTURE_2D,0,GL30.GL_RG32F,W,W,0,GL30.GL_RG,GL11.GL_FLOAT,0L);
  GL30.glFramebufferTexture2D(GL30.GL_FRAMEBUFFER,GL30.GL_COLOR_ATTACHMENT1,GL11.GL_TEXTURE_2D,v,0);
  GL20.glDrawBuffers(new int[]{GL30.GL_COLOR_ATTACHMENT0,GL30.GL_COLOR_ATTACHMENT1});require(GL30.glCheckFramebufferStatus(GL30.GL_FRAMEBUFFER)==GL30.GL_FRAMEBUFFER_COMPLETE,"vendor input target");
  int oldDepth=integer(targets,"depth"),oldVelocity=integer(targets,"velocity");
  try {
   Main.compatible=false;
   try{GameAccess.call("viewpoint.render.VendorInputs","draw",vendor,new Class<?>[]{FrameContext.class,int.class},context,framebuffer);}
   finally{Main.compatible=true;}
   float[] baseline=new float[W*W*2];GL11.glBindTexture(GL11.GL_TEXTURE_2D,v);GL11.glGetTexImage(GL11.GL_TEXTURE_2D,0,GL30.GL_RG,GL11.GL_FLOAT,baseline);
   GameAccess.call("viewpoint.render.VendorInputs","draw",vendor,new Class<?>[]{FrameContext.class,int.class},context,framebuffer);
   float[] corrected=new float[W*W*2];GL11.glBindTexture(GL11.GL_TEXTURE_2D,v);GL11.glGetTexImage(GL11.GL_TEXTURE_2D,0,GL30.GL_RG,GL11.GL_FLOAT,corrected);
   require(integer(targets,"depth")==oldDepth && integer(targets,"velocity")==oldVelocity,"woven vendor leaked temporal handles");
   Object scope=VisibilityTemporal.begin(vendor,context);float[] motion=texture(integer(targets,"velocity"),4);VisibilityTemporal.end(scope);
   int hits=0;
   for(int i=0;i<W*W;i++)if(motion[i*4+3]>.5) {
    hits++;require(Math.abs(baseline[i*2])<.00001 && Math.abs(baseline[i*2+1])<.00001,"vendor negative control has foreground motion");
    require(Math.abs(corrected[i*2]+motion[i*4])<.00001 && Math.abs(corrected[i*2+1]+motion[i*4+1])<.00001,"vendor did not export faded actor motion");
   }
   require(hits>100,"vendor motion input test had no actor");
   System.out.println("VENDOR131 PASS actual woven export for vendor upscaling/frame generation; baseline no actor motion, corrected pixels="+hits);
  }finally{GL30.glDeleteFramebuffers(framebuffer);GL11.glDeleteTextures(d);GL11.glDeleteTextures(v);Main.compatible=true;}
 }
 static int integer(Object targets,String field){return ((Number)GameAccess.field("viewpoint.render.Targets",field,targets)).intValue();}
 static float[] texture(int texture,int channels) {
  GL11.glBindTexture(GL11.GL_TEXTURE_2D,texture);float[] data=new float[W*W*channels];
  GL11.glGetTexImage(GL11.GL_TEXTURE_2D,0,channels==1?GL11.GL_DEPTH_COMPONENT:GL11.GL_RGBA,GL11.GL_FLOAT,data);return data;
 }
}
