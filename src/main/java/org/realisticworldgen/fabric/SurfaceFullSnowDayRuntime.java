package org.realisticworldgen.fabric;

import org.realisticworldgen.planet.*;

import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Executor;

/**
 * Live full-owner preparation seam. It prepares one oldest thermal and wind-transport day and never mutates persistence.
 */
final class SurfaceFullSnowDayRuntime {
    record Clock(long policyId,WeatherClock.Source source,long canonicalProcessedTick) {
        Clock {
            if(policyId==0||source==null||canonicalProcessedTick<0||canonicalProcessedTick%RiverVolumeRouter.STEP_TICKS!=0)
                throw new IllegalArgumentException("invalid full snow clock authority");
        }
    }
    record Capture(long clockPolicyId,WeatherClock.Source clockSource,long forcingSourceIdentity,
                   long dayStart,long availableDays,int windPolicy,
                   FullFieldCanopyRunoffDay.Authority canopyAuthority) {
        Capture {
            if(clockPolicyId==0||clockSource==null||forcingSourceIdentity==0||dayStart<0
                    ||dayStart%Year.TICKS_A_DAY!=0||availableDays<1||windPolicy<0||windPolicy>255||canopyAuthority==null)
                throw new IllegalArgumentException("invalid full snow day capture");
        }
    }
    record Prepared(Capture capture,SnowRunoffBridge.State bridgeReference,PlanetSnowDailyCoordinator.Prepared daily) {
        Prepared {
            if(capture==null||bridgeReference==null||daily==null||daily.day().fromTick()!=capture.dayStart())
                throw new IllegalArgumentException("invalid runtime snow preparation");
        }
    }
    record Accepted(SnowRunoffBridge.PreparedDay day,long remainingBacklogDays) {
        Accepted {
            if(day==null||remainingBacklogDays<0)throw new IllegalArgumentException("invalid accepted full snow day");
        }
    }

    private final PlanetSnowDailyCoordinator coordinator;private final PlanetSnowpackCheckpoint.Source snowSource;
    SurfaceFullSnowDayRuntime(PlanetSnowDailyCoordinator coordinator,PlanetSnowpackCheckpoint.Source snowSource) {
        if(coordinator==null||snowSource==null)throw new IllegalArgumentException("missing full snow runtime input");
        this.coordinator=coordinator;this.snowSource=snowSource;
    }
    /**
     * The runtime of a LEDGER level (LW-11): the day forcing is the mean of the day's ledger slices read through the router.
     * Acceptance, capture and the stale-preparation checks guard every prepared day.
     */
    static SurfaceFullSnowDayRuntime forRouter(PlanetSnowForcingAdapter forcing,SurfaceSnowBudget.Policy policy) {
        if(forcing==null||policy==null||!forcing.ledgerSource())
            throw new IllegalArgumentException("a router snow forcing is required");
        return new SurfaceFullSnowDayRuntime(new PlanetSnowDailyCoordinator(forcing,policy),forcing.checkpointSource(policy));
    }
    static Clock clock(WeatherClockService.Advance advance) {
        if(advance==null)throw new IllegalArgumentException("missing persisted weather clock observation");
        return new Clock(advance.policyId(),advance.source(),advance.canonicalProcessedTick());
    }

    CompletableFuture<Prepared> prepareAsync(SurfaceSnowMigrationJournalSavedData journal,SnowRunoffBridge.State bridge,
                                             FullFieldCanopyRunoffDay.Checkpoint canopy,Clock clock,
                                             PlanetSnowDailyCoordinator.WindSource wind,Executor executor) {
        return prepareAsync(journal,bridge,canopy,clock,0,wind,executor);
    }

    CompletableFuture<Prepared> prepareAsync(SurfaceSnowMigrationJournalSavedData journal,SnowRunoffBridge.State bridge,
                                             FullFieldCanopyRunoffDay.Checkpoint canopy,Clock clock,int windPolicy,
                                             PlanetSnowDailyCoordinator.WindSource wind,Executor executor) {
        var capture=capture(journal,bridge,canopy,clock,windPolicy);
        return coordinator.prepareAsync(bridge,wind,executor).thenApply(day->new Prepared(capture,bridge,day));
    }

    /** Server-thread acceptance is read-only; repeating it cannot credit snow or runoff. */
    Accepted accept(SurfaceSnowMigrationJournalSavedData journal,SnowRunoffBridge.State current,
                    FullFieldCanopyRunoffDay.Checkpoint canopy,Clock clock,Prepared prepared) {
        if(prepared==null)throw new IllegalArgumentException("missing prepared full snow day");
        var captured=prepared.capture();var now=capture(journal,current,canopy,clock,captured.windPolicy());
        if(now.clockPolicyId()!=captured.clockPolicyId()||!now.clockSource().equals(captured.clockSource())
                ||now.forcingSourceIdentity()!=captured.forcingSourceIdentity()
                ||now.dayStart()!=captured.dayStart()||now.windPolicy()!=captured.windPolicy()
                ||!now.canopyAuthority().equals(captured.canopyAuthority()))
            throw new IllegalArgumentException("stale full snow runtime preparation");
        var day=coordinator.acceptUnchangedReference(current,prepared.bridgeReference(),prepared.daily());
        return new Accepted(day,now.availableDays()-1);
    }

    private Capture capture(SurfaceSnowMigrationJournalSavedData journal,SnowRunoffBridge.State bridge,
                            FullFieldCanopyRunoffDay.Checkpoint canopy,Clock clock,int windPolicy) {
        if(journal==null||!journal.fullOwnerActive()||bridge==null||canopy==null||clock==null
                ||!bridge.snow().source().equals(snowSource)||clock.source().modelFingerprint()!=snowSource.modelFingerprint()
                ||canopy.authority().modelFingerprint()!=snowSource.modelFingerprint()
                ||canopy.dayStart()!=bridge.snow().nextWeatherTick()||canopy.cellCount()!=snowSource.cells()
                ||windPolicy<0||windPolicy>255)
            throw new IllegalArgumentException("full snow day authority is not active and coherent");
        long cursor=bridge.snow().nextWeatherTick(),now=clock.canonicalProcessedTick();
        long firstEnd=Math.addExact(cursor,Year.TICKS_A_DAY);
        if(now<firstEnd)throw new IllegalArgumentException("no complete full snow day is available");
        long available=(now-cursor)/Year.TICKS_A_DAY;
        return new Capture(clock.policyId(),clock.source(),snowSource.forcingPolicyId(),cursor,
                available,windPolicy,canopy.authority());
    }
}
