package org.realisticworldgen.fabric;

import net.minecraft.tags.BlockTags;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.world.level.EmptyBlockGetter;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.SpeleothemBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.SpeleothemThickness;
import org.realisticworldgen.planet.Deposits;
import org.realisticworldgen.planet.MercuryCaves;
import org.realisticworldgen.planet.QuicksilverDress;
import org.realisticworldgen.planet.QuicksilverRegions;
import org.realisticworldgen.planet.Speleothems;

import java.util.ArrayList;
import java.util.IdentityHashMap;
import java.util.List;

/** Exact block adapter for {@link MercuryCaves}; the planet owns geometry and this class owns safe world mutation. */
public final class MercuryCaveDecoration {
    private MercuryCaveDecoration() {}

    public interface Store {
        BlockState get(int x,int y,int z);
        void set(int x,int y,int z,BlockState state);
    }

    /**
     * Carves the authored chamber volume reaching one chunk. Every basin (the central pool and each terrace of the
     * Quicksilver Stair) lies wholly inside one owner chunk and is proven there, on its own: before its first source is
     * written, every source position and horizontal boundary is proven fluid-free and every source has modeled
     * solid/mercury support. A refused basin keeps its host rock where its quicksilver would stand. Thus an existing water
     * or lava pool is preserved, never converted, and no quicksilver depends on a neighbouring chunk.
     */
    public static long carve(MercuryCaves caves,int minX,int minZ,int minY,int maxY,Store store) {
        if(caves==null||store==null||minY>maxY)throw new IllegalArgumentException("mercury cave carve inputs required");
        long written=0;
        for(var chamber:caves.in(minX,minZ)) {
            int x0=Math.max(minX,chamber.minX),x1=Math.min(minX+15,chamber.maxX);
            int z0=Math.max(minZ,chamber.minZ),z1=Math.min(minZ+15,chamber.maxZ);
            int y0=Math.max(minY,chamber.minY),y1=Math.min(maxY,chamber.maxY);
            // Mercury runs after every authored carve/build. Dry air already inside the intended gallery is preserved, but a
            // prior liquid, furnishing, or opening through the intended shell makes this complete chunk slice ineligible.
            if(!compatibleDryRock(chamber,x0,x1,y0,y1,z0,z1,store))continue;
            var basins=chamber.basins();boolean[] poolSafe=new boolean[basins.size()];
            for(int i=0;i<poolSafe.length;i++) {
                var basin=basins.get(i);
                poolSafe[i]=basin.ownerChunkX()*16==minX&&basin.ownerChunkZ()*16==minZ&&enclosedAndDry(chamber,basin,store);
            }
            for(int z=z0;z<=z1;z++)for(int x=x0;x<=x1;x++)for(int y=y0;y<=y1;y++) {
                var code=chamber.code(x,y,z);if(code==MercuryCaves.Block.KEEP)continue;
                int owner=code==MercuryCaves.Block.MERCURY?chamber.basinAt(x,z):-1;
                var old=store.get(x,y,z);BlockState next=stateFor(code,old,y,owner>=0&&poolSafe[owner]);
                if(next!=null&&!next.equals(old)){store.set(x,y,z,next);written++;}
            }
        }
        // The region pass (R.4, R.5): every cave of a quicksilver region, whether or not a gallery slice here was accepted.
        return written+dressRegion(caves,minX,minZ,minY,maxY,store);
    }

    /** The block a code writes over {@code old}, or null to leave it (host rock between veins, a refused pool, a protected block). */
    static BlockState stateFor(MercuryCaves.Block code,BlockState old,int y,boolean poolSafe) {
        boolean dry=old.getFluidState().isEmpty();
        return switch(code) {
            case AIR -> dry&&carvableRock(old)?Blocks.AIR.defaultBlockState():null;
            case MERCURY -> poolSafe&&dry&&carvableRock(old)?MercuryContent.sourceBlockState():null;
            case CINNABAR -> dry&&replaceableShell(old)?Blocks.CINNABAR.defaultBlockState():null;
            case REDSTONE -> dry&&replaceableShell(old)?redstoneIn(old):null;
            // The four gallery codes: the crust, the quicksilver-bearing ore, the pool's sinter ring and the bleached rock.
            case VERMILION -> dry&&replaceableShell(old)?MercuryContent.VERMILION_CRUST.defaultBlockState():null;
            case QUICKSILVER_ORE -> dry&&replaceableShell(old)?MercuryContent.QUICKSILVER_CINNABAR.defaultBlockState():null;
            case SINTER -> dry&&replaceableShell(old)?GeyserContent.SILICEOUS_SINTER.defaultBlockState():null;
            case BLEACHED -> dry&&replaceableShell(old)?MercuryContent.BLEACHED_ROCK.defaultBlockState():null;
            // The preflight proved this host wall is already solid. Preserve its geology between mineral veins.
            default -> null;
        };
    }

    static boolean compatibleDryRock(MercuryCaves.Chamber chamber,int x0,int x1,int y0,int y1,int z0,int z1,Store store) {
        for(int z=z0;z<=z1;z++)for(int x=x0;x<=x1;x++)for(int y=y0;y<=y1;y++) {
            var code=chamber.code(x,y,z);if(code==MercuryCaves.Block.KEEP)continue;var state=store.get(x,y,z);
            if(!state.getFluidState().isEmpty())return false;
            if(code==MercuryCaves.Block.AIR) {if(!state.isAir()&&!carvableRock(state))return false;}
            else if(code==MercuryCaves.Block.MERCURY) {if(!carvableRock(state)||!fullDryBlock(state))return false;}
            else if(!replaceableShell(state)&&!fullDryBlock(state))return false;
        }
        return true;
    }

    /**
     * One basin's preflight (3.4.6): scans only the basin's own square, clipped to its owner chunk, from the bed band up to
     * the lip crest. The basin's footprint lies wholly inside that chunk, so no read leaves it.
     */
    static boolean enclosedAndDry(MercuryCaves.Chamber chamber,MercuryCaves.Basin basin,Store store) {
        int index=chamber.basins().indexOf(basin);if(index<0)return false;
        int reach=basin.reach(),cx=basin.ownerChunkX()*16,cz=basin.ownerChunkZ()*16;boolean found=false;
        int x0=Math.max(cx,basin.x()-reach),x1=Math.min(cx+15,basin.x()+reach),z0=Math.max(cz,basin.z()-reach),z1=Math.min(cz+15,basin.z()+reach);
        for(int z=z0;z<=z1;z++)for(int x=x0;x<=x1;x++) {
            if(chamber.basinAt(x,z)!=index)continue;
            for(int y=basin.surfaceY()-2-MercuryCaves.SHELL;y<=basin.surfaceY()+1;y++) {
                if(chamber.code(x,y,z)!=MercuryCaves.Block.MERCURY)continue;
                found=true;
                var source=store.get(x,y,z);
                if(!carvableRock(source)||!fullDryBlock(source)||!supported(chamber,store,x,y,z))return false;
                for(int[] d:new int[][]{{1,0},{-1,0},{0,1},{0,-1}}) {
                    int nx=x+d[0],nz=z+d[1];var adjacent=chamber.code(nx,y,nz);
                    if(adjacent==MercuryCaves.Block.MERCURY)continue;
                    var boundary=store.get(nx,y,nz);
                    if(!adjacent.solid()||!fullDryBlock(boundary))return false;
                }
            }
        }
        return found;
    }

    private static boolean supported(MercuryCaves.Chamber chamber,Store store,int x,int y,int z) {
        var below=chamber.code(x,y-1,z);
        return below==MercuryCaves.Block.MERCURY||below.solid()&&fullDryBlock(store.get(x,y-1,z));
    }
    private static boolean fullDryBlock(BlockState state) {return state.getFluidState().isEmpty()
            &&state.isCollisionShapeFullBlock(EmptyBlockGetter.INSTANCE,BlockPos.ZERO);}
    /** WP1-A. Test-only switch: false restores the wave 0 predicate (basalt refused) for the revert proof. */
    static boolean basaltCarvable=true;
    /** WP1-A. The rock a cave slice may cut or pool: host rock, or the volcanic ground the global tag leaves out (named by block, as VolcanicOres.rock does). */
    static boolean carvableRock(BlockState state){return replaceableRock(state)||basaltCarvable&&(state.is(Blocks.BASALT)||state.is(Blocks.SMOOTH_BASALT));}
    private static boolean replaceableRock(BlockState state){return state.is(BlockTags.BASE_STONE_OVERWORLD)||state.is(Blocks.CINNABAR);}
    private static boolean replaceableShell(BlockState state){return replaceableRock(state)||HostOreContent.oreOf(state.getBlock())==Deposits.Ore.REDSTONE;}
    /** OR-5. The redstone ore the rock {@code old} takes (ORES-EVERY-ROCK 4.4): stone's and deepslate's vanilla ore, a host ore in a rock of the
     *  table (cinnabar, tuff, blackstone, breccia), the cinnabar ore in any other base rock (OR-5b), and none over redstone ore that is already there. The depth
     *  no longer picks the ore: it is the rock that does. */
    static BlockState redstoneIn(BlockState old) {
        var b=HostOreContent.of(Deposits.Ore.REDSTONE,old.getBlock());
        // OR-5b: a rock with no pair of its own (granite, diorite, shale...) takes the cinnabar redstone ore, a cinnabar vein through it; the guard
        // keeps redstone ore already there, vermilion crust and bleached rock as they are.
        if(b==null&&replaceableRock(old))b=HostOreContent.of(Deposits.Ore.REDSTONE,Blocks.CINNABAR);
        return b==null?null:b.defaultBlockState();
    }

    // ---- the region pass (MC-12a): wall zoning and floor and wall dress of every cave in a quicksilver region

    /**
     * Re-skins the rock faces of every cave in the quicksilver region this chunk lies in and dresses its floors and walls
     * (see {@link QuicksilverDress}). The pass builds a one-byte-per-cell view of the chunk over the region's depth band,
     * then writes only inside the chunk's 16 columns: zoning only into replaceable rock, dress only into air with a full dry
     * support (checked again in the store). Cells beside liquid, cells another authored cave owns, furnishings, ores and the
     * heart galleries' basin footprints are never written. Idempotent: a second run writes nothing.
     */
    public static long dressRegion(MercuryCaves caves,int minX,int minZ,int minY,int maxY,Store store) {
        return dressRegion(caves,minX,minZ,minY,maxY,store,(x,y,z)->false);
    }

    /** Anything beyond the registry's rival caves that must stay untouched (the hook for tests and later skips). */
    @FunctionalInterface public interface Owner {boolean owns(int x,int y,int z);}

    public static long dressRegion(MercuryCaves caves,int minX,int minZ,int minY,int maxY,Store store,Owner extra) {
        var regions=caves.regions();
        if(regions.isEmpty()||!regions.touches(minX,minZ))return 0;
        QuicksilverRegions.Region region=null;double best=0;
        for(double[] p:new double[][]{{8,8},{.5,.5},{15.5,.5},{.5,15.5},{15.5,15.5}})
            for(var r:regions.near(minX+(int)p[0],minZ+(int)p[1])) {
                double h=r.horizontal(minX+p[0],minZ+p[1]);if(h>best){best=h;region=r;}
            }
        if(region==null)return 0;
        double[] hcol=new double[256],ground=new double[256];int lo=Integer.MAX_VALUE,hi=Integer.MIN_VALUE;
        for(int i=0;i<256;i++) {
            int x=minX+(i&15),z=minZ+(i>>4);hcol[i]=region.horizontal(x+.5,z+.5);if(hcol[i]<=0)continue;
            ground[i]=regions.ground(x,z);
            lo=Math.min(lo,(int)Math.max(QuicksilverRegions.FLOOR_Y-8,Math.floor(ground[i]-QuicksilverRegions.BOTTOM)));
            hi=Math.max(hi,(int)Math.ceil(ground[i]-QuicksilverRegions.TOP));
        }
        lo=Math.max(lo,minY+1);hi=Math.min(hi,maxY-1);
        if(lo>hi)return 0;
        final int y0=lo-1,height=hi+1-y0+1;
        var states=new BlockState[256*height];var cls=new byte[256*height];var raw=new byte[256*height];var kinds=new IdentityHashMap<BlockState,Byte>();
        var galleries=new ArrayList<MercuryCaves.Chamber>(caves.in(minX,minZ));var rivals=caves.rivals(minX,minZ);
        boolean any=false;
        for(int i=0;i<256;i++) {
            int x=minX+(i&15),z=minZ+(i>>4);
            for(int j=0;j<height;j++) {
                int y=y0+j;var state=store.get(x,y,z);states[i*height+j]=state;
                byte c=kinds.computeIfAbsent(state,MercuryCaveDecoration::classify);
                if(c==QuicksilverDress.AIR)any=true;
                raw[i*height+j]=c;
                if((c==QuicksilverDress.AIR||c==QuicksilverDress.ROCK||c==QuicksilverDress.ORE)&&owned(galleries,rivals,extra,x,y,z))c=QuicksilverDress.OTHER;
                cls[i*height+j]=c;
            }
        }
        if(!any)return 0;
        final int fx=minX,fz=minZ;
        QuicksilverDress.Cells cells=(x,y,z)->{
            int dx=x-fx,dz=z-fz,j=y-y0;
            return dx<0||dx>15||dz<0||dz>15||j<0||j>=height?QuicksilverDress.UNKNOWN:cls[(dz*16+dx)*height+j];
        };
        QuicksilverDress.Fade fade=(x,y,z)->{
            int dx=x-fx,dz=z-fz;if(dx<0||dx>15||dz<0||dz>15)return 0;
            int i=dz*16+dx;return hcol[i]<=0?0:QuicksilverDress.fade(hcol[i]*QuicksilverRegions.vertical(ground[i]-y,y));
        };
        // The locate cell of a heart gallery and the cell above stay clear (MC-13): a player sent there must find room to stand.
        var locates=new ArrayList<MercuryCaves.Chamber.LocateCell>();
        for(var g:galleries){var lc=g.locateCell();if(lc!=null)locates.add(lc);}
        var dress=new QuicksilverDress(region.seed,region.strike,region.heat).keepClear((x,y,z)->{
            for(var lc:locates)if(lc.covers(x,y,z))return true;
            return false;
        });
        long written=0;
        // Region pools (R.5): found on the untouched view, re-checked against the store (one disagreement drops the whole pool),
        // written first, then marked as liquid in the view so the zoning and the dress keep clear of them.
        final var regionsRef=regions;final int gx0=minX,gz0=minZ;var gate=new java.util.HashMap<Integer,Boolean>();
        var found=dress.pools(cells,minX,minZ,y0+1,y0+height-2,fade,
                y->gate.computeIfAbsent(y,yy->QuicksilverDress.neighbourhoodHolds(regionsRef,gx0,gz0,yy)),QuicksilverDress.DAM_SWITCH);
        var kept=new ArrayList<QuicksilverDress.Pool>();
        for(var pool:found) {
            if(!poolHolds(pool,store))continue;
            written+=writePool(dress,pool,store);kept.add(pool);
            for(var dam:pool.dams()) {
                int dx=dam[0]-minX,dz=dam[1]-minZ;
                cls[(dz*16+dx)*height+(pool.y()-y0)]=QuicksilverDress.OTHER;
            }
            for(var cell:pool.cells()) {
                int dx=cell[0]-minX,dz=cell[1]-minZ;cls[(dz*16+dx)*height+(pool.y()-y0)]=QuicksilverDress.LIQUID;
            }
        }
        var pools=QuicksilverDress.withPools(pools(galleries,store),kept);
        // Zoning: replaceable rock only. The view is fixed, so the order of the writes does not matter.
        for(int i=0;i<256;i++) {
            if(hcol[i]<=0)continue;int x=minX+(i&15),z=minZ+(i>>4);
            for(int j=1;j<height-1;j++) {
                if(cls[i*height+j]!=QuicksilverDress.ROCK)continue;
                int y=y0+j;var zone=dress.zone(x,y,z,cells,fade,pools);if(zone==QuicksilverDress.Zone.KEEP)continue;
                var old=states[i*height+j];var next=zoneState(zone,old);
                if(next!=null&&!next.equals(old)){store.set(x,y,z,next);written++;}
            }
        }
        // Dress: top down, air only, the support checked again in the store.
        for(int j=height-2;j>=1;j--)for(int i=0;i<256;i++) {
            if(hcol[i]<=0||cls[i*height+j]!=QuicksilverDress.AIR)continue;
            int x=minX+(i&15),z=minZ+(i>>4),y=y0+j;
            var kind=dress.dress(x,y,z,cells,fade,pools);if(kind==QuicksilverDress.Dress.NONE)continue;
            written+=place(kind,x,y,z,store,kind.name().startsWith("CURTAIN")?dress.curtainLength(x,y,z,cells,pools):0);
        }
        // The dome over a heart gallery's pool is the gallery's own footprint, so the pass above skips it; only the opal curtain and the
        // drips of 3.4.7 are hung there, read from the unowned view, and only where the store really holds the pool.
        if(!galleries.isEmpty()) {
            QuicksilverDress.Cells open=(x,y,z)->{
                int dx=x-fx,dz=z-fz,j=y-y0;
                return dx<0||dx>15||dz<0||dz>15||j<0||j>=height?QuicksilverDress.UNKNOWN:raw[(dz*16+dx)*height+j];
            };
            for(int j=height-2;j>=1;j--)for(int i=0;i<256;i++) {
                if(hcol[i]<=0||raw[i*height+j]!=QuicksilverDress.AIR||cls[i*height+j]==QuicksilverDress.AIR)continue;
                int x=minX+(i&15),z=minZ+(i>>4),y=y0+j;
                if(pools.poolTop(x,z)==QuicksilverDress.Pools.NO_POOL||ownedByOther(rivals,extra,x,y,z))continue;
                var kind=dress.dress(x,y,z,open,fade,pools);
                if(kind!=QuicksilverDress.Dress.DRIP&&!kind.name().startsWith("CURTAIN"))continue;
                written+=place(kind,x,y,z,store,kind.name().startsWith("CURTAIN")?dress.curtainLength(x,y,z,open,pools):0);
            }
        }
        return written;
    }

    private static boolean ownedByOther(List<org.realisticworldgen.planet.CaveRegistry.System> rivals,Owner extra,int x,int y,int z) {
        if(extra.owns(x,y,z))return true;
        for(var r:rivals)if(r.owns(x,y,z))return true;
        return false;
    }

    private static boolean owned(List<MercuryCaves.Chamber> galleries,List<org.realisticworldgen.planet.CaveRegistry.System> rivals,Owner extra,int x,int y,int z) {
        if(extra.owns(x,y,z))return true;
        for(var g:galleries)if(g.contains(x,y,z)&&g.footprintOwns(x,y,z))return true;
        for(var r:rivals)if(r.owns(x,y,z))return true;
        return false;
    }

    /** Distances to the heart galleries reaching this chunk (infinite where none does). */
    private static QuicksilverDress.Pools pools(List<MercuryCaves.Chamber> galleries,Store store) {
        if(galleries.isEmpty())return QuicksilverDress.Pools.NONE;
        return new QuicksilverDress.Pools() {
            @Override public double poolDist(int x,int z) {
                double best=Double.POSITIVE_INFINITY;
                for(var g:galleries)for(var b:g.basins())
                    best=Math.min(best,Math.max(0,Math.hypot(x+.5-b.x(),z+.5-b.z())-(b.radiusX()+b.radiusZ())/2));
                return best;
            }
            @Override public double heartDist(int x,int z) {
                double best=Double.POSITIVE_INFINITY;for(var g:galleries)best=Math.min(best,Math.hypot(x-g.x,z-g.z));return best;
            }
            /** The top quicksilver cell of the heart-gallery basin under this column, once the store really holds the pool there. */
            @Override public int poolTop(int x,int z) {
                for(var g:galleries) {
                    int i=g.basinAt(x,z);if(i<0)continue;
                    int top=g.basins().get(i).surfaceY();
                    if(store.get(x,top,z).is(MercuryContent.MERCURY_BLOCK))return top;
                }
                return NO_POOL;
            }
        };
    }

    /** The cell class of a block: air and the pass's own decoration are AIR, host rock and the mod's crust are ROCK. */
    static byte classify(BlockState state) {
        if(state.isAir()||isDecoration(state))return QuicksilverDress.AIR;
        if(!state.getFluidState().isEmpty())return QuicksilverDress.LIQUID;
        if(!fullDryBlock(state))return QuicksilverDress.OTHER;
        if(carvableRock(state)||state.is(MercuryContent.VERMILION_CRUST)||state.is(MercuryContent.BLEACHED_ROCK))return QuicksilverDress.ROCK;
        if(HostOreContent.oreOf(state.getBlock())==Deposits.Ore.REDSTONE
                ||BuiltInRegistries.BLOCK.getKey(state.getBlock()).getPath().endsWith("_ore"))return QuicksilverDress.ORE;
        return QuicksilverDress.OTHER;
    }
    private static boolean isDecoration(BlockState state) {
        Block b=state.getBlock();
        return b==MercuryContent.CINNABAR_CLUSTER||b==MercuryContent.STIBNITE_SPRAY||b==MercuryContent.QUICKSILVER_BEADS
                ||b==MercuryContent.QUICKSILVER_DRIP||b==Blocks.SULFUR_SPIKE||b instanceof MineralSpeleothemBlock;
    }

    static BlockState zoneState(QuicksilverDress.Zone zone,BlockState old) {
        return switch(zone) {
            case VERMILION->MercuryContent.VERMILION_CRUST.defaultBlockState();
            case CINNABAR->Blocks.CINNABAR.defaultBlockState();
            case BLEACHED->MercuryContent.BLEACHED_ROCK.defaultBlockState();
            case SINTER->GeyserContent.SILICEOUS_SINTER.defaultBlockState();
            case QUICKSILVER_ORE->MercuryContent.QUICKSILVER_CINNABAR.defaultBlockState();
            case REDSTONE->redstoneIn(old);
            case KEEP->null;
        };
    }

    /** The store re-check of a region pool: the cell is still dry air, the cell below and the four sides are full dry blocks (or the pool, or its dams). */
    static boolean poolHolds(QuicksilverDress.Pool pool,Store store) {
        for(var cell:pool.cells()) {
            int x=cell[0],z=cell[1],y=pool.y();
            var here=store.get(x,y,z);
            if(!here.isAir()||!here.getFluidState().isEmpty()||!store.get(x,y+1,z).getFluidState().isEmpty())return false;
            if(!fullDryBlock(store.get(x,y-1,z)))return false;
            for(int[] s:new int[][]{{1,0},{-1,0},{0,1},{0,-1}}) {
                int nx=x+s[0],nz=z+s[1];
                if(pool.has(nx,nz))continue;
                boolean dam=false;for(var d:pool.dams())if(d[0]==nx&&d[1]==nz)dam=true;
                var side=store.get(nx,y,nz);
                if(dam?!(side.isAir()&&fullDryBlock(store.get(nx,y-1,nz))):!fullDryBlock(side))return false;
            }
        }
        return true;
    }

    /** Writes a pool that passed the re-check: quicksilver one deep, a bed of quicksilver cinnabar, a sinter lip, the dams. Returns the blocks written. */
    private static long writePool(QuicksilverDress dress,QuicksilverDress.Pool pool,Store store) {
        long written=0;int y=pool.y();
        for(var cell:pool.cells()) {
            store.set(cell[0],y,cell[1],MercuryContent.sourceBlockState());written++;
            var bed=store.get(cell[0],y-1,cell[1]);
            if(dress.h(21,cell[0],y-1,cell[1])<.45&&replaceableShell(bed)){store.set(cell[0],y-1,cell[1],MercuryContent.QUICKSILVER_CINNABAR.defaultBlockState());written++;}
            for(int[] s:new int[][]{{1,0},{-1,0},{0,1},{0,-1}}) {
                int nx=cell[0]+s[0],nz=cell[1]+s[1];
                if(pool.has(nx,nz))continue;
                var ring=store.get(nx,y,nz);
                if(replaceableShell(ring)){store.set(nx,y,nz,GeyserContent.SILICEOUS_SINTER.defaultBlockState());written++;}
            }
        }
        for(var d:pool.dams()){store.set(d[0],y,d[1],GeyserContent.SILICEOUS_SINTER.defaultBlockState());written++;}
        return written;
    }

    private static BlockState cluster(Direction facing){return MercuryContent.CINNABAR_CLUSTER.defaultBlockState().setValue(MineralClusterBlock.FACING,facing);}

    /** Places one dress cell if the store still holds air there and a full dry block supports it; returns 1 or 0. */
    private static long place(QuicksilverDress.Dress kind,int x,int y,int z,Store store,int length) {
        BlockState state;Direction support;
        switch(kind) {
            case CURTAIN_0,CURTAIN_1,CURTAIN_2->{
                int index=kind.ordinal()-QuicksilverDress.Dress.CURTAIN_0.ordinal();
                if(length<index+1||!store.get(x,y,z).isAir())return 0;
                var above=store.get(x,y+1,z);
                if(index==0?!fullDryBlock(above):!(above.getBlock() instanceof MineralSpeleothemBlock))return 0;
                store.set(x,y,z,SpeleoContent.speleothem(Speleothems.Family.OPAL).segment(Direction.DOWN,MineralSpeleothemBlock.thickness(index,length)));
                return 1;
            }
            case DRIP->{
                if(!store.get(x,y,z).isAir()||!QuicksilverDripBlock.hangsFrom(store.get(x,y+1,z),EmptyBlockGetter.INSTANCE,BlockPos.ZERO))return 0;
                store.set(x,y,z,MercuryContent.QUICKSILVER_DRIP.defaultBlockState());
                return 1;
            }
            case CLUSTER_UP->{state=cluster(Direction.UP);support=Direction.DOWN;}
            case CLUSTER_DOWN->{state=cluster(Direction.DOWN);support=Direction.UP;}
            case CLUSTER_NORTH->{state=cluster(Direction.NORTH);support=Direction.SOUTH;}
            case CLUSTER_SOUTH->{state=cluster(Direction.SOUTH);support=Direction.NORTH;}
            case CLUSTER_EAST->{state=cluster(Direction.EAST);support=Direction.WEST;}
            case CLUSTER_WEST->{state=cluster(Direction.WEST);support=Direction.EAST;}
            case SPRAY_UP->{state=MercuryContent.STIBNITE_SPRAY.defaultBlockState().setValue(StibniteSprayBlock.TIP,Direction.UP);support=Direction.DOWN;}
            case SPRAY_DOWN->{state=MercuryContent.STIBNITE_SPRAY.defaultBlockState().setValue(StibniteSprayBlock.TIP,Direction.DOWN);support=Direction.UP;}
            case BEADS->{state=MercuryContent.QUICKSILVER_BEADS.defaultBlockState();support=Direction.DOWN;}
            case SULFUR->{state=Blocks.SULFUR_SPIKE.defaultBlockState().setValue(SpeleothemBlock.TIP_DIRECTION,Direction.UP)
                    .setValue(SpeleothemBlock.THICKNESS,SpeleothemThickness.TIP);support=Direction.DOWN;}
            default->{return 0;}
        }
        var here=store.get(x,y,z);if(!here.isAir())return 0;
        var below=store.get(x+support.getStepX(),y+support.getStepY(),z+support.getStepZ());
        if(!fullDryBlock(below))return 0;
        store.set(x,y,z,state);return 1;
    }
}
