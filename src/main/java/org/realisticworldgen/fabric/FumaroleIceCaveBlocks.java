package org.realisticworldgen.fabric;

import java.util.Set;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import org.realisticworldgen.planet.FumaroleIceCaves;

/** VX-10. Lays the fumarole ice caves ({@link FumaroleIceCaves}) into a chunk, after the surface pass has laid the ice cap they hang under.
 *  Only vanilla blocks: air, water, blue ice (vault, walls, pillars, hanging ice), packed ice (cold floors, stalagmites) and gravel (the warm
 *  floor near the entrance). Walls and floors replace SOLID blocks only, so a neighbouring natural void is never sealed or filled in. */
public final class FumaroleIceCaveBlocks {
    private FumaroleIceCaveBlocks() {}
    public interface Store {BlockState get(int x,int y,int z);void set(int x,int y,int z,BlockState state);}
    /** Every block the cave can lay (the test reads it). */
    public static Set<Block> laid() {return Set.of(Blocks.AIR,Blocks.WATER,Blocks.BLUE_ICE,Blocks.PACKED_ICE,Blocks.GRAVEL);}
    public record Laid(int air,int water,int skin) {}
    private static final Laid NOTHING=new Laid(0,0,0);

    public static BlockState stateOf(FumaroleIceCaves.Code code) {
        return switch(code) {
            case AIR -> Blocks.AIR.defaultBlockState();
            case WATER -> Blocks.WATER.defaultBlockState();
            case GLAZE,PILLAR,HANG -> Blocks.BLUE_ICE.defaultBlockState();
            case FLOOR_ICE,SPIKE -> Blocks.PACKED_ICE.defaultBlockState();
            case FLOOR_GRAVEL -> Blocks.GRAVEL.defaultBlockState();
            case KEEP -> null;
        };
    }

    public static Laid carve(FumaroleIceCaves caves,int minX,int minZ,int minY,int maxY,Store store) {
        var near=caves.nearChunk(minX,minZ);if(near.isEmpty()) return NOTHING;
        int air=0,water=0,skin=0;
        for(var b:near) {
            int lo=Math.max(minY,b.minY),hi=Math.min(maxY,b.maxY);
            for(int z=minZ;z<minZ+16;z++)for(int x=minX;x<minX+16;x++) {
                if(x<b.minX||x>b.maxX||z<b.minZ||z>b.maxZ) continue;
                for(int y=lo;y<=hi;y++) {
                    var code=FumaroleIceCaves.code(near,x,y,z);
                    if(code==FumaroleIceCaves.Code.KEEP) continue;
                    var put=stateOf(code);var old=store.get(x,y,z);
                    boolean hollow=code.hollow();
                    // Skins and decor only replace solid rock or ice; hollow cells replace anything but bedrock.
                    if(!hollow&&(old.isAir()||!old.getFluidState().isEmpty())) {
                        if(code==FumaroleIceCaves.Code.PILLAR||code==FumaroleIceCaves.Code.SPIKE||code==FumaroleIceCaves.Code.HANG) {} else continue;
                    }
                    if(old.is(Blocks.BEDROCK)||old.equals(put)) continue;
                    store.set(x,y,z,put);
                    if(code==FumaroleIceCaves.Code.AIR) air++;else if(code==FumaroleIceCaves.Code.WATER) water++;else skin++;
                }
            }
        }
        return new Laid(air,water,skin);
    }
}
