package org.realisticworldgen.fabric.ageing;

import com.google.gson.JsonObject;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockBehaviour;
import org.realisticworldgen.fabric.RealisticWorldgen;

import java.util.LinkedHashMap;
import java.util.Map;

/** THE SILVER TARNISH LADDER (MU-3): three ages (bright, tarnish film, black sulphide) x block, cut, slab, stairs x plain and waxed = 24
 *  blocks, built from {@link AgeingMetals#SILVER} on the MU-1 spine. Six tiles carry it: a block and a cut tile per age (look A, six of six
 *  PERFECT PASS at the final round of the silver-ladder perfect pass). Like {@link BronzeLadder}, but the trigger is sulfur near ({@link SilverRule}).
 *
 *  <p>{@link #build} makes blocks, so it is called from {@code AgeingRegistry.registerContent}, never from a static initialiser a test loads.
 *  Every block copies vanilla copper's properties (strength, tool rule, sound) and none is in {@code #minecraft:copper}. */
public final class SilverLadder {
    private SilverLadder() {}
    public static final String INGOT=RealisticWorldgen.ID+":silver_ingot";
    public static final String HONEYCOMB="minecraft:honeycomb";
    /** The word before the block's name per age; bright has none. */
    public static final String[] AGE_WORDS={"","Tarnished","Blackened"};
    /** The tag of every block of the ladder (mining tags name it). */
    public static final String TAG="silver_ladder";

    public static AgeingSet<SilverAge> build() {
        return AgeingSet.build(AgeingMetals.SILVER,(stage,shape,waxed)->
                BlockBehaviour.Properties.ofFullCopy((shape==AgeShape.BLOCK?Blocks.COPPER_BLOCK:Blocks.CUT_COPPER).weathering().unaffected()));
    }

    /** Every blockstate, model, item definition, loot table, recipe and the ladder tag (path relative to the resource root). */
    public static Map<String,JsonObject> files(AgeingSet<SilverAge> set) {
        var out=new LinkedHashMap<>(LadderAssets.files(set,RealisticWorldgen.ID,INGOT,HONEYCOMB));
        out.put("data/"+RealisticWorldgen.ID+"/tags/block/"+TAG+".json",LadderAssets.tag(set,RealisticWorldgen.ID));
        return out;
    }

    /** The lang entries: {@code block.realistic_worldgen.<name>} to the English name, in the set's order. */
    public static Map<String,String> lang(AgeingSet<SilverAge> set) {
        var out=new LinkedHashMap<String,String>();
        for(var e:set.entries()) out.put("block."+RealisticWorldgen.ID+"."+e.name(),LadderAssets.displayName(set.metal(),e.stage(),e.shape(),e.waxed(),AGE_WORDS));
        return out;
    }
}
