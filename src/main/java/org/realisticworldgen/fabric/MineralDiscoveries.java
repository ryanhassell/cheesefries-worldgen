package org.realisticworldgen.fabric;

import com.mojang.serialization.Codec;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import net.fabricmc.fabric.api.attachment.v1.AttachmentRegistry;
import net.fabricmc.fabric.api.attachment.v1.AttachmentTarget;
import net.fabricmc.fabric.api.attachment.v1.AttachmentType;
import net.fabricmc.fabric.api.event.player.PlayerBlockBreakEvents;
import net.fabricmc.fabric.api.networking.v1.PayloadTypeRegistry;
import net.fabricmc.fabric.api.networking.v1.ServerPlayConnectionEvents;
import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking;
import net.minecraft.core.BlockPos;
import net.minecraft.resources.Identifier;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.LevelChunk;
import org.realisticworldgen.planet.Deposits.Ore;

/** Accept only a clicked specimen, a completed break or a successful local survey table sample.
 * Player-placed ores have a server-only exclusion on the containing chunk. */
public final class MineralDiscoveries {
    private MineralDiscoveries() {}
    private static AttachmentType<ProspectingLog> history;
    private static AttachmentType<Set<Long>> placed;

    static void register() {
        history=AttachmentRegistry.create(Identifier.fromNamespaceAndPath(RealisticWorldgen.ID,"mineral_sites"),
                b->b.persistent(ProspectingLog.CODEC).copyOnDeath());
        placed=AttachmentRegistry.createPersistent(Identifier.fromNamespaceAndPath(RealisticWorldgen.ID,"placed_ores"),
                Codec.LONG.listOf().xmap(Set::copyOf,List::copyOf));
        PayloadTypeRegistry.clientboundPlay().register(ProspectingLog.TYPE,ProspectingLog.STREAM);
        ServerPlayConnectionEvents.JOIN.register((listener,sender,server)->send(listener.player,history(listener.player)));
        PlayerBlockBreakEvents.AFTER.register((level,player,pos,state,entity)->{
            if(player instanceof ServerPlayer server) specimen(server,pos,state,true);
        });
    }

    static ProspectingLog history(ServerPlayer player) {
        return ((AttachmentTarget)player).getAttachedOrElse(history,ProspectingLog.EMPTY);
    }
    private static void send(ServerPlayer player,ProspectingLog log) {
        if(player.connection!=null&&ServerPlayNetworking.canSend(player,ProspectingLog.TYPE))
            ServerPlayNetworking.send(player,log);
    }

    private static LevelChunk loaded(ServerLevel level,BlockPos pos) {
        return level.getChunkSource().getChunkNow(pos.getX()>>4,pos.getZ()>>4);
    }
    private static void edit(LevelChunk chunk,BlockPos pos,boolean add) {
        var target=(AttachmentTarget)chunk;
        var prior=target.getAttachedOrElse(placed,Set.of());
        if(prior.contains(pos.asLong())==add) return;
        var next=new HashSet<>(prior);
        if(add) next.add(pos.asLong()); else next.remove(pos.asLong());
        if(next.isEmpty()) target.removeAttached(placed);
        else target.setAttached(placed,Set.copyOf(next));
        chunk.markUnsaved();
    }

    /** Called after a successful BlockItem placement, even for silk-touched vanilla ores. */
    public static void placed(ServerLevel level,BlockPos pos,Block block) {
        if(HostOreContent.oreOf(block)==null) return;
        var chunk=loaded(level,pos);
        if(chunk!=null&&chunk.getBlockState(pos).is(block)) edit(chunk,pos,true);
    }

    // Track garden plants only on live chunks. Remove the exclusion even on a washout.
    public static void changedIndicator(LevelChunk chunk,BlockPos pos,BlockState before,BlockState after) {
        if(IndicatorFlowers.species(after.getBlock())!=null) edit(chunk,pos,true);
        else if(IndicatorFlowers.species(before.getBlock())!=null) edit(chunk,pos,false);
    }

    /** Live chunk writes only. Keep the mark on the new quartzite, never on ore or a natural neighbour.
     *  A shoulder over ordinary stone can restore a two-block reading just as a new cap can.
     *  Ignore ordinary walls and never look across a generating chunk edge. */
    public static void changedRib(LevelChunk chunk,BlockPos pos,BlockState before,BlockState after,int sea) {
        if(before.is(TepuiContent.QUARTZITE)&&pos.getY()>=sea) edit(chunk,pos,false);
        if(after.is(Blocks.CALCITE)||after.is(GreisenContent.GREISEN)) {
            var cap=pos.above();
            if(cap.getY()>=sea&&chunk.getBlockState(cap).is(TepuiContent.QUARTZITE)) edit(chunk,cap,true);
        } else if(after.is(TepuiContent.QUARTZITE)&&pos.getY()>=sea&&nearContact(pos,p->{
            if(!chunk.getBlockState(p).is(TepuiContent.QUARTZITE)) return false;
            var foot=chunk.getBlockState(p.below());
            return foot.is(Blocks.CALCITE)||foot.is(GreisenContent.GREISEN);
        })) edit(chunk,pos,true);
    }

    static boolean nearContact(BlockPos pos,java.util.function.Predicate<BlockPos> contact) {
        int r=QuartzRibs.ARM;
        for(int dx=-r;dx<=r;dx++) for(int dz=-r;dz<=r;dz++) {
            if(Math.abs(dx)+Math.abs(dz)>r) continue;
            var p=pos.offset(dx,0,dz);
            if((p.getX()>>4)!=(pos.getX()>>4)||(p.getZ()>>4)!=(pos.getZ()>>4)) continue;
            if(contact.test(p)) return true;
        }
        return false;
    }

    /** The same chunk-local exclusion covers replacement sand at the two possible surf depths.
     * No terrain query on a placement. Mining and rebuilding a beach cannot restore a natural sample. */
    public static void placedSand(LevelChunk chunk,BlockPos pos,int sea) {
        if(pos.getY()>=sea-2&&pos.getY()<sea) edit(chunk,pos,true);
    }

    // The same saved exclusion applies to an inspected specimen and a merchant's survey.
    static boolean wasPlaced(LevelChunk chunk,long pos) {
        var exclusions=((AttachmentTarget)chunk).getAttached(placed);
        return exclusions!=null&&exclusions.contains(pos);
    }

    static void specimen(ServerPlayer player,BlockPos pos,BlockState state,boolean broken) {
        var ore=HostOreContent.oreOf(state.getBlock());
        if(ore!=null) confirm(player,pos,ore,broken);
    }

    static void surveyed(ServerPlayer player,SurveyTable.Lead lead,SurveyTable.Sample sample) {
        confirm(player,new BlockPos(lead.x(),sample.top()-sample.depth(),lead.z()),lead.ore(),false);
    }

    private static void confirm(ServerPlayer player,BlockPos pos,Ore ore,boolean broken) {
        if(player.isSpectator()||!player.isAlive()) return;
        var level=player.level();
        var chunk=loaded(level,pos);
        if(chunk==null) return;
        if(wasPlaced(chunk,pos.asLong())) {
            if(broken) edit(chunk,pos,false);
            return;
        }
        String dimension=level.dimension().identifier().toString();
        if(dimension.length()>128) return;
        var old=history(player);
        var next=old.discover(new ProspectingLog.Site(ore.id(),dimension,pos.getX(),pos.getZ()));
        if(next==old) return;
        ((AttachmentTarget)player).setAttached(history,next);
        send(player,next);
    }
}
