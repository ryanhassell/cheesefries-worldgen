package org.realisticworldgen.client;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.model.loading.v1.ModelLoadingPlugin;
import net.minecraft.client.renderer.item.ClientItem;
import net.minecraft.client.renderer.item.CuboidItemModelWrapper;
import net.minecraft.client.renderer.item.ItemModel;
import net.minecraft.client.renderer.item.SelectItemModel;
import net.minecraft.client.renderer.item.properties.select.TrimMaterialProperty;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.Identifier;
import net.minecraft.resources.ResourceKey;
import net.minecraft.world.item.equipment.trim.TrimMaterial;
import org.realisticworldgen.fabric.FieldMineralTrims;
import org.realisticworldgen.fabric.RealisticWorldgen;

/** Extend the stock icon selectors at resource reload. Worn armour uses the palette directly. */
public final class ChromiumTrimModels implements ClientModInitializer {
    private static final List<ResourceKey<TrimMaterial>> ICON_MATERIALS = java.util.stream.Stream.concat(
            java.util.stream.Stream.of(ResourceKey.create(Registries.TRIM_MATERIAL,
                    Identifier.fromNamespaceAndPath(RealisticWorldgen.ID, "chromium"))),
            FieldMineralTrims.MATERIALS.stream()).toList();

    @Override public void onInitializeClient() {
        ModelLoadingPlugin.register(context -> context.modifyItemModelOnLoad().register(
                (item, info) -> extend(info.itemId(), item)));
    }

    private static boolean supported(Identifier id) {
        String path = id.getPath();
        if (id.getNamespace().equals("minecraft") && path.equals("turtle_helmet")) return true;
        int split = path.indexOf('_');
        if (split < 0) return false;
        return switch (path.substring(split + 1)) {
            case "helmet", "chestplate", "leggings", "boots" -> switch (path.substring(0, split)) {
                case "leather", "chainmail", "copper", "iron", "golden", "diamond", "netherite" ->
                        id.getNamespace().equals("minecraft");
                case "bronze", "lead" -> id.getNamespace().equals(RealisticWorldgen.ID);
                default -> false;
            };
            default -> false;
        };
    }

    static ClientItem extend(Identifier id, ClientItem item) {
        if (!supported(id)) return item;
        var cases = new ArrayList<SelectItemModel.SwitchCase<ResourceKey<TrimMaterial>>>();
        var selector = item.model() instanceof SelectItemModel.Unbaked s ? s : null;
        if (selector != null) {
            if (!(selector.unbakedSwitch().property() instanceof TrimMaterialProperty)) return item;
            // The switch's property fixes T to ResourceKey<TrimMaterial>.
            @SuppressWarnings("unchecked")
            var existing = (SelectItemModel.UnbakedSwitch<TrimMaterialProperty, ResourceKey<TrimMaterial>>)
                    selector.unbakedSwitch();
            cases.addAll(existing.cases());
        }
        Optional<ItemModel.Unbaked> fallback = selector == null ? Optional.of(item.model()) : selector.fallback();
        // Leave resource packs with custom base geometry alone. Preserve the leather dye tint.
        if (!(fallback.orElse(null) instanceof CuboidItemModelWrapper.Unbaked base)
                || !base.model().equals(id.withPrefix("item/"))) return item;
        // A pack may already provide just one material. Keep that case and fill the others.
        int original = cases.size();
        for (var key : ICON_MATERIALS) {
            if (cases.stream().anyMatch(entry -> entry.values().contains(key))) continue;
            var model = key.identifier().withPath(path -> "item/" + path + "_trim/" + id.getPath());
            var icon = new CuboidItemModelWrapper.Unbaked(model, base.transformation(), base.tints());
            cases.add(new SelectItemModel.SwitchCase<>(List.of(key), icon));
        }
        if (cases.size() == original) return item;
        var result = new SelectItemModel.Unbaked(selector == null ? Optional.empty() : selector.transformation(),
                new SelectItemModel.UnbakedSwitch<>(new TrimMaterialProperty(), List.copyOf(cases)), fallback);
        return new ClientItem(result, item.properties(), item.registrySwapper());
    }
}
