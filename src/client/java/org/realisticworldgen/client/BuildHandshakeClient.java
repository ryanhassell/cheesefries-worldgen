package org.realisticworldgen.client;

import net.fabricmc.fabric.api.client.networking.v1.ClientConfigurationNetworking;
import net.minecraft.network.chat.Component;
import org.realisticworldgen.fabric.BuildHandshake;

/** Client half of the build handshake: compare with the server numbers, leave with a readable message on a mismatch, else answer. */
public final class BuildHandshakeClient {
    private BuildHandshakeClient() {}

    public static void register() {
        ClientConfigurationNetworking.registerGlobalReceiver(BuildHandshake.Hello.TYPE,(hello,context)->{
            var local=BuildHandshake.local();
            var message=BuildHandshake.refusal(hello.info(),local);
            if(message!=null)context.packetListener().handleDisconnect(new net.minecraft.network.protocol.common.ClientboundDisconnectPacket(Component.literal(message)));
            else context.responseSender().sendPacket(new BuildHandshake.Reply(local));
        });
    }
}
