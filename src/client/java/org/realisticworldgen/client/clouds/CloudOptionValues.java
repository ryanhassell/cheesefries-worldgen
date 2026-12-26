package org.realisticworldgen.client.clouds;

import com.mojang.serialization.Codec;

import java.util.Arrays;

/** CR19. The game-free part of the cloud options (CLOUD-RENDERER.md section 3): the style and detail choices, their
 *  options.txt keys and codecs, the status the button label reads, and the splice that places the options after Cloud
 *  Distance. Nothing here imports net.minecraft, so it is checked without the game; {@link CloudOptions} wraps these
 *  values in the game's own OptionInstances. */
public final class CloudOptionValues {
    private CloudOptionValues() {}

    /** The keys in options.txt. Dots, not colons, because the file splits each line at its first colon. */
    public static final String STYLE_KEY = "realistic_worldgen.cloudStyle";
    public static final String DETAIL_KEY = "realistic_worldgen.cloudDetail";
    public static final String SMOOTH_TRANSITIONS_KEY = "realistic_worldgen.smoothCloudTransitions";

    /** The style choices. The default is A, "Vanilla, Evolved" (section 3.2). */
    public enum CloudStyle {
        VANILLA_EVOLVED("vanilla_evolved"), PUFFY_VOXEL("puffy_voxel"), SOFT_VOLUMETRIC("soft_volumetric");

        public final String key;
        CloudStyle(String key) {this.key = key;}

        /** The language key of this choice's name. */
        public String lang() {return "options.realistic_worldgen.cloudStyle." + key;}

        public static final Codec<CloudStyle> CODEC = Codec.STRING.xmap(CloudOptionValues::styleOf, v -> v.key);
    }

    /** The detail choices. The default is Medium. */
    public enum CloudDetail {
        LOW("low"), MEDIUM("medium"), HIGH("high");

        public final String key;
        CloudDetail(String key) {this.key = key;}

        /** The language key of this choice's name. */
        public String lang() {return "options.realistic_worldgen.cloudDetail." + key;}

        public static final Codec<CloudDetail> CODEC = Codec.STRING.xmap(CloudOptionValues::detailOf, v -> v.key);
    }

    /** Why the drawn style is not the chosen one. NONE means the two agree and the label reads as chosen. */
    public enum Reason {NONE, FAST_CLOUDS, PREPARING, FALLBACK}

    /** The style chosen by the player, the style actually drawn, and why. Written by the style router (CR20); until
     *  it publishes one, the label reads the chosen style unchanged. Null fields are read as the defaults, so a status
     *  never throws in a render path. */
    public record Status(CloudStyle chosen, CloudStyle effective, Reason reason, String detail) {
        public Status {
            if(chosen==null) chosen=CloudStyle.VANILLA_EVOLVED;
            if(effective==null) effective=chosen;
            if(reason==null) reason=Reason.NONE;
            if(detail==null) detail="";
        }

        public static Status unchanged(CloudStyle chosen) {return new Status(chosen,chosen,Reason.NONE,"");}

        /** Whether the button label carries a suffix such as "(using Vanilla, Evolved)". */
        public boolean differs() {return suffixKey()!=null;}

        /** The language key of the label suffix, with %1$s the chosen name and %2$s the drawn one, or null. A FAST
         *  suffix wins even when the drawn style equals the chosen one, because vanilla's Fast clouds set it. */
        public String suffixKey() {
            if(reason==Reason.FAST_CLOUDS) return "options.realistic_worldgen.cloudStyle.fast";
            if(reason==Reason.PREPARING) return "options.realistic_worldgen.cloudStyle.preparing";
            if(reason==Reason.FALLBACK || effective!=chosen) return "options.realistic_worldgen.cloudStyle.fallback";
            return null;
        }

        /** The language key of the reason line added to the tooltip, or null when there is none. %1$s is the drawn
         *  style's name and %2$s the detail text. */
        public String reasonKey() {
            if(reason==Reason.FAST_CLOUDS) return "options.realistic_worldgen.cloudStyle.reason.fast";
            if(reason==Reason.PREPARING) return "options.realistic_worldgen.cloudStyle.reason.preparing";
            if(reason==Reason.FALLBACK || effective!=chosen) return "options.realistic_worldgen.cloudStyle.reason.fallback";
            return null;
        }
    }

    /** The choice for a missing or unknown key: the default. Never throws. */
    public static CloudStyle styleOf(String key) {
        for(CloudStyle s:CloudStyle.values()) if(s.key.equals(key)) return s;
        return CloudStyle.VANILLA_EVOLVED;
    }

    /** The choice for a missing or unknown key: the default. Never throws. */
    public static CloudDetail detailOf(String key) {
        for(CloudDetail d:CloudDetail.values()) if(d.key.equals(key)) return d;
        return CloudDetail.MEDIUM;
    }

    /** Returns a new array with {@code add} inserted directly after the first element that is {@code after} (by
     *  identity). When {@code after} is absent, {@code add} goes at the end. The inputs are not changed. */
    public static <T> T[] splice(T[] have, T[] add, T after) {
        if(add==null) return have==null?null:Arrays.copyOf(have,have.length);
        if(have==null) return Arrays.copyOf(add,add.length);
        int at=have.length;
        for(int i=0;i<have.length;i++) if(have[i]==after) {at=i+1;break;}
        var out=Arrays.copyOf(have,have.length+add.length);
        System.arraycopy(have,at,out,at+add.length,have.length-at);
        System.arraycopy(add,0,out,at,add.length);
        return out;
    }
}
