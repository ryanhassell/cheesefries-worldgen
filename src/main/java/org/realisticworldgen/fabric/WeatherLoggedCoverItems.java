package org.realisticworldgen.fabric;

import net.minecraft.world.level.block.sounds.BlockSoundSets;
import net.fabricmc.fabric.api.event.player.UseBlockCallback;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.Item;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.shapes.BooleanOp;
import net.minecraft.world.phys.shapes.Shapes;

/** Layer items fill a partial block's exposed cavity without replacing its native state or interactions. */
final class WeatherLoggedCoverItems {
    private WeatherLoggedCoverItems() {}

    static void register() {
        UseBlockCallback.EVENT.register((player,level,hand,hit)->{
            if(player.isSpectator()||!player.mayBuild())return InteractionResult.PASS;
            var stack=player.getItemInHand(hand);var kind=kind(stack.getItem());
            if(kind==null||stack.isEmpty())return InteractionResult.PASS;
            // Prefer the clicked cavity. If it is full, vanilla can continue the stack in the adjacent air block.
            for(var pos:new BlockPos[]{hit.getBlockPos(),hit.getBlockPos().relative(hit.getDirection())}) {
                if(!level.hasChunkAt(pos)||!level.mayInteract(player,pos))continue;
                var host=level.getBlockState(pos);var existing=WeatherLoggedCoverAccess.get(level,pos);
                var target=next(level,pos,host,existing,kind,level.getGameTime());
                if(target==null)continue;
                var volume=WeatherLoggedCoverGeometry.visualShape(level,pos,target);
                var previous=existing==null?Shapes.empty():WeatherLoggedCoverGeometry.visualShape(level,pos,existing);
                var added=Shapes.join(volume,previous,BooleanOp.ONLY_FIRST);
                if(!level.isUnobstructed(null,added.move(pos.getX(),pos.getY(),pos.getZ())))return InteractionResult.FAIL;
                if(level.isClientSide())return InteractionResult.SUCCESS;
                if(!(level instanceof ServerLevel server)||!WeatherLoggedCoverAccess.put(server,pos,target))return InteractionResult.FAIL;
                if(!player.getAbilities().instabuild)stack.shrink(1);
                var material=kind==WeatherLoggedCoverData.Kind.ICE?BlockSoundSets.GLASS:BlockSoundSets.SNOW;
                MaterialSounds.get(level,material).placeSound().ifPresent(sound->
                        level.playSound(null,pos,sound,SoundSource.BLOCKS,1,1));
                return InteractionResult.SUCCESS;
            }
            return InteractionResult.PASS;
        });
    }

    static WeatherLoggedCoverData.Kind kind(Item item) {
        if(!(item instanceof BlockItem blockItem))return null;
        if(blockItem.getBlock() instanceof IceSheetBlock)return WeatherLoggedCoverData.Kind.ICE;
        if(blockItem.getBlock()==Blocks.SNOW)return WeatherLoggedCoverData.Kind.SNOW;
        return null;
    }

    /** Absolute plan: consuming one item adds exactly one layer and retires weather ownership. */
    static WeatherLoggedCoverData.Entry next(BlockGetter level,BlockPos pos,BlockState host,
                                               WeatherLoggedCoverData.Entry existing,WeatherLoggedCoverData.Kind kind,long now) {
        if(kind!=WeatherLoggedCoverData.Kind.SNOW&&kind!=WeatherLoggedCoverData.Kind.ICE)return null;
        if(existing!=null&&(existing.host()!=host||existing.position()!=pos.asLong()))return null;
        int capacity=WeatherLoggedCoverGeometry.capacityLayers(level,pos,host,kind);
        int layers=1;
        if(existing!=null) {
            if(existing.kind()==kind)layers=existing.layers()+1;
            else if(existing.kind()!=WeatherLoggedCoverData.Kind.PUDDLE)return null;
        }
        if(layers>capacity)return null;
        return new WeatherLoggedCoverData.Entry(pos.asLong(),host,kind,layers,false,
                new WeatherLoggedCoverData.Timing(-1,-1,now));
    }
}
