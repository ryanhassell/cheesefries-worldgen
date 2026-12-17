package org.realisticworldgen.fabric;

import net.minecraft.server.level.ServerLevel;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.animal.Animal;
import net.minecraft.world.phys.AABB;
import org.realisticworldgen.planet.StormAnimalFleePolicy;
import org.realisticworldgen.planet.TornadoLiftPolicy;

import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.WeakHashMap;

/**
 * Passive animals run from a tornado closing on them (SEVERE-VORTICES-V2 5.5, SV-6c; rule {@code storm_animals_flee}): the
 * server adapter of {@link StormAnimalFleePolicy}. Scans every 5 ticks, starts at most 8 paths per tick per level, re-plans a
 * mob at most every 40 ticks, targets only loaded chunks. Tamed, named, leashed and ridden animals are left to their owners.
 */
final class StormAnimalFlee {
    private static final Map<ServerLevel, StormAnimalFleePolicy.Budget> BUDGETS = new WeakHashMap<>();
    static final int SCAN_INTERVAL_TICKS = 5;

    private StormAnimalFlee() {}

    static void tick(ServerLevel level, List<VortexEntityEffects.Funnel> funnels, double wrap, long now, Set<UUID> captured,
                     Set<UUID> thrown) {
        StormAnimalFleePolicy.Budget budget = BUDGETS.computeIfAbsent(level, l -> new StormAnimalFleePolicy.Budget());
        budget.beginTick(now);
        if (now % SCAN_INTERVAL_TICKS != 0) return;
        for (var f : funnels) {
            double range = StormAnimalFleePolicy.range(f.rc());
            if (Math.hypot(f.vx(), f.vz()) < 1e-6) continue; // a tornado that is not moving closes on nobody
            AABB box = new AABB(f.cx() - range, level.getMinY(), f.cz() - range, f.cx() + range, level.getMaxY() + 1, f.cz() + range);
            List<Entity> animals = level.getEntities((Entity) null, box, e -> e instanceof Animal && e.isAlive() && !e.isRemoved());
            animals.sort(Comparator.comparingInt(Entity::getId));
            for (Entity e : animals) {
                if (captured.contains(e.getUUID()) || thrown.contains(e.getUUID())) continue;
                double dx = VortexEntityEffects.delta(e.getX(), f.cx(), wrap), dz = VortexEntityEffects.delta(e.getZ(), f.cz(), wrap);
                if (!StormAnimalFleePolicy.flees(dx, dz, f.vx(), f.vz(), f.rc())) continue;
                if (TornadoLiftPolicy.excluded(VortexEntityEffects.traits(level, e), true)) continue;
                var animal = (Animal) e;
                if (animal.getNavigation().isInProgress() && animal.getTarget() != null) continue;
                double[] t = StormAnimalFleePolicy.target(e.getX(), e.getZ(), e.getX() - dx, e.getZ() - dz);
                if (level.getChunkSource().getChunkNow(Mth.floor(t[0]) >> 4, Mth.floor(t[1]) >> 4) == null) continue;
                if (!budget.trySearch(e.getUUID())) continue;
                animal.getNavigation().moveTo(t[0], e.getY(), t[1], StormAnimalFleePolicy.SPEED);
            }
        }
    }
}
