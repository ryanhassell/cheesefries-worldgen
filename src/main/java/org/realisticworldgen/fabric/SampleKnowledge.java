package org.realisticworldgen.fabric;

import com.mojang.serialization.Codec;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import net.fabricmc.fabric.api.attachment.v1.AttachmentRegistry;
import net.fabricmc.fabric.api.attachment.v1.AttachmentSyncPredicate;
import net.fabricmc.fabric.api.attachment.v1.AttachmentTarget;
import net.fabricmc.fabric.api.attachment.v1.AttachmentType;
import net.fabricmc.fabric.api.networking.v1.ServerPlayConnectionEvents;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.resources.Identifier;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import org.realisticworldgen.fabric.ageing.GarnetPolish;

/** Tested mineral families belong to the player, independently of any stack, guide or surveyed site. */
public final class SampleKnowledge {
    private SampleKnowledge() {}

    private static final int MAX_KEYS=128,MAX_LENGTH=64;
    private static volatile AttachmentType<Set<String>> type;

    private static boolean valid(String key) {
        return key!=null&&!key.isEmpty()&&key.length()<=MAX_LENGTH&&SampleCatalog.ids().contains(key);
    }

    private static Set<String> decode(List<String> keys) {
        var found=new HashSet<String>();
        for(String key:keys) if(valid(key)) found.add(key);
        return Set.copyOf(found);
    }

    private static List<String> ordered(Set<String> keys) {
        return keys.stream().sorted().toList();
    }

    static final Codec<Set<String>> CODEC=Codec.sizeLimitedString(MAX_LENGTH).listOf(0,MAX_KEYS)
            .xmap(SampleKnowledge::decode,SampleKnowledge::ordered);
    static final StreamCodec<FriendlyByteBuf,Set<String>> STREAM=StreamCodec.of((buf,keys)->{
        if(keys.size()>MAX_KEYS) throw new IllegalArgumentException("Too many sample discoveries");
        buf.writeVarInt(keys.size());
        for(String key:ordered(keys)) buf.writeUtf(key,MAX_LENGTH);
    },buf->{
        int count=buf.readVarInt();
        if(count<0||count>MAX_KEYS) throw new IllegalArgumentException("Invalid sample discovery count");
        var keys=new java.util.ArrayList<String>(count);
        for(int i=0;i<count;i++) keys.add(buf.readUtf(MAX_LENGTH));
        return decode(keys);
    });

    public static synchronized void register() {
        if(type!=null) return;
        ServerPlayConnectionEvents.JOIN.register((handler, sender, server) -> FuseCordBlock.unlock(handler.player));
        type=AttachmentRegistry.create(Identifier.fromNamespaceAndPath(RealisticWorldgen.ID,"sample_knowledge"),
                builder->builder.persistent(CODEC).copyOnDeath().syncWith(STREAM,AttachmentSyncPredicate.targetOnly()));
    }

    /** A read never creates an attachment. Each update replaces the entire immutable snapshot. */
    public static Set<String> known(Player player) {
        var current=type;
        if(current==null||player==null||player.isRemoved()) return Set.of();
        return ((AttachmentTarget)player).getAttachedOrElse(current,Set.of());
    }

    public static boolean knows(Player player,String key) {
        return key!=null&&known(player).contains(key);
    }

    public static boolean unknown(Player player,ItemStack stack) {
        if(stack==null||stack.isEmpty()) return false;
        String key=SampleCatalog.key(stack);
        return key!=null&&!knows(player,key);
    }

    /** Called on the server thread only after a successful test, smelt or use. */
    public static boolean learn(ServerPlayer player,String key) {
        var current=type;
        if(current==null||player==null||player.isRemoved()||player.hasDisconnected()||!valid(key)) return false;
        var previous=known(player);
        if(previous.contains(key)||previous.size()>=MAX_KEYS) return false;
        var next=new HashSet<>(previous);
        next.add(key);
        ((AttachmentTarget)player).setAttached(current,Set.copyOf(next));
        if ("saltpeter".equals(key)) FuseCordBlock.unlock(player);
        GuideDiscoveries.refresh(player);
        if ("garnet".equals(key)) GarnetPolish.unlock(player);
        if ("zinc".equals(key)) Calamine.unlock(player);
        return true;
    }
}
