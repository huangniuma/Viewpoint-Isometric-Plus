package vpiso;

import java.util.ArrayList;
import zombie.iso.IsoCell;
import zombie.iso.IsoChunkMap;
import zombie.iso.IsoWorld;
import zombie.iso.fboRenderChunk.FBORenderCell;
import zombie.iso.fboRenderChunk.FBORenderLevels;

/** Keeps native visibility and interaction state alive when only the world drawing is replaced. */
public final class NativeIsoState {
    private static final String CELL = "zombie.iso.fboRenderChunk.FBORenderCell";
    private static final String CUTS = "zombie.iso.fboRenderChunk.FBORenderCutaways";
    private static final Class<?>[] INT = { int.class };
    private static final Class<?>[] ARGS_PLAYER_INT = { zombie.characters.IsoPlayer.class, int.class };
    private static final Class<?>[] ARGS_LIST = { ArrayList.class };
    private static final Class<?>[] ARGS_SQUARE = { zombie.iso.IsoGridSquare.class };
    private static final Class<?>[] ARGS_INT_LIST = { int.class, ArrayList.class };
    private static final Class<?>[] ARGS_VEC2 = { zombie.iso.Vector2.class };
    private static final Class<?>[] ARGS_SQ_DIR = { zombie.iso.IsoGridSquare.class, zombie.iso.IsoDirections.class };
    private static final int[] ROTATION_LAYERS = { -1, 6 };
    private static final double[] BOUNDS_POINT = new double[2];
    // 42.23 retains the per-player occlusion grid, but removed the
    // separate IsoCell tile bounds and the previous-origin light counter.
    private static final boolean LEGACY_BOUNDS = hasLegacyBounds();
    private static boolean hasLegacyBounds() {
        try { zombie.iso.IsoCell.class.getField("lastMinX"); return true; }
        catch (NoSuchFieldException removed) { return false; }
    }
    private static boolean announced;
    private static boolean nativeNeedsRebuild;
    public static void newSession() { announced = nativeNeedsRebuild = false; }

    static IsoCell currentCell() {
        IsoWorld world = IsoWorld.instance;
        return world == null ? null : world.currentCell;
    }

    /** FBORenderCell.Reset leaves its old cell until the next native render. */
    static boolean ready(Object cell, int player) {
        if (!(cell instanceof IsoCell live) || live != currentCell()) return false;
        IsoChunkMap[] maps = live.chunkMap;
        if (maps == null || player < 0 || player >= maps.length || maps[player] == null) return false;
        var chunks = maps[player].getChunks();
        int side = IsoChunkMap.chunkGridWidth;
        return chunks != null && side > 0 && chunks.length >= side * side;
    }

    /** Never redirect the singleton here. Vanilla must adopt a new world itself.
     * False leaves the caller's pending work intact for the next valid frame. */
    static boolean invalidate(Object cell, int player) {
        FBORenderCell renderer = FBORenderCell.instance;
        if (renderer.cell != cell || !ready(cell, player)) return false;
        boolean cache = FBORenderLevels.clearCachedSquares;
        FBORenderLevels.clearCachedSquares = true;
        try {
            GameAccess.call(CELL, "invalidateAll", renderer, INT, player);
            return true;
        } finally { FBORenderLevels.clearCachedSquares = cache; }
    }

    public static Object refresh(Object cell, Object player, int playerIndex) {
        RotationCamera.Snapshot previousRotation = RotationBounds.begin(RotationCamera.snapshot());
        try { return refreshNative(cell, player, playerIndex); }
        finally { RotationBounds.end(previousRotation); }
    }

    private static Object refreshNative(Object cell, Object player, int playerIndex) {
        nativeNeedsRebuild = true;
        FBORenderCell renderer = FBORenderCell.instance;
        Object cutaways = zombie.iso.fboRenderChunk.FBORenderCutaways.getInstance();
        renderer.cell = (IsoCell) cell;
        GameAccess.set(CUTS, "cell", cutaways, cell);
        GameAccess.set(CELL, "currentTimeMillis", renderer, System.currentTimeMillis());
        refreshBounds(cell, player, playerIndex);
        refreshPeeking(cell, player, playerIndex);
        NativeTreeCutaway.refresh(cell, player, playerIndex);
        GameAccess.call(CELL, "callBeforeWorldRender", renderer, INT, playerIndex);
        Object[] data = (Object[]) GameAccess.field(CELL, "perPlayerData", renderer);
        Object state = data[playerIndex];
        String stateType = state.getClass().getName();
        int level = (int) Math.floor(PoolPitNativeView.height(((zombie.iso.IsoMovingObject) player).getZ()));
        int previous = ((Number) GameAccess.field(stateType, "lastZ", state)).intValue();
        if (previous != level) {
            if ((previous < 0) != (level < 0)) invalidate(cell, playerIndex);
            GameAccess.set("zombie.characters.IsoPlayer", "dirtyRecalcGridStack", player, true);
            GameAccess.set(stateType, "lastZ", state, level);
            GameAccess.call(CELL, "checkSeenRooms", renderer, ARGS_PLAYER_INT, player, level);
        }
        boolean oldCache = FBORenderLevels.clearCachedSquares;
        FBORenderLevels.clearCachedSquares = true;
        try {
            float timer = ((Number) GameAccess.field("zombie.characters.IsoPlayer", "dirtyRecalcGridStackTime", player)).floatValue();
            float multiplier = zombie.GameTime.getInstance().getMultiplier();
            GameAccess.set("zombie.characters.IsoPlayer", "dirtyRecalcGridStackTime", player, timer - multiplier / 4f);
            boolean force = (Boolean) GameAccess.call(CELL, "checkNewlyOnScreenChunks", renderer, INT, playerIndex);
            force |= (Boolean) GameAccess.call(CELL, "recalculateGridStacks", renderer, ARGS_PLAYER_INT, player, playerIndex);
            force |= (Boolean) GameAccess.call(CUTS, "checkPlayerRoom", cutaways, INT, playerIndex);
            force |= (Boolean) GameAccess.call("zombie.iso.IsoCell", "SetCutawayRoomsForPlayer", cell);
            ArrayList<?> chunks = (ArrayList<?>) GameAccess.field(stateType, "onScreenChunks", state);
            force |= (Boolean) GameAccess.call(CUTS, "checkExteriorWalls", cutaways, ARGS_LIST, chunks);
            force |= (Boolean) GameAccess.call(CUTS, "checkSlopedSurfaces", cutaways, ARGS_LIST, chunks);
            if (force) GameAccess.call(CUTS, "squareChanged", cutaways, ARGS_SQUARE, (Object) null);
            force |= (Boolean) GameAccess.call(CUTS, "checkOccludedRooms", cutaways, ARGS_INT_LIST, playerIndex, chunks);
            GameAccess.call(CELL, "prepareChunksForUpdating", renderer, INT, playerIndex);
            if (force) GameAccess.call(CUTS, "doCutawayVisitSquares", cutaways, ARGS_INT_LIST, playerIndex, chunks);
            GameAccess.call(CELL, "updateChunkLighting", renderer, INT, playerIndex);
            GameAccess.call(CELL, "checkBlackedOutBuildings", renderer, INT, playerIndex);
            GameAccess.call(CELL, "checkBlackedOutRooms", renderer, INT, playerIndex);
            ((boolean[]) GameAccess.field("zombie.iso.IsoCell", "playerCutawaysDirty", cell))[playerIndex] = false;
            if (!announced) {
                announced = true;
                System.out.println("[VPISO] native cutaway/visibility prepass active; on-screen chunks=" + chunks.size());
            }
            return renderer;
        } finally {
            FBORenderLevels.clearCachedSquares = oldCache;
        }
    }

    /** Acknowledge only CPU work captured successfully into this owned frame. */
    public static void complete(Object renderer, int playerIndex) {
        Object state = ((Object[]) GameAccess.field(CELL, "perPlayerData", renderer))[playerIndex];
        ArrayList<?> chunks = (ArrayList<?>) GameAccess.field(state.getClass().getName(), "onScreenChunks", state);
        float zoom = zombie.core.Core.getInstance().getZoom(playerIndex);
        // These public APIs are identical on both supported builds. Keep the
        // native level grouping and on-screen test, without boxing every floor.
        for (int idx = 0, n = chunks.size(); idx < n; idx++) {
            var chunk = (zombie.iso.IsoChunk) chunks.get(idx);
            var levels = chunk.getRenderLevels(playerIndex);
            int lo = chunk.minLevel, hi = chunk.maxLevel;
            for (int z = lo; z <= hi; z++) {
                if (z == levels.getMinLevel(z) && levels.isOnScreen(z)) levels.clearDirty(z, zoom);
            }
            levels.prevMinZ = lo;
            levels.prevMaxZ = hi;
        }
    }

    /** Native textures were not drawn while enhanced; rebuild them before returning to vanilla. */
    public static boolean original() {
        if (nativeNeedsRebuild && invalidate(currentCell(), 0)) nativeNeedsRebuild = false;
        return false;
    }

    private static void refreshBounds(Object cell, Object player, int index) {
        float width = zombie.iso.IsoCamera.getOffscreenWidth(index);
        float height = zombie.iso.IsoCamera.getOffscreenHeight(index);
        int minX = (int) zombie.iso.IsoUtils.XToIso(0f, 0f, 0f);
        int minY = (int) zombie.iso.IsoUtils.YToIso(width, 0f, 0f);
        int maxX = (int) zombie.iso.IsoUtils.XToIso(width, height, 6f);
        int maxY = (int) zombie.iso.IsoUtils.YToIso(0f, height, 6f);
        RotationCamera.Snapshot rotation = RotationCamera.snapshot();
        if (rotation != null) {
            double[] point = BOUNDS_POINT;
            for (int corner = 0; corner < 4; corner++) for (int layer : ROTATION_LAYERS) {
                if (!rotation.ground((corner & 1) * rotation.width(), (corner >> 1) * rotation.height(),
                        rotation.camZ() + layer, point)) continue;
                minX = Math.min(minX, (int) Math.floor(point[0]));
                minY = Math.min(minY, (int) Math.floor(point[1]));
                maxX = Math.max(maxX, (int) Math.ceil(point[0]));
                maxY = Math.max(maxY, (int) Math.ceil(point[1]));
            }
        }
        FBORenderCell renderer = FBORenderCell.instance;
        Object state = ((Object[]) GameAccess.field(CELL, "perPlayerData", renderer))[index];
        String owner = state.getClass().getName();
        GameAccess.set(owner, "occludedGridX1", state, minX);
        GameAccess.set(owner, "occludedGridY1", state, minY);
        GameAccess.set(owner, "occludedGridX2", state, maxX);
        GameAccess.set(owner, "occludedGridY2", state, maxY);
        if (!LEGACY_BOUNDS) return;
        minX -= 2; minY -= 2;
        minX -= minX % 8; minY -= minY % 8;
        maxX += 8 - maxX % 8; maxY += 8 - maxY % 8;
        GameAccess.set("zombie.iso.IsoCell", "minX", cell, minX);
        GameAccess.set("zombie.iso.IsoCell", "minY", cell, minY);
        GameAccess.set("zombie.iso.IsoCell", "maxX", cell, maxX);
        GameAccess.set("zombie.iso.IsoCell", "maxY", cell, maxY);
        if (minX != ((Number) GameAccess.field("zombie.iso.IsoCell", "lastMinX", cell)).intValue()
                || minY != ((Number) GameAccess.field("zombie.iso.IsoCell", "lastMinY", cell)).intValue()) {
            GameAccess.set("zombie.iso.IsoCell", "lightUpdateCount", cell, 10);
        }
        float viewZ = PoolPitNativeView.height(((zombie.iso.IsoMovingObject) player).getZ());
        int level = (int) Math.floor(viewZ);
        int maxZ = level < 0 ? (int) Math.ceil(viewZ) + 1
                : ((Number) GameAccess.field("zombie.iso.IsoCell", "maxHeight", null)).intValue();
        GameAccess.set("zombie.iso.IsoCell", "maxZ", cell, maxZ);
    }

    private static void refreshPeeking(Object cell, Object player, int index) {
        long[] rooms = (long[]) GameAccess.field("zombie.iso.IsoCell", "playerWindowPeekingRoomId", cell);
        long before = rooms[index];
        rooms[index] = -1;
        Object building = GameAccess.call("zombie.iso.IsoMovingObject", "getCurrentBuilding", player);
        if (building == null) {
            Object direction = GameAccess.call("zombie.characters.IsoGameCharacter", "getForwardDirection", player);
            Object facing = GameAccess.call("zombie.iso.IsoDirections", "fromAngle", null, ARGS_VEC2, direction);
            Object square = GameAccess.call("zombie.iso.IsoMovingObject", "getCurrentSquare", player);
            building = GameAccess.call("zombie.iso.IsoCell", "GetPeekedInBuilding", cell, ARGS_SQ_DIR, square, facing);
            if (building != null) rooms[index] = ((Number) GameAccess.field("zombie.iso.IsoCell", "playerPeekedRoomId", cell)).longValue();
        }
        if (before != rooms[index]) GameAccess.set("zombie.characters.IsoPlayer", "dirtyRecalcGridStack", player, true);
    }

    public static void renderInteraction(Object cell, int playerIndex) {
        // Preserve the native render tail: speech/notes, entity components and tree indicators.
        // VP's alternative WorldText snapshot is skipped for this camera to avoid duplicate text.
        if (zombie.iso.IsoGridSquare.getRecalcLightTime() < 0f) zombie.iso.IsoGridSquare.setRecalcLightTime(60f);
        if (zombie.iso.IsoGridSquare.getLightcache() <= 0) zombie.iso.IsoGridSquare.setLightcache(90);
        var world = (zombie.iso.IsoCell) cell;
        for (var object : world.getObjectList()) object.renderlast();
        var updaters = world.getStaticUpdaterObjectList();
        for (int i = 0, n = updaters.size(); i < n; i++) updaters.get(i).renderlast();
        zombie.iso.objects.IsoTree.checkChopTreeIndicators(playerIndex);
        zombie.iso.objects.IsoTree.renderChopTreeIndicators();
        if (LEGACY_BOUNDS) {
            GameAccess.set("zombie.iso.IsoCell", "lastMinX", cell, GameAccess.field("zombie.iso.IsoCell", "minX", cell));
            GameAccess.set("zombie.iso.IsoCell", "lastMinY", cell, GameAccess.field("zombie.iso.IsoCell", "minY", cell));
        }
        // Cursor validation, clicks and VP preview geometry were captured before publishing
        // this model frame. Repeating DoBuilding here could confirm an action twice.
        Object cursor = GameAccess.call("zombie.iso.IsoCell", "getDrag", cell, INT, playerIndex);
        if (cursor == null || zombie.GameTime.isGamePaused()) {
            NativePlacement.renderOpaque(cell, playerIndex);
        }
    }

    private NativeIsoState() {}
}
