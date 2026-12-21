package org.realisticworldgen.fabric;

import io.netty.buffer.Unpooled;
import net.minecraft.core.RegistryAccess;
import net.minecraft.network.RegistryFriendlyByteBuf;
import org.junit.jupiter.api.Test;
import org.realisticworldgen.atlas.AtlasReveal;
import org.realisticworldgen.atlas.AtlasSample;

import java.util.HashMap;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ForkJoinPool;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.*;

class AtlasCloseTests {
    private final UUID owner=new UUID(1,2),other=new UUID(3,4);
    private final ConcurrentHashMap<UUID,AtlasService.ViewTask> running=new ConcurrentHashMap<>();
    private final HashMap<UUID,AtlasService.Delivery> queued=new HashMap<>();

    private static AtlasService.Delivery delivery(int token) {
        var view=new AtlasPackets.View(token,"minecraft:overworld",16384,63,0,false,false,0,
                0,0,0,0,false,0,true,List.of());
        return new AtlasService.Delivery(null,view);
    }

    @Test void closePayloadCarriesOnlyTheRequestToken() {
        var buffer=new RegistryFriendlyByteBuf(Unpooled.buffer(),RegistryAccess.EMPTY);
        try {
            var close=new AtlasPackets.Cancel(143736);
            AtlasPackets.Cancel.CODEC.encode(buffer,close);
            assertEquals(4,buffer.readableBytes());
            assertEquals(close,AtlasPackets.Cancel.CODEC.decode(buffer));
            assertEquals(0,buffer.readableBytes());
        } finally {buffer.release();}
    }

    @Test void lateOrRepeatedCloseCannotRemoveNewerPagesOrAnotherPlayersSurvey() {
        var live=delivery(18);
        var neighbor=delivery(17);
        queued.put(owner,live);
        queued.put(other,neighbor);
        AtlasService.closeSurvey(owner,17,running,queued);
        assertSame(live,queued.get(owner));
        AtlasService.closeSurvey(owner,18,running,queued);
        AtlasService.closeSurvey(owner,18,running,queued);
        assertFalse(queued.containsKey(owner));
        assertSame(neighbor,queued.get(other));
    }

    @Test void stopDuringRevealPreventsAnotherSampleAndPublishesNoPartialView() {
        var task=new AtlasService.ViewTask(8);
        var neighbor=new AtlasService.ViewTask(8);
        running.put(owner,task);
        running.put(other,neighbor);
        AtlasService.closeSurvey(owner,7,running,queued);
        assertSame(task,running.get(owner));
        var calls=new AtomicInteger();
        try(var pool=new ForkJoinPool(1)) {
            assertNull(pool.submit(()->task.window(List.of(),AtlasReveal.everything(),1024,0,8180,8180,true,(x,z)->{
                if(calls.incrementAndGet()==17) AtlasService.closeSurvey(owner,8,running,queued);
                return new AtlasSample(x,z,64,63,0,0,"minecraft:plains",0,0,0,0,0,0,0,0,0,0,0);
            })).join());
        }
        assertEquals(17,calls.get());
        assertFalse(running.containsKey(owner));
        assertSame(neighbor,running.get(other));
        assertEquals(List.of(),neighbor.window(List.of(),new AtlasReveal(),1024,0,0,0,(x,z)->fail()));
    }
}
