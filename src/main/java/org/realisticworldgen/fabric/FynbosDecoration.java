package org.realisticworldgen.fabric;

import net.minecraft.core.BlockPos;
import net.minecraft.world.level.WorldGenLevel;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.ChunkAccess;
import net.minecraft.world.level.levelgen.Heightmap;
import org.realisticworldgen.planet.FynbosStands;
import org.realisticworldgen.planet.FynbosStands.Part;
import org.realisticworldgen.planet.PlanetModel;

/** R392. Lays a fynbos stand -- {@link FynbosStands} decides every block of it, this turns the decision into blocks:
 *  the restios and ericas at the AGE their fire patch is, the protea seedlings and taller plants, the rootstocks of a
 *  young burn, and vanilla's litter, dead bush and grass where the stand calls for them.
 *
 *  The age is written into each plant's block state, which is the whole of how the three stages exist in the world:
 *  from this moment nothing remembers which patch was which, and the plants age and thicken on their own
 *  ({@link FynbosPlantBlock}, {@link ProteaBlock}). Runtime wildfire ignition and spread are retired.
 *
 *  Only blocks inside the chunk are written, and everything written is decided by the rule at its own column, so any
 *  chunk order lays the same hillside. Nothing is written over anything but air, and a plant is laid only where it
 *  can stand, so nothing floats (R168). */
final class FynbosDecoration {
    private FynbosDecoration() {}

    record Laid(int restios,int ericas,int proteas,int rootstocks,int other) {}

    static Laid place(WorldGenLevel level,ChunkAccess chunk,PlanetModel model) {
        int minX=chunk.getPos().getMinBlockX(),minZ=chunk.getPos().getMinBlockZ();
        var pos=new BlockPos.MutableBlockPos();
        int[] count=new int[5];
        var sink=new FynbosStands.Sink() {
            // A BASE alone is a seedling. Wait until the next plant, ground cover or end of
            // the stand to distinguish it from the start of a two- or three-block protea.
            private int px,pz,base,height;
            private BlockPos shelter;
            @Override public void at(int x,int y,int z,Part part) {
                if(part==Part.PROTEA_BASE) {
                    finish();
                    if(x<minX||z<minZ||x>=minX+16||z>=minZ+16) return;
                    px=x;pz=z;base=y;height=1;
                } else if(height!=0&&x==px&&z==pz) {
                    if(part==Part.PROTEA_STEM) height=2;
                    if(part==Part.PROTEA_HEAD) {height++;finish();}
                }
            }
            void finish() {
                if(height==0) return;
                int size=height;
                height=0;
                int top=Heights.free(level,Heightmap.Types.OCEAN_FLOOR_WG,px,pz);
                if(top<=level.getMinY()||Math.abs(top-base)>2||top+3>=level.getMaxY()-1) return;
                if(!FynbosPlantBlock.roots(level.getBlockState(pos.set(px,top-1,pz)))) return;
                for(int i=0;i<size;i++)
                    if(!level.getBlockState(pos.set(px,top+i,pz)).isAir()||!level.ensureCanWrite(pos)) return;
                for(int i=0;i<size;i++) {
                    var part=i==0?ProteaBlock.Part.BASE:i==size-1?ProteaBlock.Part.HEAD:ProteaBlock.Part.STEM;
                    if(!level.setBlock(pos.set(px,top+i,pz),protea(part),2)) return;
                }
                count[2]++;
            }
            @Override public void ground(int x,int z,Part part,int age,int kind) {
                finish();
                int top=Heights.top(level,Heightmap.Types.OCEAN_FLOOR_WG,x,z);
                if(top<=level.getMinY()) return;
                var at=pos.set(x,top+1,z);
                if(!level.getBlockState(at).isAir()) return;
                BlockState state=switch(part) {
                    case RESTIO->FynbosContent.RESTIO.defaultBlockState().setValue(FynbosPlantBlock.AGE,age);
                    case ERICA->FynbosContent.ERICA.defaultBlockState().setValue(FynbosPlantBlock.AGE,age).setValue(EricaBlock.KIND,kind);
                    case ROOTSTOCK->FynbosContent.ROOTSTOCK.defaultBlockState().setValue(EricaBlock.KIND,kind);
                    case DEAD_BUSH->Blocks.DEAD_BUSH.defaultBlockState();
                    case LEAF_LITTER->Blocks.LEAF_LITTER.defaultBlockState();
                    default->Blocks.SHORT_GRASS.defaultBlockState();
                };
                if(!state.canSurvive(level,pos.set(x,top+1,z))) return;
                if(!level.setBlock(pos.set(x,top+1,z),state,2)) return;
                if(shelter==null&&part==Part.ERICA&&age>0&&x>minX&&x<minX+15&&z>minZ&&z<minZ+15)
                    shelter=new BlockPos(x,top+1,z);
                switch(part) {
                    case RESTIO->count[0]++;case ERICA->count[1]++;case ROOTSTOCK->count[3]++;default->count[4]++;
                }
            }
        };
        FynbosStands.of(model).chunk(minX,minZ,sink);
        sink.finish();
        // Choose only after the last plant is in place. A scrape must never displace ground cover.
        if(sink.shelter!=null) CanaryScrape.place(level,sink.shelter,model.seed);
        return new Laid(count[0],count[1],count[2],count[3],count[4]);
    }
    private static net.minecraft.world.level.block.state.BlockState protea(ProteaBlock.Part part) {
        return FynbosContent.PROTEA.defaultBlockState().setValue(ProteaBlock.PART,part);
    }
}
