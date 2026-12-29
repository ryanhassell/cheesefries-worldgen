package org.realisticworldgen.fabric;

import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import org.realisticworldgen.planet.Lithology;
import org.realisticworldgen.planet.Noise;
import org.realisticworldgen.planet.PlanetModel;
import org.realisticworldgen.planet.StonyDesert;
import org.realisticworldgen.planet.Winds;

/** SURFACE-1. The blocks of a stony desert ({@link StonyDesert}): a pavement of dark, polished stones over pale ground, the floors of dry
 *  washes cut a block into it, and wind-faceted boulders standing on it, over any block store, so the generator lays a chunk and a test
 *  lays it in memory by the same code.
 *
 *  <ul>
 *  <li>THE PAVEMENT. Each claimed column's top block is one clast and no more -- a desert pavement IS a single layer of stones over the fine
 *      ground the wind could not lift -- either a dark polished stone ({@link AtacamaContent#DESERT_PAVEMENT}, the varnished
 *      {@link DryColdContent#VARNISHED_ROCK}, or the rock's own gravel) or the pale ground showing between (dried silt, from
 *      the fines the stones sit in). How much is stone grows with the rule's weight ({@link StonyDesert#coverage}): a thin scatter at the
 *      edge of the country and a close mosaic in its heart, in patches a fine field draws, so the plain is neither a sheet nor a
 *      lattice.</li>
 *  <li>THE WASHES. Where the wash network ({@link StonyDesert#wash}) crosses a column the top block is cut away and the floor under it is
 *      sand and gravel, pale against the dark pavement: a floor a block under the plain that the rare flood has swept clean. Cut a block
 *      and no more, so it is walkable and the network reads from a distance.</li>
 *  <li>THE VENTIFACTS. A jittered lattice of candidates one to a {@link #SPACING}-block cell, each a pure function of the planet and
 *      its cell: a boulder with its long axis along the wind (the pressure field's heading) and its windward side PLANED into a long facet,
 *      the lee side left steep, capped with the polish the sand-blast gave it. One to {@link StonyDesert#MAX_BOULDER} courses tall,
 *      rooted in the ground at the centre and carried down to the ground on its downhill side, never on air, never in a wash.</li>
 *  </ul>
 *  Only the chunk's own columns are read or written. */
public final class StonyDesertBlocks {
    private StonyDesertBlocks() {}
    public interface Store {
        BlockState get(int x,int y,int z);
        void set(int x,int y,int z,BlockState state);
    }
    public interface Palette {
        Lithology.Unit unit(int x,int z);
        BlockState rock(Lithology.Unit unit,int x,int y,int z);
        BlockState gravel(Lithology.Unit unit);
    }
    /** Blocks between the centres of the lattice's cells, and the largest radius a ventifact reaches. */
    public static final double SPACING=7.5,MAX_RADIUS=2.8;
    public static final int DRAPE=2;
    static final long SALT=0x5E_47_1FL;
    static final java.util.concurrent.atomic.AtomicLong STONES=new java.util.concurrent.atomic.AtomicLong(),PALE=new java.util.concurrent.atomic.AtomicLong(),
            WASHES=new java.util.concurrent.atomic.AtomicLong(),BOULDER_BLOCKS=new java.util.concurrent.atomic.AtomicLong();

    /** One wind-faceted boulder, a pure function of its lattice cell. */
    public record Ventifact(double x,double z,double radius,double aspect,double heading,int height) {
        public int courses(double bx,double bz) {
            double dx=bx-x,dz=bz-z,c=Math.cos(heading),s=Math.sin(heading);
            double along=dx*c+dz*s,cross=-dx*s+dz*c;
            double u=along/(radius*1.5),v=cross/(radius*aspect);
            double d=Math.max(Math.max(Math.abs(u),Math.abs(v)),(Math.abs(u)+Math.abs(v))*.78);
            if(d>=1) return 0;
            int courses=1+(int)Math.floor((height-1)*Math.pow(1-d,.85)+.35);
            // The windward side is planed: the height falls along a straight facet from the crest to the foot, not along the dome.
            if(u<0) courses=Math.min(courses,1+(int)Math.floor((height-1)*(1+u)+.35));
            return Math.max(1,courses);
        }
        /** Whether a column on a boulder's windward facet: the planed, polished side. */
        public boolean windward(double bx,double bz) {
            double dx=bx-x,dz=bz-z;
            return dx*Math.cos(heading)+dz*Math.sin(heading)<0;
        }
    }
    /** The boulder a lattice cell holds, or null: a pure function of the planet and the cell. */
    public static Ventifact candidate(PlanetModel model,int ix,int iz,StonyDesert desert) {
        return candidate(model,ix,iz,desert,false);
    }

    static Ventifact candidate(PlanetModel model,int ix,int iz,StonyDesert desert,boolean rooted) {
        long h=Noise.mix(model.seed^SALT^((long)ix*0x9E3779B97F4A7C15L)^((long)iz*0xC2B2AE3D27D4EB4FL));
        double x=(ix+.5+(Noise.unit(h^1)-.5)*.9)*SPACING,z=(iz+.5+(Noise.unit(h^2)-.5)*.9)*SPACING;
        int bx=(int)Math.floor(x),bz=(int)Math.floor(z);
        double w=desert.weight(model.column(bx,bz),bx,bz);
        if(w<=0) return null;
        // Few: a reg is mostly flat, and what stands on it stands alone.
        double scatter=.5+.5*Noise.value(model.seed^(SALT+1),x/57.0,0,z/57.0);
        if(Noise.unit(h^3)>=.40*Math.min(1,w*1.5)*(.35+.65*scatter)) return null;
        if(desert.wash(x,z)>0) return null;
        // The wash is cut at the centre of the actual root block. A dry fractional
        // site inside that cut can otherwise leave two separate fins on its banks.
        if(rooted&&desert.wash(bx+.5,bz+.5)>0) return null;
        double radius=.9+(MAX_RADIUS-.9)*Math.pow(Noise.unit(h^4),2.0);
        int height=(int)Math.clamp(Math.round(1+radius*.8),1,StonyDesert.MAX_BOULDER);
        double heading=Winds.heading(model,x,z)+(Noise.unit(h^5)-.5)*.5;
        return new Ventifact(x,z,radius,.55+.35*Noise.unit(h^6),heading,height);
    }

    static boolean reachesChunk(PlanetModel model,StonyDesert desert,int minX,int minZ) {
        if(desert.reaches(minX,minZ)||desert.reaches(minX+15,minZ)||desert.reaches(minX,minZ+15)
                ||desert.reaches(minX+15,minZ+15)||desert.reaches(minX+8,minZ+8)) return true;
        // From the middle of a chunk, allow eight blocks to the edge, both warp
        // octaves in weight(), and half a cell for centre-based interpolation.
        int radius=(int)Math.ceil((8+1.35*StonyDesert.WARP)/model.config.cellWidth()+.5);
        if(radius<=2) return false; // All built-in sizes are covered by reaches().
        var grid=model.grid;
        int centre=grid.cellAt(minX+8,minZ+8);
        for(int dz=-radius;dz<=radius;dz++) for(int dx=-radius;dx<=radius;dx++) {
            if(Math.abs(dx)<=2&&Math.abs(dz)<=2) continue;
            if(desert.cellPotential(grid.neighbor(centre,dx,dz))>0) return true;
        }
        return false;
    }

    public static void build(PlanetModel model,StonyDesert desert,int minX,int minZ,int minY,int maxY,
                             java.util.function.IntBinaryOperator ground,Palette palette,Store store) {
        build(model,desert,minX,minZ,minY,maxY,ground,palette,store,false);
    }

    static void build(PlanetModel model,StonyDesert desert,int minX,int minZ,int minY,int maxY,
                      java.util.function.IntBinaryOperator ground,Palette palette,Store store,boolean rooted) {
        if(desert.cells()==0) return;
        if(!reachesChunk(model,desert,minX,minZ)) return;
        int sea=model.config.seaLevel();
        var air=Blocks.AIR.defaultBlockState();
        var sand=Blocks.SAND.defaultBlockState();
        var found=new java.util.ArrayList<Ventifact>();
        int i0=(int)Math.floor((minX-MAX_RADIUS*1.5-1)/SPACING),i1=(int)Math.floor((minX+16+MAX_RADIUS*1.5+1)/SPACING);
        int k0=(int)Math.floor((minZ-MAX_RADIUS*1.5-1)/SPACING),k1=(int)Math.floor((minZ+16+MAX_RADIUS*1.5+1)/SPACING);
        for(int iz=k0;iz<=k1;iz++) for(int ix=i0;ix<=i1;ix++) {
            var b=candidate(model,ix,iz,desert,rooted);
            if(b!=null) found.add(b);
        }
        long seed=model.seed;
        for(int z=0;z<16;z++) for(int x=0;x<16;x++) {
            int bx=minX+x,bz=minZ+z;
            var s=model.column(bx,bz);
            double w=desert.weight(s,bx,bz);
            if(w<=0) continue;
            int top=ground.applyAsInt(bx,bz);
            if(top<=minY+4||top>=maxY-8) continue;
            var cover=desert.cover(bx+.5,bz+.5,w);
            var unit=palette.unit(bx,bz);
            double u=Noise.unit(Noise.mix(seed^0x57A1L^((long)bx*0x9E3779B97F4A7C15L)^((long)bz*0xC2B2AE3D27D4EB4FL)));
            var surface=store.get(bx,top,bz);
            // A top block that is only a one-block shell over air is left to the founder rule: nothing here is laid on a hollow.
            if(!surface.getFluidState().isEmpty()||surface.isAir()||store.get(bx,top-1,bz).isAir()) continue;
            for(int y=top+1;y<=Math.min(maxY-2,top+3);y++) {
                var over=store.get(bx,y,bz);
                if(!over.isAir()&&over.canBeReplaced()&&over.getFluidState().isEmpty()) store.set(bx,y,bz,air);
            }
            switch(cover) {
                case STONE->{
                    store.set(bx,top,bz,u<.72?AtacamaContent.DESERT_PAVEMENT.defaultBlockState():DryColdContent.VARNISHED_ROCK.defaultBlockState());
                    STONES.incrementAndGet();
                }
                case PALE->{
                    store.set(bx,top,bz,u<.75?sand:WorldgenContent.DRIED_MUD.defaultBlockState());
                    PALE.incrementAndGet();
                    // The odd dead stem in the pale ground: a life as thin as the desert's.
                    if(u>.985) store.set(bx,top+1,bz,Blocks.DEAD_BUSH.defaultBlockState());
                }
                case WASH->{
                    // Cut a block and lay the flood's own sand and gravel on the floor.
                    // The floor is the cracked silt of a flood's last pool, with sand drifted in it: pale, and unlike either the stones or the sand.
                    if(top-2>minY+4&&!store.get(bx,top-1,bz).isAir()&&!store.get(bx,top-2,bz).isAir()) {
                        store.set(bx,top,bz,air);
                        store.set(bx,top-1,bz,u<.8?WorldgenContent.DRIED_MUD.defaultBlockState():sand);
                    } else store.set(bx,top,bz,WorldgenContent.DRIED_MUD.defaultBlockState());
                    WASHES.incrementAndGet();
                    continue;
                }
            }
            // THE VENTIFACTS over this column.
            int plane=Integer.MIN_VALUE;boolean windward=false;
            for(var b:found) {
                int c=b.courses(bx+.5,bz+.5);
                if(c==0) continue;
                int base=model.column((int)Math.floor(b.x()),(int)Math.floor(b.z())).top(sea);
                if(top<base-DRAPE) continue;
                if(base+c>plane) {plane=base+c;windward=b.windward(bx+.5,bz+.5);}
            }
            if(plane<=top) continue;
            for(int y=top+1;y<=Math.min(maxY-2,plane);y++) {
                var old=store.get(bx,y,bz);
                if(!old.isAir()&&!(old.canBeReplaced()&&old.getFluidState().isEmpty())) break;
                // The polish: the top of a boulder is sand-blasted glass-hard and dark; the body is the country's own rock.
                store.set(bx,y,bz,y==plane&&(windward||u<.35)?DryColdContent.VARNISHED_ROCK.defaultBlockState():palette.rock(unit,bx,y,bz));
                BOULDER_BLOCKS.incrementAndGet();
            }
        }
    }
}
