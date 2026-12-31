package vpiso;

import java.lang.invoke.MethodHandle;
import java.lang.invoke.MethodHandles;
import java.lang.invoke.MethodType;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import viewpoint.packs.PackBind;
import zombie.iso.IsoObject;
import zombie.iso.IsoDirections;
import zombie.iso.SpriteDetails.IsoFlagType;
import zombie.iso.sprite.IsoSprite;
import zombie.iso.sprite.shapers.WallShaperN;
import zombie.iso.sprite.shapers.WallShaperSliceN;
import zombie.iso.sprite.shapers.WallShaperSliceW;
import zombie.iso.sprite.shapers.WallShaperW;

/** Immutable native draw provenance. No live object is retained by the render queue. */
public final class NativeSource {
    private static final ThreadLocal<float[]> POINT = ThreadLocal.withInitial(() -> new float[3]);
    private static final class Bindings {
        static final MethodHandle SPRITE_FRAME = method(IsoSprite.class, "getCurrentSpriteFrame",
                MethodType.methodType(float.class, IsoSprite.class, Object.class),
                zombie.iso.sprite.IsoSpriteInstance.class);
        static final MethodHandle PACK_BIND = optionalStatic("viewpoint.packs.ModelPacks", "bind",
                MethodType.methodType(PackBind.class, IsoObject.class, IsoSprite.class),
                IsoObject.class, IsoSprite.class);
        static final MethodHandle TREE_TEX = getter("zombie.iso.fboRenderChunk.FBORenderTrees$Tree", "texture", Object.class);
        static final MethodHandle TREE_TEX2 = getter("zombie.iso.fboRenderChunk.FBORenderTrees$Tree", "texture2", Object.class);
        static final MethodHandle TREE_X = getter("zombie.iso.fboRenderChunk.FBORenderTrees$Tree", "x", float.class);
        static final MethodHandle TREE_Y = getter("zombie.iso.fboRenderChunk.FBORenderTrees$Tree", "y", float.class);
        static final MethodHandle TREE_Z = getter("zombie.iso.fboRenderChunk.FBORenderTrees$Tree", "z", float.class);
        static final MethodHandle OP_OBJECT = getter("viewpoint.world.Recipe$Op", "object", int.class);
        static final MethodHandle COOK_FLOATS = getter("viewpoint.world.Cook$Cooker", "plantFloats", int.class);
        static final MethodHandle COOK_PLANTS = getter("viewpoint.world.Cook$Cooker", "plants", float[].class);

        private static MethodHandle method(Class<?> owner, String name, MethodType type, Class<?>... params) {
            try {
                Method m = owner.getDeclaredMethod(name, params);
                m.setAccessible(true);
                return MethodHandles.lookup().unreflect(m).asType(type);
            } catch (ReflectiveOperationException e) { throw new ExceptionInInitializerError(e); }
        }
        private static MethodHandle optionalStatic(String owner, String name, MethodType type, Class<?>... params) {
            try {
                Method m = GameAccess.type(owner).getDeclaredMethod(name, params);
                m.setAccessible(true);
                return MethodHandles.lookup().unreflect(m).asType(type);
            } catch (ReflectiveOperationException e) { return null; }
        }
        private static MethodHandle getter(String owner, String name, Class<?> ret) {
            try {
                Field f = GameAccess.type(owner).getDeclaredField(name);
                f.setAccessible(true);
                return MethodHandles.lookup().unreflectGetter(f).asType(MethodType.methodType(ret, Object.class));
            } catch (ReflectiveOperationException e) { return null; }
        }
    }
    public final float x,y,level;
    public final int kind;
    public final float[] bounds;
    public final float[] owner;
    public final String key;

    public NativeSource(float x,float y,float level,int kind,float[] bounds) {
        this(x,y,level,kind,bounds,-1);
    }
    public NativeSource(float x,float y,float level,int kind,float[] bounds,int objectIndex) {
        this(x,y,level,kind,bounds,ownerKey((int)Math.floor(x),(int)Math.floor(y),(int)level,objectIndex),true);
    }
    private NativeSource(float x,float y,float level,int kind,float[] bounds,float[] owner,boolean copyBounds) {
        this.x=x;this.y=y;this.level=level;this.kind=kind;this.bounds=copyBounds?bounds.clone():bounds;
        this.owner=owner;
        var text=new StringBuilder(144).append("object:").append(Float.floatToIntBits(x)).append(':')
                .append(Float.floatToIntBits(y)).append(':').append(Float.floatToIntBits(level)).append(':').append(kind);
        appendValues(text,owner);
        appendValues(text,this.bounds);
        key=text.toString();
    }
    private static void appendValues(StringBuilder text,float[] values) {
        text.append(":[");
        if(values.length>0)text.append(values[0]);
        for(int i=1;i<values.length;i++)text.append(", ").append(values[i]);
        text.append(']');
    }
    /** Returns 1 (W) or 2 (N) when a native sprite belongs flat on a wall plane (slices, graffiti, grime, overlays). */
    public static int wallPlaneAxis(IsoSprite sprite, IsoObject object, IsoDirections direction, Object shaper) {
        if (sprite == null) return 0;
        if (shaper instanceof WallShaperW || shaper instanceof WallShaperSliceW) return 1;
        if (shaper instanceof WallShaperN || shaper instanceof WallShaperSliceN) return 2;
        if (object == null || sprite.solidfloor) return 0;
        String name = sprite.name;
        if (name != null && (name.startsWith("f_bushes_") || name.startsWith("vegetation_ornamental_"))) return 0;
        var props = sprite.getProperties();
        if (props != null && (props.has(IsoFlagType.FloorOverlay) || props.has(IsoFlagType.attachedFloor))) return 0;
        if (object instanceof zombie.iso.objects.IsoDoor
                || object instanceof zombie.iso.objects.IsoWindow
                || object instanceof zombie.iso.objects.IsoCurtain) return 0;
        IsoSprite parent = object.getSprite();
        boolean child = parent != null && parent != sprite;
        boolean overlay = props != null && props.has(IsoFlagType.WallOverlay);
        boolean parentWall = child && isWallSprite(parent);
        if (!overlay && !parentWall) return 0;
        // Packed 3D wall props (e.g. electrical boxes/meters) keep their real 3D model receiver.
        if (bindPacked(child ? null : object, sprite) != null) return 0;
        int axis = spriteWallAxis(props);
        if (axis != 0) return axis;
        if (parentWall) {
            axis = spriteWallAxis(parent.getProperties());
            if (axis != 0) return axis;
        }
        if (direction == IsoDirections.W) return 1;
        if (direction == IsoDirections.N) return 2;
        if (overlay) {
            var square = object.getRenderSquare();
            if (square != null) {
                var objs = square.getObjects();
                if (objs != null) {
                    boolean hasW = false, hasN = false;
                    for (int i = 0, n = objs.size(); i < n; i++) {
                        IsoObject other = objs.get(i);
                        if (other == null) continue;
                        IsoSprite os = other.getSprite();
                        if (os == null) continue;
                        var op = os.getProperties();
                        if (op == null) continue;
                        if (op.has(IsoFlagType.WallW) || op.has(IsoFlagType.WindowW) || op.has(IsoFlagType.DoorWallW)) hasW = true;
                        if (op.has(IsoFlagType.WallN) || op.has(IsoFlagType.WindowN) || op.has(IsoFlagType.DoorWallN)) hasN = true;
                        if (op.has(IsoFlagType.WallNW)) { hasW = true; hasN = true; }
                    }
                    if (hasW && !hasN) return 1;
                    if (hasN && !hasW) return 2;
                }
            }
        }
        return 0;
    }

    private static boolean isWallSprite(IsoSprite sprite) {
        if (sprite == null) return false;
        var p = sprite.getProperties();
        if (p == null) return false;
        return p.has(IsoFlagType.WallW) || p.has(IsoFlagType.WallN) || p.has(IsoFlagType.WallNW)
                || p.has(IsoFlagType.WindowW) || p.has(IsoFlagType.WindowN)
                || p.has(IsoFlagType.DoorWallW) || p.has(IsoFlagType.DoorWallN);
    }

    private static int spriteWallAxis(zombie.core.properties.PropertyContainer p) {
        if (p == null) return 0;
        boolean w = p.has(IsoFlagType.attachedW) || p.has(IsoFlagType.WallW)
                || p.has(IsoFlagType.WindowW) || p.has(IsoFlagType.DoorWallW);
        boolean n = p.has(IsoFlagType.attachedN) || p.has(IsoFlagType.WallN)
                || p.has(IsoFlagType.WindowN) || p.has(IsoFlagType.DoorWallN);
        if (w && !n) return 1;
        if (n && !w) return 2;
        return 0;
    }

    public static NativeSource sprite(IsoSprite sprite,Object instance,IsoObject object,float x,float y,float level,IsoDirections direction) {
        if(object==null || sprite==null)return null;
        int frame;
        try { frame=(int)(float)Bindings.SPRITE_FRAME.invokeExact(sprite,instance); }
        catch(Throwable e) { throw new IllegalStateException(e); }
        var texture=sprite.getTextureForFrame(frame,direction,object.isUseSnowSprite());
        if(texture==null)return null;
        String name=sprite.name;
        boolean foliage=name!=null && (name.startsWith("f_bushes_") || name.startsWith("vegetation_ornamental_"));
        // Native picnic-table sections have ItemHeight and CustomName=Table,
        // but deliberately lack IsTable. Include that native furniture role.
        boolean table=!foliage && (object.isTableSurface() || "Table".equals(object.getProperty("CustomName")));
        IsoObject bindOwner=object.getSprite()!=null && object.getSprite()!=sprite?null:object;
        float[] bounds=packed(bindOwner,sprite);
        if(bounds==null) {
            if(!foliage && !table && !(object instanceof zombie.iso.objects.IsoDoor)
                    && !(object instanceof zombie.iso.objects.IsoWindow)) {
                bounds=attachedWallArt(texture,sprite.getProperties());
            }
            if(bounds==null)bounds=art(texture);
        }
        if(bounds==null)return null;
        float rise=object.getRenderYOffset()/96f*2.4494896f;
        bounds[1]+=rise;bounds[4]+=rise;
        var square=object.getSquare();
        int index=square==null?-1:square.getObjects().indexOf(object);
        float[] owner=square==null?new float[2]:ownerKey(square.x,square.y,square.z,index);
        return new NativeSource(x+.5f,y+.5f,level,foliage?4:table?5:3,bounds,owner,false);
    }
    /** Batch coordinates are native square+1, not the VP square centre. */
    public static NativeSource tree(Object tree) {
        Object texture,second;
        float tx,ty,tz;
        if(Bindings.TREE_TEX!=null) {
            try {
                texture=(Object)Bindings.TREE_TEX.invokeExact(tree);
                second=(Object)Bindings.TREE_TEX2.invokeExact(tree);
                tx=(float)Bindings.TREE_X.invokeExact(tree);
                ty=(float)Bindings.TREE_Y.invokeExact(tree);
                tz=(float)Bindings.TREE_Z.invokeExact(tree);
            } catch(Throwable e) { throw new IllegalStateException(e); }
        } else {
            String type="zombie.iso.fboRenderChunk.FBORenderTrees$Tree";
            texture=GameAccess.field(type,"texture",tree);second=GameAccess.field(type,"texture2",tree);
            tx=number(type,"x",tree);ty=number(type,"y",tree);tz=number(type,"z",tree);
        }
        float[] bounds=texture==null?null:art(texture),extra=second==null?null:art(second);
        if(bounds==null)bounds=extra;
        else if(extra!=null)for(int axis=0;axis<3;axis++) {bounds[axis]=Math.min(bounds[axis],extra[axis]);bounds[axis+3]=Math.max(bounds[axis+3],extra[axis+3]);}
        if(bounds==null)return null;
        float cx=tx-.5f,cy=ty-.5f;
        return new NativeSource(cx,cy,tz,4,bounds,ownerKey((int)Math.floor(cx),(int)Math.floor(cy),(int)tz,-1),false);
    }
    private static float[] art(Object texture) {
        // Public, pure geometry conversion; do not enter PlantGather's worker cache.
        float[] card=viewpoint.world.TileMeshes.plantCard((zombie.core.textures.Texture)texture);
        float r=Math.max(Math.abs(card[0]),Math.abs(card[1]));
        if(!Float.isFinite(r) || r<.001f || !Float.isFinite(card[2]) || !Float.isFinite(card[3]) || card[3]-card[2]<.001f)return null;
        return new float[]{-r,card[2],-r,r,card[3],r};
    }
    private static float[] attachedWallArt(Object texture, zombie.core.properties.PropertyContainer props) {
        if (props == null) return null;
        boolean w = props.has(IsoFlagType.attachedW), n = props.has(IsoFlagType.attachedN);
        if (w == n) return null;
        float[] card = viewpoint.world.TileMeshes.plantCard((zombie.core.textures.Texture) texture);
        float r = Math.min(0.5f, Math.max(Math.abs(card[0]), Math.abs(card[1])));
        if (!Float.isFinite(r) || r < .001f || !Float.isFinite(card[2]) || !Float.isFinite(card[3]) || card[3] - card[2] < .001f) return null;
        // Source root is (-x-0.5, base, -y-0.5); wall plane W/N lies at +0.5 on X/Z.
        return w ? new float[]{0.36f, card[2], -r, 0.50f, card[3], r}
                 : new float[]{-r, card[2], 0.36f, r, card[3], 0.50f};
    }
    private static PackBind bindPacked(IsoObject object, IsoSprite sprite) {
        if (Bindings.PACK_BIND != null) {
            try { return (PackBind) Bindings.PACK_BIND.invokeExact(object, sprite); }
            catch (Throwable e) { throw new IllegalStateException(e); }
        }
        return (PackBind) GameAccess.call("viewpoint.packs.ModelPacks", "bind", null,
                new Class<?>[]{IsoObject.class, IsoSprite.class}, object, sprite);
    }
    private static float[] packed(IsoObject object,IsoSprite sprite) {
        PackBind bind=bindPacked(object,sprite);
        if(bind==null)return null;
        float[] source=bind.model.bounds();
        if(source==null || source.length!=6)return null;
        float[] bounds={Float.POSITIVE_INFINITY,Float.POSITIVE_INFINITY,Float.POSITIVE_INFINITY,
                Float.NEGATIVE_INFINITY,Float.NEGATIVE_INFINITY,Float.NEGATIVE_INFINITY};
        boolean turns=PackBind.turns(sprite);
        float[] point=POINT.get();
        for(int corner=0;corner<8;corner++) {
            bind.place(
                    source[(corner&1)==0?0:3],source[(corner&2)==0?1:4],source[(corner&4)==0?2:5],turns,point);
            // Recipe.model stores native dx/dy, then Cook negates the two map axes.
            point[0]-=bind.x;
            point[1]+=bind.z;
            point[2]-=bind.y;
            for(int axis=0;axis<3;axis++) {bounds[axis]=Math.min(bounds[axis],point[axis]);bounds[axis+3]=Math.max(bounds[axis+3],point[axis]);}
        }
        for(int axis=0;axis<3;axis++)if(!Float.isFinite(bounds[axis]) || !Float.isFinite(bounds[axis+3]) || bounds[axis+3]-bounds[axis]<.001f)return null;
        return bounds;
    }
    private static float number(String type,String field,Object object) {return ((Number)GameAccess.field(type,field,object)).floatValue();}
    /** Two exact24-bit values, not a hash. Unsupported ranges use the own-source shell. */
    public static float[] ownerKey(int x,int y,int level,int index) {
        if(x<0 || x>65535 || y<0 || y>65535 || level< -32 || level>=32 || index<0 || index>=1024)return new float[2];
        return new float[]{x|((y&255)<<16),((y>>>8)|((level+32)<<8)|(index<<14))+1};
    }
    public NativeSource withOwner(float[] key) {return new NativeSource(x,y,level,kind,bounds,key.clone(),true);}
    public static void plant(Object cooker,Object op,int start) {
        int object,end;float[] data;
        if(Bindings.OP_OBJECT!=null && Bindings.COOK_FLOATS!=null && Bindings.COOK_PLANTS!=null) {
            try {
                object=(int)Bindings.OP_OBJECT.invokeExact(op);
                end=(int)Bindings.COOK_FLOATS.invokeExact(cooker);
                data=(float[])Bindings.COOK_PLANTS.invokeExact(cooker);
            } catch(Throwable e) { throw new IllegalStateException(e); }
        } else {
            object=((Number)GameAccess.field("viewpoint.world.Recipe$Op","object",op)).intValue();
            end=((Number)GameAccess.field("viewpoint.world.Cook$Cooker","plantFloats",cooker)).intValue();
            data=(float[])GameAccess.field("viewpoint.world.Cook$Cooker","plants",cooker);
        }
        for(int at=start;at<end;at+=14)data[at+13]=object>=0 && object<0x400000?object+1:0;
    }
}
