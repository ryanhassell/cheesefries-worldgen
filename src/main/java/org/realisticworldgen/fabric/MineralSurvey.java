package org.realisticworldgen.fabric;

import java.util.ArrayList;
import java.util.List;
import java.util.function.IntFunction;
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
        default boolean placed(int x,int y,int z) {return false;}
        // A silk-touched replacement can match the original deposit exactly. Keep looking below it.
        default Ore naturalOre(int x,int y,int z,BlockState state) {
            var kind=ore(state);
            return kind!=null&&placed(x,y,z)?null:kind;
        }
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
                public boolean placed(int x,int y,int z) {
                    return MineralDiscoveries.wasPlaced(chunk,BlockPos.asLong(x,y,z));
                }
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

    // A second square covers a 160-block survey centred 240 blocks away, in any direction.
    // Only ask for the wider body list after a confirmed miss. Each pass has its own hard caps.
    static final int EXTENDED=400;

    static Find survey(BlockPos origin,District district,IntFunction<List<Deposit>> bodies,Loaded chunks) {
        return survey(origin,district,null,bodies,chunks);
    }

    static Find survey(BlockPos origin,District district,Ore requested,IntFunction<List<Deposit>> bodies,Loaded chunks) {
        var local=new Pass(origin,district,requested,chunks,false).search(bodies.apply(RADIUS));
        if(local!=null) return local;
        return new Pass(origin,district,requested,chunks,true).search(bodies.apply(EXTENDED));
    }

    static Find locate(BlockPos origin,District district,List<Deposit> bodies,Loaded chunks) {
        return new Pass(origin,district,null,chunks,false).search(bodies);
    }

    // WORLD_SURFACE counts short grass and thin snow. Check the support, but keep the
    // original height for headroom and the 64-block limit. Never skip a second layer.
    static boolean thinCover(BlockState state) {
        return state.is(Blocks.SHORT_GRASS)||((state.is(Blocks.SNOW)||state.getBlock() instanceof SurfaceSnowBlock)
                &&state.getValue(net.minecraft.world.level.block.SnowLayerBlock.LAYERS)<8);
    }

    // Merchant surveys and explicit table checks use the same cover, column and ore rules.
    static boolean safeSurface(Ground ground,int x,int top,int z,BlockState cover) {
        return cover.isSolidRender()&&!cover.is(BlockTags.LOGS)&&!cover.is(BlockTags.LEAVES)
                &&!cover.is(Blocks.MAGMA_BLOCK)&&surveyable(cover)
                &&ground.state(x,top+1,z).is(Blocks.AIR)&&ground.state(x,top+2,z).is(Blocks.AIR);
    }

    static boolean surveyable(BlockState state) {
        return state.getFluidState().isEmpty()&&!state.is(Blocks.BEDROCK)&&!state.is(Blocks.VOID_AIR);
    }

    static boolean matches(Deposit body,int x,int y,int z,Ore ore) {
        var part=body.part(x,y,z);
        return (part==Deposits.Part.ORE&&ore==body.type.ore)
                ||(part==Deposits.Part.SECOND&&ore==body.type.second);
    }

    private record Area(Deposit body,int left,int right,int near,int far,int mx,int mz,int rings) {}
    private record Probe(Area area,Ground ground,int cx,int cz) {}

    private static final class Pass {
        final int x0,z0,radius;
        final District district;
        final Ore requested;
        final Loaded chunks;
        final boolean outer;
        int reads;

        Pass(BlockPos origin,District district,Ore requested,Loaded chunks,boolean outer) {
            x0=origin.getX();z0=origin.getZ();
            this.district=district;this.requested=requested;this.chunks=chunks;this.outer=outer;
            radius=outer?EXTENDED:RADIUS;
        }

        // Filter twice. A single epithermal body can carry both gold and silver.
        private boolean accepts(Ore ore) {
            return ore!=null&&District.forOre(ore)==district&&(requested==null||requested==ore);
        }

        private boolean local(int x,int z) {
            return Math.abs(x-x0)<=RADIUS&&Math.abs(z-z0)<=RADIUS;
        }

        Find search(List<Deposit> bodies) {
            var areas=new ArrayList<Area>();
            int last=0;
            for(var body:bodies) {
                if(!accepts(body.type.ore)&&!accepts(body.type.second)) continue;
                int left=Math.max(x0-radius,body.minX),right=Math.min(x0+radius,body.maxX);
                int near=Math.max(z0-radius,body.minZ),far=Math.min(z0+radius,body.maxZ);
                if(left>right||near>far||outer&&local(left,near)&&local(right,far)) continue;
                int mx=Math.clamp((int)Math.floor(body.x),left,right)>>4;
                int mz=Math.clamp((int)Math.floor(body.z),near,far)>>4;
                int rings=Math.max(Math.max(mx-(left>>4),(right>>4)-mx),Math.max(mz-(near>>4),(far>>4)-mz));
                areas.add(new Area(body,left,right,near,far,mx,mz,rings));
                last=Math.max(last,rings);
            }
            // Share the budget among body centres, then their neighbours. Four columns per
            // loaded chunk fit even in the worst case (96 * 4 * 68 reads). Only then go deeper.
            var probes=new ArrayList<Probe>();
            int attempts=0;
            rings: for(int r=0;r<=last;r++) for(var a:areas) {
                if(r>a.rings) continue;
                for(int cz=Math.max(a.mz-r,a.near>>4);cz<=Math.min(a.mz+r,a.far>>4);cz++)
                    for(int cx=Math.max(a.mx-r,a.left>>4);cx<=Math.min(a.mx+r,a.right>>4);cx++) {
                        if(Math.max(Math.abs(cx-a.mx),Math.abs(cz-a.mz))!=r) continue;
                        if(outer&&local(cx<<4,cz<<4)&&local((cx<<4)+15,(cz<<4)+15)) continue;
                        if(++attempts>MAX_CHUNKS) break rings;
                        var ground=chunks.chunk(cx,cz);
                        if(ground==null) continue;
                        var probe=new Probe(a,ground,cx,cz);
                        var found=check(probe,0,4,false);
                        if(found!=null) return found;
                        probes.add(probe);
                    }
            }
            for(int start=4;start<256;start*=4) for(var probe:probes) {
                var found=check(probe,start,start*4,false);
                if(found!=null||reads>=MAX_READS) return found;
            }
            // Give ordinary sheets first refusal. Only spend the remaining read budget
            // on seam columns, using the same loaded chunks and the table's aligned centre.
            for(var probe:probes) {
                int x=probe.cx<<4,z=probe.cz<<4;
                if(onPaper(x)&&onPaper(x+15)&&onPaper(z)&&onPaper(z+15)) continue;
                var found=check(probe,0,256,true);
                if(found!=null||reads>=MAX_READS) return found;
            }
            return null;
        }

        private Find check(Probe p,int first,int end,boolean seam) {
            var a=p.area;var body=a.body;var ground=p.ground;
            for(int i=first;i<end;i++) {
                int col=(136+73*i)&255,x=(p.cx<<4)+(col&15),z=(p.cz<<4)+(col>>4);
                if(x<a.left||x>a.right||z<a.near||z>a.far||outer&&local(x,z)) continue;
                boolean atEdge=!onPaper(x)||!onPaper(z);
                if(atEdge!=seam||!ground.inside(x,z)) continue;
                int top=ground.height(x,z),lo=Math.max(top-DEPTH,body.minY),hi=Math.min(top,body.maxY);
                if(lo>hi) continue;
                if((reads+=3)>MAX_READS) return null;
                int start=top;
                var cover=ground.state(x,top,z);
                if(thinCover(cover)) {
                    if(++reads>MAX_READS) return null;
                    start--;
                    cover=ground.state(x,start,z);
                }
                if(!safeSurface(ground,x,top,z,cover)) continue;
                for(int y=start;y>=lo;y--) {
                    if(++reads>MAX_READS) return null;
                    var state=ground.state(x,y,z);
                    if(!surveyable(state)) break;
                    if(y>hi) continue;
                    var ore=ground.naturalOre(x,y,z,state);
                    if(!accepts(ore)) continue;
                    if(matches(body,x,y,z,ore))
                        return new Find(ore,new BlockPos(x,top,z),top-y);
                }
            }
            return null;
        }
    }
}
