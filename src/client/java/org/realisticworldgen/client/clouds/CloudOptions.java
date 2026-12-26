package org.realisticworldgen.client.clouds;

import net.minecraft.client.OptionInstance;
import net.minecraft.client.gui.components.Tooltip;
import net.minecraft.network.chat.Component;
import org.realisticworldgen.client.clouds.CloudOptionValues.CloudDetail;
import org.realisticworldgen.client.clouds.CloudOptionValues.CloudStyle;
import org.realisticworldgen.client.clouds.CloudOptionValues.Status;
import org.realisticworldgen.client.clouds.style.a.SmoothCloudTransitions;
import org.realisticworldgen.fabric.RealisticWorldgen;

import java.lang.reflect.Method;
import java.util.List;
import java.util.function.Consumer;

/** CR19. The cloud options in Video Settings, in Quality after Cloud Distance (CLOUD-RENDERER.md 3.1): Cloud Style,
 *  Cloud Detail and Smooth Cloud Transitions. They are the game's own {@link OptionInstance}s, so the screen lays them out, and options.txt
 *  saves them through the same visitor the wave options use.
 *
 *  The label and tooltip read the {@link Status} that the style router publishes (CR20). Until one is published, the
 *  label reads the chosen style unchanged. Changing a value calls the listener, which is a no-op until CR20 installs
 *  the router. Client only, and the server never sees these options. */
public final class CloudOptions {
    private CloudOptions() {}

    private static volatile Status status;
    private static volatile Consumer<CloudStyle> styleListener = s -> {};
    private static volatile Consumer<CloudDetail> detailListener = d -> {};

    // AbstractCycleButton adds the option label. These callbacks provide only the value.
    public static final OptionInstance<CloudStyle> STYLE = new OptionInstance<>(
            "options.realistic_worldgen.cloudStyle",
            (CloudStyle value) -> Tooltip.create(styleTooltip(value)),
            (Component caption, CloudStyle value) -> styleValue(value),
            new OptionInstance.Enum<>(List.of(CloudStyle.values()), CloudStyle.CODEC),
            CloudStyle.VANILLA_EVOLVED,
            (CloudStyle value) -> styleListener.accept(value));

    public static final OptionInstance<CloudDetail> DETAIL = new OptionInstance<>(
            "options.realistic_worldgen.cloudDetail",
            OptionInstance.cachedConstantTooltip(Component.translatable("options.realistic_worldgen.cloudDetail.tooltip")),
            (Component caption, CloudDetail value) -> Component.translatable(value.lang()),
            new OptionInstance.Enum<>(List.of(CloudDetail.values()), CloudDetail.CODEC),
            CloudDetail.MEDIUM,
            (CloudDetail value) -> detailListener.accept(value));

    /** This preference survives changing render modes. Never rewrite it to reflect a temporary restriction. */
    public static final OptionInstance<Boolean> SMOOTH_TRANSITIONS = OptionInstance.createBoolean(
            "options.realistic_worldgen.smoothCloudTransitions",
            value -> Tooltip.create(transitionTooltip(value)),
            (caption, value) -> value && transitionStatus() != TransitionStatus.READY
                    ? Component.translatable("options.realistic_worldgen.smoothCloudTransitions.paused")
                    : OptionInstance.BOOLEAN_TO_STRING.toString(caption, value),
            false, OptionInstance.NO_ACTION);

    public enum TransitionStatus {
        READY(""), FANCY("fancy"), STYLE("style"), TRANSPARENCY("transparency"),
        BACKEND("backend"), SIZE("size"), UNAVAILABLE("unavailable");

        final String reason;
        TransitionStatus(String suffix) { reason = "options.realistic_worldgen.smoothCloudTransitions." + suffix; }

        /** Let the player turn off a stored preference while it is paused. */
        public boolean editable(boolean saved) { return this == READY || saved; }
    }

    public static TransitionStatus transitionStatus() {
        try {
            return SmoothCloudTransitions.availability();
        } catch (RuntimeException | LinkageError unavailable) {
            // Options can be read before the renderer has a device or a main target.
            return TransitionStatus.UNAVAILABLE;
        }
    }

    static Component transitionTooltip(boolean saved) {
        var result = Component.translatable("options.realistic_worldgen.smoothCloudTransitions.tooltip");
        var state = transitionStatus();
        if (state != TransitionStatus.READY) {
            result.append("\n").append(Component.translatable(state.reason));
            if (saved) result.append("\n").append(Component.translatable("options.realistic_worldgen.smoothCloudTransitions.saved"));
        }
        return result;
    }

    /** In the order they appear in Quality. */
    public static OptionInstance<?>[] screenOptions() {return new OptionInstance<?>[]{STYLE, DETAIL, SMOOTH_TRANSITIONS};}

    /** Publishes what the style router draws and why. Null clears it, so the label reads the chosen style unchanged. */
    public static void publish(Status next) {status=next;}

    /** Installs the callbacks run when a player changes a value. Null restores the no-op. */
    public static void onStyleChanged(Consumer<CloudStyle> listener) {styleListener=listener==null?s->{}:listener;}
    public static void onDetailChanged(Consumer<CloudDetail> listener) {detailListener=listener==null?d->{}:listener;}

    /** The status for a chosen style. A status that is for another choice does not apply to this one. */
    static Status statusFor(CloudStyle chosen) {
        Status s=status;
        return s!=null&&s.chosen()==chosen?s:Status.unchanged(chosen);
    }

    /** The button's value text: the chosen name, with the suffix when the drawn style differs or Fast clouds forces it,
     *  for example "Soft Volumetric (using Vanilla, Evolved)". */
    static Component styleValue(CloudStyle chosen) {
        Status s=statusFor(chosen);
        String key=s.suffixKey();
        if(key==null) return Component.translatable(chosen.lang());
        return Component.translatable(key,Component.translatable(chosen.lang()),Component.translatable(s.effective().lang()));
    }

    /** The tooltip: the description, then the reason the drawn style differs when it does. */
    static Component styleTooltip(CloudStyle chosen) {
        Component base=Component.translatable("options.realistic_worldgen.cloudStyle.tooltip");
        Status s=statusFor(chosen);
        String key=s.reasonKey();
        if(key==null) return base;
        return Component.empty().append(base).append("\n")
                .append(Component.translatable(key,Component.translatable(s.effective().lang()),Component.literal(s.detail())));
    }

    /** The key names in options.txt come from {@link CloudOptionValues}. The game's option visitor is package-private
     *  to its options class, so it is reached through its one public method, exactly as {@code WaveDistance} does. */
    private static Method process;
    private static boolean warned;

    /** Hands the cloud options to the game's option visitor, which reads them on load and writes them on save. A game
     *  that has renamed the visitor simply does not save them, and says so once. */
    public static void process(Object access) {
        try {
            if(process==null) {
                var type=Class.forName("net.minecraft.client.Options$OptionAccess");
                process=type.getMethod("process",String.class,OptionInstance.class);
                process.setAccessible(true);
            }
            process.invoke(access,CloudOptionValues.STYLE_KEY,STYLE);
            process.invoke(access,CloudOptionValues.DETAIL_KEY,DETAIL);
            process.invoke(access,CloudOptionValues.SMOOTH_TRANSITIONS_KEY,SMOOTH_TRANSITIONS);
        } catch(ReflectiveOperationException|RuntimeException e) {
            if(!warned) {warned=true;RealisticWorldgen.LOGGER.warn("Cloud options could not be saved: {}",e.toString());}
        }
    }
}
