package vpiso;

import java.util.List;
import zombie.iso.IsoGridSquare;
import zombie.iso.IsoObject;
import zombie.iso.objects.IsoDoor;
import zombie.iso.objects.IsoThumpable;
import zombie.iso.objects.IsoTree;
import zombie.iso.sprite.IsoSprite;
import zombie.iso.SpriteDetails.IsoFlagType;

/** Both native wall-cap predicates, sharing their otherwise repeated object scan. */
public final class NativeWallCaps {
    private NativeWallCaps() {}

    private static int wallFlags(IsoGridSquare square) {
        if (square.has(IsoFlagType.WallNW)) return 12;
        return (square.has(IsoFlagType.WallN) || square.has(IsoFlagType.DoorWallN) ? 4 : 0)
                | (square.has(IsoFlagType.WallW) || square.has(IsoFlagType.DoorWallW) ? 8 : 0);
    }

    public static int caps(Object value) {
        IsoGridSquare square = (IsoGridSquare) value;
        if (square == null || square.has(IsoFlagType.WallSE)) return 0;
        int caps = (square.has(IsoFlagType.WindowN) ? 4 : 0)
                | (square.has(IsoFlagType.WindowW) ? 8 : 0);
        if (caps == 12) return caps;
        List<IsoObject> objects = square.getObjects();
        int n = objects.size();
        if (n == 0) return caps;
        int wallFlags = -1;
        for (int i = 0; i < n; i++) {
            IsoObject object = objects.get(i);
            if (object == null) continue;
            IsoSprite sprite = object.sprite;
            // Floors and furniture without a cut face never need the five wall flags.
            // A garage door may still supply a cap even on a square with no wall flags.
            if (sprite != null && (sprite.cutN || sprite.cutW)) {
                boolean checkN = (caps & 4) == 0 && sprite.cutN;
                boolean checkW = (caps & 8) == 0 && sprite.cutW;
                if (checkN || checkW) {
                    if (wallFlags < 0) wallFlags = wallFlags(square);
                    boolean north = checkN && (wallFlags & 4) != 0;
                    boolean west = checkW && (wallFlags & 8) != 0;
                    if ((north || west) && !object.isWallSE()) {
                        if (north) caps |= 4;
                        if (west) caps |= 8;
                        if (caps == 12) return caps;
                    }
                }
            }
            if (object.getClass() == IsoObject.class) continue;
            // Ordinary sprites cannot be garage doors. Avoid their property hash
            // lookup while preserving Door/Thumpable's exact native predicate.
            if ((object instanceof IsoDoor || object instanceof IsoThumpable) && IsoDoor.getGarageDoorIndex(object) != -1) {
                boolean direction = object instanceof IsoDoor door ? door.isNorth() : ((IsoThumpable) object).isNorth();
                caps |= direction ? 4 : 8;
                if (caps == 12) return caps;
            }
        }
        return caps;
    }

    /** Single object scan returning (caps & 12) | (hasTree ? 1 : 0) and recording trees. */
    static int capsAndTrees(IsoGridSquare square, NativeTrees trees) {
        if (square == null) return 0;
        boolean wallSE = square.has(IsoFlagType.WallSE);
        int caps = wallSE ? 0
                : (square.has(IsoFlagType.WindowN) ? 4 : 0)
                | (square.has(IsoFlagType.WindowW) ? 8 : 0);
        List<IsoObject> objects = square.getObjects();
        int n = objects.size();
        if (n == 0) return caps;
        boolean needCaps = !wallSE && caps != 12;
        int wallFlags = -1;
        int hasTree = 0;
        for (int i = 0; i < n; i++) {
            IsoObject object = objects.get(i);
            if (object == null) continue;
            if (object.getClass() == IsoObject.class) {
                if (!needCaps) continue;
                IsoSprite sprite = object.sprite;
                if (sprite != null && (sprite.cutN || sprite.cutW)) {
                    boolean checkN = (caps & 4) == 0 && sprite.cutN;
                    boolean checkW = (caps & 8) == 0 && sprite.cutW;
                    if (checkN || checkW) {
                        if (wallFlags < 0) wallFlags = wallFlags(square);
                        boolean north = checkN && (wallFlags & 4) != 0;
                        boolean west = checkW && (wallFlags & 8) != 0;
                        if ((north || west) && !object.isWallSE()) {
                            if (north) caps |= 4;
                            if (west) caps |= 8;
                            if (caps == 12) needCaps = false;
                        }
                    }
                }
                continue;
            }
            if (object instanceof IsoTree) {
                hasTree = 1;
                if (trees != null) trees.addTree(object);
            }
            if (!needCaps) continue;
            IsoSprite sprite = object.sprite;
            if (sprite != null && (sprite.cutN || sprite.cutW)) {
                boolean checkN = (caps & 4) == 0 && sprite.cutN;
                boolean checkW = (caps & 8) == 0 && sprite.cutW;
                if (checkN || checkW) {
                    if (wallFlags < 0) wallFlags = wallFlags(square);
                    boolean north = checkN && (wallFlags & 4) != 0;
                    boolean west = checkW && (wallFlags & 8) != 0;
                    if ((north || west) && !object.isWallSE()) {
                        if (north) caps |= 4;
                        if (west) caps |= 8;
                        if (caps == 12) { needCaps = false; continue; }
                    }
                }
            }
            if ((object instanceof IsoDoor || object instanceof IsoThumpable) && IsoDoor.getGarageDoorIndex(object) != -1) {
                boolean direction = object instanceof IsoDoor door ? door.isNorth() : ((IsoThumpable) object).isNorth();
                caps |= direction ? 4 : 8;
                if (caps == 12) needCaps = false;
            }
        }
        return caps | hasTree;
    }
}
