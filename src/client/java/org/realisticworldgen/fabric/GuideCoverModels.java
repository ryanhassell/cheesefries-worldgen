package org.realisticworldgen.fabric;

import com.google.common.cache.Cache;
import com.google.common.cache.CacheBuilder;
import com.mojang.serialization.MapCodec;
import java.lang.ref.WeakReference;
import java.util.List;
import java.util.Optional;
import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.model.loading.v1.ModelLoadingPlugin;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.renderer.item.ClientItem;
import net.minecraft.client.renderer.item.ConditionalItemModel;
import net.minecraft.client.renderer.item.CuboidItemModelWrapper;
import net.minecraft.client.renderer.item.properties.conditional.ConditionalItemModelProperty;
import net.minecraft.core.component.DataComponents;
import net.minecraft.resources.Identifier;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.item.ItemDisplayContext;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.component.CustomData;
import net.minecraft.world.item.component.WrittenBookContent;

/** Decorate the stock written-book item model. Old and new copies keep identical saved components. */
public final class GuideCoverModels implements ClientModInitializer {
    private static final Identifier BOOK = Identifier.withDefaultNamespace("written_book");
    private static final Identifier COVER = Identifier.fromNamespaceAndPath(RealisticWorldgen.ID, "item/prospector_guide");

    @Override public void onInitializeClient() {
        ModelLoadingPlugin.register(context -> context.modifyItemModelOnLoad().register(
                (item, info) -> extend(info.itemId(), item)));
    }

    static ClientItem extend(Identifier id, ClientItem item) {
        // Respect another item_model, custom pack selectors and already wrapped models.
        if (!BOOK.equals(id) || !(item.model() instanceof CuboidItemModelWrapper.Unbaked base)
                || !base.model().equals(BOOK.withPrefix("item/")) || !base.tints().isEmpty()) return item;
        var cover = new CuboidItemModelWrapper.Unbaked(COVER, base.transformation(), List.of());
        var choice = new ConditionalItemModel.Unbaked(Optional.empty(), new IsGuide(), cover, base);
        return new ClientItem(choice, item.properties(), item.registrySwapper());
    }

    private static final class IsGuide implements ConditionalItemModelProperty {
        // Do not rebuild all mineral entries every frame. Compare both immutable components by
        // identity, even if packets replace just one on the same stack. Retain no books.
        private record Check(WeakReference<CustomData> data, boolean valid) {}
        private final Cache<WrittenBookContent, Check> checks =
                CacheBuilder.newBuilder().weakKeys().maximumSize(32).build();

        @Override public boolean get(ItemStack stack, ClientLevel level, LivingEntity owner,
                                     int seed, ItemDisplayContext context) {
            if (!stack.is(Items.WRITTEN_BOOK) || stack.getCount() != 1) return false;
            var data = stack.get(DataComponents.CUSTOM_DATA);
            var pages = stack.get(DataComponents.WRITTEN_BOOK_CONTENT);
            if (data == null || pages == null) return false;
            var check = checks.getIfPresent(pages);
            if (check != null && check.data().refersTo(data)) return check.valid();
            boolean valid = ProspectorGuide.read(stack) != null;
            checks.put(pages, new Check(new WeakReference<>(data), valid));
            return valid;
        }

        @Override public MapCodec<IsGuide> type() { return MapCodec.unit(this); }
    }
}
