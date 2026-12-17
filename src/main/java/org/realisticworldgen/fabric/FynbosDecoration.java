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
 *  the restios and ericas at the AGE their fire patch is, the proteas two or three blocks tall, the rootstocks of a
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
        FynbosStands.of(model).chunk(minX,minZ,new FynbosStands.Sink() {
            /** The stand sends a protea as BASE, then STEM where the plant is old, then HEAD, one plant at a time and
             *  bottom up. Each is written from the ground the chunk actually has -- the base on the first air over the
             *  heightmap, which may be a block off the model's own ground -- and a stem or a head only onto the protea
             *  block this pass has just laid under it, so no part of a plant is ever hung in the air. */
            private boolean open;private int px,pz,next;
            @Override public void at(int x,int y,int z,Part part) {
                if(x<minX||z<minZ||x>=minX+16||z>=minZ+16) return;
                if(part==Part.PROTEA_BASE) {
                    open=false;
                    int top=Heights.free(level,Heightmap.Types.OCEAN_FLOOR_WG,x,z);
                    if(Math.abs(top-y)>2||top+3>=level.getMaxY()-1) return;
                    if(!level.getBlockState(pos.set(x,top,z)).isAir()) return;
                    if(!FynbosPlantBlock.roots(level.getBlockState(pos.set(x,top-1,z)))) return;
                    level.setBlock(pos.set(x,top,z),protea(ProteaBlock.Part.BASE),2);
                    open=true;px=x;pz=z;next=top+1;count[2]++;
                    return;
                }
                if(!open||x!=px||z!=pz) return;
                if(!level.getBlockState(pos.set(x,next,z)).isAir()) {open=false;return;}
                level.setBlock(pos.set(x,next,z),protea(part==Part.PROTEA_STEM?ProteaBlock.Part.STEM:ProteaBlock.Part.HEAD),2);
                next++;
            }
            @Override public void ground(int x,int z,Part part,int age,int kind) {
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
                level.setBlock(pos.set(x,top+1,z),state,2);
                switch(part) {
                    case RESTIO->count[0]++;case ERICA->count[1]++;case ROOTSTOCK->count[3]++;default->count[4]++;
                }
            }
        });
        return new Laid(count[0],count[1],count[2],count[3],count[4]);
    }
    private static net.minecraft.world.level.block.state.BlockState protea(ProteaBlock.Part part) {
        return FynbosContent.PROTEA.defaultBlockState().setValue(ProteaBlock.PART,part);
    }
}
