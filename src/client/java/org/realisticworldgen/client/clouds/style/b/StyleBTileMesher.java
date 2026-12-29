package org.realisticworldgen.client.clouds.style.b;

import org.realisticworldgen.client.clouds.CloudCell;
import org.realisticworldgen.client.clouds.CloudOptionValues.CloudDetail;
import org.realisticworldgen.client.clouds.CloudSource;
import org.realisticworldgen.client.clouds.CumulusField;
import org.realisticworldgen.client.clouds.CumulusInstance;
import org.realisticworldgen.client.clouds.map.CumulusShapes;
import org.realisticworldgen.client.clouds.DeckField;
import org.realisticworldgen.client.clouds.LodPolicy;
import org.realisticworldgen.client.clouds.SceneSnapshot;
import org.realisticworldgen.client.clouds.SkyTileGrid;
import org.realisticworldgen.client.clouds.StormVolume;
import org.realisticworldgen.client.clouds.gpu.CloudWorker;
import org.realisticworldgen.client.clouds.gpu.PackedTile;
import org.realisticworldgen.client.clouds.map.CloudMap;
import org.realisticworldgen.client.clouds.map.MapLevels;
import org.realisticworldgen.client.clouds.style.a.StyleABuild;
import org.realisticworldgen.client.clouds.style.a.SupercellProfile;
import org.realisticworldgen.client.clouds.style.a.StyleAMesher;
import org.realisticworldgen.client.clouds.style.a.StyleAPart;
import org.realisticworldgen.client.clouds.style.a.StyleATileMesher;
import org.realisticworldgen.planet.atmosphere.CloudGeometry;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicLong;

/**
 * Style B's worker-side builder (CLOUD-RENDERER.md 1.4, 1.9 and 2.3, task CR15): one {@link CloudWorker.Job} in, the packed
 * parts of one sky tile or one storm out, each with a solid body and a translucent rim shell. It reads only the job and its
 * immutable {@link SceneSnapshot}. Its output is a {@link StyleABuild} of {@link StyleAPart}s, so style A's bookkeeping
 * ({@code StyleAObjects}) places, dissolves and draws them, rims included.
 *
 * <p><b>Parts.</b> As style A's: a tile's cumulus ({@link StyleAPart#FAIR}, the low group within the field range, every
 * cloud whose centre the tile holds, drawn whole) and its decks ({@link StyleAPart#DECK}, the cells of the cloud map
 * (CLOUD-MAP.md 2.3 and 2.9), never the weather field, with scud under a raining deck); a storm ({@link StyleAPart#STORM}, stretched by
 * E(d) about its drawn base) or a lone fair cumulus cell ({@link StyleAPart#CELL_CUMULUS}). Tiles are in their layer group's
 * cloud space, storms in world space at the snapshot's tick.
 *
 * <p><b>Level of detail.</b> One voxel size per part (design 1.4: one object, one level): level {@code n} is a voxel of
 * {@code 2·2ⁿ} blocks, chosen from the part's nearest point by B's distance table ({@link PuffyVoxeliser#LOD_DIST}: 300,
 * 900, 2,400 and 6,000 blocks, the steps design 1.4 gives for style B), divided by the Cloud Detail scale, with the shared
 * hysteresis ({@link LodPolicy#HYSTERESIS}: back to a finer level only at 0.9 of its switch distance). Storms take one level
 * coarser ({@link LodPolicy#STORM_EXTRA_LEVELS}).
 * <ul>
 *   <li><b>Far as A</b> (2.3): a part at level {@link #FAR_LEVEL} (32-block voxels, about 6 km and beyond) is meshed by
 *       {@link StyleATileMesher} at A's level for its distance, lit with B's palette ({@link #farLight}), with no rims. Its
 *       lod is reported as {@link #A_LOD_BASE} plus A's level, so a hand-over between the two meshers dissolves.</li>
 *   <li><b>Detail</b> (2.3): Low doubles B's voxel sizes (one level coarser) and sends level {@link #FAR_LEVEL_LOW} and up to
 *       A; Medium uses the table; High stretches every distance by 1.5, so the 2-block tier reaches 450 blocks.</li>
 *   <li><b>Memory bound.</b> A part whose voxel grid would exceed {@link #MAX_VOXELS} voxels
 *       ({@link PuffyVoxeliser#estimateVoxels}), or whose packed grid would exceed {@link org.realisticworldgen.client.clouds.PackedFace}'s
 *       1,024 cells across, is built one level coarser until it fits (counted in {@link #coarsened}); past the far level it
 *       goes to A. So a closed deck overhead (S3) or a wide storm never asks the worker for hundreds of megabytes.</li>
 *   <li><b>Memory pressure</b> ({@link #pressure}, from {@link StyleBBudget}): each step sends one more outer ring of deck
 *       parts to A (level 3, then level 2), before the budget steps Detail down.</li>
 * </ul>
 *
 * <p>Thread-safe in the way the worker needs: {@link #build} runs on the worker's one thread; {@link #detail} may be called
 * from the render thread. Nothing throws on a numeric range: non-finite inputs are replaced by the snapshot, the shapes and
 * the packer, and counted there.
 */
public final class StyleBTileMesher implements CloudWorker.Mesher<StyleABuild> {
    /** The level from which a part is meshed by style A (32-block voxels, design 2.3), on Detail Medium and High. */
    public static final int FAR_LEVEL = 4;
    /** The same on Detail Low (design 2.3: "the far-as-A threshold drops to n ≥ 3"). */
    public static final int FAR_LEVEL_LOW = 3;
    /** A part meshed by style A reports this plus A's level as its lod, so it never equals a B voxel level. */
    public static final int A_LOD_BASE = 100;
    /** One MAP job's time for the cumulus of tiles it has not seen yet (first sights; no tile job runs for them meanwhile). */
    private static final long CUMULUS_FIRST_BUDGET_NANOS = 400_000_000L;
    /** One MAP job's time for refreshing the cumulus of tiles already seen. */
    private static final long CUMULUS_REFRESH_BUDGET_NANOS = 30_000_000L;
    /** The MAP job counter, and per low tile the job that last advanced its cumulus (worker thread). */
    private long cumulusSeq;
    private final java.util.Map<Long, Long> cumulusStamp = new java.util.HashMap<>();
    /** Low tiles in range whose cumulus the worker has not advanced yet (read by the render thread's tileMapped). */
    private final java.util.Set<Long> cumulusPending = java.util.concurrent.ConcurrentHashMap.newKeySet();
    private final java.util.Map<Long, CachedTarget> targetCache = new java.util.HashMap<>();
    /** Most voxels one part may allocate (7 bytes each in the voxeliser: about 21 MB at the bound). */
    public static final long MAX_VOXELS = 3_000_000;
    /** Most packed cells across a part (PackedFace's 10-bit X and Z). */
    static final int MAX_CELLS = 1000;
    /** Storm parts reach this fraction of the radius toward the camera for the level, as style A's. */
    static final double STORM_LOD_CENTRE_FRACTION = 0.25;

    private static final long SALT_PART = 0x5B1E_7A11L;

    /** Style A's mesher on the same cloud map: runs the MAP jobs, owns the dirty marks and meshes the far parts. */
    private final StyleATileMesher far;
    private final Object lock = new Object();
    /** What a tile's deck was last built with: the shown level, the hysteresis level, and its original height interval. */
    private record DeckRecord(int shown, int base, double dv, double bottom, double top) {}
    private final Map<Long, DeckRecord> deckRecords = new java.util.concurrent.ConcurrentHashMap<>();
    private final Map<Long, Integer> levels = new HashMap<>();
    private CumulusField field;
    private long fieldOwner;
    /** CM-4: the drawn shape of every cumulus by id, and the puffy surface last built for each id. */
    private final CumulusShapes cumulusShapes = new CumulusShapes();
    private final java.util.Map<Long, PuffyShapes.Cumulus> inners = new java.util.concurrent.ConcurrentHashMap<>();
    private volatile double detailScale = 1;
    private volatile int levelShift;
    private volatile int farLevel = FAR_LEVEL;
    private volatile int pressure;
    private final AtomicLong builds = new AtomicLong(), dropped = new AtomicLong(), coarsened = new AtomicLong(),
            farParts = new AtomicLong(), voxelParts = new AtomicLong(), buildNanos = new AtomicLong(),
            slowestNanos = new AtomicLong();

    /** Style B's mesher with a cloud map of its own (tests). */
    public StyleBTileMesher() {
        this(new CloudMap(0, 0, 0));
    }

    /** Style B's mesher: its decks are voxelised from {@code map}, which is thread-confined to the worker thread. */
    public StyleBTileMesher(CloudMap map) {
        this.far = new StyleATileMesher(StyleBTileMesher::farLight, map);
    }

    /**
     * Sets the Cloud Detail (any thread): Low doubles the voxel sizes and meshes level 3 and up as A; Medium is the table;
     * High stretches the distances by 1.5. Style A's far mesher gets A's own detail scale. Null is Medium.
     */
    public void detail(CloudDetail detail) {
        CloudDetail d = detail == null ? CloudDetail.MEDIUM : detail;
        detailScale = d == CloudDetail.HIGH ? 1.5 : 1;
        levelShift = d == CloudDetail.LOW ? 1 : 0;
        farLevel = d == CloudDetail.LOW ? FAR_LEVEL_LOW : FAR_LEVEL;
        far.detail(d == CloudDetail.LOW ? 0.5 : d == CloudDetail.HIGH ? 1.5 : 1, d == CloudDetail.HIGH);
    }

    /**
     * Sets the memory pressure from {@link StyleBBudget#pressure} (any thread): deck parts from level
     * {@code farLevel - pressure} (never under 1) are meshed by style A, the outermost voxel ring first (design 1.4: coarsen
     * from the outside in before the Detail step). Tiles pick it up as they rebuild; the hand-over dissolves.
     */
    public void pressure(int p) {
        pressure = Math.max(0, Math.min(StyleBBudget.MAX_PRESSURE, p));
    }

    /** The level from which deck parts go to style A under the current Detail and pressure. */
    int deckFarLevel() {
        return Math.max(1, farLevel - pressure);
    }

    /** Builds done. */
    public long builds() {
        return builds.get();
    }

    /** Faces dropped for a cell outside the packed grid, here or in the far mesher (zero in a healthy sky). */
    public long dropped() {
        return dropped.get() + far.dropped();
    }

    /** Parts built one level coarser than their distance asked, to stay within {@link #MAX_VOXELS} or the packed grid. */
    public long coarsened() {
        return coarsened.get();
    }

    /** Parts meshed by style A (far, or too large for voxels). */
    public long farParts() {
        return farParts.get();
    }

    /** Parts meshed as voxels. */
    public long voxelParts() {
        return voxelParts.get();
    }

    /** Worker time spent in {@link #build}, in milliseconds, since construction. */
    public double buildMillis() {
        return buildNanos.get() / 1e6;
    }

    /** The slowest single build, in milliseconds. */
    public double slowestBuildMillis() {
        return slowestNanos.get() / 1e6;
    }

    @Override
    public StyleABuild build(CloudWorker.Job job) {
        long t0 = System.nanoTime();
        List<StyleAPart> parts = new ArrayList<>(2);
        SceneSnapshot snapshot = job.snapshot();
        if (job.kind() == CloudWorker.Kind.MAP) {
            if (snapshot != null) {
                if (snapshot.ready()) {
                    for (SkyTileGrid.TileKey k : eligibleLowTiles(snapshot)) {
                        if (!cumulusStamp.containsKey(SkyTileGrid.id(k))) {
                            cumulusPending.add(SkyTileGrid.id(k));
                        }
                    }
                }
                far.build(job);
                advanceCumulus(snapshot);
            }
        } else if (snapshot != null && snapshot.ready()) {
            Far lazy = new Far(job);
            if (job.kind() == CloudWorker.Kind.TILE && job.tile() != null) {
                far.prime(snapshot, job.tile());
                // Cleared before the copy is taken: a MAP job runs on this same thread, so no flip can slip in between.
                far.takeDirty(SkyTileGrid.id(job.tile()));
                buildTile(snapshot, job.tile(), lazy, parts);
            } else if (job.kind() == CloudWorker.Kind.STORM && job.cell() != null) {
                buildCell(snapshot, job.cell(), job.key(), lazy, parts);
            }
        }
        builds.incrementAndGet();
        long spent = System.nanoTime() - t0;
        buildNanos.addAndGet(spent);
        slowestNanos.accumulateAndGet(spent, Math::max);
        return new StyleABuild(job.key(), parts, spent / 1e6);
    }

    // ---------------------------------------------------------------------------------------------------------------
    // The cloud map (CM-5): B's decks are built from the same map as A's, and rebuilt only when it changed
    // ---------------------------------------------------------------------------------------------------------------

    @Override
    public double cumulusReach() {
        return StyleATileMesher.CUMULUS_REACH;
    }

    @Override
    public boolean mapDriven() {
        return true;
    }

    @Override
    public boolean tileDirty(long tileId) {
        return far.tileDirty(tileId);
    }

    @Override
    public boolean tileMapped(long tileId) {
        // A low tile is built only once its cumulus have been seen, so its first build holds them (no pop when they follow).
        return far.tileMapped(tileId) && !cumulusPending.contains(tileId);
    }

    @Override
    public void markDirty(long tileId) {
        far.markDirty(tileId);
    }

    @Override
    public void mapForget() {
        far.mapForget();
        deckRecords.clear();
        cumulusShapes.clear();
        inners.clear();
        cumulusStamp.clear();
        cumulusPending.clear();
        targetCache.clear();
    }

    /**
     * Whether the level this tile's deck was built at is no longer the one B's hysteresis gives at the camera now (the
     * cross-fade of a level change; render thread, reads only this mesher's records and the pure rule).
     */
    @Override
    public boolean levelStale(SkyTileGrid.TileKey key, double cloudCamX, double cloudCamZ) {
        return levelStale(key, cloudCamX, Double.NaN, cloudCamZ);
    }

    @Override
    public boolean levelStale(SkyTileGrid.TileKey key, double cloudCamX, double camY, double cloudCamZ) {
        DeckRecord r = deckRecords.get(SkyTileGrid.id(key));
        if (r == null) {
            return false;
        }
        double dv = Double.isFinite(camY)
                ? Math.max(0, Math.max(r.bottom() - camY, camY - r.top())) : r.dv();
        double d = Math.hypot(SkyTileGrid.horizontalDistance(key, cloudCamX, cloudCamZ), dv) / detailScale;
        return levelFor(d, r.base()) != r.base();
    }

    /** The style A mesher that owns the map passes and the dirty marks (tests, statistics). */
    public StyleATileMesher mapMesher() {
        return far;
    }

    /**
     * Moves the kept cumulus shapes of the snapshot's low tiles toward their targets and marks the tiles whose shape
     * changed, so a tile is rebuilt for a cumulus edge flip and for nothing else (as style A's MAP job does).
     */
    private void advanceCumulus(SceneSnapshot snapshot) {
        if (!snapshot.ready()) {
            return;
        }
        SceneSnapshot.View view = snapshot.view();
        SceneSnapshot.Drift drift = view.drift(CloudSource.GROUP_LOW);
        double camX = view.camX() - drift.x(), camZ = view.camZ() - drift.z();
        // Tiles never advanced first (nearest first: their first build waits for them), then the others oldest first. The
        // target of a cumulus (PuffyGate.targetOf) costs about a millisecond a cloud, so a job runs against a time budget
        // and the rest waits for the next job: a refresh of a tile is a slow drift, a first sight is not.
        List<SkyTileGrid.TileKey> due = eligibleLowTiles(snapshot);
        due.sort(java.util.Comparator
                .comparingInt((SkyTileGrid.TileKey k) -> cumulusStamp.containsKey(SkyTileGrid.id(k)) ? 1 : 0)
                .thenComparingLong(k -> cumulusStamp.getOrDefault(SkyTileGrid.id(k), 0L))
                .thenComparingDouble(k -> SkyTileGrid.horizontalDistance(k, camX, camZ)));
        long start = System.nanoTime();
        long seq = ++cumulusSeq;
        for (SkyTileGrid.TileKey key : due) {
            long tileId = SkyTileGrid.id(key);
            boolean first = !cumulusStamp.containsKey(tileId);
            long spent = System.nanoTime() - start;
            if (spent > (first ? CUMULUS_FIRST_BUDGET_NANOS : CUMULUS_REFRESH_BUDGET_NANOS)) {
                break; // the rest are due at the next job (first sights sort before refreshes)
            }
            double x0 = key.tx() * (double) SkyTileGrid.TILE, z0 = key.tz() * (double) SkyTileGrid.TILE;
            // Style A's MAP job (far.build, just above) collected these tiles' cumulus already: read them (cloud space)
            // instead of collecting the field a second time, which doubled the MAP job and starved the tile jobs.
            List<CumulusInstance> world = far.collectedClouds(tileId);
            if (world == null) {
                world = new ArrayList<>();
                List<CumulusInstance> raw = new ArrayList<>();
                field(snapshot).collect(snapshot.asSource(CloudSource.GROUP_LOW), Double.NaN, x0, z0,
                        x0 + SkyTileGrid.TILE, z0 + SkyTileGrid.TILE, drift.x(), drift.z(), snapshot.tick(), raw);
                for (CumulusInstance c : raw) {
                    world.add(new CumulusInstance(c.id(), c.x() - drift.x(), c.z() - drift.z(), c.radius(), c.depth(),
                            c.baseY(), c.growth(), c.lifePhase()));
                }
            }
            cumulusStamp.put(tileId, seq);
            cumulusPending.remove(tileId);
            if (world.isEmpty() && cumulusShapes.ofTile(tileId).isEmpty()) {
                continue;
            }
            java.util.Map<Long, CumulusShapes.Target> targets = new java.util.HashMap<>();
            for (CumulusInstance cloud : world) {
                CachedTarget hit = targetCache.get(cloud.id());
                if (hit == null || !hit.cloud().equals(cloud)) {
                    PuffyShapes.Cumulus puffy = PuffyShapes.cumulus(cloud);
                    hit = new CachedTarget(cloud, puffy, PuffyGate.targetOf(puffy, cloud));
                    targetCache.put(cloud.id(), hit);
                }
                inners.put(cloud.id(), hit.puffy());
                targets.put(cloud.id(), hit.target());
            }
            if (cumulusShapes.advance(tileId, targets, PuffyGate.LEVEL, snapshot.tick() / 20.0)) {
                far.markDirty(tileId);
            }
        }
    }

    /** The low tiles of the snapshot whose cumulus B keeps (those in the field range), as A's pass keeps them. */
    private List<SkyTileGrid.TileKey> eligibleLowTiles(SceneSnapshot snapshot) {
        SceneSnapshot.View view = snapshot.view();
        SceneSnapshot.Drift drift = view.drift(CloudSource.GROUP_LOW);
        double camX = view.camX() - drift.x(), camZ = view.camZ() - drift.z();
        List<SkyTileGrid.TileKey> out = new ArrayList<>();
        for (SkyTileGrid.TileKey key : snapshot.tiles()) {
            if (key.group() == CloudSource.GROUP_LOW
                    && SkyTileGrid.horizontalDistance(key, camX, camZ) <= view.fieldRange() + cumulusReach()) {
                out.add(key);
            }
        }
        return out;
    }

    /** A cumulus' puffy surface and gate target, kept while the cloud is exactly as it was (a frozen cloud costs nothing). */
    private record CachedTarget(CumulusInstance cloud, PuffyShapes.Cumulus puffy, CumulusShapes.Target target) {}

    /** Style A's build of the same job, made at most once per job and only when a part needs it. */
    private final class Far {
        private final CloudWorker.Job job;
        private StyleABuild build;

        Far(CloudWorker.Job job) {
            this.job = job;
        }

        /** Adds A's parts of the given kinds, with their lod moved past {@link #A_LOD_BASE}. */
        void add(List<StyleAPart> out, int... kinds) {
            if (build == null) {
                build = far.build(job);
            }
            for (StyleAPart p : build.parts()) {
                for (int k : kinds) {
                    if (p.kind() == k) {
                        out.add(new StyleAPart(p.kind(), p.mesh(), A_LOD_BASE + p.lod(), p.faces(), p.tile(), p.minX(),
                                p.minY(), p.minZ(), p.maxX(), p.maxY(), p.maxZ(), p.stretch(), p.widenOnly(), p.pivotX(),
                                p.pivotZ(), p.velX(), p.velZ(), p.builtTick()));
                        farParts.incrementAndGet();
                    }
                }
            }
        }
    }

    // ---------------------------------------------------------------------------------------------------------------
    // Tiles
    // ---------------------------------------------------------------------------------------------------------------

    private void buildTile(SceneSnapshot snapshot, SkyTileGrid.TileKey key, Far a, List<StyleAPart> parts) {
        SceneSnapshot.View view = snapshot.view();
        int group = key.group();
        SceneSnapshot.Drift drift = view.drift(group);
        double camX = view.camX() - drift.x(), camY = view.camY(), camZ = view.camZ() - drift.z();
        double x0 = key.tx() * (double) SkyTileGrid.TILE, z0 = key.tz() * (double) SkyTileGrid.TILE;
        double x1 = x0 + SkyTileGrid.TILE, z1 = z0 + SkyTileGrid.TILE;
        double horizontal = SkyTileGrid.horizontalDistance(key, camX, camZ);
        long tileId = SkyTileGrid.id(key);
        PuffyPacker.Light light = PuffyPacker.Light.at(view.dayTime(), snapshot.cameraRain());

        // Cumulus: owned by the tile holding the centre, in cloud space (as style A).
        if (group == CloudSource.GROUP_LOW && horizontal <= view.fieldRange() + cumulusReach()) {
            CumulusField f = field(snapshot);
            List<CumulusInstance> world = new ArrayList<>();
            f.collect(snapshot.asSource(group), Double.NaN, x0, z0, x1, z1, drift.x(), drift.z(), snapshot.tick(), world);
            List<CumulusShapes.Shape> kept = cumulusShapes.ofTile(tileId);
            if (!world.isEmpty() || !kept.isEmpty()) {
                // The field gives the TARGET of each cumulus; the drawn one is its kept shape (CLOUD-MAP.md 2.5): B's puffy
                // surface is evaluated inside the shape's columns.
                List<PuffyShapes.Shape> shapes = new ArrayList<>();
                java.util.Map<Long, CumulusShapes.Target> targets = new java.util.HashMap<>();
                double nearest = Double.POSITIVE_INFINITY;
                for (CumulusInstance c : world) {
                    CumulusInstance cloud = new CumulusInstance(c.id(), c.x() - drift.x(), c.z() - drift.z(), c.radius(),
                            c.depth(), c.baseY(), c.growth(), c.lifePhase());
                    PuffyShapes.Cumulus puffy = PuffyShapes.cumulus(cloud);
                    inners.put(cloud.id(), puffy);
                    targets.put(cloud.id(), PuffyGate.targetOf(puffy, cloud));
                    double dh = Math.max(0, Math.hypot(cloud.x() - camX, cloud.z() - camZ) - 1.6 * cloud.radius());
                    double dv = Math.max(0, Math.max(cloud.baseY() - camY, camY - (cloud.baseY() + cloud.depth())));
                    nearest = Math.min(nearest, Math.hypot(dh, dv));
                }
                for (CumulusShapes.Shape sh : kept) {
                    if (!targets.containsKey(sh.id())) {
                        double dh = Math.max(0, Math.hypot(sh.cx() - camX, sh.cz() - camZ) - 1.6 * sh.radius());
                        nearest = Math.min(nearest, dh);
                    }
                }
                if (inners.size() > 8192) {
                    inners.clear();
                }
                cumulusShapes.advance(tileId, targets, PuffyGate.LEVEL, snapshot.tick() / 20.0);
                for (CumulusShapes.Shape sh : cumulusShapes.ofTile(tileId)) {
                    PuffyShapes.Cumulus inner = inners.get(sh.id());
                    if (inner != null && !sh.isEmpty()) {
                        shapes.add(new PuffyGate(inner, sh));
                    }
                }
                if (!shapes.isEmpty()) {
                    int level = fit(shapes, level(partId(tileId, StyleAPart.FAIR), nearest, 0), camX, camZ);
                    if (level >= farLevel) {
                        a.add(parts, StyleAPart.FAIR);
                    } else {
                        voxelPart(StyleAPart.FAIR, shapes, level, key, 0, 0, camX, camY, camZ, light, Double.NaN, parts, false,
                                0, 0, 0);
                    }
                }
            }
        }

        // Decks: the cells of the cloud map, as B pillow decks (with scud under a raining deck). B reads the map level its
        // own voxel level matches (a cell is six voxels at every level), so a flipped cell changes only its own voxels.
        double nx = Math.max(x0, Math.min(x1, camX)), nz = Math.max(z0, Math.min(z1, camZ));
        double dh = Math.hypot(nx - camX, nz - camZ);
        DeckRecord last = deckRecords.get(tileId);
        int guess = last != null ? last.shown() : Math.min(FAR_LEVEL, levelFor(dh / detailScale, -1) + levelShift);
        StyleATileMesher.DeckCells cells = far.deckCells(key, guess);
        if (cells == null) {
            deckRecords.remove(tileId);
            return;
        }
        // Capture the bounds used to choose the level before a different map level is read.
        double bottom = cells.lowest() - DeckField.MAX_DEPTH, top = cells.highest();
        double dv = Math.max(0, Math.max(bottom - camY, camY - top));
        int wanted = level(partId(tileId, StyleAPart.DECK), Math.hypot(dh, dv), 0);
        int base;
        synchronized (lock) {
            base = levels.getOrDefault(partId(tileId, StyleAPart.DECK), 0);
        }
        if (Math.min(CloudMap.LEVELS - 1, wanted) != cells.level()) {
            var selected = far.deckCells(key, wanted);
            if (selected == null) {
                // A small bank can disappear at the coarser level. Keep the nonempty
                // lookup and the switch point so an approach can bring it back.
                deckRecords.put(tileId, new DeckRecord(cells.level(), base, dv, bottom, top));
                return;
            }
            cells = selected;
        }
        List<PuffyShapes.Shape> shapes = deckShapes(cells, x0, z0, snapshot.wind(group, 0), snapshot.wind(group, 1));
        if (shapes.isEmpty()) {
            deckRecords.remove(tileId);
            far.forgetDeckRead(tileId);
            return;
        }
        // Under memory pressure the outer voxel rings of decks go to style A first (design 1.4's order).
        int deckFar = deckFarLevel();
        int level = fit(shapes, wanted, camX, camZ, deckFar);
        deckRecords.put(tileId, new DeckRecord(level, base, dv, bottom, top));
        if (level >= deckFar) {
            a.add(parts, StyleAPart.DECK);
        } else {
            far.noteDeckRead(tileId, cells.level(), dv);
            voxelPart(StyleAPart.DECK, shapes, level, key, 0, 0, camX, camY, camZ, light, Double.NaN, parts, false, 0, 0,
                    0);
        }
    }

    /**
     * The deck of one tile as pillow-deck shapes, one per rectangle of cells that share a base, a top and the scud bit
     * (runs of a row, extended down while the next row has the same run), heights rounded to the level's layer. A flipped
     * cell therefore moves only the edges of its own box; a voxel belongs to a box when its centre lies inside, so a
     * 12-block cell edge falls on the voxel grid deterministically. Scud hangs under each raining rectangle.
     */
    static List<PuffyShapes.Shape> deckShapes(StyleATileMesher.DeckCells cells, double x0, double z0, double windX,
                                              double windZ) {
        List<PuffyShapes.Shape> out = new ArrayList<>();
        int n = cells.cells();
        int level = cells.level();
        double s = StyleAMesher.cellSize(level);
        int[] w = cells.words();
        boolean[] used = new boolean[n * n];
        for (int j = 0; j < n; j++) {
            int i = 0;
            while (i < n) {
                int ref = w[j * n + i];
                if (!MapLevels.isOn(ref) || used[j * n + i]) {
                    i++;
                    continue;
                }
                int from = i;
                while (i < n && !used[j * n + i] && sameDeck(w[j * n + i], ref, level)) {
                    i++;
                }
                int rows = 1;
                while (j + rows < n && rowIs(w, used, n, j + rows, from, i, ref, level)) {
                    rows++;
                }
                for (int r = 0; r < rows; r++) {
                    for (int k = from; k < i; k++) {
                        used[(j + r) * n + k] = true;
                    }
                }
                // The far edges sit just inside the box, so its voxels end on its last whole cell.
                double ax = x0 + from * s, bx = x0 + i * s - 1e-6, az = z0 + j * s, bz = z0 + (j + rows) * s - 1e-6;
                double base = CloudMap.toY(MapLevels.quantise(MapLevels.base(ref), level));
                double top = CloudMap.toY(MapLevels.quantise(MapLevels.top(ref), level));
                if (!(top > base)) {
                    top = base + StyleAMesher.layerSize(level);
                }
                DeckField run = DeckField.of(base, top, true, MapLevels.isScud(ref) ? CloudGeometry.P0 : 0);
                PuffyShapes.Shape d = PuffyShapes.deck(run, ax, bx, az, bz);
                if (d != null) {
                    out.add(d);
                }
                PuffyShapes.Shape scud = PuffyShapes.scud(run, windX, windZ, ax, bx, az, bz);
                if (scud != null) {
                    out.add(scud);
                }
            }
        }
        return out;
    }

    private static boolean sameDeck(int a, int b, int level) {
        return MapLevels.isOn(a) && MapLevels.isScud(a) == MapLevels.isScud(b)
                && MapLevels.quantise(MapLevels.base(a), level) == MapLevels.quantise(MapLevels.base(b), level)
                && MapLevels.quantise(MapLevels.top(a), level) == MapLevels.quantise(MapLevels.top(b), level);
    }

    private static boolean rowIs(int[] w, boolean[] used, int n, int row, int from, int to, int ref, int level) {
        for (int k = from; k < to; k++) {
            if (used[row * n + k] || !sameDeck(w[row * n + k], ref, level)) {
                return false;
            }
        }
        return true;
    }

    // ---------------------------------------------------------------------------------------------------------------
    // Storms and cells
    // ---------------------------------------------------------------------------------------------------------------

    private void buildCell(SceneSnapshot snapshot, CloudCell cell, long key, Far a, List<StyleAPart> parts) {
        SceneSnapshot.View view = snapshot.view();
        double camX = view.camX(), camY = view.camY(), camZ = view.camZ();
        double velX = finite(cell.vx()) / 20.0, velZ = finite(cell.vz()) / 20.0;
        double built = snapshot.tick();
        PuffyPacker.Light light = PuffyPacker.Light.at(view.dayTime(), snapshot.cameraRain());
        // An object is voxelised in its own frame, centred on (0, 0), and placed at its centre by the model matrix: the
        // voxel grid moves with the cell, so a moving storm keeps every voxel between rebuilds instead of re-quantising
        // against a world grid (its billows are seeded by the cell id, and its noise reads the local frame).
        double cx = finite(cell.x()), cz = finite(cell.z());
        CloudCell local = new CloudCell(cell.id(), cell.kind(), cell.stage(), 0, 0, cell.vx(), cell.vz(), cell.r(), cell.a(),
                cell.w(), cell.coreRate(), cell.flashPerMin(), cell.baseY(), cell.topY(), cell.elY(), cell.anvilBaseY(),
                cell.anvilTopY(), cell.anvilRadius(), cell.anvilDirX(), cell.anvilDirZ());
        if (cell.kind() == CloudCell.KIND_FAIR_CUMULUS) {
            CumulusInstance c = new CumulusInstance(cell.id(), 0, 0, cell.r(), cell.topY() - cell.baseY(), cell.baseY(), 1, 0);
            double dh = Math.max(0, Math.hypot(cx - camX, cz - camZ) - c.radius());
            double dv = Math.max(0, Math.max(c.baseY() - camY, camY - (c.baseY() + c.depth())));
            List<PuffyShapes.Shape> shapes = List.of(PuffyShapes.cumulus(c));
            int level = fit(shapes, level(partId(key, StyleAPart.CELL_CUMULUS), Math.hypot(dh, dv), 0), camX - cx, camZ - cz);
            if (level >= farLevel) {
                a.add(parts, StyleAPart.CELL_CUMULUS);
            } else {
                voxelPart(StyleAPart.CELL_CUMULUS, shapes, level, null, cx, cz, camX, camY, camZ, light, Double.NaN, parts,
                        false, velX, velZ, built);
            }
            return;
        }
        StormVolume volume = StormVolume.of(local);
        double d = Math.max(0, Math.hypot(cx - camX, cz - camZ) - STORM_LOD_CENTRE_FRACTION * Math.max(0, volume.radius()));
        // The tower and the anvil as two boxes, so the voxeliser does not fill the anvil's whole width up the tower's
        // whole height (PuffyStormParts).
        double ground = cell.kind() == CloudCell.KIND_SUPERCELL ? snapshot.groundY(cx, cz) : Double.NaN;
        SupercellProfile profile = SupercellProfile.of(local, volume, Double.isFinite(ground) ? ground : CloudGeometry.SEA_Y);
        List<PuffyShapes.Shape> shapes = PuffyStormParts.of(new PuffyShapes.Storm(volume, profile));
        int level = fit(shapes, level(partId(key, StyleAPart.STORM), d, LodPolicy.STORM_EXTRA_LEVELS), camX - cx, camZ - cz);
        if (level >= farLevel) {
            a.add(parts, StyleAPart.STORM, StyleAPart.STORM_FOOT);
            return;
        }
        // A supercell has a separate foot below the stretch pivot. Other storms remain one part.

        int v = size(level);
        PuffyShapes.Shape storm = shapes.get(0);
        double drawnBase = Math.floor(storm.baseY / v) * v;
        if (profile != null && profile.maxDrop() > 0) {
            PuffyVoxeliser vox = new PuffyVoxeliser(shapes, camX - cx, camY, camZ - cz, v);
            vox.voxelise();
            addPacked(StyleAPart.STORM, PuffyPacker.pack(vox, light, drawnBase, drawnBase, Double.POSITIVE_INFINITY),
                    level, null, cx, cz, parts, true, velX, velZ, built);
            addPacked(StyleAPart.STORM_FOOT, PuffyPacker.pack(vox, light, Double.NaN, Double.NEGATIVE_INFINITY, drawnBase),
                    level, null, cx, cz, parts, false, velX, velZ, built);
            return;
        }
        voxelPart(StyleAPart.STORM, shapes, level, null, cx, cz, camX, camY, camZ, light, drawnBase, parts, true, velX, velZ,
                built);
    }

    /**
     * Voxelises, lights and packs one part at one level. The shapes are in a frame whose origin lies at world
     * {@code (offX, offZ)}: (0, 0) for a tile (its cloud space), the cell centre for an object, which is also its pivot.
     */
    private void voxelPart(int kind, List<PuffyShapes.Shape> shapes, int level, SkyTileGrid.TileKey tile, double offX,
                           double offZ, double camX, double camY, double camZ, PuffyPacker.Light light, double originY,
                           List<StyleAPart> parts, boolean stretch, double velX, double velZ, double built) {
        int v = size(level);
        PuffyVoxeliser vox = new PuffyVoxeliser(shapes, camX - offX, camY, camZ - offZ, v);
        vox.voxelise();
        addPacked(kind, PuffyPacker.pack(vox, light, originY), level, tile, offX, offZ, parts, stretch, velX, velZ, built);
    }

    private void addPacked(int kind, PuffyPacker.Result r, int level, SkyTileGrid.TileKey tile, double offX, double offZ,
                           List<StyleAPart> parts, boolean stretch, double velX, double velZ, double built) {
        int v = size(level);
        if (r.outOfRange() > 0) {
            dropped.addAndGet(r.outOfRange());
        }
        if (r.empty()) {
            return;
        }
        voxelParts.incrementAndGet();
        double ox = r.originX() + offX, oy = r.originY(), oz = r.originZ() + offZ;
        PackedTile mesh = new PackedTile(0, PackedTile.Faces.of(r.body()), PackedTile.Faces.of(r.rim()), ox, oy, oz, v, v, v);
        parts.add(new StyleAPart(kind, mesh, level, r.faces(), tile,
                ox + r.minX() * (double) v, oy + r.minY() * (double) v, oz + r.minZ() * (double) v,
                ox + r.maxX() * (double) v, oy + r.maxY() * (double) v, oz + r.maxZ() * (double) v,
                stretch, kind == StyleAPart.STORM_FOOT, offX, offZ, velX, velZ, built));
    }

    // ---------------------------------------------------------------------------------------------------------------
    // Levels
    // ---------------------------------------------------------------------------------------------------------------

    /** Voxel size of a B level: {@code 2·2ⁿ}, n clamped to 0..4. */
    public static int size(int level) {
        return PuffyVoxeliser.SIZES[Math.max(0, Math.min(PuffyVoxeliser.SIZES.length - 1, level))];
    }

    /**
     * B's distance table with hysteresis: the level whose range holds {@code distance} (0 below 300 blocks up to 4 from 6,000),
     * coarser only past a switch distance and finer only at 0.9 of it. Pure; {@code previous} below 0 means none.
     */
    public static int levelFor(double distance, int previous) {
        double d = Double.isFinite(distance) ? Math.max(0, distance) : LodPolicy.MAX_DISTANCE;
        int max = PuffyVoxeliser.LOD_DIST.length;
        int level;
        if (previous < 0) {
            level = 0;
            while (level < max && d >= PuffyVoxeliser.LOD_DIST[level]) {
                level++;
            }
            return level;
        }
        level = Math.max(0, Math.min(max, previous));
        while (level > 0 && d <= LodPolicy.HYSTERESIS * PuffyVoxeliser.LOD_DIST[level - 1]) {
            level--;
        }
        while (level < max && d >= PuffyVoxeliser.LOD_DIST[level]) {
            level++;
        }
        return level;
    }

    /** The level of one part at its nearest distance, with hysteresis, the detail scale and shift, plus {@code extra}. */
    private int level(long id, double distance, int extra) {
        double d = Double.isFinite(distance) ? Math.max(0, distance) / detailScale : LodPolicy.MAX_DISTANCE;
        int base;
        synchronized (lock) {
            if (levels.size() > 50_000) {
                levels.clear();
            }
            Integer previous = levels.get(id);
            base = levelFor(d, previous == null ? -1 : previous);
            levels.put(id, base);
        }
        return Math.min(FAR_LEVEL, base + extra + levelShift);
    }

    /**
     * The level at or above {@code level} at which the shapes fit: at most {@link #MAX_VOXELS} voxels and {@link #MAX_CELLS}
     * cells across. Returns the far level when none below it fits.
     */
    private int fit(List<PuffyShapes.Shape> shapes, int level, double camX, double camZ) {
        return fit(shapes, level, camX, camZ, farLevel);
    }

    /** As {@link #fit(List, int, double, double)}, with {@code limit} as the level from which a part goes to A. */
    private int fit(List<PuffyShapes.Shape> shapes, int level, double camX, double camZ, int limit) {
        int l = level;
        while (l < limit && !fits(shapes, size(l), camX, camZ)) {
            l++;
        }
        if (l != level) {
            coarsened.incrementAndGet();
        }
        return l;
    }

    static boolean fits(List<PuffyShapes.Shape> shapes, int v, double camX, double camZ) {
        double minX = Double.POSITIVE_INFINITY, maxX = Double.NEGATIVE_INFINITY;
        double minZ = Double.POSITIVE_INFINITY, maxZ = Double.NEGATIVE_INFINITY;
        for (PuffyShapes.Shape s : shapes) {
            minX = Math.min(minX, s.minX);
            maxX = Math.max(maxX, s.maxX);
            minZ = Math.min(minZ, s.minZ);
            maxZ = Math.max(maxZ, s.maxZ);
        }
        if (!((maxX - minX) / v < MAX_CELLS && (maxZ - minZ) / v < MAX_CELLS)) {
            return false;
        }
        return PuffyVoxeliser.estimateVoxels(shapes, camX, camZ, v) <= MAX_VOXELS;
    }

    /**
     * Style A's light for B's far tiles (design 2.3): A's key direction. CM-6: B's palette is no longer baked; the frame
     * uniform carries B's key, top, side and bottom colours for every face of a B frame, near or far, so this is only the
     * stepped key direction of {@link StyleAMesher.Frame#at}, flagged style B so the A mesher bakes the occlusion alone
     * (B's palette holds the face brightness).
     */
    static StyleAMesher.Frame farLight(double dayTime, double rain, double camX, double camY, double camZ) {
        return StyleAMesher.Frame.at(dayTime, rain, camX, camY, camZ).forStyleB();
    }

    private CumulusField field(SceneSnapshot snapshot) {
        synchronized (lock) {
            if (field == null || fieldOwner != snapshot.sourceId() || field.seed() != snapshot.geometrySeed()) {
                fieldOwner = snapshot.sourceId();
                field = new CumulusField(snapshot.geometrySeed());
                cumulusShapes.clear();
                inners.clear();
            }
            return field;
        }
    }

    /** A level-of-detail id for one part of one object. */
    static long partId(long key, int part) {
        long z = SALT_PART + part + 0x9E3779B97F4A7C15L * key;
        z = (z ^ (z >>> 30)) * 0xBF58476D1CE4E5B9L;
        z = (z ^ (z >>> 27)) * 0x94D049BB133111EBL;
        return z ^ (z >>> 31);
    }

    private static double finite(double v) {
        return Double.isFinite(v) ? v : 0;
    }
}
