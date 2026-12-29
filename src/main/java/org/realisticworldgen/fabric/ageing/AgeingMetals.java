package org.realisticworldgen.fabric.ageing;

import java.util.List;

/** THE FIRST SET'S RULE RECORDS (MU-1). Rules only: no block exists yet, because the tiles wait on MU-2a, MU-3a and MU-5a. Each card
 *  that builds its ladder replaces the placeholder trigger with its own (bronze: sky above or water beside; silver: sulfur near;
 *  laterite: open air), builds an {@link AgeingSet} from the record and adds it to {@link AgeingRegistry}. */
public final class AgeingMetals {
    private AgeingMetals() {}
    /** Vanilla's rate, goes green only under the sky or by water ({@link BronzeRule}, MU-2), and salt may move it on (MU-4). */
    public static final AgeingMetal<BronzeAge> BRONZE=new AgeingMetal<>("bronze",BronzeAge.class,AgeRule.VANILLA,0f,BronzeRule.TRIGGER,true);
    /** Flat rule, because a floor outside the sulfur range must not freeze its neighbours; ages only within Manhattan 6 of sulfur
     *  ({@link SilverRule}, MU-3); no salt, its tarnish is sulphide. */
    public static final AgeingMetal<SilverAge> SILVER=new AgeingMetal<>("silver",SilverAge.class,AgeRule.FLAT,.5f,SilverRule.TRIGGER,false);
    /** Flat rule, one way, no salt (MU-5). */
    public static final AgeingMetal<LateriteAge> LATERITE=new AgeingMetal<>("laterite",LateriteAge.class,AgeRule.FLAT,.5f,AgeTrigger.ALWAYS,false);
    /** MU-17. Natural bloom requires water or rain. Salt is the deliberate shortcut. */
    public static final AgeingMetal<LeadLadder.Stage> LEAD=new AgeingMetal<>("lead",LeadLadder.Stage.class,
            AgeRule.VANILLA,0f,LeadLadder::canAge,true);
    public static final List<AgeingMetal<?>> ALL=List.of(BRONZE,SILVER,LATERITE,LEAD);
}
