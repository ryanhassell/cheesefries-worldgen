package org.realisticworldgen.fabric;

import java.util.function.IntBinaryOperator;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.CrackingIceBlock;
import net.minecraft.world.level.block.state.BlockState;
import org.realisticworldgen.planet.Glaciers;
import org.realisticworldgen.planet.IceShelves;
import org.realisticworldgen.planet.Noise;
import org.realisticworldgen.planet.PlanetConfig;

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
                       IntBinaryOperator river,Store store,int sx,int sz) {
        if(top-ground<3) return;
        long seed=a.tongue().seed();
        if(a.crevasse()>0) {
            // Keep even a one-block snow bridge intact. Only colour the base of the slot.
            int bed=top-(int)Math.ceil(a.crevasse());
            if(bed>ground&&store.get(x,bed+1,z).isAir()&&ice(store.get(x,bed,z))
                    &&vein(seed,sx,sz)>-.4) store.set(x,bed,z,Blocks.BLUE_ICE.defaultBlockState());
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
        recess&=solidSides==3&&top-ground>=7&&a.firn()&&field(seed^0xA1C0L,sx,sz,5)>.23;
        if(recess) {
            if(river.applyAsInt(x,z)>=top-4) recess=false;
            for(var d:SIDES) if(river.applyAsInt(x+d[0],z+d[1])>=top-4) recess=false;
        }
        dress(seed,x,top,z,ground,new Rim(flat,a.firn(),drop,water,recess),store,sx,sz);
    }

    // Sample a wrapped shelf in the image nearest its outlet centre. Across a
    // pole the neighbouring columns then use one continuous pit and drift field.
    // Keep rim queries and all block access at the actual chunk coordinates.
    private static int shelfCoordinate(PlanetConfig config,int block,double outlet) {
        if(config.topology()!=PlanetConfig.Topology.WRAPPED) return block;
        int side=config.side();
        return block+(int)Math.round((outlet-(block+.5))/side)*side;
    }

    static void shelf(IceShelves shelves,IceShelves.At a,int x,int z,int ground,int sea,Store store) {
        if(a.part()==IceShelves.Part.BERG||a.crack()||a.water()!=DRY) return;
        int top=a.top(),base=Math.max(ground,(int)Math.ceil(a.keel())-1);
        if(top-base<3) return;
        var config=shelves.model().config;
        int sx=shelfCoordinate(config,x,a.shelf().x()),sz=shelfCoordinate(config,z,a.shelf().z());
        var rim=shelfRim(shelves,a,x,z,sea);
        if(rim.flat&&rim.interior&&pit(a.shelf().seed(),x,top,z,base,sea,store,sx,sz,rim.crest)) return;
        dress(a.shelf().seed(),x,top,z,base,new Rim(rim.flat,true,rim.water==DRY?0:top-rim.water,rim.water,false),store,sx,sz);
    }

    private record ShelfRim(boolean flat,boolean interior,int water,boolean crest) {}
    private static ShelfRim shelfRim(IceShelves shelves,IceShelves.At a,int x,int z,int sea) {
        int top=a.top();
        boolean flat=!a.melt()&&a.ridge()<1,crest=true;
        boolean interior=a.part()==IceShelves.Part.SHELF&&a.front()>6&&a.hinge()>4;
        int water=DRY;
        for(var d:SIDES) {
            var n=shelves.at(x+d[0],z+d[1]);
            if(n==null||n.part()==IceShelves.Part.BERG) {flat=false;continue;}
            if(n.part()!=IceShelves.Part.SHELF||n.melt()||n.shelf()!=a.shelf()) interior=false;
            int edge=n.crack()?sea:n.water();
            if(edge!=DRY) water=Math.max(water,edge);
            int side=n.top();
            if(side>=top) crest=false;
            if(edge!=DRY||Math.abs(side-top)>1) flat=false;
        }
        return new ShelfRim(flat,interior,water,crest);
    }

    private static final double FIRN_BLUE=.70;

    // The locator excludes pit footprints and predicted drifts in the same image as the painter.
    static boolean shelfHazard(IceShelves shelves,IceShelves.At a,int x,int z,int sea) {
        var config=shelves.model().config;
        int sx=shelfCoordinate(config,x,a.shelf().x()),sz=shelfCoordinate(config,z,a.shelf().z());
        long seed=a.shelf().seed();
        return pitRadiusSquared(seed,sx,sz)<1
                ||drift(seed,sx,sz,true)&&vein(seed,sx,sz)<=FIRN_BLUE&&shelfRim(shelves,a,x,z,sea).flat;
    }

    private static boolean drift(long seed,int x,int z,boolean firn) {
        return !firmLane(seed,x,z)
                &&field(seed^0xD411L,x,z,8)+.35*field(seed^0xD412L,x,z,3)>(firn?-.07:.43);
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
        return Math.abs(u-laneCentre(seed,band,v))<1.75;
    }

    private static double laneCentre(long seed,int band,int v) {
        return 22.0*band+6*Noise.value(seed^0x51D1L,band,0,v/32.);
    }

    // Wind-lengthened basins between the firm lanes. Stagger each row independently
    // so even a pit spanning four chunks has a single centre and an unbroken rim.
    static double pitRadiusSquared(long seed,int x,int z) {
        int u=(seed&1)==0?x:z,v=(seed&1)==0?z:x;
        int band=Math.floorDiv(u+11,22);
        double nearest=laneCentre(seed,band,v);
        if(Math.abs(u-nearest)<1.75) return 1;
        int gap=u<nearest?band-1:band;
        long row=Noise.mix(seed^0x71D4L^gap*0x9E3779B97F4A7C15L);
        int along=v+(int)(40*Noise.unit(row));
        long patch=Noise.mix(row^Math.floorDiv(along,40)*0xC2B2AE3D27D4EB4FL);
        if(Noise.unit(patch^1)<.18) return 1;
        double dv=Math.floorMod(along,40)-9-22*Noise.unit(patch^2);
        double b=dv/(4.5+3.5*Noise.unit(patch^3));
        if(Math.abs(b)>=1) return 1;
        double other=laneCentre(seed,gap==band?band+1:band-1,v);
        double width=Math.min(2.7+2*Noise.unit(patch^4),.5*Math.abs(other-nearest)-2);
        double skew=(Noise.unit(patch^5)-.5)*.65;
        double a=(u-.5*(nearest+other)-skew*dv-.85*field(patch,x,z,5))/width;
        return a*a+b*b;
    }

    static boolean pit(long seed,int x,int top,int z,int base,int sea,Store store) {
        return pit(seed,x,top,z,base,sea,store,x,z,false);
    }

    private static boolean pit(long seed,int x,int top,int z,int base,int sea,Store store,int sx,int sz,boolean crest) {
        double r2=pitRadiusSquared(seed,sx,sz);
        if(r2>=1) return false;
        // Half an ellipsoid gives steep sides and a broad, rounded bottom. Leave
        // two solid layers above the keel or bed and keep the entire void dry.
        int depth=Math.min(top-Math.max(sea+1,base+2),18+(int)Math.round(4*field(seed^0xC04DL,sx,sz,37)));
        if(depth<9||!store.get(x,top+1,z).isAir()) return false;
        // A flat rim permits a one-block step. If all four sides step down, a lid at the crest
        // would touch only air. Seat it at their common height, keeping at least four blocks of drop.
        int roof=crest?top-1:top;
        int floor=Math.min(roof-4,top-4-(int)Math.round((depth-4)*Math.sqrt(1-r2)));
        for(int y=top;y>=floor-1;y--) if(!ice(store.get(x,y,z))) return false;
        store.set(x,floor,z,Blocks.BLUE_ICE.defaultBlockState());
        for(int y=floor+1;y<roof;y++) store.set(x,y,z,Blocks.AIR.defaultBlockState());
        if(crest) store.set(x,top,z,Blocks.AIR.defaultBlockState());
        // The strained centre shatters on the next step. Vanilla handles the
        // cracking, propagation and break, just as for naturally occurring ice.
        int age=r2<.30?CrackingIceBlock.MAX_AGE:r2<.65?2:1;
        store.set(x,roof,z,Blocks.BRITTLE_ICE.defaultBlockState().setValue(CrackingIceBlock.AGE,age));
        return true;
    }

    static void dress(long seed,int x,int y,int z,int base,Rim rim,Store store) {
        dress(seed,x,y,z,base,rim,store,x,z);
    }

    private static void dress(long seed,int x,int y,int z,int base,Rim rim,Store store,int sx,int sz) {
        if(y-base<3||!ice(store.get(x,y,z))||!store.get(x,y+1,z).isAir()) return;
        if(rim.recess&&y-base>=7&&rim.drop==4&&rim.water==DRY) {
            for(int h=y-1;h>=y-4;h--) if(!ice(store.get(x,h,z))) return;
            store.set(x,y-2,z,Blocks.AIR.defaultBlockState());
            store.set(x,y-3,z,Blocks.AIR.defaultBlockState());
            store.set(x,y-4,z,Blocks.BLUE_ICE.defaultBlockState());
        }
        double blue=vein(seed,sx,sz);
        if(blue>(rim.drop>0?-.48:rim.firn?FIRN_BLUE:.44)) {
            // Continue a coloured patch down its exposed wall, stopping at the first
            // change of material. Never fill existing air, meltwater, rubble or rock.
            int depth=Math.min(16,Math.max(rim.drop,2)+(int)Math.floor(2*blue));
            for(int h=y;h>=y-depth&&h>base;h--) {
                var old=store.get(x,h,z);
                if(!ice(old)) break;
                if(!old.is(Blocks.BLUE_ICE)) store.set(x,h,z,Blocks.BLUE_ICE.defaultBlockState());
            }
        } else if(rim.flat&&rim.drop==0&&rim.water==DRY&&drift(seed,sx,sz,rim.firn)
                &&ice(store.get(x,y-1,z))&&ice(store.get(x,y-2,z))) {
            store.set(x,y,z,Blocks.POWDER_SNOW.defaultBlockState());
        }
        if(rim.water==DRY||rim.water>y||rim.water<=base) return;
        double rock=field(seed^0xB01DL,sx,sz,3.5)+.28*field(seed^0xB02DL,sx,sz,1.75);
        if(rock<.56) return;
        // At a shallow shore the erratic stands on the bank. In a deep crack
        // embed its crown in the wall beside the water, with an ice roof above.
        int h=y-rim.water<=2?y:rim.water;
        if(h-1<=base||!ice(store.get(x,h-1,z))||!ice(store.get(x,h,z))) return;
        if(h<y&&(!ice(store.get(x,h+1,z))||!ice(store.get(x,h+2,z)))) return;
        var stone=field(seed^0xB03DL,sx,sz,6)>0?Blocks.ANDESITE:Blocks.COBBLESTONE;
        store.set(x,h,z,stone.defaultBlockState());
        if(h==y&&rock>.72&&store.get(x,h+2,z).isAir()) store.set(x,++h,z,stone.defaultBlockState());
        if(field(seed^0xB04DL,sx,sz,3)>-.22)
            store.set(x,h+1,z,Blocks.PALE_MOSS_CARPET.defaultBlockState());
    }
}
