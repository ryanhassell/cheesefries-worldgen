package org.realisticworldgen.fabric;

import java.util.List;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.tags.BlockTags;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.levelgen.Heightmap;
import org.realisticworldgen.planet.Deposit;
import org.realisticworldgen.planet.Deposits;
import org.realisticworldgen.planet.Deposits.Ore;

/** One local survey when a trained trader rolls an offer. Never request a chunk or trust a body centre alone. */
final class MineralSurvey {
    private MineralSurvey() {}

    enum District {
        WORKINGS, BASE, PRECIOUS, GEMS;

        static District forOre(Ore ore) {
            if(ore==null) return null;
            return switch(ore) {
                case COAL,IRON,COPPER -> WORKINGS;
                case TIN,LEAD,ZINC,REDSTONE,FLUORITE,LAPIS -> BASE;
                case SILVER,GOLD,PLATINUM -> PRECIOUS;
                case GARNET,JADE,OPAL,EMERALD,DIAMOND,RUBY,SAPPHIRE -> GEMS;
                case URANIUM -> null; // No invitation to handle radioactive ore.
                case LIGNITE,ANTHRACITE -> null; // No corresponding body in Deposits.Type.
            };
        }
    }

    record Find(Ore ore,BlockPos surface,int depth) {}

    interface Ground {
        int height(int x,int z);
        BlockState state(int x,int y,int z);
        boolean inside(int x,int z);
        default Ore ore(BlockState state) {return HostOreContent.oreOf(state.getBlock());}
    }
    interface Loaded { Ground chunk(int cx,int cz); }

    static Loaded loaded(ServerLevel level) {
        return (cx,cz)->{
            var chunk=level.getChunkSource().getChunkNow(cx,cz);
            if(chunk==null) return null;
            return new Ground() {
                final BlockPos.MutableBlockPos cursor=new BlockPos.MutableBlockPos();
                public int height(int x,int z) {return chunk.getHeight(Heightmap.Types.WORLD_SURFACE,x&15,z&15);}
                public BlockState state(int x,int y,int z) {
                    return chunk.isInsideBuildHeight(y)?chunk.getBlockState(cursor.set(x,y,z)):Blocks.VOID_AIR.defaultBlockState();
                }
                public boolean inside(int x,int z) {return level.getWorldBorder().isWithinBounds(x+.5,z+.5);}
            };
        };
    }

    static final int RADIUS=160, DEPTH=64, MAX_CHUNKS=96, MAX_READS=32768;

    // Scale-one maps snap to a 256-block grid offset by -64. Vanilla drops edge decorations
    // outside +/-63 pixels. Leave enough room for the whole X, even on negative grid seams.
    static boolean onPaper(int coordinate) {
        int local=Math.floorMod(coordinate+64,256);
        return local>=8&&local<=248;
    }

    static Find locate(BlockPos origin,District district,List<Deposit> bodies,Loaded chunks) {
        int x0=origin.getX()-RADIUS,z0=origin.getZ()-RADIUS;
        int x1=origin.getX()+RADIUS,z1=origin.getZ()+RADIUS;
        int attempts=0,reads=0;
        for(var body:bodies) {
            boolean primary=District.forOre(body.type.ore)==district;
            boolean secondary=District.forOre(body.type.second)==district;
            if(!primary&&!secondary) continue;
            int left=Math.max(x0,body.minX),right=Math.min(x1,body.maxX);
            int near=Math.max(z0,body.minZ),far=Math.min(z1,body.maxZ);
            if(left>right||near>far) continue;
            // Start at the body, then work out in chunk rings. A clipped or eroded centre needn't spoil a vein.
            int mx=Math.clamp((int)Math.floor(body.x),left,right)>>4;
            int mz=Math.clamp((int)Math.floor(body.z),near,far)>>4;
            int rings=Math.max(Math.max(mx-(left>>4),(right>>4)-mx),Math.max(mz-(near>>4),(far>>4)-mz));
            for(int r=0;r<=rings;r++) for(int cz=mz-r;cz<=mz+r;cz++) for(int cx=mx-r;cx<=mx+r;cx++) {
                if(Math.max(Math.abs(cx-mx),Math.abs(cz-mz))!=r||cx<(left>>4)||cx>(right>>4)
                        ||cz<(near>>4)||cz>(far>>4)) continue;
                if(++attempts>MAX_CHUNKS) return null;
                var ground=chunks.chunk(cx,cz);
                if(ground==null) continue;
                // Spread the first probes across the chunk instead of spending the budget on its first edge.
                for(int i=0;i<256;i++) {
                    int col=(136+73*i)&255,x=(cx<<4)+(col&15),z=(cz<<4)+(col>>4);
                    if(x<left||x>right||z<near||z>far||!onPaper(x)||!onPaper(z)||!ground.inside(x,z)) continue;
                    int top=ground.height(x,z),lo=Math.max(top-DEPTH,body.minY),hi=Math.min(top,body.maxY);
                    if(lo>hi) continue;
                    if((reads+=3)>MAX_READS) return null;
                    var cover=ground.state(x,top,z);
                    if(!cover.isSolidRender()||cover.is(BlockTags.LOGS)||cover.is(BlockTags.LEAVES)
                            ||cover.is(Blocks.MAGMA_BLOCK)||cover.is(Blocks.BEDROCK)||!cover.getFluidState().isEmpty()
                            ||!ground.state(x,top+1,z).is(Blocks.AIR)||!ground.state(x,top+2,z).is(Blocks.AIR)) continue;
                    for(int y=top;y>=lo;y--) {
                        if(++reads>MAX_READS) return null;
                        var state=ground.state(x,y,z);
                        if(!state.getFluidState().isEmpty()||state.is(Blocks.BEDROCK)||state.is(Blocks.VOID_AIR)) break;
                        if(y>hi) continue;
                        var ore=ground.ore(state);
                        if(ore==null||District.forOre(ore)!=district) continue;
                        var part=body.part(x,y,z);
                        if((primary&&part==Deposits.Part.ORE&&ore==body.type.ore)
                                ||(secondary&&part==Deposits.Part.SECOND&&ore==body.type.second))
                            return new Find(ore,new BlockPos(x,top,z),top-y);
                    }
                }
            }
        }
        return null;
    }
}
