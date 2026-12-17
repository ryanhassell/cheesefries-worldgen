package org.realisticworldgen.fabric;

import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.util.RandomSource;
import net.minecraft.world.entity.EntitySpawnReason;
import net.minecraft.world.entity.EntityTypes;
import net.minecraft.world.entity.LightningBolt;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.phys.Vec3;
import org.realisticworldgen.mixin.ServerLevelLightningInvoker;
import org.realisticworldgen.planet.PlanetModel;

import java.util.Optional;

/** Real vanilla lightning bolts inside the actual thunderstorm cells of planet levels, and nowhere else.
 *
 *  A bolt is an ordinary {@link LightningBolt}, not a visual-only one: vanilla fire, damage and gamerules apply to it.
 *  The atmosphere decides when one falls: only a thunderstorm cell flashes, at a convective value high enough to be a
 *  storm rather than a shower. The column is an entity-ticking one 40 to 96 blocks from the player; the point struck is
 *  vanilla's own target for that column (a lightning rod, a living thing under open sky, or the MOTION_BLOCKING
 *  heightmap), and it must be under rain that is actually reaching the ground. The offset choice is {@link #pick}; the
 *  placement is in {@link #strike}, called for every flash of the atmosphere ({@link AtmosphereLightningService}). */
public final class LocalLightningService {
    /** One roll per player per this many ticks (the cadence {@link #CHANCE_PER_ROLL} is calibrated for). */
    public static final int ROLL_TICKS=40;
    /** A storm must be at least this convective before it strikes at all. */
    public static final double MIN_CONVECTIVE=.5;
    /** Chance per roll at full convection, before the rain-exposure check in {@link #strike}. With 40-tick rolls this is
     *  about one strike per 50 s for one player; the exposure check can only lower that, so a storm that is only partly
     *  over rain strikes less often than this. */
    public static final double CHANCE_PER_ROLL=.04;
    /** Strike distance from the player, in blocks. The lower bound keeps a bolt out of the player's own space. */
    public static final double MIN_DISTANCE=40,MAX_DISTANCE=96;

    /** An offset from the player in Minecraft X and Z. */
    public record Strike(double dx,double dz) {}

    private LocalLightningService() {}

    /** Probability that one roll strikes. Zero unless the event thunders and the storm is convective enough. */
    static double chance(boolean thunder,double convective) {
        if(!thunder||!(convective>=MIN_CONVECTIVE))return 0;
        return CHANCE_PER_ROLL*Math.min(1,convective);
    }

    /** One roll: empty most of the time, otherwise a strike offset of {@link #MIN_DISTANCE} to {@link #MAX_DISTANCE}
     *  blocks in a random direction. */
    public static Optional<Strike> pick(RandomSource random,double convective,boolean thunder) {
        double chance=chance(thunder,convective);
        if(chance<=0||random.nextDouble()>=chance)return Optional.empty();
        double angle=random.nextDouble()*Math.PI*2;
        double distance=MIN_DISTANCE+random.nextDouble()*(MAX_DISTANCE-MIN_DISTANCE);
        return Optional.of(new Strike(Math.cos(angle)*distance,Math.sin(angle)*distance));
    }

    /** Places one vanilla bolt where vanilla would put it for this column: the target is found by the game's own
     *  lookup ({@link ServerLevelLightningInvoker}), so a lightning rod or a living thing under open sky draws the bolt
     *  to itself exactly as it does in any other storm. Returns false, and spawns nothing, unless the column and the
     *  target both tick entities (a bolt added to a chunk that does not tick never strikes) and the target is under rain.
     *  The column is checked before the lookup, because the lookup reads the heightmap of the column it is given. */
    static boolean strike(ServerLevel level,PlanetModel model,double x,double z) {
        int bx=(int)Math.floor(x),bz=(int)Math.floor(z);
        if(!level.isPositionEntityTicking(new BlockPos(bx,0,bz)))return false;
        int y=Heights.free(level,Heightmap.Types.MOTION_BLOCKING,bx,bz);
        if(y<level.getMinY()||y>level.getMaxY())return false;
        var invoker=(ServerLevelLightningInvoker)(Object)level;
        BlockPos target=invoker.realisticWorldgen$findLightningTargetAround(new BlockPos(bx,y,bz));
        if(target==null||target.getY()<level.getMinY()||target.getY()>level.getMaxY())return false;
        if(!level.isPositionEntityTicking(target))return false;
        if(PlanetBlockPrecipitation.at(level,model,target)!=Biome.Precipitation.RAIN)return false;
        LightningBolt bolt=EntityTypes.LIGHTNING_BOLT.create(level,EntitySpawnReason.EVENT);
        if(bolt==null)return false;
        Vec3 at=Vec3.atBottomCenterOf(target);
        bolt.snapTo(at.x,at.y,at.z,0,0);
        return level.addFreshEntity(bolt);
    }
}
