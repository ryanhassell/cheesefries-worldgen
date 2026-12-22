package org.realisticworldgen.fabric;

import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.minecraft.server.level.ServerLevel;
import org.realisticworldgen.planet.Noise;
import org.realisticworldgen.planet.PanStock;

/** GOLD-PANNING 2.3: the flood sweep. Every {@link PanStock#SWEEP_PERIOD} ticks (phase {@link PanStock#SWEEP_PHASE}), on a planet level
 *  whose precipitation ledger is answering (the {@link RainPuddleService} gate), it walks up to {@link PanStock#SWEEP_BUDGET} stock
 *  entries and reads the local rain at each column; a sustained downpour restocks the spot (a flood brings fresh gravel). Time recovery
 *  needs no service: the stock is a function of the game time. Local rain is the proxy for a flood on the reach (an inference: catchment
 *  rain would be truer, but the surface-river flood stage is a dormant owner). */
public final class GoldPanStockService {
    private GoldPanStockService() {}

    private static boolean registered;

    public static void register() {
        if(registered) return;
        registered=true;
        ServerTickEvents.END_LEVEL_TICK.register(level->WeatherTickGuard.run(level,"GoldPanStockService",level.getGameTime(),()->tick(level)));
    }

    /** The level's stock file. */
    public static GoldPanSavedData data(ServerLevel level) {
        return level.getDataStorage().computeIfAbsent(GoldPanSavedData.TYPE);
    }

    static void tick(ServerLevel level) {
        if(level.getGameTime()%PanStock.SWEEP_PERIOD!=PanStock.SWEEP_PHASE
                ||!(level.getChunkSource().getGenerator() instanceof PlanetChunkGenerator generator)) return;
        var data=data(level);
        if(data.stock().size()==0) return;
        var clock=WeatherClockService.observe(level);
        if(!RegionalWeatherService.ledgerLevel(level,clock)) return;
        var frame=RainPuddleService.rainFrame(level,clock);
        sweep(data,level.getGameTime(),frame,(x,z)->rainThousandths(frame.at(level,generator,x+.5,z+.5).rain()));
    }

    static void sweep(GoldPanSavedData data,long now,RainPuddleService.RainFrame frame,
                      java.util.function.IntBinaryOperator rainAt) {
        // The saved router can already say LEDGER before the worker restores its frames.
        // Leave the cursor and flood progress for the next scheduled sweep until this pair covers the target.
        if(!frame.coversTarget()) return;
        data.touch(now);
        data.stock().sweep(now,PanStock.SWEEP_BUDGET,rainAt);
        data.setDirty();
    }

    /** Rain 0..1 as the sweep's integer thousandths. */
    static int rainThousandths(double rain) {
        return (int)Math.round(Noise.clamp(rain,0,1)*1000);
    }
}
