package org.realisticworldgen.fabric;

import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.minecraft.server.level.ServerPlayer;
import java.util.HashSet;
import java.util.Set;
import java.util.UUID;

/** R210. The air of an ice cave. The trap holds winter air below freezing all year, and a visitor feels it: frost creeps in at
 *  the edge of the screen as it does in powder snow, but stops short of freezing solid, since this is cold air to stand in,
 *  not snow to be buried in, so it never hurts. Vanilla's own rules decide who feels it: a player who can freeze (not creative
 *  or spectator, and not wearing leather, which vanilla lets keep the cold out) and the frost fades by vanilla's own thaw once
 *  they leave. One biome lookup a player every ten ticks; a tick adds to the frost only for players found in the biome. */
public final class IceCaveChill {
    private IceCaveChill() {}
    /** The share of vanilla's ticks to freeze that the chill holds a player at: the frost overlay's opacity. */
    public static final float CHILL=.55F;
    /** Ticks of frost added a tick in the biome: more than vanilla's thaw of two, so the frost builds over a few seconds. */
    static final int ADDED=3;
    /** The frost a tick adds to a player at {@code frozen} ticks of frost who needs {@code required} to freeze: up to the chill's
     *  share and never to freezing solid. */
    public static int chilled(int frozen,int required,boolean inside,boolean canFreeze) {
        if(!inside||!canFreeze) return frozen;
        int cap=Math.min(required-1,Math.round(required*CHILL));
        return frozen>=cap?frozen:Math.min(cap,frozen+ADDED);
    }
    public static void register() {
        Set<UUID> inside=new HashSet<>();
        ServerTickEvents.END_SERVER_TICK.register(server->{
            boolean look=server.getTickCount()%10==0;
            if(look) inside.clear();
            for(ServerPlayer player:server.getPlayerList().getPlayers()) {
                if(look&&player.isAlive()&&player.level().getBiome(player.blockPosition()).is(WorldgenContent.ICE_CAVES_BIOME)) inside.add(player.getUUID());
                if(!inside.contains(player.getUUID())) continue;
                int now=player.getTicksFrozen(),next=chilled(now,player.getTicksRequiredToFreeze(),true,player.canFreeze());
                if(next!=now) player.setTicksFrozen(next);
            }
        });
    }
}
