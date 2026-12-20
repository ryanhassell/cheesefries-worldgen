package org.realisticworldgen.fabric;

import java.util.HashSet;
import java.util.Set;
import net.minecraft.world.level.StructureManager;
import net.minecraft.world.level.WorldGenLevel;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.DoublePlantBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.ChunkAccess;
import net.minecraft.world.level.levelgen.structure.StructureStart;
import org.realisticworldgen.planet.Noise;
import org.realisticworldgen.planet.PlanetModel;
import org.realisticworldgen.planet.VolcanicGas;

/** VO-19 (design 2.8 and 2.16). The gas ground of a volcano and the reward inside it: what a player sees, from the rim, of a crater whose
 *  floor holds carbon dioxide, and the only place the best vanilla sulfur is laid.
 *
 *  <ul>
 *   <li><b>Dead ground</b>: where the pool's concentration on the floor is {@link #DEAD} or more (the harm threshold), every plant is gone
 *       ({@link LimnicGasBlocks#cover}, the same cover the limnic lakes kill) and soil is coarse dirt or gravel. Nothing grows on a pool floor.
 *       The gas is invisible, so this is the warning (R269's rule) and the bone piles are the animal clue.</li>
 *   <li><b>Plain sulfur</b> ({@code minecraft:sulfur}) in yellow patches over the dead floor wherever the gas is.</li>
 *   <li><b>The reward</b>: {@code minecraft:potent_sulfur} and pointed {@code minecraft:sulfur_spike} clusters ONLY where the concentration
 *       is {@link #RICH} (.3) or more, which is the air a player holds one bar of breath in: the best sulfur costs the air bar.
 *       Realgar is cut; no new block.</li>
 *   <li><b>Bone piles</b>: vanilla {@code bone_block}, a few blocks heaped about a centre, on the dead floor (never a skeleton).</li>
 *  </ul>
 *  Everything is a hash of the world seed and the position, so any order of chunks lays the same blocks, and it writes only the 256
 *  columns of the chunk. The gas answer is read from the model's own {@link VolcanicGas} field at the first air block over the floor
 *  (the cell a player's feet stand in). A chunk the field does not touch costs one bin lookup.
 *
 *  Called from {@code applyBiomeDecoration} after every vanilla feature, so it kills the flowers and grass the features have just laid.
 *  A later pass that dresses a volcano (VO-17b) must not plant on a column where {@link #deadAt} is true. */
public final class VolcanicGasGround {
    private VolcanicGasGround() {}

    /** The concentration from which the floor is dead (the gas harms from here, as {@link VolcanicGas#HARM}). */
    public static final double DEAD=VolcanicGas.HARM;
    /** The concentration from which potent sulfur and sulfur spikes are laid ({@link VolcanicGas#DANGER}): where a bar of air lasts 12 s. */
    public static final double RICH=VolcanicGas.DANGER;
    /** Bone piles: the share of dead columns that centre one, and the share of a centre's four neighbours that carry a bone. */
    public static final double BONE_CENTRE=1/230.,BONE_NEIGHBOUR=.5,BONE_SECOND=.45;
    /** Gravel replaces soil in patches ({@link #GRAVEL_SIZE} blocks across, never per-block noise): a patch is gravel where its blob level is under
     *  {@code GRAVEL_PER_C * (c - GRAVEL_C0)}, so the gravel share grows with the concentration (little at the gas's edge, most of the floor at c = 1). */
    public static final double GRAVEL_PER_C=.8,GRAVEL_C0=.45,GRAVEL_SIZE=7;
    /** A spike cluster: the blob level that is a cluster, and the share of a cluster's columns that carry a spike. */
    public static final double CLUSTER_LEVEL=.33,CLUSTER_FILL=.55;
    /** Sulfur patches: the blob level above which plain sulfur lies, outside and inside the rich air; and the level for potent sulfur. */
    public static final double PATCH_POOR=.4,PATCH_RICH=.22,POTENT_LEVEL=.4;

    private static final long SALT_PATCH=0x5B1F0001L,SALT_POTENT=0x5B1F0002L,SALT_CLUSTER=0x5B1F0003L,SALT_SPIKE=0x5B1F0004L,
            SALT_GRAVEL=0x5B1F0005L,SALT_BONE=0x5B1F0006L,SALT_BONE_N=0x5B1F0007L,SALT_BONE_2=0x5B1F0008L;

    /** The gas as the pass reads it: the carbon dioxide at a point (a block position and a height in blocks). */
    public interface Field {
        double co2(int x,double y,int z);
    }
    /** What one chunk's pass did. */
    public record Result(int dead,int sulfur,int potent,int spikes,int bones,int plantsKilled) {
        public Result plus(Result o) {
            return new Result(dead+o.dead,sulfur+o.sulfur,potent+o.potent,spikes+o.spikes,bones+o.bones,plantsKilled+o.plantsKilled);
        }
        static final Result NONE=new Result(0,0,0,0,0,0);
    }
    /** The ground of the dead floor. */
    public enum Skin {KEEP,COARSE,GRAVEL,SULFUR,POTENT_SULFUR}

    // ---------------------------------------------------------------- the rules (pure)

    /** The concentration a column's floor is judged by: the first air block over the top block, where feet stand. */
    public static double floorGas(Field f,int x,int floorY,int z) {return f.co2(x,floorY+1.5,z);}
    /** Whether the column's floor is dead: no plant may stand on it. */
    public static boolean deadAt(Field f,int x,int floorY,int z) {return floorGas(f,x,floorY,z)>=DEAD;}

    /** The block a floor may be turned into sulfur from: soil, bare loose ground and the plain rock of a crater floor. Never obsidian, magma, lava, ice,
     *  water, logs or leaves, and never a block already sulfur. */
    public static boolean host(BlockState s) {
        if(LimnicGasBlocks.soil(s)) return true;
        var b=s.getBlock();
        return b==Blocks.GRAVEL||b==Blocks.SAND||b==Blocks.STONE||b==Blocks.ANDESITE||b==Blocks.TUFF||b==Blocks.BASALT||b==Blocks.SMOOTH_BASALT
                ||b==Blocks.BLACKSTONE||b==Blocks.DEEPSLATE||b==VolcanoContent.CINDER||b==VolcanoContent.ASH_LAYER
                ||b==VolcanoContent.PAHOEHOE_BASALT||b==VolcanoContent.OXIDE_ROCK||b==Blocks.COBBLESTONE;
    }
    /** A plant the gas kills: {@link LimnicGasBlocks#cover} (which includes every double plant). */
    static boolean isCover(BlockState s) {return LimnicGasBlocks.cover(s)||s.getBlock() instanceof DoublePlantBlock;}
    static boolean sulfurFamily(BlockState s) {return s.is(Blocks.SULFUR)||s.is(Blocks.POTENT_SULFUR);}

    /** About -1 to 1 patches of the given size in blocks: two octaves of value noise, the second turned, so contours are not squares. */
    static double blob(long seed,int x,int z,double size) {
        double wx=x+size*.35*Noise.value(seed^0x9A1L,x/size,0,z/size),wz=z+size*.35*Noise.value(seed^0x9A2L,x/size,0,z/size);
        double u=(wx+wz)*.7071,v=(wx-wz)*.7071;
        return .75*Noise.value(seed,wx/size,0,wz/size)+.45*Noise.value(seed^0x9A3L,u/(size*.45),0,v/(size*.45));
    }
    static double roll(long seed,long salt,int x,int z) {
        return Noise.unit(seed^salt^(x*0x9e3779b97f4a7c15L)^(z*0x632be59bd9b4e019L));
    }

    /** The ground of a dead column with concentration {@code c}: sulfur in patches, potent sulfur only where {@code c >= RICH}, else the
     *  soil's own dead form. {@code soil} says the floor block is soil (so it may turn coarse or gravel). */
    public static Skin skin(long seed,double c,int x,int z,boolean soil) {
        if(c<DEAD) return Skin.KEEP;
        double patch=blob(seed^SALT_PATCH,x,z,7);
        boolean rich=c>=RICH;
        if(patch>(rich?PATCH_RICH:PATCH_POOR)) {
            if(rich&&blob(seed^SALT_POTENT,x,z,4)>POTENT_LEVEL) return Skin.POTENT_SULFUR;
            return Skin.SULFUR;
        }
        if(!soil) return Skin.KEEP;
        return blob(seed^SALT_GRAVEL,x,z,GRAVEL_SIZE)<GRAVEL_PER_C*(c-GRAVEL_C0)?Skin.GRAVEL:Skin.COARSE;
    }
    /** Whether a sulfur column of concentration {@code c} carries a pointed spike: only where {@code c >= RICH}, in clusters. */
    public static boolean spikeAt(long seed,double c,int x,int z) {
        if(c<RICH) return false;
        return blob(seed^SALT_CLUSTER,x,z,5)>CLUSTER_LEVEL&&roll(seed,SALT_SPIKE,x,z)<CLUSTER_FILL;
    }
    /** Whether a bone block lies in this column (the pile's own rule: a centre, or a neighbour of a centre that rolled in). */
    public static boolean boneAt(long seed,int x,int z) {
        if(centre(seed,x,z)) return true;
        if(roll(seed,SALT_BONE_N,x,z)>=BONE_NEIGHBOUR) return false;
        return centre(seed,x+1,z)||centre(seed,x-1,z)||centre(seed,x,z+1)||centre(seed,x,z-1);
    }
    static boolean centre(long seed,int x,int z) {return roll(seed,SALT_BONE,x,z)<BONE_CENTRE;}
    /** Whether a second bone block sits on a pile's centre. */
    public static boolean boneSecond(long seed,int x,int z) {return centre(seed,x,z)&&roll(seed,SALT_BONE_2,x,z)<BONE_SECOND;}

    /** Every block this pass can lay (a test reads it, and fails if a block outside it is ever placed). */
    public static Set<Block> allowed() {
        var out=new HashSet<Block>();
        out.add(Blocks.AIR);out.add(Blocks.SULFUR);out.add(Blocks.POTENT_SULFUR);out.add(Blocks.SULFUR_SPIKE);out.add(Blocks.BONE_BLOCK);
        out.add(Blocks.COARSE_DIRT);out.add(Blocks.GRAVEL);
        return out;
    }

    // ---------------------------------------------------------------- the pass

    /** The game's hook, from {@code applyBiomeDecoration}. */
    static void place(WorldGenLevel level,ChunkAccess chunk,PlanetModel model,StructureManager structures) {
        if(model.volcanoes==null) return;
        var gas=model.volcanicGas();
        int cx=chunk.getPos().x(),cz=chunk.getPos().z();
        if(!gas.touches(cx,cz)) return;
        var gc=gas.chunk(cx,cz);
        if(gc.top()==null) return;
        var boxes=structures.startsForStructure(chunk.getPos().x(),chunk.getPos().z(),structure->true).stream()
                .filter(start -> !start.getPieces().isEmpty()).map(StructureStart::getBoundingBox).toList();
        var ground=DecoDecoration.groundOf(level,chunk,boxes);
        run(ground,(x,y,z)->VolcanicGas.co2(gc,x,y,z),model.seed,chunk.getPos().getMinBlockX(),chunk.getPos().getMinBlockZ());
    }

    /** The pass for the chunk whose north-west block is (minX, minZ). */
    static Result run(DecoGround g,Field f,long seed,int minX,int minZ) {
        var air=Blocks.AIR.defaultBlockState();
        Result total=Result.NONE;
        for(int dz=0;dz<16;dz++) for(int dx=0;dx<16;dx++) {
            int x=minX+dx,z=minZ+dz;
            int y=g.floor(x,z);
            if(y<=g.minY()+3||y+3>=g.maxY()) continue;
            // The heightmap may answer with a plant standing on the ground (a hand-made ground does); the floor is the soil under it.
            int steps=0;
            while(steps<3&&isCover(g.get(x,y,z))) {y--;steps++;}
            double c=floorGas(f,x,y,z);
            if(c<DEAD) continue;
            var floor=g.get(x,y,z);
            // Gas lies ON water, not in it; a floor under water is the water's.
            if(!g.fluid(x,y,z).isEmpty()||!g.fluid(x,y+1,z).isEmpty()) continue;
            int killed=0;
            // No plant stands on a pool floor: the cover over the top block goes, a tall plant's head with it.
            for(int up=1;up<=3;up++) {
                if(isCover(g.get(x,y+up,z))&&!g.boxed(x,y+up,z)) {g.set(x,y+up,z,air);killed++;}
            }
            boolean soil=LimnicGasBlocks.soil(floor);
            int dead=0,sulfur=0,potent=0,spikes=0,bones=0;
            boolean laidSulfur=sulfurFamily(floor);
            if((host(floor))&&!g.boxed(x,y,z)) {
                switch(skin(seed,c,x,z,soil)) {
                    case COARSE->{g.set(x,y,z,Blocks.COARSE_DIRT.defaultBlockState());dead++;}
                    case GRAVEL->{g.set(x,y,z,Blocks.GRAVEL.defaultBlockState());dead++;}
                    case SULFUR->{g.set(x,y,z,Blocks.SULFUR.defaultBlockState());sulfur++;laidSulfur=true;}
                    case POTENT_SULFUR->{g.set(x,y,z,Blocks.POTENT_SULFUR.defaultBlockState());potent++;laidSulfur=true;}
                    case KEEP->{}
                }
            }
            boolean freeAbove=g.get(x,y+1,z).isAir()&&!g.boxed(x,y+1,z);
            boolean spiked=false;
            if(laidSulfur&&freeAbove&&spikeAt(seed,c,x,z)) {
                g.set(x,y+1,z,VolcanoColumn.spike());spikes++;spiked=true;
            }
            if(!spiked&&freeAbove&&boneAt(seed,x,z)&&(host(floor)||laidSulfur)&&!floor.isAir()) {
                g.set(x,y+1,z,Blocks.BONE_BLOCK.defaultBlockState());bones++;
                if(boneSecond(seed,x,z)&&g.get(x,y+2,z).isAir()&&!g.boxed(x,y+2,z)) {g.set(x,y+2,z,Blocks.BONE_BLOCK.defaultBlockState());bones++;}
            }
            total=total.plus(new Result(dead,sulfur,potent,spikes,bones,killed));
        }
        return total;
    }
}
