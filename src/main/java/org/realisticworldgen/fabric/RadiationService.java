package org.realisticworldgen.fabric;

import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.protocol.game.ClientboundSoundPacket;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.effect.MobEffectInstance;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import org.realisticworldgen.planet.Radiation;
import java.util.ArrayList;
import java.util.List;

public final class RadiationService {
    private RadiationService() {}
    /** Ticks between a dose step, and between the Geiger's draws. */
    static final int DOSE_EVERY=20,CLICK_EVERY=10;
    /** The sickness lasts this long past the step that laid it, so a missed step does not blink the icon. */
    static final int SICKNESS_TICKS=60;

    /** A draw's clicks are not sent together: they wait here, per player, and one is released every {@link #CLICK_SPACING} ticks, so the ear
     *  hears the draw spread over its ten ticks and the rate keeps rising with the field (up to five a half second). Server thread only. */
    static final int CLICK_SPACING=2;
    private static final java.util.Map<java.util.UUID,Integer> pending=new java.util.HashMap<>();

    public static void register() {
        RadiationContent.register();
        RadiationDose.register();
        ServerTickEvents.END_SERVER_TICK.register(server->{
            int tick=server.getTickCount();
            boolean dose=tick%DOSE_EVERY==0,click=tick%CLICK_EVERY==0;
            if(!dose&&!click&&pending.isEmpty()) return;
            pending.keySet().removeIf(id->server.getPlayerList().getPlayer(id)==null);
            for(ServerPlayer player:server.getPlayerList().getPlayers()) {
                if(!player.isAlive()) {pending.remove(player.getUUID());continue;}
                if(tick%CLICK_SPACING==0) releaseClick(player);
                if(!dose&&!click) continue;
                var radiation=player.level().getChunkSource().getGenerator() instanceof PlanetChunkGenerator generator
                        ?Radiation.of(generator.model()):null;
                if(dose) stepDose(player,radiation);
                if(click&&radiation!=null) clicks(player,radiation);
            }
        });
    }

    static double shield(ServerPlayer player) {
        List<Item> worn=new ArrayList<>(4);
        for(var slot:new EquipmentSlot[] {EquipmentSlot.HEAD,EquipmentSlot.CHEST,EquipmentSlot.LEGS,EquipmentSlot.FEET})
            worn.add(player.getItemBySlot(slot).getItem());
        return LeadContent.radiationShield(worn);
    }

    private static void stepDose(ServerPlayer player,Radiation radiation) {
        var sickness=RadiationContent.sickness();
        if(player.isCreative()||player.isSpectator()) {
            if(player.hasAttached(RadiationDose.TYPE)) player.removeAttached(RadiationDose.TYPE);
            if(sickness!=null) player.removeEffect(sickness);
            return;
        }
        // Only the once-per-second dose sees walls. The Geiger still locates the underlying deposit.
        double field=radiation==null?0:RadiationShield.field(player.level(),radiation,player.position());
        double radon=radiation==null?0:radiation.radonAt(player.getX(),player.getY(),player.getZ());
        List<ItemStack> held=new ArrayList<>(player.getInventory().getContainerSize());
        for(int i=0;i<player.getInventory().getContainerSize();i++) held.add(player.getInventory().getItem(i));
        double was=player.getAttachedOrElse(RadiationDose.TYPE,0.0);
        double rate=Radiation.rate(field,radon,RadiationContent.carried(held),shield(player));
        double now=Radiation.step(was,rate);
        if(now<.01) {
            if(was!=0) player.removeAttached(RadiationDose.TYPE);
        } else player.setAttached(RadiationDose.TYPE,now);
        if(sickness==null) return;
        int tier=Radiation.tier(now);
        var have=player.getEffect(sickness);
        if(tier==0) {
            if(have!=null) player.removeEffect(sickness);
            return;
        }
        // A new tier replaces the old at once, down as well as up: vanilla would hide a lower amplifier behind a higher one.
        if(have!=null&&have.getAmplifier()!=tier-1) player.removeEffect(sickness);
        player.addEffect(new MobEffectInstance(sickness,SICKNESS_TICKS,tier-1,true,false,true));
    }

    private static void clicks(ServerPlayer player,Radiation radiation) {
        if(!(player.getMainHandItem().getItem()==RadiationContent.GEIGER||player.getOffhandItem().getItem()==RadiationContent.GEIGER)) return;
        double field=Math.min(1,radiation.fieldAt(player.getX(),player.getY(),player.getZ())+radiation.radonAt(player.getX(),player.getY(),player.getZ()));
        var random=player.getRandom();
        int n=Radiation.clicks(field,random.nextDouble());
        if(n>0) pending.merge(player.getUUID(),n,(a,b)->Math.min(a+b,Radiation.CLICK_CAP));
    }

    /** One queued click to a player, if any (and the counter is still in a hand; otherwise the queue is dropped). */
    private static void releaseClick(ServerPlayer player) {
        Integer n=pending.get(player.getUUID());
        if(n==null) return;
        if(!(player.getMainHandItem().getItem()==RadiationContent.GEIGER||player.getOffhandItem().getItem()==RadiationContent.GEIGER)||n<=1) pending.remove(player.getUUID());
        else pending.put(player.getUUID(),n-1);
        if(!(player.getMainHandItem().getItem()==RadiationContent.GEIGER||player.getOffhandItem().getItem()==RadiationContent.GEIGER)) return;
        var random=player.getRandom();
        var click=BuiltInRegistries.SOUND_EVENT.wrapAsHolder(SoundEvents.COMPARATOR_CLICK);
        player.connection.send(new ClientboundSoundPacket(click,SoundSource.PLAYERS,player.getX(),player.getY(),player.getZ(),
                .35F,1.7F+random.nextFloat()*.5F,random.nextLong()));
    }
}
