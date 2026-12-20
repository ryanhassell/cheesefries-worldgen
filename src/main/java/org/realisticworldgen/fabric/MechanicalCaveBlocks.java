package org.realisticworldgen.fabric;

import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import org.realisticworldgen.planet.MechanicalCaves;

/** Thin block pass for E3/E4. Geometry and siting belong to {@link MechanicalCaves}; this replaces its final spans with air and
 * restores host rock wherever a fluid/noise void touches their wall. It reads and writes this chunk only. */
public final class MechanicalCaveBlocks {
    private MechanicalCaveBlocks() {}
    public interface Store {BlockState get(int x,int y,int z);void set(int x,int y,int z,BlockState state);}
    public interface Rock {BlockState at(int x,int y,int z);}
    /** A later authoritative cave owns this cell; shell repair must leave the authored junction open. */
    public interface Skip {boolean at(int x,int y,int z);}
    /** A dry void already authored by an earlier registry system; its intersection remains the union instead of becoming wall. */
    public interface ExistingVoid extends Skip {}
    public record Laid(int air,int seals) {}
    private static final Laid NOTHING=new Laid(0,0);

    public static Laid carve(MechanicalCaves caves,MechanicalCaves.Type type,int minX,int minZ,int minY,int maxY,Rock rock,Store store) {
        return carve(caves,type,minX,minZ,minY,maxY,rock,(x,y,z)->false,store);
    }
    public static Laid carve(MechanicalCaves caves,MechanicalCaves.Type type,int minX,int minZ,int minY,int maxY,
                             Rock rock,ExistingVoid existingVoid,Store store) {
        if(!caves.touches(type,minX,minZ)) return NOTHING;
        int air=0,seals=0;var state=Blocks.AIR.defaultBlockState();
        for(int x=minX;x<minX+16;x++) for(int z=minZ;z<minZ+16;z++) {
            int[] spans=caves.hollowSpans(type,x,z);
            for(int i=0;i<spans.length;i+=2) for(int y=Math.max(minY,spans[i]);y<=Math.min(maxY,spans[i+1]);y++) {
                var old=store.get(x,y,z);
                if(!old.isAir()) {
                    if(SolverBlocks.protectedCell(old)) continue;
                    store.set(x,y,z,state);
                }
                air++;
            }
        }
        seals=seal(caves,type,minX,minZ,minY,maxY,rock,existingVoid,store,true);
        return new Laid(air,seals);
    }

    /** Repairs post-carver/feature fluid intrusion and holes in the owned shell. Solid decoration inside the cave is preserved;
     * only liquid blocks and waterlogging are removed from the dry hollow, and only air/fluid is replaced in its wall. */
    public static int settle(MechanicalCaves caves,MechanicalCaves.Type type,int minX,int minZ,int minY,int maxY,
                             Rock rock,Store store,Skip skip) {
        if(!caves.touches(type,minX,minZ)) return 0;
        int fixed=0;var air=Blocks.AIR.defaultBlockState();
        for(int x=minX;x<minX+16;x++) for(int z=minZ;z<minZ+16;z++) {
            int[] spans=caves.hollowSpans(type,x,z);
            for(int i=0;i<spans.length;i+=2) for(int y=Math.max(minY,spans[i]);y<=Math.min(maxY,spans[i+1]);y++) {
                if(skip.at(x,y,z)) continue;
                var old=store.get(x,y,z);
                // Even a waterlogging change can replace a pending block entity with a dummy.
                if(old.isAir()||SolverBlocks.protectedCell(old)) continue;
                BlockState laid=null;
                if(caves.accessRoute(type,x,y,z)) {
                    // A solid left by a feature can be the wall holding back a protected water source.
                    if(old.getFluidState().isEmpty()&&old.isCollisionShapeFullBlock(
                            net.minecraft.world.level.EmptyBlockGetter.INSTANCE,net.minecraft.core.BlockPos.ZERO)
                            &&SolverBlocks.holdsBackWater(store::get,x,y,z,minX,minZ,maxY)) continue;
                    laid=air;
                }
                else if(old.getBlock() instanceof net.minecraft.world.level.block.LiquidBlock) laid=air;
                else if(old.hasProperty(net.minecraft.world.level.block.state.properties.BlockStateProperties.WATERLOGGED)
                        &&old.getValue(net.minecraft.world.level.block.state.properties.BlockStateProperties.WATERLOGGED))
                    laid=old.setValue(net.minecraft.world.level.block.state.properties.BlockStateProperties.WATERLOGGED,false);
                if(laid!=null&&!laid.equals(old)) {store.set(x,y,z,laid);fixed++;}
            }
        }
        return fixed+seal(caves,type,minX,minZ,minY,maxY,rock,skip,store,false);
    }

    private static int seal(MechanicalCaves caves,MechanicalCaves.Type type,int minX,int minZ,int minY,int maxY,
                            Rock rock,Skip skip,Store store,boolean drySkipOnly) {
        int seals=0;int[][] d={{1,0,0},{-1,0,0},{0,1,0},{0,-1,0},{0,0,1},{0,0,-1}};
        // The halo makes a void in the neighbouring chunk restore its owned wall in this chunk as well.
        for(int x=minX-1;x<=minX+16;x++) for(int z=minZ-1;z<=minZ+16;z++) {
            int[] spans=caves.hollowSpans(type,x,z);
            for(int i=0;i<spans.length;i+=2) for(int y=Math.max(minY,spans[i]);y<=Math.min(maxY,spans[i+1]);y++) for(int[] q:d) {
                int nx=x+q[0],ny=y+q[1],nz=z+q[2];
                if(nx<minX||nx>=minX+16||nz<minZ||nz>=minZ+16||ny<minY||ny>maxY||caves.claims(type,nx,ny,nz)) continue;
                var old=store.get(nx,ny,nz);
                if(old.isAir()&&ny>=caves.ground(nx,nz)-1) continue;// the deliberate surface mouth, not a noise-cave leak
                // During carve, an earlier DRY void remains a junction, but earlier water is sealed so it cannot drain into
                // this dry cave. During settle the caller encodes precedence (dry earlier junctions versus later all-code owners).
                if(skip.at(nx,ny,nz)&&(!drySkipOnly||old.isAir()&&old.getFluidState().isEmpty())) continue;
                if((!old.getFluidState().isEmpty()||old.isAir())&&!SolverBlocks.protectedCell(old)) {store.set(nx,ny,nz,rock.at(nx,ny,nz));seals++;}
            }
        }
        return seals;
    }
}
