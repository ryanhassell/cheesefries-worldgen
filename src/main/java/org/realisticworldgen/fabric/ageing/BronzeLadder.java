package org.realisticworldgen.fabric.ageing;

import com.google.gson.JsonObject;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockBehaviour;
import org.realisticworldgen.fabric.RealisticWorldgen;

import java.util.LinkedHashMap;
import java.util.Map;

/** THE BRONZE STATUARY LADDER (MU-2): three ages (bright, statuary brown, green patina) x block, cut, slab, stairs x plain and waxed = 24 blocks,
 *  built from {@link AgeingMetals#BRONZE} on the MU-1 spine. Six tiles carry it: a block and a cut tile per age (look A, accepted 2026-11-09).
 *
 *  <p>{@link #build} makes blocks, so it is called from {@code AgeingRegistry.registerContent}, never from a static initialiser a test loads.
 *  Every block copies vanilla copper's properties (strength, tool rule, sound) and none is in {@code #minecraft:copper}. */
public final class BronzeLadder {
    private BronzeLadder() {}
    public static final String INGOT=RealisticWorldgen.ID+":bronze_ingot";
    public static final String HONEYCOMB="minecraft:honeycomb";
    /** The word before the block's name per age; bright has none, as vanilla's copper block has none. */
    public static final String[] AGE_WORDS={"","Statuary","Patinated"};
    /** The tag of every block of the ladder (mining tags name it). */
    public static final String TAG="bronze_ladder";

    public static AgeingSet<BronzeAge> build() {
        return AgeingSet.build(AgeingMetals.BRONZE,(stage,shape,waxed)->
                BlockBehaviour.Properties.ofFullCopy((shape==AgeShape.BLOCK?Blocks.COPPER_BLOCK:Blocks.CUT_COPPER).weathering().unaffected()));
    }

    /** Every blockstate, model, item definition, loot table, recipe and the mining tag of the ladder (path relative to the resource root). */
    public static Map<String,JsonObject> files(AgeingSet<BronzeAge> set) {
        var out=new LinkedHashMap<>(LadderAssets.files(set,RealisticWorldgen.ID,INGOT,HONEYCOMB));
        out.put("data/"+RealisticWorldgen.ID+"/tags/block/"+TAG+".json",LadderAssets.tag(set,RealisticWorldgen.ID));
        return out;
    }

    /** The lang entries: {@code block.realistic_worldgen.<name>} to the English name, in the set's order. */
    public static Map<String,String> lang(AgeingSet<BronzeAge> set) {
        var out=new LinkedHashMap<String,String>();
        for(var e:set.entries()) out.put("block."+RealisticWorldgen.ID+"."+e.name(),LadderAssets.displayName(set.metal(),e.stage(),e.shape(),e.waxed(),AGE_WORDS));
        return out;
    }
}
