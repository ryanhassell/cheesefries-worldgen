package org.realisticworldgen.fabric;

import net.minecraft.core.BlockPos;
import net.minecraft.tags.BiomeTags;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.ChunkAccess;
import net.minecraft.world.level.levelgen.Heightmap;
import org.realisticworldgen.planet.Noise;
import org.realisticworldgen.planet.OceanFloor;
import org.realisticworldgen.planet.PlanetModel;
import org.realisticworldgen.planet.Sediment;

/** NO-9b. A few loose nodules on a sediment-starved continental rise or abyssal plain.
 * Each 128-square has three possible seats. Test only those in the decorating chunk. */
final class ManganeseFields {
    private ManganeseFields() {}
    private static final long SALT=0x4d6e5f7465737431L;
    private static final int MIN_DEPTH=40;

    @FunctionalInterface interface Seat {boolean tryPlace(int x,int z);}

    static void place(ChunkAccess chunk,PlanetModel model) {
        var pos=chunk.getPos();
        visit(model.seed,pos.getMinBlockX(),pos.getMinBlockZ(),(x,z)->{
            if(!chunk.getAllStarts().isEmpty()||!chunk.getAllReferences().isEmpty()) return false;
            int sea=model.config.seaLevel();
            int y=Heights.top(chunk,Heightmap.Types.OCEAN_FLOOR,x,z);
            if(y>sea-MIN_DEPTH||y<chunk.getMinY()||Heights.top(chunk,Heightmap.Types.WORLD_SURFACE,x,z)!=sea
                    ||!chunk.getBiome(x,y+1,z).is(BiomeTags.IS_OCEAN)) return false;
            var province=model.oceanFloor.province(model.grid.cellAt(x+.5,z+.5));
            if(!plain(province)) return false;
            var s=model.column(x,z);
            if(s.sediment()!=Sediment.ABYSSAL||s.water()!=sea||s.channelBuilt(sea)) return false;
            var p=new BlockPos.MutableBlockPos(x,y,z);
            if(!bed(chunk.getBlockState(p),sea-y)) return false;
            // Keep every existing plant, animal, vent, special fluid and other decoration intact.
            for(int h=y+1;h<=sea;h++) if(!ManganeseNoduleBlock.openWater(chunk.getBlockState(p.setY(h)))) return false;
            chunk.setBlockState(p.setY(y+1),WorldgenContent.MANGANESE_NODULE.defaultBlockState()
                    .setValue(ManganeseNoduleBlock.WATERLOGGED,true));
            return true;
        });
    }

    static boolean plain(OceanFloor.Province province) {
        return province==OceanFloor.Province.RISE||province==OceanFloor.Province.ABYSSAL_PLAIN;
    }
    static boolean bed(BlockState state,int depth) {
        return depth>=MIN_DEPTH&&(state.is(Blocks.CLAY)||state.is(Blocks.GRAVEL));
    }

    // Four blocks of inset keep both satellites inside this cell even at negative coordinates.
    // A split patch is reconstructed independently on either side of a chunk boundary.
    static int visit(long seed,int minX,int minZ,Seat seat) {
        int i=minX>>7,j=minZ>>7;
        long key=Noise.mix(seed^SALT^((long)i<<32)^(j&0xffffffffL));
        int x=128*i+4+(int)(Noise.unit(key)*120),z=128*j+4+(int)(Noise.unit(key+1)*120);
        if(x<minX-3||x>minX+18||z<minZ-3||z>minZ+18) return 0;
        int dx=1+(int)(Noise.unit(key+2)*3),dz=1+(int)(Noise.unit(key+3)*3);
        if((key&1)!=0) dx=-dx;
        if((key&2)!=0) dz=-dz;
        return local(minX,minZ,x,z,seat)+local(minX,minZ,x+dx,z+(int)(Noise.unit(key+4)*3)-1,seat)
                +local(minX,minZ,x-dx,z+dz,seat);
    }
    private static int local(int minX,int minZ,int x,int z,Seat seat) {
        return x>=minX&&x<minX+16&&z>=minZ&&z<minZ+16&&seat.tryPlace(x,z)?1:0;
    }
}
