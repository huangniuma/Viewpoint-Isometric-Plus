package vpiso;

import java.lang.invoke.MethodHandle;
import java.lang.invoke.MethodHandles;
import java.lang.reflect.Field;
import java.nio.IntBuffer;
import java.util.*;
import org.lwjgl.BufferUtils;
import org.lwjgl.opengl.*;
import viewpoint.core.Frame;
import viewpoint.platform.GlProgram;
import viewpoint.render.ChunkMeshData;
import viewpoint.render.FrameContext;
import viewpoint.render.MousePick;
import viewpoint.render.ModelDraws;
import viewpoint.render.SceneData;

/** Frame-owned source alpha and exact mouse ownership for the model camera's colour passes. */
public final class NativeObjectState {
    private static final int UNIT = 147, STORAGE = 6;
    private static final String[] START_UNIFORMS = { "vpIsoObjectStart0", "vpIsoObjectStart1", "vpIsoObjectStart2" };
    private static final String[] COUNT_UNIFORMS = { "vpIsoObjectCount0", "vpIsoObjectCount1", "vpIsoObjectCount2" };
    private static final Class<?>[] ARGS_SCREEN_ISO = { int.class, float.class, float.class, float.class };
    private static final Class<?>[] ARGS_PROGRAM = { GlProgram.class };
    // A mesh owner is (tile << 16) | objectIndex. Reuse only the boxed
    // number for common indices. The render pass still reads the current key
    // and resolves the current frame's sample, even if the mesh was edited.
    private static final Integer[] OWNER_KEYS = new Integer[64 * 16];
    private static final Integer[] INDEX_KEYS = new Integer[1024];
    static {
        for (int tile = 0; tile < 64; tile++)
            for (int i = 0; i < 16; i++) OWNER_KEYS[tile * 16 + i] = tile << 16 | i;
        for (int i = 0; i < INDEX_KEYS.length; i++) INDEX_KEYS[i] = i;
    }

    static Integer indexKey(int index) {
        return (index & ~1023) == 0 ? INDEX_KEYS[index] : index;
    }

    static Integer ownerKey(int owner) {
        if ((owner & ~0x003f000f) != 0) return owner;
        return OWNER_KEYS[(owner >>> 16) * 16 + (owner & 15)];
    }
    private static final int ASSIST_RADIUS = 6, PICK_RADIUS = 48;
    private static final int PICK_WIDTH = PICK_RADIUS * 2 + 1, PICK_PIXELS = PICK_WIDTH * PICK_WIDTH;
    // Render-thread only: collect the previous frame instead of waiting for its drawer's
    // turn in the game's three-buffer ring.
    private static final Set<NativeObjectState> PENDING = Collections.newSetFromMap(new IdentityHashMap<>());
    private static final ThreadLocal<NativeObjectState> CAPTURE = new ThreadLocal<>();
    private static final ThreadLocal<NativeObjectState> RENDER = new ThreadLocal<>();
    private static volatile Pick latest;
    private static volatile long pickGeneration;
    // A crown override uses sample identity. Trees always keep their own
    // entries, as do all wall, pick, fade and character records.
    private static final Sample OPAQUE = new Sample(1f, 0);
    private static final Sample HIDDEN = new Sample(0f, 0);
    private static final Sample OPAQUE_WALL = new Sample(1f, 0x02000000);
    private static final Sample HIDDEN_WALL = new Sample(0f, 0x02000000);
    final IdentityHashMap<Object, Sample> sources = new IdentityHashMap<>();
    // Classification, alpha and mesh submission often visit the same source
    // back-to-back. Only remember an entry already in this frame's source table.
    private Object lastSource;
    private Sample lastSample;
    // A native alpha callback may record a sample or start another capture.
    private long sourceRevision;
    private boolean fadingSource;
    private final IsometricVisibility.CaptureQueries visibility = new IsometricVisibility.CaptureQueries();
    private final Map<Integer, Map<Integer, Sample>> meshes = new HashMap<>();
    private final WeakHashMap<ChunkMeshData, OwnerTable> meshTables = new WeakHashMap<>();
    private long tablePass;
    final Map<Integer, Sample> models = new HashMap<>();
    private final IdentityHashMap<Sample,Integer> crowns=new IdentityHashMap<>();
    private final List<Object> ids = new ArrayList<>();
    private long[] rangeKeys=new long[16];
    private int[] rangePayload=new int[48];
    private int rangeCount;
    private final BitSet assisted = new BitSet();
    private final int[] starts = new int[3], counts = new int[3];
    Frame frame;
    private MousePick.Ask ask, pendingAsk;
    private List<Object> pendingIds;
    private BitSet pendingAssisted;
    private int pickBits, pendingBits;
    private float queryScaleX=1f, queryScaleY=1f, queryPixelX, queryPixelY;
    private float pendingScaleX, pendingScaleY, pendingPixelX, pendingPixelY;
    private int[] sparsePixels, pixelColumns, pixelRows;
    private float yaw, pendingYaw;
    private float pickX, pickY;
    private long fence;
    private long generation, pendingGeneration, capturedAt, pendingCapturedAt;
    private int tableBuffer, tableTexture, pickBuffer, readBuffer;
    private IntBuffer tableWords, clearWords, readWords;
    private final int[] viewport = new int[4];
    private int previousTexture, previousSampler, previousStorage;
    private long previousStart, previousSize;
    private boolean ready, sampling;

    public void beginCapture(Frame frame) {
        this.frame = frame;
        sourceRevision++;
        tablePass++;
        fadingSource = false;
        lastSource = lastSample = null;
        sources.clear(); meshes.clear(); models.clear(); crowns.clear(); ids.clear(); ids.add(null); assisted.clear();
        ask = MousePick.ask; yaw = RotationCamera.yawDegrees();
        generation = pickGeneration; capturedAt = System.nanoTime();
        if (ask != null) {
            pickX = ((Number) GameAccess.call("zombie.Lua.LuaManager$GlobalObject", "screenToIsoX", null,
                    ARGS_SCREEN_ISO, 0, (float) ask.x(), (float) ask.y(), (float) Math.floor(frame.camZ))).floatValue();
            pickY = ((Number) GameAccess.call("zombie.Lua.LuaManager$GlobalObject", "screenToIsoY", null,
                    ARGS_SCREEN_ISO, 0, (float) ask.x(), (float) ask.y(), (float) Math.floor(frame.camZ))).floatValue();
        }
        CAPTURE.set(this);
        IsometricVisibility.beginCapture(visibility);
    }

    static NativeObjectState currentCapture() { return CAPTURE.get(); }

    public static void endCapture() { IsometricVisibility.endCapture(); CAPTURE.remove(); }

    /** A successful classification just stepped the source's native alpha.
     * Reuse that value only while it is the last recorded sample. Trees have
     * their own animated target, which must still be read on every query. */
    static float classifiedAlpha(Object object) {
        NativeObjectState state = CAPTURE.get();
        return state != null && state.lastSource == object && !(object instanceof zombie.iso.objects.IsoTree)
                ? state.lastSample.alpha : Float.NaN;
    }

    /** Frame-owned native crown alpha; wall-code bits are unused by these tree sources. */
    public static void treeCrown(Frame frame,Object tree,float alpha) {
        NativeObjectState state=CAPTURE.get();
        if(state==null || state.frame!=frame)return;
        Sample sample=state.sources.get(tree);
        if(sample!=null && sample!=OPAQUE && sample!=HIDDEN)state.crowns.put(sample,0x04000000 | Math.round(Math.max(0f,Math.min(1f,alpha))*255f)<<16);
    }

    /** Reuse the game's actual alpha step, once per source and captured frame. */
    public static float alpha(Object object, int player, float target) {
        NativeObjectState state = CAPTURE.get();
        if (state == null || object == null) return target;
        // NativeTrees owns the original bark/leaf transition and its animation step.
        if (object instanceof zombie.iso.objects.IsoTree) return target;
        Sample prior = object == state.lastSource ? state.lastSample : state.sources.get(object);
        if (prior != null) return prior.alpha;
        zombie.iso.IsoObject nativeObject = (zombie.iso.IsoObject) object;
        long before = state.sourceRevision;
        nativeObject.setTargetAlpha(player, target);
        AlphaUpdate.step(nativeObject,player);
        float current = nativeObject.getAlpha(player);
        current = Float.isFinite(current) ? Math.max(0f, Math.min(1f, current)) : target;
        // We already saw a miss above. Recheck only if native code changed the table.
        if (state.sourceRevision == before) state.recordSample(nativeObject, current);
        else state.sample(object, current);
        return current;
    }

    /** Same protected final native alpha step, bound once instead of boxed reflection per source. */
    private static final class AlphaUpdate {
        private static final java.lang.invoke.MethodHandle STEP;
        static {
            try {
                var method=zombie.iso.IsoObject.class.getDeclaredMethod("updateAlpha",int.class);
                method.setAccessible(true);
                STEP=java.lang.invoke.MethodHandles.lookup().unreflect(method);
            } catch(ReflectiveOperationException error) { throw new ExceptionInInitializerError(error); }
        }
        static void step(zombie.iso.IsoObject object,int player) {
            try { STEP.invokeExact(object,player); }
            catch(Throwable error) { throw new IllegalStateException("Native alpha update failed",error); }
        }
    }

    /** Step native alpha for a unique chunk source without inserting into the global sources map. */
    float stepUniqueAlpha(zombie.iso.IsoObject nativeObject, int player, float target) {
        if (nativeObject == lastSource) return lastSample.alpha;
        long before = sourceRevision;
        nativeObject.setTargetAlpha(player, target);
        AlphaUpdate.step(nativeObject, player);
        float current = nativeObject.getAlpha(player);
        current = Float.isFinite(current) ? Math.max(0f, Math.min(1f, current)) : target;
        if (sourceRevision == before) {
            Sample s = createSample(nativeObject, current);
            lastSource = nativeObject;
            lastSample = s;
            sourceRevision++;
        } else {
            sample(nativeObject, current);
        }
        return current;
    }

    private Sample sample(Object source, float alpha) {
        if (source == null) return OPAQUE;
        Sample old = source == lastSource ? lastSample : sources.get(source);
        if (old != null) return old;
        return recordSample((zombie.iso.IsoObject) source, alpha);
    }

    private Sample sampleUnique(Object source, float alpha) {
        if (source == null) return OPAQUE;
        if (source == lastSource) return lastSample;
        if (source instanceof zombie.iso.objects.IsoTree) return sample(source, alpha);
        Sample s = createSample((zombie.iso.IsoObject) source, alpha);
        lastSource = source;
        lastSample = s;
        sourceRevision++;
        return s;
    }

    private void remember(Object source, Sample sample) {
        sources.put(source, sample);
        lastSource = source;
        lastSample = sample;
        sourceRevision++;
    }

    private Sample createSample(zombie.iso.IsoObject nativeObject, float alpha) {
        if (alpha > 0f && alpha < 1f) fadingSource = true;
        zombie.iso.IsoGridSquare square = nativeObject.getSquare();
        boolean candidate = ask != null && square != null
                && !nativeObject.noPicking
                && Math.abs(square.x - pickX) < 8f
                && Math.abs(square.y - pickY) < 8f;
        int id = candidate ? ids.size() : 0;
        // A packed wall overlay keeps its parent's object key, even when the child
        // has no attachedN/W flags. Carry that wall's tile and faces in the colour
        // table; never change the wall's alpha or the shared/cached mesh flags.
        var sprite = nativeObject.getSprite();
        // A nearby cabinet face can share a wall's plane. Cutaway eligibility
        // belongs to the native source, independently of the square's wall caps.
        if (square != null && (sprite != null && (sprite.cutN || sprite.cutW)
                || nativeObject instanceof zombie.iso.objects.IsoDoor
                || nativeObject instanceof zombie.iso.objects.IsoWindow)) id |= 0x02000000;
        if (square != null && sprite != null && (sprite.cutN || sprite.cutW)
                && !(nativeObject instanceof zombie.iso.objects.IsoDoor)
                && !(nativeObject instanceof zombie.iso.objects.IsoWindow)
                && (nativeObject.getAttachedAnimSprite() != null && !nativeObject.getAttachedAnimSprite().isEmpty()
                    || nativeObject.getOverlaySprite() != null)) {
            int faces = (sprite.cutN ? 1 : 0) | (sprite.cutW ? 2 : 0);
            int tile = (square.x & 7) | (square.y & 7) << 3;
            id |= ((faces << 6 | tile) + 1) << 16;
        }
        Sample sample;
        boolean notTree = !(nativeObject instanceof zombie.iso.objects.IsoTree);
        if (id == 0 && notTree && alpha == 1f) sample = OPAQUE;
        else if (id == 0 && notTree && Float.floatToRawIntBits(alpha) == 0) sample = HIDDEN;
        else if (id == 0x02000000 && notTree && alpha == 1f) sample = OPAQUE_WALL;
        else if (id == 0x02000000 && notTree && Float.floatToRawIntBits(alpha) == 0) sample = HIDDEN_WALL;
        else sample = new Sample(alpha, id);
        if (candidate) {
            ids.add(nativeObject);
            if (interactive(nativeObject)) assisted.set(sample.id & 65535);
        }
        return sample;
    }

    private Sample recordSample(zombie.iso.IsoObject nativeObject, float alpha) {
        Sample sample = createSample(nativeObject, alpha);
        remember(nativeObject, sample);
        return sample;
    }

    public static void model(Frame frame, Object source, int first, float alpha) {
        NativeObjectState state = CAPTURE.get();
        if (state == null || state.frame != frame || source == null) return;
        Sample sample = state.sample(source, alpha);
        for (int i = first; i < frame.scene.models.count(); i++) state.models.put(i, sample);
    }

    /** Native character visibility is independent of VP's geometry replacement intervals. */
    public static boolean characterFade(Frame frame,Object source,int first,float alpha) {
        NativeObjectState state=CAPTURE.get();
        if(state==null || state.frame!=frame)return false;
        // Actors retain their existing ID0 blocker and native mouse interaction.
        Sample sample=state.sources.get(source);
        if(sample==null) {
            if (alpha > 0f && alpha < 1f) state.fadingSource = true;
            sample=new Sample(alpha,0x20000000);state.remember(source,sample);
        }
        for(int i=first;i<frame.scene.models.count();i++)state.models.put(i,sample);
        return true;
    }

    /** The original HashMap insertion order determines mouse IDs. A cached
     * layout is valid only for the same ordered keys, duplicates included.
     * No meshes, squares, characters or source objects are retained here. */
    private static final class OwnerTable extends HashMap<Integer, Sample> {
        private static final long serialVersionUID = 1L;
        private final int[] keys;
        private final Map.Entry<Integer, Sample>[] ordered;
        long usedPass;
        boolean filling;
        @SuppressWarnings("unchecked")
        OwnerTable(int[] spans, int[] packed, int count) {
            keys = new int[count];
            int n = 0;
            if (spans != null) for (int i = 0; i < spans.length; i += 3) keys[n++] = spans[i];
            if (packed != null) System.arraycopy(packed, 0, keys, n, packed.length);
            for (int key : keys) put(ownerKey(key), null);
            // The table is structurally frozen. Walk its entries in exactly the
            // original hash iteration order without rescanning empty buckets.
            ordered = entrySet().toArray(Map.Entry[]::new);
        }
        boolean matches(int[] spans, int[] packed, int count) {
            if (keys.length != count) return false;
            int n = 0;
            if (spans != null) for (int i = 0; i < spans.length; i += 3)
                if (keys[n++] != spans[i]) return false;
            if (packed != null) for (int key : packed) if (keys[n++] != key) return false;
            return true;
        }
    }

    public static void mesh(Frame frame, Object cell, int index, int x, int y, int player) {
        mesh(frame, cell, index, x, y, player, null);
    }

    static void mesh(Frame frame, Object cell, int index, int x, int y, int player,
                     IsometricVisibility.ChunkCache cache) {
        NativeObjectState state = CAPTURE.get();
        if (state == null || state.frame != frame) return;
        ChunkMeshData mesh = frame.scene.meshes[index];
        int[] spans = MeshSlots.spans(mesh);
        int[] packed = MeshSlots.modelObjects(mesh);
        int count = (spans == null ? 0 : (spans.length + 2) / 3) + (packed == null ? 0 : packed.length);
        if (count == 0) {
            state.meshes.put(indexKey(index), Collections.emptyMap());
            return;
        }
        OwnerTable cached = state.meshTables.get(mesh);
        OwnerTable samples;
        if (cached != null && cached.usedPass != state.tablePass && !cached.filling && cached.matches(spans, packed, count)) {
            samples = cached;
            samples.usedPass = state.tablePass;
        } else {
            samples = new OwnerTable(spans, packed, count);
            samples.usedPass = state.tablePass;
            if (cached == null || (!cached.filling && cached.usedPass != state.tablePass))
                state.meshTables.put(mesh, samples);
        }
        samples.filling = true;
        try {
            if (cache != null) {
                boolean unique = cache.unique;
                for (Map.Entry<Integer, Sample> entry : samples.ordered) {
                    int owner = entry.getKey();
                    if (owner < 0 || owner >>> 16 >= 64) continue; // permanently invalid key
                    int tile = owner >>> 16;
                    zombie.iso.IsoGridSquare square = cache.square(tile, cell);
                    if (square == null) { entry.setValue(null); continue; }
                    List<?> objects = square.getObjects();
                    int objIdx = owner & 65535;
                    if (objIdx >= objects.size()) { entry.setValue(null); continue; }
                    Object object = objects.get(objIdx);
                    float alpha = IsometricVisibility.objectAlphaInChunk(frame, square, object, player, cache, tile, objIdx, state);
                    entry.setValue(unique && objIdx < 64 ? state.sampleUnique(object, alpha) : state.sample(object, alpha));
                }
            } else {
                zombie.iso.IsoCell isoCell = cell instanceof zombie.iso.IsoCell c ? c : null;
                for (Map.Entry<Integer, Sample> entry : samples.ordered) {
                    int owner = entry.getKey();
                    if (owner < 0 || owner >>> 16 >= 64) continue; // permanently invalid key
                    int tile = owner >>> 16;
                    zombie.iso.IsoGridSquare square = isoCell != null
                            ? isoCell.getGridSquare(x + (tile & 7), y + (tile >>> 3), mesh.level)
                            : (zombie.iso.IsoGridSquare) GameAccess.call("zombie.iso.IsoCell", "getGridSquare", cell,
                                    new Class<?>[]{int.class, int.class, int.class}, x + (tile & 7), y + (tile >>> 3), mesh.level);
                    if (square == null) { entry.setValue(null); continue; }
                    List<?> objects = square.getObjects();
                    int objIdx = owner & 65535;
                    if (objIdx >= objects.size()) { entry.setValue(null); continue; }
                    Object object = objects.get(objIdx);
                    float alpha = IsometricVisibility.objectAlpha(frame, square, object, player);
                    entry.setValue(state.sample(object, alpha));
                }
            }
        } finally {
            samples.filling = false;
        }
        state.meshes.put(indexKey(index), samples);
    }

    public void beginRender() {
        for (Iterator<NativeObjectState> it = PENDING.iterator(); it.hasNext();) {
            NativeObjectState pending = it.next();
            pending.collect();
            if (pending.fence == 0) it.remove();
        }
        collect();
        // A queued scene can be several input frames old. Rasterise the query around
        // the current mouse; candidate sources still cover a wide world neighbourhood.
        MousePick.Ask current = MousePick.ask;
        if (current != null) ask = current;
        capturedAt = System.nanoTime();
        RENDER.set(this); ready = sampling = false;
        int active = GL11.glGetInteger(GL13.GL_ACTIVE_TEXTURE);
        GL13.glActiveTexture(GL13.GL_TEXTURE0 + UNIT);
        previousTexture = GL11.glGetInteger(GL31.GL_TEXTURE_BINDING_BUFFER);
        previousSampler = GL30.glGetIntegeri(GL33.GL_SAMPLER_BINDING, UNIT);
        GL13.glActiveTexture(active);
        previousStorage = GL30.glGetIntegeri(GL43.GL_SHADER_STORAGE_BUFFER_BINDING, STORAGE);
        previousStart = GL32.glGetInteger64i(GL43.GL_SHADER_STORAGE_BUFFER_START, STORAGE);
        previousSize = GL32.glGetInteger64i(GL43.GL_SHADER_STORAGE_BUFFER_SIZE, STORAGE);
    }

    /** Arena placement is final here. Cached mesh vertices and packed instances remain untouched. */
    public static void prepared(SceneData scene) {
        NativeObjectState state = RENDER.get();
        if (state != null && state.frame.scene == scene) state.upload();
    }

    private void upload() {
        for (int i = 0, mc = frame.scene.models.count(); i < mc; i++) {
            Object source = frame.scene.models.key(i);
            if (source instanceof zombie.iso.IsoObject) {
                Integer key = indexKey(i);
                if (!models.containsKey(key)) models.put(key, sample(source, 1f));
            }
        }
        rangeCount=0;
        for (Map.Entry<Integer, Map<Integer, Sample>> entry : meshes.entrySet()) {
            ChunkMeshData mesh = frame.scene.meshes[entry.getKey()];
            Map<Integer, Sample> objects = entry.getValue();
            int[] spans = MeshSlots.spans(mesh);
            int[] packed = MeshSlots.modelObjects(mesh);
            if (spans != null && mesh.arenaFirst >= 0) for (int i = 0; i < spans.length; i += 3) {
                Sample sample = objects.get(ownerKey(spans[i]));
                if (needed(sample) && spans[i + 2] > 0)
                    addRange(0, mesh.arenaFirst + spans[i + 1], mesh.arenaFirst + spans[i + 1] + spans[i + 2], sample);
            }
            if (packed != null) for (int i = 0; i < packed.length; i++) {
                Sample sample = objects.get(ownerKey(packed[i]));
                if (needed(sample)) {
                    int slot = MeshSlots.slot(mesh, i);
                    addRange(1, slot, slot + 1, sample);
                }
            }
        }
        for (Map.Entry<Integer, Sample> entry : models.entrySet())
            if (needed(entry.getValue())) addRange(2, entry.getKey(), entry.getKey() + 1, entry.getValue());
        Arrays.sort(rangeKeys,0,rangeCount);
        int neededWords = Math.max(4, rangeCount * 4);
        if (tableWords == null || tableWords.capacity() < neededWords)
            tableWords = BufferUtils.createIntBuffer(Integer.highestOneBit(neededWords - 1) << 1);
        IntBuffer values = tableWords.clear();
        Arrays.fill(starts, 0); Arrays.fill(counts, 0);
        int position = 0;
        for (int kind = 0; kind < 3; kind++) {
            starts[kind] = position;
            while(position<rangeCount && (int)((rangeKeys[position]^Long.MIN_VALUE)>>>62)==kind) {
                long key=rangeKeys[position];int at=(int)(key&0x3fffffffL)*3;
                int first=(int)(key>>>30)^Integer.MIN_VALUE,id=rangePayload[at+2];
                values.put(first).put(rangePayload[at]).put(rangePayload[at+1]).put(id | (assisted.get(id & 65535) ? 0x40000000 : 0));
                counts[kind]++; position++;
            }
        }
        if (position == 0) values.put(0).put(0).put(0).put(0);
        values.flip();rangeCount=0;
        int previousBuffer = GL11.glGetInteger(GL31.GL_TEXTURE_BUFFER);
        int previousSSBO = GL11.glGetInteger(GL43.GL_SHADER_STORAGE_BUFFER_BINDING);
        int active = GL11.glGetInteger(GL13.GL_ACTIVE_TEXTURE);
        try {
            if (tableBuffer == 0) {
                tableBuffer = GL15.glGenBuffers(); tableTexture = GL11.glGenTextures();
                pickBuffer = GL15.glGenBuffers(); readBuffer = GL15.glGenBuffers();
            }
            GL15.glBindBuffer(GL31.GL_TEXTURE_BUFFER, tableBuffer);
            GL15.glBufferData(GL31.GL_TEXTURE_BUFFER, values, GL15.GL_STREAM_DRAW);
            GL13.glActiveTexture(GL13.GL_TEXTURE0 + UNIT);
            GL11.glBindTexture(GL31.GL_TEXTURE_BUFFER, tableTexture);
            GL31.glTexBuffer(GL31.GL_TEXTURE_BUFFER, GL30.GL_RGBA32UI, tableBuffer);
            GL33.glBindSampler(UNIT, 0);
            sampling = fence == 0 && ask != null && ask.screenWidth() > 0 && ask.screenHeight() > 0;
            pickBits = Math.max(1, 32 - Integer.numberOfLeadingZeros(ids.size() - 1));
            if (pickBits > 16) throw new IllegalStateException("Too many mouse ownership sources");
            if (clearWords == null) {
                clearWords = BufferUtils.createIntBuffer(PICK_PIXELS);
                while (clearWords.hasRemaining()) clearWords.put(-1);
            }
            IntBuffer depths = clearWords.clear();
            GL15.glBindBuffer(GL43.GL_SHADER_STORAGE_BUFFER, pickBuffer);
            GL15.glBufferData(GL43.GL_SHADER_STORAGE_BUFFER, depths, GL15.GL_STREAM_COPY);
            GL30.glBindBufferBase(GL43.GL_SHADER_STORAGE_BUFFER, STORAGE, pickBuffer);
            ready = true;
        } finally {
            GL15.glBindBuffer(GL31.GL_TEXTURE_BUFFER, previousBuffer);
            GL15.glBindBuffer(GL43.GL_SHADER_STORAGE_BUFFER, previousSSBO);
            GL13.glActiveTexture(active);
        }
    }

    /** Bind the same private slot method/base getter once; read current placement per packed owner. */
    static final class MeshSlots {
        private static final MethodHandle BASE, SLOT, SPANS, PAGE_SPANS, MODEL_OBJECTS;
        static {
            try {
                var lookup = MethodHandles.lookup();
                BASE = getter(lookup, "modelBase");
                SPANS = getter(lookup, "spans");
                PAGE_SPANS = getter(lookup, "pageSpans");
                MODEL_OBJECTS = getter(lookup, "modelObjects");
                var slot = ChunkMeshData.class.getDeclaredMethod("slot", int.class);
                slot.setAccessible(true);
                SLOT = lookup.unreflect(slot);
            } catch (ReflectiveOperationException error) { throw new ExceptionInInitializerError(error); }
        }
        private static MethodHandle getter(MethodHandles.Lookup lookup, String name) throws ReflectiveOperationException {
            Field f = ChunkMeshData.class.getDeclaredField(name);
            f.setAccessible(true);
            return lookup.unreflectGetter(f);
        }
        static int slot(ChunkMeshData mesh, int offset) {
            try { return (int) SLOT.invokeExact(mesh, (int) BASE.invokeExact(mesh) + offset); }
            catch (Throwable error) { throw new IllegalStateException("Native packed source slot failed", error); }
        }
        static int[] spans(ChunkMeshData mesh) {
            try { return (int[]) SPANS.invokeExact(mesh); }
            catch (Throwable error) { throw new IllegalStateException(error); }
        }
        static int[] pageSpans(ChunkMeshData mesh) {
            try { return (int[]) PAGE_SPANS.invokeExact(mesh); }
            catch (Throwable error) { throw new IllegalStateException(error); }
        }
        static int[] modelObjects(ChunkMeshData mesh) {
            try { return (int[]) MODEL_OBJECTS.invokeExact(mesh); }
            catch (Throwable error) { throw new IllegalStateException(error); }
        }
    }

    public void finishPick() {
        if (!ready || !sampling) return;
        GL42.glMemoryBarrier(GL43.GL_SHADER_STORAGE_BARRIER_BIT | GL42.GL_BUFFER_UPDATE_BARRIER_BIT);
        int read = GL11.glGetInteger(GL31.GL_COPY_READ_BUFFER);
        int write = GL11.glGetInteger(GL31.GL_COPY_WRITE_BUFFER);
        try {
            GL15.glBindBuffer(GL31.GL_COPY_READ_BUFFER, pickBuffer);
            GL15.glBindBuffer(GL31.GL_COPY_WRITE_BUFFER, readBuffer);
            GL15.glBufferData(GL31.GL_COPY_WRITE_BUFFER, PICK_PIXELS * 4L, GL15.GL_STREAM_READ);
            GL31.glCopyBufferSubData(GL31.GL_COPY_READ_BUFFER, GL31.GL_COPY_WRITE_BUFFER, 0, 0, PICK_PIXELS * 4L);
            pendingIds = new ArrayList<>(ids); pendingAssisted = (BitSet) assisted.clone(); pendingAsk = ask; pendingYaw = yaw;
            pendingGeneration = generation; pendingCapturedAt = capturedAt; pendingBits = pickBits;
            pendingScaleX=queryScaleX; pendingScaleY=queryScaleY; pendingPixelX=queryPixelX; pendingPixelY=queryPixelY;
            fence = GL32.glFenceSync(GL32.GL_SYNC_GPU_COMMANDS_COMPLETE, 0);
            PENDING.add(this);
        } finally {
            GL15.glBindBuffer(GL31.GL_COPY_READ_BUFFER, read);
            GL15.glBindBuffer(GL31.GL_COPY_WRITE_BUFFER, write);
        }
    }

    private void collect() {
        if (fence == 0) return;
        int status = GL32.glClientWaitSync(fence, 0, 0);
        if (status != GL32.GL_ALREADY_SIGNALED && status != GL32.GL_CONDITION_SATISFIED) return;
        GL32.glDeleteSync(fence); fence = 0;
        if (readWords == null) readWords = BufferUtils.createIntBuffer(PICK_PIXELS);
        IntBuffer depths = readWords.clear();
        int previous = GL11.glGetInteger(GL31.GL_COPY_READ_BUFFER);
        try {
            GL15.glBindBuffer(GL31.GL_COPY_READ_BUFFER, readBuffer);
            GL15.glGetBufferSubData(GL31.GL_COPY_READ_BUFFER, 0, depths);
            int[] pixels = new int[PICK_PIXELS]; depths.get(pixels);
            resolvePixels(pixels);
            int chosen = choose(pixels, pendingBits, pendingAssisted, 0, 0);
            if (pendingGeneration == pickGeneration && (latest == null || pendingCapturedAt >= latest.time))
                latest = new Pick(pendingAsk, pendingIds.get(chosen), pendingYaw, pendingCapturedAt,
                        pendingGeneration, pixels, pendingIds, pendingAssisted, pendingBits);
        } finally { GL15.glBindBuffer(GL31.GL_COPY_READ_BUFFER, previous); pendingIds = null; }
    }

    /** Expand only the original raster footprint, before applying the six-pixel assist. */
    private void resolvePixels(int[] pixels) {
        if (pendingScaleX>=1f && pendingScaleY>=1f) return;
        if (sparsePixels==null) { sparsePixels=new int[PICK_PIXELS]; pixelColumns=new int[PICK_WIDTH]; pixelRows=new int[PICK_WIDTH]; }
        System.arraycopy(pixels,0,sparsePixels,0,PICK_PIXELS);
        // Read each output pixel from its actual raster texel footprint. This fills
        // sparse low-resolution queries without expanding a silhouette or assistance.
        for(int i=-PICK_RADIUS;i<=PICK_RADIUS;i++) {
            pixelColumns[i+PICK_RADIUS]=Math.round(((float)Math.floor(pendingPixelX+i*pendingScaleX)+.5f-pendingPixelX)/pendingScaleX);
            pixelRows[i+PICK_RADIUS]=Math.round(((float)Math.floor(pendingPixelY+i*pendingScaleY)+.5f-pendingPixelY)/pendingScaleY);
        }
        for(int y=0;y<PICK_WIDTH;y++) for(int x=0;x<PICK_WIDTH;x++) {
            int sx=pixelColumns[x], sy=pixelRows[y];
            pixels[y*PICK_WIDTH+x]=Math.abs(sx)>PICK_RADIUS || Math.abs(sy)>PICK_RADIUS
                    ? -1 : sparsePixels[(sy+PICK_RADIUS)*PICK_WIDTH+sx+PICK_RADIUS];
        }
    }

    private static int choose(int[] pixels, int bits, BitSet assisted, int offsetX, int offsetY) {
        int centre = 0, chosen = 0, bestDistance = Integer.MAX_VALUE, mask = (1 << bits) - 1;
        for (int dy = -ASSIST_RADIUS; dy <= ASSIST_RADIUS; dy++)
            for (int dx = -ASSIST_RADIUS; dx <= ASSIST_RADIUS; dx++) {
                int distance = dx * dx + dy * dy;
                if (distance > ASSIST_RADIUS * ASSIST_RADIUS) continue;
                int x = PICK_RADIUS + offsetX + dx, y = PICK_RADIUS + offsetY + dy;
                if (x < 0 || x >= PICK_WIDTH || y < 0 || y >= PICK_WIDTH) continue;
                int pixel = pixels[y * PICK_WIDTH + x];
                int id = pixel == -1 ? 0 : pixel & mask;
                if (distance == 0) centre = id;
                if (id != 0 && assisted.get(id) && distance < bestDistance) {
                    bestDistance = distance; chosen = id;
                }
            }
        return chosen != 0 ? chosen : centre;
    }

    /** Only ordinary actionable objects get the small screen-space selection assist. */
    private static boolean interactive(Object source) {
        zombie.iso.IsoObject object = (zombie.iso.IsoObject) source;
        if (object.noPicking) return false;
        return object instanceof zombie.iso.objects.IsoLightSwitch
                || object instanceof zombie.iso.objects.IsoDoor
                || object instanceof zombie.iso.objects.IsoWindow
                || object instanceof zombie.iso.objects.IsoWindowFrame
                || object instanceof zombie.iso.objects.IsoCurtain
                || object instanceof zombie.iso.objects.IsoThumpable
                || object instanceof zombie.iso.objects.IsoWorldInventoryObject
                || object.getContainer() != null;
    }

    public static Object picked(Object original) {
        if (IsometricBridge.active() && original != null
                && GameAccess.call("zombie.iso.IsoObject", "getSquare", original) != null
                && !ClientSession.currentObject(original)) original = null;
        Pick pick = latest;
        if (!IsometricBridge.active() || pick == null
                || pick.generation != pickGeneration || System.nanoTime() - pick.time > 250_000_000L
                || pick.yaw != RotationCamera.yawDegrees()) return original;
        MousePick.Ask current = MousePick.ask;
        if (current == null || Math.abs(current.x() - pick.ask.x()) > PICK_RADIUS - ASSIST_RADIUS
                || Math.abs(current.y() - pick.ask.y()) > PICK_RADIUS - ASSIST_RADIUS
                || current.screenWidth() != pick.ask.screenWidth() || current.screenHeight() != pick.ask.screenHeight()) return original;
        int id = choose(pick.pixels, pick.bits, pick.assisted, current.x() - pick.ask.x(), pick.ask.y() - current.y());
        Object selected = pick.ids.get(id);
        if (selected == null || !ClientSession.currentObject(selected)) return original;
        Object square = GameAccess.call("zombie.iso.IsoObject", "getSquare", selected);
        if (square == null) return original;
        GameAccess.set("viewpoint.interact.MouseTargets", "lastSquare", null, square);
        return selected;
    }

    public static void resetPick() { pickGeneration++; latest = null; NativeObjectClick.reset(); }

    /** A transparent visibility transition still needs its surface in temporal inputs. */
    public static boolean temporalFade(SceneData scene) {
        NativeObjectState state=RENDER.get();
        if(state==null || !state.ready || state.frame.scene!=scene)return false;
        if(state.fadingSource)return true;
        for(Sample sample:state.sources.values())if(sample.alpha>0f && sample.alpha<1f)return true;
        for(int crown:state.crowns.values())if((crown>>>16&255)>0 && (crown>>>16&255)<255)return true;
        for(int i=0;i<scene.meshCount;i++)if(scene.meshFade[i*2]>0f && scene.meshFade[i*2]<1f
                && scene.meshFade[i*2+1]>1f)return true;
        float[] values = RenderAccess.modelValues(scene.models);
        for(int i=0, mc=scene.models.count();i<mc;i++)if(values[i*68+56]>0f && values[i*68+56]<1f
                && values[i*68+57]>1f)return true;
        return false;
    }

    /** Include fading solid models in VP's existing transparent pass, using its normal visibility test. */
    public static boolean fadingModel(Object pass,ModelDraws draws,int index) {
        NativeObjectState state=RENDER.get();
        if(state==null || !state.ready || !IsometricBridge.modelRendering() || index<0 || index>=draws.count())return false;
        int[] material=RenderAccess.modelMaterial(draws);
        if(material[index]>=0)return false;
        Sample source=state.models.get(indexKey(index));
        float alpha=source==null?1f:source.alpha;
        boolean outgoing=false;
        if(alpha==1f && (source==null || (source.id&0x20000000)==0)) {
            float[] values=RenderAccess.modelValues(draws);
            int at=index*68+56;
            outgoing=values[at]>0f && values[at]<1f && values[at+1]>1f;
        }
        return (alpha>0f && alpha<1f || outgoing) && RenderAccess.modelShown(pass, draws, index);
    }

    /** The stock glass selector is synthetic; scope its CPU flags instead of patching a lambda. */
    public static Object beginModelFade(Object pass) {
        NativeObjectState state=RENDER.get();
        if(state==null || !state.ready || !IsometricBridge.modelRendering())return null;
        ModelDraws draws=RenderAccess.passDraws(pass);
        int[] flags=RenderAccess.modelFlags(draws);
        int[] changed=null;int count=0;
        for(int i=0, dc=draws.count();i<dc;i++)if((flags[i]&ModelDraws.GLASS)==0 && fadingModel(pass,draws,i)) {
            if(changed==null)changed=new int[dc];
            changed[count++]=i;flags[i]|=ModelDraws.GLASS;
        }
        return changed==null?null:new Object[]{flags,changed,count};
    }

    public static void endModelFade(Object scope) {
        if(scope==null)return;
        Object[] saved=(Object[])scope;int[] flags=(int[])saved[0],changed=(int[])saved[1];
        for(int i=0;i<(Integer)saved[2];i++)flags[changed[i]]&=~ModelDraws.GLASS;
    }

    /** Submit only fading distant meshes to the existing forward draw. */
    public static Object beginMeshFade(SceneData scene,byte flags) {
        NativeObjectState state=RENDER.get();
        if(flags!=SceneData.NEAR || state==null || !state.ready || state.frame.scene!=scene
                || !IsometricBridge.modelRendering())return null;
        int[] changed=null;int count=0;
        boolean hasCrowns = !state.crowns.isEmpty();
        for(int i=0;i<scene.meshCount;i++) {
            if((scene.meshFlags[i]&(SceneData.VISIBLE|SceneData.NEAR))!=SceneData.VISIBLE)continue;
            boolean partial=scene.meshFade[i*2]>0f && scene.meshFade[i*2]<1f && scene.meshFade[i*2+1]>1f;
            Map<Integer,Sample> sources=state.meshes.get(indexKey(i));
            if(!partial && sources!=null)for(Sample sample:sources.values())
                if(sample!=null && (sample.alpha>0f && sample.alpha<1f
                        || hasCrowns && state.crowns.containsKey(sample) && (state.crowns.get(sample)>>>16&255)>0
                            && (state.crowns.get(sample)>>>16&255)<255)){partial=true;break;}
            if(!partial)continue;
            if(changed==null)changed=new int[scene.meshCount];
            changed[count++]=i;scene.meshFlags[i]|=SceneData.NEAR;
        }
        return changed==null?null:new Object[]{scene.meshFlags,changed,count};
    }

    public static void endMeshFade(Object scope) {
        if(scope==null)return;
        Object[] saved=(Object[])scope;byte[] flags=(byte[])saved[0];int[] changed=(int[])saved[1];
        for(int i=0;i<(Integer)saved[2];i++)flags[changed[i]]&=~SceneData.NEAR;
    }

    /** ModelPass.begin already binds the prepared look records for every colour pass. */
    public static void smoothModelSamplers(Object pass) {
        GlProgram glass=(GlProgram)GameAccess.field("viewpoint.render.ModelPass","glass",pass);
        GameAccess.call("viewpoint.render.LayeredLooks","samplers",null,ARGS_PROGRAM,glass);
    }

    public static void onUse(GlProgram program) {
        if (!program.has("vpIsoObjectsOn")) return;
        NativeObjectState state = RENDER.get();
        boolean enabled = state != null && state.ready && IsometricBridge.modelRendering();
        program.setInt("vpIsoObjectsOn", enabled ? 1 : 0);
        if (!enabled) return;
        if (program.has("vpIsoObjectTable")) {
            program.setInt("vpIsoObjectTable", UNIT);
            for (int kind = 0; kind < 3; kind++) {
                program.setInt(START_UNIFORMS[kind], state.starts[kind]);
                program.setInt(COUNT_UNIFORMS[kind], state.counts[kind]);
            }
        }
        if (program.has("vpIsoPickOn")) {
            program.setInt("vpIsoPickOn", state.sampling ? 1 : 0);
            program.setInt("vpIsoPickBits", state.pickBits);
            if (state.sampling) {
                int[] viewport = state.viewport; GL11.glGetIntegerv(GL11.GL_VIEWPORT, viewport);
                float scaleX=(float)viewport[2]/state.ask.screenWidth(), scaleY=(float)viewport[3]/state.ask.screenHeight();
                FrameContext context=RenderAccess.rendererFrame();
                boolean current=context.scene==state.frame.scene;
                float jitterX=current?RenderAccess.jitterX(context):0f;
                float jitterY=current?RenderAccess.jitterY(context):0f;
                state.queryScaleX=scaleX; state.queryScaleY=scaleY;
                state.queryPixelX=viewport[0]+(state.ask.x()+.5f)*scaleX-jitterX;
                state.queryPixelY=viewport[1]+viewport[3]-(state.ask.y()+.5f)*scaleY-jitterY;
                program.set("vpIsoPickScale", scaleX, scaleY);
                program.set("vpIsoPickPixel", state.queryPixelX, state.queryPixelY);
            }
        }
    }

    /** Direct handles for per-frame / per-program render-thread fields (no boxed reflection). */
    private static final class RenderAccess {
        private static final MethodHandle FRAME, JITTER_X, JITTER_Y, VALUES, FLAGS, MATERIAL, PASS_DRAWS, SHOWN;
        static {
            try {
                var lookup = MethodHandles.lookup();
                Class<?> wr = GameAccess.type("viewpoint.render.WorldRenderer");
                Field fFrame = wr.getDeclaredField("frame"); fFrame.setAccessible(true);
                FRAME = lookup.unreflectGetter(fFrame);
                Field fJx = FrameContext.class.getDeclaredField("jitterX"); fJx.setAccessible(true);
                JITTER_X = lookup.unreflectGetter(fJx);
                Field fJy = FrameContext.class.getDeclaredField("jitterY"); fJy.setAccessible(true);
                JITTER_Y = lookup.unreflectGetter(fJy);
                Field fVals = ModelDraws.class.getDeclaredField("values"); fVals.setAccessible(true);
                VALUES = lookup.unreflectGetter(fVals);
                Field fFlags = ModelDraws.class.getDeclaredField("flags"); fFlags.setAccessible(true);
                FLAGS = lookup.unreflectGetter(fFlags);
                Field fMat = ModelDraws.class.getDeclaredField("material"); fMat.setAccessible(true);
                MATERIAL = lookup.unreflectGetter(fMat);
                Class<?> mp = GameAccess.type("viewpoint.render.ModelPass");
                Field fDraws = mp.getDeclaredField("draws"); fDraws.setAccessible(true);
                PASS_DRAWS = lookup.unreflectGetter(fDraws).asType(java.lang.invoke.MethodType.methodType(ModelDraws.class, Object.class));
                var mShown = mp.getDeclaredMethod("shown", ModelDraws.class, int.class); mShown.setAccessible(true);
                SHOWN = lookup.unreflect(mShown).asType(java.lang.invoke.MethodType.methodType(boolean.class, Object.class, ModelDraws.class, int.class));
            } catch (ReflectiveOperationException e) { throw new ExceptionInInitializerError(e); }
        }
        static FrameContext rendererFrame() {
            try { return (FrameContext) FRAME.invokeExact(); }
            catch (Throwable e) { throw new IllegalStateException(e); }
        }
        static float jitterX(FrameContext ctx) {
            try { return (float) JITTER_X.invokeExact(ctx); }
            catch (Throwable e) { throw new IllegalStateException(e); }
        }
        static float jitterY(FrameContext ctx) {
            try { return (float) JITTER_Y.invokeExact(ctx); }
            catch (Throwable e) { throw new IllegalStateException(e); }
        }
        static float[] modelValues(ModelDraws d) {
            try { return (float[]) VALUES.invokeExact(d); }
            catch (Throwable e) { throw new IllegalStateException(e); }
        }
        static int[] modelFlags(ModelDraws d) {
            try { return (int[]) FLAGS.invokeExact(d); }
            catch (Throwable e) { throw new IllegalStateException(e); }
        }
        static int[] modelMaterial(ModelDraws d) {
            try { return (int[]) MATERIAL.invokeExact(d); }
            catch (Throwable e) { throw new IllegalStateException(e); }
        }
        static ModelDraws passDraws(Object pass) {
            try { return (ModelDraws) PASS_DRAWS.invokeExact(pass); }
            catch (Throwable e) { throw new IllegalStateException(e); }
        }
        static boolean modelShown(Object pass, ModelDraws d, int index) {
            try { return (boolean) SHOWN.invokeExact(pass, d, index); }
            catch (Throwable e) { throw new IllegalStateException(e); }
        }
    }

    public void endRender() {
        RENDER.remove(); ready = sampling = false;
        int active = GL11.glGetInteger(GL13.GL_ACTIVE_TEXTURE);
        GL13.glActiveTexture(GL13.GL_TEXTURE0 + UNIT);
        GL11.glBindTexture(GL31.GL_TEXTURE_BUFFER, previousTexture);
        GL33.glBindSampler(UNIT, previousSampler); GL13.glActiveTexture(active);
        int previous = GL11.glGetInteger(GL43.GL_SHADER_STORAGE_BUFFER_BINDING);
        if (previousStorage != 0 && previousSize > 0)
            GL30.glBindBufferRange(GL43.GL_SHADER_STORAGE_BUFFER, STORAGE, previousStorage, previousStart, previousSize);
        else GL30.glBindBufferBase(GL43.GL_SHADER_STORAGE_BUFFER, STORAGE, previousStorage);
        GL15.glBindBuffer(GL43.GL_SHADER_STORAGE_BUFFER, previous);
    }

    private record Sample(float alpha, int id) {}
    private boolean needed(Sample sample) { return sample != null && sample != OPAQUE && (sample.alpha != 1f || sample.id != 0 || crowns.containsKey(sample)); }
    /** Primitive scratch: kind2bits, signed first32bits, original index30bits.
     * The final index is an exact tie-breaker for the original stable sort.
     * Java payload arrays limit capacity before that index can overflow. */
    private void addRange(int kind,int first,int end,Sample sample) {
        int index=rangeCount++;
        if(index==rangeKeys.length) {
            int capacity=Math.multiplyExact(rangeKeys.length,2);
            rangeKeys=Arrays.copyOf(rangeKeys,capacity);
            rangePayload=Arrays.copyOf(rangePayload,Math.multiplyExact(capacity,3));
        }
        rangeKeys[index]=(((long)kind<<62)|((Integer.toUnsignedLong(first^Integer.MIN_VALUE))<<30)|index)^Long.MIN_VALUE;
        int at=index*3;rangePayload[at]=end;rangePayload[at+1]=Float.floatToIntBits(sample.alpha);
        rangePayload[at+2]=sample.id | crowns.getOrDefault(sample,0);
    }
    private record Pick(MousePick.Ask ask, Object object, float yaw, long time, long generation,
                        int[] pixels, List<Object> ids, BitSet assisted, int bits) {}
}
