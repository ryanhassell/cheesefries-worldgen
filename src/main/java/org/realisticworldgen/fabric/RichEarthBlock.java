package org.realisticworldgen.fabric;

import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.util.RandomSource;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.BonemealSource;
import net.minecraft.world.level.block.BonemealableBlock;
import net.minecraft.world.level.block.state.BlockState;

/** R274, R225, FR-B1. RICH EARTH: the deep dark soil of a termite mound's apron and of the ground a beaver, a spent
 *  salmon or a termite colony has enriched. (The dung beetle no longer buries anything: it only rolls its ball.)
 *
 *  R274 asks that "the soil round [a mound] is richer than the plain it stands on". It is the same soil wherever an
 *  animal carries organic matter down into the ground and mineral soil up out of it -- and R302 says that where two animals
 *  of this mod meet, the meeting is written once. So a player learns ONE thing about this world's ground rather than
 *  several, and a mound field and a beaver's pond floor are the same find.
 *
 *  Nothing vanilla is it (R225). Dirt is ordinary mineral soil; coarse dirt is gravelly and grows nothing well; rooted
 *  dirt is a hanging-root block; podzol is a conifer floor with its own grey ash band; mud is wet grey clay; and
 *  farmland is a thing a player made with a hoe. This is a black, crumb-structured, worked soil -- the termitaria
 *  ring and the beetle's brood chamber both make it, and both are ground a farmer in the real world walks a long way
 *  to plough.
 *
 *  <ul>
 *  <li>It is GOOD GROUND because it is in vanilla's own {@code minecraft:dirt} block tag, the way
 *      {@link ChurnedEarthBlock} is, and not because anything here overrides a growth check. A crop, a sapling, a
 *      flower or grass takes to it exactly as to dirt, and every mod and data pack that reasons about dirt keeps
 *      working.</li>
 *  <li>It is BETTER ground because of {@link #randomTick}: what grows on it gets a free growth step now and then,
 *      which is one bone meal's worth spread over an in-game day or so. That is R321's "grows better crops and taller
 *      grass" as something a player can measure by planting two rows, and it is deliberately SLOW -- a farm on rich
 *      earth is worth walking to, not a replacement for farming.</li>
 *  <li>It does NOT recover. Churned earth heals over because a bear's digging is a wound; this is the opposite --
 *      centuries of a colony's work, or a beaver's pond floor -- and a player who finds a patch keeps
 *      it.</li>
 *  </ul> */
public final class RichEarthBlock extends Block {
    /** One random tick in this many pushes whatever is growing on top of it one step on. At vanilla's rate that is
     *  about a bone meal a crop over an in-game day: enough that two rows planted together come apart visibly, and
     *  nowhere near enough to replace bone meal. */
    public static final int GROW_ODDS=9;

    public RichEarthBlock(Properties properties) {super(properties);}

    @Override protected boolean isRandomlyTicking(BlockState state) {return true;}
    @Override protected void randomTick(BlockState state,ServerLevel level,BlockPos pos,RandomSource random) {
        if(random.nextInt(GROW_ODDS)!=0) return;
        var above=pos.above();
        var plant=level.getBlockState(above);
        // Vanilla's own interface and vanilla's own check, so a crop, a sapling, a bush, a bamboo and anything another
        // mod added all answer for themselves whether they are ready to grow and by how much.
        if(!(plant.getBlock() instanceof BonemealableBlock growable)) return;
        // MOB and not INTERACTION: the growth is not a player pouring bone meal on a crop, it is the ground doing
        // it, and a plant that behaves differently when a mob feeds it should behave that way here too.
        if(!growable.isValidBonemealTarget(level,above,plant,BonemealSource.MOB)) return;
        if(!growable.isBonemealSuccess(level,random,above,plant,BonemealSource.MOB)) return;
        growable.performBonemeal(level,random,above,plant,BonemealSource.MOB);
    }
}
