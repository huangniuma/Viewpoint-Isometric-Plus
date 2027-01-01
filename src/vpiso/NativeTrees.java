package vpiso;

import java.lang.invoke.MethodHandle;
import java.lang.invoke.MethodHandles;
import java.lang.invoke.MethodType;
import java.lang.reflect.Field;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.IdentityHashMap;
import java.util.List;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL20;
import org.lwjgl.opengl.GL30;
import viewpoint.core.Frame;
import viewpoint.render.FrameContext;
import viewpoint.render.WorldRenderer;
import zombie.core.textures.TextureDraw;

/** Original tree drawing and cutaways; VP retains the complete tree shadow geometry. */
public final class NativeTrees extends TextureDraw.GenericDrawer {
    private static final String BATCH="zombie.iso.fboRenderChunk.FBORenderTrees";
    private static final String CELL="zombie.iso.fboRenderChunk.FBORenderCell";
    private static final Class<?>[] ARGS_GENERIC={TextureDraw.GenericDrawer.class};
    private static final Comparator<DepthKey> DEPTH_ORDER = Comparator.comparingDouble((DepthKey k) -> -k.depth);
    private static final class DepthKey { Object record; float depth; }
    private static final class RecordFields {
        static final MethodHandle X, Y, Z, DEPTH_OFFSET, TRANSPARENT, CUTAWAY_ALPHA;
        static {
            try {
                Class<?> t = GameAccess.type(BATCH + "$Tree");
                var lookup = MethodHandles.lookup();
                X = getter(lookup, t, "x", float.class);
                Y = getter(lookup, t, "y", float.class);
                Z = getter(lookup, t, "z", float.class);
                DEPTH_OFFSET = getter(lookup, t, "depthOffset", int.class);
                TRANSPARENT = getter(lookup, t, "transparent", boolean.class);
                CUTAWAY_ALPHA = getter(lookup, t, "cutawayAlpha", float.class);
            } catch (ReflectiveOperationException e) { throw new ExceptionInInitializerError(e); }
        }
        private static MethodHandle getter(MethodHandles.Lookup lookup, Class<?> t, String name, Class<?> ret)
                throws ReflectiveOperationException {
            Field f = t.getDeclaredField(name); f.setAccessible(true);
            return lookup.unreflectGetter(f).asType(MethodType.methodType(ret, Object.class));
        }
    }
    private static final class CaptureHandles {
        static final MethodHandle SHOULD_RENDER, IS_TRANSLUCENT, TARGET_ALPHA, SANITIZE_LIGHT, GET_HIGHLIGHT, SET_HIGHLIGHT;
        static {
            try {
                var lookup = MethodHandles.lookup();
                Class<?> cellCls = GameAccess.type(CELL);
                var mShould = cellCls.getDeclaredMethod("shouldRenderSquare", zombie.iso.IsoGridSquare.class);
                mShould.setAccessible(true);
                SHOULD_RENDER = lookup.unreflect(mShould).asType(MethodType.methodType(boolean.class, Object.class, zombie.iso.IsoGridSquare.class));
                var mTrans = cellCls.getDeclaredMethod("isTranslucentTree", zombie.iso.IsoObject.class);
                mTrans.setAccessible(true);
                IS_TRANSLUCENT = lookup.unreflect(mTrans).asType(MethodType.methodType(boolean.class, Object.class, zombie.iso.IsoObject.class));
                var mAlpha = cellCls.getDeclaredMethod("calculateObjectTargetAlpha_NotDoorOrWall", zombie.iso.IsoObject.class);
                mAlpha.setAccessible(true);
                TARGET_ALPHA = lookup.unreflect(mAlpha).asType(MethodType.methodType(float.class, Object.class, zombie.iso.IsoObject.class));
                var mLight = cellCls.getDeclaredMethod("sanitizeLightInfo", int.class, zombie.iso.IsoGridSquare.class);
                mLight.setAccessible(true);
                SANITIZE_LIGHT = lookup.unreflect(mLight).asType(MethodType.methodType(zombie.core.textures.ColorInfo.class, Object.class, int.class, zombie.iso.IsoGridSquare.class));
                Field fHigh = zombie.iso.IsoObject.class.getDeclaredField("ppfHighlighted");
                fHigh.setAccessible(true);
                GET_HIGHLIGHT = lookup.unreflectGetter(fHigh).asType(MethodType.methodType(byte.class, zombie.iso.IsoObject.class));
                SET_HIGHLIGHT = lookup.unreflectSetter(fHigh).asType(MethodType.methodType(void.class, zombie.iso.IsoObject.class, byte.class));
            } catch (ReflectiveOperationException e) { throw new ExceptionInInitializerError(e); }
        }
    }
    private final IdentityHashMap<Object,Boolean> seen=new IdentityHashMap<>();
    private final List<Object> trees=new ArrayList<>();
    private final NativeTreeSort sort=new NativeTreeSort();
    private DepthKey[] depthKeys=new DepthKey[0];
    private final java.util.Set<Object> highlighted=java.util.Collections.newSetFromMap(new IdentityHashMap<>());
    private final java.util.Set<NearVegetationCompat.Owner> modeled=new java.util.HashSet<>();
    private final java.util.Set<Object> modelRecords=java.util.Collections.newSetFromMap(new IdentityHashMap<>());
    private Frame frame;
    private Object batch;
    private int hidden,records;
    public RotationCamera.Snapshot rotation;
    private viewpoint.render.FarRelief.Lift renderRelief;

    public void reset() { release(); seen.clear(); trees.clear(); modeled.clear(); frame=null; hidden=records=0; }

    public void prepare(Frame value) { frame=value;NearVegetationCompat.owners(value,modeled); }

    public void add(Object square) {
        var objects = ((zombie.iso.IsoGridSquare) square).getObjects();
        for (int i = 0, n = objects.size(); i < n; i++) {
            Object object = objects.get(i);
            if (object instanceof zombie.iso.objects.IsoTree) addTree(object);
        }
    }

    void addTree(Object tree) {
        if (seen.put(tree, Boolean.TRUE) == null) trees.add(tree);
    }

    public void capture(Object renderer,int player) {
        RotationCamera.Snapshot previousRotation = RotationBounds.begin(rotation);
        try { captureNative(renderer, player); }
        finally { RotationBounds.end(previousRotation); }
    }

    private void captureNative(Object renderer,int player) {
        if (trees.isEmpty()) return;
        if (!IsometricBridge.chunkRendererEnabled())
            throw new IllegalStateException("Native trees require the FBO renderer");
        Object oldCurrent=GameAccess.field(BATCH,"current",null);
        boolean oldTranslucent=(Boolean)GameAccess.field(CELL,"renderTranslucentOnly",renderer);
        GameAccess.staticCall(BATCH,"startFrame");
        batch=GameAccess.staticCall(BATCH,"alloc");
        GameAccess.call(BATCH,"init",batch);
        @SuppressWarnings("unchecked")
        List<Object> captured=(List<Object>)GameAccess.field(BATCH,"trees",batch);
        // Native transparent crowns still write depth. Submit far roots first so a
        // faded foreground crown cannot reject a rear crown before it is blended.
        // IsoDepthHelper's fixed-view depth is affine in -(x+y+2*z).
        sort.sort(trees,rotation);
        try {
            GameAccess.set(BATCH,"current",null,batch);
            GameAccess.set(CELL,"renderTranslucentOnly",renderer,true);
            int playerBit = 1 << player;
            for (Object tree:trees) {
                zombie.iso.objects.IsoTree isoTree=(zombie.iso.objects.IsoTree)tree;
                zombie.iso.IsoGridSquare square=isoTree.getSquare();
                if (!(boolean)CaptureHandles.SHOULD_RENDER.invokeExact(renderer,square)) continue;
                boolean translucent=rotation != null ? RotationTrees.obstructs(rotation, tree)
                        : (boolean)CaptureHandles.IS_TRANSLUCENT.invokeExact(renderer,(zombie.iso.IsoObject)isoTree);
                isoTree.renderFlag=translucent;
                if (translucent) hidden++;
                float target=(float)CaptureHandles.TARGET_ALPHA.invokeExact(renderer,(zombie.iso.IsoObject)isoTree);
                isoTree.setTargetAlpha(player,target);
                zombie.core.textures.ColorInfo color=(zombie.core.textures.ColorInfo)CaptureHandles.SANITIZE_LIGHT.invokeExact(renderer,player,square);
                // The public tree entry otherwise returns before producing a base sprite when highlighted.
                byte highlight=(byte)CaptureHandles.GET_HIGHLIGHT.invokeExact((zombie.iso.IsoObject)isoTree);
                boolean isHighlighted=(highlight & playerBit)!=0;
                if (isHighlighted) {
                    color=isoTree.getHighlightColor(player);
                    GameAccess.set("zombie.iso.objects.IsoTree","chopTreeHighlighted",null,tree);
                }
                try {
                    int first=captured.size();
                    if (highlight!=0) CaptureHandles.SET_HIGHLIGHT.invokeExact((zombie.iso.IsoObject)isoTree,(byte)0);
                    isoTree.render(square.x,square.y,square.z,color,true,false,null);
                    if(!modeled.isEmpty() && modeled.contains(NearVegetationCompat.owner(tree,square))) {
                        float crown=1f;
                        for(int i=first;i<captured.size();i++) {
                            Object record=captured.get(i);
                            if((boolean)RecordFields.TRANSPARENT.invokeExact(record))
                                crown=Math.min(crown,(float)RecordFields.CUTAWAY_ALPHA.invokeExact(record));
                            modelRecords.add(record);
                        }
                        NativeObjectState.treeCrown(frame,tree,crown);
                    }
                    if(isHighlighted)for(int i=first;i<captured.size();i++)highlighted.add(captured.get(i));
                } finally { if (highlight!=0) CaptureHandles.SET_HIGHLIGHT.invokeExact((zombie.iso.IsoObject)isoTree,highlight); }
            }
            if(rotation==null && captured.size()>1) {
                // DepthStagger is assigned by the native producer, after root sorting.
                // Same-row neighbours can change its offset without changing alpha.
                // Sort the completed records by the depth the native draw will use.
                int sx=(int)Math.floor(((Number)GameAccess.field(BATCH,"playerX",batch)).floatValue());
                int sy=(int)Math.floor(((Number)GameAccess.field(BATCH,"playerY",batch)).floatValue());
                int count=captured.size();
                if(depthKeys.length<count) {
                    int old=depthKeys.length;
                    depthKeys=Arrays.copyOf(depthKeys,Math.max(count,Math.max(32,old*2)));
                    for(int i=old;i<depthKeys.length;i++)depthKeys[i]=new DepthKey();
                }
                try {
                    for(int i=0;i<count;i++) {
                        Object record=captured.get(i);
                        float x=(float)RecordFields.X.invokeExact(record)-.5f;
                        float y=(float)RecordFields.Y.invokeExact(record)-.5f;
                        float z=(float)RecordFields.Z.invokeExact(record);
                        int offset=(int)RecordFields.DEPTH_OFFSET.invokeExact(record);
                        DepthKey k=depthKeys[i];
                        k.record=record;
                        k.depth=NativeVision.sample(sx,sy,x,y,z)+offset*.0002f;
                    }
                    Arrays.sort(depthKeys,0,count,DEPTH_ORDER);
                    for(int i=0;i<count;i++)captured.set(i,depthKeys[i].record);
                } finally {
                    for(int i=0;i<count;i++)depthKeys[i].record=null;
                }
            }
            records=captured.size();
        } catch (Throwable error) { release(); if (error instanceof RuntimeException re) throw re; if (error instanceof Error err) throw err; throw new IllegalStateException(error); }
        finally {
            GameAccess.set(BATCH,"current",null,oldCurrent);
            GameAccess.set(CELL,"renderTranslucentOnly",renderer,oldTranslucent);
        }
    }

    public void queue(Object sprites) {
        if (batch!=null) GameAccess.call("zombie.core.SpriteRenderer","drawGeneric",sprites,ARGS_GENERIC,this);
    }

    /** Keep the native producer/cutaways, but let the selected VP pack finish the trees. */
    public void renderWorld(Frame frame) {
        if (batch == null || records == modelRecords.size()) return;
        FrameContext context = (FrameContext) GameAccess.field("viewpoint.render.WorldRenderer", "frame", null);
        int output = ((Number) GameAccess.field("viewpoint.render.FrameContext", "outputDrawFbo", context)).intValue();
        int[] viewport = (int[]) GameAccess.field("viewpoint.render.FrameContext", "viewport", context);
        int program = GL11.glGetInteger(GL20.GL_CURRENT_PROGRAM);
        int vao = GL11.glGetInteger(GL30.GL_VERTEX_ARRAY_BINDING);
        int read = GL11.glGetInteger(GL30.GL_READ_FRAMEBUFFER_BINDING);
        // This draw-only camera also covers yaw zero. Capture must keep the original
        // null rotation, otherwise its native obstruction test would be replaced.
        RotationCamera.Snapshot previous = rotation;
        viewpoint.render.FarRelief.Lift previousRelief = renderRelief;
        rotation = new RotationCamera.Snapshot(context.jitteredProjection, context.view,
                frame.camX, frame.camY, frame.camZ, context.width, context.height, 1f, 0f);
        renderRelief = frame.scene != null ? frame.scene.relief : null;
        GL11.glPushAttrib(GL11.GL_ALL_ATTRIB_BITS);
        GL11.glPushClientAttrib(GL11.GL_CLIENT_ALL_ATTRIB_BITS);
        try {
            WorldRenderer.bindTarget();
            GL11.glDisable(GL11.GL_SCISSOR_TEST);
            GL30.glBindFramebuffer(GL30.GL_READ_FRAMEBUFFER, output);
            // Only the player's native transparency stencil is copied. World depth
            // stays in VP coordinates, shared with the tree draw-only camera.
            GL30.glBlitFramebuffer(viewport[0], viewport[1], viewport[0] + viewport[2], viewport[1] + viewport[3],
                    0, 0, context.width, context.height, GL11.GL_STENCIL_BUFFER_BIT, GL11.GL_NEAREST);
            try {NativeTreeLighting.begin(context,highlighted,renderRelief);render();}
            finally {NativeTreeLighting.end();}
        } finally {
            rotation = previous;
            renderRelief = previousRelief;
            GL30.glBindFramebuffer(GL30.GL_READ_FRAMEBUFFER, read);
            GL30.glBindVertexArray(vao);
            GL11.glPopClientAttrib();
            GL11.glPopAttrib();
            GL20.glUseProgram(program);
            GameAccess.staticCall("zombie.core.ShaderHelper", "forgetCurrentlyBound");
            GameAccess.staticCall("zombie.core.opengl.GLStateRenderThread", "startFrame");
        }
    }

    @Override public void render() {
        GL11.glPushAttrib(GL11.GL_ALL_ATTRIB_BITS);
        RotationTrees.Scope previousRotation = RotationTrees.begin(rotation, renderRelief);
        RotationTrees.Order order = null;
        try {
            @SuppressWarnings("unchecked")
            List<Object> records = (List<Object>) GameAccess.field(BATCH,"trees",batch);
            List<Object> all=null;
            if(!modelRecords.isEmpty()) {all=new ArrayList<>(records);records.removeAll(modelRecords);}
            try {
            order = RotationTrees.order(records);
            GL11.glColorMask(true,true,true,true);
            GL11.glDisable(GL11.GL_CULL_FACE);
            GL11.glEnable(GL11.GL_ALPHA_TEST); GL11.glAlphaFunc(GL11.GL_GREATER,0f);
            GL11.glEnable(GL11.GL_BLEND); GL11.glBlendFunc(GL11.GL_SRC_ALPHA,GL11.GL_ONE_MINUS_SRC_ALPHA);
            GameAccess.call(BATCH,"render",batch);
            } finally {
                if(order!=null){RotationTrees.endOrder(order);order=null;}
                if(all!=null){records.clear();records.addAll(all);}
            }
        } catch (Throwable error) { IsometricBridge.fail("native trees",error); }
        finally { if (order != null) RotationTrees.endOrder(order); RotationTrees.end(previousRotation); GL11.glPopAttrib(); GameAccess.staticCall("zombie.core.opengl.GLStateRenderThread","startFrame"); }
    }

    @Override public void postRender() { release(); }

    public void release() {
        if (batch!=null) { GameAccess.call(BATCH,"postRender",batch); batch=null; }
        highlighted.clear();
        modelRecords.clear();
    }

    public String statistics() { return "trees="+trees.size()+", stencil="+hidden+", native records="+records; }
}
