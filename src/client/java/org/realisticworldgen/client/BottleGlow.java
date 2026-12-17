package org.realisticworldgen.client;

import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.core.BlockPos;
import net.minecraft.world.InteractionHand;
import org.realisticworldgen.fabric.BioBayContent;
import org.realisticworldgen.fabric.BottledBioluminescenceItem;

/** R212. A bottle of bioluminescence held in the dark glimmers: the plankton flash as the water in it rocks, now and then while
 *  its holder stands, more while they walk or turn. Drawn round the hand of every player within {@link #RADIUS} blocks holding
 *  one where the light at their eyes is {@link #DIM} or less, so it shows at night and under a roof, as the bay's own glow
 *  does, with a little more leeway, since the bottle is held close. Nothing is lit. */
final class BottleGlow {
    private BottleGlow() {}
    static final int RADIUS=32,DIM=9;
    /** Chance of a spark a tick for a still holder, and how much each block a tick of movement adds. */
    static final float STILL=.06F,SWAY=1.6F;

    static void tick(ClientLevel level) {
        var viewer=Minecraft.getInstance().player;
        if(viewer==null||viewer.level()!=level) return;
        var random=level.getRandom();
        for(var player:level.players()) {
            if(player.distanceToSqr(viewer)>RADIUS*RADIUS||player.isInvisible()) continue;
            for(var hand:InteractionHand.values()) {
                if(!player.getItemInHand(hand).is(BioBayContent.BOTTLED_BIOLUMINESCENCE)) continue;
                if(level.getMaxLocalRawBrightness(BlockPos.containing(player.getEyePosition()))>DIM) continue;
                double moved=Math.sqrt(player.distanceToSqr(player.xo,player.yo,player.zo))+Math.abs(player.getYRot()-player.yRotO)/40;
                if(random.nextFloat()>=STILL+SWAY*moved) continue;
                var at=BottledBioluminescenceItem.hand(player,hand);
                level.addParticle(BioBayContent.BIOLUMINESCENT_SPARK,at.x+(random.nextDouble()-.5)*.1,at.y+(random.nextDouble()-.5)*.12,
                        at.z+(random.nextDouble()-.5)*.1,0,.002,0);
            }
        }
    }
}
