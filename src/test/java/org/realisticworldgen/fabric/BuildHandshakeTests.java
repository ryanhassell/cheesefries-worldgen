package org.realisticworldgen.fabric;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

/** SV-23: the handshake comparison. */
final class BuildHandshakeTests {
    static final BuildHandshake.Info SERVER=new BuildHandshake.Info("0.1.0",30000,BuildHandshake.PROTOCOL);

    @Test void equalBuildsAreAccepted() {
        assertNull(BuildHandshake.refusal(SERVER,new BuildHandshake.Info("0.1.0",30000,BuildHandshake.PROTOCOL)));
    }

    @Test void aDifferentStateCountIsRefusedWithAReadableMessage() {
        var message=BuildHandshake.refusal(SERVER,new BuildHandshake.Info("0.1.0",29216,BuildHandshake.PROTOCOL));
        assertNotNull(message);assertTrue(message.contains("30000")&&message.contains("29216")&&message.contains("same Realistic Worldgen build"),message);
    }

    @Test void aDifferentVersionIsRefused() {
        assertNotNull(BuildHandshake.refusal(SERVER,new BuildHandshake.Info("0.2.0",30000,BuildHandshake.PROTOCOL)));
    }

    /** The protocol must still match when the version and block-state count are identical. */
    @Test void aDifferentProtocolAloneIsRefused() {
        var message=BuildHandshake.refusal(SERVER,new BuildHandshake.Info("0.1.0",30000,BuildHandshake.PROTOCOL+1));
        assertNotNull(message);assertTrue(message.contains("protocol"),message);
    }

    @Test void olderStateLayoutsAreRefused() {
        assertEquals(11, BuildHandshake.PROTOCOL);
        assertNotNull(BuildHandshake.refusal(SERVER, new BuildHandshake.Info("0.1.0", 30000, 10)));
        assertNotNull(BuildHandshake.refusal(SERVER, new BuildHandshake.Info("0.1.0", 30000, 9)));
        assertNotNull(BuildHandshake.refusal(SERVER, new BuildHandshake.Info("0.1.0", 30000, 8)));
        assertNotNull(BuildHandshake.refusal(SERVER, new BuildHandshake.Info("0.1.0", 30000, 7)));
        assertNotNull(BuildHandshake.refusal(SERVER, new BuildHandshake.Info("0.1.0", 30000, 6)));
        assertNotNull(BuildHandshake.refusal(SERVER, new BuildHandshake.Info("0.1.0", 30000, 5)));
        assertNotNull(BuildHandshake.refusal(SERVER, new BuildHandshake.Info("0.1.0", 30000, 4)));
        assertNotNull(BuildHandshake.refusal(SERVER, new BuildHandshake.Info("0.1.0", 30000, 2)));
    }

    @Test void bothSidesGiveTheSameVerdict() {
        var client=new BuildHandshake.Info("0.1.0",1,BuildHandshake.PROTOCOL);
        assertEquals(BuildHandshake.refusal(SERVER,client)==null,BuildHandshake.refusal(client,SERVER)==null);
    }

    @Test void infoSurvivesTheWireCodec() {
        var buf=new net.minecraft.network.FriendlyByteBuf(io.netty.buffer.Unpooled.buffer());
        BuildHandshake.Info.CODEC.encode(buf,SERVER);
        assertEquals(SERVER,BuildHandshake.Info.CODEC.decode(buf));
        var hello=new net.minecraft.network.FriendlyByteBuf(io.netty.buffer.Unpooled.buffer());
        BuildHandshake.Hello.CODEC.encode(hello,new BuildHandshake.Hello(SERVER));
        assertEquals(SERVER,BuildHandshake.Hello.CODEC.decode(hello).info());
    }

    @Test void compareAllFourBuildsIncludingOptionalPatchVersions() {
        var versions=new java.util.HashMap<>(java.util.Map.of("cheesefries_core","0.10.0","cheesefries_worldgen","0.11.1",
                "cheesefries_biomes","0.4.1","cheesefries_mobs","0.54.1"));
        var original=BuildHandshake.versions(versions::get);
        assertTrue(original.contains("mobs=0.54.1"));
        for(var key:java.util.List.copyOf(versions.keySet())) {
            String before=versions.put(key,"0.1.0");
            assertNotEquals(original,BuildHandshake.versions(versions::get));
            versions.remove(key);
            assertNotEquals(original,BuildHandshake.versions(versions::get));
            versions.put(key,before);
        }
        versions.put("cheesefries_mobs","rc-"+"x".repeat(80));
        var longBuild=BuildHandshake.versions(versions::get);
        assertEquals(64,longBuild.length());
        versions.put("cheesefries_mobs","rc-"+"x".repeat(80)+"1");
        assertNotEquals(longBuild,BuildHandshake.versions(versions::get));
    }
}
