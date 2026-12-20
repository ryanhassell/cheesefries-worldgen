package org.realisticworldgen.fabric;

import com.mojang.serialization.MapCodec;
import net.minecraft.core.HolderGetter;
import net.minecraft.util.Interval;
import net.minecraft.world.level.levelgen.NoiseRouterData;
import net.minecraft.world.level.levelgen.Noises;
import net.minecraft.world.level.levelgen.densityfunction.DensityBuffer;
import net.minecraft.world.level.levelgen.densityfunction.DensityFunction;
import net.minecraft.world.level.levelgen.densityfunction.DensityFunctions;
import net.minecraft.world.level.levelgen.densityfunction.DensitySampler;
import net.minecraft.world.level.levelgen.densityfunction.DensityVolume;
import net.minecraft.world.level.levelgen.densityfunction.DfRewriteRule;
import net.minecraft.world.level.levelgen.densityfunction.SamplerContext;
import net.minecraft.world.level.levelgen.densityfunction.ScopedDensityBuffer;
import net.minecraft.world.level.levelgen.synth.NormalNoise;
import org.realisticworldgen.planet.PlanetModel;

/** R244. Vanilla's caves, hung from this planet's surface instead of vanilla's.
 *
 *  The planet used to take vanilla's whole final_density and let it through only below min(surface - 12, sea level -
 *  12). That density is vanilla's TERRAIN as well as its caves -- air above vanilla's own surface, which for the
 *  continentalness this planet feeds it sits somewhere round Y 70 to 100 -- so it could not be let through any higher,
 *  and under every hill and mountain the bound was Y 51: every cave in high ground was cut along one plane, the flat
 *  stone ceiling at Y 50 reported from play, and no cave on land reached the surface. Algorithm 72 raised the bound to
 *  follow the ground and hollowed the mountains, because above vanilla's surface that density is all air.
 *
 *  So the terrain is left out and only the cave functions are taken, exactly as vanilla composes them in
 *  NoiseRouterData.overworld: cheese caverns, 2D and 3D spaghetti, cave entrances and pillars through
 *  {@link NoiseRouterData#underground}, except its unsupported noodle branch; the 0.64 scale, squeeze and bottom slide are interpolated over
 *  the same 4 x 8 x 4 cells. What they are hung from is the one thing replaced. Vanilla's sloped_cheese is its terrain
 *  gradient plus base_3d_noise, and every depth decision the caves make reads it: the switch between the near-surface
 *  branch, where only entrances open, and the underground one, and the top slide that thins caverns toward the ground.
 *  Here that gradient is measured from the planet's own surface ({@link PlanetDensity.Field#CHEESE}) at vanilla's slope,
 *  easing under high ground as vanilla's own does on its peaks, with vanilla's base_3d_noise still added. So caverns
 *  sit at honest depths under hills and mountains, spaghetti winds through the whole column, and entrances open the
 *  ground where vanilla's open theirs -- with no plane at any height, because nothing in it is measured from a height.
 *  Algorithm 192 removes only vanilla's noodle branch: its -0.05 to -0.10 density thickness made unsupported block-scale
 *  threads. Cheese, entrances, spaghetti and pillars remain as the transition bridge while named geological families
 *  replace it region by region. {@link #buildLegacyWithNoodles} exists only for identical-seed diagnostic comparison.
 *
 *  Cost is bounded where vanilla bounds it and one step further: every heavy function sits inside an interpolated node
 *  sampled at cell corners, and inside that node a corner well above its column's surface answers a constant before any
 *  noise is read, since the planet's own surface term decides everything there ({@link Gate}). */
final class PlanetCaves {
    private PlanetCaves() {}
    static final boolean PRODUCTION_NOODLES=false;
    /** Blocks above a corner column's surface past which no cave noise is read. Corners are four blocks apart
     *  horizontally and eight vertically, so this is two cells: a corner that high cannot pull an interpolated block
     *  under a neighbouring column's surface far enough to matter. */
    static final double ABOVE_SURFACE=16;
    /** Vanilla's sloped_cheese gradient per block of depth: 4 x factor x (3/384), at a factor of 5, the middle of
     *  vanilla's 3.95 to 6.25 spline. At this slope vanilla's switch at 1.5625 falls ten blocks under the surface. */
    static final double GRADIENT=5.0/32;
    /** How far the gradient falls under high ground, and over what height above the sea it falls. Vanilla's own factor
     *  is not one number: it is 5 to 6.3 over plains and hills and falls to 1.37 to 2.67 on its peaks, where it is what keeps
     *  a vanilla mountain's upper hundred blocks nearly solid (1 to 3% cavity in a generated vanilla peak against 4 to 7%
     *  under its hills). A planet mountain read at the plains slope was cheese-holed to 15 to 30% from sixteen blocks down.
     *  So the slope eases with the column's height above the sea, continuously, and caverns under a range begin deeper. */
    static final double PEAK_GRADIENT_SHARE=.4,HIGH_GROUND_FROM=100,HIGH_GROUND_OVER=300;
    /** Vanilla's noise cell: four blocks across, eight high. */
    private static final int CELL_XZ=4,CELL_Y=8;
    /** CHEESE: depth under the column's surface at the local slope. Above the surface the full slope is kept, since
     *  there the value only gates evaluation ({@link #belowSurface}) and is continuous with the depth at the surface. */
    static double depthGradient(double height,int y,int seaLevel) {
        if(y>=height) return (height-y)*GRADIENT;
        double t=Math.clamp((height-seaLevel-HIGH_GROUND_FROM)/HIGH_GROUND_OVER,0,1);
        t=t*t*(3-2*t);
        return (height-y)*GRADIENT*(1-(1-PEAK_GRADIENT_SHARE)*t);
    }
    static DensityFunction build(PlanetModel model,HolderGetter<DensityFunction> functions,HolderGetter<NormalNoise> noises,int topY) {
        return build(model,functions,noises,topY,PRODUCTION_NOODLES);
    }
    /** Diagnostic twin of {@link #build}: exact local 26.3 underground composition with both spaghetti operands omitted.
     * Production never calls this. It retains cave-layer/cheese, the true entrance-noise term and gated pillars. */
    static DensityFunction buildWithoutSpaghettiForDiagnostic(PlanetModel model,HolderGetter<DensityFunction> functions,
                                                               HolderGetter<NormalNoise> noises,int topY) {
        return buildComponentDiagnostic(model,functions,noises,true,true);
    }
    /** Controlled component-removal twins of the no-spaghetti bridge. The omitted operand is replaced by a closing
     * constant in vanilla's min(cheese, entrance), while pillars and every other term remain identical. */
    static DensityFunction buildWithoutEntranceForDiagnostic(PlanetModel model,HolderGetter<DensityFunction> functions,
                                                              HolderGetter<NormalNoise> noises,int topY) {
        return buildComponentDiagnostic(model,functions,noises,false,true);
    }
    static DensityFunction buildWithoutCheeseForDiagnostic(PlanetModel model,HolderGetter<DensityFunction> functions,
                                                            HolderGetter<NormalNoise> noises,int topY) {
        return buildComponentDiagnostic(model,functions,noises,true,false);
    }
    private static DensityFunction buildComponentDiagnostic(PlanetModel model,HolderGetter<DensityFunction> functions,
                                                             HolderGetter<NormalNoise> noises,boolean includeEntrance,
                                                             boolean includeCheese) {
        DensityFunction depth=new PlanetDensity(model,PlanetDensity.Field.CHEESE,null);
        DensityFunction sloped=DensityFunctions.cache(DensityFunctions.add(depth,
            NoiseRouterData.getFunction(functions,NoiseRouterData.BASE_3D_NOISE_OVERWORLD)));
        DensityFunction entrance=DensityFunctions.add(
            DensityFunctions.add(DensityFunctions.noise(noises.getOrThrow(Noises.CAVE_ENTRANCE),.75,.5),DensityFunctions.constant(.37F)),
            DensityFunctions.yClampedGradient(-10,30,.3F,0));
        DensityFunction layer=DensityFunctions.noise(noises.getOrThrow(Noises.CAVE_LAYER),8);
        DensityFunction cheese=DensityFunctions.add(
            DensityFunctions.mul(DensityFunctions.constant(4),layer.square()),
            DensityFunctions.add(
                DensityFunctions.add(DensityFunctions.constant(.27F),DensityFunctions.noise(noises.getOrThrow(Noises.CAVE_CHEESE),2.0/3)).clamp(-1,1),
                DensityFunctions.add(DensityFunctions.constant(1.5F),DensityFunctions.mul(DensityFunctions.constant(-.64F),sloped)).clamp(0,.5F)));
        DensityFunction pillars=NoiseRouterData.getFunction(functions,NoiseRouterData.PILLARS);
        DensityFunction gatedPillars=DensityFunctions.rangeChoice(pillars,-1000000,.03F,DensityFunctions.constant(-1000000),pillars);
        DensityFunction selectedEntrance=includeEntrance?entrance:DensityFunctions.constant(64);
        DensityFunction selectedCheese=includeCheese?cheese:DensityFunctions.constant(64);
        DensityFunction underground=DensityFunctions.max(DensityFunctions.min(selectedCheese,selectedEntrance),gatedPillars);
        DensityFunction near=DensityFunctions.mul(DensityFunctions.constant(5),selectedEntrance);
        DensityFunction caves=DensityFunctions.rangeChoice(sloped,-1000000,1.5625F,near,underground);
        caves=DensityFunctions.lerp(DensityFunctions.yClampedGradient(PlanetChunkGenerator.WORLD_MIN_Y,PlanetChunkGenerator.WORLD_MIN_Y+24,0,1),
            .1171875F,caves);
        return DensityFunctions.linearUpscale(belowSurface(depth,DensityFunctions.mul(caves,DensityFunctions.constant(.64F)),1),CELL_XZ,CELL_Y).squeeze();
    }
    /** Diagnostic-only reconstruction of the pre-192 bridge, for bounded identical-seed section comparisons. */
    static DensityFunction buildLegacyWithNoodles(PlanetModel model,HolderGetter<DensityFunction> functions,HolderGetter<NormalNoise> noises,int topY) {
        return build(model,functions,noises,topY,true);
    }
    private static DensityFunction build(PlanetModel model,HolderGetter<DensityFunction> functions,HolderGetter<NormalNoise> noises,int topY,boolean legacyNoodles) {
        DensityFunction depth=new PlanetDensity(model,PlanetDensity.Field.CHEESE,null);
        DensityFunction slopedCheese=DensityFunctions.cache(DensityFunctions.add(depth,
                NoiseRouterData.getFunction(functions,NoiseRouterData.BASE_3D_NOISE_OVERWORLD)));
        // Near the ground vanilla takes min(sloped_cheese, 5 x entrances). Its sloped_cheese there is its terrain, which
        // this planet does not use: min against it would let base_3d_noise pit the planet's surface. Entrances alone.
        DensityFunction nearSurface=DensityFunctions.mul(DensityFunctions.constant(5),NoiseRouterData.getFunction(functions,NoiseRouterData.ENTRANCES));
        DensityFunction caves=DensityFunctions.rangeChoice(slopedCheese,-1000000,1.5625F,nearSurface,
                NoiseRouterData.underground(functions,noises,slopedCheese));
        // Vanilla's bottom slide, closing the caves over the 24 blocks above the floor. Its top slide is a statement about
        // vanilla's 384-block column and is not carried over: at Y 240 to 304 it would put a ceiling in every mountain.
        caves=DensityFunctions.lerp(DensityFunctions.yClampedGradient(PlanetChunkGenerator.WORLD_MIN_Y,PlanetChunkGenerator.WORLD_MIN_Y+24,0,1),
                0.1171875F,caves);
        caves=DensityFunctions.linearUpscale(belowSurface(depth,DensityFunctions.mul(caves,DensityFunctions.constant(.64F)),1),CELL_XZ,CELL_Y).squeeze();
        return legacyNoodles?composeBridge(caves,noodle(depth,functions,noises,topY),true):composeBridge(caves,null,false);
    }
    /** Production keeps the broader vanilla bridge but no longer adds the unsupported block-scale noodle morphology. */
    static DensityFunction composeBridge(DensityFunction broad,DensityFunction noodles,boolean legacyNoodles) {
        return legacyNoodles?DensityFunctions.min(broad,java.util.Objects.requireNonNull(noodles)):broad;
    }
    /** The corner's own function, or a constant once the corner is {@link #ABOVE_SURFACE} over its column. */
    private static DensityFunction belowSurface(DensityFunction depth,DensityFunction function,float above) {
        return new Gate(depth,(float)(-ABOVE_SURFACE*GRADIENT),function,above);
    }
    /** Diagnostic reconstruction of NoiseRouterData.noodle, with its Y range running to the planet's ceiling rather than
     *  vanilla's Y 320 and each interpolated input gated to the ground. Production does not compose this branch. */
    private static DensityFunction noodle(DensityFunction depth,HolderGetter<DensityFunction> functions,HolderGetter<NormalNoise> noises,int topY) {
        DensityFunction y=NoiseRouterData.getFunction(functions,NoiseRouterData.Y);
        DensityFunction toggle=limited(y,depth,DensityFunctions.noise(noises.getOrThrow(Noises.NOODLE),1,1),topY,-1);
        DensityFunction thickness=limited(y,depth,DensityFunctions.mappedNoise(noises.getOrThrow(Noises.NOODLE_THICKNESS),1,1,-.05F,-.1F),topY,0);
        DensityFunction ridgeA=limited(y,depth,DensityFunctions.noise(noises.getOrThrow(Noises.NOODLE_RIDGE_A),2.6666666666666665,2.6666666666666665),topY,0);
        DensityFunction ridgeB=limited(y,depth,DensityFunctions.noise(noises.getOrThrow(Noises.NOODLE_RIDGE_B),2.6666666666666665,2.6666666666666665),topY,0);
        DensityFunction ridged=DensityFunctions.mul(DensityFunctions.constant(1.5F),DensityFunctions.max(ridgeA.abs(),ridgeB.abs()));
        return DensityFunctions.rangeChoice(toggle,-1000000,0,DensityFunctions.constant(64),DensityFunctions.add(thickness,ridged));
    }
    private static DensityFunction limited(DensityFunction y,DensityFunction depth,DensityFunction inRange,int topY,int outOfRange) {
        return DensityFunctions.linearUpscale(DensityFunctions.rangeChoice(y,-60,topY+1,
                belowSurface(depth,inRange,outOfRange),DensityFunctions.constant(outOfRange)),CELL_XZ,CELL_Y);
    }

    /** rangeChoice(depth, threshold, 1000000, function, constant), with the one difference that matters for cost.
     *
     *  On 26.2 a range choice evaluated only the branch each point took. 26.3's asks both branches for the whole volume and
     *  then picks, so the cave noise would be read at every corner of the 768-block column, most of it air over the planet's
     *  surface. This node reads the depth first and asks its function for the volume only as high as the highest corner that
     *  takes it. The values are the range choice's exactly: every point in range reads the function at the same position
     *  as before, and the function's value at a position does not depend on how tall a request it is part of. */
    private record Gate(DensityFunction depth,float threshold,DensityFunction function,float above) implements DensityFunction {
        private static final float MAX_EXCLUSIVE=1000000;
        @Override public DensitySampler compileSampler(CompileContext context) {
            return new Sampler(depth.compileSampler(context),threshold,function.compileSampler(context),above);
        }
        @Override public DensityFunction rewriteChildren(DfRewriteRule rule) {
            DensityFunction d=rule.rewrite(depth),f=rule.rewrite(function);
            return d==depth&&f==function?this:new Gate(d,threshold,f,above);
        }
        @Override public Interval range() {return Interval.encapsulating(function.range(),Interval.ofExact(above));}
        @Override public int domainAxes() {return depth.domainAxes()|function.domainAxes();}
        @Override public MapCodec<? extends DensityFunction> codec() {return MapCodec.unit(this);}
        private record Sampler(DensitySampler depth,float threshold,DensitySampler function,float above) implements DensitySampler {
            private boolean in(float d) {return d>=threshold&&d<MAX_EXCLUSIVE;}
            @Override public float sampleValue(SamplerContext context,int x,int y,int z) {
                return in(depth.sampleValue(context,x,y,z))?function.sampleValue(context,x,y,z):above;
            }
            @Override public void sampleVolume(SamplerContext context,DensityBuffer out,DensityVolume volume) {
                int sx=volume.sizeX(),sy=volume.sizeY(),sz=volume.sizeZ();
                depth.sampleVolume(context,out,volume);
                int levels=0;
                for(int iz=0;iz<sz;iz++) for(int ix=0;ix<sx;ix++) {
                    int base=volume.indexUnchecked(ix,0,iz);
                    for(int iy=sy-1;iy>=levels;iy--) if(in(out.get(base+iy))) {levels=iy+1;break;}
                }
                if(levels==0) {out.fill(above);return;}
                var reach=levels==sy?volume:new DensityVolume(sx,levels,sz,volume.minBlockX(),volume.minBlockY(),volume.minBlockZ(),
                        volume.stepBlockX(),volume.stepBlockY(),volume.stepBlockZ());
                try(ScopedDensityBuffer values=context.acquireBuffer(reach)) {
                    function.sampleVolume(context,values,reach);
                    for(int iz=0;iz<sz;iz++) for(int ix=0;ix<sx;ix++) {
                        int base=volume.indexUnchecked(ix,0,iz),reachBase=reach.indexUnchecked(ix,0,iz);
                        for(int iy=0;iy<sy;iy++) out.set(base+iy,iy<levels&&in(out.get(base+iy))?values.get(reachBase+iy):above);
                    }
                }
            }
        }
    }
}
