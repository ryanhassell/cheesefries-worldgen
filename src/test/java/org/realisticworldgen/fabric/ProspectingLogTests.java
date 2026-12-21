package org.realisticworldgen.fabric;

import com.mojang.serialization.JsonOps;
import io.netty.buffer.Unpooled;
import java.util.ArrayList;
import java.util.List;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.world.item.ItemStack;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.realisticworldgen.fabric.ProspectingLog.Site;
import org.realisticworldgen.planet.Deposits.Ore;
import static org.junit.jupiter.api.Assertions.*;

class ProspectingLogTests {
    private static final String WORLD="minecraft:overworld";
    @BeforeAll static void setup() {ProspectorTests.setup();}

    @Test void aVeinMakesOnePinButOtherMineralsAndDimensionsRemainSeparate() {
        var origin=new Site("copper",WORLD,-920,124);
        var log=ProspectingLog.EMPTY.discover(origin);
        assertSame(log,log.discover(new Site("copper",WORLD,-856,124)));
        assertSame(log,log.discover(new Site("copper",WORLD,-900,160)));
        var next=log.discover(new Site("copper",WORLD,-856,125))
                .discover(new Site("tin",WORLD,-920,124))
                .discover(new Site("copper","minecraft:the_nether",-920,124));
        assertEquals(4,next.sites().size());
        assertEquals(origin,next.sites().getFirst());
        assertEquals(List.of(origin),log.sites());
        assertTrue(ProspectingLog.EMPTY.sites().isEmpty());
    }

    @Test void aFullBookKeepsTheNewestSeparateDistrictAndNeverMovesANearbyPin() {
        var log=ProspectingLog.EMPTY;
        for(int i=0;i<=ProspectingLog.LIMIT;i++) log=log.discover(new Site("gold",WORLD,i*100,-300));
        assertEquals(ProspectingLog.LIMIT,log.sites().size());
        assertEquals(100,log.sites().getFirst().x());
        assertEquals(ProspectingLog.LIMIT*100,log.sites().getLast().x());
        assertSame(log,log.discover(new Site("gold",WORLD,110,-302)));
        assertThrows(UnsupportedOperationException.class,log.sites()::clear);
    }

    @Test void allOreIdsSurvivePlayerSaveAndPrivateWireFormat() {
        var log=ProspectingLog.EMPTY;
        for(var ore:Ore.values()) log=log.discover(new Site(ore.id(),WORLD,-221,321));
        assertEquals(Ore.values().length,log.sites().size());
        var data=ProspectingLog.CODEC.encodeStart(JsonOps.INSTANCE,log).getOrThrow();
        assertEquals(log,ProspectingLog.CODEC.parse(JsonOps.INSTANCE,data).getOrThrow());
        var buf=new FriendlyByteBuf(Unpooled.buffer());
        try {
            ProspectingLog.STREAM.encode(buf,log);
            assertEquals(log,ProspectingLog.STREAM.decode(buf));
            assertEquals(0,buf.readableBytes());
            buf.writeVarInt(ProspectingLog.LIMIT+1);
            assertThrows(IllegalArgumentException.class,()->ProspectingLog.STREAM.decode(buf));
        } finally {buf.release();}
        assertThrows(IllegalArgumentException.class,()->new Site("prospect/iron",WORLD,1,2));
    }

    @Test void buyingAChartOrRecheckingUncertainGroundCannotAddAPin() {
        var field=new SurveyNotesTests.Field();
        var confirmed=new ArrayList<SurveyTable.Sample>();
        var p=field.x;
        var lead=SurveyTable.lead(field.map);
        assertNotNull(lead);
        SurveyTable.read(p.east(65),lead,field.paper,(x,z)->fail(),()->fail(),ItemStack.EMPTY,confirmed::add);
        SurveyTable.read(p,lead,field.paper,(x,z)->null,()->fail(),ItemStack.EMPTY,confirmed::add);
        field.record(12);
        SurveyTable.read(p,lead,field.paper,(x,z)->field.column,()->List.of(),field.map,confirmed::add);
        assertTrue(SurveyNotes.read(field.map,lead).uncertain());
        assertTrue(confirmed.isEmpty());
    }
}
