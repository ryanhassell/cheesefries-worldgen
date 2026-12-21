package org.realisticworldgen.fabric;

import java.util.HashMap;
import java.util.Map;
import net.fabricmc.fabric.api.event.registry.FabricRegistry;
import net.minecraft.SharedConstants;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.NbtOps;
import net.minecraft.nbt.StringTag;
import net.minecraft.resources.Identifier;
import net.minecraft.server.Bootstrap;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.SpeleothemBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.level.block.state.properties.SpeleothemThickness;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class LegacyIcicleTests {
    private static final Identifier OLD = Identifier.parse("realistic_worldgen:icicle");

    private static final class RecordingRegistry implements FabricRegistry {
        final Map<Identifier, Identifier> aliases = new HashMap<>();

        @Override public void addAlias(Identifier oldId, Identifier target) {
            assertNull(aliases.put(oldId, target));
        }
    }

    @BeforeAll static void bootstrap() {
        SharedConstants.tryDetectVersion();
        Bootstrap.bootStrap();
    }

    @Test void placedAndSilkTouchedIciclesResolveToExistingVanillaEntries() {
        var blocks = new RecordingRegistry();
        var items = new RecordingRegistry();
        RealisticWorldgen.registerLegacyAliases(blocks, items);
        assertSame(Blocks.ICICLE, BuiltInRegistries.BLOCK.getValue(blocks.aliases.get(OLD)));
        assertSame(Items.ICICLE, BuiltInRegistries.ITEM.getValue(items.aliases.get(OLD)));
        var oldPlant = Identifier.parse("realistic_worldgen:tepui_rosette");
        assertSame(Blocks.MOSS_CARPET, BuiltInRegistries.BLOCK.getValue(blocks.aliases.get(oldPlant)));
        assertSame(Items.MOSS_CARPET, BuiltInRegistries.ITEM.getValue(items.aliases.get(oldPlant)));
        var copper = Identifier.parse("realistic_worldgen:blackstone_copper_ore");
        assertSame(Blocks.DEEPSLATE_COPPER_ORE, BuiltInRegistries.BLOCK.getValue(blocks.aliases.get(copper)));
        assertSame(Items.DEEPSLATE_COPPER_ORE, BuiltInRegistries.ITEM.getValue(items.aliases.get(copper)));
    }

    @Test void resolvedTargetReadsCompactAndExplicit263StatesWithoutAttachedProperty() {
        var blocks = new RecordingRegistry();
        RealisticWorldgen.registerLegacyAliases(blocks, new RecordingRegistry());
        String target = blocks.aliases.get(OLD).toString();
        var compact = BlockState.CODEC.parse(NbtOps.INSTANCE, StringTag.valueOf(target)).getOrThrow();
        assertSame(Direction.UP, compact.getValue(SpeleothemBlock.TIP_DIRECTION));
        assertSame(SpeleothemThickness.TIP, compact.getValue(SpeleothemBlock.THICKNESS));
        assertFalse(compact.getValue(SpeleothemBlock.WATERLOGGED));
        for (var direction : new Direction[]{Direction.UP, Direction.DOWN}) {
            for (var thickness : SpeleothemThickness.values()) {
                for (boolean wet : new boolean[]{false, true}) {
                    var properties = new CompoundTag();
                    properties.putString("vertical_direction", direction.getSerializedName());
                    properties.putString("thickness", thickness.getSerializedName());
                    properties.putString("waterlogged", Boolean.toString(wet));
                    var tag = new CompoundTag();
                    tag.putString("id", target);
                    tag.put("properties", properties);
                    var state = BlockState.CODEC.parse(NbtOps.INSTANCE, tag).getOrThrow();
                    assertTrue(state.is(Blocks.ICICLE));
                    assertSame(direction, state.getValue(SpeleothemBlock.TIP_DIRECTION));
                    assertSame(thickness, state.getValue(SpeleothemBlock.THICKNESS));
                    assertEquals(wet, state.getValue(SpeleothemBlock.WATERLOGGED));
                    assertFalse(state.getValue(BlockStateProperties.ATTACHED));
                }
            }
        }
    }
}
