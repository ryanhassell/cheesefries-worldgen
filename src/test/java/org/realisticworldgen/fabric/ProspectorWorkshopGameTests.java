package org.realisticworldgen.fabric;

import java.util.List;
import net.fabricmc.fabric.api.gametest.v1.GameTest;
import net.minecraft.core.BlockPos;
import net.minecraft.core.GlobalPos;
import net.minecraft.core.registries.Registries;
import net.minecraft.gametest.framework.GameTestAssertException;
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
    private static final int MAX_TICKS = 1200;

    @GameTest(environment = "realistic_worldgen:prospector_workday", maxTicks = MAX_TICKS)
    public void residentClaimsTheLocalTable(GameTestHelper test) {
        // The environment sets the clock before the test chunks finish loading. The server
        // can reach bedtime during that wait. Start the workday when the fixture is ready.
        test.setTime(3000L);
        var sequence = test.startSequence();
        var trace = new Trace();
        for (String style : ProspectorHouses.STYLES) {
            for (boolean abandoned : List.of(false, true)) {
                var shop = new Workshop(test, style, abandoned, trace);
                sequence.thenExecute(shop::place).thenWaitUntil(shop::checkClaim)
                        .thenExecute(shop::remove).thenWaitUntil(shop::checkRemoved);
            }
        }
        sequence.thenSucceed();
    }

    private static final class Trace {
        final StringBuilder cleared = new StringBuilder();
        boolean reported;
    }

    private static final class Workshop {
        final GameTestHelper test;
        final String path;
        final boolean abandoned;
        final BoundingBox box;
        final BlockPos origin;
        BlockPos table;
        Villager resident;

        final Trace trace;
        long placedAt;
        long removalAt;

        Workshop(GameTestHelper test, String style, boolean abandoned, Trace trace) {
            this.trace = trace;
            this.test = test;
            this.abandoned = abandoned;
            path = "village/" + style + "/" + (abandoned ? "zombie/" : "");
            origin = test.absolutePos(new BlockPos(0, 0, 1));
            box = BoundingBox.fromCorners(origin, origin.offset(6, 7, 6));
        }

        void place() {
            placedAt = test.getTick();
            var level = test.getLevel();
            long time = Math.floorMod(level.getDefaultClockTime(), 24000L);
            test.assertTrue(time >= 2000 && time < 9000, path + "expected villager work hours at placement, got " + time);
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
            try {
                assertClaim();
            } catch (GameTestAssertException failure) {
                traceTimeout(false);
                throw failure;
            }
        }

        private void assertClaim() {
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
            removalAt = test.getTick();
            if (resident != null) resident.discard();
            var level = test.getLevel();
            BlockPos.betweenClosedStream(box).filter(p -> !level.getBlockState(p).isAir()).forEach(p ->
                    level.setBlock(p.immutable(), Blocks.AIR.defaultBlockState(),
                            Block.UPDATE_CLIENTS | Block.UPDATE_KNOWN_SHAPE | Block.UPDATE_SUPPRESS_DROPS));
        }

        void checkRemoved() {
            try {
                test.assertFalse(test.getLevel().getPoiManager().existsAtPosition(ProspectorContent.SITE, table),
                        path + "table POI survived fixture cleanup");
            } catch (GameTestAssertException failure) {
                traceTimeout(true);
                throw failure;
            }
            trace.cleared.append(path).append('@').append(table.toShortString()).append(' ')
                    .append(removalAt - placedAt).append('+').append(test.getTick() - removalAt).append(" | ");
        }

        private void traceTimeout(boolean cleanup) {
            // GameTestSequence polls by assertion until tick > maxTicks. Finishing can poll again.
            long tick = test.getTick();
            if (tick <= MAX_TICKS || trace.reported) return;
            trace.reported = true;
            var level = test.getLevel();
            var poi = level.getPoiManager().getDebugPoiInfo(table);
            String ticket = poi == null ? "absent" : poi.poiType().getRegisteredName() + " free=" + poi.freeTicketCount();
            System.out.println("QA_PROSPECTOR_WORKSHOP_TIMEOUT " + path + " phase=" + (cleanup ? "cleanup" : "claim")
                    + " tick=" + tick + " placedAt=" + placedAt + " elapsed=" + (tick - placedAt)
                    + " wait=" + (tick - (cleanup ? removalAt : placedAt))
                    + " dayTime=" + Math.floorMod(level.getDefaultClockTime(), 24000L) + " gameTime=" + level.getGameTime()
                    + " table=" + table.toShortString() + " poi=" + ticket + " resident=" + residentState()
                    + " cleared[claim+cleanup ticks]=" + trace.cleared);
        }

        private String residentState() {
            if (resident == null) return "none";
            var brain = resident.getBrain();
            return resident.position() + " alive=" + resident.isAlive() + " removed=" + resident.isRemoved()
                    + " profession=" + resident.getVillagerData().profession().getRegisteredName()
                    + " job=" + brain.getMemory(MemoryModuleType.JOB_SITE).orElse(null)
                    + " potential=" + brain.getMemory(MemoryModuleType.POTENTIAL_JOB_SITE).orElse(null)
                    + " activity=" + brain.getActiveNonCoreActivity().orElse(null)
                    + " walk=" + brain.getMemory(MemoryModuleType.WALK_TARGET)
                            .map(walk -> walk.getTarget().currentBlockPosition()).orElse(null)
                    + " navigationDone=" + resident.getNavigation().isDone();
        }
    }
}
