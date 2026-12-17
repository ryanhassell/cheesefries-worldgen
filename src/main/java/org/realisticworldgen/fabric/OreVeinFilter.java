package org.realisticworldgen.fabric;

import net.minecraft.core.Holder;
import net.minecraft.world.level.levelgen.material.rule.MaterialRule;
import net.minecraft.world.level.levelgen.material.rule.OreVeinRule;
import net.minecraft.world.level.levelgen.material.rule.SequenceRule;

import java.util.ArrayList;

/** VANILLA'S ORE VEINS, TAKEN OUT OF THE MATERIAL RULE (docs/PLAN-ore.md). On 26.3 the big iron and copper veins -- hundreds of ore
 *  blocks with granite or tuff filler and a few blocks of raw ore -- are not a feature of any biome: they are two {@link OreVeinRule}s in
 *  the Overworld's material rule, which this planet borrows, laid by the noise fill itself wherever a density says so, whatever the
 *  rock. {@link OreFeatureFilter} takes the biomes' ore features out, and this takes these out, so the only ore in the world is the
 *  deposits'. Everything else in the rule (the bedrock floor, the surface, the deepslate gradient) is kept as it was. */
final class OreVeinFilter {
    private OreVeinFilter() {}

    /** The rule without its ore veins, or the same rule where it holds none. */
    static Holder<MaterialRule> without(Holder<MaterialRule> rule) {
        var stripped=strip(rule.value());
        return stripped==rule.value()?rule:Holder.direct(stripped==null?new SequenceRule(java.util.List.of()):stripped);
    }

    /** Null where the rule IS an ore vein; the same object where nothing under it is one. */
    static MaterialRule strip(MaterialRule rule) {
        if(rule instanceof OreVeinRule) return null;
        if(rule instanceof MaterialRule.HolderHolder holder) {
            var inner=holder.holder().value();var stripped=strip(inner);
            if(stripped==null) return null;
            return stripped==inner?holder:new MaterialRule.HolderHolder(Holder.direct(stripped));
        }
        if(rule instanceof SequenceRule sequence) {
            var kept=new ArrayList<MaterialRule>();boolean changed=false;
            for(var part:sequence.sequence()) {
                var stripped=strip(part);
                if(stripped==null||stripped!=part) changed=true;
                if(stripped!=null) kept.add(stripped);
            }
            return changed?new SequenceRule(kept):sequence;
        }
        return rule;
    }

    /** How many ore veins a rule holds, for a test. */
    static int veins(MaterialRule rule) {
        if(rule instanceof OreVeinRule) return 1;
        if(rule instanceof MaterialRule.HolderHolder holder) return veins(holder.holder().value());
        if(rule instanceof SequenceRule sequence) {int n=0;for(var part:sequence.sequence()) n+=veins(part);return n;}
        return 0;
    }
}
