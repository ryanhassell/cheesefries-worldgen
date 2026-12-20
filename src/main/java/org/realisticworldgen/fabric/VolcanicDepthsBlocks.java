package org.realisticworldgen.fabric;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import net.minecraft.core.Direction;
import net.minecraft.world.level.block.BubbleColumnBlock;
import net.minecraft.world.level.block.AmethystClusterBlock;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.LeafLitterBlock;
import net.minecraft.world.level.block.RotatedPillarBlock;
import net.minecraft.world.level.block.SpeleothemBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.SpeleothemThickness;
import org.realisticworldgen.fabric.volcanic.VolcanicDepthsBlockContent;
import org.realisticworldgen.planet.MagmaChambers;
import org.realisticworldgen.planet.Noise;
import org.realisticworldgen.planet.VolcanicDepths;
import org.realisticworldgen.planet.VolcanicDepths.Code;
import org.realisticworldgen.planet.VolcanicDepths.Kind;

/** VU-B3 (design VOLCANIC-UNDERWORLD.md D1.4, D1.5, D1.6, (c.3), (c.4)). Lays the Volcanic Depths ({@link VolcanicDepths}) into a chunk: code to block, plus the
 *  peles_hair clumps. It runs in the BUILD pass directly after the magma chambers' own blocks ({@link MagmaChamberBlocks}), because the hall it dresses is the
 *  chamber's lens: shelves, pillars and talus replace the chamber's air, the fissures, chimney, gallery and window room are carved out of the rock round it.
 *
 *  <p>CHUNK-LOCAL. A chunk reads only its own columns of the block store (the cell it is about to write, and nothing beside it), and every random is a hash of
 *  (body seed, salt, x, y, z), never a sequential stream: a chunk's blocks are the same whether its neighbours were generated first, last or never, and
 *  whatever the store held there (apart from the 3-block shell, which is plugged only where the world left a hole). Everything else the decisions need
 *  (what a cell is, what is above it, how far it lies from lava) comes from the finished code grid, a pure function of the chamber's seed.
 *
 *  <p>Only the blocks of D1.4 plus (c.4): see {@link #PALETTE}. Nothing here is nether: no netherrack, soul block, crimson, warped, glowstone or shroomlight.
 *  Lava is only ever written where the grid says (the window room's pool, its seal, the springs), and a lava cell with another cave family's void beside it
 *  becomes basalt, as the chamber's own lake does. The {@code basalt_diamond_ore} is written only on the grid's DIAMOND cells (pods, c.3); nothing here
 *  decides a diamond. */
public final class VolcanicDepthsBlocks {
    private VolcanicDepthsBlocks() {}
    public interface Store {
        BlockState get(int x, int y, int z);
        void set(int x, int y, int z, BlockState state);
        /** A lava source was written here: schedule its fluid tick (vanilla's spring feature does {@code scheduleTick(pos, fluid, 0)}), so the curtain starts to fall. */
        default void lavaTick(int x, int y, int z) {}
    }
    /** What a chunk wrote. */
    public record Laid(int air, int lava, int solid, int plants, int springs, int diamonds, int hair, int shrunk, int plugged) {
        public Laid plus(Laid o) {return new Laid(air + o.air, lava + o.lava, solid + o.solid, plants + o.plants, springs + o.springs, diamonds + o.diamonds, hair + o.hair, shrunk + o.shrunk, plugged + o.plugged);}
    }
    private static final Laid NOTHING = new Laid(0, 0, 0, 0, 0, 0, 0, 0, 0);

    /** Peles_hair: the farthest from lava (blocks) a clump may lie, and the noise threshold that makes it 3 to 6 percent of the eligible cells (calibrated in the tests). */
    static final double HAIR_REACH = 8;
    static final double HAIR_MIN = .575;
    static final long HAIR_SALT = 0x7E1E5_4A1AL, FACE_SALT = 0x7E1E5_FACEL, ASH_SALT = 0x7E1E5_A5AL, SEG_SALT = 0x7E1E5_5E6L;

    // ---------------------------------------------------------------------------------------------------------- the palette
    private static final Map<Block, String> LAID = new LinkedHashMap<>();
    private static void laid(Block block, String id) {LAID.put(block, id);}
    static {
        laid(Blocks.AIR, "minecraft:air");laid(Blocks.SMOOTH_BASALT, "minecraft:smooth_basalt");laid(Blocks.BASALT, "minecraft:basalt");laid(Blocks.BLACKSTONE, "minecraft:blackstone");
        laid(Blocks.MAGMA_BLOCK, "minecraft:magma_block");laid(Blocks.OBSIDIAN, "minecraft:obsidian");laid(Blocks.LAVA, "minecraft:lava");laid(Blocks.WATER, "minecraft:water");
        laid(Blocks.BUBBLE_COLUMN, "minecraft:bubble_column");laid(Blocks.TUFF, "minecraft:tuff");laid(Blocks.GRAVEL, "minecraft:gravel");laid(Blocks.CALCITE, "minecraft:calcite");
        laid(Blocks.SULFUR, "minecraft:sulfur");laid(Blocks.POTENT_SULFUR, "minecraft:potent_sulfur");laid(Blocks.SULFUR_SPIKE, "minecraft:sulfur_spike");
        laid(Blocks.DYED_TERRACOTTA.white(), "minecraft:white_terracotta");laid(Blocks.TERRACOTTA, "minecraft:terracotta");laid(Blocks.DYED_TERRACOTTA.yellow(), "minecraft:yellow_terracotta");
        laid(Blocks.DYED_TERRACOTTA.orange(), "minecraft:orange_terracotta");laid(Blocks.AMETHYST_BLOCK, "minecraft:amethyst_block");laid(Blocks.BUDDING_AMETHYST, "minecraft:budding_amethyst");
        laid(Blocks.AMETHYST_CLUSTER, "minecraft:amethyst_cluster");
        laid(VolcanoContent.OXIDE_ROCK, "realistic_worldgen:oxide_rock");laid(VolcanoContent.ASH_LAYER, "realistic_worldgen:ash_layer");
        laid(VolcanoContent.PAHOEHOE_BASALT, "realistic_worldgen:pahoehoe_basalt");laid(WorldgenContent.SPRING_VENT, "realistic_worldgen:spring_vent");
        laid(WorldgenContent.LAVACICLE, "realistic_worldgen:lavacicle");laid(OphioliteContent.PERIDOTITE, "realistic_worldgen:peridotite");
        laid(VolcanicDepthsBlockContent.BASALT_DIAMOND_ORE, "realistic_worldgen:basalt_diamond_ore");laid(VolcanicDepthsBlockContent.PELES_HAIR, "realistic_worldgen:peles_hair");
    }
    /** Every block the dressing can lay (the tests read it). */
    public static Set<Block> laid() {return Collections.unmodifiableSet(LAID.keySet());}
    /** D1.8: the block ids of the palette. The NOT-nether test compares it with {@link VolcanicDepths#ALLOWED} (D1.4 plus the (c.4) ids). */
    public static final Set<String> PALETTE = Set.copyOf(LAID.values());
    /** The id of a laid block, or null. */
    public static String idOf(Block block) {return LAID.get(block);}

    // ---------------------------------------------------------------------------------------------------------- code to block
    private static BlockState basalt() {return Blocks.BASALT.defaultBlockState().setValue(RotatedPillarBlock.AXIS, Direction.Axis.Y);}
    private static BlockState air() {return Blocks.AIR.defaultBlockState();}
    private static BlockState spike(Direction tip) {
        return Blocks.SULFUR_SPIKE.defaultBlockState().setValue(SpeleothemBlock.TIP_DIRECTION, tip).setValue(SpeleothemBlock.THICKNESS, SpeleothemThickness.TIP);
    }
    private static final int[][] N6 = {{1, 0, 0}, {-1, 0, 0}, {0, 1, 0}, {0, -1, 0}, {0, 0, 1}, {0, 0, -1}};
    private static final Direction[] D6 = {Direction.EAST, Direction.WEST, Direction.UP, Direction.DOWN, Direction.SOUTH, Direction.NORTH};
    /** A hashed unit random for one cell: never a stream, so the order of cells (and of chunks) cannot change it. */
    static double hu(long seed, long salt, int x, int y, int z) {
        return Noise.unit(Noise.mix(seed ^ salt ^ x * 0x9E3779B97F4A7C15L ^ y * 0xC2B2AE3D27D4EB4FL ^ z * 0x632BE59BD9B4E019L));
    }

    /** The state of one coded cell; null for KEEP and SHELL (the shell is plugged only where the world left a hole) and for a cell that cannot be dressed
     *  (a lavacicle with nothing to hang from). Pure in (body, code, cell). */
    static BlockState stateOf(VolcanicDepths.Body b, Code code, int x, int y, int z) {
        long s = b.seed;
        return switch(code) {
            case KEEP, SHELL -> null;
            case FISS_AIR, CHIM_AIR, GAL_AIR, WIN_AIR, GEODE_AIR, SCAR_AIR -> air();
            case SHELF_BODY, ENTABLATURE, POOL_RIM, GEODE_BASALT, SEAL, RIND -> Blocks.SMOOTH_BASALT.defaultBlockState();
            case SHELF_TOP -> VolcanoContent.PAHOEHOE_BASALT.defaultBlockState();
            case RUBBLE -> Blocks.BLACKSTONE.defaultBlockState();
            case TALUS -> Blocks.TUFF.defaultBlockState();
            case ASH_LOW -> VolcanoContent.ASH_LAYER.defaultBlockState().setValue(AshLayerBlock.LAYERS, 1 + (int) (hu(s, ASH_SALT, x, y, z) * 2));
            case ASH_MID -> VolcanoContent.ASH_LAYER.defaultBlockState().setValue(AshLayerBlock.LAYERS, 2 + (int) (hu(s, ASH_SALT, x, y, z) * 2));
            case ASH_DEEP -> VolcanoContent.ASH_LAYER.defaultBlockState().setValue(AshLayerBlock.LAYERS, 3 + (int) (hu(s, ASH_SALT, x, y, z) * 2));
            case COLUMN, PILLAR, SEAL_RIM -> basalt();
            case VEIN_MAGMA, POOL_BOIL -> Blocks.MAGMA_BLOCK.defaultBlockState();
            case VEIN_MARGIN, POOL_BASIN -> Blocks.OBSIDIAN.defaultBlockState();
            case POOL_WATER -> boiling(b, x, y, z) ? Blocks.BUBBLE_COLUMN.defaultBlockState().setValue(BubbleColumnBlock.DRAG_DOWN, true) : Blocks.WATER.defaultBlockState();
            case GEODE_CALCITE, SINTER -> Blocks.CALCITE.defaultBlockState();
            case GEODE_AMETHYST -> Blocks.AMETHYST_BLOCK.defaultBlockState();
            case GEODE_BUDDING -> Blocks.BUDDING_AMETHYST.defaultBlockState();
            case GEODE_CLUSTER -> cluster(b, x, y, z);
            case GAS_SULFUR, CRUST -> Blocks.SULFUR.defaultBlockState();
            case CRUST_CORE -> Blocks.POTENT_SULFUR.defaultBlockState();
            case SPIKE_UP -> stands(b, x, y - 1, z) ? spike(Direction.UP) : null;
            case SPIKE_DOWN -> stands(b, x, y + 1, z) ? spike(Direction.DOWN) : null;
            case VENT -> WorldgenContent.SPRING_VENT.defaultBlockState();
            case STAIN_WHITE -> Blocks.DYED_TERRACOTTA.white().defaultBlockState();
            case STAIN_YELLOW -> Blocks.DYED_TERRACOTTA.yellow().defaultBlockState();
            case STAIN_ORANGE -> Blocks.DYED_TERRACOTTA.orange().defaultBlockState();
            case STAIN -> Blocks.TERRACOTTA.defaultBlockState();
            case OXIDE -> VolcanoContent.OXIDE_ROCK.defaultBlockState();
            case GRAVEL -> Blocks.GRAVEL.defaultBlockState();
            case LAVACICLE -> stands(b, x, y + 1, z) ? WorldgenContent.LAVACICLE.defaultBlockState().setValue(LavacicleBlock.TIP, Direction.DOWN)
                    : stands(b, x, y - 1, z) ? WorldgenContent.LAVACICLE.defaultBlockState().setValue(LavacicleBlock.TIP, Direction.UP) : null;
            case SPRING, WIN_LAVA -> Blocks.LAVA.defaultBlockState();
            case XENOLITH -> OphioliteContent.PERIDOTITE.defaultBlockState();
            case DIAMOND -> VolcanicDepthsBlockContent.BASALT_DIAMOND_ORE.defaultBlockState();
        };
    }
    /** A pool water cell with a magma block 1 or 2 below it (the grid's POOL_BOIL): the vanilla bubble column that pulls down, shallow so it never drowns anyone. */
    private static boolean boiling(VolcanicDepths.Body b, int x, int y, int z) {
        var c1 = b.code(x, y - 1, z);
        return c1 == Code.POOL_BOIL || c1 == Code.POOL_WATER && b.code(x, y - 2, z) == Code.POOL_BOIL;
    }
    /** An amethyst cluster stands on the lining block the grid found first (+x, -x, +y, -y, +z, -z), pointing away from it. */
    private static BlockState cluster(VolcanicDepths.Body b, int x, int y, int z) {
        for(int i = 0; i < 6; i++) {
            var c = b.code(x + N6[i][0], y + N6[i][1], z + N6[i][2]);
            if((c == Code.GEODE_AMETHYST || c == Code.GEODE_BUDDING) && !lonely(b, x + N6[i][0], y + N6[i][1], z + N6[i][2]))
                return Blocks.AMETHYST_CLUSTER.defaultBlockState().setValue(AmethystClusterBlock.FACING, D6[i].getOpposite()).setValue(AmethystClusterBlock.WATERLOGGED, false);
        }
        return null;
    }
    /** Dressing that stands on or hangs from a neighbour (needs that neighbour to survive): written where a support exists. */
    static boolean dressing(Code c) {
        return c == Code.ASH_LOW || c == Code.ASH_MID || c == Code.ASH_DEEP || c == Code.SPIKE_UP || c == Code.SPIKE_DOWN || c == Code.GEODE_CLUSTER || c == Code.LAVACICLE;
    }

    // ---------------------------------------------------------------------------------------------------------- peles_hair
    /** Whether the cell (x, y, z) is air standing on a HOT shelf top or lake-shore crust within {@link #HAIR_REACH} of lava: where a clump may lie. */
    static boolean hairSurface(VolcanicDepths.Body b, VolcanicDepths.Codes codes, int x, int y, int z) {
        if(codes.at(x, y, z) != Code.KEEP || b.kind(x, y, z) != Kind.AIR) return false;
        var below = codes.at(x, y - 1, z);
        boolean shelf = below == Code.SHELF_TOP || below == Code.SHELF_BODY;
        if(!shelf && !(below == Code.KEEP && b.hall.code(x, y - 1, z) == MagmaChambers.Code.SHORE_FLOOR)) return false;
        return b.lavaDistance(x, y - 1, z) <= HAIR_REACH;
    }
    /** The clump value of a column: a smooth hashed noise at about the size of a clump. */
    static double clump(VolcanicDepths.Body b, int x, int z) {return Noise.value(b.seed ^ HAIR_SALT, x / 2.6, .5, z / 2.6);}
    /** 4 segments at the middle of a clump, 1 at its edge. */
    static int segments(double v) {return v > HAIR_MIN + .18 ? 4 : v > HAIR_MIN + .12 ? 3 : v > HAIR_MIN + .06 ? 2 : 1;}
    /** One facing per clump: the strands comb the same way over a few blocks (a coarse hashed noise, four horizontal directions). */
    static Direction hairFacing(VolcanicDepths.Body b, int x, int z) {
        double f = Noise.value(b.seed ^ FACE_SALT, x / 7.0, 1.5, z / 7.0);
        return f < -.35 ? Direction.NORTH : f < 0 ? Direction.EAST : f < .35 ? Direction.SOUTH : Direction.WEST;
    }
    static BlockState hair(VolcanicDepths.Body b, int x, int z, double v) {
        return VolcanicDepthsBlockContent.PELES_HAIR.defaultBlockState().setValue(net.minecraft.world.level.block.SegmentableBlock.AMOUNT, segments(v))
                .setValue(LeafLitterBlock.FACING, hairFacing(b, x, z));
    }

    // ---------------------------------------------------------------------------------------------------------- the build
    private static boolean fullSolid(BlockState s) {return !s.isAir() && s.getFluidState().isEmpty() && s.canOcclude();}

    /** The chunk whose north-west block is (minX, minZ), dressed from the code grids of the bodies that reach it. Reads and writes only inside the chunk. */
    public static Laid build(List<VolcanicDepths.Body> near, int minX, int minZ, int minY, int maxY, MagmaChamberBlocks.Foreign foreign, Store store) {
        Laid total = NOTHING;
        for(var body : near) {
            if(!body.mayHold(minX, minZ)) continue;
            var codes = body.codes(minX, minZ);
            if(codes.empty()) continue;
            total = total.plus(build(body, codes, minX, minZ, minY, maxY, foreign, store));
        }
        return total;
    }
    private static Laid build(VolcanicDepths.Body b, VolcanicDepths.Codes codes, int minX, int minZ, int minY, int maxY, MagmaChamberBlocks.Foreign foreign, Store store) {
        int lo = Math.max(minY, codes.minY), hi = Math.min(maxY, codes.maxY + 1);
        int air = 0, lava = 0, solid = 0, plants = 0, springs = 0, diamonds = 0, hairN = 0, shrunk = 0, plugged = 0, lone = 0;
        for(int y = lo; y <= hi; y++) for(int z = minZ; z < minZ + 16; z++) for(int x = minX; x < minX + 16; x++) {
            var code = codes.at(x, y, z);
            if(code == Code.KEEP) {
                // peles_hair: a clump on a HOT shelf top or the lake-shore crust, in the air above it
                double v = clump(b, x, z);
                if(v > HAIR_MIN && hairSurface(b, codes, x, y, z) && !foreign.claims(x, y, z)) {
                    var old = store.get(x, y, z);
                    if(old.isAir()) {store.set(x, y, z, hair(b, x, z, v));hairN++;}
                }
                continue;
            }
            var old = store.get(x, y, z);
            // Preserve pending loot even when a spring would overwrite it and schedule lava.
            // The chamber's own dry throat sulfur has a block entity too, but is part of the rock we dress.
            if (SolverBlocks.protectedCell(old) && !(old == Blocks.POTENT_SULFUR.defaultBlockState()
                    && b.hall.code(x, y, z) == MagmaChambers.Code.THROAT_SULFUR)) continue;
            // another family's void is its own: the depths never fill it, and a carved cell of ours does not reach into it
            if(foreign.claims(x, y, z)) continue;
            if(code == Code.SHELL) {
                // the world's own rock round the voids: a hole noise caves, water or lava left in it is plugged, rock is kept
                if(!fullSolid(old)) {
                    store.set(x, y, z, b.zone(x, y, z) == VolcanicDepths.Zone.HOT ? basalt() : Blocks.TUFF.defaultBlockState());plugged++;
                }
                continue;
            }
            var put = stateOf(b, code, x, y, z);
            // a dressing cell with nothing to stand on or hang from stays the air of its room
            if(put == null) put = air();
            // a lone solid cell of the grid (every neighbour hollow: the lip of a breached geode, a pod cell cut free) would float: it stays the air round it
            if(code.kind == Kind.SOLID && lonely(b, x, y, z)) {put = air();lone++;}
            if(code.kind == Kind.LAVA && foreignBeside(foreign, x, y, z)) {put = basalt();shrunk++;}
            if(old.equals(put)) continue;
            store.set(x, y, z, put);
            if(code == Code.SPRING) {store.lavaTick(x, y, z);springs++;}
            if(put.isAir()) air++;
            else if(put.is(Blocks.LAVA)) lava++;
            else {
                solid++;
                if(code == Code.DIAMOND) diamonds++;
                if(dressing(code) || put.is(Blocks.BUBBLE_COLUMN)) plants++;
            }
        }
        return new Laid(air, lava, solid, plants, springs, diamonds, hairN, shrunk, plugged);
    }
    /** Whether a solid block stands at the cell on the grid: solid, and not the lone cell {@link #lonely} drops. */
    private static boolean stands(VolcanicDepths.Body b, int x, int y, int z) {return b.kind(x, y, z) == Kind.SOLID && !lonely(b, x, y, z);}
    /** Whether none of the six neighbours of a solid cell is solid on the grid. */
    private static boolean lonely(VolcanicDepths.Body b, int x, int y, int z) {
        for(var n : N6) if(b.kind(x + n[0], y + n[1], z + n[2]) == Kind.SOLID) return false;
        return true;
    }
    private static boolean foreignBeside(MagmaChamberBlocks.Foreign foreign, int x, int y, int z) {
        for(var n : N6) if(foreign.claims(x + n[0], y + n[1], z + n[2])) return true;
        return false;
    }
}
