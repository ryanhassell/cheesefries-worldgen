package org.realisticworldgen.fabric;

import net.fabricmc.fabric.api.attachment.v1.AttachmentRegistry;
import net.fabricmc.fabric.api.attachment.v1.AttachmentType;
import net.minecraft.resources.Identifier;

/** Runtime-only registry boundary; the provenance codec stays usable in plain source-model tests. */
final class SeasonalCanopyAttachment {
    static final AttachmentType<SeasonalCanopyChunkProvenance.State> TYPE=AttachmentRegistry.createPersistent(
            Identifier.fromNamespaceAndPath(RealisticWorldgen.ID,"seasonal_canopy_provenance"),
            SeasonalCanopyChunkProvenance.CODEC);
    private SeasonalCanopyAttachment() {}
    static void register() {/* class initialization registers the persistent attachment */}
}
