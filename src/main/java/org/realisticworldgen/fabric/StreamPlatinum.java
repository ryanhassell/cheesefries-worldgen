package org.realisticworldgen.fabric;

import java.util.function.IntToDoubleFunction;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.Identifier;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.storage.loot.LootTable;
import org.realisticworldgen.planet.PanYield;
import org.realisticworldgen.planet.PlacerHost;

/** Heavy grey grains in the same river traps as other dense minerals.
 *  A black host by itself says nothing about the reef supplying this channel. */
final class StreamPlatinum {
    private StreamPlatinum() {}
    static final ResourceKey<LootTable> TABLE=ResourceKey.create(Registries.LOOT_TABLE,
            Identifier.fromNamespaceAndPath(RealisticWorldgen.ID,"pan/pan_platinum"));
    static final String CRITERION="panned_platinum";

    static boolean accepts(PlacerHost host,boolean gravel) {
        return host==PlacerHost.BLACK_SAND||host==PlacerHost.COARSE&&gravel;
    }

    static double grade(StreamGarnet.Bed bed,PlacerHost host,boolean gravel,IntToDoubleFunction supply) {
        if(!accepts(host,gravel)) return 0;
        return bed.heavyGrade(supply);
    }

    enum Sign {
        NONE,TRACE,NUGGET,SPENT;
        String key(boolean lens) {
            return "message."+RealisticWorldgen.ID+"."+switch(this) {
                case SPENT -> "gold_pan.panned_out";
                case NUGGET -> "stream_platinum.nugget";
                case TRACE -> lens?"stream_platinum.lens":"stream_platinum.trace";
                case NONE -> throw new IllegalStateException("No platinum reading");
            };
        }
    }

    /** Resolve only after gold and garnet. The upper limit for tin recovery is .45,
     *  and garnet starts no lower than .50. Reuse this gap without another draw.
     *  A real grain can displace a tin hint, never a tin item. */
    static Sign sign(StreamTin.Draw draw,double grade,double stock,double roll) {
        var gold=draw.gold();
        if(!(grade>0&&grade<=1)||gold.find()||gold.pannedOut()||draw.recovered()) return Sign.NONE;
        if(stock<PanYield.PANNED_OUT_STOCK)
            return gold.colour()==PanYield.Colour.NONE&&!draw.showsTin()?Sign.SPENT:Sign.NONE;
        if(roll>=.45&&roll<.45+.05*grade*stock) return Sign.NUGGET;
        if(gold.colour()!=PanYield.Colour.NONE||draw.showsTin()) return Sign.NONE;
        return roll>=.50&&roll<.50+.35*Math.sqrt(grade)*stock?Sign.TRACE:Sign.NONE;
    }

    static void note(ServerLevel level,ServerPlayer player) {
        var id=Identifier.fromNamespaceAndPath(RealisticWorldgen.ID,"prospecting/stream_platinum");
        var entry=level.getServer().getAdvancements().get(id);
        if(entry!=null&&entry.value().criteria().containsKey(CRITERION))
            player.getAdvancements().award(entry,CRITERION);
    }
}
