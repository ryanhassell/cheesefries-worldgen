package org.realisticworldgen.fabric;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceKey;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.storage.loot.LootTable;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.realisticworldgen.planet.Deposit;
import org.realisticworldgen.planet.Deposits;
import org.realisticworldgen.planet.Geology;
import org.realisticworldgen.planet.RiverCurrents.Flow;
import org.realisticworldgen.planet.RiverFlowChunk;

import static org.junit.jupiter.api.Assertions.*;

/** Small 847, r161, reach 21472. Measured step-pool turn at the west chunk edge.
 *  This compact slice retains heights, flow and material roles. Stone and iron ore
 *  stand for shale and shale iron so the test needs only the vanilla bootstrap. */
class OchreBarTests {
    @BeforeAll static void setup() { ProspectorTests.setup(); }

    private static final int X=6176, Z=-2864;
    private static final BlockPos SOURCE=new BlockPos(6177,89,-2850);
    private static final BlockPos HEAD=new BlockPos(6176,91,-2853), TIP=HEAD.north();

    private static final class Bar implements DepositBlocks.Store {
        final Flow[] flows=new Flow[256];
        final List<BlockPos> writes=new ArrayList<>();
        boolean retained=true, edge=true;

        Bar() {
            Arrays.fill(flows,Flow.NONE);
            // x, z, first water Y, reach parameter, direction and base speed.
            at(6177,-2850,92,.009275623,-.33197909,-.94328675,.03756901);
            at(6177,-2851,92,.017888471,-.33074825,-.94371903,.02911478);
            at(6176,-2851,91,.025838545,-.32939159,-.94419340,.04213138);
            at(6176,-2852,92,.034451394,-.33030679,-.94387363,.03865473);
            at(6176,-2853,92,.043064242,-.33529671,-.94211258,.03406783);
            at(6176,-2854,92,.051677091,-.33978757,-.94050221,.03189044);
            at(6176,-2855,92,.060289939,-.34388575,-.93901150,.02145640);
        }
        int index(int x,int z) {
            assertTrue(x>=X&&x<X+16&&z>=Z&&z<Z+16,"left own chunk");
            return (z-Z)*16+x-X;
        }
        void at(int x,int z,int from,double t,double dx,double dz,double speed) {
            flows[index(x,z)]=new Flow(21472,21472,t,dx,dz,0,0,-1,speed,from,92);
        }
        int top(int x,int z) {return flows[index(x,z)].minY()-1;}
        @Override public BlockState get(int x,int y,int z) {
            var f=flows[index(x,z)];
            var p=new BlockPos(x,y,z);
            if(retained&&SOURCE.equals(p)) return Blocks.IRON_ORE.defaultBlockState();
            if(writes.contains(p)) return Blocks.RED_SAND.defaultBlockState();
            if(f.containsY(y)) return Blocks.WATER.defaultBlockState();
            if(f.present()&&y==top(x,z)&&!(x==X&&(z==-2851||z==-2852))&&(edge||z!=-2855))
                return Blocks.SAND.defaultBlockState();
            return Blocks.STONE.defaultBlockState();
        }
        @Override public void set(int x,int y,int z,BlockState s) {
            assertTrue(get(x,y,z).is(Blocks.SAND)&&s.is(Blocks.RED_SAND));
            writes.add(new BlockPos(x,y,z));
        }
        @Override public void brushable(int x,int y,int z,long seed,ResourceKey<LootTable> table) {fail("new loot");}
        void paint() {
            var stain=new OchreStreams();
            stain.remember(index(SOURCE.getX(),SOURCE.getZ()),2,Blocks.IRON_ORE.defaultBlockState());
            assertEquals(stain.paint(X,Z,this::top,this,(x,z)->flows[index(x,z)]),writes.size());
        }
    }

    @Test void shortRunStartsAfterShaleStepAndOnlyTheExposedEndReads() {
        var crust=new Deposit(Deposits.Type.IRON_CRUST,2267953575170423816L,
                6200.7567920431175,-2853.6934266751855,88.74640207399234,26.23831633941178,
                43.11754562676518,2.0514521249303987,.9517928202015825,.0016811862747711272,
                .0006581964829003884,0,0,false,false,Geology.Province.SEDIMENTARY);
        assertEquals(Deposits.Part.ORE,crust.part(SOURCE.getX(),SOURCE.getY(),SOURCE.getZ()));
        var bar=new Bar();
        bar.paint();
        assertEquals(List.of(HEAD,TIP),bar.writes);
        var current=RiverFlowChunk.of(X>>4,Z>>4,7,bar.flows);
        var empty=Component.translatable("message.realistic_worldgen.gold_pan.none");
        assertSame(empty,OchreStreams.read(HEAD,bar::get,()->fail("no pale edge here"),empty));
        assertEquals(Component.translatable(OchreStreams.KEY,empty,Component.translatable(SalmonReading.KEY+"south")),
                OchreStreams.read(TIP,bar::get,()->current.sample(bar.index(TIP.getX(),TIP.getZ()),1),empty));
    }

    @Test void removingEitherTheSourceOrTheOnlyPaleEdgeSuppressesTheEntireRun() {
        var masked=new Bar();
        masked.retained=false;
        masked.paint();
        assertTrue(masked.writes.isEmpty());
        var enclosed=new Bar();
        enclosed.edge=false;
        enclosed.paint();
        assertTrue(enclosed.writes.isEmpty());
    }
}
