package org.realisticworldgen.fabric;

import io.netty.buffer.Unpooled;
import net.minecraft.core.RegistryAccess;
import net.minecraft.network.RegistryFriendlyByteBuf;
import org.junit.jupiter.api.Test;
import org.realisticworldgen.fabric.AtmospherePackets.MotionWindow;
import org.realisticworldgen.fabric.AtmospherePackets.Window;
import org.realisticworldgen.planet.atmosphere.AtmosMotion;
import org.realisticworldgen.planet.atmosphere.WindowCodec;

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

    @Test void onlyValidServerRulesAreAccepted() {
        var window = new Window(new byte[WindowCodec.HEADER_BYTES]);
        for (int speed : new int[]{-1, 0, 4, 301, 65535}) {
            assertThrows(IllegalArgumentException.class, () -> new MotionWindow(speed, window));
        }
        assertThrows(IllegalArgumentException.class, () -> new MotionWindow(100, null));
    }
}
