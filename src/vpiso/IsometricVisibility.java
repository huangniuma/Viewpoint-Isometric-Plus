package vpiso;

import java.lang.reflect.Method;
import java.lang.invoke.MethodHandle;
import java.lang.invoke.MethodHandles;
import java.lang.invoke.MethodType;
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
    private static final Map<SceneData, Map<Integer, Set<Integer>>> PACKED_HIDDEN =
            Collections.synchronizedMap(new WeakHashMap<>());
    private static final ThreadLocal<Boolean> PACKED_COLOUR = ThreadLocal.withInitial(() -> false);
    private static final ThreadLocal<CaptureQueries> QUERIES = new ThreadLocal<>();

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
        int[] flags = (int[]) GameAccess.field("viewpoint.render.ModelDraws", "flags", models);
        for (int i = first; i < models.count(); i++) {
            flags[i] &= ~ModelDraws.COLOUR;
            GameAccess.call("viewpoint.render.ModelDraws", "indices", models, new Class<?>[] { int.class }, i);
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
        Map<ChunkLevel, Masks> masks = new HashMap<>();
        Map<Integer, Set<Integer>> packedHidden = new HashMap<>();
        PACKED_HIDDEN.put(scene, packedHidden);

        // Perspective room plans are replaced for this owned Frame only.
        scene.planEntries = 0;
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
            NativeObjectState.mesh(frame, cell, index, baseX, baseY, playerIndex);
            ChunkLevel key = new ChunkLevel(baseX, baseY, mesh.level);
            Masks visible = masks.computeIfAbsent(key, k -> readMasks(
                    api, cutaways, cell, playerIndex, k));
            scene.meshModelSquares[index] = visible.squares;
            Set<Integer> hiddenPacked = visible.hiddenObjects;
            // If every tile is visible there are no packed-only exclusions.
            // Keep the per-object hidden set, including partially cut walls.
            int[] modelObjects = visible.squares == -1L ? null : (int[]) GameAccess.field(
                    "viewpoint.render.ChunkMeshData", "modelObjects", mesh);
            if (modelObjects != null) for (int object : modelObjects) {
                // VP keeps a wall model if either side of its edge is visible. A native
                // hidden source object must not reappear through its exterior neighbour.
                if (object >= 0 && (object >>> 16) < 64
                        && (visible.squares & (1L << (object >>> 16))) == 0) {
                    // The draw plan must never see extra packed-only exclusions.
                    if (hiddenPacked == visible.hiddenObjects) hiddenPacked = new HiddenOwners(hiddenPacked);
                    hiddenPacked.add(NativeObjectState.ownerKey(object));
                }
            }
            if (!hiddenPacked.isEmpty()) packedHidden.put(index, hiddenPacked);

            if (visible.squares == 0L) {
                scene.meshFlags[index] &= (byte) ~MAIN_VIEW_FLAGS;
                continue;
            }
            if (visible.squares == -1L && visible.hiddenObjects.isEmpty()) {
                continue;
            }
            makePlan(scene, index, mesh, visible);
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

    /** Use VP's exact object-instance collector only for mixed upper-square colour draws. */
    public static boolean collectPacked(SceneData scene, int index, long squares) {
        if (!Main.compatible || !PACKED_COLOUR.get()) return false;
        Map<Integer, Set<Integer>> byMesh = PACKED_HIDDEN.get(scene);
        Set<Integer> hidden = byMesh == null ? null : byMesh.get(index);
        if (hidden == null) return false;
        if (squares == 0L) return true;
        int[] objects = (int[]) GameAccess.field("viewpoint.render.ChunkMeshData", "modelObjects", scene.meshes[index]);
        if (objects == null) return false;
        Set<Integer> owners = new LinkedHashSet<>();
        for (int object : objects) {
            Integer key = NativeObjectState.ownerKey(object);
            if (!hidden.contains(key)) owners.add(key);
        }
        for (int owner : owners) GameAccess.call("viewpoint.render.PackDraws", "collectObject", null,
                new Class<?>[] {SceneData.class, int.class, long.class, int.class}, scene, index, squares, owner);
        return true;
    }

    private static Masks readMasks(Bindings api, Object cutaways, Object cell,
                                   int playerIndex, ChunkLevel key) {
        long squares = 0L;
        Set<Integer> hiddenObjects = Collections.emptySet();
        for (int square = 0; square < 64; square++) {
            Object nativeSquare = readSquare(api, cell,
                    key.x + square % 8, key.y + square / 8, key.level);
            long bit = 1L << square;
            // Above the player, a missing square is not a visible building square.
            // This also covers roof faces VP emits into otherwise empty squares.
            if (nativeSquare == null) continue;
            int rule = squareRule(api, cutaways, playerIndex, nativeSquare);
            if (rule < 0) continue;
            squares |= bit;
            List<?> objects = ((IsoGridSquare) nativeSquare).getObjects();
            for (int i = 0; i < objects.size(); i++) {
                if (allowObject(api, nativeSquare, objects.get(i), playerIndex, rule == 1)) continue;
                if (hiddenObjects.isEmpty()) hiddenObjects = new HiddenOwners();
                hiddenObjects.add(NativeObjectState.ownerKey(square << 16 | i));
            }
        }
        // Wall shape/partial alpha still comes from NativeWallCutaway. Object None/zero
        // decisions also apply on the player's floor (including hidden furniture).
        return new Masks(squares, hiddenObjects);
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
        long now = ((Number) GameAccess.field("zombie.iso.fboRenderChunk.FBORenderCell", "currentTimeMillis",
                zombie.iso.fboRenderChunk.FBORenderCell.instance)).longValue();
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

    private static void makePlan(SceneData scene, int index, ChunkMeshData mesh,
                                 Masks visible) {
        int start = scene.planEntries;
        boolean changed = false;
        int[] spans = (int[]) GameAccess.field(
                "viewpoint.render.ChunkMeshData", "spans", mesh);
        int[] pageSpans = spans == null ? null : (int[]) GameAccess.field(
                "viewpoint.render.ChunkMeshData", "pageSpans", mesh);
        boolean coarse = mesh.runs != null && mesh.pageRuns != null;
        // Cook can retain exact object spans while omitting an entirely unowned
        // coarse run table. Those spans still carry native square/object decisions.
        if (!coarse && pageSpans == null) return;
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
                if (square < 64 && (visible.squares & (1L << square)) == 0) {
                    changed = true;
                    continue;
                }
                int end = first + count;
                if (pageSpans != null) {
                    // VP's object spans retain exact object ownership even when its
                    // coarser runs merge neighbours or omit a cap's square owner.
                    if (ordered) {
                        if (first < previousFirst) cursor = spanStart;
                        previousFirst = first;
                        while (cursor < spanEnd && spans[cursor * 3 + 1] + spans[cursor * 3 + 2] <= first) cursor++;
                    }
                    for (int span = cursor; span < spanEnd; span++) {
                        int cut = spans[span * 3 + 1], cutEnd = cut + spans[span * 3 + 2];
                        if (ordered && cut >= end) break;
                        if (cutEnd <= first || cut >= end) continue;
                        int object = spans[span * 3];
                        boolean hidden = object >= 0 && (object >>> 16) < 64
                                && ((visible.squares & (1L << (object >>> 16))) == 0
                                    || visible.hiddenObjects.contains(NativeObjectState.ownerKey(object)));
                        if (!hidden) continue;
                        addRange(scene, start, page, first, Math.max(first, cut) - first);
                        first = Math.min(end, cutEnd);
                        changed = true;
                    }
                }
                addRange(scene, start, page, first, end - first);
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
        private final long[] tiles;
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
        public boolean add(Integer owner) {
            int key = owner;
            if ((key & ~0x003f0003) == 0) {
                int index = key & 3;
                long tile = 1L << (key >>> 16);
                if ((tiles[index] & tile) != 0) return false;
                tiles[index] |= tile;
            } else {
                if (extra == null) extra = new HashSet<>();
                if (!extra.add(owner)) return false;
            }
            size++;
            return true;
        }
        public boolean contains(Object owner) {
            if (!(owner instanceof Integer key)) return false;
            return (key & ~0x003f0003) == 0
                    ? (tiles[key & 3] & (1L << (key >>> 16))) != 0
                    : extra != null && extra.contains(key);
        }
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

        Bindings() {
            try {
                Class<?> cutaways = Class.forName("zombie.iso.fboRenderChunk.FBORenderCutaways");
                Class<?> gridSquare = Class.forName("zombie.iso.IsoGridSquare");
                Class<?> cell = Class.forName("zombie.iso.IsoCell");
                shouldRender = cutaways.getMethod("shouldRenderBuildingSquare", int.class, gridSquare);
                forceSquare = cutaways.getMethod("isForceRenderSquare", int.class, gridSquare);
                Class<?> object = Class.forName("zombie.iso.IsoObject");
                objectInfo = Class.forName("zombie.iso.fboRenderChunk.FBORenderCell")
                        .getDeclaredMethod("calculateObjectRenderInfo", int.class, gridSquare, object);
                objectInfo.setAccessible(true);
                objectInfoHandle = MethodHandles.lookup().unreflect(objectInfo).asType(
                        MethodType.methodType(void.class, Object.class, int.class, Object.class, Object.class));
                square = cell.getMethod("getGridSquare", int.class, int.class, int.class);
                squareHandle = MethodHandles.lookup().unreflect(square).asType(
                        MethodType.methodType(Object.class, Object.class, int.class, int.class, int.class));
                shouldRenderHandle = MethodHandles.lookup().unreflect(shouldRender).asType(
                        MethodType.methodType(boolean.class, Object.class, int.class, Object.class));
                forceSquareHandle = MethodHandles.lookup().unreflect(forceSquare).asType(
                        MethodType.methodType(boolean.class, Object.class, int.class, Object.class));
            } catch (ReflectiveOperationException ex) {
                throw new IllegalStateException("This game version has no compatible cutaway API", ex);
            }
        }
    }
}
