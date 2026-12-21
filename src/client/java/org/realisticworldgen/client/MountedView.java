package org.realisticworldgen.client;

import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.minecraft.client.Minecraft;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.core.BlockPos;
import org.realisticworldgen.fabric.CartographyContent;
import org.realisticworldgen.fabric.TelescopeStand;

/** Hold the view while looking away from the stand. Never put a temporary scope in a player's hand. */
public final class MountedView {
    private MountedView() {}
    private static LocalPlayer viewer;
    private static BlockPos stand;
    private static boolean captured;

    static void install() {
        CartographyContent.aim = pos -> {
            var mc = Minecraft.getInstance();
            if (mc.player == null || captured) return;
            captured = true;
            viewer = mc.player;
            stand = pos;
        };
        CartographyContent.onStand = player -> player.isLocalPlayer() && player == viewer;
        ClientTickEvents.END_CLIENT_TICK.register(MountedView::tick);
    }

    public static boolean captured() {
        return captured;
    }

    private static void tick(Minecraft mc) {
        if (!captured) return;
        if (!mc.options.keyUse.isDown() || mc.level == null || mc.player == null) captured = false;
        if (viewer == null) return;
        if (captured && mc.player == viewer && viewer.isAlive() && !viewer.isSpectator()
                && mc.isWindowActive() && mc.gui.screen() == null && mc.options.getCameraType().isFirstPerson()
                && viewer.getMainHandItem().isEmpty() && !viewer.isUsingItem()
                && viewer.isWithinBlockInteractionRange(stand, 0.0) && mc.level.hasChunkAt(stand)) {
            var state = mc.level.getBlockState(stand);
            if (state.getBlock() instanceof TelescopeStand && state.getValue(TelescopeStand.MOUNTED)) return;
        }
        // A broken stand must not cause the same press to use whatever the player is looking at.
        viewer = null;
        stand = null;
    }
}
