package org.realisticworldgen.client.clouds;

/**
 * One convective cell as the cloud renderer reads it (CLOUD-RENDERER design 1.2, the minimal record that mirrors
 * {@code CellView} of ATMOSPHERE-DESIGN 4.1). The atmosphere adapter maps a {@code CellView} to this record; the scene
 * fixture builds it from {@code CloudGeometry.cellColumn}.
 *
 * <p>Units: {@code x}, {@code z}, {@code r}, the heights and {@code anvilRadius} are blocks; {@code vx}, {@code vz} are
 * m/s; {@code w} is the updraft in m/s; {@code coreRate} is the core precipitation rate in mm per tick; {@code a} is the
 * age fraction 0 to 1. Heights are absolute Y and are never clamped to the build range.
 *
 * <p>{@code anvilDirX}, {@code anvilDirZ} is the unit direction of the downshear anvil in the horizontal plane.
 * {@code anvilRadius} is the anvil reach from the centre (the spread in cell radii times {@code r}).
 */
public record CloudCell(long id, int kind, int stage, double x, double z, double vx, double vz, double r, double a,
                        double w, double coreRate, double flashPerMin, double baseY, double topY, double elY,
                        double anvilBaseY, double anvilTopY, double anvilRadius, double anvilDirX, double anvilDirZ) {

    /** Kind ordinals of {@code ConvectiveCell.Kind}: SHOWER, THUNDER, SUPERCELL, SNOW_SQUALL, COMMANDED. */
    public static final int KIND_SHOWER = 0;
    public static final int KIND_THUNDER = 1;
    public static final int KIND_SUPERCELL = 2;
    public static final int KIND_SNOW_SQUALL = 3;
    public static final int KIND_COMMANDED = 4;

    /**
     * A fair-weather cumulus turret with no anvil, no rain and no flashes. Only the scene fixture makes these (the hero
     * cloud of scenes S1 and S2); it is outside the five wire kinds and never produced by the atmosphere adapter.
     */
    public static final int KIND_FAIR_CUMULUS = 5;
}
