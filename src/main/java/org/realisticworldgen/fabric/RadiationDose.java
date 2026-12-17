package org.realisticworldgen.fabric;

import com.mojang.serialization.Codec;
import net.fabricmc.fabric.api.attachment.v1.AttachmentRegistry;
import net.fabricmc.fabric.api.attachment.v1.AttachmentType;
import net.minecraft.resources.Identifier;

/** NO-13: a player's radiation dose, persistent so a visit survives a relog. A death starts the next life clean (nothing copies it).
 *  Its own class, like {@link SeasonalCanopyAttachment}: the registry call runs when the service registers, never in a plain test. */
final class RadiationDose {
    static final AttachmentType<Double> TYPE=AttachmentRegistry.createPersistent(
            Identifier.fromNamespaceAndPath(RealisticWorldgen.ID,"radiation_dose"),Codec.DOUBLE);
    private RadiationDose() {}
    static void register() {/* class initialization registers the persistent attachment */}
}
