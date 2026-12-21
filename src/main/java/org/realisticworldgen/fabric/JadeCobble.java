package org.realisticworldgen.fabric;

import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.material.Fluids;
import org.realisticworldgen.planet.CubeAtlas;
import org.realisticworldgen.planet.Deposit;
import org.realisticworldgen.planet.Deposits;
import org.realisticworldgen.planet.Deposits.Ore;
import org.realisticworldgen.planet.Deposits.Part;
import org.realisticworldgen.planet.Deposits.Type;
import org.realisticworldgen.planet.Geology;
import org.realisticworldgen.planet.Noise;
import org.realisticworldgen.planet.PlacerGold;
import org.realisticworldgen.planet.PlanetConfig;
import org.realisticworldgen.planet.PlanetModel;
import org.realisticworldgen.planet.RiverMargins;
import org.realisticworldgen.planet.riverform.ChannelLayer;
import org.realisticworldgen.planet.riverform.RiverFeatures;

/** A tough stone eroded from a near-bank pod. The source is pre-carving geology, as
 *  for placer supply. Only the receiving chunk's actual blocks can be read or written. */
final class JadeCobble {
    private JadeCobble() {}
    static final int RANGE=128,TRIES=32;
    private static final int[] DX={0,2,-2,0,0},DZ={0,0,0,2,-2};
    private static final long SALT=0x1AD3C0BB1EL;

    record Channel(int from,double t,int next) {
        boolean supplies(Channel bed) {
            if(bed==null||!Double.isFinite(t)||!Double.isFinite(bed.t)) return false;
            return from==bed.from?t<bed.t:next==bed.from;
        }
    }
    record Landing(int x,int y,int z,int pieces) {}
    record Source(int x,int z,int ground,double water,Channel channel) {}

    interface River {
        PlanetConfig config();
        Deposit[] tile(int tx,int tz);
        Deposit anchor();
        PlanetModel.Sample column(int x,int z);
        Geology.Province province(int x,int z);
        Channel channel(int x,int z);
        default boolean gravel(BlockState bed) {return DepositBlocks.gravel(bed);}
    }

    record Network(PlanetModel model,Deposits deposits) implements River {
        public PlanetConfig config() {return model.config;}
        public Deposit[] tile(int tx,int tz) {return deposits.tile(tx,tz);}
        public Deposit anchor() {return deposits.guaranteed(Ore.JADE);}
        public PlanetModel.Sample column(int x,int z) {return model.column(x,z);}
        public Geology.Province province(int x,int z) {return model.geology.at(x+.5,z+.5);}
        public Channel channel(int x,int z) {
            long owner=model.channelOwner(x,z);
            if(owner==ChannelLayer.NO_OWNER||RiverFeatures.isRill(owner)) return null;
            var r=RiverMargins.reach(model,x,z);
            if(r==null||r.from()!=ChannelLayer.reachOf(owner)||model.drainage.closed(r.from())) return null;
            return new Channel(r.from(),r.t(),model.drainage.downstream(r.from()));
        }
    }

    // DepositBlocks.lay already read the tiles within 420 blocks. Here a 16+2*130
    // square intersects at most four of them. No host-cell census or upstream tile walk.
    static void scatter(River river,int minX,int minZ,DepositBlocks.Top top,DepositBlocks.Store store) {
        var hit=find(river,minX,minZ,top,store);
        if(hit!=null) store.set(hit.x,hit.y,hit.z,OreFloatBlock.of(Ore.JADE).defaultBlockState()
                .setValue(OreFloatBlock.WATERLOGGED,true).setValue(OreFloatBlock.PIECES,hit.pieces));
    }

    static Landing find(River river,int minX,int minZ,DepositBlocks.Top top,DepositBlocks.Store store) {
        int pad=RANGE+2;
        for(int tz=Math.floorDiv(minZ-pad,Deposits.TILE);tz<=Math.floorDiv(minZ+15+pad,Deposits.TILE);tz++)
            for(int tx=Math.floorDiv(minX-pad,Deposits.TILE);tx<=Math.floorDiv(minX+15+pad,Deposits.TILE);tx++)
                for(var d:river.tile(tx,tz))
                    if(d.type==Type.SERPENTINE_JADE) {
                        var hit=tryPod(river,d,minX,minZ,top,store);
                        if(hit!=null) return hit;
                    }
        var a=river.anchor();
        if(a==null) return null;
        if(river.config().topology()==PlanetConfig.Topology.WRAPPED) {
            int side=river.config().side();
            int dx=side*(int)Math.round((minX+8-a.x)/side),dz=side*(int)Math.round((minZ+8-a.z)/side);
            if(Math.abs(minX+8-a.x-dx)>RANGE+11||Math.abs(minZ+8-a.z-dz)>RANGE+11) return null;
            if(dx!=0||dz!=0) a=a.shifted(dx,dz);
        }
        return tryPod(river,a,minX,minZ,top,store);
    }

    static int face(PlanetConfig c,int x,int z) {
        int half=c.side()/2;
        return switch(c.topology()) {
            case BOUNDED -> x>=-half&&x<half&&z>=-half&&z<half?0:-1;
            case CUBE -> CubeAtlas.faceAt(c.side(),x+.5,z+.5);
            case WRAPPED -> 0;
        };
    }

    // One ore voxel, its own host and its own bank. Nearby gangue, deep pods,
    // distant uplands and lake floors cannot supply the cobble.
    static Source source(River river,Deposit d) {
        if(d.type!=Type.SERPENTINE_JADE) return null;
        int sea=river.config().seaLevel();
        for(int i=0;i<DX.length;i++) {
            int x=(int)Math.floor(d.x)+DX[i],z=(int)Math.floor(d.z)+DZ[i];
            if(face(river.config(),x,z)<0) continue;
            if(!d.promoted&&!d.type.hosts.contains(river.province(x,z))) continue;
            var s=river.column(x,z);
            if(Double.isFinite(s.water())||!(s.channelDistance()<=3)||!(s.riverWater()>sea+1)) continue;
            int ground=s.top(sea);
            if(!(ground>=s.riverWater())) continue;
            int low=Math.max(Math.max(d.minY,Deposits.FLOOR),ground-SurfaceProspecting.LIMIT);
            for(int y=Math.min(ground-1,d.maxY);y>=low;y--) {
                if(d.part(x,y,z)!=Part.ORE) continue;
                var reach=river.channel(x,z);
                if(reach!=null) return new Source(x,z,ground,s.riverWater(),reach);
                break;
            }
        }
        return null;
    }

    private static Landing tryPod(River river,Deposit d,int minX,int minZ,DepositBlocks.Top top,DepositBlocks.Store store) {
        int cx=(int)Math.floor(d.x),cz=(int)Math.floor(d.z);
        if(Math.abs(cx-minX-8)>RANGE+10||Math.abs(cz-minZ-8)>RANGE+10) return null;
        var source=source(river,d);
        if(source==null) return null;
        // Odd stride permutes the 256 columns. Body-relative salt repeats at the wrap.
        long key=Noise.mix(d.seed^SALT^(minX-cx)*0x9E3779B97F4A7C15L^(minZ-cz)*0x85157AF5D66D8415L);
        int step=(int)(key>>>32)|1;
        var config=river.config();
        for(int k=0;k<TRIES;k++) {
            int i=((int)key+k*step)&255,x=minX+(i&15),z=minZ+(i>>4);
            int dx=x-source.x,dz=z-source.z,r2=dx*dx+dz*dz;
            if(r2>RANGE*RANGE||face(config,x,z)!=face(config,source.x,source.z)) continue;
            int y=top.at(x,z);
            if(y<config.seaLevel()||source.ground<=y+1) continue;
            var water=store.get(x,y+1,z);
            if(!water.is(Blocks.WATER)||!water.getFluidState().isSourceOfType(Fluids.WATER)
                    ||!store.get(x,y+2,z).isAir()) continue;
            var bed=store.get(x,y,z);
            if(!bed.is(Blocks.COBBLESTONE)&&!river.gravel(bed)) continue;
            var s=river.column(x,z);
            if(!PlacerGold.wet(config.seaLevel(),s)||!(s.riverWater()<=source.water)||Math.floor(s.water())!=y+1
                    ||Double.isFinite(s.fallingWater())||!source.channel.supplies(river.channel(x,z))) continue;
            int pieces=r2<=48*48?2:1;
            return new Landing(x,y+1,z,pieces);
        }
        return null;
    }
}
