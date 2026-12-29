package org.realisticworldgen.fabric;

import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.IntTag;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.storage.ValueInput;
import net.minecraft.world.level.storage.ValueOutput;

/** A live furnace result, never an ingredient inferred from XP history or a player's inventory.
 * During play, only the original output stack can carry evidence. Loading can bind a saved batch once. */
public final class SampleBatch {
    public interface Source {
        SampleBatch realisticWorldgen$batch();
    }

    private ItemStack output;
    private String sample, flux;
    private int other, unfluxed, limit;
    static final String TAG = RealisticWorldgen.ID + ":sample_batch_v1";

    /** Count the maximum number of units in this pile that might NOT prove each use.
     * Hopper removals can only reduce those bounds. An empty or unrecognised pile resets them. */
    public void finished(ItemStack result, int previous, String ingredient, String spentFlux) {
        int added = result.getCount() - previous;
        if (added <= 0) {
            clear();
            return;
        }
        boolean same = output == result && previous > 0 && previous <= limit;
        if (ingredient != null) {
            other = same && ingredient.equals(sample) ? Math.min(previous, other) : previous;
            sample = ingredient;
        } else if (same && sample != null && other < previous) {
            // Ordinary salvage can join an ore result. Count every new unit against proof of that ore.
            other += added;
        } else {
            sample = null;
        }
        if (spentFlux != null) {
            unfluxed = same && spentFlux.equals(flux) ? Math.min(previous, unfluxed) : previous;
            flux = spentFlux;
        } else if (same && unfluxed < previous) {
            unfluxed += added;
        } else {
            flux = null;
        }
        output = sample != null || flux != null ? result : null;
        limit = result.getCount();
    }

    private void clear() {
        output = null;
        sample = flux = null;
    }

    public boolean owns(ItemStack stack) {
        return output != null && output == stack;
    }

    // Equal-looking ingots from two sources need a large enough take to prove which was used.
    String sample(int taken) { return taken > other ? sample : null; }
    String flux(int taken) { return taken > unfluxed ? flux : null; }

    // Save only plain vanilla-style results from supported recipes. New recipes work live but
    // cannot restore a claim from disk until their ingredient/result pair is explicitly supported.
    static boolean matches(String family, String item, boolean blast, boolean spent) {
        // Plain pentlandite and ilmenite are outside the flux roll, unlike raw metals and ore blocks.
        if (spent && (!blast || item.equals(RealisticWorldgen.ID + ":nickel_ingot")
                || item.equals("minecraft:white_dye"))) return false;
        if (family.isEmpty()) {
            // Vanilla ores can spend fluorite without being catalogue specimens.
            if (!spent) return false;
            if (item.equals("minecraft:quartz")) return true;
            for (var key : SampleCatalog.ids()) if (matches(key, item, true, false)) return true;
            return false;
        }
        if (!SampleCatalog.ids().contains(family)) return false;
        String mod = RealisticWorldgen.ID + ":";
        return switch (family) {
            case "coal", "redstone", "diamond", "emerald" -> item.equals("minecraft:" + family);
            case "iron", "copper", "gold" -> item.equals("minecraft:" + family + "_ingot");
            case "lapis" -> item.equals("minecraft:lapis_lazuli");
            case "tin", "lead", "zinc", "silver", "platinum" -> item.equals(mod + family + "_ingot");
            case "fluorite", "garnet", "jade", "opal", "ruby", "sapphire" -> item.equals(mod + family);
            case "raw_chromite", "raw_bauxite" -> blast && item.equals("minecraft:iron_nugget");
            case "pentlandite" -> blast && item.equals(mod + "nickel_ingot");
            case "ilmenite" -> blast && item.equals("minecraft:white_dye");
            case "cobaltite" -> !blast && item.equals("minecraft:blue_dye");
            default -> false;
        };
    }

    private static boolean plain(ItemStack stack) {
        return !stack.isEmpty() && stack.getCount() <= stack.getMaxStackSize() && stack.getComponentsPatch().isEmpty();
    }

    /** Both bounds are absolute counts. A hopper may have removed the only informative unit. */
    public void save(ValueOutput data, ItemStack slot, boolean blast) {
        if (!owns(slot) || !plain(slot) || slot.getCount() > limit) return;
        int count = slot.getCount();
        String family = sample(count);
        boolean spent = blast && "fluorite".equals(flux(count));
        if (family == null && !spent) return;
        String item = BuiltInRegistries.ITEM.getKey(slot.getItem()).toString();
        if (family == null) family = "";
        if (!matches(family, item, blast, spent)) return;
        var record = data.child(TAG);
        record.putString("type", blast ? "blast" : "smelt");
        record.putString("item", item);
        record.putInt("count", count);
        record.putString("sample", family);
        record.putInt("other", family.isEmpty() ? count : other);
        record.putInt("unfluxed", spent ? unfluxed : count);
    }

    /** Called after vanilla decoded the result. Missing, invalid or unrelated evidence is discarded. */
    public void load(ValueInput data, ItemStack slot, boolean blast) {
        clear();
        if (slot.isEmpty()) return;
        var record = data.read(TAG, CompoundTag.CODEC).orElse(null);
        if (record == null || !plain(slot) || record.size() != 6
                || !record.getStringOr("type", "").equals(blast ? "blast" : "smelt")
                || !(record.get("count") instanceof IntTag count) || count.value() != slot.getCount()
                || !(record.get("other") instanceof IntTag unknown)
                || !(record.get("unfluxed") instanceof IntTag noFlux)) return;
        String item = BuiltInRegistries.ITEM.getKey(slot.getItem()).toString();
        String family = record.getString("sample").orElse(null);
        int size = slot.getCount();
        if (family == null || family.length() > 64 || !item.equals(record.getStringOr("item", ""))
                || unknown.value() < 0 || unknown.value() > size || family.isEmpty() != (unknown.value() == size)
                || noFlux.value() < 0 || noFlux.value() > size
                || !matches(family, item, blast, noFlux.value() < size)) return;
        output = slot;
        limit = size;
        sample = family.isEmpty() ? null : family;
        other = unknown.value();
        flux = noFlux.value() < size ? "fluorite" : null;
        unfluxed = noFlux.value();
    }

    public void collect(ServerPlayer player, ItemStack origin, int taken, boolean emptied) {
        if (!owns(origin) || taken <= 0) return;
        if (taken > limit || (!emptied && origin.getCount() > limit - taken)) {
            clear();
            return;
        }
        String material = sample(taken), reagent = flux(taken);
        if (emptied) clear();
        else limit = origin.getCount();
        if (material != null) SampleKnowledge.learn(player, material);
        if (reagent != null && !reagent.equals(material)) SampleKnowledge.learn(player, reagent);
    }
}
