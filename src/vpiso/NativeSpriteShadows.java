package vpiso;

import java.nio.ByteBuffer;
import java.util.Base64;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.WeakHashMap;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;
import org.lwjgl.BufferUtils;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL13;
import org.lwjgl.opengl.GL15;
import org.lwjgl.opengl.GL21;
import org.lwjgl.opengl.GL30;
import org.lwjgl.opengl.GL32;
import java.util.concurrent.ConcurrentLinkedQueue;

/** Suppresses native fixed-shadow draws and removes known ground-shadow pixels from private atlases. */
public final class NativeSpriteShadows {
    private static final String TEXTURE = "zombie.core.textures.Texture";
    private static final String ID = "zombie.core.textures.TextureID";
    private static final String CELL = "zombie.iso.fboRenderChunk.FBORenderCell";
    private static final ThreadLocal<Integer> SCOPE = ThreadLocal.withInitial(() -> 0);
    private static final Map<Object, Copy> COPIES = new ConcurrentHashMap<>();
    private static final Map<Object, Atlas> ATLASES = new ConcurrentHashMap<>();
    private static final Map<Object, Copy> PRIVATE_COPIES = new ConcurrentHashMap<>();
    private static final Map<Object, String> NAMES = Collections.synchronizedMap(new WeakHashMap<>());
    private static final Set<String> SUBMISSIONS = ConcurrentHashMap.newKeySet();
    private static final AtomicInteger READY = new AtomicInteger();
    // Exact partial-alpha black shadow coordinates from the shipped PNGs; top-down, row-major bits.
    private static final byte[] HYDRANT = Base64.getDecoder().decode(
            "AAAAADAAAAAAAADABwAAAAAAgB8AAAAAAAA/AAAfAAAAfAAAPgAAAPABAH4AAAAA+oD/AAAA4O0H/wEAAMD/B/4DAACA///DDwAAAP//AzwAAAD/fwDgAAAAPwAAgAcAgP8DAADu////HwAAwP///z8AAADG//8AAAAAgP9/AAAAAAD/AAAAAAAAPgAAAAAAADwAAAAA");
    private static final byte[] POLE = Base64.getDecoder().decode("AADgHwAAgD8A");
    private static volatile boolean selected;
    private static boolean appliedSelected;
    private static Object appliedCell;
    private static int applied;

    private static final class Copy {
        Object source;
        volatile Object texture;
    }
    private static final ConcurrentLinkedQueue<Atlas> PENDING = new ConcurrentLinkedQueue<>();
    private static final class Atlas implements Runnable {
        // Only the render thread owns GL resources. The game thread forwards pending jobs once per frame.
        static int reserved;
        static final int LIMIT=32*1024*1024;
        Object id;
        List<Object> sprites;
        int buffer, bytes, gpu;
        long fence;
        boolean pending;

        void add(List<Object> batch) {
            if (sprites != null) { sprites.addAll(batch); return; }
            sprites = batch;
            run();
        }
        public void run() {
            if (sprites == null) return;
            Object source = sprites.get(0);
            pending=false;
            try {
                Object result = create(source,sprites,this);
                if(pending) { PENDING.offer(this);return; }
                if (result != null) {
                    id = result;
                    for(Object item:sprites) COPIES.get(item).texture=wrapper(item,id);
                    READY.incrementAndGet();
                }
            } catch(Throwable error) {
                System.out.println("[VPISO] native sprite shadow atlas unavailable for "+name(source)+": "+error);
            } finally {
                if(!pending) { release();sprites=null; }
            }
        }
        void release() {
            if(fence!=0)GL32.glDeleteSync(fence);
            if(buffer!=0)GL15.glDeleteBuffers(buffer);
            reserved-=bytes;buffer=bytes=0;fence=0;
        }
        ByteBuffer read(int texture,int size) {
            if(buffer!=0 && (gpu!=texture || bytes!=size)) release();
            if(buffer==0 && size>=1024*1024 && size<=LIMIT-reserved) {
                buffer=GL15.glGenBuffers();gpu=texture;bytes=size;reserved+=bytes;
                GL15.glBindBuffer(GL21.GL_PIXEL_PACK_BUFFER,buffer);
                GL15.glBufferData(GL21.GL_PIXEL_PACK_BUFFER,size,GL15.GL_STREAM_READ);
                if(GL15.glGetBufferParameteri(GL21.GL_PIXEL_PACK_BUFFER,GL15.GL_BUFFER_SIZE)==size) {
                    GL11.glGetTexImage(GL11.GL_TEXTURE_2D,0,GL11.GL_RGBA,GL11.GL_UNSIGNED_BYTE,0L);
                    fence=GL32.glFenceSync(GL32.GL_SYNC_GPU_COMMANDS_COMPLETE,0);
                    if(fence!=0) { pending=true;return null; }
                }
                release();GL15.glBindBuffer(GL21.GL_PIXEL_PACK_BUFFER,0);
            }
            if(fence!=0) {
                int status=GL32.glClientWaitSync(fence,GL32.GL_SYNC_FLUSH_COMMANDS_BIT,0);
                if(status==GL32.GL_TIMEOUT_EXPIRED) { pending=true;return null; }
                if(status==GL32.GL_WAIT_FAILED)release();
            }
            ByteBuffer pixels=BufferUtils.createByteBuffer(size);
            if(buffer!=0) {
                GL15.glBindBuffer(GL21.GL_PIXEL_PACK_BUFFER,buffer);
                GL15.glGetBufferSubData(GL21.GL_PIXEL_PACK_BUFFER,0,pixels);
            } else GL11.glGetTexImage(GL11.GL_TEXTURE_2D,0,GL11.GL_RGBA,GL11.GL_UNSIGNED_BYTE,pixels);
            return pixels;
        }
    }

    /** Game thread, before the native cell begins baking its chunk textures. */
    public static void prepare(boolean enabled) {
        selected = enabled;
        // Queue only the jobs present at the start, even if the context executes inline.
        if(!PENDING.isEmpty()) for(int n=PENDING.size();n>0;n--) {
            Atlas job=PENDING.poll();if(job==null)break;queue(job);
        }
        int next = enabled ? READY.get() : 0;
        Object renderer = GameAccess.field(CELL, "instance", null);
        Object cell = GameAccess.field(CELL, "cell", renderer);
        if (cell == null) return;
        // A mode transition must rebake even before the first private atlas is ready.
        // READY alone is zero on both initial enable and disable in that case.
        if (next == applied && enabled == appliedSelected && cell == appliedCell) return;
        Object state = GameAccess.field("zombie.iso.IsoCamera", "frameState", null);
        int player = ((Number) GameAccess.field("zombie.iso.IsoCamera$FrameState", "playerIndex", state)).intValue();
        boolean cache = (Boolean) GameAccess.field("zombie.iso.fboRenderChunk.FBORenderLevels", "clearCachedSquares", null);
        GameAccess.set("zombie.iso.fboRenderChunk.FBORenderLevels", "clearCachedSquares", null, true);
        try {
            GameAccess.call(CELL, "invalidateAll", renderer, new Class<?>[] { int.class }, player);
            applied = next;
            appliedSelected = enabled;
            appliedCell = cell;
        }
        finally { GameAccess.set("zombie.iso.fboRenderChunk.FBORenderLevels", "clearCachedSquares", null, cache); }
    }

    public static int enter() {
        int previous = SCOPE.get();
        SCOPE.set(previous + 1);
        return previous;
    }
    public static void leave(int previous) { if (previous == 0) SCOPE.remove(); else SCOPE.set(previous); }

    private static boolean suppress() {
        return selected && SCOPE.get()!=0 && !IsometricBridge.capturing() && !IsometricBridge.rendering();
    }

    /** All native character/vehicle/corpse/mannequin blobs converge here; release unsubmitted records. */
    public static boolean suppressBlobs(Object renderer) {
        if(!suppress()) return false;
        try {
            var records=renderer.getClass().getDeclaredField("shadows");records.setAccessible(true);
            var sourcePool=renderer.getClass().getDeclaredField("shadowPool");sourcePool.setAccessible(true);
            List<?> shadows=(List<?>)records.get(renderer);
            Object pool=sourcePool.get(renderer);
            GameAccess.call("zombie.popman.ObjectPool","releaseAll",pool,new Class<?>[]{List.class},shadows);
            shadows.clear();
            return true;
        } catch(ReflectiveOperationException error) { throw new IllegalStateException("Native fixed shadow records unavailable",error); }
    }

    /** The atlas, sprite definition, picking mask and every other view retain their original texture. */
    public static Object texture(Object source) {
        if (source == null || !suppress() || PRIVATE_COPIES.containsKey(source)) return source;
        Copy known = COPIES.get(source);
        if (known != null) return known.texture == null ? source : known.texture;
        String name = name(source);
        if (!known(name)) return source;
        int width = integer(source, "getWidth"), height = integer(source, "getHeight");
        if (!matches(name,width,height)) return source;
        Copy copy = new Copy();
        copy.source = source;
        if (COPIES.putIfAbsent(source, copy) == null) {
            Object sourceId=GameAccess.call(TEXTURE,"getTextureId",source);
            Atlas fresh = new Atlas(), shared = ATLASES.putIfAbsent(sourceId, fresh);
            if (shared == null) {
                List<Object> batch = siblings(source, sourceId);
                queue(() -> fresh.add(batch));
            } else queue(() -> shared.add(new ArrayList<>(List.of(source))));
        }
        return source;
    }

    /** Actual queue boundary: each folding-chair orientation/state is reported at most once. */
    public static Object submitted(Object source) {
        Object target = texture(source);
        if (source == null) return target;
        Copy copy = COPIES.get(source);
        if (copy == null) copy = PRIVATE_COPIES.get(source);
        int scope = SCOPE.get();
        if (copy == null && scope == 0) return target;
        Object original = copy == null || copy.source == null ? source : copy.source;
        String name = name(original);
        if (!name.equals("furniture_seating_indoor_01_60") && !name.equals("furniture_seating_indoor_01_61")
                && !name.equals("furniture_seating_indoor_01_62") && !name.equals("furniture_seating_indoor_01_63")) return target;
        boolean ready = copy != null && copy.texture != null, capture = IsometricBridge.capturing(), rendering = IsometricBridge.rendering();
        boolean replaced = target != original;
        String state = name + ":" + selected + ":" + (scope != 0) + ":" + ready + ":" + capture + ":" + rendering + ":" + replaced;
        if (SUBMISSIONS.add(state)) {
            System.out.println("[VPISO] native chair submit name=" + name + " selected=" + selected + " scope=" + scope
                    + " copyReady=" + ready + " capture=" + capture + " vp=" + rendering + " replaced=" + replaced
                    + " size=" + integer(original,"getWidth") + "x" + integer(original,"getHeight")
                    + " sourceGPU=" + integer(original,"getID") + " targetGPU=" + integer(target,"getID"));
        }
        return target;
    }

    private static String name(Object texture) {
        return NAMES.computeIfAbsent(texture, source -> {
            String value = (String) GameAccess.call(TEXTURE, "getName", source);
            return value == null ? "" : value;
        });
    }

    private static void queue(Runnable job) {
        GameAccess.call("zombie.core.opengl.RenderThread","queueInvokeOnRenderContext",null,new Class<?>[]{Runnable.class},job);
    }
    private static boolean known(String name) {
        return "street_decoration_01_12".equals(name)||"lighting_outdoor_01_16".equals(name)
                ||"lighting_outdoor_01_16_on".equals(name)||NativeShadowMasks.get(name)!=null;
    }
    private static boolean matches(String name,int width,int height) {
        NativeShadowMasks.Mask mask=NativeShadowMasks.get(name);
        return firstRow(name,width,height)>=0 || mask!=null && mask.width()==width && mask.height()==height;
    }
    private static List<Object> siblings(Object source, Object sourceId) {
        Map<?,?> packed = (Map<?,?>) GameAccess.field("zombie.core.textures.TexturePackPage", "subTextureMap", null);
        Map<?,?> loaded = (Map<?,?>) GameAccess.field(TEXTURE, "s_sharedTextureTable", null);
        List<Object> result = new ArrayList<>(); result.add(source);
        for (var names : List.of(NativeShadowMasks.names(), List.of("street_decoration_01_12",
                "lighting_outdoor_01_16", "lighting_outdoor_01_16_on"))) {
            for (String key : names) {
                Object item = loaded.get(key);
                if (item == null) item = packed.get(key);
                if (item == null || item == source || GameAccess.call(TEXTURE,"getTextureId",item) != sourceId) continue;
                if (key.equals(name(item)) && matches(key,integer(item,"getWidth"),integer(item,"getHeight"))
                        && COPIES.putIfAbsent(item,new Copy()) == null) result.add(item);
            }
        }
        return result;
    }

    /** Ordered after all draws submitted by the outgoing world. Completed pages stay reusable. */
    public static void endWorld() {
        selected = false;
        appliedCell = null;
        if (ATLASES.isEmpty()) return;
        queue(() -> {
            PENDING.clear();
            for (Atlas job : ATLASES.values()) if (job.sprites != null) {
                for (Object item : job.sprites) COPIES.remove(item);
                job.release();
                job.sprites = null;
            }
        });
    }

    private static int firstRow(String name, int width, int height) {
        if ("street_decoration_01_12".equals(name) && width == 57 && height == 74) return 53;
        if (("lighting_outdoor_01_16".equals(name) || "lighting_outdoor_01_16_on".equals(name))
                && width == 36 && height == 215) return 213;
        return -1;
    }

    /** Top-down sprite coordinates. Never apply this rule to an arbitrary sprite or body pixels. */
    public static int mask(String name, int width, int height, ByteBuffer rgba, int stride, int left, int top) {
        int row = firstRow(name, width, height), changed = 0;
        NativeShadowMasks.Mask generated=NativeShadowMasks.get(name);
        byte[] mask;
        if(row>=0)mask="street_decoration_01_12".equals(name)?HYDRANT:POLE;
        else {
            if(generated==null||generated.width()!=width||generated.height()!=height)return 0;
            row=0;mask=generated.bits();
        }
        for (int y = row; y < height; y++) for (int x = 0; x < width; x++) {
            int bit = (y - row) * width + x;
            if ((mask[bit / 8] & (1 << (bit % 8))) == 0) continue;
            int p = ((top + y) * stride + left + x) * 4;
            int a = rgba.get(p + 3) & 255;
            if (a > 0 && a < 255) {
                rgba.put(p + 3, (byte) 0);
                changed++;
            }
        }
        return changed;
    }

    /** Render thread only. Keeping the atlas dimensions also keeps all native depth UVs intact. */
    private static Object create(Object source, List<Object> siblings, Atlas job) throws Exception {
        int atlasWidth = integer(source, "getWidthHW"), atlasHeight = integer(source, "getHeightHW");
        int sourceId = integer(source, "getID");
        if (sourceId <= 0 || atlasWidth <= 0 || atlasHeight <= 0) return null;
        int active = GL11.glGetInteger(GL13.GL_ACTIVE_TEXTURE);
        int pack = GL11.glGetInteger(GL21.GL_PIXEL_PACK_BUFFER_BINDING), unpack = GL11.glGetInteger(GL21.GL_PIXEL_UNPACK_BUFFER_BINDING);
        Object last = GameAccess.field(TEXTURE, "lastTextureID", null);
        GL11.glPushAttrib(GL11.GL_TEXTURE_BIT);
        GL11.glPushClientAttrib(GL11.GL_CLIENT_PIXEL_STORE_BIT);
        try {
            GL15.glBindBuffer(GL21.GL_PIXEL_PACK_BUFFER, 0); GL15.glBindBuffer(GL21.GL_PIXEL_UNPACK_BUFFER, 0);
            GL11.glPixelStorei(GL11.GL_PACK_ALIGNMENT, 1); GL11.glPixelStorei(GL11.GL_UNPACK_ALIGNMENT, 1);
            GL11.glPixelStorei(GL11.GL_PACK_ROW_LENGTH, 0); GL11.glPixelStorei(GL11.GL_UNPACK_ROW_LENGTH, 0);
            GL11.glPixelStorei(GL11.GL_PACK_SKIP_PIXELS, 0); GL11.glPixelStorei(GL11.GL_UNPACK_SKIP_PIXELS, 0);
            GL11.glPixelStorei(GL11.GL_PACK_SKIP_ROWS, 0); GL11.glPixelStorei(GL11.GL_UNPACK_SKIP_ROWS, 0);
            GL11.glBindTexture(GL11.GL_TEXTURE_2D, sourceId);
            int min = GL11.glGetTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_MIN_FILTER);
            int mag = GL11.glGetTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_MAG_FILTER);
            int wrapS = GL11.glGetTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_WRAP_S);
            int wrapT = GL11.glGetTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_WRAP_T);
            // Read the published copy on a later batch so overlaps cannot restore earlier shadows.
            int readId = job.id == null ? sourceId : ((Number) GameAccess.call(ID,"getID",job.id)).intValue();
            if (readId <= 0 || job.id != null && readId == sourceId) throw new IllegalStateException("Invalid private atlas");
            if (job.id != null) GL11.glBindTexture(GL11.GL_TEXTURE_2D,readId);
            ByteBuffer pixels=job.read(readId,Math.multiplyExact(Math.multiplyExact(atlasWidth,atlasHeight),4));
            if(pixels==null)return null;
            int changed=0;
            for(Object sibling:siblings) {
                int left=Math.round(number(sibling,"xStart")*atlasWidth),top=Math.round(number(sibling,"yStart")*atlasHeight);
                int width=integer(sibling,"getWidth"),height=integer(sibling,"getHeight");
                if(left<0||top<0||left+width>atlasWidth||top+height>atlasHeight)continue;
                String name=(String)GameAccess.call(TEXTURE,"getName",sibling);
                changed+=mask(name,width,height,pixels,atlasWidth,left,top);
            }
            if(changed==0)return job.id;
            // Native flag 16 allocates empty storage on this render thread, without a CPU copy or compression.
            Object id = job.id != null ? job.id : GameAccess.type(ID).getConstructor(int.class,int.class,int.class,int.class,int.class)
                    .newInstance(atlasWidth,atlasHeight,16,GL11.GL_RGBA,GL11.GL_RGBA8);
            int clonedId = ((Number) GameAccess.call(ID,"getID",id)).intValue();
            if (clonedId <= 0 || clonedId == sourceId) throw new IllegalStateException("Missing private shadow atlas");
            GL11.glBindTexture(GL11.GL_TEXTURE_2D, clonedId);
            GL11.glTexSubImage2D(GL11.GL_TEXTURE_2D,0,0,0,atlasWidth,atlasHeight,GL11.GL_RGBA,GL11.GL_UNSIGNED_BYTE,pixels);
            GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_MIN_FILTER, min);
            GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_MAG_FILTER, mag);
            GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_WRAP_S, wrapS);
            GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_WRAP_T, wrapT);
            if (min != GL11.GL_NEAREST && min != GL11.GL_LINEAR) GL30.glGenerateMipmap(GL11.GL_TEXTURE_2D);
            Object sourceData = GameAccess.call(TEXTURE, "getTextureId", source);
            GameAccess.set(ID, "flags", id, GameAccess.field(ID, "flags", sourceData));
            GameAccess.set(ID, "glMinFilter", id, min); GameAccess.set(ID, "glMagFilter", id, mag);
            return id;
        } finally {
            GL11.glPopClientAttrib(); GL11.glPopAttrib();
            GL15.glBindBuffer(GL21.GL_PIXEL_PACK_BUFFER, pack); GL15.glBindBuffer(GL21.GL_PIXEL_UNPACK_BUFFER, unpack);
            GL13.glActiveTexture(active);
            GameAccess.set(TEXTURE, "lastTextureID", null, last);
        }
    }

    private static Object wrapper(Object source,Object id) throws Exception {
        String name=(String)GameAccess.call(TEXTURE,"getName",source);
        Object result=GameAccess.type(TEXTURE).getConstructor(GameAccess.type(ID),String.class).newInstance(id,name);
        for(String field:new String[]{"name","width","height","widthOrig","heightOrig","realWidth","realHeight",
                "offsetX","offsetY","xStart","yStart","xEnd","yEnd","flip","bindAlways","solid","mask",
                "splitX","splitY","splitW","splitH","subTexture","assetParams"}) {
            GameAccess.set(TEXTURE,field,result,GameAccess.field(TEXTURE,field,source));
        }
        Copy copy = COPIES.get(source);
        copy.source = source;
        PRIVATE_COPIES.put(result, copy);
        return result;
    }

    private static int integer(Object texture, String method) {
        return ((Number) GameAccess.call(TEXTURE, method, texture)).intValue();
    }
    private static float number(Object texture, String field) { return ((Number) GameAccess.field(TEXTURE, field, texture)).floatValue(); }
    private NativeSpriteShadows() {}
}
