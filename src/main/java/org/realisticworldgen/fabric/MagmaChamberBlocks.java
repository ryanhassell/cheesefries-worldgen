package org.realisticworldgen.fabric;

import java.util.Set;
import net.minecraft.core.Direction;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.RotatedPillarBlock;
import net.minecraft.world.level.block.SpeleothemBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.SpeleothemThickness;
import org.realisticworldgen.planet.MagmaChambers;
import org.realisticworldgen.planet.MagmaChambers.Code;

/** VC-4 (design VC.3.3). Lays the magma chambers ({@link MagmaChambers}) into a chunk: code to block, the SEAL written whatever the noise caves or aquifers left
 *  there, and the pool shrunk wherever another cave family's void would stand beside the lava.
 *
 *  <p>Only the vanilla blocks of the design's BINDING BLOCK MAP: {@code lava}, {@code magma_block}, {@code basalt} (axis y), {@code smooth_basalt},
 *  {@code blackstone}, {@code obsidian}, {@code tuff}, {@code calcite}, {@code sulfur}, {@code potent_sulfur} and {@code sulfur_spike}. No block that falls.
 *
 *  <p>What is written, by kind of code. The hollow (air, the pool, the lava throat) replaces anything but bedrock, because the chamber is the space the
 *  planet made there. The seal (two blocks round the lava), its chilled rim, the shell, the plug and the conduit lining replace anything but bedrock too
 *  (air, water and rock alike: a lava lake is never left a neighbour that is not solid), except a cell another family's void already holds. The halo
 *  (tuff, calcite veins) and the spikes are decoration and replace solid rock or the chamber's own air only.
 *
 *  <p>The seal rule. Every lava cell must have, on its five sides but the top, a lava cell or a solid block of the chamber's own; on the top, those or the
 *  chamber's air. A lava cell that has any other family's void (a lava tube, a cave river, a noise cave claimed by a system) beside it, or that is
 *  itself inside one, is written as {@code basalt} instead (or left to the other family when the cell is its void): the pool shrinks, the lake never opens
 *  into another cave. The decision reads only codes and {@link Foreign#claims}, which are both pure functions of the model, so two chunks agree on a
 *  shared border in any order. */
public final class MagmaChamberBlocks {
    private MagmaChamberBlocks() {}
    public interface Store {BlockState get(int x,int y,int z);void set(int x,int y,int z,BlockState state);}
    /** Whether another cave family (never this one) holds the block as its own void. A pure function of the model. */
    @FunctionalInterface public interface Foreign {boolean claims(int x,int y,int z);}
    public static final Foreign NONE=(x,y,z)->false;

    /** Every block the family can lay (the test reads it). */
    public static Set<Block> laid() {
        return Set.of(Blocks.AIR,Blocks.LAVA,Blocks.MAGMA_BLOCK,Blocks.BASALT,Blocks.SMOOTH_BASALT,Blocks.BLACKSTONE,Blocks.OBSIDIAN,Blocks.TUFF,Blocks.CALCITE,
                Blocks.SULFUR,Blocks.POTENT_SULFUR,Blocks.SULFUR_SPIKE);
    }
    /** What a carve wrote: cells of air, of lava, of everything else, and the lava cells turned to basalt because another cave was beside them. */
    public record Laid(int air,int lava,int skin,int shrunk) {}
    private static final Laid NOTHING=new Laid(0,0,0,0);

    private static BlockState basalt() {return Blocks.BASALT.defaultBlockState().setValue(RotatedPillarBlock.AXIS,Direction.Axis.Y);}
    private static BlockState spike(SpeleothemThickness t,Direction tip) {
        return Blocks.SULFUR_SPIKE.defaultBlockState().setValue(SpeleothemBlock.TIP_DIRECTION,tip).setValue(SpeleothemBlock.THICKNESS,t);
    }

    /** The block of a code, or null for KEEP. */
    public static BlockState stateOf(Code code) {
        return switch(code) {
            case KEEP -> null;
            case AIR -> Blocks.AIR.defaultBlockState();
            case POOL,CONDUIT_LAVA -> Blocks.LAVA.defaultBlockState();
            case RAFT,SEAL_INNER,SHORE_MAGMA,HOT_WALL_MAGMA,PLUG_MAGMA,CONDUIT_MAGMA -> Blocks.MAGMA_BLOCK.defaultBlockState();
            case SEAL_OUTER,MID_WALL_BASALT,ROOF_BASALT,CONDUIT_BASALT,DIKE_WALL -> basalt();
            case RIM,SHORE_OBSIDIAN,FROZEN_TOP,PLUG_CORE -> Blocks.OBSIDIAN.defaultBlockState();
            case SHORE_FLOOR,MID_WALL_SMOOTH,DIKE_FLOOR -> Blocks.SMOOTH_BASALT.defaultBlockState();
            case HOT_WALL_STONE,ROOF_STONE,FROZEN_BODY,PLUG_ROCK,CONDUIT_BLACKSTONE -> Blocks.BLACKSTONE.defaultBlockState();
            case ROOF_SULFUR -> Blocks.SULFUR.defaultBlockState();
            case THROAT_SULFUR -> Blocks.POTENT_SULFUR.defaultBlockState();
            case HALO_TUFF -> Blocks.TUFF.defaultBlockState();
            case HALO_CALCITE,SINTER -> Blocks.CALCITE.defaultBlockState();
            case SPIKE_DOWN_BASE -> spike(SpeleothemThickness.BASE,Direction.DOWN);
            case SPIKE_DOWN_MIDDLE -> spike(SpeleothemThickness.MIDDLE,Direction.DOWN);
            case SPIKE_DOWN_FRUSTUM -> spike(SpeleothemThickness.FRUSTUM,Direction.DOWN);
            case SPIKE_DOWN_TIP -> spike(SpeleothemThickness.TIP,Direction.DOWN);
            case SPIKE_UP_BASE -> spike(SpeleothemThickness.BASE,Direction.UP);
            case SPIKE_UP_MIDDLE -> spike(SpeleothemThickness.MIDDLE,Direction.UP);
            case SPIKE_UP_FRUSTUM -> spike(SpeleothemThickness.FRUSTUM,Direction.UP);
            case SPIKE_UP_TIP -> spike(SpeleothemThickness.TIP,Direction.UP);
        };
    }

    private static boolean sealCode(Code c) {return c==Code.SEAL_INNER||c==Code.SEAL_OUTER||c==Code.RIM;}
    /** Decoration: laid over solid rock (or the chamber's own air for a spike) only. */
    private static boolean decoration(Code c) {return c==Code.HALO_TUFF||c==Code.HALO_CALCITE||c.spike();}

    /** The codes of the chunk over every body that reaches it, with the neighbours the seal rule asks about. */
    private static final class View {
        final MagmaChambers chambers;final int minX,minZ;final Foreign foreign;
        final MagmaChambers.Codes[] own;
        View(MagmaChambers chambers,java.util.List<MagmaChambers.Body> near,int minX,int minZ,Foreign foreign) {
            this.chambers=chambers;this.minX=minX;this.minZ=minZ;this.foreign=foreign;
            own=new MagmaChambers.Codes[near.size()];
            for(int i=0;i<own.length;i++) own[i]=near.get(i).codes(minX,minZ);
        }
        boolean inside(int x,int z) {return x>=minX&&x<minX+16&&z>=minZ&&z<minZ+16;}
        /** Hollow wins, then the first coded block (the planet's own rule). */
        Code code(int x,int y,int z) {
            if(!inside(x,z)) return chambers.code(x,y,z);
            Code skin=Code.KEEP;
            for(var c:own) {
                Code k=c.at(x,y,z);
                if(k.hollow()) return k;
                if(k!=Code.KEEP&&skin==Code.KEEP) skin=k;
            }
            return skin;
        }
        /** A lava cell is safe when no other family's void is in it or beside it and every side is lava or solid chamber (the top may be the chamber's air). */
        boolean lavaOk(int x,int y,int z) {
            if(foreign.claims(x,y,z)) return false;
            for(var d:Direction.values()) {
                int nx=x+d.getStepX(),ny=y+d.getStepY(),nz=z+d.getStepZ();
                if(foreign.claims(nx,ny,nz)) return false;
                Code n=code(nx,ny,nz);
                if(n.lava()||n==Code.KEEP) continue;
                if(n==Code.AIR&&d==Direction.UP) continue;
                if(n.hollow()) return false;
            }
            return true;
        }
        BlockState state(Code code,int x,int y,int z) {
            if(code.lava()&&!lavaOk(x,y,z)) return basalt();
            return stateOf(code);
        }
    }

    /** The chunk whose north-west block is (minX, minZ), laid from the codes. Writes only inside the chunk. */
    public static Laid carve(MagmaChambers chambers,int minX,int minZ,int minY,int maxY,Foreign foreign,Store store) {
        var near=chambers.nearChunk(minX,minZ);if(near.isEmpty()) return NOTHING;
        var view=new View(chambers,near,minX,minZ,foreign);
        int lo=Integer.MAX_VALUE,hi=Integer.MIN_VALUE;
        for(var c:view.own) if(!c.empty()) {lo=Math.min(lo,c.minY);hi=Math.max(hi,c.maxY);}
        if(lo>hi) return NOTHING;
        lo=Math.max(lo,minY);hi=Math.min(hi,maxY);
        int air=0,lava=0,skin=0,shrunk=0;
        for(int y=lo;y<=hi;y++) for(int z=minZ;z<minZ+16;z++) for(int x=minX;x<minX+16;x++) {
            Code code=view.code(x,y,z);
            if(code==Code.KEEP) continue;
            var old=store.get(x,y,z);
            if(old.is(Blocks.BEDROCK)) continue;
            // Another family's void is its own: the chamber's shell and seal never fill it, and a hollow of the chamber does not reach into it.
            if(foreign.claims(x,y,z)) continue;
            if(decoration(code)) {
                boolean solid=!old.isAir()&&old.getFluidState().isEmpty();
                boolean own=code.spike()&&old.isAir();
                if(!solid&&!own) continue;
            }
            var put=view.state(code,x,y,z);
            if(code.lava()&&put.is(Blocks.BASALT)) shrunk++;
            if(old.equals(put)) continue;
            store.set(x,y,z,put);
            if(code==Code.AIR) air++;else if(put.is(Blocks.LAVA)) lava++;else skin++;
        }
        return new Laid(air,lava,skin,shrunk);
    }

    /** After the features (a spring, a lichen, a drip, an aquifer's late water): the chamber's air is air again, the pool is lava again and the seal is solid
     *  again, wherever a feature changed them. Cells of other families are left alone. Writes only inside the chunk whose north-west block is (minX, minZ). */
    public static int settle(MagmaChambers chambers,int minX,int minZ,int minY,int maxY,Foreign foreign,Store store) {return settle(chambers,minX,minZ,minY,maxY,foreign,NONE,store);}
    /** As above, leaving alone every cell {@code dressed} holds: the Volcanic Depths ({@link VolcanicDepthsBlocks}) dress the chamber's hall after the carve (shelves, pillars and
     *  talus stand where the chamber's air was), so the settle must not turn them back into air or the pillars into lava. */
    public static int settle(MagmaChambers chambers,int minX,int minZ,int minY,int maxY,Foreign foreign,Foreign dressed,Store store) {
        var near=chambers.nearChunk(minX,minZ);if(near.isEmpty()) return 0;
        var view=new View(chambers,near,minX,minZ,foreign);
        int lo=Integer.MAX_VALUE,hi=Integer.MIN_VALUE;
        for(var c:view.own) if(!c.empty()) {lo=Math.min(lo,c.minY);hi=Math.max(hi,c.maxY);}
        if(lo>hi) return 0;
        lo=Math.max(lo,minY);hi=Math.min(hi,maxY);
        int fixed=0;
        for(int y=lo;y<=hi;y++) for(int z=minZ;z<minZ+16;z++) for(int x=minX;x<minX+16;x++) {
            Code code=view.code(x,y,z);
            if(code==Code.KEEP) continue;
            var old=store.get(x,y,z);
            if(old.is(Blocks.BEDROCK)||foreign.claims(x,y,z)||dressed.claims(x,y,z)) continue;
            BlockState put=null;
            if(code==Code.AIR) {if(!old.isAir()) put=Blocks.AIR.defaultBlockState();}
            else if(code.lava()) {var want=view.state(code,x,y,z);if(!old.equals(want)) put=want;}
            else if(sealCode(code)||code==Code.RAFT) {if(old.isAir()||!old.getFluidState().isEmpty()) put=stateOf(code);}
            if(put!=null) {store.set(x,y,z,put);fixed++;}
        }
        return fixed;
    }
}
