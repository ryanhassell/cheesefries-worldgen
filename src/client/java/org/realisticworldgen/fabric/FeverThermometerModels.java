package org.realisticworldgen.fabric;

import com.mojang.serialization.MapCodec;
import java.util.List;
import java.util.Optional;
import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.model.loading.v1.ModelLoadingPlugin;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.renderer.item.ClientItem;
import net.minecraft.client.renderer.item.CuboidItemModelWrapper;
import net.minecraft.client.renderer.item.RangeSelectItemModel;
import net.minecraft.client.renderer.item.properties.numeric.RangeSelectItemModelProperty;
import net.minecraft.resources.Identifier;
import net.minecraft.world.entity.ItemOwner;
import net.minecraft.world.item.ItemStack;

/** One vanilla range selector for the held model and the inventory icon. */
public final class FeverThermometerModels implements ClientModInitializer {
    private static final Identifier TOOL = Identifier.fromNamespaceAndPath(RealisticWorldgen.ID, "fever_thermometer");
    private static final Identifier FACE = TOOL.withPrefix("item/");

    @Override public void onInitializeClient() {
        ModelLoadingPlugin.register(context -> context.modifyItemModelOnLoad().register(
                (item, info) -> extend(info.itemId(), item)));
    }

    static ClientItem extend(Identifier id, ClientItem item) {
        if (!TOOL.equals(id) || !(item.model() instanceof CuboidItemModelWrapper.Unbaked base)
                || !base.model().equals(FACE) || !base.tints().isEmpty()) return item;
        var levels = List.of(1, 2, 3, 4).stream().map(i -> new RangeSelectItemModel.Entry(i,
                new CuboidItemModelWrapper.Unbaked(FACE.withSuffix("_" + i), base.transformation(), List.of()))).toList();
        var gauge = new RangeSelectItemModel.Unbaked(Optional.empty(), new Height(), 1, levels, Optional.of(base));
        return new ClientItem(gauge, item.properties(), item.registrySwapper());
    }

    private static final class Height implements RangeSelectItemModelProperty {
        @Override public float get(ItemStack stack, ClientLevel level, ItemOwner owner, int seed) {
            var reader = Minecraft.getInstance().player;
            if (reader == null || (owner != null && owner.asLivingEntity() != reader)) return 0;
            return FeverThermometerItem.indicated(reader, stack);
        }

        @Override public MapCodec<Height> type() { return MapCodec.unit(this); }
    }
}
