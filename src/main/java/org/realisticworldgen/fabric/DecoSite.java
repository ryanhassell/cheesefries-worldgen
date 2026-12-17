package org.realisticworldgen.fabric;

import net.minecraft.resources.ResourceKey;
import net.minecraft.world.level.biome.Biome;
import org.realisticworldgen.planet.CubeProjection;
import org.realisticworldgen.planet.Glaciers;
import org.realisticworldgen.planet.KelpForests;
import org.realisticworldgen.planet.PlanetConfig;
import org.realisticworldgen.planet.PlanetModel;
import org.realisticworldgen.planet.RiverMargins;

import java.util.function.BiFunction;

/** DECO-BLOCKS 2.0. The model questions the decoration placers ask, so a test can answer them without a planet. Every
 *  answer is a PURE function of the planet (seed and config) and the coordinates, never of a block already laid, which
 *  is half of why a chunk lays the same in any order (the other half is {@link DecoGround}'s contract). One instance
 *  serves one chunk: {@link #kelpNear} and {@link #latitudeSign} are that chunk's. Level-1 cards fill their stubs from
 *  these questions and never edit this file. */
interface DecoSite {
    /** The planet's seed: the root of every placement hash. */
    long seed();
    int sea();
    /** The zoomed biome the surface rule reads at the column (null when unknown). */
    ResourceKey<Biome> biome(int x,int z);
    double temperature(int x,int z);
    double moisture(int x,int z);
    double productivity(int x,int z);
    /** The seabird strand: low shore within two blocks above and one below the sea (MobSpawns.strandColumn(2,1)). */
    boolean strand(int x,int z);
    /** The river's water surface at the column, in blocks; NaN where the column has no river water. */
    double riverWater(int x,int z);
    /** RiverMargins.margin: the band either side of a traced channel, above the sea, unfrozen, on its river's own water. */
    boolean margin(int x,int z);
    /** RiverMargins.marginDepth: water over the bed, in blocks (1 or more: wet; 0: the waterline; -1: dry bank or no river). */
    int marginDepth(int x,int z);
    /** Rapid power P in [0,1] at the column ({@code Sample.rapid}: RIVER-LIFE 3.6.4's local rapid intensity). */
    double rapid(int x,int z);
    /** The glacier part at the column (moraine, foreland, outwash, ...) or null: behind the chunk-level {@code touches} gate. */
    Glaciers.Part glacier(int x,int z);
    /** The foot of a scree: {@code talusAt >= .5} where the ground's own slope eases (four-neighbour top difference at most 1). Not a model field (DECO-BLOCKS 2.3). */
    boolean talusFoot(int x,int z);
    /** Whether a kelp forest is near this chunk (4 corner samples of {@code KelpForests.forest}, once per chunk). */
    boolean kelpNear();
    /** The model half of the Adelie coast rule: {@code org.realisticworldgen.fabric.mob.MobSpawns.adelieCoastColumn}. */
    boolean adelieCoast(int x,int z);
    /** +1 where the equatorward direction is +z (the northern hemisphere), -1 where it is -z, 0 when the planet has no latitude. Constant over the chunk. */
    int latitudeSign();
    /** PF-W2B: the model half of the caddis column rule ({@link CaddisContent#bed}): the river's own water, a reach not slacker than
     *  {@code RiverMargins.SLACK_GRADE}, no boulder cover. Reads no gold. False by default, so a site that does not say lays none. */
    default boolean caddisBed(int x,int z) {return false;}

    /** The game's answers, read off the planet model. {@code biomes} is the chunk's own biome lookup. */
    final class OfPlanet implements DecoSite {
        private final PlanetModel model;
        private final BiFunction<Integer,Integer,ResourceKey<Biome>> biomes;
        private final int minX,minZ;
        private Boolean kelp,touchesGlaciers;
        private Integer latitude;

        public OfPlanet(PlanetModel model,int minX,int minZ,BiFunction<Integer,Integer,ResourceKey<Biome>> biomes) {
            this.model=model;this.minX=minX;this.minZ=minZ;this.biomes=biomes;
        }
        @Override public long seed() {return model.seed;}
        @Override public int sea() {return model.config.seaLevel();}
        @Override public ResourceKey<Biome> biome(int x,int z) {return biomes.apply(x,z);}
        @Override public double temperature(int x,int z) {return model.column(x,z).temperature();}
        @Override public double moisture(int x,int z) {return model.column(x,z).moisture();}
        @Override public double productivity(int x,int z) {return model.column(x,z).productivity();}
        @Override public boolean strand(int x,int z) {return org.realisticworldgen.fabric.mob.MobSpawns.strandColumn(model,x,z,2,1);}
        @Override public double riverWater(int x,int z) {
            double w=model.column(x,z).riverWater();
            return Double.isFinite(w)?w:Double.NaN;
        }
        @Override public boolean margin(int x,int z) {return RiverMargins.margin(model,model.column(x,z),x,z);}
        @Override public int marginDepth(int x,int z) {
            var s=model.column(x,z);
            return RiverMargins.margin(model,s,x,z)?RiverMargins.marginDepth(model,s):-1;
        }
        @Override public double rapid(int x,int z) {return model.column(x,z).rapid();}
        @Override public Glaciers.Part glacier(int x,int z) {
            if(touchesGlaciers==null) touchesGlaciers=Glaciers.of(model).touches(minX,minZ);
            if(!touchesGlaciers) return null;
            var at=Glaciers.of(model).at(x,z);
            return at==null?null:at.part();
        }
        @Override public boolean talusFoot(int x,int z) {
            if(model.talusAt(x,z)<.5) return false;
            int sea=sea(),here=model.column(x,z).top(sea);
            return Math.abs(model.column(x+1,z).top(sea)-here)<=1&&Math.abs(model.column(x-1,z).top(sea)-here)<=1
                    &&Math.abs(model.column(x,z+1).top(sea)-here)<=1&&Math.abs(model.column(x,z-1).top(sea)-here)<=1;
        }
        @Override public boolean kelpNear() {
            if(kelp==null) {
                var forests=KelpForests.of(model);boolean any=false;
                for(int dz=0;dz<=15&&!any;dz+=15) for(int dx=0;dx<=15&&!any;dx+=15) any=forests.forest(minX+dx,minZ+dz);
                kelp=any;
            }
            return kelp;
        }
        @Override public boolean adelieCoast(int x,int z) {return org.realisticworldgen.fabric.mob.MobSpawns.adelieCoastColumn(model,x,z);}
        @Override public boolean caddisBed(int x,int z) {return CaddisContent.bed(model,x,z);}
        @Override public int latitudeSign() {
            if(latitude==null) {
                int sign=0;
                if(model.config.latitude()) {
                    var p=model.grid.facePoint(minX+8,minZ+8);
                    // The flat planet's latitude is v, which grows toward +z (south), so v < 0 is the northern hemisphere and
                    // its equatorward direction is +z. A cube face's z axis is not the meridian: there the sign is the
                    // hemisphere's, which is only an approximation of the equatorward direction (the cube is set aside).
                    double lat=model.config.topology()==PlanetConfig.Topology.CUBE
                            ?-Math.asin(CubeProjection.direction(p.face(),p.u(),p.v()).y()):p.v();
                    sign=lat<0?1:lat>0?-1:0;
                }
                latitude=sign;
            }
            return latitude;
        }
    }
}
