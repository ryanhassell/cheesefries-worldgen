package org.realisticworldgen.fabric.ageing;

import java.util.List;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.level.LevelReader;

/** Registered metals and the pending laterite brick rule. Only AgeingRegistry creates block sets. */
public final class AgeingMetals {
    private AgeingMetals() {}
    /** Vanilla's rate, goes green only under the sky or by water ({@link BronzeRule}, MU-2), and salt may move it on (MU-4). */
    public static final AgeingMetal<BronzeAge> BRONZE=new AgeingMetal<>("bronze",BronzeAge.class,AgeRule.VANILLA,0f,BronzeRule.TRIGGER,true);
    /** Flat rule, because a floor outside the sulfur range must not freeze its neighbours; ages only within Manhattan 6 of sulfur
     *  ({@link SilverRule}, MU-3); no salt, its tarnish is sulphide. */
    public static final AgeingMetal<SilverAge> SILVER=new AgeingMetal<>("silver",SilverAge.class,AgeRule.FLAT,.5f,SilverRule.TRIGGER,false);
    /** Flat rule, one way, no salt (MU-5). */
    public static final AgeingMetal<LateriteAge> LATERITE=new AgeingMetal<>("laterite",LateriteAge.class,AgeRule.FLAT,.5f,AgeingMetals::openToSky,false);
    /** MU-17. Natural bloom requires water or rain. Salt is the deliberate shortcut. */
    public static final AgeingMetal<LeadLadder.Stage> LEAD=new AgeingMetal<>("lead",LeadLadder.Stage.class,
            AgeRule.VANILLA,0f,LeadLadder::canAge,true);
    public static final List<AgeingMetal<?>> ALL=List.of(BRONZE,SILVER,LATERITE,LEAD);

    // MU-5 is a one-way brick rule. Natural laterite has no ageing set.
    private static boolean openToSky(LevelReader level, BlockPos pos, int stage) {
        if (stage != LateriteAge.SOFT.ordinal()) return false;
        if (level.canSeeSky(pos.above())) return true;
        for (var side : Direction.Plane.HORIZONTAL) {
            var beside = pos.relative(side);
            if (level.hasChunkAt(beside) && level.canSeeSky(beside)) return true;
        }
        return false;
    }
}
