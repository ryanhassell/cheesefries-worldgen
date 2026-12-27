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
    private final SceneSnapshot.TileColumns.DeckSampler sampler = new SceneSnapshot.TileColumns.DeckSampler();
    private SceneSnapshot.TileColumns columns;

    MapTarget(SceneSnapshot snapshot) {
        this.snapshot = snapshot;
    }

    @Override
    public boolean sample(int group, int level, double x, double z, MapRules.Sample out) {
        // A near tile can ask for 4096 cells in a row. Reuse its lookup only within this snapshot.
        int tx = (int) Math.floor(x / SkyTileGrid.TILE), tz = (int) Math.floor(z / SkyTileGrid.TILE);
        if (columns == null || columns.key().group() != group || columns.key().tx() != tx || columns.key().tz() != tz) {
            columns = snapshot.columns(new SkyTileGrid.TileKey(group, tx, tz));
            if (columns == null) return false;
        }
        float rain = sampler.sample(columns, x, z, stack);
        double cover;
        if (group == CloudSource.GROUP_LOW) {
            if (stack.lowType != LayerStack.STRATUS && stack.lowType != LayerStack.STRATOCUMULUS) {
                return false;
            }
            cover = stack.lowCover;
        } else if (group == CloudSource.GROUP_MID) {
            cover = stack.midCover;
            // The deep deck replaces a stratus layer. Keep its cover without counting separate cumulus puffs.
            if (stack.nimbostratus && cover > 0
                    && (stack.lowType == LayerStack.STRATUS || stack.lowType == LayerStack.STRATOCUMULUS)
                    && (stack.snowing || rain >= LayerStack.BANK_INTENSITY)) {
                cover = Math.max(cover, stack.lowCover);
            }
        } else {
            cover = stack.highCover;
        }
        DeckField d = DeckField.ofLayer(stack, group, 0);
        if (!d.present || !(cover > 0)) {
            return false;
        }
        out.sculpted = group == CloudSource.GROUP_HIGH || !stack.nimbostratus;
        out.precipitating = group != CloudSource.GROUP_HIGH
                && (stack.snowing || rain >= LayerStack.BANK_INTENSITY);
        out.cover = cover;
        out.baseY = d.undersideY(x, z);
        out.topY = d.topY;
        out.scud = rain > StyleATileMesher.SCUD_INTENSITY + 1e-3;
        return true;
    }
}
