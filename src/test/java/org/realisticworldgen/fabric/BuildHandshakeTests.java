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

    @Test void preLandspoutClientsAreRefused() {
        assertEquals(3, BuildHandshake.PROTOCOL);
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
}
