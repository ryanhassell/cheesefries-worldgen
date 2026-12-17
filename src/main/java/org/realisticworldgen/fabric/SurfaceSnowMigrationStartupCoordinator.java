package org.realisticworldgen.fabric;

/** Dormant startup-only recovery seam. It must run before either snow projection or river routing. */
final class SurfaceSnowMigrationStartupCoordinator {
    enum Owner {SPARSE,FULL}
    record Result(Owner owner,SurfaceSnowMigrationJournalSavedData.Next next,boolean mutated) {}
    private SurfaceSnowMigrationStartupCoordinator() {}

    /**
     * Installs the combined owner into the river. A day-mode river takes it through {@code setCombined} exactly as before;
     * a LEDGER river (LW-11) holds a hydrology-slice record, so the bridge is installed by replacing that record with one
     * that carries it, at the same cursor and route span.
     */
    static void installCombined(SurfaceRiverFlowSavedData river,org.realisticworldgen.planet.SnowRunoffBridge.State combined) {
        var held=river.slice().orElse(null);
        if(held==null){river.setCombined(river.graphFingerprint(),river.snapshot(),combined);return;}
        river.installSlice(river.graphFingerprint(),river.snapshot(),new org.realisticworldgen.planet.HydrologySliceRecord(
                held.routeFrom(),held.routeTo(),held.canopy(),combined,null),true);
    }

    static Result recoverBeforeEffects(SurfaceSnowMigrationJournalSavedData journal,
                                       SurfaceSnowDayEdgeMigration.Plan plan,SurfaceSnowSavedData sparse,
                                       SurfaceSnowMarkerSavedData markers,SurfaceRiverFlowSavedData river) {
        var recovery=journal.recover(plan,sparse,markers,river);
        if(recovery.next()==SurfaceSnowMigrationJournalSavedData.Next.INSTALL_TARGETS) {
            if(recovery.installCombined())installCombined(river,plan.combined());
            if(recovery.installMarkers())markers.set(plan.markers());
            return new Result(Owner.SPARSE,SurfaceSnowMigrationJournalSavedData.Next.WAIT_FOR_TARGET_RELOAD,true);
        }
        if(recovery.next()==SurfaceSnowMigrationJournalSavedData.Next.PERSIST_COMMIT) {
            journal.commit(plan,sparse,markers,river);
            return new Result(Owner.SPARSE,SurfaceSnowMigrationJournalSavedData.Next.WAIT_FOR_COMMIT_RELOAD,true);
        }
        if(recovery.next()==SurfaceSnowMigrationJournalSavedData.Next.PERSIST_ACTIVATION) {
            journal.activate(plan,sparse,markers,river);
            return new Result(Owner.SPARSE,SurfaceSnowMigrationJournalSavedData.Next.WAIT_FOR_ACTIVATION_RELOAD,true);
        }
        return new Result(recovery.next()==SurfaceSnowMigrationJournalSavedData.Next.ACTIVE_FULL?Owner.FULL:Owner.SPARSE,
                recovery.next(),false);
    }
}
