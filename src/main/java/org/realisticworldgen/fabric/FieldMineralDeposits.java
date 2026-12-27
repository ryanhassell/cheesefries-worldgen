package org.realisticworldgen.fabric;

import java.util.List;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.level.EmptyBlockGetter;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import org.realisticworldgen.planet.*;

/** Shallow field specimens. A small intrusion, bed or reaction pocket, including its barren rock,
 * must fit in real strata below the original surface. An exposed end faces existing air. The
 * deposit list, saved material palettes and existing bodies retain their original meanings. */
final class FieldMineralDeposits {
    private FieldMineralDeposits() {}

    enum Mineral {
        PENTLANDITE,ILMENITE,APATITE,SCHEELITE;

        Block rock() {
            return switch(this) {
                case PENTLANDITE->FieldMinerals.GABBRO;
                case ILMENITE->FieldMinerals.ANORTHOSITE;
                case APATITE->FieldMinerals.PHOSPHORITE;
                case SCHEELITE->SpeleoContent.SKARN;
            };
        }
        Block ore() {
            return switch(this) {
                case PENTLANDITE->FieldMinerals.GABBRO_NICKEL_ORE;
                case ILMENITE->FieldMinerals.ANORTHOSITE_TITANIUM_ORE;
                case APATITE->FieldMinerals.PHOSPHORITE_APATITE_ORE;
                case SCHEELITE->FieldMinerals.SKARN_TUNGSTEN_ORE;
            };
        }

        // Match the unit AND its actual face. No fallback to stone, deepslate, loose cover or an ore.
        boolean fits(Lithology.Unit unit,Block block) {
            return switch(this) {
                case PENTLANDITE->unit==Lithology.Unit.BASALT&&block==Blocks.BASALT
                        ||unit==Lithology.Unit.DOLERITE&&block==RockContent.rock(RockFamily.DOLERITE);
                case ILMENITE->unit==Lithology.Unit.DIORITE&&block==Blocks.DIORITE
                        ||unit==Lithology.Unit.GNEISS&&block==RockContent.rock(RockFamily.GNEISS);
                case APATITE->limestone(unit,block)
                        ||unit==Lithology.Unit.MUDSTONE&&block==RockContent.rock(RockFamily.SHALE);
                case SCHEELITE->limestone(unit,block)
                        ||unit==Lithology.Unit.DOLOMITE&&block==RockContent.rock(RockFamily.LIMESTONE);
            };
        }
        private static boolean limestone(Lithology.Unit unit,Block block) {
            return unit==Lithology.Unit.LIMESTONE&&(block==Blocks.CALCITE||block==RockContent.rock(RockFamily.LIMESTONE));
        }

        // Sulfide blebs, an oxide band, phosphate nodules in one bed, and two contact pockets.
        boolean rich(int along,int across,int up) {
            return switch(this) {
                case PENTLANDITE->across==0&&(up==0&&along!=1||up==-1&&(along==2||along==3));
                case ILMENITE->up==0&&(across==0||across==1&&along>=2&&along<=4);
                case APATITE->across==0&&(along==0||along==5)||along==2&&Math.abs(across)==1
                        ||along==3&&across==1||along==4&&across==-1;
                case SCHEELITE->across==0&&(up==0&&(along<=1||along==3||along==4)||up==1&&along==3);
            };
        }
    }

    static long key(PlanetModel model,int x,int z) {
        if(model.config.topology()==PlanetConfig.Topology.WRAPPED) {
            x=Math.floorMod(x,model.config.side());
            z=Math.floorMod(z,model.config.side());
        }
        return Noise.mix(model.seed^0x4649454C444D494EL^x*0x9E3779B97F4A7C15L^z*0x85157AF5D66D8415L);
    }

    private static Mineral province(Geology.Province province) {
        return switch(province) {
            case VOLCANIC->Mineral.PENTLANDITE;
            case CRATON,METAMORPHIC->Mineral.ILMENITE;
            case CARBONATE,SEDIMENTARY->Mineral.APATITE;
            default->null;
        };
    }

    static Mineral district(PlanetModel model,Deposits deposits,int x,int z,long key) {
        if((key&1)!=0) return null;
        if(deposits.zoneAt(x+8,z+8)==Aureole.Zone.SKARN) return Mineral.SCHEELITE;
        return (key&6)==0?province(model.geology.at(x+8,z+8)):null;
    }

    static void lay(PlanetModel model,Deposits deposits,int x0,int z0,int floor,DepositBlocks.Top top,
                    DepositBlocks.Store store,List<Deposit> nearby) {
        long key=key(model,x0,z0);
        Mineral kind=district(model,deposits,x0,z0,key);
        if(kind==null) return;
        int sea=model.config.seaLevel(),base=Math.max(sea+1,floor+1);
        int trials=0;
        // Prefer standing faces, including cave walls. Probe a quarter of the interior columns
        // except in the narrow skarn ring. The two-block margin contains the widest shoulder.
        int stride=kind==Mineral.SCHEELITE?1:2,side=10/stride;
        for(int i=0;i<side*side&&trials<6;i++) {
            int x=x0+3+stride*(i%side)+(int)(key>>>8&(stride-1));
            int z=z0+3+stride*(i/side)+(int)(key>>>9&(stride-1));
            int roof=top.at(x,z);
            if(roof<=base+2||!store.openForRib(x,roof,z)) continue;
            for(var dir:Direction.Plane.HORIZONTAL) {
                int dx=dir.getStepX(),dz=dir.getStepZ();
                if(!inside(x0,z0,x+5*dx,z+5*dz)) continue;
                int a=x-dx,b=z-dz;
                for(int y=Math.min(roof-1,top.at(a,b)+1);y>=Math.max(base,roof-24);y--) {
                    if(!store.get(a,y,b).isAir()||!store.get(a,y+1,b).isAir()
                            ||!store.get(a,y-1,b).isCollisionShapeFullBlock(EmptyBlockGetter.INSTANCE,BlockPos.ZERO)
                            ||store.get(x,y,z).isAir()) continue;
                    if(!kind.fits(model.lithology.profile(x,z).at(y),store.get(x,y,z).getBlock())) continue;
                    if(place(model,deposits,kind,x,y,z,dx,dz,top,store,nearby)) return;
                    if(++trials>=6) break;
                }
                if(trials>=6) break;
            }
        }

        // Where the cutting has not reached the lens, leave it under cover. Fixed attempts only.
        for(int i=0;i<3;i++) {
            long roll=Noise.mix(key+i);
            int x=x0+4+(int)(roll&7),z=z0+4+(int)(roll>>>3&7);
            int dx=(roll&64)==0?(x<x0+8?1:-1):0,dz=dx==0?(z<z0+8?1:-1):0;
            int roof=top.at(x,z),y=roof-6-(int)(roll>>>7&15);
            if(y>=base&&store.openForRib(x,roof,z)
                    &&place(model,deposits,kind,x,y,z,dx,dz,top,store,nearby)) return;
        }
    }

    private static boolean inside(int x0,int z0,int x,int z) {
        return x>x0&&x<x0+15&&z>z0&&z<z0+15;
    }

    // Never enter an older body's envelope or the reach of a lode's ascending gangue trace.
    private static boolean reserved(List<Deposit> nearby,int x,int y,int z) {
        for(var d:nearby) {
            if(y+1<d.minY||y-1>d.maxY+VeinTraces.RISE) continue;
            if(CliffLodes.lode(d.type)||x>=d.minX&&x<=d.maxX&&z>=d.minZ&&z<=d.maxZ) return true;
        }
        return false;
    }

    // Validate the complete lens before writing a single block. A contact pocket must stay in
    // the same winning intrusion's skarn ring and in carbonate at every height, as for marble.
    static boolean place(PlanetModel model,Deposits deposits,Mineral kind,int x,int y,int z,int dx,int dz,
                         DepositBlocks.Top top,DepositBlocks.Store store,List<Deposit> nearby) {
        Aureole contact=null;
        for(int pass=0;pass<2;pass++) for(int d=0;d<6;d++) {
            int radius=d==0||d==5?1:2;
            for(int w=-radius;w<=radius;w++) {
                int a=x+dx*d+dz*w,b=z+dz*d-dx*w;
                int h=kind==Mineral.APATITE||d==0||d==5||Math.abs(w)==2?0:1;
                if(pass==0) {
                    if(top.at(a,b)<=y+h||reserved(nearby,a,y,b)) return false;
                    if(kind==Mineral.SCHEELITE) {
                        var aureole=deposits.aureoleAt(a,b);
                        if(aureole==null||aureole.zoneAt(a,b)!=Aureole.Zone.SKARN
                                ||contact!=null&&contact.seed!=aureole.seed) return false;
                        contact=aureole;
                    } else if(province(model.geology.at(a,b))!=kind
                            ||kind==Mineral.APATITE&&deposits.zoneAt(a,b)==Aureole.Zone.SKARN) return false;
                    var profile=model.lithology.profile(a,b);
                    for(int u=-h;u<=h;u++) {
                        var state=store.get(a,y+u,b);
                        if(!state.getFluidState().isEmpty()||!kind.fits(profile.at(y+u),state.getBlock())) return false;
                    }
                } else {
                    for(int u=-h;u<=h;u++) {
                        var block=kind.rich(d,w,u)?kind.ore():kind.rock();
                        store.set(a,y+u,b,block.defaultBlockState());
                    }
                }
            }
        }
        return true;
    }
}
