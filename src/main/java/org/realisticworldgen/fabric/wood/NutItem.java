package org.realisticworldgen.fabric.wood;

import net.minecraft.world.level.block.sounds.BlockSoundSets;
import org.realisticworldgen.fabric.MaterialSounds;
import net.minecraft.core.Direction;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.context.UseOnContext;
import net.minecraft.world.level.gameevent.GameEvent;

/** A spruce cone plants the same tree as a forgotten spruce cache. */
public final class NutItem extends Item {
    private final Wood.Nut nut;
    public NutItem(Wood.Nut nut,Properties properties) {super(properties);this.nut=nut;}
    public Wood.Nut nut() {return nut;}

    @Override public InteractionResult useOn(UseOnContext context) {
        if(context.getClickedFace()!=Direction.UP) return super.useOn(context);
        var level=context.getLevel();
        var soil=context.getClickedPos();
        var at=soil.above();
        if(!NutCacheBlock.soil(level,soil)) return super.useOn(context);
        if(!level.isInValidBounds(at)) return InteractionResult.FAIL;
        if(!level.getBlockState(at).isAir()) return super.useOn(context);
        var sapling=nut.sapling().defaultBlockState();
        if(!sapling.canSurvive(level,at)) return super.useOn(context);
        if(!level.isClientSide()) {
            if(!level.setBlock(at,sapling,3)) return InteractionResult.FAIL;
            MaterialSounds.get(level,BlockSoundSets.ROOTED_DIRT).placeSound().ifPresent(sound->
                    level.playSound(null,at,sound,SoundSource.BLOCKS,.6F,1.2F));
            level.gameEvent(context.getPlayer(),GameEvent.BLOCK_PLACE,at);
            if(context.getPlayer()==null||!context.getPlayer().getAbilities().instabuild) context.getItemInHand().shrink(1);
        }
        return InteractionResult.SUCCESS;
    }
}
