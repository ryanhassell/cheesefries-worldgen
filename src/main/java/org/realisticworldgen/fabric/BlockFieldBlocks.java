package org.realisticworldgen.fabric;

import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import org.realisticworldgen.planet.BlockFields;
import org.realisticworldgen.planet.Lithology;
import org.realisticworldgen.planet.Noise;
import org.realisticworldgen.planet.PlanetModel;

/** SURFACE-1. The blocks of a block field ({@link BlockFields}): a floor of frost-split rubble with angular boulders standing on it,
 *  laid over any block store, so the generator lays a chunk and a test lays it in memory by the same code.
 *
 *  <ul>
 *  <li>THE RUBBLE. On every column the rule claims, the top block of the ground is the country's own broken rock -- its gravel,
 *      its plain rock, a few cobbles -- and whatever stood on it (snow, plants, a skin of soil) is cleared: nothing roots in a
 *      block field. It is the floor between the blocks, and where the boulders thin out toward the field's edge it is all there is.</li>
 *  <li>THE BOULDERS. A jittered lattice of candidates, one to a {@link #SPACING}-block cell, every one a pure function of the
 *      planet and its cell, so a boulder whose body crosses a chunk border is the same boulder from both chunks and no chunk reads
 *      another's blocks. A candidate stands where the rule's weight at its centre and a patch field (blocks lie in loose trains and
 *      leave bare rubble between) say so. Its size is drawn log-uniform-ish, many small and few big, and its height is bound to its
 *      radius so no flank is steeper than a block a block: a player HOPS across a block field, and a one-block step is what a hop
 *      clears. Its plan is an octagon of the L-infinity square and the diamond turned to a bearing of its own, with its own aspect, so
 *      it is angular and no two sit alike; its top is a stepped dome, one course lower for each of the steps out from the middle.</li>
 *  <li>RESTING ON THE GROUND. A boulder's top plane is set from the MODEL's ground at its centre and each column of it is filled from the
 *      ground the chunk has there up to that plane, so a boulder on a slope is buried on its uphill side and carried down to the ground on its
 *      downhill one; a column whose ground is more than {@link #DRAPE} blocks under the plane is left empty rather than draped over a drop.
 *      Nothing is ever laid on air.</li>
 *  </ul>
 *  Only the chunk's own columns are read or written. */
public final class BlockFieldBlocks {
    private BlockFieldBlocks() {}
    public interface Store {
        BlockState get(int x,int y,int z);
        void set(int x,int y,int z,BlockState state);
    }
    /** What the country's broken rock is, at a column: its own bed (so granite country is granite and basalt country basalt). */
    public interface Palette {
        /** The bed at the column's ground. */
        Lithology.Unit unit(int x,int z);
        /** A block of the bed's rock at (x, y, z). */
        BlockState rock(Lithology.Unit unit,int x,int y,int z);
        /** The bed's broken floor: gravel of its rock. */
        BlockState gravel(Lithology.Unit unit);
    }
    /** Blocks between the centres of the lattice's cells. */
    public static final double SPACING=3.9;
    /** The most a boulder's plane may stand over the ground of a column it covers, before the column is left empty. */
    public static final int DRAPE=2;
    /** The largest radius, in blocks, a boulder reaches, so a chunk asks the lattice cells within this reach of its border. */
    public static final double MAX_RADIUS=3.8;
    static final long SALT=0xB0_0D_E4L;

    /** What a chunk laid, for the smoke's log and the report. */
    static final java.util.concurrent.atomic.AtomicLong RUBBLE=new java.util.concurrent.atomic.AtomicLong(),BOULDERS=new java.util.concurrent.atomic.AtomicLong(),
            BLOCKS=new java.util.concurrent.atomic.AtomicLong();

    /** One boulder, a pure function of its lattice cell: where it stands, how big, how tall, which way it faces. */
    public record Boulder(double x,double z,double radius,double aspect,double bearing,int height) {
        /** How far out from the middle a column is, 0 at the middle and 1 on the edge: the angular octagon's own metric. */
        public double d(double bx,double bz) {
            double dx=bx-x,dz=bz-z,c=Math.cos(bearing),s=Math.sin(bearing);
            double u=(dx*c+dz*s)/radius,v=(-dx*s+dz*c)/(radius*aspect);
            return Math.max(Math.max(Math.abs(u),Math.abs(v)),(Math.abs(u)+Math.abs(v))*.78);
        }
        /** Blocks of rock over the plane's own foot at a column, 0 outside. */
        public int courses(double bx,double bz) {
            int top=profile(bx,bz);
            if(top<=3) return top;
            // A thin, rotated flank can drop three courses in one step.
            // Compare only occupied columns. At five courses maximum, all
            // trimmed neighbours still stand at least three courses tall,
            // so this local bound also holds after their own trim.
            top=cap(top,profile(bx-1,bz));
            top=cap(top,profile(bx+1,bz));
            top=cap(top,profile(bx,bz-1));
            return cap(top,profile(bx,bz+1));
        }
        private static int cap(int top,int neighbour) {
            return neighbour==0 ? top : Math.min(top,neighbour+2);
        }
        private int profile(double bx,double bz) {
            double d=d(bx,bz);
            if(d>=1) return 0;
            return 1+(int)Math.floor((height-1)*Math.pow(1-d,.85)+.35);
        }
    }

    /** The boulder a lattice cell holds, or null: a function of the planet and the cell only. {@code weight} is the rule's weight at the
     *  candidate's centre. */
    public static Boulder candidate(PlanetModel model,int ix,int iz) {
        long h=Noise.mix(model.seed^SALT^((long)ix*0x9E3779B97F4A7C15L)^((long)iz*0xC2B2AE3D27D4EB4FL));
        double x=(ix+.5+(Noise.unit(h^1)-.5)*.9)*SPACING,z=(iz+.5+(Noise.unit(h^2)-.5)*.9)*SPACING;
        // A loose train: blocks lie in belts and leave the rubble bare between, so the density is no sheet.
        double train=.5+.5*Noise.value(model.seed^(SALT+1),x/41.0,0,z/41.0);
        double keep=.30+.70*Math.pow(train,.8);
        var fields=BlockFields.of(model);
        int bx=(int)Math.floor(x),bz=(int)Math.floor(z);
        double w=fields.weight(model.column(bx,bz),bx,bz);
        if(w<=0||Noise.unit(h^3)>=Math.min(1,w*1.5)*keep*.95) return null;
        double radius=1.0+(MAX_RADIUS-1.0)*Math.pow(Noise.unit(h^4),2.4);
        int height=(int)Math.clamp(Math.round(1+radius*.95+(Noise.unit(h^5)<.07?1.5:0)),1,BlockFields.MAX_BOULDER);
        return new Boulder(x,z,radius,.62+.38*Noise.unit(h^6),Noise.unit(h^7)*Math.PI,height);
    }

    public static void build(PlanetModel model,BlockFields fields,int minX,int minZ,int minY,int maxY,
                             java.util.function.IntBinaryOperator ground,Palette palette,Store store) {
        if(fields.cells()==0) return;
        if(!(fields.reaches(minX,minZ)||fields.reaches(minX+15,minZ)||fields.reaches(minX,minZ+15)||fields.reaches(minX+15,minZ+15)||fields.reaches(minX+8,minZ+8))) return;
        int sea=model.config.seaLevel();
        var air=Blocks.AIR.defaultBlockState();
        // The boulders reaching this chunk, from the lattice cells round it.
        var found=new java.util.ArrayList<Boulder>();
        int i0=(int)Math.floor((minX-MAX_RADIUS-1)/SPACING),i1=(int)Math.floor((minX+16+MAX_RADIUS+1)/SPACING);
        int k0=(int)Math.floor((minZ-MAX_RADIUS-1)/SPACING),k1=(int)Math.floor((minZ+16+MAX_RADIUS+1)/SPACING);
        for(int iz=k0;iz<=k1;iz++) for(int ix=i0;ix<=i1;ix++) {
            var b=candidate(model,ix,iz);
            if(b!=null) found.add(b);
        }
        long seed=model.seed;
        for(int z=0;z<16;z++) for(int x=0;x<16;x++) {
            int bx=minX+x,bz=minZ+z;
            var s=model.column(bx,bz);
            double w=fields.weight(s,bx,bz);
            if(w<=0) continue;
            int top=ground.applyAsInt(bx,bz);
            if(top<=minY+4||top>=maxY-8) continue;
            var unit=palette.unit(bx,bz);
            // THE RUBBLE: the top of the ground, and the skin over it cleared.
            var surface=store.get(bx,top,bz);
            if(surface.getFluidState().isEmpty()&&!surface.isAir()) {
                double u=Noise.unit(Noise.mix(seed^0x7B1EL^((long)bx*0x9E3779B97F4A7C15L)^((long)bz*0xC2B2AE3D27D4EB4FL)));
                var floor=u<.50?palette.gravel(unit):u<.82?palette.rock(unit,bx,top,bz):Blocks.COBBLESTONE.defaultBlockState();
                store.set(bx,top,bz,floor);
                RUBBLE.incrementAndGet();
                if(top-1>minY+2&&u<.30) store.set(bx,top-1,bz,palette.gravel(unit));
            }
            for(int y=top+1;y<=Math.min(maxY-2,top+3);y++) {
                var over=store.get(bx,y,bz);
                if(!over.isAir()&&over.canBeReplaced()&&over.getFluidState().isEmpty()) store.set(bx,y,bz,air);
            }
            // THE BOULDERS over this column: the tallest of those that cover it.
            int plane=Integer.MIN_VALUE;
            for(var b:found) {
                int c=b.courses(bx+.5,bz+.5);
                if(c==0) continue;
                int base=model.column((int)Math.floor(b.x()),(int)Math.floor(b.z())).top(sea);
                // A column whose own ground is more than DRAPE under the boulder's foot is a drop: it is left empty, not draped over.
                if(top<base-DRAPE) continue;
                plane=Math.max(plane,base+c);
            }
            if(plane<=top) continue;
            for(int y=top+1;y<=Math.min(maxY-2,plane);y++) {
                var old=store.get(bx,y,bz);
                if(!old.isAir()&&!(old.canBeReplaced()&&old.getFluidState().isEmpty())) break;
                store.set(bx,y,bz,palette.rock(unit,bx,y,bz));
                BLOCKS.incrementAndGet();
            }
        }
        BOULDERS.addAndGet(found.size());
    }
}
