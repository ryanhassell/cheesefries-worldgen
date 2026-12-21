package org.realisticworldgen.client;

import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.core.BlockPos;
import net.minecraft.core.particles.ParticleOptions;
import net.minecraft.server.level.ParticleStatus;
import net.minecraft.tags.FluidTags;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.phys.Vec3;
import org.realisticworldgen.client.season.SeasonalLeafColors;
import org.realisticworldgen.fabric.Heights;
import org.realisticworldgen.fabric.RiverFlow;
import org.realisticworldgen.fabric.RiverLifeContent;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Supplier;

/**
 * The upstream leaf seeder (RIVER-LIFE design 3.8, RL-18). A river should carry leaves in from upstream even where the
 * player stands under no tree, so every {@link LeafDrift#SEED_GATE} ticks this surveys up to
 * {@link LeafDrift#SEED_COLUMNS} river columns within {@link #RADIUS} blocks of the player (a current over
 * {@link LeafDrift#SEED_MIN_CURRENT}) and, at the rate {@link LeafDrift#seedWant} gives (autumn and gale, scaled by the
 * share of surveyed crowns near water), places a {@code river_leaf} already floating on one of them, moved upstream by
 * {@link LeafDrift#seedUpstream} blocks and never off the river. It fades in over 20 ticks. Purely client side, no packet;
 * the per-player "River leaves" switch and the soft cap of the particle setting both bound it.
 */
final class RiverLeafDrift implements AirEffect {
    static final int RADIUS=40;
    /** A seeded leaf must start inside the distance at which the particle removes itself. */
    static final double MAX_BIRTH_DISTANCE=44;
    private final List<int[]> columns=new ArrayList<>();
    private Object lastLevel;
    private int gate;
    private double autumn,gale;

    @Override public String name(){return "upstream river leaves";}
    @Override public double cap(){return 8;}

    @Override public double want(Air.State s) {
        // The zero river-leaf cap also excludes surveying. Forget the old
        // columns so re-enabling particles samples the current bank immediately.
        boolean minimal=s.particles==ParticleStatus.MINIMAL;
        if(s.level!=lastLevel||minimal){lastLevel=s.level;columns.clear();gate=0;}
        if(minimal)return 0;
        if(s.underwater||s.underground)return 0;
        autumn=autumnSeed(SeasonalLeafColors.enabled(),AutumnLeaves.canopyFall(s.level),s.wind,s.rain);
        gale=galeSeed(s.localWeather,s.wind,s.rain);
        double want=LeafDrift.seedWant(autumn,gale,AutumnLeaves.canopyShare(s.level));
        if(want<=0){columns.clear();return 0;}
        if(--gate<=0){gate=LeafDrift.SEED_GATE;survey(s);}
        if(columns.isEmpty())return 0;
        if(!ParticleSettings.enabled(RiverLifeContent.RIVER_LEAF)||!RiverLeafParticle.canSpawn(s.level,s.particles))return 0;
        return want;
    }

    /**
     * The autumn share of the seeding: the same gate as {@link AutumnLeaves#want}, so with the Seasonal Leaf Colors option off
     * (the default) a river carries no autumn leaves. {@code fall} is the mean leaf-fall rate of the bank crowns the canopy survey
     * saw (the season field's, SN-26). A gale stays ungated: it tears leaves off in any season.
     */
    static double autumnSeed(boolean leafColors,double fall,double wind,double rain) {
        return leafColors?AutumnLeaves.intensity(fall,wind,rain):0;
    }

    /** The upstream seeder bypasses the addon's shedding hook. Use its 4 to 17 m/s wind range here,
     *  with the same rain penalty as the crown survey. Live wind arrives in blocks per tick. */
    static double galeSeed(boolean localWeather, double wind, double rain) {
        if (!localWeather || !Double.isFinite(wind)) return 0;
        double speed = wind / AtmosphereFacade.BLOCKS_PER_TICK;
        double strong = Math.clamp((speed - 4) / (17 - 4), 0, 1);
        return strong * strong * (1 - .2 * Math.clamp(rain, 0, 1));
    }

    private void survey(Air.State s) {
        columns.clear();
        for(int n=0;n<LeafDrift.SEED_COLUMNS;n++) {
            int x=s.player.getBlockX()+s.random.nextInt(2*RADIUS+1)-RADIUS;
            int z=s.player.getBlockZ()+s.random.nextInt(2*RADIUS+1)-RADIUS;
            if(columnAt(s.level,x,z)!=null)columns.add(new int[]{x,z});
        }
    }

    /** The river column at (x, z) on a loaded level: its water surface and current, or null (no water, no river, too slow). */
    static LeafDrift.Column columnAt(ClientLevel level,int x,int z) {
        if(!level.hasChunk(x>>4,z>>4))return null;
        // R399: canopy-blind top (MOTION_BLOCKING_NO_LEAVES), so a river reach under trees still finds its water surface.
        int top=Heights.top(level,Heightmap.Types.MOTION_BLOCKING_NO_LEAVES,x,z);
        var pos=new BlockPos(x,top,z);
        var fluid=level.getFluidState(pos);
        if(!fluid.is(FluidTags.WATER))return null;
        Vec3 u=RiverFlow.velocity(level,pos);
        if(u==null||Math.hypot(u.x,u.z)<LeafDrift.SEED_MIN_CURRENT)return null;
        return new LeafDrift.Column(top+fluid.getHeight(level,pos),u.x,u.z);
    }

    @Override public void emit(Air.State s,double share) {
        if(columns.isEmpty())return;
        int count=Air.count(s,share);
        for(int n=0;n<count;n++) {
            int[] c=columns.get(s.random.nextInt(columns.size()));
            double[] at=LeafDrift.seedPoint(c[0],c[1],(x,z)->columnAt(s.level,x,z));
            if(at==null||Math.hypot(at[0]-s.x,at[1]-s.z)>MAX_BIRTH_DISTANCE)continue;
            Minecraft.getInstance().particleEngine.createParticle(option(s,at),at[0],at[2]-LeafDrift.HOLD_BELOW_SURFACE,at[1],
                    s.windX,RiverLeafParticle.SEEDED,s.windZ);
        }
    }

    /**
     * Autumn leaves wear the colour of the bank crowns that shed them (SN-26, {@link #autumnOption}), in proportion to how much
     * of the shedding is autumn; the rest are tinted like the foliage on the bank.
     */
    private ParticleOptions option(Air.State s,double[] at) {
        double total=autumn*LeafDrift.SEED_AUTUMN+gale*LeafDrift.SEED_GALE;
        Supplier<ParticleOptions> tinted=()->RiverLeafParticle.option(RiverLeafParticle.Kind.TINTED,
                s.level.getClientLeafTintColor(BlockPos.containing(at[0],at[2],at[1])));
        if(total>0&&s.random.nextDouble()<autumn*LeafDrift.SEED_AUTUMN/total)
            return autumnOption(AutumnLeaves.canopyRiver(s.level),s.random.nextDouble(),tinted);
        return tinted.get();
    }

    /**
     * The river leaf of an autumn seed: one of the shedding bank crowns' own options (a tinted leaf in the colour the crown shows
     * with the Seasonal Leaf Colors option on, or the poplar sprite of a poplar crown), chosen by {@code r} in [0, 1); the
     * {@code fallback} (the foliage tint at the river) when the survey saw no shedding crown near water. Never a fixed poplar.
     */
    static ParticleOptions autumnOption(List<ParticleOptions> canopy,double r,Supplier<ParticleOptions> fallback) {
        if(canopy==null||canopy.isEmpty())return fallback.get();
        return canopy.get(Math.min(canopy.size()-1,(int)(Math.clamp(r,0,1)*canopy.size())));
    }
}
