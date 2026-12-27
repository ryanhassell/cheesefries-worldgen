package org.realisticworldgen.fabric;

import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import org.realisticworldgen.planet.Deposit;
import org.realisticworldgen.planet.Deposits;
import org.realisticworldgen.planet.Geology;
import org.realisticworldgen.planet.Noise;
import org.realisticworldgen.planet.PlanetConfig;
import org.realisticworldgen.planet.PlanetModel;
import org.realisticworldgen.planet.Sands;
import org.realisticworldgen.planet.Sediment;
import org.realisticworldgen.planet.Shores;

/** Finite beach washes. Quartz pebbles have their own stock and never attest to a garnet source. */
final class BeachGarnet {
    private BeachGarnet() {}
    static final String KEY="message."+RealisticWorldgen.ID+".beach_garnet.";
    enum Wash {
        FRESH,WORKED,CLEAR,BANDED,PICKED_OVER;
        ItemStack find() {
            return switch(this) {
                case FRESH -> new ItemStack(NewOreItems.GARNET);
                case CLEAR -> new ItemStack(CavePurposeContent.ROCK_CRYSTAL_SHARD);
                case BANDED -> new ItemStack(CavePurposeContent.BANDED_AGATE);
                case WORKED,PICKED_OVER -> ItemStack.EMPTY;
            };
        }
        Component line() {
            return Component.translatable(switch(this) {
                case FRESH -> KEY+"find";
                case WORKED -> KEY+"worked";
                case CLEAR -> "message.realistic_worldgen.beach_pebbles.clear";
                case BANDED -> "message.realistic_worldgen.beach_pebbles.banded";
                case PICKED_OVER -> "message.realistic_worldgen.beach_pebbles.worked";
            });
        }
    }

    /** Called only on completion of a quiet, ordinary pan. Never overwrite the lens comparison. */
    static Wash wash(ServerLevel level,ServerPlayer player,PlanetModel model,BlockPos pos,BlockState state,ItemStack tool) {
        int sea=model.config.seaLevel(),y=pos.getY();
        boolean pebbles=state.is(WorldgenContent.QUARTZ_PEBBLE_SAND);
        if((!pebbles&&!state.is(Blocks.SAND))||y<sea-2||y>=sea||level.dimension()!=Level.OVERWORLD
                ||player.isSpectator()||player.isCreative()||!player.mayBuild()
                ||PlatinumCheck.testing(tool,player.getOffhandItem(),player.isShiftKeyDown())
                ||!level.mayInteract(player,pos)) return null;
        int x=pos.getX(),z=pos.getZ();
        var chunk=level.getChunkSource().getChunkNow(x>>4,z>>4);
        if(chunk==null||MineralDiscoveries.wasPlaced(chunk,pos.asLong())) return null;
        int cell=pocket(model,x,y,z,pebbles);
        return cell<0?null:claim(GoldPanStockService.data(level),model.seed,cell,pebbles);
    }

    // One find per coastal cell for the whole world, independent of the river draws and gear.
    static Wash claim(GoldPanSavedData stock,long seed,int cell,boolean pebbles) {
        if(!pebbles) return stock.takeBeachGarnet(cell)?Wash.FRESH:Wash.WORKED;
        if(!stock.takeBeachPebble(cell)) return Wash.PICKED_OVER;
        return Noise.unit(seed^0x41A7E5L^cell)<1.0/3?Wash.BANDED:Wash.CLEAR;
    }

    /** Require the model's own shallow, sandy sea floor. Only use the existing deposit model.
     * A 512-block square touches at most four cached deposit tiles. No remote blocks or chunks. */
    static int pocket(PlanetModel m,int x,int y,int z) {
        return pocket(m,x,y,z,false);
    }

    static int pocket(PlanetModel m,int x,int y,int z,boolean pebbles) {
        int sea=m.config.seaLevel(),half=m.config.side()/2;
        if(y<sea-2||y>=sea||m.config.topology()==PlanetConfig.Topology.BOUNDED
                &&(x< -half||z< -half||x>=half||z>=half)) return -1;
        var s=m.column(x,z);
        if(!Shores.sea(s,sea)||s.water()!=sea||s.top(sea)!=y||s.channelDistance()<=1.30
                ||Shores.sediment(m,x,z,s)!=Sediment.SAND) return -1;
        int cell=m.grid.cellAt(x,z);
        // Match the original wave-sorted surface even in a save predating placement exclusions.
        if(pebbles) {
            var sands=m.derived(Sands.class);
            return sands!=null&&GroundCover.sand(sands,sea,x,z,s)==Sands.Kind.PEBBLE?cell:-1;
        }
        var deposits=m.derived(Deposits.class);
        if(deposits==null) return -1;
        for(var body:deposits.centred(x-256,z-256,x+255,z+255))
            if(feeds(m,body,cell)) return cell;
        return -1;
    }

    /** Sands routes terrestrial grains to the last dry cell, then spreads them alongshore.
     * Restrict the heavy fraction to short rivers and the immediate mouth. In particular,
     * Deposits.placer(GARNET) is a diamond tracer and must never be used for this beach. */
    static boolean feeds(PlanetModel m,Deposit body,int shore) {
        if(body.type!=Deposits.Type.SCHIST_GARNET) return false;
        var g=m.grid;
        int head=g.cellAt(body.x,body.z);
        if(m.geology.province(head)!=Geology.Province.METAMORPHIC) return false;
        int sea=m.config.seaLevel();
        var d=m.drainage;
        int land=head;
        for(int n=0;n<6;n++) {
            if(m.height(land)<=sea||d.closed(land)) return false;
            int next=d.downstream(land);
            if(next<0) return false;
            if(m.height(next)<=sea) {
                if(d.downstream(next)>=0||d.accumulation(land)<5/m.config.riverDensity()) return false;
                if(shore==land||shore==next) return true;
                // The adjoining surf may also catch a streak, never a different inland drainage.
                if(d.downstream(shore)>=0&&d.basin(shore)!=next) return false;
                for(int dz=-1;dz<=1;dz++) for(int dx=-1;dx<=1;dx++)
                    if(g.neighbor(land,dx,dz)==shore) return true;
                return false;
            }
            land=next;
        }
        return false;
    }
}
