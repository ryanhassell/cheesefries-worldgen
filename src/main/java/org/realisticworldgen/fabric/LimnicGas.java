package org.realisticworldgen.fabric;

import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.Identifier;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.LevelReader;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.levelgen.Heightmap;
import org.realisticworldgen.planet.LimnicLakes;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

/** R269 and R376. The heavy gas itself: the one place that answers "is there carbon dioxide over this column, and how
 *  high does it stand", for everything that needs to know.
 *
 *  <h2>The one field</h2>
 *  There is exactly one gas surface in this mod and it is {@link LimnicLakes#surface}: an elevation per column,
 *  computed from the model. Everything reads it, at one of two resolutions, and the coarse one is deliberately the
 *  GENEROUS one:
 *  <ul>
 *  <li>THE HARM, below, reads it exactly, through the chunk generator's own model. A player is hurt only where the
 *      model says the gas really is.</li>
 *  <li>THE BIOME reads it per quart ({@code LimnicLakes.claims}), from the quart's BOTTOM, so the biome covers the
 *      gas and up to three blocks more of the air over it.</li>
 *  <li>THE HAZE — the client effect R376 asks for — reads the BIOME, through {@link #hazeTop} below, because the
 *      client has no planet model and must never be sent one. So the haze is drawn over a region that can only ever
 *      be LARGER than the harmful one, never smaller. That direction is the whole point: a player may see the layer
 *      a little before they can be hurt by it, and can never be hurt by air that was not drawn.</li>
 *  </ul>
 *
 *  <h2>What it does to a player</h2>
 *  Not poison, not instant, and not a hidden roll. Below the surface there is no oxygen, so the player's own air
 *  runs out exactly as it does under water: {@link #DRAIN} taken a tick against vanilla's four a tick of recovery,
 *  so the bubble bar empties over about {@link #SECONDS} seconds of standing in it and only then does drowning damage
 *  begin. A quarter of a minute of a bar visibly emptying, over ground that is bare and silent and has a haze lying
 *  on it, is the warning R269 asks for; one step back up the slope stops it, and vanilla's own recovery then refills
 *  the bar four times as fast as the gas emptied it.
 *
 *  Read at the player's EYES, so a player wading the shallow edge is not touched at all and a player who crouches
 *  into a deep part is. Creative and spectator players are not touched, as they are not by drowning. */
public final class LimnicGas {
    private LimnicGas() {}
    /** The gas ground's biome: the region the haze is drawn over and the region that spawns nothing. */
    public static final ResourceKey<Biome> LIMNIC_GAS_BIOME=ResourceKey.create(Registries.BIOME,
            Identifier.fromNamespaceAndPath(RealisticWorldgen.ID,"limnic_gas"));

    /** The net air lost a tick by a player whose eyes are under the surface, passed to {@link Breath} (VOLCANOES-V2: one
     *  breathing rule for both gases). A full bar lasts {@link #SECONDS}. */
    public static final int LOSS=1;
    /** Air taken a tick from a player whose eyes are under the surface when it is taken off what vanilla has just refilled:
     *  vanilla gives four back a tick on land, so the net loss is {@link #LOSS}. Kept for the arithmetic of that statement;
     *  {@link Breath} subtracts from the supply it last set instead, which is the same loss without the four. */
    public static final int DRAIN=LOSS+4;
    /** About how long a full bar lasts in the gas at that net rate: 300 air, one a tick, twenty ticks a second. */
    public static final int SECONDS=15;
    /** The damage a drained player takes each time the bar bottoms out: vanilla's own drowning damage. */
    public static final float DAMAGE=Breath.DAMAGE;
    /** How often the column under each player is looked up again. The elevation test itself runs every tick against
     *  the cached surface, so stepping up out of the gas stops the harm at once; only the lookup is gated. */
    static final int LOOKUP=4;

    /** The air a player standing in the gas has after this tick, given what they have now and what vanilla will hand
     *  back. Pure arithmetic so it can be checked without a world. */
    public static int drained(int air,boolean inside) {return inside?air-DRAIN:air;}

    /** R376's hook, and the only one the client may use: the top of the heavy gas over this column as the WORLD can
     *  be asked about it, or {@link Integer#MIN_VALUE} where there is none.
     *
     *  It reads the biome column upward from the ground until the gas ground's biome stops, so it is
     *  {@link LimnicLakes#surface} rounded UP to the quart the biome source claims — never down. Nothing is sent from
     *  the server and no new field is invented: the haze and the harm are the same statement about the same air,
     *  read once by the model and once by the biome the model painted. */
    public static int hazeTop(LevelReader level,int x,int z) {
        // R399: MOTION_BLOCKING_NO_LEAVES, and for the reason R399 gives. A gas hollow kills what grows in it, but a
        // tree standing on the lip of one returns its own canopy here, and a haze measured from a treetop is a haze
        // drawn in the wrong place. The client's own ground read (Air.State.top) is this same read, so the two agree.
        int ground=Heights.free(level,Heightmap.Types.MOTION_BLOCKING_NO_LEAVES,x,z);
        var pos=new BlockPos.MutableBlockPos();
        if(!level.getBiome(pos.set(x,ground,z)).is(LIMNIC_GAS_BIOME)) return Integer.MIN_VALUE;
        // Up in quarts, because that is the resolution the biome is stored at: asking block by block would ask the
        // same quart four times over.
        for(int y=ground+4;y<=ground+4*CEILING_QUARTS;y+=4)
            if(!level.getBiome(pos.set(x,y,z)).is(LIMNIC_GAS_BIOME)) return y;
        return ground+4*CEILING_QUARTS;
    }
    /** How far up the haze may look before it gives up, in quarts: 32 blocks. The layer is level at the water of its hollow
     *  and the ground under it is not: a gas pool beside a steep bank covers the bank's columns down to the water, and on
     *  MEDIUM/847 the gas stands up to 24.5 blocks over such a column (27 of 28322 columns stand more than 20 over
     *  theirs; at 5 quarts the haze stopped short of the gas there), and the biome claim up to 28; the SMALL seeds 42, 1, 2, 3
     *  and 4 reach 12.8 at most (LimnicGasBlockTests measures it). Eight quarts clears the deepest claim measured by 4 blocks. */
    static final int CEILING_QUARTS=8;

    /** One player's last look at the ground under them. */
    private record Standing(long column,double surface,int checked) {}

    public static void register() {
        Map<UUID,Standing> standing=new HashMap<>();
        Map<UUID,Breath.Tracker> breath=new HashMap<>();
        ServerTickEvents.END_SERVER_TICK.register(server->{
            int tick=server.getTickCount();
            for(ServerPlayer player:server.getPlayerList().getPlayers()) {
                if(!player.isAlive()||player.isCreative()||player.isSpectator()) {standing.remove(player.getUUID());breath.remove(player.getUUID());continue;}
                var level=player.level();
                if(!(level.getChunkSource().getGenerator() instanceof PlanetChunkGenerator generator)) {
                    standing.remove(player.getUUID());breath.remove(player.getUUID());continue;
                }
                int bx=player.getBlockX(),bz=player.getBlockZ();
                long column=((long)bx<<32)^(bz&0xFFFFFFFFL);
                var was=standing.get(player.getUUID());
                if(was==null||was.column()!=column||tick-was.checked()>=LOOKUP) {
                    // The gate: one model read per player every few ticks, and only for a player whose biome says
                    // there could be gas here at all, so a planet's other million columns cost nothing.
                    double surface=Double.NEGATIVE_INFINITY;
                    if(level.getBiome(player.blockPosition()).is(LIMNIC_GAS_BIOME))
                        surface=LimnicLakes.of(generator.model()).surface(bx,bz);
                    standing.put(player.getUUID(),was=new Standing(column,surface,tick));
                }
                if(player.getEyeY()>=was.surface()) {breath.remove(player.getUUID());continue;}
                // The shared rule: the supply last set, less LOSS, so vanilla's four a tick on land never leaks in. The bar
                // is empty after about SECONDS; from there it is vanilla's own drowning, beat for beat: a heart's worth
                // every second until the player is out of it.
                var step=breath.computeIfAbsent(player.getUUID(),id->new Breath.Tracker()).tick(tick,player.getAirSupply(),LOSS);
                player.setAirSupply(step.air());
                for(int i=0;i<step.hurts();i++)
                    player.hurtServer((ServerLevel)player.level(),player.damageSources().drown(),DAMAGE);
            }
            if(standing.size()>server.getPlayerList().getPlayerCount()*2) {
                standing.keySet().removeIf(id->server.getPlayerList().getPlayer(id)==null);
                breath.keySet().removeIf(id->server.getPlayerList().getPlayer(id)==null);
            }
        });
    }
}
