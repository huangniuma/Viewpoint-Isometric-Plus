package vpiso;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.lang.invoke.MethodHandle;
import java.lang.invoke.MethodHandles;
import java.lang.invoke.MethodType;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.WeakHashMap;

import viewpoint.core.Frame;
import viewpoint.render.ChunkMeshData;
import viewpoint.render.ModelDraws;
import viewpoint.render.SceneData;
import zombie.iso.IsoGridSquare;
import zombie.iso.IsoObject;
import zombie.iso.fboRenderChunk.ObjectRenderInfo;
import zombie.iso.fboRenderChunk.ObjectRenderLayer;

/** Builds this frame's main-view draw list from the game's current cutaway state. */
public final class IsometricVisibility {
    private static final int MAIN_VIEW_FLAGS = SceneData.VISIBLE | SceneData.NEAR;
    private static final int SHADOW_FLAGS = SceneData.CASTS_SHADOW | SceneData.CASTS_MID | SceneData.CASTS_FAR;
    private static final Class<?>[] ARGS_COLLECT_OBJECT = { SceneData.class, int.class, long.class, int.class };
    private static final Map<SceneData, Map<Integer, Set<Integer>>> PACKED_HIDDEN =
            Collections.synchronizedMap(new WeakHashMap<>());
    private static final ThreadLocal<Boolean> PACKED_COLOUR = ThreadLocal.withInitial(() -> false);
    private static final ThreadLocal<CaptureQueries> QUERIES = new ThreadLocal<>();
    private static final ThreadLocal<ApplyScratch> APPLY_SCRATCH = ThreadLocal.withInitial(ApplyScratch::new);

    private static final class ApplyScratch {
        final ChunkCache chunk = new ChunkCache();
        final LongKeySet seenChunks = new LongKeySet();
        final LongKeySet sharedChunks = new LongKeySet();
        final LongKeySet touchedChunks = new LongKeySet();
        void clear() {
            chunk.clearRefs();
            seenChunks.clear();
            sharedChunks.clear();
            touchedChunks.clear();
        }
    }

    /** Compact open-addressed set of non-zero packed (chunkX, chunkY, level) keys. */
    private static final class LongKeySet {
        private long[] table = new long[128];
        private int count;
        void clear() {
            if (count != 0) { Arrays.fill(table, 0L); count = 0; }
        }
        boolean add(long key) {
            if (count * 2 >= table.length) rehash(table.length * 2);
            int mask = table.length - 1;
            int slot = mix(key) & mask;
            while (true) {
                long cur = table[slot];
                if (cur == key) return false;
                if (cur == 0L) { table[slot] = key; count++; return true; }
                slot = (slot + 1) & mask;
            }
        }
        boolean contains(long key) {
            if (count == 0) return false;
            int mask = table.length - 1;
            int slot = mix(key) & mask;
            while (true) {
                long cur = table[slot];
                if (cur == key) return true;
                if (cur == 0L) return false;
                slot = (slot + 1) & mask;
            }
        }
        private void rehash(int nextSize) {
            long[] next = new long[nextSize];
            int mask = nextSize - 1;
            for (long key : table) {
                if (key == 0L) continue;
                int slot = mix(key) & mask;
                while (next[slot] != 0L) slot = (slot + 1) & mask;
                next[slot] = key;
            }
            table = next;
        }
        private static int mix(long z) {
            z ^= z >>> 33;
            z *= 0xff51afd7ed558ccdL;
            z ^= z >>> 33;
            return (int) z;
        }
    }

    private static long chunkKey(int x, int y, int level) {
        long cx = (x >> 3) & 0x3FFFFFFL;
        long cy = (y >> 3) & 0x3FFFFFFL;
        long cz = (level + 1024) & 0x7FFL;
        return (cx << 38) | (cy << 12) | (cz << 1) | 1L;
    }

    /** L1-resident scratch shared between NativeObjectState.mesh and readMasks on one chunk. */
    static final class ChunkCache {
        final IsoGridSquare[] squares = new IsoGridSquare[64];
        final byte[] tileRule = new byte[64]; // 0=unset, 1=hidden(-1), 2=visible(0), 3=forced(1)
        final long[] tileClassified = new long[64];
        final long[] tileAllowed = new long[64];
        int baseX, baseY, level;
        boolean loadedDirect;
        long loadedMask;
        boolean unique;
        long visibleSquares;
        Set<Integer> hiddenObjects;

        void reset(int x, int y, int z, boolean uniqueChunk, Object cell, boolean localCell) {
            baseX = x; baseY = y; level = z; unique = uniqueChunk;
            loadedDirect = false;
            loadedMask = 0L;
            Arrays.fill(tileRule, (byte) 0);
            Arrays.fill(tileClassified, 0L);
            Arrays.fill(tileAllowed, 0L);
            if (localCell && (x & 7) == 0 && (y & 7) == 0) {
                zombie.iso.IsoCell world = (zombie.iso.IsoCell) cell;
                var chunk = world.getChunkForGridSquare(x, y, z);
                if (chunk == null) {
                    Arrays.fill(squares, null);
                    loadedDirect = true;
                } else if (chunk.loaded && chunk.wx == (x >> 3) && chunk.wy == (y >> 3)) {
                    if (z < chunk.minLevel || z > chunk.maxLevel) {
                        Arrays.fill(squares, null);
                    } else {
                        System.arraycopy(chunk.squares[chunk.squaresIndexOfLevel(z)], 0, squares, 0, 64);
                    }
                    loadedDirect = true;
                }
            }
        }

        IsoGridSquare square(int tile, Object cell) {
            if (loadedDirect) return squares[tile];
            long bit = 1L << tile;
            if ((loadedMask & bit) != 0L) return squares[tile];
            IsoGridSquare sq = (IsoGridSquare) readSquare(BindingsHolder.API, cell,
                    baseX + (tile & 7), baseY + (tile >>> 3), level);
            squares[tile] = sq;
            loadedMask |= bit;
            return sq;
        }

        void clearRefs() {
            Arrays.fill(squares, null);
            loadedDirect = false;
            loadedMask = 0L;
            unique = false;
            hiddenObjects = null;
        }
    }

    // Owned by one drawer, used only between the native prepass and frame submission.
    // No visibility decision survives a capture, player change or square replacement.
    static final class CaptureQueries {
        final IdentityHashMap<Object, SquareDecision> squares = new IdentityHashMap<>();
        // The common allowed, unforced player-zero decision needs only the
        // square reference itself. Other cases carry the full record.
        final IdentityHashMap<Object, Object> objects = new IdentityHashMap<>();
        ObjectDecision last;
        Object lastSquare;
        SquareDecision lastRule;
        void clear() {
            if (!squares.isEmpty()) squares.clear();
            if (!objects.isEmpty()) objects.clear();
            last = null;
            lastSquare = null;
            lastRule = null;
        }
    }
    private record SquareDecision(int player, int rule) {}
    private static final SquareDecision[] LOCAL_RULES = {
            new SquareDecision(0, -1), new SquareDecision(0, 0), new SquareDecision(0, 1) };
    private record ObjectDecision(Object square, int player, boolean forced, boolean allowed) {}

    static void beginCapture(CaptureQueries queries) { queries.clear(); QUERIES.set(queries); }
    static void endCapture() {
        CaptureQueries queries = QUERIES.get();
        if (queries != null) queries.clear();
        QUERIES.remove();
    }

    private IsometricVisibility() {}

    /** Apply the same native floor decision to independent objects, including static doors. */
    public static void applyModels(Frame frame, Object square, Object object, int first) {
        if (first < 0 || square == null || !Main.compatible) return;
        ModelDraws models = frame.scene.models;
        if (first >= models.count()) return;
        if (((IsoGridSquare) square).getZ() < (int) Math.floor(PoolPitNativeView.height(frame.camZ) + .0001f)) {
            NativeObjectState.model(frame, object, first, 1f);
            return;
        }
        float alpha = objectAlpha(frame, square, object, 0);
        NativeObjectState.model(frame, object, first, alpha);
        // This bridge captures only local player zero, after NativeIsoState.refresh.
        if (alpha > 0f) return;
        Bindings api = BindingsHolder.API;
        int[] flags = api.modelFlags(models);
        for (int i = first; i < models.count(); i++) {
            flags[i] &= ~ModelDraws.COLOUR;
            api.modelIndices(models, i);
        }
    }

    /**
     * Call after captureWorld, before submitting the frame to the render thread.
     * The caller must disable VP's perspective room/portal culling for this capture.
     * NativeIsoState must already have refreshed the original view rules. Only this frame is
     * changed, not cached VP meshes. Camera-hidden structures still block physical light.
     */
    public static void apply(Frame frame, Object cell, int playerIndex) {
        Bindings api = BindingsHolder.API;
        Object cutaways = zombie.iso.fboRenderChunk.FBORenderCutaways.getInstance();
        SceneData scene = frame.scene;
        int playerLevel = (int) Math.floor(PoolPitNativeView.height(frame.camZ) + 0.0001f);
        Map<ChunkLevel, Masks> masks = null;
        Map<Integer, Set<Integer>> packedHidden = new HashMap<>();
        PACKED_HIDDEN.put(scene, packedHidden);

        NativeObjectState state = NativeObjectState.currentCapture();
        CaptureQueries queries = QUERIES.get();
        boolean localCell = cell instanceof zombie.iso.IsoCell world
                && world.getClass() == zombie.iso.IsoCell.class
                && zombie.characters.IsoPlayer.numPlayers == 1
                && !zombie.network.GameServer.server
                && !zombie.network.GameClient.client;
        boolean canUseChunkCache = queries != null && state != null && state.frame == frame;
        boolean canUseUnique = canUseChunkCache && !ReflectionVisibility.hasSources();
        ApplyScratch scratch = canUseChunkCache ? APPLY_SCRATCH.get() : null;
        if (canUseUnique) {
            scratch.seenChunks.clear();
            scratch.sharedChunks.clear();
            scratch.touchedChunks.clear();
            // Mark any chunk already touched before apply() (e.g. by applyModels) or referenced by scene.models.
            for (Object sq : queries.squares.keySet()) markSquareChunk(scratch.touchedChunks, sq);
            for (Object obj : queries.objects.keySet()) markObjectChunk(scratch.touchedChunks, obj);
            for (Object obj : state.sources.keySet()) markObjectChunk(scratch.touchedChunks, obj);
            for (int i = 0, mc = scene.models.count(); i < mc; i++) markObjectChunk(scratch.touchedChunks, scene.models.key(i));
            // Detect duplicate or unaligned (overlapping) visible chunk levels in this scene.
            for (int i = 0; i < scene.meshCount; i++) {
                if ((scene.meshFlags[i] & MAIN_VIEW_FLAGS) == 0) continue;
                ChunkMeshData m = scene.meshes[i];
                if (m.level < playerLevel) continue;
                int bx = Math.round(frame.camX - scene.meshOffsets[i * 3]);
                int by = Math.round(frame.camY - scene.meshOffsets[i * 3 + 2]);
                if ((bx & 7) != 0 || (by & 7) != 0) {
                    scratch.sharedChunks.add(chunkKey(bx, by, m.level));
                    scratch.sharedChunks.add(chunkKey(bx + 7, by, m.level));
                    scratch.sharedChunks.add(chunkKey(bx, by + 7, m.level));
                    scratch.sharedChunks.add(chunkKey(bx + 7, by + 7, m.level));
                } else {
                    long ck = chunkKey(bx, by, m.level);
                    if (!scratch.seenChunks.add(ck)) scratch.sharedChunks.add(ck);
                }
            }
        }

        // Perspective room plans are replaced for this owned Frame only.
        scene.planEntries = 0;
        try {
            for (int index = 0; index < scene.meshCount; index++) {
                scene.meshPlan[index] = -1;
                scene.meshPlanLength[index] = 0;
                scene.meshModelSquares[index] = -1L;
                if ((scene.meshFlags[index] & (MAIN_VIEW_FLAGS | SHADOW_FLAGS)) == 0) {
                    continue;
                }

                ChunkMeshData mesh = scene.meshes[index];
                if (!IsometricBridge.inView(scene.meshOffsets[index * 3] - 4f,
                        scene.meshOffsets[index * 3 + 1] + (mesh.level + .5f) * 2.4494896f,
                        scene.meshOffsets[index * 3 + 2] - 4f)) {
                    scene.meshFlags[index] &= (byte) ~MAIN_VIEW_FLAGS;
                }
                if ((scene.meshFlags[index] & MAIN_VIEW_FLAGS) == 0) {
                    continue;
                }
                // VP vertices use (-worldX, up, -worldY), relative to frame.cam*.
                int baseX = Math.round(frame.camX - scene.meshOffsets[index * 3]);
                int baseY = Math.round(frame.camY - scene.meshOffsets[index * 3 + 2]);
                if (mesh.level < playerLevel) continue;

                long visibleSquares;
                Set<Integer> visibleHidden;
                if (canUseChunkCache) {
                    boolean unique = canUseUnique && (baseX & 7) == 0 && (baseY & 7) == 0
                            && !scratch.sharedChunks.contains(chunkKey(baseX, baseY, mesh.level))
                            && !scratch.touchedChunks.contains(chunkKey(baseX, baseY, mesh.level));
                    ChunkCache cache = scratch.chunk;
                    cache.reset(baseX, baseY, mesh.level, unique, cell, localCell);
                    NativeObjectState.mesh(frame, cell, index, baseX, baseY, playerIndex, cache);
                    if (unique) {
                        readMasksIntoCache(api, cutaways, cell, playerIndex, cache, state);
                        visibleSquares = cache.visibleSquares;
                        visibleHidden = cache.hiddenObjects;
                    } else {
                        if (masks == null) masks = new HashMap<>();
                        ChunkLevel key = new ChunkLevel(baseX, baseY, mesh.level);
                        Masks visible = masks.get(key);
                        if (visible == null) {
                            readMasksIntoCache(api, cutaways, cell, playerIndex, cache, state);
                            visible = new Masks(cache.visibleSquares, cache.hiddenObjects);
                            masks.put(key, visible);
                        }
                        visibleSquares = visible.squares;
                        visibleHidden = visible.hiddenObjects;
                    }
                    cache.clearRefs();
                } else {
                    NativeObjectState.mesh(frame, cell, index, baseX, baseY, playerIndex);
                    if (masks == null) masks = new HashMap<>();
                    ChunkLevel key = new ChunkLevel(baseX, baseY, mesh.level);
                    Masks visible = masks.get(key);
                    if (visible == null) {
                        visible = readMasks(api, cutaways, cell, playerIndex, key);
                        masks.put(key, visible);
                    }
                    visibleSquares = visible.squares;
                    visibleHidden = visible.hiddenObjects;
                }
                scene.meshModelSquares[index] = visibleSquares;
                Set<Integer> hiddenPacked = visibleHidden;
                // If every tile is visible there are no packed-only exclusions.
                // Keep the per-object hidden set, including partially cut walls.
                int[] modelObjects = visibleSquares == -1L ? null : NativeObjectState.MeshSlots.modelObjects(mesh);
                if (modelObjects != null) {
                    HiddenOwners hiddenCopy = null;
                    for (int object : modelObjects) {
                        // VP keeps a wall model if either side of its edge is visible. A native
                        // hidden source object must not reappear through its exterior neighbour.
                        if (object >= 0 && (object >>> 16) < 64
                                && (visibleSquares & (1L << (object >>> 16))) == 0) {
                            // The draw plan must never see extra packed-only exclusions.
                            if (hiddenCopy == null) {
                                hiddenCopy = new HiddenOwners(hiddenPacked);
                                hiddenPacked = hiddenCopy;
                            }
                            hiddenCopy.addKey(object);
                        }
                    }
                }
                if (!hiddenPacked.isEmpty()) packedHidden.put(index, hiddenPacked);

                if (visibleSquares == 0L) {
                    scene.meshFlags[index] &= (byte) ~MAIN_VIEW_FLAGS;
                    continue;
                }
                if (visibleSquares == -1L && visibleHidden.isEmpty()) {
                    continue;
                }
                makePlan(scene, index, mesh, visibleSquares, visibleHidden);
            }
        } finally {
            if (scratch != null) scratch.clear();
        }
    }

    private static void markSquareChunk(LongKeySet set, Object sq) {
        if (sq instanceof IsoGridSquare s) set.add(chunkKey(s.x, s.y, s.z));
    }

    private static void markObjectChunk(LongKeySet set, Object obj) {
        if (obj instanceof IsoObject io) {
            IsoGridSquare s = io.getSquare();
            if (s != null) set.add(chunkKey(s.x, s.y, s.z));
        }
    }

    public static boolean enterPacked(boolean planned) {
        boolean previous = PACKED_COLOUR.get();
        PACKED_COLOUR.set(planned);
        return previous;
    }

    public static void leavePacked(boolean previous) { PACKED_COLOUR.set(previous); }

    /** Capture an optional overlay's native source decision on the game thread. */
    public static float objectAlpha(Frame frame, Object square, Object object, int player) {
        if (square == null) return 0f;
        Bindings api = BindingsHolder.API;
        Object cutaways = zombie.iso.fboRenderChunk.FBORenderCutaways.getInstance();
        int rule = squareRule(api, cutaways, player, square);
        if (rule < 0 || !allowObject(api, square, object, player, rule == 1)) return 0f;
        if (object == null) return 1f;
        float recorded = NativeObjectState.classifiedAlpha(object);
        if (!Float.isNaN(recorded)) return recorded;
        ObjectRenderInfo info = ((IsoObject) object).getRenderInfo(player);
        float alpha = objectTargetAlpha((IsoObject) object, player, info.targetAlpha);
        alpha = Float.isFinite(alpha) ? Math.max(0f, Math.min(1f, alpha)) : 0f;
        return NativeObjectState.alpha(object, player, alpha);
    }

    /** Fast in-chunk path used by NativeObjectState.mesh inside apply(). */
    static float objectAlphaInChunk(Frame frame, IsoGridSquare square, Object object, int player,
                                    ChunkCache cache, int tile, int objIdx, NativeObjectState state) {
        if (square == null) return 0f;
        Bindings api = BindingsHolder.API;
        Object cutaways = zombie.iso.fboRenderChunk.FBORenderCutaways.getInstance();
        int rule = squareRuleInChunk(api, cutaways, player, square, cache, tile);
        if (rule < 0) return 0f;
        boolean allowed = allowObjectInChunk(api, square, object, player, rule == 1, cache, tile, objIdx, state);
        if (!allowed) return 0f;
        if (object == null) return 1f;
        float recorded = NativeObjectState.classifiedAlpha(object);
        if (!Float.isNaN(recorded)) return recorded;
        ObjectRenderInfo info = ((IsoObject) object).getRenderInfo(player);
        float alpha = objectTargetAlpha((IsoObject) object, player, info.targetAlpha);
        alpha = Float.isFinite(alpha) ? Math.max(0f, Math.min(1f, alpha)) : 0f;
        return cache.unique && objIdx < 64 && !(object instanceof zombie.iso.objects.IsoTree)
                ? state.stepUniqueAlpha((IsoObject) object, player, alpha)
                : NativeObjectState.alpha(object, player, alpha);
    }

    /** Use VP's exact object-instance collector only for mixed upper-square colour draws. */
    public static boolean collectPacked(SceneData scene, int index, long squares) {
        if (!Main.compatible || !PACKED_COLOUR.get()) return false;
        Map<Integer, Set<Integer>> byMesh = PACKED_HIDDEN.get(scene);
        Set<Integer> hidden = byMesh == null ? null : byMesh.get(index);
        if (hidden == null) return false;
        if (squares == 0L) return true;
        int[] objects = NativeObjectState.MeshSlots.modelObjects(scene.meshes[index]);
        if (objects == null) return false;
        Set<Integer> owners = new LinkedHashSet<>();
        HiddenOwners ho = hidden instanceof HiddenOwners h ? h : null;
        for (int object : objects) {
            if (ho != null ? !ho.containsKey(object) : !hidden.contains(NativeObjectState.ownerKey(object)))
                owners.add(NativeObjectState.ownerKey(object));
        }
        for (int owner : owners) GameAccess.call("viewpoint.render.PackDraws", "collectObject", null,
                ARGS_COLLECT_OBJECT, scene, index, squares, owner);
        return true;
    }

    private static void readMasksIntoCache(Bindings api, Object cutaways, Object cell,
                                           int playerIndex, ChunkCache cache, NativeObjectState state) {
        long squares = 0L;
        HiddenOwners hiddenObjects = null;
        for (int square = 0; square < 64; square++) {
            IsoGridSquare nativeSquare = cache.square(square, cell);
            if (nativeSquare == null) continue;
            int rule = squareRuleInChunk(api, cutaways, playerIndex, nativeSquare, cache, square);
            if (rule < 0) continue;
            squares |= 1L << square;
            List<IsoObject> objects = nativeSquare.getObjects();
            for (int i = 0, n = objects.size(); i < n; i++) {
                if (allowObjectInChunk(api, nativeSquare, objects.get(i), playerIndex, rule == 1, cache, square, i, state))
                    continue;
                if (hiddenObjects == null) hiddenObjects = new HiddenOwners();
                hiddenObjects.addKey(square << 16 | i);
            }
        }
        cache.visibleSquares = squares;
        cache.hiddenObjects = hiddenObjects == null ? Collections.emptySet() : hiddenObjects;
    }

    private static int squareRuleInChunk(Bindings api, Object cutaways, int player,
                                         IsoGridSquare square, ChunkCache cache, int tile) {
        byte cached = cache.tileRule[tile];
        if (cached != 0) return cached - 2;
        int rule = cache.unique
                ? (!readShouldRender(api, cutaways, player, square) ? -1
                        : readForced(api, cutaways, player, square) ? 1 : 0)
                : squareRule(api, cutaways, player, square);
        cache.tileRule[tile] = (byte) (rule + 2);
        return rule;
    }

    private static boolean allowObjectInChunk(Bindings api, IsoGridSquare square, Object object, int player,
                                              boolean forced, ChunkCache cache, int tile, int objIdx,
                                              NativeObjectState state) {
        if (objIdx < 64) {
            long bit = 1L << objIdx;
            if ((cache.tileClassified[tile] & bit) != 0L)
                return (cache.tileAllowed[tile] & bit) != 0L;
            boolean allowed = cache.unique
                    ? classifyObjectUnique(api, square, object, player, forced, state)
                    : allowObject(api, square, object, player, forced);
            cache.tileClassified[tile] |= bit;
            if (allowed) cache.tileAllowed[tile] |= bit;
            return allowed;
        }
        return allowObject(api, square, object, player, forced);
    }

    private static boolean classifyObjectUnique(Bindings api, Object square, Object object, int player,
                                                boolean forced, NativeObjectState state) {
        if (object == null) return true;
        IsoObject nativeObject = (IsoObject) object;
        if (nativeObject.getSquare() == null) return true;
        Object renderer = zombie.iso.fboRenderChunk.FBORenderCell.instance;
        try { api.objectInfoHandle.invokeExact(renderer, player, square, object); }
        catch (Throwable error) { throw new IllegalStateException("Native cutaway query failed: " + api.objectInfo.getName(), error); }
        ObjectRenderInfo info = nativeObject.getRenderInfo(player);
        ObjectRenderLayer layer = info.layer;
        if (layer == ObjectRenderLayer.None) return false;
        float target = objectTargetAlpha(nativeObject, player, info.targetAlpha);
        float alpha = object instanceof zombie.iso.objects.IsoTree
                ? NativeObjectState.alpha(object, player, target)
                : state.stepUniqueAlpha(nativeObject, player, target);
        if (alpha <= 0f) return false;
        if (!forced || layer != ObjectRenderLayer.MinusFloor) return true;
        var grid = nativeObject.getSpriteGrid();
        return grid != null && grid.getLevels() != 1;
    }

    private static Masks readMasks(Bindings api, Object cutaways, Object cell,
                                   int playerIndex, ChunkLevel key) {
        long squares = 0L;
        HiddenOwners hiddenObjects = null;
        for (int square = 0; square < 64; square++) {
            Object nativeSquare = readSquare(api, cell,
                    key.x + (square & 7), key.y + (square >>> 3), key.level);
            long bit = 1L << square;
            // Above the player, a missing square is not a visible building square.
            // This also covers roof faces VP emits into otherwise empty squares.
            if (nativeSquare == null) continue;
            int rule = squareRule(api, cutaways, playerIndex, nativeSquare);
            if (rule < 0) continue;
            squares |= bit;
            List<?> objects = ((IsoGridSquare) nativeSquare).getObjects();
            for (int i = 0, n = objects.size(); i < n; i++) {
                if (allowObject(api, nativeSquare, objects.get(i), playerIndex, rule == 1)) continue;
                if (hiddenObjects == null) hiddenObjects = new HiddenOwners();
                hiddenObjects.addKey(square << 16 | i);
            }
        }
        // Wall shape/partial alpha still comes from NativeWallCutaway. Object None/zero
        // decisions also apply on the player's floor (including hidden furniture).
        return new Masks(squares, hiddenObjects == null ? Collections.emptySet() : hiddenObjects);
    }

    /** Match native object classification even when the containing upper square stays visible. */
    private static boolean allowObject(Bindings api, Object square, Object object, int player, boolean forced) {
        CaptureQueries queries = QUERIES.get();
        if (queries == null || object == null) return classifyObject(api, square, object, player, forced);
        Object cached = queries.objects.get(object);
        boolean local = player == 0 && !forced && square != null;
        if (local && cached == square) return true;
        if (cached instanceof ObjectDecision prior && prior.square == square
                && prior.player == player && prior.forced == forced) return prior.allowed;
        boolean allowed = classifyObject(api, square, object, player, forced);
        if (local && allowed) {
            queries.objects.put(object, square);
            return true;
        }
        // Adjacent objects can share the immutable result, never the classification itself.
        ObjectDecision last = queries.last;
        if (last == null || last.square != square || last.player != player || last.forced != forced || last.allowed != allowed)
            queries.last = new ObjectDecision(square, player, forced, allowed);
        queries.objects.put(object, queries.last);
        return allowed;
    }

    private static boolean classifyObject(Bindings api, Object square, Object object, int player, boolean forced) {
        if (object == null) return true;
        // Some independent model records have no native sprite object to classify.
        IsoObject nativeObject = (IsoObject) object;
        if (nativeObject.getSquare() == null) return true;
        Object renderer = zombie.iso.fboRenderChunk.FBORenderCell.instance;
        // Reuse the native producer, including its opaque-to-translucent conversion.
        // Testing only the sprite type would incorrectly hide translucent window panels.
        try { api.objectInfoHandle.invokeExact(renderer, player, square, object); }
        catch (Throwable error) { throw new IllegalStateException("Native cutaway query failed: " + api.objectInfo.getName(), error); }
        ObjectRenderInfo info = nativeObject.getRenderInfo(player);
        ObjectRenderLayer layer = info.layer;
        if (layer == ObjectRenderLayer.None) return false;
        float target = objectTargetAlpha(nativeObject, player, info.targetAlpha);
        if (NativeObjectState.alpha(object, player, target) <= 0f) return false;
        // Only the native opaque MinusFloor consumer has this force-square gate.
        // Translucent windows and the south/east consumer have their own rules.
        if (!forced || layer != ObjectRenderLayer.MinusFloor) return true;
        var grid = nativeObject.getSpriteGrid();
        return grid != null && grid.getLevels() != 1;
    }

    /** Native wall attachment visibility is a draw-consumer rule, after FBO classification. */
    private static float objectTargetAlpha(IsoObject object, int player, float target) {
        var sprite = object.getSprite();
        if (sprite == null || sprite.getTileType() != zombie.iso.SpriteDetails.IsoObjectType.MAX
                || sprite.cutN || sprite.cutW
                || object instanceof zombie.iso.objects.IsoDoor || object instanceof zombie.iso.objects.IsoWindow
                || object.container != null) return target;
        var properties = sprite.getProperties();
        if (properties.has(zombie.iso.SpriteDetails.IsoFlagType.waterPiped)) return target;
        boolean north = properties.has(zombie.iso.SpriteDetails.IsoFlagType.attachedN);
        boolean west = properties.has(zombie.iso.SpriteDetails.IsoFlagType.attachedW);
        if (!north && !west) return target;
        var square = object.getSquare();
        if (square == null) return target;
        int caps = NativeWallCaps.caps(square);
        long now = BindingsHolder.API.currentTimeMillis(zombie.iso.fboRenderChunk.FBORenderCell.instance);
        int cutaway = square.getPlayerCutawayFlag(player, now);
        return north && (caps & 4) != 0 && (cutaway & 1) != 0
                || west && (caps & 8) != 0 && (cutaway & 2) != 0 ? 0f : target;
    }

    // Both callers need the force flag exactly when the square is visible.
    // -1 hidden, 0 visible, 1 forced. Never advance native alpha here.
    private static int squareRule(Bindings api, Object cutaways, int player, Object square) {
        CaptureQueries queries = QUERIES.get();
        SquareDecision prior = queries == null ? null :
                queries.lastSquare == square ? queries.lastRule : queries.squares.get(square);
        if (prior != null && prior.player == player) return prior.rule;
        int rule = !readShouldRender(api, cutaways, player, square) ? -1
                : readForced(api, cutaways, player, square) ? 1 : 0;
        if (queries != null) {
            queries.lastRule = player == 0 ? LOCAL_RULES[rule + 1] : new SquareDecision(player, rule);
            queries.lastSquare = square;
            queries.squares.put(square, queries.lastRule);
        }
        return rule;
    }

    private static boolean readShouldRender(Bindings api, Object cutaways, int player, Object square) {
        if (!readBuilding(api, cutaways, player, square)) return false;
        IsoGridSquare nativeSquare = (IsoGridSquare) square;
        var chunk = nativeSquare.getChunk();
        if (chunk == null) return false;
        var data = chunk.getCutawayDataForLevel(nativeSquare.getZ());
        return data.shouldRenderSquare(player, nativeSquare);
    }

    @SuppressWarnings("unused") // Reflection entry point retained for Visibility112PlanProbe.
    private static void makePlan(SceneData scene, int index, ChunkMeshData mesh, Masks mask) {
        makePlan(scene, index, mesh, mask.squares, mask.hiddenObjects);
    }

    private static void makePlan(SceneData scene, int index, ChunkMeshData mesh,
                                 long visSquares, Set<Integer> hiddenSet) {
        int start = scene.planEntries;
        boolean changed = false;
        int[] spans = NativeObjectState.MeshSlots.spans(mesh);
        int[] pageSpans = spans == null ? null : NativeObjectState.MeshSlots.pageSpans(mesh);
        boolean coarse = mesh.runs != null && mesh.pageRuns != null;
        // Cook can retain exact object spans while omitting an entirely unowned
        // coarse run table. Those spans still carry native square/object decisions.
        if (!coarse && pageSpans == null) return;
        HiddenOwners hiddenFast = hiddenSet instanceof HiddenOwners ho ? ho : null;
        boolean hasHiddenObjects = !hiddenSet.isEmpty();
        // VP run records are (owner, first vertex, vertex count); ownership is
        // squareIndex << 2 | kind, with north=1 and west=2. This is public mesh
        // metadata, not a copy of VP's room/portal selection implementation.
        for (int page = 0; page < mesh.first.length; page++) {
            int firstRun = coarse ? mesh.pageRuns[page] : 0;
            int lastRun = coarse ? mesh.pageRuns[page + 1] : 1;
            // Ordered page spans let adjacent runs share a cursor. External
            // meshes may have unordered or overlapping spans, so validate the
            // start order and advance only past fully consumed intervals.
            int spanStart = pageSpans == null ? 0 : pageSpans[page];
            int spanEnd = pageSpans == null ? 0 : pageSpans[page + 1];
            boolean ordered = lastRun - firstRun > 1 && spanEnd - spanStart > 8;
            for (int i = spanStart + 1; ordered && i < spanEnd; i++)
                ordered = spans[i * 3 + 1] >= spans[i * 3 - 2];
            int cursor = spanStart, previousFirst = Integer.MIN_VALUE;
            for (int run = firstRun; run < lastRun; run++) {
                int owner = coarse ? mesh.runs[run * 3] : -1;
                int first = coarse ? mesh.runs[run * 3 + 1] : mesh.first[page];
                int count = coarse ? mesh.runs[run * 3 + 2] : mesh.count[page];
                int square = owner >>> 2;
                if (square < 64 && (visSquares & (1L << square)) == 0) {
                    changed = true;
                    continue;
                }
                int end = first + count;
                if (spanEnd > spanStart) {
                    // VP's object spans retain exact object ownership even when its
                    // coarser runs merge neighbours or omit a cap's square owner.
                    if (ordered) {
                        if (first < previousFirst) cursor = spanStart;
                        previousFirst = first;
                        while (cursor < spanEnd && spans[cursor * 3 + 1] + spans[cursor * 3 + 2] <= first) cursor++;
                    }
                    for (int span = cursor; span < spanEnd; span++) {
                        int off = span * 3;
                        int cut = spans[off + 1];
                        if (ordered && cut >= end) break;
                        int cutEnd = cut + spans[off + 2];
                        if (cutEnd <= first || cut >= end) continue;
                        int object = spans[off];
                        if (object < 0 || (object >>> 16) >= 64) continue;
                        boolean hidden = (visSquares & (1L << (object >>> 16))) == 0
                                || (hasHiddenObjects && (hiddenFast != null
                                        ? hiddenFast.containsKey(object)
                                        : hiddenSet.contains(NativeObjectState.ownerKey(object))));
                        if (!hidden) continue;
                        if (cut > first) addRange(scene, start, page, first, cut - first);
                        first = Math.min(end, cutEnd);
                        changed = true;
                        if (first >= end) break;
                    }
                }
                if (first < end) addRange(scene, start, page, first, end - first);
            }
        }
        if (changed) {
            scene.meshPlan[index] = start;
            scene.meshPlanLength[index] = scene.planEntries - start;
        } else {
            scene.planEntries = start;
        }
    }

    private static void addRange(SceneData scene, int start, int page, int first, int count) {
        if (count <= 0) return;
        int previous = (scene.planEntries - 1) * 3;
        if (scene.planEntries > start && scene.plan[previous] == page
                && scene.plan[previous + 1] + scene.plan[previous + 2] == first)
            scene.plan[previous + 2] += count;
        else scene.addPlanEntry(page, first, count);
    }

    private static Object readSquare(Bindings api, Object cell, int x, int y, int level) {
        try {
            if (cell instanceof zombie.iso.IsoCell world) return world.getGridSquare(x, y, level);
            return (Object) api.squareHandle.invokeExact(cell, x, y, level);
        }
        catch (Throwable error) { throw new IllegalStateException("Native cutaway query failed: " + api.square.getName(), error); }
    }

    private static boolean readBuilding(Bindings api, Object cutaways, int player, Object square) {
        try { return (boolean) api.shouldRenderHandle.invokeExact(cutaways, player, square); }
        catch (Throwable error) { throw new IllegalStateException("Native cutaway query failed: " + api.shouldRender.getName(), error); }
    }

    private static boolean readForced(Bindings api, Object cutaways, int player, Object square) {
        try { return (boolean) api.forceSquareHandle.invokeExact(cutaways, player, square); }
        catch (Throwable error) { throw new IllegalStateException("Native cutaway query failed: " + api.forceSquare.getName(), error); }
    }

    private record ChunkLevel(int x, int y, int level) {}
    private record Masks(long squares, Set<Integer> hiddenObjects) {}

    /** Private append-only exclusions. A hidden row of 64 tiles usually has
     * the same few object indices. Store one bit per tile for each such index.
     * Preserve every other key, including out-of-range third-party records. */
    private static final class HiddenOwners extends java.util.AbstractSet<Integer> {
        private long[] tiles;
        private Set<Integer> extra;
        private int size;
        HiddenOwners() { tiles = new long[4]; }
        HiddenOwners(Set<Integer> original) {
            if (original instanceof HiddenOwners other) {
                tiles = other.tiles.clone();
                if (other.extra != null) extra = new HashSet<>(other.extra);
                size = other.size;
            } else {
                tiles = new long[4];
                addAll(original);
            }
        }
        public int size() { return size; }
        boolean addKey(int key) {
            if ((key & ~0x003f000f) == 0) {
                int index = key & 15;
                if (index >= tiles.length) tiles = Arrays.copyOf(tiles, 16);
                long tile = 1L << (key >>> 16);
                if ((tiles[index] & tile) != 0) return false;
                tiles[index] |= tile;
            } else {
                if (extra == null) extra = new HashSet<>();
                if (!extra.add(NativeObjectState.ownerKey(key))) return false;
            }
            size++;
            return true;
        }
        boolean containsKey(int key) {
            if ((key & ~0x003f000f) == 0) {
                int index = key & 15;
                return index < tiles.length && (tiles[index] & (1L << (key >>> 16))) != 0;
            }
            return extra != null && extra.contains(NativeObjectState.ownerKey(key));
        }
        public boolean add(Integer owner) { return addKey(owner); }
        public boolean contains(Object owner) { return owner instanceof Integer key && containsKey(key); }
        // Only inspection needs enumeration. Rendering uses membership directly.
        public java.util.Iterator<Integer> iterator() {
            var entries = new java.util.ArrayList<Integer>(size);
            for (int i = 0; i < tiles.length; i++)
                for (long row = tiles[i]; row != 0; row &= row - 1)
                    entries.add(NativeObjectState.ownerKey(Long.numberOfTrailingZeros(row) << 16 | i));
            if (extra != null) entries.addAll(extra);
            return Collections.unmodifiableList(entries).iterator();
        }
    }

    private static final class BindingsHolder {
        private static final Bindings API = new Bindings();
    }

    private static final class Bindings {
        final Method shouldRender, forceSquare, objectInfo, square;
        final MethodHandle objectInfoHandle, squareHandle, shouldRenderHandle, forceSquareHandle;
        final MethodHandle currentTimeHandle, modelFlagsHandle, modelIndicesHandle;

        Bindings() {
            try {
                var lookup = MethodHandles.lookup();
                Class<?> cutaways = Class.forName("zombie.iso.fboRenderChunk.FBORenderCutaways");
                Class<?> gridSquare = Class.forName("zombie.iso.IsoGridSquare");
                Class<?> cell = Class.forName("zombie.iso.IsoCell");
                Class<?> renderCell = Class.forName("zombie.iso.fboRenderChunk.FBORenderCell");
                shouldRender = cutaways.getMethod("shouldRenderBuildingSquare", int.class, gridSquare);
                forceSquare = cutaways.getMethod("isForceRenderSquare", int.class, gridSquare);
                Class<?> object = Class.forName("zombie.iso.IsoObject");
                objectInfo = renderCell.getDeclaredMethod("calculateObjectRenderInfo", int.class, gridSquare, object);
                objectInfo.setAccessible(true);
                objectInfoHandle = lookup.unreflect(objectInfo).asType(
                        MethodType.methodType(void.class, Object.class, int.class, Object.class, Object.class));
                square = cell.getMethod("getGridSquare", int.class, int.class, int.class);
                squareHandle = lookup.unreflect(square).asType(
                        MethodType.methodType(Object.class, Object.class, int.class, int.class, int.class));
                shouldRenderHandle = lookup.unreflect(shouldRender).asType(
                        MethodType.methodType(boolean.class, Object.class, int.class, Object.class));
                forceSquareHandle = lookup.unreflect(forceSquare).asType(
                        MethodType.methodType(boolean.class, Object.class, int.class, Object.class));
                Field timeField = renderCell.getDeclaredField("currentTimeMillis");
                timeField.setAccessible(true);
                currentTimeHandle = lookup.unreflectGetter(timeField).asType(MethodType.methodType(long.class, Object.class));
                Field flagsField = ModelDraws.class.getDeclaredField("flags");
                flagsField.setAccessible(true);
                modelFlagsHandle = lookup.unreflectGetter(flagsField).asType(MethodType.methodType(int[].class, ModelDraws.class));
                Method indicesMethod = ModelDraws.class.getDeclaredMethod("indices", int.class);
                indicesMethod.setAccessible(true);
                modelIndicesHandle = lookup.unreflect(indicesMethod).asType(MethodType.methodType(void.class, ModelDraws.class, int.class));
            } catch (ReflectiveOperationException ex) {
                throw new IllegalStateException("This game version has no compatible cutaway API", ex);
            }
        }
        long currentTimeMillis(Object renderer) {
            try { return (long) currentTimeHandle.invokeExact(renderer); }
            catch (Throwable e) { throw new IllegalStateException(e); }
        }
        int[] modelFlags(ModelDraws models) {
            try { return (int[]) modelFlagsHandle.invokeExact(models); }
            catch (Throwable e) { throw new IllegalStateException(e); }
        }
        void modelIndices(ModelDraws models, int i) {
            try { modelIndicesHandle.invokeExact(models, i); }
            catch (Throwable e) { throw new IllegalStateException(e); }
        }
    }
}
