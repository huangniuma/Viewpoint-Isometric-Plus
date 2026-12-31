package vpiso;

import java.lang.invoke.MethodHandle;
import java.lang.invoke.MethodHandles;
import java.lang.invoke.MethodType;
import java.lang.reflect.Field;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.WeakHashMap;
import viewpoint.core.Frame;
import viewpoint.render.ChunkMeshData;
import viewpoint.render.ModelDraws;
import viewpoint.render.SceneData;
import zombie.core.textures.TextureID;

/** Cached caster ranges. Colour, receiving geometry and shared VP meshes remain intact. */
public final class LightweightShadows {
    private static final int[] EMPTY = {};
    private static final String COOKER = "viewpoint.world.Cook$Cooker";
    private static final String OP = "viewpoint.world.Recipe$Op";
    private static final Map<Object, Set<Integer>> SOURCES = Collections.synchronizedMap(new WeakHashMap<>());
    private static final Map<ChunkMeshData, Selection> SELECTIONS = Collections.synchronizedMap(new WeakHashMap<>());
    private static final ThreadLocal<Builder> COOKING = new ThreadLocal<>();
    private static final ThreadLocal<SceneData> CASTING = new ThreadLocal<>();
    private record Selection(int[] vertices, int[] plants, int[] models) {}

    private static final class Handles {
        static final MethodHandle WM_RECIPE, WM_OBJECT, BATCH_FLOOR;
        static final MethodHandle OP_OBJECT, OP_KIND, OP_SOURCE, OP_FLAGS;
        static final MethodHandle COOKER_INSTANCES, COOKER_MODEL_FLOATS, COOKER_MODEL_OBJECTS;
        static final MethodHandle MESH_MODEL_RUNS, MESH_PLANT_BASE, MESH_SLOT;
        static final MethodHandle MESHES_BUCKET, MESHES_PLANT_BUCKET, MESHES_DRAWN, MESHES_SET_BUCKET_COUNT, MESHES_BY_PAGE;
        static final MethodHandle BUCKET_ADD, BUCKET_ADD_SLOTS;
        static final MethodHandle MODEL_FLAGS, MODEL_INDICES;
        static {
            try {
                var lookup = MethodHandles.lookup();
                Class<?> wm = GameAccess.type("viewpoint.world.WorldMesher");
                WM_RECIPE = staticGetter(lookup, wm, "recipe", Object.class);
                WM_OBJECT = staticGetter(lookup, wm, "object", int.class);
                Class<?> batch = GameAccess.type("viewpoint.world.Recipe$Batch");
                BATCH_FLOOR = getter(lookup, batch, "floor", boolean.class);
                Class<?> op = GameAccess.type(OP);
                OP_OBJECT = getter(lookup, op, "object", int.class);
                OP_KIND = getter(lookup, op, "kind", int.class);
                OP_SOURCE = getter(lookup, op, "source", int.class);
                OP_FLAGS = getter(lookup, op, "flags", int.class);
                Class<?> cooker = GameAccess.type(COOKER);
                COOKER_INSTANCES = getter(lookup, cooker, "instances", float[].class);
                COOKER_MODEL_FLOATS = getter(lookup, cooker, "modelFloats", int.class);
                COOKER_MODEL_OBJECTS = getter(lookup, cooker, "modelObjects", int[].class);
                MESH_MODEL_RUNS = getter(lookup, ChunkMeshData.class, "modelRuns", int[].class);
                MESH_PLANT_BASE = getter(lookup, ChunkMeshData.class, "plantBase", int.class);
                var mSlot = ChunkMeshData.class.getDeclaredMethod("slot", int.class); mSlot.setAccessible(true);
                MESH_SLOT = lookup.unreflect(mSlot).asType(MethodType.methodType(int.class, ChunkMeshData.class, int.class));
                Class<?> meshes = GameAccess.type("viewpoint.render.Meshes");
                var mBucket = meshes.getDeclaredMethod("bucket", ChunkMeshData.class, int.class, int.class); mBucket.setAccessible(true);
                MESHES_BUCKET = lookup.unreflect(mBucket).asType(MethodType.methodType(Object.class, ChunkMeshData.class, int.class, int.class));
                var mPlantBucket = meshes.getDeclaredMethod("bucket", Object.class, TextureID.class, int.class, int.class, boolean.class);
                mPlantBucket.setAccessible(true);
                MESHES_PLANT_BUCKET = lookup.unreflect(mPlantBucket).asType(MethodType.methodType(Object.class, Object.class, TextureID.class, int.class, int.class, boolean.class));
                var mDrawn = meshes.getDeclaredMethod("drawn", SceneData.class, int.class, byte.class, int.class); mDrawn.setAccessible(true);
                MESHES_DRAWN = lookup.unreflect(mDrawn).asType(MethodType.methodType(boolean.class, SceneData.class, int.class, byte.class, int.class));
                Field fCount = meshes.getDeclaredField("bucketCount"); fCount.setAccessible(true);
                MESHES_SET_BUCKET_COUNT = lookup.unreflectSetter(fCount).asType(MethodType.methodType(void.class, int.class));
                MESHES_BY_PAGE = staticGetter(lookup, meshes, "byPage", Map.class);
                Class<?> bucket = GameAccess.type("viewpoint.render.Meshes$Bucket");
                var mAdd = bucket.getDeclaredMethod("add", int.class, int.class, int.class); mAdd.setAccessible(true);
                BUCKET_ADD = lookup.unreflect(mAdd).asType(MethodType.methodType(void.class, Object.class, int.class, int.class, int.class));
                var mAddSlots = bucket.getDeclaredMethod("addSlots", int.class, int.class, int.class); mAddSlots.setAccessible(true);
                BUCKET_ADD_SLOTS = lookup.unreflect(mAddSlots).asType(MethodType.methodType(void.class, Object.class, int.class, int.class, int.class));
                MODEL_FLAGS = getter(lookup, ModelDraws.class, "flags", int[].class);
                var mIdx = ModelDraws.class.getDeclaredMethod("indices", int.class); mIdx.setAccessible(true);
                MODEL_INDICES = lookup.unreflect(mIdx).asType(MethodType.methodType(void.class, ModelDraws.class, int.class));
            } catch (ReflectiveOperationException e) { throw new ExceptionInInitializerError(e); }
        }
        private static MethodHandle getter(MethodHandles.Lookup lookup, Class<?> cls, String name, Class<?> ret)
                throws ReflectiveOperationException {
            Field f = cls.getDeclaredField(name); f.setAccessible(true);
            return lookup.unreflectGetter(f).asType(MethodType.methodType(ret, Object.class));
        }
        private static MethodHandle staticGetter(MethodHandles.Lookup lookup, Class<?> cls, String name, Class<?> ret)
                throws ReflectiveOperationException {
            Field f = cls.getDeclaredField(name); f.setAccessible(true);
            return lookup.unreflectGetter(f).asType(MethodType.methodType(ret));
        }
    }

    public static boolean buildingType(String type) {
        return type.equals("wall") || type.startsWith("stairs") || type.startsWith("door")
                || type.startsWith("window") || type.startsWith("WestRoof");
    }

    public static boolean building(Object object) {
        if (object == null) return false;
        if (object instanceof zombie.iso.objects.IsoDoor || object instanceof zombie.iso.objects.IsoWindow) return true;
        if (!(object instanceof zombie.iso.IsoObject iso)) return false;
        var sprite = iso.getSprite();
        if (sprite == null) return false;
        if (sprite.solidfloor) return true;
        var spriteType = sprite.getType();
        return buildingType(String.valueOf(spriteType));
    }

    /** Gather thread: retain integer ownership only, never a live world object. */
    public static void source(Object object) {
        if (!(object instanceof zombie.iso.objects.IsoTree) && !building(object)) return;
        try {
            Object recipe = Handles.WM_RECIPE.invokeExact();
            int owner = (int) Handles.WM_OBJECT.invokeExact();
            if (recipe != null && owner >= 0) synchronized (SOURCES) {
                SOURCES.computeIfAbsent(recipe, k -> new HashSet<>()).add(NativeObjectState.ownerKey(owner));
            }
        } catch (Throwable e) { throw new IllegalStateException(e); }
    }

    public static Builder begin(Object recipe) {
        Builder previous = COOKING.get();
        Set<Integer> owners;
        synchronized (SOURCES) { owners = Set.copyOf(SOURCES.getOrDefault(recipe, Set.of())); }
        COOKING.set(new Builder(owners));
        return previous;
    }
    public static void finish(Object cooker, ChunkMeshData mesh, Builder previous) {
        try {
            Builder builder = COOKING.get();
            if (builder != null && mesh != null) {
                float[] data = (float[]) Handles.COOKER_INSTANCES.invokeExact(cooker);
                int count = ((int) Handles.COOKER_MODEL_FLOATS.invokeExact(cooker)) / 14;
                int[] objects = (int[]) Handles.COOKER_MODEL_OBJECTS.invokeExact(cooker);
                int[] runs = (int[]) Handles.MESH_MODEL_RUNS.invokeExact((Object) mesh);
                IntBuf models = builder.models;
                if (runs != null) for (int r = 0; r < runs.length; r += 3) {
                    int end = runs[r + 1] + runs[r + 2], start = -1;
                    for (int i = runs[r + 1]; i <= end; i++) {
                        boolean keep = i < end && i < count && ((objects != null && !builder.owners.isEmpty()
                                && builder.owners.contains(NativeObjectState.ownerKey(objects[i])))
                                || (Float.floatToRawIntBits(data[i * 14 + 6]) & (TreeModelScope.TREE | 16384 | 32768)) != 0);
                        if (keep && start < 0) start = i;
                        if (!keep && start >= 0) { models.addRange(runs[r], start, i - start); start = -1; }
                    }
                }
                SELECTIONS.put(mesh, new Selection(builder.vertices.toArray(), builder.plants.toArray(), models.toArray()));
            }
        } catch (Throwable e) {
            if (e instanceof RuntimeException re) throw re;
            if (e instanceof Error err) throw err;
            throw new IllegalStateException(e);
        } finally { if (previous == null) COOKING.remove(); else COOKING.set(previous); }
    }
    public static void page(Object batch, int page) {
        Builder builder = COOKING.get();
        if (builder != null) {
            builder.page = page;
            try { builder.floor = (boolean) Handles.BATCH_FLOOR.invokeExact(batch); }
            catch (Throwable e) { throw new IllegalStateException(e); }
        }
    }
    public static void operation(Object op) {
        Builder builder = COOKING.get();
        if (builder == null) return;
        if (builder.floor) { builder.keep = true; return; }
        try {
            int kind = (int) Handles.OP_KIND.invokeExact(op);
            int src = (int) Handles.OP_SOURCE.invokeExact(op);
            int flags = (int) Handles.OP_FLAGS.invokeExact(op);
            builder.keep = structural(kind, src, flags)
                    || (!builder.owners.isEmpty() && builder.owners.contains(NativeObjectState.ownerKey((int) Handles.OP_OBJECT.invokeExact(op))));
        } catch (Throwable e) { throw new IllegalStateException(e); }
    }
    public static boolean structural(int kind, int source, int flags) {
        // Actual Recipe operation kinds and MeshSources; CROPS/PLANTS/OBJECTS stay excluded.
        return kind == 6 || kind == 7 || kind == 8 || kind == 9
                || source == 1 || source == 2 || source == 3 || source == 5 || source == 6 || source == 7 || source == 12
                || (flags & (16384 | 32768)) != 0;
    }
    public static void vertices(int first, int end) {
        Builder builder = COOKING.get();
        if (builder != null && builder.keep) builder.vertices.addRange(builder.page, first, end - first);
    }
    public static void plant(Object op, int first, int end) {
        Builder builder = COOKING.get();
        if (builder == null) return;
        try {
            if ((((int) Handles.OP_FLAGS.invokeExact(op)) & TreeModelScope.TREE) != 0
                    || (!builder.owners.isEmpty() && builder.owners.contains(NativeObjectState.ownerKey((int) Handles.OP_OBJECT.invokeExact(op)))))
                builder.plants.addRange(builder.page, first / 14, (end - first) / 14);
        } catch (Throwable e) { throw new IllegalStateException(e); }
    }

    /** Render thread: scope only the real shadow maps, never the receiver pass (also mask 2). */
    public static SceneData enter(SceneData scene, IsometricEffects effects) {
        SceneData previous = CASTING.get();
        if (effects != null && effects.lightweightShadows() && IsometricBridge.renderFrame() != null
                && IsometricBridge.renderFrame().scene == scene) CASTING.set(scene);
        else CASTING.remove();
        return previous;
    }
    public static void restore(SceneData previous) { if (previous == null) CASTING.remove(); else CASTING.set(previous); }
    public static SceneData forMask(byte mask) {
        SceneData previous = CASTING.get();
        // Local maps use lamp bit128, spot cone bit32, or VISIBLE|SNOW (65).
        if ((mask & (SceneData.CASTS_SHADOW | SceneData.CASTS_MID | SceneData.CASTS_FAR)) == 0
                && mask != (byte)128 && mask != 32 && mask != 65) CASTING.remove();
        return previous;
    }
    public static boolean active(SceneData scene) { return CASTING.get() == scene && scene != null; }
    public static boolean active() { return CASTING.get() != null; }

    public static boolean collect(SceneData scene, int index) {
        if (!active(scene)) return false;
        ChunkMeshData mesh = scene.meshes[index];
        Selection selection = SELECTIONS.get(mesh);
        if (selection != null) {
            int[] verts = selection.vertices;
            for (int r = 0; r < verts.length; r += 3)
                submit(mesh, index, verts[r], verts[r + 1], verts[r + 2]);
        } else for (int page = 0; page < mesh.first.length; page++) {
            // External mesh providers can still identify their physical architectural pages.
            if (page == mesh.floorPage || mesh.ceilingGroups != null && mesh.ceilingGroups[page] >= 0
                    || mesh.wallPages != null && mesh.wallPages[page] >= 0)
                submit(mesh, index, page, mesh.first[page], mesh.count[page]);
        }
        return true;
    }
    private static void submit(ChunkMeshData mesh, int index, int page, int first, int count) {
        if (count <= 0) return;
        try {
            Object bucket = Handles.MESHES_BUCKET.invokeExact(mesh, index, page);
            if (bucket != null) Handles.BUCKET_ADD.invokeExact(bucket, count, mesh.arenaFirst + first, index);
        } catch (Throwable e) { throw new IllegalStateException(e); }
    }
    public static boolean plants(SceneData scene, byte mask, int layer) {
        if (!active(scene)) return false;
        try {
            Handles.MESHES_SET_BUCKET_COUNT.invokeExact(0);
            ((Map<?, ?>) Handles.MESHES_BY_PAGE.invokeExact()).clear();
            for (int index = 0; index < scene.meshCount; index++) {
                if (!(boolean) Handles.MESHES_DRAWN.invokeExact(scene, index, mask, layer)) continue;
                ChunkMeshData mesh = scene.meshes[index];
                Selection selection = SELECTIONS.get(mesh);
                if (selection == null) continue;
                int[] plants = selection.plants;
                if (plants.length == 0) continue;
                int base = (int) Handles.MESH_PLANT_BASE.invokeExact((Object) mesh);
                for (int r = 0; r < plants.length; r += 3) {
                    TextureID page = mesh.pages[plants[r]];
                    int slot = (int) Handles.MESH_SLOT.invokeExact(mesh, base + plants[r + 1]);
                    Object bucket = Handles.MESHES_PLANT_BUCKET.invokeExact((Object) page, page, 0, 0, false);
                    Handles.BUCKET_ADD_SLOTS.invokeExact(bucket, plants[r + 2] * 6, slot * 6, index);
                }
            }
            return true;
        } catch (Throwable e) { throw new IllegalStateException(e); }
    }
    public static int[] models(ChunkMeshData mesh) {
        Selection selection = SELECTIONS.get(mesh);
        return selection == null ? EMPTY : selection.models;
    }

    /** Models.own contains rigid furniture, building parts and world inventory items only.
     * Characters/animals and vehicles keep their original independent capture paths. */
    public static void objectModels(Frame frame, Object object, Object item, int first) {
        if (first < 0 || !IsometricControls.effects().lightweightShadows() || building(object) || item != null) return;
        ModelDraws draws = frame.scene.models;
        try {
            int[] flags = (int[]) Handles.MODEL_FLAGS.invokeExact((Object) draws);
            for (int i = first, dc = draws.count(); i < dc; i++) {
                flags[i] &= ~ModelDraws.SHADOW;
                Handles.MODEL_INDICES.invokeExact(draws, i);
            }
        } catch (Throwable e) { throw new IllegalStateException(e); }
    }

    private static final class IntBuf {
        private int[] data = EMPTY;
        private int size;
        void addRange(int page, int first, int count) {
            if (count <= 0) return;
            if (size >= 3 && data[size - 3] == page && data[size - 2] + data[size - 1] == first) {
                data[size - 1] += count;
                return;
            }
            if (size + 3 > data.length) data = Arrays.copyOf(data, Math.max(24, data.length * 2));
            data[size++] = page;
            data[size++] = first;
            data[size++] = count;
        }
        int[] toArray() { return size == 0 ? EMPTY : Arrays.copyOf(data, size); }
    }

    public static final class Builder {
        final Set<Integer> owners;
        final IntBuf vertices = new IntBuf(), plants = new IntBuf(), models = new IntBuf();
        int page;
        boolean floor, keep;
        Builder(Set<Integer> owners) { this.owners = owners; }
    }
    private LightweightShadows() {}
}
