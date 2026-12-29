package org.realisticworldgen.client;

import net.minecraft.client.OptionInstance;
import net.minecraft.core.particles.ParticleType;
import net.minecraft.network.chat.Component;
import org.realisticworldgen.fabric.AtmosphereContent;
import org.realisticworldgen.fabric.BioBayContent;
import org.realisticworldgen.fabric.GeyserContent;
import org.realisticworldgen.fabric.GoldPanContent;
import org.realisticworldgen.fabric.RiverLifeContent;
import org.realisticworldgen.fabric.WorldgenContent;

import java.lang.reflect.Method;
import java.util.*;

/** Client-side switches for every particle type registered by Realistic Worldgen. Each switch is a normal game option,
 *  so it is loaded from and saved to options.txt with the rest of Video Settings. */
public final class ParticleSettings {
    public enum Group {
        WORLD("options.realistic_worldgen.particles.group.world"),
        AIR("options.realistic_worldgen.particles.group.air"),
        WATER("options.realistic_worldgen.particles.group.water"),
        SKY("options.realistic_worldgen.particles.group.sky");

        final Component title;
        Group(String key) {title=Component.translatable(key);}
        public Component title() {return title;}
    }
    public record Entry(Group group,String id,ParticleType<?> type,OptionInstance<Boolean> option) {}

    private static Entry entry(Group group,String id,ParticleType<?> type) {
        return entry(group,id,type,"options.realistic_worldgen.particle.tooltip");
    }
    private static Entry entry(Group group,String id,ParticleType<?> type,String tooltip) {
        String key="options.realistic_worldgen.particle."+id;
        return new Entry(group,id,type,OptionInstance.createBoolean(key,
                OptionInstance.cachedConstantTooltip(Component.translatable(tooltip)),true));
    }

    /** The wisp is custom weather geometry, but keeps the existing saved video-option key. */
    private static final Entry WIND_WISP=entry(Group.AIR,"wind_trace",null);
    /** SV-8a: the tornado funnel and its debris are custom weather geometry too (no particle type). */
    private static final Entry TORNADO_FUNNEL=entry(Group.SKY,"tornado_funnel",null);
    private static final Entry TORNADO_DEBRIS=entry(Group.SKY,"tornado_debris",null);

    public static final int LOOK_DEFAULT=4;
    private static final OptionInstance<Integer> TORNADO_LOOK=new OptionInstance<>("options.realistic_worldgen.tornado_look",
            OptionInstance.cachedConstantTooltip(Component.translatable("options.realistic_worldgen.tornado_look.tooltip")),
            (caption,value)->Component.translatable("options.realistic_worldgen.tornado_look."+value),
            new OptionInstance.Enum<>(List.of(0,1,2,4),com.mojang.serialization.Codec.INT),LOOK_DEFAULT,value->{});
    private static final List<Entry> ENTRIES=List.of(
            entry(Group.WORLD,"glow_worm_drip_hang",WorldgenContent.GLOW_WORM_DRIP_HANG),
            entry(Group.WORLD,"glow_worm_drip_fall",WorldgenContent.GLOW_WORM_DRIP_FALL),
            entry(Group.WORLD,"glow_worm_drip_land",WorldgenContent.GLOW_WORM_DRIP_LAND),
            entry(Group.WORLD,"quicksilver_drop",org.realisticworldgen.fabric.MercuryContent.QUICKSILVER_DROP),
            entry(Group.WORLD,"quicksilver_splash",org.realisticworldgen.fabric.MercuryContent.QUICKSILVER_SPLASH),
            entry(Group.WORLD,"alkali_fly",WorldgenContent.ALKALI_FLY),
            entry(Group.WORLD,"sulfur_steam",WorldgenContent.SULFUR_STEAM),
            entry(Group.WORLD,"spring_steam",WorldgenContent.SPRING_STEAM),
            entry(Group.WORLD,"geyser_spray",GeyserContent.GEYSER_SPRAY),
            entry(Group.WORLD,"vent_smoke",WorldgenContent.VENT_SMOKE),
            entry(Group.WORLD,"vent_shimmer",WorldgenContent.VENT_SHIMMER),
            entry(Group.WORLD,"lava_spatter",AtmosphereContent.LAVA_SPATTER),
            entry(Group.WORLD,"volcanic_haze",AtmosphereContent.VOLCANIC_HAZE,
                    "options.realistic_worldgen.particle.volcanic_haze.tooltip"),
            entry(Group.WATER,"bioluminescence",WorldgenContent.BIOLUMINESCENCE),
            entry(Group.WATER,"bioluminescent_spark",BioBayContent.BIOLUMINESCENT_SPARK),
            entry(Group.AIR,"breath",AtmosphereContent.BREATH),
            entry(Group.AIR,"step_puff",AtmosphereContent.STEP_PUFF),
            entry(Group.AIR,"step_grain",AtmosphereContent.STEP_GRAIN),
            entry(Group.AIR,"wisp",AtmosphereContent.WISP),
            entry(Group.AIR,"pollen",AtmosphereContent.POLLEN),
            entry(Group.AIR,"seed_fluff",AtmosphereContent.SEED_FLUFF),
            entry(Group.AIR,"midge",AtmosphereContent.MIDGE),
            entry(Group.AIR,"ember",AtmosphereContent.EMBER),
            entry(Group.AIR,"shimmer",AtmosphereContent.SHIMMER),
            entry(Group.AIR,"glint",AtmosphereContent.GLINT),
            entry(Group.AIR,"fragment",AtmosphereContent.FRAGMENT),
            WIND_WISP,
            TORNADO_FUNNEL,
            TORNADO_DEBRIS,
            entry(Group.AIR,"blow",AtmosphereContent.BLOW),
            entry(Group.AIR,"wood_chip",AtmosphereContent.WOOD_CHIP),
            entry(Group.WATER,"fog",AtmosphereContent.FOG),
            entry(Group.WATER,"sea_foam",AtmosphereContent.SEA_FOAM),
            entry(Group.WATER,"ripple",AtmosphereContent.RIPPLE),
            entry(Group.WATER,"silt",AtmosphereContent.SILT),
            entry(Group.WATER,"garnet_wash",GoldPanContent.GARNET_WASH),
            entry(Group.WATER,"rapid_spray",RiverLifeContent.RAPID_SPRAY),
            entry(Group.WATER,"river_leaf",RiverLifeContent.RIVER_LEAF),
            entry(Group.SKY,"sun_haze",AtmosphereContent.SUN_HAZE),
            entry(Group.SKY,"rainbow",AtmosphereContent.RAINBOW),
            entry(Group.SKY,"rain_streak",AtmosphereContent.RAIN_STREAK),
            entry(Group.SKY,"storm_cloud",AtmosphereContent.STORM_CLOUD),
            entry(Group.SKY,"aurora",AtmosphereContent.AURORA),
            entry(Group.SKY,"bird",AtmosphereContent.BIRD),
            entry(Group.SKY,"ash",AtmosphereContent.ASH),
            entry(Group.SKY,"ash_bed",AtmosphereContent.ASH_BED),
            entry(Group.SKY,"ash_billow",AtmosphereContent.ASH_BILLOW),
            entry(Group.SKY,"bolt",AtmosphereContent.BOLT),
            entry(Group.SKY,"sunbeam",AtmosphereContent.SUNBEAM));

    private static final Map<ParticleType<?>,OptionInstance<Boolean>> BY_TYPE;
    static {
        var byType=new IdentityHashMap<ParticleType<?>,OptionInstance<Boolean>>();
        for(var entry:ENTRIES) if(entry.type()!=null)byType.put(entry.type(),entry.option());
        // One plume alternates between unlit and vent-lit billows.
        byType.put(AtmosphereContent.ASH_BILLOW_LIT,byType.get(AtmosphereContent.ASH_BILLOW));
        BY_TYPE=Collections.unmodifiableMap(byType);
    }

    private ParticleSettings() {}
    public static List<Entry> entries() {return ENTRIES;}
    /** Vanilla and another mod's particles are deliberately absent and always pass through. */
    public static boolean enabled(ParticleType<?> type) {
        var option=BY_TYPE.get(type);return option==null||option.get();
    }
    public static boolean windWispEnabled(){return WIND_WISP.option().get();}
    public static boolean tornadoFunnelEnabled(){return TORNADO_FUNNEL.option().get();}
    public static boolean tornadoDebrisEnabled(){return TORNADO_DEBRIS.option().get();}
    /** The funnel look, 0 (A), 1 (B), 2 (C) or 4 (E, the default). */
    public static int tornadoLook(){return Math.max(0,Math.min(4,TORNADO_LOOK.get()==3?2:TORNADO_LOOK.get()));}
    public static OptionInstance<Integer> tornadoLookOption(){return TORNADO_LOOK;}

    private static Method process;
    /** Registers every switch with the game's option visitor for loading, saving and crash-report dumps. */
    public static void process(Object access) {
        try {
            if(process==null) {
                var type=Class.forName("net.minecraft.client.Options$OptionAccess");
                process=type.getMethod("process",String.class,OptionInstance.class);
                process.setAccessible(true);
            }
            for(var entry:ENTRIES) process.invoke(access,"realistic_worldgen.particle."+entry.id(),entry.option());
            process.invoke(access,"realistic_worldgen.tornado_look",TORNADO_LOOK);
        } catch(ReflectiveOperationException|RuntimeException e) {
            if(!warned) {warned=true;org.realisticworldgen.fabric.RealisticWorldgen.LOGGER.warn("Particle options could not be saved: {}",e.toString());}
        }
    }
    private static boolean warned;
}
