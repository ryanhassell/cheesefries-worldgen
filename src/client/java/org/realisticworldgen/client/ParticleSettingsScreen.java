package org.realisticworldgen.client;

import net.minecraft.client.Options;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.gui.screens.options.OptionsSubScreen;
import net.minecraft.network.chat.Component;

/** Scrollable Video Settings submenu containing all of the mod's particle switches. */
public final class ParticleSettingsScreen extends OptionsSubScreen {
    public ParticleSettingsScreen(Screen parent,Options options) {
        super(parent,options,Component.translatable("options.realistic_worldgen.particles.title"));
    }
    @Override protected void addOptions() {
        for(var group:ParticleSettings.Group.values()) {
            list.addHeader(group.title());
            list.addSmall(ParticleSettings.entries().stream().filter(entry->entry.group()==group)
                    .map(ParticleSettings.Entry::option).toArray(net.minecraft.client.OptionInstance<?>[]::new));
            if(group==ParticleSettings.Group.SKY) list.addSmall(ParticleSettings.tornadoLookOption());
        }
    }
}
