package org.realisticworldgen.fabric;

import com.mojang.serialization.Codec;
import net.fabricmc.fabric.api.attachment.v1.AttachmentRegistry;
import net.fabricmc.fabric.api.attachment.v1.AttachmentSyncPredicate;
import net.fabricmc.fabric.api.attachment.v1.AttachmentType;
import net.minecraft.resources.Identifier;

/** NO-13: a player's radiation dose, persistent so a visit survives a relog. A death starts the next life clean (nothing copies it).
 *  Its own class, like {@link SeasonalCanopyAttachment}: the registry call runs when the service registers, never in a plain test. */
final class RadiationDose {
    static final AttachmentType<Double> TYPE=AttachmentRegistry.createPersistent(
            Identifier.fromNamespaceAndPath(RealisticWorldgen.ID,"radiation_dose"),Codec.DOUBLE);
    // Latest reading only. Never save it, copy it on death or send it to tracking players.
    static final AttachmentType<FeverThermometerItem.Reading> READING = AttachmentRegistry.create(
            Identifier.fromNamespaceAndPath(RealisticWorldgen.ID, "fever_thermometer_reading"),
            builder -> builder.syncWith(FeverThermometerItem.Reading.STREAM, AttachmentSyncPredicate.targetOnly()));
    private RadiationDose() {}
    static void register() {/* class initialization registers the persistent attachment */}
}
