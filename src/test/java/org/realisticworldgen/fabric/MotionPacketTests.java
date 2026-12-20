package org.realisticworldgen.fabric;

import io.netty.buffer.Unpooled;
import net.minecraft.core.RegistryAccess;
import net.minecraft.network.RegistryFriendlyByteBuf;
import org.junit.jupiter.api.Test;
import org.realisticworldgen.fabric.AtmospherePackets.MotionWindow;
import org.realisticworldgen.fabric.AtmospherePackets.Window;
import org.realisticworldgen.planet.atmosphere.AtmosMotion;
import org.realisticworldgen.planet.atmosphere.WindowCodec;
import org.realisticworldgen.planet.atmosphere.VortexRec;
import org.realisticworldgen.planet.atmosphere.VortexView;
import org.realisticworldgen.planet.atmosphere.WeatherSampler;
import org.realisticworldgen.fabric.AtmospherePackets.WindWindow;

import java.nio.ByteBuffer;
import java.util.ArrayList;

import static org.junit.jupiter.api.Assertions.*;

class MotionPacketTests {
    @Test void everySpeedRoundTripsWithoutChangingTheLegacyPayload() {
        byte[] bytes = new byte[WindowCodec.HEADER_BYTES + 256];
        bytes[bytes.length - 1] = 37;
        var window = new Window(bytes);
        assertSame(window, AtmospherePackets.forPeer(window, false, .05));
        assertNotEquals(Window.TYPE, MotionWindow.TYPE);
        var buf = new RegistryFriendlyByteBuf(Unpooled.buffer(), RegistryAccess.EMPTY);
        try {
            Window.CODEC.encode(buf, window);
            byte[] legacy = new byte[buf.readableBytes()];
            buf.readBytes(legacy);
            for (int percent = 5; percent <= 300; percent++) {
                buf.clear();
                var packet = (MotionWindow) AtmospherePackets.forPeer(window, true, AtmosMotion.fromPercent(percent));
                MotionWindow.CODEC.encode(buf, packet);
                assertEquals(legacy.length + 2, buf.readableBytes());
                byte[] tail = new byte[legacy.length];
                buf.getBytes(2, tail);
                assertArrayEquals(legacy, tail);
                var decoded = MotionWindow.CODEC.decode(buf);
                assertEquals(percent, decoded.percent());
                assertArrayEquals(bytes, decoded.window().data());
                assertFalse(buf.isReadable());
            }
        } finally {
            buf.release();
        }
    }

    @Test void exactWindIsOnlySentToCapablePeersAndSurvivesTheNetworkCodec() {
        int n = WindowCodec.size(false, 0, 0, 1);
        var b = ByteBuffer.allocate(n + 16);
        b.put(0, (byte) WindowCodec.VERSION).put(WindowCodec.VORTEX_COUNT_OFFSET, (byte) 1);
        b.putLong(6, 847).putLong(14, 1);
        b.putShort(30, (short) 32).putShort(32, (short) 32).putDouble(34, 512);
        b.putLong(50, 100).putLong(58, 100).putFloat(66, 1);
        b.position(n - VortexRec.BYTES);
        new VortexRec(7, VortexRec.KIND_TORNADO, 1, 0, 0, 127, 0, 100, 960, 0,
                52, 0, 300, 2700, 1800, 61, 17, 0).write(b);
        b.putDouble(15).putDouble(0);
        var decoded = WindowCodec.decodeWind(b.array(), 3);
        var f = decoded.near();
        var clock = decoded.clock();
        assertInstanceOf(Window.class, AtmospherePackets.windowForPeer(f, f, null, clock, false, false));
        assertInstanceOf(MotionWindow.class, AtmospherePackets.windowForPeer(f, f, null, clock, true, false));
        var packet = assertInstanceOf(WindWindow.class,
                AtmospherePackets.windowForPeer(f, f, null, clock, true, true));
        var buf = new RegistryFriendlyByteBuf(Unpooled.buffer(), RegistryAccess.EMPTY);
        try {
            WindWindow.CODEC.encode(buf, packet);
            var received = WindWindow.CODEC.decode(buf).decode().near();
            assertFalse(buf.isReadable());
            var views = new ArrayList<VortexView>();
            WeatherSampler.vortices(received, received, 0, 0, 1000, 100, views);
            assertEquals(15, views.getFirst().carryX);
            assertEquals(45, views.getFirst().vx);
        } finally {
            buf.release();
        }
    }

    @Test void onlyValidServerRulesAreAccepted() {
        var window = new Window(new byte[WindowCodec.HEADER_BYTES]);
        for (int speed : new int[]{-1, 0, 4, 301, 65535}) {
            assertThrows(IllegalArgumentException.class, () -> new MotionWindow(speed, window));
        }
        assertThrows(IllegalArgumentException.class, () -> new MotionWindow(100, null));
    }
}
