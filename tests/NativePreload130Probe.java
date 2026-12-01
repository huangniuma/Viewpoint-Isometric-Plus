import java.lang.reflect.*;
import java.nio.file.*;
import java.util.*;
import viewpoint.platform.LiveSettings;
import viewpoint.platform.ShaderPacks;
import vpiso.*;
import zombie.characters.IsoPlayer;
import zombie.iso.IsoCamera;

/** Actual woven VP budget/cone; independent process, no game/settings writes. */
public final class NativePreload130Probe {
    static int checks;
    static void require(boolean ok,String why) { checks++; if(!ok)throw new AssertionError(why); }
    static Field field(Class<?> type,String name)throws Exception {
        for(Class<?> t=type;t!=null;t=t.getSuperclass())try {Field f=t.getDeclaredField(name);f.setAccessible(true);return f;}catch(NoSuchFieldException ignored){}
        throw new NoSuchFieldException(name);
    }
    static void set(Class<?> c,String n,Object v)throws Exception {field(c,n).set(null,v);}
    static Object allocate(Class<?> c)throws Exception {Class<?> u=Class.forName("sun.misc.Unsafe");Field f=u.getDeclaredField("theUnsafe");f.setAccessible(true);return u.getMethod("allocateInstance",Class.class).invoke(f.get(null),c);}
    static Class<?> isolated(String name,Path root)throws Exception {
        return new ClassLoader(NativePreload130Probe.class.getClassLoader()) {
            protected synchronized Class<?> loadClass(String n,boolean resolve)throws ClassNotFoundException {
                if(!n.equals(name)&&!n.startsWith(name+"$"))return super.loadClass(n,resolve);
                Class<?> c=findLoadedClass(n);
                if(c==null)try {Path path=root.resolve(n.replace('.','/')+".class");byte[] b;
                    if(Files.exists(path))b=Files.readAllBytes(path);else try(var in=getParent().getResourceAsStream(n.replace('.','/')+".class")){b=in.readAllBytes();}
                    c=defineClass(n,b,0,b.length);}catch(Exception e){throw new ClassNotFoundException(n,e);}
                if(resolve)resolveClass(c);return c;
            }
        }.loadClass(name);
    }
    static long budget(Method m,int n,boolean behind)throws Exception {return (Long)m.invoke(null,n,behind);}
    static void number(Class<?> c,String n,float v)throws Exception {field(LiveSettings.Number.class,"value").setFloat(field(c,n).get(null),v);}
    static IsometricEffects effects(String key,Object v)throws Exception {
        var fields=IsometricEffects.class.getRecordComponents();Object[] args=new Object[fields.length];Class<?>[] types=new Class<?>[fields.length];
        for(int i=0;i<fields.length;i++){types[i]=fields[i].getType();args[i]=fields[i].getName().equals(key)?v:fields[i].getAccessor().invoke(IsometricEffects.DEFAULT);}
        return IsometricEffects.class.getDeclaredConstructor(types).newInstance(args);
    }
    public static void main(String[] args)throws Exception {
        GameAccess.call("viewpoint.platform.ShaderPacks","discover",null,new Class<?>[]{java.io.File.class},(Object)null);
        ShaderPacks.useBuiltIn("default","high",Map.of("upscaling","off","reflections","off"));
        IsometricControls.tick();
        Object player=allocate(IsoPlayer.class);Arrays.fill(IsoPlayer.players,null);IsoPlayer.players[0]=(IsoPlayer)player;
        set(IsoPlayer.class,"instance",player);set(IsoCamera.class,"isoCameraGameCharacter",player);
        set(Main.class,"compatible",true);set(Class.forName("viewpoint.platform.BuildPin"),"supported",true);
        set(IsometricBridge.class,"enabled",true);set(IsometricBridge.class,"failed",false);set(IsometricBridge.class,"modelsEnabled",false);
        set(viewpoint.core.View.class,"enabled",false);set(zombie.core.PerformanceSettings.class,"fboRenderChunk",true);
        set(zombie.network.GameServer.class,"server",false);set(IsometricControls.class,"effects",IsometricEffects.DEFAULT);
        require(ShadowPreload.loadingAllowed(),"native fixture gate closed");
        Class<?> builds=isolated("viewpoint.world.ChunkBuilds",Path.of(args[0]));
        Method method=builds.getDeclaredMethod("buildBudget",int.class,boolean.class);method.setAccessible(true);
        Class<?> upkeep=Class.forName("viewpoint.IsoUpkeep");
        LiveSettings.Toggle on=(LiveSettings.Toggle)field(upkeep,"ON").get(null);on.set(true);set(upkeep,"broken",false);
        LiveSettings.Toggle preload=(LiveSettings.Toggle)field(IsometricControls.class,"shadowPreload").get(null);
        ThreadLocal<Boolean> nativeScope=(ThreadLocal<Boolean>)field(IsometricBridge.class,"NATIVE_SHADOW_CAPTURE").get(null);
        number(builds,"BUILD_MIN",3f);number(builds,"BUILD_MAX",9f);number(builds,"BUILD_PER_WAITING",.15f);number(builds,"BUILD_BEHIND",1f);
        long defaultOriginal=budget(method,100,false);require(defaultOriginal==9_000_000L,"ordinary VP budget changed");
        nativeScope.set(true);
        for(float milliseconds:new float[]{.25f,.5f,1f,2f,5f}) {
            number(upkeep,"BUDGET",milliseconds);
            for(int waiting:new int[]{0,1,5,40,100})for(boolean behind:new boolean[]{false,true}) {
                long original=(long)((double)(behind?1f:Math.min(9f,3f+waiting*.15f))*1_000_000d);
                require(budget(method,waiting,behind)==Math.min(original,(long)(milliseconds*1_000_000f)),"native budget/original lower cap lost");
            }
        }
        number(upkeep,"BUDGET",1f);
        require(budget(method,100,false)==1_000_000L,"default native backlog expanded");
        number(builds,"BUILD_BEHIND",0f);require(budget(method,100,true)==0,"zero behind budget increased");number(builds,"BUILD_BEHIND",1f);
        preload.set(false);require(budget(method,100,false)==defaultOriginal,"toggle-off leaked");preload.set(true);
        on.set(false);require(budget(method,100,false)==defaultOriginal,"VP upkeep off leaked");on.set(true);
        set(upkeep,"broken",true);require(budget(method,100,false)==defaultOriginal,"broken upkeep leaked");set(upkeep,"broken",false);
        set(viewpoint.core.View.class,"enabled",true);require(budget(method,100,false)==defaultOriginal,"VP-view leaked");set(viewpoint.core.View.class,"enabled",false);
        set(Main.class,"compatible",false);require(budget(method,100,false)==defaultOriginal,"unsupported VP leaked");set(Main.class,"compatible",true);
        set(IsometricBridge.class,"failed",true);require(budget(method,100,false)==defaultOriginal,"failed renderer leaked");set(IsometricBridge.class,"failed",false);
        set(IsometricBridge.class,"enabled",false);require(budget(method,100,false)==defaultOriginal,"master off leaked");set(IsometricBridge.class,"enabled",true);
        set(zombie.core.PerformanceSettings.class,"fboRenderChunk",false);require(budget(method,100,false)==defaultOriginal,"missing native FBO leaked");set(zombie.core.PerformanceSettings.class,"fboRenderChunk",true);
        IsoPlayer.players[1]=(IsoPlayer)allocate(IsoPlayer.class);require(budget(method,100,false)==defaultOriginal,"split screen leaked");IsoPlayer.players[1]=null;
        set(IsoCamera.class,"isoCameraGameCharacter",null);require(budget(method,100,false)==defaultOriginal,"missing camera leaked");set(IsoCamera.class,"isoCameraGameCharacter",player);
        set(zombie.network.GameServer.class,"server",true);require(budget(method,100,false)==defaultOriginal,"server leaked");set(zombie.network.GameServer.class,"server",false);
        set(IsometricControls.class,"effects",effects("shadows",false));require(budget(method,100,false)==defaultOriginal,"shadows off leaked");set(IsometricControls.class,"effects",IsometricEffects.DEFAULT);
        nativeScope.remove();set(IsometricBridge.class,"modelsEnabled",true);require(budget(method,100,false)==defaultOriginal,"3D mode changed");
        require(IsometricBridge.shadowPreloadRadius()==0,"3D priority changed");set(IsometricBridge.class,"modelsEnabled",false);
        int samples=0,halo=0,oldMissed=0;
        Class<?> walk=isolated("viewpoint.world.ChunkWalk",Path.of(args[0]));Object instance=allocate(walk);
        Method cone=walk.getDeclaredMethod("inView",float.class,float.class,float.class,float.class,float.class,float.class);cone.setAccessible(true);
        field(walk,"cone").setDouble(instance,Math.toRadians(45));
        ThreadLocal<ShadowPreload.Camera> cameras=(ThreadLocal<ShadowPreload.Camera>)field(ShadowPreload.class,"CAMERA").get(null);
        for(float distance:new float[]{16,22,64,96,128}) {
            set(IsometricControls.class,"effects",effects("distance",distance));
            float radius=IsometricBridge.shadowPreloadRadius();require(radius==distance+40f,"native distance/halo mismatch");
            var fit=new IsoCameraMath.Fit(0,0,12f);
            cameras.set(new ShadowPreload.Camera(fit,0,0,1920,1080,0,radius));
            for(int x=-180;x<=180;x+=4)for(int y=-180;y<=180;y+=4)for(int level:new int[]{-2,0,3}) {
                boolean actual=(Boolean)cone.invoke(instance,(float)x,(float)y,level*2.4494896f,1f,0f,0f);
                boolean expected=x*x+y*y<=radius*radius;
                require(actual==expected,"actual woven radial priority mismatch");
                if(x*x+y*y<=(distance+32f)*(distance+32f)) {
                    require(actual,"actual native caster deprioritized");
                    if(!IsoCameraMath.visible(fit,0,0,1920,1080,-x,level*2.4494896f+1.5f,-y,20f,0))oldMissed++;
                }else if(actual)halo++;
                samples++;
            }
        }
        require(halo>0&&oldMissed>0,"fixture did not expose old native priority gap");
        set(IsometricControls.class,"effects",effects("snow",true));require(IsometricBridge.shadowPreloadRadius()==Math.max(96f,IsometricEffects.DEFAULT.distance())+40f,"snow coverage lost");
        set(IsometricControls.class,"effects",effects("grass",true));require(IsometricBridge.shadowPreloadRadius()==Math.max(viewpoint.render.Grass.reach(),IsometricEffects.DEFAULT.distance())+40f,"grass coverage lost");
        cameras.remove();require(ShadowPreload.visible(1000,1000,0,true)&&!ShadowPreload.visible(1000,1000,0,false),"scope restoration failed");
        System.out.println("NATIVEPRELOAD130 PASS checks="+checks+" samples="+samples+" extraHalo="+halo+" formerlyDeprioritizedCasters="+oldMissed+"; actual woven native budget 9ms->1ms at defaults; 3D/off/unsupported gates unchanged; no live FPS claim.");
    }
}
