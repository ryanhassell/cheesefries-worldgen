package org.realisticworldgen.client;

import com.mojang.blaze3d.vertex.PoseStack;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.renderer.SubmitNodeCollector;
import net.minecraft.client.renderer.entity.EntityRenderer;
import net.minecraft.client.renderer.entity.EntityRendererProvider;
import net.minecraft.client.renderer.entity.state.FallingBlockRenderState;
import net.minecraft.client.renderer.state.level.CameraRenderState;
import net.minecraft.core.BlockPos;
import org.joml.Quaternionf;
import org.realisticworldgen.fabric.VolcanicBombEntity;

/**
 * VOLCANOES-V2 card VO-11: draws a volcanic bomb as a tumbling vanilla magma block, the way {@code FallingBlockRenderer} draws a
 * falling block (same render state, same {@code submitMovingBlock}), a little smaller than a block and spun on a slanted axis so
 * no two bombs turn alike. The bomb's own smoke and ember trail are particles the entity spawns.
 */
public final class VolcanicBombRenderer extends EntityRenderer<VolcanicBombEntity, VolcanicBombRenderer.State> {
    /** The scale of the drawn block. */
    static final float SIZE = .8f;

    /** The falling-block state plus the spin. */
    public static final class State extends FallingBlockRenderState {
        float spin;
    }

    public VolcanicBombRenderer(EntityRendererProvider.Context context) {
        super(context);
        shadowRadius = .4f;
    }

    @Override
    public State createRenderState() {
        return new State();
    }

    @Override
    public void extractRenderState(VolcanicBombEntity bomb, State state, float partialTick) {
        super.extractRenderState(bomb, state, partialTick);
        var pos = BlockPos.containing(bomb.getX(), bomb.getBoundingBox().maxY, bomb.getZ());
        var moving = state.movingBlockRenderState;
        moving.randomSeedPos = bomb.blockPosition();
        moving.blockPos = pos;
        moving.blockState = VolcanicBombEntity.LOOK;
        if(bomb.level() instanceof ClientLevel level) {
            moving.biome = level.getBiome(pos);
            moving.cardinalLighting = level.cardinalLighting();
            moving.lightEngine = level.getLightEngine();
        }
        state.spin = (bomb.tickCount + partialTick) * 23f + bomb.getId() * 37f;
    }

    @Override
    public void submit(State state, PoseStack pose, SubmitNodeCollector collector, CameraRenderState camera) {
        if(state.movingBlockRenderState.blockState != null) {
            pose.pushPose();
            pose.translate(0, .4, 0);
            pose.rotate(new Quaternionf().rotateAxis((float) Math.toRadians(state.spin), .62f, .71f, .33f));
            pose.scale(SIZE, SIZE, SIZE);
            pose.translate(-.5, -.5, -.5);
            collector.submitMovingBlock(pose, state.movingBlockRenderState, state.outlineColor);
            pose.popPose();
        }
        super.submit(state, pose, collector, camera);
    }
}
