package org.realisticworldgen.fabric;

import java.util.Set;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.item.ItemStack;

/** One-way projection of personal discoveries. Pages in someone else's book never teach a family. */
public final class GuideDiscoveries {
    private GuideDiscoveries() {}

    static boolean pending(ItemStack book,Set<String> known) {
        var pages=ProspectorGuide.read(book);
        return pages!=null&&pages.include(known);
    }

    // Only the explicit table action may turn a plain book into a guide.
    static ItemStack merge(ItemStack book,Set<String> known) {
        var pages=ProspectorGuide.read(book);
        return pages!=null&&pages.include(known)?pages.write(book):ItemStack.EMPTY;
    }

    static int update(Inventory bag,Set<String> known) {
        if(known.isEmpty())return -1;
        int size=bag.getNonEquipmentItems().size();
        for(int i=0;i<=size;i++) {
            int slot=i==size?Inventory.SLOT_OFFHAND:i;
            var item=bag.getItem(slot);
            if(!ProspectorGuide.marked(item))continue;
            var pages=ProspectorGuide.read(item);
            if(pages==null)continue;
            // The first valid copy remains the target even when it is already up to date.
            if(!pages.include(known))return -1;
            bag.setItem(slot,pages.write(item));
            bag.setChanged();
            return slot;
        }
        return -1;
    }

    public static void refresh(ServerPlayer player) {
        if(player==null||player.isRemoved()||player.hasDisconnected()||!player.isAlive())return;
        var bag=player.getInventory();
        int slot=update(bag,SampleKnowledge.known(player));
        // The offhand isn't part of an open table, furnace or crafting menu.
        if(slot>=0&&player.connection!=null)player.connection.send(bag.createInventoryUpdatePacket(slot));
    }
}
