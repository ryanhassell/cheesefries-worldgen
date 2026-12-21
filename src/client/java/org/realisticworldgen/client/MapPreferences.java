package org.realisticworldgen.client;

import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.client.Minecraft;
import org.realisticworldgen.atlas.MapStyle;
import org.realisticworldgen.fabric.RealisticWorldgen;
import java.nio.file.*;
import java.io.*;
import java.util.*;

/** Client map settings in {@code config/realistic-worldgen-map.properties}. Format 1 files (relief, colorblind,
 *  rotation_sensitivity, labels) are read as format 2 without loss; every value is range-checked on load. */
final class MapPreferences {
    static final int FORMAT=2;
    private final Path path;
    MapStyle style=MapStyle.defaults();
    double sensitivity=1,zoomSensitivity=1,uiScale=1;
    boolean atlasLabels=true,atmosphere=true,glow=true,labels=true,legend=true,animations=true,followAccessibility=true,showPlayer=true,showSpawn=true,showWaypoints=true,showOthers=true,controller=true;
    MapPreferences() {this(FabricLoader.getInstance().getConfigDir().resolve("realistic-worldgen-map.properties"));}
    MapPreferences(Path path) {
        this.path=path;
        if(!Files.exists(path)) return;
        try(var reader=Files.newBufferedReader(path)) {
            var p=new Properties();p.load(reader);
            style=MapStyle.parse(p,message->RealisticWorldgen.LOGGER.warn("Map preferences: {}",message));
            sensitivity=number(p,"rotation_sensitivity",1,.1,3);zoomSensitivity=number(p,"zoom_sensitivity",1,.25,3);uiScale=number(p,"ui_scale",1,.5,2);
            atlasLabels=bool(p,"atlas_labels",true);
            atmosphere=bool(p,"atmosphere",true);
            glow=bool(p,"glow",true);
            labels=bool(p,"labels",true);legend=bool(p,"legend",true);animations=bool(p,"animations",true);followAccessibility=bool(p,"follow_accessibility",true);
            showPlayer=bool(p,"show_player",true);showSpawn=bool(p,"show_spawn",true);showWaypoints=bool(p,"show_waypoints",true);
            showOthers=bool(p,"show_other_players",true);controller=bool(p,"controller",true);
        } catch(IOException|IllegalArgumentException e) {RealisticWorldgen.LOGGER.warn("Invalid map preferences; retaining safe defaults",e);}
    }
    private static double number(Properties p,String key,double fallback,double min,double max) {
        try {double value=Double.parseDouble(p.getProperty(key,Double.toString(fallback)).trim());return Double.isFinite(value)?Math.clamp(value,min,max):fallback;}
        catch(NumberFormatException e) {RealisticWorldgen.LOGGER.warn("Map preferences: invalid {}",key);return fallback;}
    }
    private static boolean bool(Properties p,String key,boolean fallback) {var v=p.getProperty(key);return v==null?fallback:Boolean.parseBoolean(v.trim());}
    /** Minecraft 26.2 has no general reduced-motion option. Its nearest accessibility setting is the menu panorama
     *  scroll speed, and a player who stops that is asking for still menus, so the map treats it as the same request. */
    boolean animate() {
        if(!animations) return false;
        var client=Minecraft.getInstance();
        return !(followAccessibility&&client!=null&&client.options.panoramaSpeed().get()<=0);
    }
    void save() {
        var p=new Properties();style.store(p);
        p.setProperty("format",Integer.toString(FORMAT));
        p.setProperty("rotation_sensitivity",Double.toString(sensitivity));p.setProperty("zoom_sensitivity",Double.toString(zoomSensitivity));p.setProperty("ui_scale",Double.toString(uiScale));
        p.setProperty("atlas_labels",Boolean.toString(atlasLabels));
        p.setProperty("atmosphere",Boolean.toString(atmosphere));
        p.setProperty("glow",Boolean.toString(glow));
        p.setProperty("labels",Boolean.toString(labels));p.setProperty("legend",Boolean.toString(legend));p.setProperty("animations",Boolean.toString(animations));
        p.setProperty("follow_accessibility",Boolean.toString(followAccessibility));p.setProperty("show_player",Boolean.toString(showPlayer));
        p.setProperty("show_spawn",Boolean.toString(showSpawn));p.setProperty("show_waypoints",Boolean.toString(showWaypoints));
        p.setProperty("show_other_players",Boolean.toString(showOthers));p.setProperty("controller",Boolean.toString(controller));
        try {
            Files.createDirectories(path.getParent());Path temporary=path.resolveSibling(path.getFileName()+".tmp");
            try(var writer=Files.newBufferedWriter(temporary)) {p.store(writer,"Realistic Worldgen planet map");}
            Files.move(temporary,path,StandardCopyOption.REPLACE_EXISTING);
        } catch(IOException e) {RealisticWorldgen.LOGGER.warn("Cannot save map preferences",e);}
    }
}
