package org.realisticworldgen.client;

import net.minecraft.client.OptionInstance;
import net.minecraft.client.Options;
import net.minecraft.network.chat.Component;

import java.lang.reflect.Method;

/** R379. Whether water waves are drawn, and how far out: options in Video Settings, saved in options.txt with the
 *  game's own options.
 *
 *  Asked for from play: "the visuals have a very short render distance, add a slider for that in video settings". The
 *  first pass drew the swell to sixty-four blocks and nothing past it. This is a real option -- an
 *  {@link OptionInstance} the game's own options screen lays out, loads, saves and dumps into a crash report like any
 *  other -- in steps of a chunk from two to sixteen, and the waves fade out over the last quarter of it so there is no
 *  line on the sea where they stop. The water-waves toggle is the hard off switch for the layer; the distance is not a
 *  quality setting: nearer than it, everything is drawn as it would be anyway, and the quads grow with distance so the
 *  far half costs much less than the near half.
 *
 *  Client only, and nothing on the server knows it exists. */
public final class WaveDistance {
    private WaveDistance() {}
    /** The key in options.txt. A dot and not a colon, because the file splits each line at its first colon. */
    public static final String ENABLED_KEY="realistic_worldgen.waterWaves";
    public static final String KEY="realistic_worldgen.waveDistance";
    /** Chunks: two to sixteen, default eight -- 128 blocks, twice what was drawn before. */
    public static final int MIN=2,MAX=16,DEFAULT=8;

    public static final OptionInstance<Boolean> WATER_WAVES=OptionInstance.createBoolean("options.realistic_worldgen.waterWaves",
            OptionInstance.cachedConstantTooltip(Component.translatable("options.realistic_worldgen.waterWaves.tooltip")),
            true);
    public static final OptionInstance<Integer> OPTION=new OptionInstance<>("options.realistic_worldgen.waveDistance",
            OptionInstance.cachedConstantTooltip(Component.translatable("options.realistic_worldgen.waveDistance.tooltip")),
            (caption,value)->Options.genericValueLabel(caption,
                    Component.translatable("options.realistic_worldgen.waveDistance.blocks",value*16)),
            new OptionInstance.IntRange(MIN,MAX,true),DEFAULT,value->{});

    /** Whether the custom wave sheet over water is drawn. */
    public static boolean enabled() {return WATER_WAVES.get();}
    /** The wave distance in blocks. */
    public static int blocks() {return OPTION.get()*16;}

    private static Method process;
    /** Hands the option to the game's own option visitor, which reads it on load and writes it on save. The visitor's
     *  interface is package-private to the game's options class, so it is reached through the one public method it
     *  declares; a game that has renamed it simply does not save the slider, and says so once. */
    public static void process(Object access) {
        try {
            if(process==null) {
                var type=Class.forName("net.minecraft.client.Options$OptionAccess");
                process=type.getMethod("process",String.class,OptionInstance.class);
                process.setAccessible(true);
            }
            process.invoke(access,ENABLED_KEY,WATER_WAVES);
            process.invoke(access,KEY,OPTION);
        } catch(ReflectiveOperationException|RuntimeException e) {
            if(!warned) {warned=true;org.realisticworldgen.fabric.RealisticWorldgen.LOGGER.warn("Wave options could not be saved: {}",e.toString());}
        }
    }
    private static boolean warned;
}
