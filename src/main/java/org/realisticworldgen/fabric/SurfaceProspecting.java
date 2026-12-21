package org.realisticworldgen.fabric;

import java.util.BitSet;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import org.realisticworldgen.planet.Deposit;
import org.realisticworldgen.planet.Deposits.Ore;
import org.realisticworldgen.planet.Ecoregions;
import org.realisticworldgen.planet.Noise;
import org.realisticworldgen.planet.PlanetModel;

/** One deposit pass. Only successful writes compete, so a skipped host, halo or failed secondary
 *  cannot stain the ground. No reads in other chunks, no changes to ore or placer rolls. */
final class SurfaceProspecting {
    static final int LIMIT=24;
    private static final long WEATHERING=0x374AA2962L;
    @FunctionalInterface interface Dry {boolean at(int x,int z);}
    enum Stain {RUST,GREEN,BLUE}
    enum Flower {
        COPPER("copper_flower"),VIOLET("zinc_violet"),ALYSSUM("serpentine_alyssum"),MILKVETCH("milkvetch");
        final String path;
        Flower(String path) {this.path=path;}
    }
    private record Sample(int depth,Ore ore,Deposit body,int dx,int dz) {
        long seed() {return body.seed;}
    }
    private boolean copper;
    private Sample[] samples;

    void record(int index,int depth,Ore ore,Deposit body,int x,int z) {
        if(depth<1||depth>LIMIT||ore==null) return;
        if(!HillsideFloat.carries(ore)) return;
        // Bog iron and laterite already have a surface expression.
        switch(body.type) {
            case IRON_CRUST,LATERITE_IRON -> {return;}
            default -> {}
        }
        if(ore==Ore.COPPER) copper=true;
        if(samples==null) samples=new Sample[256];
        if(samples[index]==null||samples[index].depth()>depth)
            samples[index]=new Sample(depth,ore,body,x-(int)Math.floor(body.x),z-(int)Math.floor(body.z));
    }

    Stain stain(int index,int x,int z,Dry dry) {
        if(samples==null||samples[index]==null) return null;
        var sample=samples[index];
        switch(sample.ore()) {
            case GOLD,SILVER,TIN,LEAD,ZINC,COPPER,IRON -> {}
            default -> {return null;}
        }
        // Broken bands of oxidation. Body-relative coordinates repeat across the planet wrap.
        long seed=sample.seed()^WEATHERING;
        double dx=sample.dx(),dz=sample.dz();
        double weather=Noise.value(seed,dx/5,0,dz/5)+.38*Noise.value(~seed,dx/2,0,dz/2);
        if(weather<.07+.012*sample.depth()) return null;
        if(sample.ore()!=Ore.COPPER) return Stain.RUST;
        return dry.at(x,z)?Stain.BLUE:Stain.GREEN;
    }

    /** Small colonies in the soil gaps between stains. A deep body, a garden plant or
     *  a neighbouring chunk never seeds one. */
    Flower flower(int index) {
        if(samples==null||samples[index]==null) return null;
        var s=samples[index];
        var species=switch(s.ore()) {
            case COPPER -> Flower.COPPER;
            case ZINC,LEAD -> Flower.VIOLET;
            case PLATINUM,JADE -> Flower.ALYSSUM;
            case URANIUM -> Flower.MILKVETCH;
            default -> null;
        };
        if(species==null) return null;
        long seed=s.seed()^0x710577E5L;
        double patch=Noise.value(seed,s.dx()/3.5,0,s.dz()/3.5);
        double scatter=Noise.value(~seed,s.dx(),0,s.dz());
        return patch+.55*scatter>.52+.006*s.depth()?species:null;
    }

    void scatter(int minX,int minZ,int[] tops,DepositBlocks.Top top,DepositBlocks.Store store) {
        if(samples==null) return;
        HillsideFloat.Height height=i->{
            if(tops[i]==Integer.MIN_VALUE) tops[i]=top.at(minX+(i&15),minZ+(i>>4));
            return tops[i];
        };
        for(int i=0;i<samples.length;i++) {
            var sample=samples[i];
            if(sample==null) continue;
            long draw=HillsideFloat.draw(sample.seed(),sample.dx(),sample.dz());
            if(!HillsideFloat.sheds(draw)) continue;
            int sx=minX+(i&15),sz=minZ+(i>>4);
            if(!store.get(sx,tops[i]+1,sz).isAir()) continue;
            var source=store.get(sx,tops[i],sz);
            if(!soil(source.getBlock())&&!DepositBlocks.host(source)&&!source.is(VolcanoContent.OXIDE_ROCK)
                    &&!source.is(GossanContent.GREEN)&&!source.is(GossanContent.BLUE)) continue;
            var landing=HillsideFloat.fall(i,draw,height);
            if(landing==null) continue;
            int j=landing.index(),x=minX+(j&15),z=minZ+(j>>4),y=tops[j];
            if(!store.get(x,y+1,z).isAir()) continue;
            var ground=store.get(x,y,z);
            if(!soil(ground.getBlock())&&!DepositBlocks.host(ground)&&!DepositBlocks.gravel(ground)) continue;
            store.set(x,y+1,z,OreFloatBlock.of(sample.ore()).defaultBlockState()
                    .setValue(OreFloatBlock.PIECES,landing.pieces()));
        }
    }

    // Reuse the shallowest successful sample in each column. Only the cliff test needs the body.
    void seeps(int minX,int minZ,int floor,int[] tops,DepositBlocks.Top top,BitSet claims,DepositBlocks.Store store,Dry dry) {
        if(!copper) return;
        var occupied=new BitSet(256);
        int count=0;
        for(int i=0;i<samples.length;i++) {
            var s=samples[i];
            if(s==null||s.ore()!=Ore.COPPER) continue;
            int x=minX+(i&15),z=minZ+(i>>4),y=tops[i]-s.depth();
            if(CopperSeeps.trail(i,x,y,z,s.body(),floor,tops,top,claims,store,dry,occupied)
                    &&++count==CopperSeeps.LIMIT) return;
        }
    }

    static boolean dry(PlanetModel model,int x,int z) {
        var point=model.grid.facePoint(x,z);
        int cell=model.grid.cellAt(x,z);
        return Ecoregions.position(model.ecoregions().aridity(point.face(),point.u(),point.v(),
                model.moisture(cell),model.continental(cell)))==0;
    }

    static boolean soil(Block block) {
        return block==Blocks.GRASS_BLOCK||block==Blocks.DIRT||block==Blocks.COARSE_DIRT||block==Blocks.PODZOL;
    }

    void finish(int minX,int minZ,int[] tops,DepositBlocks.Store store,Dry dry) {
        if(samples==null) return;
        for(int i=0;i<samples.length;i++) {
            if(samples[i]==null) continue;
            int x=minX+(i&15),z=minZ+(i>>4),y=tops[i];
            if(!store.get(x,y+1,z).isAir()) continue;
            var top=store.get(x,y,z);
            if(top.is(Blocks.CINNABAR)||(!soil(top.getBlock())&&!DepositBlocks.host(top))) continue;
            var stain=stain(i,x,z,dry);
            if(stain==null) {
                if(!soil(top.getBlock())||!top.is(net.minecraft.tags.BlockTags.SUPPORTS_VEGETATION)) continue;
                var flower=flower(i);
                if(flower!=null) store.set(x,y+1,z,IndicatorFlowers.block(flower).defaultBlockState());
                continue;
            }
            var cap=switch(stain) {
                case RUST -> VolcanoContent.OXIDE_ROCK.defaultBlockState().setValue(OxideRockBlock.BOXWORK,
                        OxideRockBlock.Boxwork.of(samples[i].ore()));
                case GREEN -> GossanContent.GREEN.defaultBlockState();
                case BLUE -> GossanContent.BLUE.defaultBlockState();
            };
            store.set(x,y,z,cap);
        }
    }
}
