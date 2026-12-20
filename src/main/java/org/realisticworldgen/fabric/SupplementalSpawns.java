package org.realisticworldgen.fabric;

import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.gamerules.GameRules;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Properties;

/** Only the extra population supplied by the planet generator. Mobs owns the setting and creates
 *  its file. Read it once at startup so neither ticks nor chunk workers need the optional mod or I/O. */
final class SupplementalSpawns {
    private SupplementalSpawns() {}
    private static volatile boolean custom;

    static void configure(boolean mobsLoaded,Path configDir) {
        custom=mobsLoaded&&read(configDir.resolve("cheesefries-mobs.properties"));
    }

    private static boolean read(Path file) {
        try {
            if(Files.notExists(file)) return false;
            var settings=new Properties();
            try(var reader=Files.newBufferedReader(file)) {settings.load(reader);}
            return "true".equalsIgnoreCase(settings.getProperty("customSpawnRates","").trim());
        } catch(IOException|IllegalArgumentException|SecurityException e) {
            RealisticWorldgen.LOGGER.warn("Cannot read {}, using vanilla spawning",file,e);
            return false;
        }
    }

    static boolean custom() {return custom;}

    /** Only for live stocking on the server thread. World generation never reads live game rules. */
    static boolean stock(ServerLevel level) {
        return custom&&level.getGameRules().get(GameRules.SPAWN_MOBS);
    }
}
