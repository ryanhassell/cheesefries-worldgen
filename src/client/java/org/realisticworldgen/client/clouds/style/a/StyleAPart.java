package org.realisticworldgen.client.clouds.style.a;

import org.realisticworldgen.client.clouds.SkyTileGrid;
import org.realisticworldgen.client.clouds.gpu.PackedTile;

/**
 * One drawable piece of a style A build (task CR12): a tile's fair cumulus, a tile's decks, a storm's tower and anvil, the
 * cloud hanging under a storm's base, or a lone fair cumulus cell. Each is its own GPU mesh with its own model matrix.
 *
 * <p>{@code mesh} is the packed faces and grid placement; its key is a placeholder until the render thread gives the part
 * a store handle. Tile parts are placed in their layer group's cloud space (the drift is added per frame); storm parts in
 * world space at {@code builtTick}, moving at {@code velX, velZ} blocks per tick. The box {@code min..max} bounds the
 * faces, in the same space as the mesh. {@code stretch} parts take the far-storm factor E(d) on heights about the mesh
 * origin's Y (the drawn base) and {@code sqrt E} on widths about {@code (pivotX, pivotZ)}; {@code widenOnly} parts take
 * only the widening.
 *
 * <p>Immutable; the mesh's byte array is shared and must not be modified.
 */
public record StyleAPart(int kind, PackedTile mesh, int lod, int faces, SkyTileGrid.TileKey tile,
                         double minX, double minY, double minZ, double maxX, double maxY, double maxZ,
                         boolean stretch, boolean widenOnly, double pivotX, double pivotZ,
                         double velX, double velZ, double builtTick) {
    /** A tile's cumulus (fades over the last 15% of the field range). */
    public static final int FAIR = 0;
    /** A tile's decks (fades over the last 15% of the deck range). */
    public static final int DECK = 1;
    /** A storm's tower, dome and anvil (stretched by E(d)). */
    public static final int STORM = 2;
    /** The cloud under a storm's drawn base: the lowered rain-core floor and the shelf (widened only). */
    public static final int STORM_FOOT = 3;
    /** A lone fair cumulus cell (the scenes' hero cloud): an object at true scale. */
    public static final int CELL_CUMULUS = 4;
    /** Number of kinds. */
    public static final int KINDS = 5;

    /** Whether the part belongs to a storm object (placed in world space, moving with its cell). */
    public boolean object() {
        return kind == STORM || kind == STORM_FOOT || kind == CELL_CUMULUS;
    }
}
