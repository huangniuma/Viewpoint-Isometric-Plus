import java.util.*;
import org.joml.Matrix4f;
import org.lwjgl.glfw.GLFW;
import org.lwjgl.opengl.*;
import viewpoint.core.Frame;
import viewpoint.platform.*;
import viewpoint.render.*;
import vpiso.*;

/** Actual solar-map A/B with source bounds removed/restored; generated primitives are test-only. */
public final class Shadow132Probe {
 static int checks,cases;static long submitted,saved;
 static Map<ChunkMeshData,Object> bounds;
 record Image(float[] depth,long primitives) {}
 static void require(boolean value,String why){checks++;if(!value)throw new AssertionError(why);}
 @SuppressWarnings("unchecked") public static void main(String[] args)throws Exception {
  require(GLFW.glfwInit(),"GLFW");GLFW.glfwWindowHint(GLFW.GLFW_VISIBLE,0);
  GLFW.glfwWindowHint(GLFW.GLFW_CONTEXT_VERSION_MAJOR,4);GLFW.glfwWindowHint(GLFW.GLFW_CONTEXT_VERSION_MINOR,5);
  long window=GLFW.glfwCreateWindow(128,128,"132 physical shadow culling",0,0);require(window!=0,"hidden context");
  try {
   GLFW.glfwMakeContextCurrent(window);GL.createCapabilities();Main.compatible=true;
   GameAccess.call("viewpoint.platform.ShaderPacks","discover",null,new Class<?>[]{java.io.File.class},(Object)null);
   String pack=args[0];TestShaderPacks.select(pack,pack.equals("somber")?"quality":"high",Map.of("upscaling","off","reflections","off"));
   WorldRenderer.prepare(Long.MAX_VALUE);
   bounds=(Map<ChunkMeshData,Object>)GameAccess.field("vpiso.NativeReceiverCull","BOUNDS",null);
   Frame frame=NativeSurfaceReceiverProbe.frame();frame.scene.originX=frame.scene.originY=frame.scene.originZ=0;
   ArrayList<ChunkMeshData> meshes=new ArrayList<>();
   meshes.add(mesh(frame,NativeSurfaceReceiverProbe.horizontal(0,4)));
   meshes.add(mesh(frame,NativeSurfaceReceiverProbe.vertical(2,4)));
   float[][] roof=NativeSurfaceReceiverProbe.horizontal(8,1);for(float[] p:roof)p[0]-=6;meshes.add(mesh(frame,roof));
   for(int i=0;i<24;i++) {
    float[][] geometry=NativeSurfaceReceiverProbe.vertical(1,5);
    for(float[] p:geometry){p[0]+=(i%2==0?1:-1)*(100+i*4);p[2]+=(i%3-1)*80;}
    meshes.add(mesh(frame,geometry));
   }
   NativeSurfaceReceiverProbe.addModel(frame.scene,NativeSurfaceReceiverProbe.horizontal(.7f,.3f),true,false);
   NativeSurfaceReceiverProbe.addModel(frame.scene,NativeSurfaceReceiverProbe.horizontal(.4f,.2f),false,true);
   Map<ChunkMeshData,Object> known=new WeakHashMap<>(bounds);
   for(boolean models:new boolean[]{false,true})for(float[] sun:new float[][]{{-.6f,.8f,0},{.4f,.8f,.4f},{-.98f,.12f,.03f}})
   for(int resolution:new int[]{256,512}) {
    frame.scene.sunX=sun[0];frame.scene.sunY=sun[1];frame.scene.sunZ=sun[2];
    Image before=draw(frame,known,false,models,resolution),after=draw(frame,known,true,models,resolution);
    require(Arrays.equals(before.depth,after.depth),"Physical map changed pack="+pack+" models="+models+" res="+resolution+" sun="+Arrays.toString(sun));
    require(after.primitives<=before.primitives,"Caster work grew");
    submitted+=before.primitives;saved+=before.primitives-after.primitives;cases++;
   }
   require(saved>0,"No caster submissions were saved");
   // Camera cutaways cannot become caster culling: changing them leaves the physical map equal.
   frame.scene.meshModelSquares[0]=0;
   Image cut=draw(frame,known,true,true,256);frame.scene.meshModelSquares[0]=-1L;
   require(Arrays.equals(cut.depth,draw(frame,known,true,true,256).depth),"Camera cutaway changed physical shadow");
   guards(frame,known);
   require(!NativeReceiverCull.skip(frame.scene,0),"Caster scope leaked after map draw");
   require(((Number)GameAccess.field("vpiso.ShadowCasterCull","depth",null)).intValue()==0,"Nested scope depth leaked");
   for(ChunkMeshData m:meshes)NativeSurfaceReceiverProbe.retire(m);
   require(GL11.glGetError()==0,"OpenGL error");
   System.out.println("SHADOW132 GPU PASS pack="+pack+" cases="+cases+" checks="+checks+" originalPrimitives="+submitted+" removedPrimitives="+saved+"; bit-identical physical depth, sun angles/resolutions/native+3D, offscreen roof/actor/vehicle retained, camera-only cuts ignored; no live FPS claim");
  }finally{NativeReceiverCull.restore(null);IsometricBridge.rendering(null);GLFW.glfwDestroyWindow(window);GLFW.glfwTerminate();}
 }
 static void guards(Frame frame,Map<ChunkMeshData,Object> known) {
  bounds.clear();bounds.putAll(known);IsometricBridge.rendering(frame);
  Object shadows=GameAccess.field("viewpoint.render.WorldRenderer","shadows",null);
  GlProgram program=(GlProgram)GameAccess.field("viewpoint.render.ShadowPass","program",shadows);
  byte mask=SceneData.CASTS_SHADOW;
  require(ShadowCasterCull.begin(frame.scene,program,(byte)0)==null,"Colour draw gained shadow cull");
  require(ShadowCasterCull.begin(new Frame().scene,program,mask)==null,"Foreign scene gained shadow cull");
  require(ShadowCasterCull.begin(frame.scene,null,mask)==null,"Unknown shader gained cull");
  Main.compatible=false;
  try{require(ShadowCasterCull.begin(frame.scene,program,mask)==null,"Unsupported VP gained cull");}finally{Main.compatible=true;}
  float[] heights=new float[4];frame.scene.relief(new FarRelief.Lift(FarRelief.Field.of(2,2,heights,heights),1,0,0,0));
  try{require(ShadowCasterCull.begin(frame.scene,program,mask)==null,"Relief deformation was culled by ordinary bound");}finally{frame.scene.relief(null);}
  Object values=GameAccess.field("viewpoint.platform.GlProgram","values",program);
  float[][] uniforms=(float[][])GameAccess.field("viewpoint.platform.Uniforms","floats",values);
  int location=program.location("uViewProjection");float[] original=uniforms[location];
  for(float bad:new float[]{Float.NaN,Float.POSITIVE_INFINITY,.5f}) {
   float[] projection=original.clone();projection[3]=bad;uniforms[location]=projection;
   Object scope=ShadowCasterCull.begin(frame.scene,program,mask);
   try{for(int i=0;i<frame.scene.meshCount;i++)require(!NativeReceiverCull.skip(frame.scene,i),"Non-affine/nonfinite solar matrix rejected geometry");}
   finally{ShadowCasterCull.end(scope);uniforms[location]=original;}
  }
  NativeReceiverCull sentinel=new NativeReceiverCull();NativeReceiverCull prior=sentinel.enter(frame.scene,new Matrix4f(),256,256);
  boolean previous=NativeReceiverCull.skip(frame.scene,3);
  Object outer=ShadowCasterCull.begin(frame.scene,program,mask),inner=ShadowCasterCull.begin(frame.scene,program,mask);
  try{require(outer!=null && inner!=null,"Actual nested shadow scope missing");}
  finally{ShadowCasterCull.end(inner);ShadowCasterCull.end(outer);}
  require(NativeReceiverCull.skip(frame.scene,3)==previous,"Nested caster cull lost receiver scope");
  Object scope=ShadowCasterCull.begin(frame.scene,program,mask);
  try{throw new IllegalStateException("test-only exceptional exit");}
  catch(IllegalStateException expected){require(expected.getMessage().startsWith("test-only"),"Wrong exception");}
  finally{ShadowCasterCull.end(scope);}
  require(NativeReceiverCull.skip(frame.scene,3)==previous,"Exceptional exit lost receiver scope");
  NativeReceiverCull.restore(prior);
  bounds.clear();scope=ShadowCasterCull.begin(frame.scene,program,mask);
  try{for(int i=0;i<frame.scene.meshCount;i++)require(!NativeReceiverCull.skip(frame.scene,i),"Unknown bounds removed caster");}
  finally{ShadowCasterCull.end(scope);bounds.putAll(known);}
 }
 static ChunkMeshData mesh(Frame frame,float[][] geometry)throws Exception {
  ChunkMeshData mesh=(ChunkMeshData)NativeSurfaceReceiverProbe.mesh(frame.scene,frame.scene.meshCount,geometry);
  NativeReceiverCull.cooked(mesh);return mesh;
 }
 static Image draw(Frame frame,Map<ChunkMeshData,Object> known,boolean filter,boolean models,int resolution) {
  bounds.clear();if(filter)bounds.putAll(known);
  if(models)IsometricBridge.modelWorldRendering(frame,IsometricEffects.DEFAULT,true);else IsometricBridge.rendering(frame);
  Object shadows=GameAccess.field("viewpoint.render.WorldRenderer","shadows",null);
  GameAccess.call("viewpoint.render.CascadeLayers","release",GameAccess.field("viewpoint.render.ShadowPass","layers",shadows),new Class<?>[0]);
  Arrays.fill((boolean[])GameAccess.field("viewpoint.render.ShadowPass","valid",shadows),false);
  int query=GL15.glGenQueries();GL15.glBeginQuery(GL30.GL_PRIMITIVES_GENERATED,query);
  boolean drawn;
  try{frame.number++;drawn=NativeShadowMaps.draw(frame.scene,resolution,2);}
  finally{GL15.glEndQuery(GL30.GL_PRIMITIVES_GENERATED);}
  require(drawn,"Maps not produced");long primitives=GL33.glGetQueryObjectui64(query,GL15.GL_QUERY_RESULT);GL15.glDeleteQueries(query);
  GL11.glBindTexture(GL30.GL_TEXTURE_2D_ARRAY,NativeShadowMaps.texture());
  int size=NativeShadowMaps.size(),layers=GL11.glGetTexLevelParameteri(GL30.GL_TEXTURE_2D_ARRAY,0,GL12.GL_TEXTURE_DEPTH);
  float[] data=new float[size*size*layers];GL11.glGetTexImage(GL30.GL_TEXTURE_2D_ARRAY,0,GL11.GL_DEPTH_COMPONENT,GL11.GL_FLOAT,data);
  return new Image(data,primitives);
 }
}
