package org.realisticworldgen.fabric;

import java.util.function.Function;
import java.util.function.Predicate;
import java.util.function.Supplier;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.phys.Vec3;
import org.realisticworldgen.planet.Deposits.Ore;

/** Iron and copper can occur both in bedrock and in isolated boulders. A piece of
 *  raw metal or a nugget identifies the metal only. Test the exposed face itself. */
final class OutcropCheck {
    private OutcropCheck() {}
    static final String KEY="message."+RealisticWorldgen.ID+".outcrop.";

    static Ore reference(ItemStack sample) {
        if(sample.is(Items.RAW_COPPER)||sample.is(Items.COPPER_NUGGET)) return Ore.COPPER;
        if(sample.is(Items.RAW_IRON)||sample.is(Items.IRON_NUGGET)) return Ore.IRON;
        return null;
    }

    static boolean equipped(InteractionHand hand,boolean sneaking,boolean spectator,ItemStack sample,BlockState state) {
        if(hand!=InteractionHand.MAIN_HAND||sneaking||spectator||reference(sample)==null) return false;
        var ore=HostOreContent.oreOf(state.getBlock());
        return ore==Ore.COPPER||ore==Ore.IRON;
    }

    // Do not fall through to the ordinary ore inspection. It records a discovery.
    static boolean silent(boolean creative,ResourceKey<Level> dimension) {
        return creative||dimension!=Level.OVERWORLD;
    }

    private static Block host(Block block) {
        if(block==Blocks.IRON_ORE||block==Blocks.COPPER_ORE) return Blocks.STONE;
        if(block==Blocks.DEEPSLATE_IRON_ORE||block==Blocks.DEEPSLATE_COPPER_ORE) return Blocks.DEEPSLATE;
        return HostOreContent.hostOf(BuiltInRegistries.BLOCK.getKey(block).toString());
    }

    static Component inspect(ServerLevel level,BlockPos pos,BlockState state,ItemStack sample) {
        var ore=HostOreContent.oreOf(state.getBlock());
        if(reference(sample)!=ore) return Component.translatable(KEY+"different");
        if(level.dimension()!=Level.OVERWORLD||!(level.getChunkSource().getGenerator() instanceof PlanetChunkGenerator gen))
            return FieldSurvey.text("unsupported");
        var chunk=level.getChunkSource().getChunkNow(pos.getX()>>4,pos.getZ()>>4);
        if(chunk==null||chunk.getBlockState(pos)!=state) return FieldSurvey.text("unready");
        var rock=host(state.getBlock());
        if(rock==null) return FieldSurvey.text("unready");
        return compare(MineralDiscoveries.wasPlaced(chunk,pos.asLong()),ore,rock.getName(),
                ()->FieldSurvey.verify(gen,pos,state,ore));
    }

    // A face can lose its first fleck to the pick. Read only an exposed neighbour
    // of this exact host. No lode or site is inferred from a detached block.
    static Component edge(Player player,BlockPos pos,BlockState state,ItemStack sample) {
        var metal=reference(sample);
        var level=player.level();
        if(metal==null||player.isShiftKeyDown()||player.isSpectator()||!player.mayBuild()
                ||silent(player.isCreative(),level.dimension())) return null;
        var block=HostOreContent.of(metal,state.getBlock());
        if(block==null) return null;
        var source=level.getChunkSource();
        int x=pos.getX()>>4,z=pos.getZ()>>4;
        var here=source.getChunkNow(x,z);
        if(here==null||here.getBlockState(pos)!=state) return null;
        Function<BlockPos,LevelChunk> loadedChunk=p->(p.getX()>>4)==x&&(p.getZ()>>4)==z
                ?here:source.getChunkNow(p.getX()>>4,p.getZ()>>4);
        Function<BlockPos,BlockState> loaded=p->{
            var chunk=loadedChunk.apply(p);
            return chunk==null?null:chunk.getBlockState(p);
        };
        var line=edge(pos,state.getBlock(),metal,block,player.getEyePosition(),player.getLookAngle(),
                player.blockInteractionRange(),loaded,p->{
                    if(level.isClientSide()) return false;
                    var chunk=loadedChunk.apply(p);
                    return chunk==null||MineralDiscoveries.wasPlaced(chunk,p.asLong());
                });
        if(line!=null&&level instanceof ServerLevel server
                &&!(server.getChunkSource().getGenerator() instanceof PlanetChunkGenerator)) return FieldSurvey.text("unsupported");
        return line;
    }

    static Component edge(BlockPos pos,Block rock,Ore metal,Block block,Vec3 eye,Vec3 look,double reach,
                          Function<BlockPos,BlockState> loaded,Predicate<BlockPos> placed) {
        boolean rebuilt=false;
        for(var side:Direction.values()) {
            var p=pos.relative(side);
            if(eye.distanceToSqr(Vec3.atCenterOf(p))>reach*reach) continue;
            var target=loaded.apply(p);
            if(target==null||!target.is(block)||!RibBearing.visible(eye,look,p,block,loaded)) continue;
            if(placed.test(p)) {rebuilt=true;continue;}
            var direction=Component.translatable(switch(side) {
                case UP -> KEY+"above";
                case DOWN -> KEY+"below";
                default -> SalmonReading.KEY+side.getName();
            });
            return Component.translatable(KEY+"edge",ProspectingMap.mineral(metal),rock.getName(),direction);
        }
        return rebuilt?Component.translatable(KEY+"placed"):null;
    }

    static Component compare(boolean placed,Ore ore,Component rock,Supplier<Boolean> witness) {
        if(placed) return Component.translatable(KEY+"placed");
        var fits=witness.get();
        if(fits==null) return FieldSurvey.text("unready");
        return Component.translatable(KEY+(fits?"fits":"loose"),ProspectingMap.mineral(ore),rock);
    }
}
