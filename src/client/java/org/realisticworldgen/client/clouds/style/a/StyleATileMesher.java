package org.realisticworldgen.client.clouds.style.a;

import org.realisticworldgen.client.clouds.CloudCell;
import org.realisticworldgen.client.clouds.CloudSource;
import org.realisticworldgen.client.clouds.CumulusField;
import org.realisticworldgen.client.clouds.CumulusInstance;
import org.realisticworldgen.client.clouds.DeckField;
import org.realisticworldgen.client.clouds.LayerStack;
import org.realisticworldgen.client.clouds.LodPolicy;
import org.realisticworldgen.client.clouds.SceneSnapshot;
import org.realisticworldgen.client.clouds.SkyTileGrid;
import org.realisticworldgen.client.clouds.StormVolume;
import org.realisticworldgen.client.clouds.StyleLodTable;
import org.realisticworldgen.client.clouds.gpu.CloudWorker;
import org.realisticworldgen.client.clouds.gpu.PackedTile;
import org.realisticworldgen.client.clouds.map.CloudMap;
import org.realisticworldgen.client.clouds.map.CumulusShapes;
import org.realisticworldgen.client.clouds.map.MapRules;
import org.realisticworldgen.client.clouds.map.MapTile;
import org.realisticworldgen.client.clouds.map.TileMapView;
import org.realisticworldgen.planet.atmosphere.AtmosMath;
import org.realisticworldgen.planet.atmosphere.CloudGeometry;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicLong;

/**
 * Style A's worker-side builder (CLOUD-RENDERER.md 1.3, 1.4, 1.9 and 2.2, task CR12): one {@link CloudWorker.Job} in, the
 * packed parts of one sky tile or one storm out. It reads only the job and its immutable {@link SceneSnapshot}.
 *
 * <p><b>A tile</b> of layer group {@code g} lies in that group's cloud space (world minus the group's drift), so drift is
 * a translation in its model matrix and never a rebuild. It has up to two parts, each meshed at one level of detail
 * chosen for the part as a whole (design 1.4: the level of a tile; hysteresis 0.9 through {@link LodPolicy}):
 * <ul>
 *   <li>{@link StyleAPart#FAIR}: in the low group within the field range, the cumulus whose centres the tile holds
 *       ({@link CumulusField#collect}; design 1.3: "instances are owned by the tile holding their centre"), each drawn
 *       whole, even where it reaches over the tile's edge;</li>
 *   <li>{@link StyleAPart#DECK}: the deck of the group's slab (low stratus and stratocumulus, the mid deck or
 *       nimbostratus, the high cirrus slab), read from the cloud map ({@link CloudMap}, CLOUD-MAP.md 2.3) and never from the
 *       weather field: one run per clouded cell, with the cell's own base and top. The field is only the map's target.</li>
 * </ul>
 * Both parts are one scene, so the decks shade the cumulus under them.
 *
 * <p><b>A storm</b> (a cell) is meshed at true scale at one level coarser than a cumulus at its distance (2.2; on Cloud
 * Detail High at the cumulus level), in world space at the snapshot's tick, and split at its drawn flat base into the
 * tower and anvil ({@link StyleAPart#STORM}, stretched by E(d) per frame) and the cloud hanging below the base
 * ({@link StyleAPart#STORM_FOOT}, widened only, so it never reaches below the ground). A cell of the fair-cumulus kind is
 * one true-scale cumulus ({@link StyleAPart#CELL_CUMULUS}).
 *
 * <p>The level of detail: distances are divided by the detail scale (Low 0.5, Medium 1, High 1.5; design 2.2), and the
 * level is capped at {@link StyleAEnvelope#MAX_LOD}. Thread-safe: the worker calls {@link #build} on its one thread, and
 * the render thread only sets the detail scale.
 */
public final class StyleATileMesher implements CloudWorker.Mesher<StyleABuild> {
    /** How far a cumulus may reach past its centre: its footprint is at most 1.6 of its radius (StyleAEnvelope). */
    public static final double CUMULUS_REACH = 1.6 * CumulusField.RADIUS_MAX;
    /** Packed cells across a storm at most, with room to spare under PackedFace's 1,024. */
    static final int MAX_OBJECT_CELLS = 1000;

    /** The rain intensity of a deck raining exactly 0.3 P0: {@code smooth(0.3 / 0.5)} (the sources' intensity rule). */
    public static final double SCUD_INTENSITY =AtmosMath.smooth(DeckField.SCUD_RATE_FRACTION / 0.5);

    private static final long SALT_PART = 0x7A47_1D00L;

    /**
     * The light a build is shaded with, from the snapshot's day time, the rain at the camera and the camera (CR15: style B
     * meshes its far tiles with this mesher and its own palette, design 2.3 "coloured by B's palette").
     */
    @FunctionalInterface
    public interface Lighting {
        StyleAMesher.Frame frame(double dayTime, double rain, double camX, double camY, double camZ);
    }

    /** Style A's own light: {@link StyleAMesher.Frame#at}. */
    public static final Lighting STYLE_A_LIGHT = StyleAMesher.Frame::at;

    private final Object lock = new Object();
    private final LodPolicy policy = new LodPolicy(StyleLodTable.A, LodPolicy.DEFAULT_SCREEN_LINES,
            LodPolicy.DEFAULT_FOV_DEGREES);
    private final Lighting lighting;
    /** The cloud map the decks are meshed from (CM-3). */
    private final CloudMap map;
    /** Remember the height interval used for the LOD decision. Horizontal-only callers keep the original distance. */
    private record DeckLevel(int lod, double dv, long bankBorder, double bottom, double top) {}
    private final java.util.Map<Long, DeckLevel> deckLods = new ConcurrentHashMap<>();
    /** Tiles whose map region changed since their last mesh job started, and tiles a MAP job has evaluated. */
    private final Set<Long> dirtyTiles = ConcurrentHashMap.newKeySet();
    /** The cumulus the latest MAP job collected per low tile (cloud space); see {@link #collectedClouds}. */
    private final java.util.Map<Long, List<CumulusInstance>> collectedClouds = new java.util.HashMap<>();
    private final Set<Long> mapped = ConcurrentHashMap.newKeySet();
    private final AtomicLong mapJobs = new AtomicLong(), mapNanos = new AtomicLong(), mapEdgeFlips = new AtomicLong(),
            mapNucleations = new AtomicLong(), mapScudFlips = new AtomicLong(), mapHeightSteps = new AtomicLong(),
            mapResets = new AtomicLong(), mapEvaluated = new AtomicLong();
    private final java.util.concurrent.atomic.AtomicLongArray mapFlipsByGroup =
            new java.util.concurrent.atomic.AtomicLongArray(CloudMap.GROUPS);
    private final AtomicLong dirtyRebuilds = new AtomicLong();
    private CumulusField field;
    private long fieldOwner;
    /** CM-4: the drawn shape of every cumulus by id, and the level each tile's cumulus part was last meshed at. */
    private final CumulusShapes shapes = new CumulusShapes();
    private final java.util.Map<Long, Integer> fairLods = new ConcurrentHashMap<>();
    private final AtomicLong shapeChanges = new AtomicLong();
    private volatile double detailScale = 1;
    private volatile boolean stormsAtCumulusLevel;
    private final AtomicLong builds = new AtomicLong(), dropped = new AtomicLong();

    /** Style A's mesher, with style A's light. */
    public StyleATileMesher() {
        this(STYLE_A_LIGHT);
    }

    /** A mesher whose builds are shaded with {@code lighting} (null is style A's own), with a cloud map of its own. */
    public StyleATileMesher(Lighting lighting) {
        this(lighting, new CloudMap(0, 0, 0));
    }

    /**
     * A mesher whose decks are meshed from {@code map} (CM-3; a null map is a fresh one). The map is thread-confined to the
     * worker thread: {@link CloudWorker.Kind#MAP} jobs and tile jobs both run there.
     */
    public StyleATileMesher(Lighting lighting, CloudMap map) {
        this.lighting = lighting == null ? STYLE_A_LIGHT : lighting;
        this.map = map == null ? new CloudMap(0, 0, 0) : map;
    }

    /**
     * Sets the Cloud Detail scale: level-of-detail distances are multiplied by it (Low 0.5, Medium 1, High 1.5), and on
     * High storms use the cumulus level. Any thread. A scale outside (0, 4] is clamped.
     */
    public void detail(double scale, boolean stormsAtCumulusLevel) {
        double s = Double.isFinite(scale) ? Math.max(0.1, Math.min(4, scale)) : 1;
        this.detailScale = s;
        this.stormsAtCumulusLevel = stormsAtCumulusLevel;
    }

    /** Builds done. */
    public long builds() {
        return builds.get();
    }

    /** Faces dropped for an out-of-range cell, a foreign level or a corner off the grid (zero in a healthy sky). */
    public long dropped() {
        return dropped.get();
    }

    @Override
    public StyleABuild build(CloudWorker.Job job) {
        long t0 = System.nanoTime();
        List<StyleAPart> parts = new ArrayList<>(2);
        SceneSnapshot snapshot = job.snapshot();
        if (job.kind() == CloudWorker.Kind.MAP) {
            if (snapshot != null) {
                runMap(snapshot);
            }
        } else if (snapshot != null && snapshot.ready()) {
            if (job.kind() == CloudWorker.Kind.TILE && job.tile() != null) {
                prime(snapshot, job.tile());
                // Cleared before the copy is taken: a MAP job runs on this same thread, so no flip can slip in between.
                if (dirtyTiles.remove(SkyTileGrid.id(job.tile()))) {
                    dirtyRebuilds.incrementAndGet();
                }
                buildTile(snapshot, job.tile(), parts);
            } else if (job.kind() == CloudWorker.Kind.STORM && job.cell() != null) {
                buildCell(snapshot, job.cell(), job.key(), parts);
            }
        }
        builds.incrementAndGet();
        return new StyleABuild(job.key(), parts, (System.nanoTime() - t0) / 1e6);
    }

    // ---------------------------------------------------------------------------------------------------------------
    // Tiles
    // ---------------------------------------------------------------------------------------------------------------

    /** The two merged meshes of a tile and their levels (a level of -1 means no such part). For the packer's tests. */
    record TileMeshes(StyleAMesh fair, int fairLod, StyleAMesh deck, int deckLod) {}

    private void buildTile(SceneSnapshot snapshot, SkyTileGrid.TileKey key, List<StyleAPart> parts) {
        TileMeshes m = tileMeshes(snapshot, key);
        if (m.fairLod() >= 0) {
            addTilePart(StyleAPart.FAIR, m.fair(), m.fairLod(), key, parts);
        }
        if (m.deckLod() >= 0) {
            addTilePart(StyleAPart.DECK, m.deck(), m.deckLod(), key, parts);
        }
    }

    TileMeshes tileMeshes(SceneSnapshot snapshot, SkyTileGrid.TileKey key) {
        prime(snapshot, key);
        SceneSnapshot.View view = snapshot.view();
        int group = key.group();
        SceneSnapshot.Drift drift = view.drift(group);
        double camX = view.camX() - drift.x(), camY = view.camY(), camZ = view.camZ() - drift.z();
        double x0 = key.tx() * (double) SkyTileGrid.TILE, z0 = key.tz() * (double) SkyTileGrid.TILE;
        double x1 = x0 + SkyTileGrid.TILE, z1 = z0 + SkyTileGrid.TILE;
        double horizontal = SkyTileGrid.horizontalDistance(key, camX, camZ);
        long tileId = SkyTileGrid.id(key);

        // Cumulus: owned by the tile holding the centre, in cloud space. The field gives the TARGET; the drawn shape is the
        // kept entry of that id (CLOUD-MAP.md 2.5), which follows it by capped edge flips.
        List<CumulusInstance> clouds = cloudsOf(snapshot, key, x0, z0, x1, z1, horizontal);
        List<StyleAEnvelope> envelopes = new ArrayList<>();
        int fairLod = -1;
        List<CumulusShapes.Shape> kept = shapes.ofTile(tileId);
        if (!clouds.isEmpty() || !kept.isEmpty()) {
            double nearest = Double.POSITIVE_INFINITY;
            java.util.Set<Long> seen = new java.util.HashSet<>();
            for (CumulusInstance c : clouds) {
                seen.add(c.id());
                nearest = Math.min(nearest, cumulusDistance(c.x(), c.z(), c.radius(), c.baseY(), c.depth(), camX, camY, camZ));
            }
            for (CumulusShapes.Shape sh : kept) {
                if (!seen.contains(sh.id())) {
                    nearest = Math.min(nearest, cumulusDistance(sh.cx(), sh.cz(), sh.radius(), sh.baseY(),
                            sh.maxUnits() * (double) CumulusShapes.UNIT, camX, camY, camZ));
                }
            }
            fairLod = level(partId(tileId, StyleAPart.FAIR), nearest);
            fairLods.put(tileId, fairLod);
            if (advanceShapes(tileId, clouds, fairLod, snapshot.tick())) {
                shapeChanges.incrementAndGet();
            }
            for (CumulusShapes.Shape sh : shapes.ofTile(tileId)) {
                StyleAEnvelope e = CumulusShapeEnvelope.of(sh);
                if (e != null) {
                    envelopes.add(e);
                }
            }
        }
        int deckLod = mapDeck(key, x0, z0, camX, camY, camZ, tileId, envelopes);
        if (envelopes.isEmpty()) {
            return new TileMeshes(null, -1, null, -1);
        }
        StyleAMesher.Frame frame = lighting.frame(view.dayTime(), snapshot.cameraRain(), camX, camY, camZ);
        StyleAMesher.Scene scene = new StyleAMesher.Scene(envelopes, frame);
        StyleAMesh fair = null, deck = null;
        if (fairLod >= 0) {
            double reach = CUMULUS_REACH + StyleAMesher.cellSize(fairLod);
            fair = scene.mesh(x0 - reach, z0 - reach, x1 + reach, z1 + reach, kind -> kind == StyleAEnvelope.KIND_CUMULUS);
        }
        if (deckLod >= 0) {
            deck = scene.mesh(x0, z0, x1, z1, kind -> kind == StyleAEnvelope.KIND_DECK);
        }
        return new TileMeshes(fair, fair == null ? -1 : fairLod, deck, deck == null ? -1 : deckLod);
    }

    /** The cumulus whose centres the tile holds, in cloud space (low tiles within reach of the field). */
    private List<CumulusInstance> cloudsOf(SceneSnapshot snapshot, SkyTileGrid.TileKey key, double x0, double z0, double x1,
                                           double z1, double horizontal) {
        List<CumulusInstance> clouds = new ArrayList<>();
        SceneSnapshot.View view = snapshot.view();
        int group = key.group();
        if (group == CloudSource.GROUP_LOW && horizontal <= view.fieldRange() + cumulusReach()) {
            SceneSnapshot.Drift drift = view.drift(group);
            CumulusField f = field(snapshot);
            List<CumulusInstance> world = new ArrayList<>();
            f.collect(snapshot.asSource(group), Double.NaN, x0, z0, x1, z1, drift.x(), drift.z(), snapshot.tick(), world);
            for (CumulusInstance c : world) {
                clouds.add(new CumulusInstance(c.id(), c.x() - drift.x(), c.z() - drift.z(), c.radius(), c.depth(),
                        c.baseY(), c.growth(), c.lifePhase()));
            }
        }
        return clouds;
    }

    private static double cumulusDistance(double x, double z, double radius, double baseY, double depth, double camX,
                                          double camY, double camZ) {
        double dh = Math.max(0, Math.hypot(x - camX, z - camZ) - 1.6 * radius);
        double dv = Math.max(0, Math.max(baseY - camY, camY - (baseY + depth)));
        return Math.hypot(dh, dv);
    }

    /** Feeds the field's cumulus of one tile (the targets, at {@code lod}) to the kept shapes; true when any shape changed. */
    private boolean advanceShapes(long tileId, List<CumulusInstance> clouds, int lod, double weatherTick) {
        java.util.Map<Long, CumulusShapes.Target> targets = new java.util.HashMap<>();
        for (CumulusInstance c : clouds) {
            targets.put(c.id(), CumulusShapeEnvelope.targetOf(c, lod));
        }
        return shapes.advance(tileId, targets, lod, weatherTick / 20.0);
    }

    /** The kept cumulus shapes (tests, statistics). */
    CumulusShapes cumulusShapes() {
        return shapes;
    }

    /** Tile builds and MAP passes in which a kept cumulus shape changed so far. */
    public long cumulusShapeChanges() {
        return shapeChanges.get();
    }

    // ---------------------------------------------------------------------------------------------------------------
    // The cloud map (CM-3)
    // ---------------------------------------------------------------------------------------------------------------

    @Override
    public double cumulusReach() {
        return CUMULUS_REACH;
    }

    @Override
    public boolean mapDriven() {
        return true;
    }

    @Override
    public boolean tileDirty(long tileId) {
        return dirtyTiles.contains(tileId);
    }

    @Override
    public boolean tileMapped(long tileId) {
        return mapped.contains(tileId);
    }

    @Override
    public void markDirty(long tileId) {
        dirtyTiles.add(tileId);
    }

    @Override
    public void mapForget() {
        mapped.clear();
        dirtyTiles.clear();
        deckLods.clear();
        shapes.clear();
        fairLods.clear();
    }

    /**
     * Whether the level this tile's deck was meshed at is no longer the one the hysteresis rule gives at the camera now
     * (the cross-fade of a level change; render thread, reads only this mesher's records and the pure policy).
     */
    @Override
    public boolean levelStale(SkyTileGrid.TileKey key, double cloudCamX, double cloudCamZ) {
        return levelStale(key, cloudCamX, Double.NaN, cloudCamZ);
    }

    @Override
    public boolean levelStale(SkyTileGrid.TileKey key, double cloudCamX, double camY, double cloudCamZ) {
        DeckLevel r = deckLods.get(SkyTileGrid.id(key));
        if (r == null) {
            return false;
        }
        double dv = Double.isFinite(camY) && Double.isFinite(r.bottom())
                ? Math.max(0, Math.max(r.bottom() - camY, camY - r.top())) : r.dv();
        double d = Math.hypot(SkyTileGrid.horizontalDistance(key, cloudCamX, cloudCamZ), dv) / detailScale;
        return hysteresis(r.lod(), d) != r.lod();
    }

    /** {@link LodPolicy}'s hysteresis rule from a previous level, without touching the policy's memory. */
    private int hysteresis(int previous, double d) {
        int max = Math.min(StyleAEnvelope.MAX_LOD, policy.table().maxLevel());
        int level = Math.max(0, Math.min(max, previous));
        while (level > 0 && d <= LodPolicy.HYSTERESIS * policy.switchDistance(level - 1)) {
            level--;
        }
        while (level < max && d > policy.switchDistance(level)) {
            level++;
        }
        return level;
    }

    /** MAP jobs run, nanoseconds spent in them, and what their passes did (statistics). */
    public long mapJobs() { return mapJobs.get(); }

    public double mapMillis() { return mapNanos.get() / 1e6; }

    public long mapFlips() { return mapEdgeFlips.get() + mapNucleations.get() + mapScudFlips.get(); }

    public long mapEdgeFlips() { return mapEdgeFlips.get(); }

    public long mapNucleations() { return mapNucleations.get(); }

    public long mapHeightSteps() { return mapHeightSteps.get(); }

    public long mapResets() { return mapResets.get(); }

    /** Cell flips of one layer group (0 low, 1 mid, 2 high) so far. */
    public long mapFlipsOfGroup(int group) { return mapFlipsByGroup.get(group); }

    /** Tile rebuilds taken because the map marked them dirty so far. */
    public long dirtyRebuilds() { return dirtyRebuilds.get(); }

    public long mapCellsEvaluated() { return mapEvaluated.get(); }

    /** Tiles marked dirty and not yet re-meshed (tests). */
    public int dirtyTileCount() { return dirtyTiles.size(); }

    /**
     * One MAP job (worker thread): follows the captured target on the tiles of the snapshot (CLOUD-MAP.md 2.2) and marks the
     * sky tiles whose meshed region changed. A new source clears the map first. Passes of one group run together
     * ({@link MapRules#passTiles}), so the order of the tiles never matters.
     */
    private void runMap(SceneSnapshot snapshot) {
        long t0 = System.nanoTime();
        collectedClouds.clear();
        if (map.ensureSource(snapshot.sourceId(), snapshot.geometrySeed())) {
            mapForget();
        }
        if (map.ensureWrap(snapshot.wrapX(), snapshot.wrapZ())) {
            mapForget();
        }
        SceneSnapshot.View view = snapshot.view();
        long tick = (long) Math.floor(snapshot.tick());
        MapTarget target = new MapTarget(snapshot);
        for (int group = 0; group < CloudMap.GROUPS; group++) {
            List<SkyTileGrid.TileKey> keys = new ArrayList<>();
            for (SkyTileGrid.TileKey key : snapshot.tiles()) {
                if (key.group() == group) {
                    keys.add(key);
                }
            }
            if (keys.isEmpty()) {
                continue;
            }
            SceneSnapshot.Drift drift = view.drift(group);
            map.recentre(group, view.camX() - drift.x(), view.camZ() - drift.z());
            List<MapTile> tiles = new ArrayList<>(keys.size());
            for (SkyTileGrid.TileKey key : keys) {
                for (int level = 0; level < CloudMap.LEVELS; level++) {
                    if (map.tileAuthoritative(group, level, key.tx(), key.tz())) {
                        tiles.add(new MapTile(group, level, key.tx(), key.tz()));
                        break;
                    }
                }
            }
            for (MapRules.Result r : MapRules.passTiles(map, group, tick, target, tiles)) {
                mapEvaluated.addAndGet(r.evaluated());
                mapResets.addAndGet(r.resets());
                mapFlipsByGroup.addAndGet(group, (long) r.edgeFlips() + r.nucleations() + r.scudFlips());
                mapEdgeFlips.addAndGet(r.edgeFlips());
                mapNucleations.addAndGet(r.nucleations());
                mapScudFlips.addAndGet(r.scudFlips());
                mapHeightSteps.addAndGet(r.heightSteps());
            }
            for (SkyTileGrid.TileKey key : keys) {
                mapped.add(SkyTileGrid.id(key));
            }
            if (group == CloudSource.GROUP_LOW) {
                advanceCumulus(snapshot, keys);
            }
        }
        map.drainDirty((tile, changes) -> {
            long id = SkyTileGrid.id(new SkyTileGrid.TileKey(tile.group(), tile.tx(), tile.tz()));
            DeckLevel built = deckLods.get(id);
            if (built == null) {
                dirtyTiles.add(id);
                return;
            }
            // A tile meshed at level n reads level n (a coarser authoritative level, upsampled, when n is finer than it):
            // a change at a finer level than n, or at a derived coarser level, leaves its bytes as they were.
            int read = Math.min(CloudMap.LEVELS - 1, built.lod());
            if (tile.level() == read || (tile.level() > read
                    && map.tileAuthoritative(tile.group(), tile.level(), tile.tx(), tile.tz()))) {
                dirtyTiles.add(id);
            }
        });
        // Neighbour edits can change the taper even when this tile's own words did not change.
        if (lighting == STYLE_A_LIGHT) {
            for (SkyTileGrid.TileKey key : snapshot.tiles()) {
                if (key.group() != CloudSource.GROUP_MID) continue;
                long id = SkyTileGrid.id(key);
                DeckLevel built = deckLods.get(id);
                if (built != null && built.bankBorder() != 0 && !dirtyTiles.contains(id)
                        && built.bankBorder() != RainBank.border(map, built.lod(), key.tx(), key.tz())) {
                    dirtyTiles.add(id);
                }
            }
        }
        mapJobs.incrementAndGet();
        mapNanos.addAndGet(System.nanoTime() - t0);
    }

    /**
     * CM-4: moves the kept cumulus shapes of the snapshot's low tiles toward their targets and marks the tiles whose shape
     * changed, so a tile is rebuilt for a cumulus edge flip and for nothing else.
     */
    private void advanceCumulus(SceneSnapshot snapshot, List<SkyTileGrid.TileKey> keys) {
        SceneSnapshot.View view = snapshot.view();
        SceneSnapshot.Drift drift = view.drift(CloudSource.GROUP_LOW);
        double camX = view.camX() - drift.x(), camZ = view.camZ() - drift.z();
        for (SkyTileGrid.TileKey key : keys) {
            long id = SkyTileGrid.id(key);
            double x0 = key.tx() * (double) SkyTileGrid.TILE, z0 = key.tz() * (double) SkyTileGrid.TILE;
            double horizontal = SkyTileGrid.horizontalDistance(key, camX, camZ);
            List<CumulusInstance> clouds = cloudsOf(snapshot, key, x0, z0, x0 + SkyTileGrid.TILE, z0 + SkyTileGrid.TILE,
                    horizontal);
            collectedClouds.put(id, clouds);
            if (clouds.isEmpty() && shapes.ofTile(id).isEmpty()) {
                continue;
            }
            Integer lod = fairLods.get(id);
            int level = lod != null ? lod : Math.min(StyleAEnvelope.MAX_LOD, policy.levelAt(horizontal / detailScale));
            if (advanceShapes(id, clouds, level, snapshot.tick())) {
                shapeChanges.incrementAndGet();
                dirtyTiles.add(id);
            }
        }
    }

    /**
     * The cumulus (cloud-space coordinates, drift removed) that the latest MAP job collected for a low tile, or null when
     * that job did not reach the tile. Style B's MAP job reads them instead of collecting the same field a second time
     * (the collection is the expensive part of a MAP job and it starved the tile jobs). Worker thread only.
     */
    public List<CumulusInstance> collectedClouds(long tileId) {
        return collectedClouds.get(tileId);
    }

    /**
     * A tile built before any MAP job has seen it (direct use, tests): one MAP pass over the snapshot first, so the map holds
     * the tile's first sight (CLOUD-MAP.md 2.2 "reset"). The worker never builds an unmapped tile, so this is a no-op there.
     */
    public void prime(SceneSnapshot snapshot, SkyTileGrid.TileKey tile) {
        if (snapshot != null && snapshot.ready() && tile != null && !mapped.contains(SkyTileGrid.id(tile))) {
            runMap(snapshot);
        }
    }

    /** One tile's deck cells for another mesher (style B's voxel decks): the map words of one level and the height extent. */
    public record DeckCells(int[] words, int cells, int level, double lowest, double highest) {}

    /** The deck cells of {@code key} at map level {@code level} (0 to 3), or null when no cell of the tile is on. */
    public DeckCells deckCells(SkyTileGrid.TileKey key, int level) {
        int read = Math.max(0, Math.min(CloudMap.LEVELS - 1, level));
        TileMapView view = map.copyTile(key.group(), read, key.tx(), key.tz());
        int[] words = view.wordsCopy();
        double[] extent = MapEnvelope.extent(words);
        if (extent == null) {
            deckLods.remove(SkyTileGrid.id(key));
            return null;
        }
        return new DeckCells(words, view.cells(), read, extent[0], extent[1]);
    }

    /** Records that another mesher built a tile's deck from map level {@code level}, so only changes there mark it dirty. */
    public void noteDeckRead(long tileId, int level, double dv) {
        deckLods.put(tileId, new DeckLevel(Math.max(0, Math.min(CloudMap.LEVELS - 1, level)), dv, 0, Double.NaN, Double.NaN));
    }

    /** Takes the tile's dirty mark before another mesher copies its map region (counted as a dirty rebuild when it was set). */
    public void takeDirty(long tileId) {
        if (dirtyTiles.remove(tileId)) {
            dirtyRebuilds.incrementAndGet();
        }
    }

    /** Forgets the deck record of a tile (it has no deck now). */
    public void forgetDeckRead(long tileId) {
        deckLods.remove(tileId);
    }

    /** The deck of one tile from the map; returns its level, or -1 when no cell of the tile is on. */
    private int mapDeck(SkyTileGrid.TileKey key, double x0, double z0, double camX, double camY, double camZ, long tileId,
                        List<StyleAEnvelope> out) {
        double nx = Math.max(x0, Math.min(x0 + SkyTileGrid.TILE, camX)), nz = Math.max(z0, Math.min(z0 + SkyTileGrid.TILE, camZ));
        double dh = Math.hypot(nx - camX, nz - camZ);
        DeckLevel last = deckLods.get(tileId);
        int guess = last != null ? last.lod() : Math.min(StyleAEnvelope.MAX_LOD, policy.levelAt(dh / detailScale));
        int read = Math.min(CloudMap.LEVELS - 1, guess);
        TileMapView view = map.copyTile(key.group(), read, key.tx(), key.tz());
        int[] words = view.wordsCopy();
        double[] extent = MapEnvelope.extent(words);
        if (extent == null) {
            deckLods.remove(tileId);
            return -1;
        }
        double bottom = extent[0] - DeckField.MAX_DEPTH;
        double dv = Math.max(0, Math.max(bottom - camY, camY - extent[1]));
        int lod = level(partId(tileId, StyleAPart.DECK), Math.hypot(dh, dv));
        int lodRead = Math.min(CloudMap.LEVELS - 1, lod);
        if (lodRead != read) {
            view = map.copyTile(key.group(), lodRead, key.tx(), key.tz());
            words = view.wordsCopy();
        }
        int cells = view.cells();
        if (lod > CloudMap.LEVELS - 1) {
            words = MapEnvelope.wordsAt(words, cells, lod, tileId);
            cells /= 2;
        }
        boolean rainBank = lighting == STYLE_A_LIGHT && key.group() == CloudSource.GROUP_MID && lod < CloudMap.LEVELS
                && RainBank.shape(words, map, lod, key.tx(), key.tz());
        StyleAEnvelope env = MapEnvelope.of(words, cells, lod, x0, z0, rainBank);
        // Even a wholly deferred tile can reappear solely because a neighbouring
        // tile filled in. Keep its halo dependency until the next map pass.
        deckLods.put(tileId, new DeckLevel(lod, dv, rainBank ? RainBank.border(map, lod, key.tx(), key.tz()) : 0,
                bottom, extent[1]));
        if (env == null) return -1;
        out.add(env);
        return lod;
    }
    /** Packs a tile part on its level's absolute grid, with a stable origin for retreating fine mid decks. */
    private void addTilePart(int kind, StyleAMesh mesh, int lod, SkyTileGrid.TileKey key, List<StyleAPart> parts) {
        if (mesh.count() == 0) {
            return;
        }
        double cell = StyleAMesher.cellSize(lod), layer = StyleAMesher.layerSize(lod);
        double ox, oy, oz;
        if (kind == StyleAPart.DECK && lighting == STYLE_A_LIGHT && lod == 0 && key.group() == CloudSource.GROUP_MID) {
            // A receding bank can move the mesh minimum past outgoing faces.
            // Negative packed indices lose those faces before the dissolve.
            // Reserve the whole tile and the same scud margin as MapEnvelope.
            ox = key.tx() * (double) SkyTileGrid.TILE;
            oz = key.tz() * (double) SkyTileGrid.TILE;
            oy = StyleAPacker.gridFloor(CloudMap.Y0 - 24, 0, layer);
        } else {
            double[] b = StyleAPacker.bounds(mesh);
            ox = StyleAPacker.gridFloor(b[0], 0, cell);
            oy = StyleAPacker.gridFloor(b[1], 0, layer);
            oz = StyleAPacker.gridFloor(b[2], 0, cell);
        }
        StyleAPacker.Result r = StyleAPacker.pack(mesh, lod, ox, oy, oz, Double.NEGATIVE_INFINITY, Double.POSITIVE_INFINITY);
        add(kind, r, lod, key, ox, oy, oz, cell, layer, false, false, 0, 0, 0, 0, 0, parts);
    }

    // ---------------------------------------------------------------------------------------------------------------
    // Storms and cells
    // ---------------------------------------------------------------------------------------------------------------

    private void buildCell(SceneSnapshot snapshot, CloudCell cell, long key, List<StyleAPart> parts) {
        SceneSnapshot.View view = snapshot.view();
        double camX = view.camX(), camY = view.camY(), camZ = view.camZ();
        double velX = finite(cell.vx()) / 20.0, velZ = finite(cell.vz()) / 20.0;
        double built = snapshot.tick();
        StyleAMesher.Frame frame = lighting.frame(view.dayTime(), snapshot.cameraRain(), camX, camY, camZ);
        if (cell.kind() == CloudCell.KIND_FAIR_CUMULUS) {
            CumulusInstance c = new CumulusInstance(cell.id(), cell.x(), cell.z(), cell.r(), cell.topY() - cell.baseY(),
                    cell.baseY(), 1, 0);
            double dh = Math.max(0, Math.hypot(c.x() - camX, c.z() - camZ) - c.radius());
            double dv = Math.max(0, Math.max(c.baseY() - camY, camY - (c.baseY() + c.depth())));
            int lod = level(partId(key, StyleAPart.CELL_CUMULUS), Math.hypot(dh, dv));
            StyleAEnvelope env = StyleAEnvelope.cumulus(c, lod);
            if (env == null) {
                return;
            }
            StyleAMesh mesh = new StyleAMesher.Scene(List.of(env), frame).mesh(env.minX() - env.cellSize(),
                    env.minZ() - env.cellSize(), env.maxX() + env.cellSize(), env.maxZ() + env.cellSize());
            double size = env.cellSize(), layer = env.layerSize();
            double ox = StyleAPacker.gridFloor(env.minX(), 0, size), oz = StyleAPacker.gridFloor(env.minZ(), 0, size);
            double oy = env.originY();
            StyleAPacker.Result r = StyleAPacker.pack(mesh, lod, ox, oy, oz, Double.NEGATIVE_INFINITY, Double.POSITIVE_INFINITY);
            add(StyleAPart.CELL_CUMULUS, r, lod, null, ox, oy, oz, size, layer, false, false, cell.x(), cell.z(), velX,
                    velZ, built, parts);
            return;
        }
        // Both meshes in a live dissolve must use the same lattice relative to the
        // moving cell. A fixed world lattice jumps a facet whenever the pivot moves.
        double cx = stormCoordinate(cell.x());
        double cz = stormCoordinate(cell.z());
        StormVolume volume = StormVolume.ofAt(cell, 0, 0);
        double ground = snapshot.groundY(cell.x(), cell.z());
        if (!Double.isFinite(ground)) {
            ground = CloudGeometry.SEA_Y;
        }
        double d = Math.max(0, Math.hypot(cx - camX, cz - camZ)
                - StyleAMesher.STORM_LOD_CENTRE_FRACTION * Math.max(0, volume.radius()));
        int cumulusLod = level(partId(key, StyleAPart.STORM), d);
        // Nearby shallow command cells may have only one or two standard storm layers.
        // Use the existing near cumulus grid while small. Low and distant levels retain their budgets.
        boolean shallow = cell.kind() == CloudCell.KIND_COMMANDED && cumulusLod == 0 && detailScale >= 1
                && volume.radius() < 1000 && volume.anvilReach() < volume.radius() && volume.topY() - volume.baseY() < 80;
        if (stormsAtCumulusLevel || shallow) {
            cumulusLod -= 1;
        }
        // A storm wider than the packed grid holds is meshed one level coarser until it fits (counted if it never does).
        SupercellProfile profile = SupercellProfile.forPackedStorm(cell, volume, ground);
        StyleAEnvelope.Storm env = null;
        for (int lod = cumulusLod; ; lod++) {
            env = (StyleAEnvelope.Storm) StyleAEnvelope.storm(volume, ground, lod, profile, cell.kind() == CloudCell.KIND_COMMANDED);
            if (env == null || env.lod() >= StyleAEnvelope.MAX_LOD
                    || (env.maxX() - env.minX()) / env.cellSize() <= MAX_OBJECT_CELLS) {
                break;
            }
        }
        if (env == null) {
            return;
        }
        StyleAMesh mesh = new StyleAMesher.Scene(List.of(env), frame).mesh(env.minX() - env.cellSize(),
                env.minZ() - env.cellSize(), env.maxX() + env.cellSize(), env.maxZ() + env.cellSize());
        int lod = env.lod();
        double size = env.cellSize(), layer = env.layerSize();
        double ox = StyleAPacker.gridFloor(env.minX(), 0, size), oz = StyleAPacker.gridFloor(env.minZ(), 0, size);
        double base = env.drawnBaseY();
        StyleAPacker.Result upper = StyleAPacker.pack(mesh, lod, ox, base, oz, base, Double.POSITIVE_INFINITY);
        // Restore the world origin once after packing. Keep the original pivot for
        // bounds, advection and the far storm stretch on both sides of the join.
        add(StyleAPart.STORM, upper, lod, null, cx + ox, base, cz + oz, size, layer, true, false,
                cx, cz, velX, velZ, built, parts);
        StyleAPacker.Result foot = StyleAPacker.pack(mesh, lod, ox, env.originY(), oz, Double.NEGATIVE_INFINITY, base);
        add(StyleAPart.STORM_FOOT, foot, lod, null, cx + ox, env.originY(), cz + oz, size, layer, false, true,
                cx, cz, velX, velZ, built, parts);
    }

    private void add(int kind, StyleAPacker.Result r, int lod, SkyTileGrid.TileKey tile, double ox, double oy, double oz,
                     double cell, double layer, boolean stretch, boolean widenOnly, double pivotX, double pivotZ,
                     double velX, double velZ, double built, List<StyleAPart> parts) {
        long bad = r.foreignLevel() + r.outOfRange() + r.misaligned();
        if (bad > 0) {
            dropped.addAndGet(bad);
        }
        if (r.empty()) {
            return;
        }
        PackedTile mesh = new PackedTile(0, PackedTile.Faces.of(r.packed()), null, ox, oy, oz, (float) cell, (float) layer,
                (float) cell);
        parts.add(new StyleAPart(kind, mesh, lod, r.faces(), tile,
                ox + r.minX() * cell, oy + r.minY() * layer, oz + r.minZ() * cell,
                ox + r.maxX() * cell, oy + r.maxY() * layer, oz + r.maxZ() * cell,
                stretch, widenOnly, pivotX, pivotZ, velX, velZ, built));
    }

    // ---------------------------------------------------------------------------------------------------------------

    /** The level of one part at its nearest distance, with hysteresis, scaled by the detail and capped at A's max. */
    private int level(long id, double distance) {
        double d = Double.isFinite(distance) ? Math.max(0, distance) / detailScale : LodPolicy.MAX_DISTANCE;
        synchronized (lock) {
            if (policy.size() > 50_000) {
                policy.clear();
            }
            return Math.min(StyleAEnvelope.MAX_LOD, policy.update(id, d));
        }
    }

    private CumulusField field(SceneSnapshot snapshot) {
        synchronized (lock) {
            if (field == null || fieldOwner != snapshot.sourceId() || field.seed() != snapshot.geometrySeed()) {
                fieldOwner = snapshot.sourceId();
                field = new CumulusField(snapshot.geometrySeed());
                shapes.clear();
            }
            return field;
        }
    }

    /** A level-of-detail id for one part of one object. */
    static long partId(long key, int part) {
        return mix(SALT_PART + part, key, part);
    }

    private static double stormCoordinate(double v) {
        // Match StormVolume's world coordinate bounds even for malformed samples.
        return Double.isNaN(v) ? 0 : Math.clamp(v, -StormVolume.COORDINATE_MAX, StormVolume.COORDINATE_MAX);
    }

    private static double finite(double v) {
        return Double.isFinite(v) ? v : 0;
    }

    private static long mix(long seed, long a, long b) {
        long z = seed + 0x9E3779B97F4A7C15L * a;
        z = (z ^ (z >>> 30)) * 0xBF58476D1CE4E5B9L;
        z = (z ^ (z >>> 27)) * 0x94D049BB133111EBL;
        z ^= z >>> 31;
        z ^= b * 0x94D049BB133111EBL;
        z = (z ^ (z >>> 30)) * 0xBF58476D1CE4E5B9L;
        z = (z ^ (z >>> 27)) * 0x94D049BB133111EBL;
        return z ^ (z >>> 31);
    }

    private static double unit(long h) {
        return (h >>> 11) * 0x1.0p-53;
    }
}
