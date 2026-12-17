package org.realisticworldgen.fabric;

import net.minecraft.server.level.ServerLevel;

/** Exactly one physical snow owner may advance or project at a time. */
final class SurfaceSnowMigrationRuntimeGate {
    enum Mode {SPARSE,FROZEN,FULL}
    private SurfaceSnowMigrationRuntimeGate() {}

    static Mode mode(ServerLevel level) {
        if(level==null)throw new IllegalArgumentException("missing snow migration level");
        return mode(level.getDataStorage().computeIfAbsent(SurfaceSnowMigrationJournalSavedData.TYPE),
                SurfaceSnowMigrationLifecycle.preparing(level)||SurfaceFullSnowLifecycle.blocked(level));
    }
    static Mode mode(SurfaceSnowMigrationJournalSavedData journal) {
        return mode(journal,false);
    }
    static Mode mode(SurfaceSnowMigrationJournalSavedData journal,boolean preparing) {
        if(preparing)return Mode.FROZEN;
        if(journal==null||!journal.present())return Mode.SPARSE;
        return journal.fullOwnerActive()?Mode.FULL:Mode.FROZEN;
    }

    /** Opt-in startup hook. Call before tick callbacks and persist/reload every requested barrier. */
    static SurfaceSnowMigrationStartupCoordinator.Result reconcile(ServerLevel level,SurfaceSnowDayEdgeMigration.Plan plan) {
        if(level==null||plan==null)throw new IllegalArgumentException("missing snow migration startup input");
        var storage=level.getDataStorage();
        var result=SurfaceSnowMigrationStartupCoordinator.recoverBeforeEffects(
                storage.computeIfAbsent(SurfaceSnowMigrationJournalSavedData.TYPE),plan,
                storage.computeIfAbsent(SurfaceSnowSavedData.TYPE),storage.computeIfAbsent(SurfaceSnowMarkerSavedData.TYPE),
                storage.computeIfAbsent(SurfaceRiverFlowSavedData.TYPE));
        if(result.owner()==SurfaceSnowMigrationStartupCoordinator.Owner.FULL)
            SurfaceRiverFlowService.installRetainedCurrentIntentAtStartup(level);
        return result;
    }
}
