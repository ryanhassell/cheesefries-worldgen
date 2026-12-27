package org.realisticworldgen.fabric;

import java.util.List;
import net.fabricmc.fabric.api.gametest.v1.GameTest;
import net.minecraft.core.BlockPos;
import net.minecraft.core.GlobalPos;
import net.minecraft.core.registries.Registries;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.resources.Identifier;
import net.minecraft.util.RandomSource;
import net.minecraft.world.entity.ai.memory.MemoryModuleType;
import net.minecraft.world.entity.ai.village.poi.PoiManager;
import net.minecraft.world.entity.npc.villager.Villager;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.Rotation;
import net.minecraft.world.level.levelgen.structure.BoundingBox;
import net.minecraft.world.level.levelgen.structure.pools.SinglePoolElement;
import net.minecraft.world.level.levelgen.structure.templatesystem.LiquidSettings;

/** One workshop at a time so a different villager cannot claim the ticket. */
public final class ProspectorWorkshopGameTests {
    @GameTest(environment = "realistic_worldgen:prospector_workday", maxTicks = 1200)
    public void residentClaimsTheLocalTable(GameTestHelper test) {
        var sequence = test.startSequence();
        for (String style : ProspectorHouses.STYLES) {
            for (boolean abandoned : List.of(false, true)) {
                var shop = new Workshop(test, style, abandoned);
                sequence.thenExecute(shop::place).thenWaitUntil(shop::checkClaim)
                        .thenExecute(shop::remove).thenWaitUntil(shop::checkRemoved);
            }
        }
        sequence.thenSucceed();
    }

    private static final class Workshop {
        final GameTestHelper test;
        final String path;
        final boolean abandoned;
        final BoundingBox box;
        final BlockPos origin;
        BlockPos table;
        Villager resident;

        Workshop(GameTestHelper test, String style, boolean abandoned) {
            this.test = test;
            this.abandoned = abandoned;
            path = "village/" + style + "/" + (abandoned ? "zombie/" : "");
            origin = test.absolutePos(new BlockPos(0, 0, 1));
            box = BoundingBox.fromCorners(origin, origin.offset(6, 7, 6));
        }

        void place() {
            var level = test.getLevel();
            var houses = level.registryAccess().lookupOrThrow(Registries.TEMPLATE_POOL)
                    .getValue(Identifier.withDefaultNamespace(path + "houses"));
            var id = ProspectorContent.id(path + (abandoned ? "prospector" : "workshop"));
            var entries = houses.getTemplates().stream().filter(pair ->
                    pair.getFirst() instanceof SinglePoolElement e && id.equals(e.getTemplateLocation())).toList();
            test.assertTrue(entries.size() == 1, path + "expected one installed workshop");
            test.assertTrue(entries.getFirst().getFirst().place(level.getStructureTemplateManager(), level,
                    level.structureManager(), level.getChunkSource().getGenerator(), origin, origin, Rotation.NONE,
                    box, RandomSource.create(847), LiquidSettings.APPLY_WATERLOGGING, false), path + "placement failed");
            var tables = BlockPos.betweenClosedStream(box).filter(p -> level.getBlockState(p).is(ProspectorContent.TABLE))
                    .map(BlockPos::immutable).toList();
            test.assertTrue(tables.size() == 1, path + "expected one table");
            table = tables.getFirst();
            var people = level.getEntitiesOfClass(Villager.class, test.getBounds());
            test.assertTrue(people.size() == (abandoned ? 0 : 1), path + "unexpected residents");
            if (!abandoned) {
                resident = people.getFirst();
                test.assertTrue(!resident.isBaby() && resident.blockPosition().distManhattan(table) == 1,
                        path + "expected an adult next to the table");
            }
        }

        void checkClaim() {
            var level = test.getLevel();
            var pois = level.getPoiManager();
            test.assertTrue(pois.existsAtPosition(ProspectorContent.SITE, table), path + "missing table POI");
            if (!abandoned) {
                test.assertTrue(resident.getVillagerData().profession().is(ProspectorContent.PROFESSION),
                        path + "resident has not become a prospector");
                var job = resident.getBrain().getMemory(MemoryModuleType.JOB_SITE);
                test.assertTrue(job.filter(GlobalPos.of(level.dimension(), table)::equals).isPresent(),
                        path + "resident claimed a different workstation");
            }
            boolean free = pois.getInRange(type -> type.is(ProspectorContent.SITE), table, 1, PoiManager.Occupancy.HAS_SPACE)
                    .anyMatch(poi -> poi.getPos().equals(table));
            test.assertTrue(free == abandoned, path + "unexpected ticket occupancy");
        }

        void remove() {
            if (resident != null) resident.discard();
            var level = test.getLevel();
            BlockPos.betweenClosedStream(box).filter(p -> !level.getBlockState(p).isAir()).forEach(p ->
                    level.setBlock(p.immutable(), Blocks.AIR.defaultBlockState(),
                            Block.UPDATE_CLIENTS | Block.UPDATE_KNOWN_SHAPE | Block.UPDATE_SUPPRESS_DROPS));
        }

        void checkRemoved() {
            test.assertFalse(test.getLevel().getPoiManager().existsAtPosition(ProspectorContent.SITE, table),
                    path + "table POI survived fixture cleanup");
        }
    }
}
