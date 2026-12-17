package org.realisticworldgen.fabric;

import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.util.RandomSource;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.LevelReader;
import net.minecraft.world.level.block.BonemealSource;
import net.minecraft.world.level.block.SeagrassBlock;
import net.minecraft.world.level.block.state.BlockState;

/** R216. Tube worms (Riftia pachyptila): a bush of white tubes with blood-red plumes, standing in the warm water that seeps
 *  out round a vent's chimneys, where the bacteria living inside them turn hydrogen sulfide into food. Nothing vanilla is
 *  honest for them: tube coral is a blue reef coral of warm, sunlit shallows, and seagrass is a flowering plant. So a block
 *  of their own, drawn on a cross like seagrass and living, as seagrass does, only in water: vanilla's seagrass block is the
 *  behaviour (it holds its water, needs a sturdy floor, breaks to shears). Bone meal does not grow them: they are animals. */
public final class TubeWormBlock extends SeagrassBlock {
    public TubeWormBlock(Properties properties) {super(properties);}
    @Override public boolean isValidBonemealTarget(LevelReader level,BlockPos pos,BlockState state,BonemealSource source) {return false;}
    @Override public boolean isBonemealSuccess(Level level,RandomSource random,BlockPos pos,BlockState state,BonemealSource source) {return false;}
    @Override public void performBonemeal(ServerLevel level,RandomSource random,BlockPos pos,BlockState state,BonemealSource source) {}
}
