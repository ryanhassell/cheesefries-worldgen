package org.realisticworldgen.client.clouds.style.a;

import org.realisticworldgen.client.clouds.CloudSource;
import org.realisticworldgen.client.clouds.DeckField;
import org.realisticworldgen.client.clouds.LayerStack;
import org.realisticworldgen.client.clouds.SceneSnapshot;
import org.realisticworldgen.client.clouds.SkyTileGrid;
import org.realisticworldgen.client.clouds.map.MapRules;

/**
 * The weather field as the cloud map sees it (CLOUD-MAP.md 2.2): a {@link MapRules.Target} over the tiles a snapshot
 * captured. It is only a target: the map follows it at cloud edges and at a capped rate. A point whose tile was not
 * captured has no deck here, so the caller lists only captured tiles in a pass.
 */
final class MapTarget implements MapRules.Target {
    private final SceneSnapshot snapshot;
    private final LayerStack stack = new LayerStack();

    MapTarget(SceneSnapshot snapshot) {
        this.snapshot = snapshot;
    }

    @Override
    public boolean sample(int group, int level, double x, double z, MapRules.Sample out) {
        SceneSnapshot.TileColumns columns = snapshot.columns(new SkyTileGrid.TileKey(group,
                (int) Math.floor(x / SkyTileGrid.TILE), (int) Math.floor(z / SkyTileGrid.TILE)));
        if (columns == null) {
            return false;
        }
        columns.sample(x, z, stack);
        double cover;
        if (group == CloudSource.GROUP_LOW) {
            if (stack.lowType != LayerStack.STRATUS && stack.lowType != LayerStack.STRATOCUMULUS) {
                return false;
            }
            cover = stack.lowCover;
        } else if (group == CloudSource.GROUP_MID) {
            cover = stack.midCover;
        } else {
            cover = stack.highCover;
        }
        DeckField d = DeckField.ofLayer(stack, group, 0);
        if (!d.present || !(cover > 0)) {
            return false;
        }
        out.sculpted = group == CloudSource.GROUP_HIGH || !stack.nimbostratus;
        out.cover = cover;
        out.baseY = d.undersideY(x, z);
        out.topY = d.topY;
        out.scud = columns.rain(x, z) > StyleATileMesher.SCUD_INTENSITY + 1e-3;
        return true;
    }
}
