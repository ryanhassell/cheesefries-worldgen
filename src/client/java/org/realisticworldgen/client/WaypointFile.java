package org.realisticworldgen.client;

import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.client.Minecraft;
import net.minecraft.world.level.storage.LevelResource;
import org.realisticworldgen.atlas.Waypoints;
import org.realisticworldgen.fabric.RealisticWorldgen;
import java.io.IOException;
import java.nio.file.*;
import java.util.List;

/** Per-world waypoint files under {@code config/realistic-worldgen/waypoints}. A singleplayer save and a server
 *  address are hashed into the file name, so the config folder never records where a player connects. */
final class WaypointFile {
    private WaypointFile() {}
    static Path path(Minecraft client) {
        String identity;
        var local=client.getSingleplayerServer();
        if(local!=null) identity="singleplayer:"+local.getWorldPath(LevelResource.ROOT).toAbsolutePath().normalize();
        else if(client.getCurrentServer()!=null) identity="server:"+client.getCurrentServer().ip;
        else identity="unknown";
        return FabricLoader.getInstance().getConfigDir().resolve("realistic-worldgen").resolve("waypoints").resolve(Waypoints.worldKey(identity)+".txt");
    }
    static List<Waypoints.Waypoint> load(Minecraft client) {
        Path file=path(client);if(!Files.exists(file)) return List.of();
        try {return Waypoints.parse(Files.readAllLines(file),message->RealisticWorldgen.LOGGER.warn("Waypoints {}: {}",file.getFileName(),message));}
        catch(IOException e) {RealisticWorldgen.LOGGER.warn("Cannot read waypoints; starting with none",e);return List.of();}
    }
    static void save(Minecraft client,List<Waypoints.Waypoint> waypoints) {
        Path file=path(client);
        try {
            Files.createDirectories(file.getParent());Path temporary=file.resolveSibling(file.getFileName()+".tmp");
            Files.write(temporary,Waypoints.format(waypoints));
            Files.move(temporary,file,StandardCopyOption.REPLACE_EXISTING);
        } catch(IOException e) {RealisticWorldgen.LOGGER.warn("Cannot save waypoints",e);}
    }
}
