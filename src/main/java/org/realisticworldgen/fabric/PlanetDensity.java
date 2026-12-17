package org.realisticworldgen.fabric;

import com.mojang.serialization.MapCodec;
import net.minecraft.util.Interval;
import net.minecraft.world.level.levelgen.densityfunction.DensityBuffer;
import net.minecraft.world.level.levelgen.densityfunction.DensityFunction;
import net.minecraft.world.level.levelgen.densityfunction.DensitySampler;
import net.minecraft.world.level.levelgen.densityfunction.DensityVolume;
import net.minecraft.world.level.levelgen.densityfunction.DfRewriteRule;
import net.minecraft.world.level.levelgen.densityfunction.SamplerContext;
import net.minecraft.world.level.levelgen.densityfunction.ScopedDensityBuffer;
import org.realisticworldgen.planet.CaveSeal;
import org.realisticworldgen.planet.Noise;
import org.realisticworldgen.planet.PlanetModel;
import org.realisticworldgen.planet.RockCaves;

/** Runtime-only density nodes. The public generator codec stores settings, never these bound nodes.
 *
 *  26.3 (R267): Minecraft compiles a density function once per RandomState into a {@link DensitySampler} shared by every
 *  worker thread, and asks it for whole volumes -- a chunk's 16 x height x 16 blocks at once, or an interpolated function's
 *  cell corners -- rather than block by block. So a node here keeps no per-chunk state of its own: each volume request
 *  samples every planet column it covers exactly once, into arrays local to that request, and the per-block terms are
 *  arithmetic on those. That is what the per-instance column memo this class used to carry was buying on 26.2. */
final class PlanetDensity implements DensityFunction {
    /** CHEESE is the planet's stand-in for vanilla's terrain gradient under sloped_cheese: depth below this column's
     *  surface at vanilla's slope ({@link PlanetCaves}). */
    enum Field { SOLID, HEIGHT, TEMPERATURE, MOISTURE, CONTINENTS, CHEESE }
    /** CONTRACT: SOLID is never positive at or above a column's sampled height plus this. The surface term
     *  crosses zero at height + 0.5 and every other term (undercut, caves) only removes material. NoiseExtent
     *  stops the engine's fill above that line, so a new term that can place material higher — an arch, a
     *  sea stack, anything overhanging its own column — must raise this constant or it will not generate. */
    static final double SOLID_CEILING_ABOVE_SURFACE=1;
    private final PlanetModel model;
    private final Field field;
    private final DensityFunction caves;
    private final ClosureMode closureMode;
    enum ClosureMode { BOTH, SEAL_ONLY, ROCK_ONLY, NONE, DIAGNOSTIC_STANDING_HEADROOM }
    PlanetDensity(PlanetModel model,Field field,DensityFunction caves) {
        this(model,field,caves,ClosureMode.BOTH);
    }
    PlanetDensity(PlanetModel model,Field field,DensityFunction caves,ClosureMode closureMode) {
        // Only SOLID composes with the vanilla function it is given; the climate and height fields answer from the planet
        // model alone and never read it, so they do not carry a vanilla subtree the compiler would rewrite for nothing.
        this.model=model;this.field=field;this.caves=field==Field.SOLID?caves:null;this.closureMode=closureMode;
    }
    @Override public DensitySampler compileSampler(CompileContext context) {
        return field==Field.SOLID?new Solid(model,caves.compileSampler(context),closureMode):new Column(model,field);
    }
    @Override public DensityFunction rewriteChildren(DfRewriteRule rule) {
        // Returning THIS when nothing changed lets the compiler's rewrite settle; a fresh node every pass would not.
        if(caves==null) return this;
        DensityFunction rewritten=rule.rewrite(caves);
        return rewritten==caves?this:new PlanetDensity(model,field,rewritten,closureMode);
    }
    /** HEIGHT and the climate fields are functions of the column only, which lets the compiler slice them to one level and
     *  sample each column once; CHEESE and SOLID vary with Y. */
    @Override public int domainAxes() {
        return switch(field) {
            case SOLID,CHEESE -> ALL_AXES;
            case HEIGHT,TEMPERATURE,MOISTURE,CONTINENTS -> AXIS_X|AXIS_Z;
        };
    }
    // The honest range of each field, not a pair of numbers wide enough to be safe. These are a CONTRACT: the compiler
    // uses them to prove one side of a min or max can never win and drop it, so an interval that is too narrow would
    // silently remove terrain and one of plus or minus infinity forbids every such shortcut. The bounds below follow from
    // the terrain range and the world height, which are fixed constants, and the cave function's own declared range where
    // this composes with it.
    @Override public Interval range() {return Interval.of((float)minValue(),(float)maxValue());}
    private double minValue() {
        return switch(field) {
            case SOLID -> Math.min(caves.range().min(),
                    (PlanetModel.MIN_TERRAIN_Y-PlanetChunkGenerator.WORLD_MIN_Y-PlanetChunkGenerator.WORLD_HEIGHT)/12.0-UNDERCUT_CAP);
            case HEIGHT -> PlanetModel.MIN_TERRAIN_Y;
            case TEMPERATURE,MOISTURE,CONTINENTS -> -1;
            case CHEESE -> (PlanetModel.MIN_TERRAIN_Y-PlanetChunkGenerator.WORLD_MIN_Y-PlanetChunkGenerator.WORLD_HEIGHT)*PlanetCaves.GRADIENT;
        };
    }
    private double maxValue() {
        return switch(field) {
            case SOLID -> (PlanetModel.MAX_TERRAIN_Y-PlanetChunkGenerator.WORLD_MIN_Y+1)/12.0;
            case HEIGHT -> PlanetModel.MAX_TERRAIN_Y+1;
            case TEMPERATURE,MOISTURE,CONTINENTS -> 1;
            case CHEESE -> (PlanetModel.MAX_TERRAIN_Y-PlanetChunkGenerator.WORLD_MIN_Y)*PlanetCaves.GRADIENT;
        };
    }
    /** The deepest the undercut can bite, which bounds how far below the surface term SOLID can fall. */
    private static final double UNDERCUT_CAP=16;
    @Override public MapCodec<? extends DensityFunction> codec() {return MapCodec.unit(this);}

    private static double fieldValue(PlanetModel model,Field field,PlanetModel.Sample s,int y) {
        return switch(field) {
            case HEIGHT -> s.height()+1;
            case TEMPERATURE -> s.temperature();
            case MOISTURE -> s.moisture()*2-1;
            case CONTINENTS -> Math.clamp((s.height()-model.config.seaLevel())/90-.15,-1,1);
            case CHEESE -> PlanetCaves.depthGradient(s.height(),y,model.config.seaLevel());
            case SOLID -> throw new IllegalStateException("SOLID is sampled by its own sampler");
        };
    }

    /** Every field but SOLID: one planet column per (x, z) of the request, then arithmetic in Y. */
    private record Column(PlanetModel model,Field field) implements DensitySampler {
        @Override public float sampleValue(SamplerContext context,int x,int y,int z) {
            return (float)fieldValue(model,field,model.column(x,z),y);
        }
        @Override public void sampleVolume(SamplerContext context,DensityBuffer out,DensityVolume volume) {
            for(int iz=0;iz<volume.sizeZ();iz++) for(int ix=0;ix<volume.sizeX();ix++) {
                var s=model.column(volume.blockX(ix),volume.blockZ(iz));
                int base=volume.indexUnchecked(ix,0,iz);
                for(int iy=0;iy<volume.sizeY();iy++) out.set(base+iy,(float)fieldValue(model,field,s,volume.blockY(iy)));
            }
        }
    }

    /** SOLID: the planet's surface, the undercut and the caves hung from it.
     *
     *  SOLID is evaluated for every block of a chunk. A volume request therefore reads each column's sample, its cave seal
     *  floor and the two neighbours the undercut measures slope against once, and the caves once, for the whole volume, as
     *  vanilla batches its own functions; the per-block work is the terms below. The caves are asked for only as high as the
     *  highest level any column of the request can use them (one above its surface), which cannot change a value -- an
     *  interpolated cave function reads the same cell corners for a block whatever the height of the request it is in. */
    private record Solid(PlanetModel model,DensitySampler caves,ClosureMode closureMode) implements DensitySampler {
        @Override public float sampleValue(SamplerContext context,int x,int y,int z) {
            if(closureMode!=ClosureMode.DIAGNOSTIC_STANDING_HEADROOM)
                return (float)density(context,x,y,z,closureMode);
            double head=density(context,x,y,z,ClosureMode.BOTH);
            if(head<0) return (float)head;
            // Contextual diagnostic equivalent of the volume repair: this voxel is a closed head over an originally
            // supported open foot. Restored heads are never consulted, so the operation cannot grow recursively.
            double foot=density(context,x,y-1,z,ClosureMode.BOTH);
            double floor=density(context,x,y-2,z,ClosureMode.BOTH);
            if(foot<0&&floor>=0&&RockCaves.of(model).closure(x,z)<1) {
                double sealOnly=density(context,x,y,z,ClosureMode.SEAL_ONLY);
                if(sealOnly<0) return (float)sealOnly;
            }
            return (float)head;
        }
        @Override public void sampleVolume(SamplerContext context,DensityBuffer out,DensityVolume volume) {
            if(closureMode==ClosureMode.DIAGNOSTIC_STANDING_HEADROOM) {
                // This contextual diagnostic reads y-1 and y-2. Evaluate every requested coordinate through the exact
                // point rule so arbitrary volume boundaries and non-unit interpolation steps cannot change its result.
                for(int iz=0;iz<volume.sizeZ();iz++) for(int ix=0;ix<volume.sizeX();ix++) {
                    int base=volume.indexUnchecked(ix,0,iz);
                    for(int iy=0;iy<volume.sizeY();iy++) out.set(base+iy,sampleValue(context,
                        volume.blockX(ix),volume.blockY(iy),volume.blockZ(iz)));
                }
                return;
            }
            int sx=volume.sizeX(),sy=volume.sizeY(),sz=volume.sizeZ(),columns=sx*sz;
            var samples=new PlanetModel.Sample[columns];
            double[] seals=new double[columns];
            int caveLevels=0;
            var rock=RockCaves.of(model);double[] shut=new double[columns];
            for(int iz=0;iz<sz;iz++) for(int ix=0;ix<sx;ix++) {
                int c=ix+iz*sx,bx=volume.blockX(ix),bz=volume.blockZ(iz);
                var s=samples[c]=model.column(bx,bz);
                seals[c]=Double.NaN;
                shut[c]=rock.closure(bx,bz);
                // The highest level of this column the caves can reach: y <= height + 1. A column the rock shuts asks for none.
                if((closureMode==ClosureMode.BOTH||closureMode==ClosureMode.ROCK_ONLY||
                        closureMode==ClosureMode.DIAGNOSTIC_STANDING_HEADROOM)&&shut[c]>=1) continue;
                int top=(int)Math.floor((Math.floor(s.height()+1)-volume.minBlockY())/volume.stepBlockY());
                caveLevels=Math.max(caveLevels,Math.min(sy,top+1));
            }
            ScopedDensityBuffer caveValues=null;DensityVolume caveVolume=null;
            if(caveLevels>0) {
                caveVolume=new DensityVolume(sx,caveLevels,sz,volume.minBlockX(),volume.minBlockY(),volume.minBlockZ(),
                        volume.stepBlockX(),volume.stepBlockY(),volume.stepBlockZ());
                caveValues=context.acquireBuffer(caveVolume);
                caves.sampleVolume(context,caveValues,caveVolume);
            }
            try {
                for(int iz=0;iz<sz;iz++) for(int ix=0;ix<sx;ix++) {
                    int c=ix+iz*sx,bx=volume.blockX(ix),bz=volume.blockZ(iz);
                    var s=samples[c];
                    // The undercut's inputs, read once per column and only for a column that can have a face to undercut.
                    double hardness=Double.NaN,east=Double.NaN,north=Double.NaN;
                    boolean faces=s.height()>model.config.seaLevel()+4;
                    if(faces) {
                        hardness=model.hardnessAt(bx,bz);
                        if(hardness>.5) {east=model.column(bx+3,bz).height();north=model.column(bx,bz+3).height();}
                    }
                    int base=volume.indexUnchecked(ix,0,iz);
                    for(int iy=0;iy<sy;iy++) {
                        int y=volume.blockY(iy);
                        double solid=surface(s,y);
                        if(faces) solid-=undercut(bx,y,bz,s,hardness,east,north);
                        boolean rockCanClose=closureMode==ClosureMode.BOTH||closureMode==ClosureMode.ROCK_ONLY||
                            closureMode==ClosureMode.DIAGNOSTIC_STANDING_HEADROOM;
                        if(y<=s.height()+1&&caveValues!=null&&(!rockCanClose||shut[c]<1)) {
                            if(Double.isNaN(seals[c])) seals[c]=CaveSeal.floor(model,bx,bz,s);
                            double close=closure(CaveSeal.closure(model.seed,bx,y,bz,seals[c]),shut[c]);
                            if(close<1) solid=Math.min(solid,caveValues.get(caveVolume.indexUnchecked(ix,iy,iz))+CaveSeal.CLOSED*close);
                        }
                        out.set(base+iy,(float)solid);
                    }
                }
            } finally {
                if(caveValues!=null) caveValues.close();
            }
        }
        private double closure(double seal,double rock) {
            return switch(closureMode) {
                case BOTH,DIAGNOSTIC_STANDING_HEADROOM -> Math.max(seal,rock);
                case SEAL_ONLY -> seal;
                case ROCK_ONLY -> rock;
                case NONE -> 0;
            };
        }
        private double density(SamplerContext context,int x,int y,int z,ClosureMode mode) {
            var s=model.column(x,z);
            double solid=surface(s,y)-undercut(x,y,z,s,Double.NaN,Double.NaN,Double.NaN);
            if(y<=s.height()+1) {
                double seal=CaveSeal.closure(model.seed,x,y,z,CaveSeal.floor(model,x,z,s));
                double rock=RockCaves.of(model).closure(x,z);
                double close=switch(mode) {
                    case BOTH,DIAGNOSTIC_STANDING_HEADROOM -> Math.max(seal,rock);
                    case SEAL_ONLY -> seal;
                    case ROCK_ONLY -> rock;
                    case NONE -> 0;
                };
                if(close<1) solid=Math.min(solid,caves.sampleValue(context,x,y,z)+CaveSeal.CLOSED*close);
            }
            return solid;
        }
        private static double surface(PlanetModel.Sample s,int y) {return (s.height()+.5-y)/12;}
        /** R165, first form: undercut cliff bases, rock shelters and wave-cut notches.
         *
         *  A height field cannot produce an overhang at all — one surface per column is the whole assumption — so
         *  this works in the density field instead, where a column may be solid, then air, then solid again.
         *
         *  It only ever REMOVES material strictly below the column's own surface. That single restriction buys
         *  three properties the requirement asks for. Nothing can float: the rock left standing above a notch is
         *  still attached to the slope behind it, because the notch is a slot cut into a face rather than a block
         *  suspended in air. The column's reported surface height is unchanged, so spawn placement, biome
         *  assignment and the atlas keep reading the same heightmap they always did. And carvers and aquifers
         *  compose with it, because it is part of the density the pipeline already consumes.
         *
         *  Geology decides where: a resistant bed over a weaker one is what weathers back into a shelter, so soft
         *  rock is left alone. Slope decides whether there is a face to undercut at all, measured across three
         *  blocks from cached columns — without it a plain would grow caves just under its own topsoil.
         *
         *  hardness, east and north are the column's own inputs when the caller has read them, NaN to read them here. */
        private double undercut(int x,int y,int z,PlanetModel.Sample s,double hardness,double east,double north) {
            double below=s.height()-y;
            // The caprock is the three blocks under the surface; the notch closes again by sixteen, so it is a
            // shelf in a wall rather than a tunnel, and the surface itself is never broken.
            if(below<=3||below>=16||s.height()<=model.config.seaLevel()+4) return 0;
            // Interpolated, not the cell's own rock: a discrete read here drew the shelter's edge along a coarse
            // cell boundary, which is a straight line a player can see (R168).
            if(Double.isNaN(hardness)) hardness=model.hardnessAt(x,z);
            double resistant=Math.clamp((hardness-.5)/.3,0,1);
            if(resistant<=0) return 0;
            if(Double.isNaN(east)) east=model.column(x+3,z).height();
            if(Double.isNaN(north)) north=model.column(x,z+3).height();
            double slope=Math.max(Math.abs(east-s.height()),Math.abs(north-s.height()))/3;
            double face=Math.clamp((slope-1.1)/1.4,0,1);
            if(face<=0) return 0;
            double band=Math.sin(Math.PI*(below-3)/13);
            double shape=Noise.value(model.seed^0x07E48A46L,x/23.0,y/11.0,z/23.0);
            return face*resistant*band*Math.max(0,shape-.18)/.82*1.6;
        }
    }
}
