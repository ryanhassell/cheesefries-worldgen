package org.realisticworldgen.fabric;

import java.util.function.IntBinaryOperator;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import org.realisticworldgen.planet.Glaciers;
import org.realisticworldgen.planet.IceShelves;
import org.realisticworldgen.planet.Noise;

/** Read neighbouring columns only from the immutable terrain model. Block reads and
 * writes stay in the current column, even where a crevasse crosses a chunk edge. */
final class GlacierSurface {
    private GlacierSurface() {}
    interface Store {
        BlockState get(int x,int y,int z);
        void set(int x,int y,int z,BlockState state);
    }
    private static final int[][] SIDES={{1,0},{-1,0},{0,1},{0,-1}};
    private static final int DRY=Integer.MIN_VALUE;

    static void valley(Glaciers glaciers,Glaciers.At a,int x,int top,int z,int ground,
                       IntBinaryOperator river,Store store) {
        if(top-ground<3) return;
        long seed=a.tongue().seed();
        if(a.crevasse()>0) {
            // Keep even a one-block snow bridge intact. Only colour the base of the slot.
            int bed=top-(int)Math.ceil(a.crevasse());
            if(bed>ground&&store.get(x,bed+1,z).isAir()&&ice(store.get(x,bed,z))
                    &&vein(seed,x,z)>-.4) store.set(x,bed,z,Blocks.BLUE_ICE.defaultBlockState());
            return;
        }
        if(a.medial()||a.debris()>.55) return;
        boolean flat=true;
        int drop=0,water=DRY,solidSides=0;
        boolean recess=false;
        for(var d:SIDES) {
            var n=glaciers.at(x+d[0],z+d[1]);
            if(n==null||n.part()!=Glaciers.Part.ICE) {
                flat=false;
                if(n!=null&&n.part()==Glaciers.Part.STREAM&&Double.isFinite(n.water()))
                    water=Math.max(water,(int)Math.floor(n.water()));
                continue;
            }
            int y=(int)Math.floor(n.surface());
            if(n.crevasse()>0) {
                flat=false;
                int cut=top-y+(int)Math.ceil(n.crevasse());
                drop=Math.max(drop,cut);
                if(!n.bridged()&&cut==4&&y>=top-1) recess=true;
            } else {
                if(Math.abs(y-top)>1) flat=false;
                if(y>=top-1&&n.floor()<top-5) solidSides++;
            }
        }
        // A small side chamber is possible only in a thick, dry, unbroken wall.
        // Its floor matches the nearby open slot; leave two blocks of solid roof.
        recess&=solidSides==3&&top-ground>=7&&a.firn()&&field(seed^0xA1C0L,x,z,5)>.23;
        if(recess) {
            if(river.applyAsInt(x,z)>=top-4) recess=false;
            for(var d:SIDES) if(river.applyAsInt(x+d[0],z+d[1])>=top-4) recess=false;
        }
        dress(seed,x,top,z,ground,new Rim(flat,a.firn(),drop,water,recess),store);
    }

    static void shelf(IceShelves shelves,IceShelves.At a,int x,int z,int ground,int sea,Store store) {
        if(a.part()==IceShelves.Part.BERG||a.crack()||a.water()!=DRY) return;
        int top=a.top(),base=Math.max(ground,(int)Math.ceil(a.keel())-1);
        if(top-base<3) return;
        boolean flat=!a.melt()&&a.ridge()<1;
        int water=DRY;
        for(var d:SIDES) {
            var n=shelves.at(x+d[0],z+d[1]);
            if(n==null||n.part()==IceShelves.Part.BERG) {flat=false;continue;}
            int edge=n.crack()?sea:n.water();
            if(edge!=DRY) water=Math.max(water,edge);
            if(edge!=DRY||Math.abs(n.top()-top)>1) flat=false;
        }
        dress(a.shelf().seed(),x,top,z,base,new Rim(flat,true,water==DRY?0:top-water,water,false),store);
    }

    record Rim(boolean flat,boolean firn,int drop,int water,boolean recess) {}
    private static boolean ice(BlockState s) {
        return s.is(Blocks.SNOW_BLOCK)||s.is(Blocks.PACKED_ICE)||s.is(Blocks.BLUE_ICE);
    }
    private static double field(long seed,int x,int z,double scale) {
        return Noise.value(seed,(x+.5)/scale,0,(z+.5)/scale);
    }
    private static double vein(long seed,int x,int z) {
        return field(seed^0x1CE1L,x,z,9)+.34*field(seed^0x1CE2L,x,z,3.5);
    }

    // Wind scours winding lanes of hard snow through the drifts. The displacement
    // changes by less than a block per step so there is always a connected way through.
    static boolean firmLane(long seed,int x,int z) {
        int u=(seed&1)==0?x:z,v=(seed&1)==0?z:x;
        int band=Math.floorDiv(u+11,22);
        double centre=22.0*band+6*Noise.value(seed^0x51D1L,band,0,v/32.);
        return Math.abs(u-centre)<1.75;
    }

    static void dress(long seed,int x,int y,int z,int base,Rim rim,Store store) {
        if(y-base<3||!ice(store.get(x,y,z))||!store.get(x,y+1,z).isAir()) return;
        if(rim.recess&&y-base>=7&&rim.drop==4&&rim.water==DRY) {
            for(int h=y-1;h>=y-4;h--) if(!ice(store.get(x,h,z))) return;
            store.set(x,y-2,z,Blocks.AIR.defaultBlockState());
            store.set(x,y-3,z,Blocks.AIR.defaultBlockState());
            store.set(x,y-4,z,Blocks.BLUE_ICE.defaultBlockState());
        }
        double blue=vein(seed,x,z);
        if(blue>(rim.drop>0?-.48:rim.firn?.70:.44)) {
            // Continue a coloured patch down its exposed wall, stopping at the first
            // change of material. Never fill existing air, meltwater, rubble or rock.
            int depth=Math.min(16,Math.max(rim.drop,2)+(int)Math.floor(2*blue));
            for(int h=y;h>=y-depth&&h>base;h--) {
                var old=store.get(x,h,z);
                if(!ice(old)) break;
                if(!old.is(Blocks.BLUE_ICE)) store.set(x,h,z,Blocks.BLUE_ICE.defaultBlockState());
            }
        } else if(rim.flat&&rim.drop==0&&rim.water==DRY&&!firmLane(seed,x,z)
                &&field(seed^0xD411L,x,z,8)+.35*field(seed^0xD412L,x,z,3)>(rim.firn?-.07:.43)
                &&ice(store.get(x,y-1,z))&&ice(store.get(x,y-2,z))) {
            store.set(x,y,z,Blocks.POWDER_SNOW.defaultBlockState());
        }
        if(rim.water==DRY||rim.water>y||rim.water<=base) return;
        double rock=field(seed^0xB01DL,x,z,3.5)+.28*field(seed^0xB02DL,x,z,1.75);
        if(rock<.56) return;
        // At a shallow shore the erratic stands on the bank. In a deep crack
        // embed its crown in the wall beside the water, with an ice roof above.
        int h=y-rim.water<=2?y:rim.water;
        if(h-1<=base||!ice(store.get(x,h-1,z))||!ice(store.get(x,h,z))) return;
        if(h<y&&(!ice(store.get(x,h+1,z))||!ice(store.get(x,h+2,z)))) return;
        var stone=field(seed^0xB03DL,x,z,6)>0?Blocks.ANDESITE:Blocks.COBBLESTONE;
        store.set(x,h,z,stone.defaultBlockState());
        if(h==y&&rock>.72&&store.get(x,h+2,z).isAir()) store.set(x,++h,z,stone.defaultBlockState());
        if(field(seed^0xB04DL,x,z,3)>-.22)
            store.set(x,h+1,z,Blocks.PALE_MOSS_CARPET.defaultBlockState());
    }
}
