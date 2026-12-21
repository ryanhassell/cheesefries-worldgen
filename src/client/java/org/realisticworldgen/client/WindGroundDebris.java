package org.realisticworldgen.client;

import net.minecraft.client.Minecraft;
import net.minecraft.core.BlockPos;
import net.minecraft.core.particles.BlockParticleOption;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.server.level.ParticleStatus;
import net.minecraft.tags.BlockTags;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import org.realisticworldgen.fabric.RockContent;
import org.realisticworldgen.fabric.WorldgenContent;

import java.util.ArrayList;
import java.util.List;

/**
 * Small pieces lifted from the actual loaded ground by fresh modeled wind. Every mote uses vanilla's block particle
 * with the sampled state, so red sand stays red, a limestone chip looks like limestone, and no synthetic dust colour
 * can disagree with the surface below it. This is visual only and never changes a block.
 */
final class WindGroundDebris {
    static final int RADIUS=24,PROBES=18,GATE=10;
    static final double START=AirWind.CALM*1.5;

    /** Ground materials were tuned on the same particle scale as WindAir's crests.
     *  Only a fresh physical wind can lift debris. Leave the shared leaf inputs alone. */
    record DebrisWind(double x,double z,double strength) {
        private static final DebrisWind CALM=new DebrisWind(0,0,0);

        static DebrisWind of(boolean localWeather,double x,double z) {
            if(!localWeather)return CALM;
            var visual=WindAir.ParticleWind.of(true,x,z);
            double strength=windStrength(Math.hypot(visual.x(),visual.z()));
            return strength>0?new DebrisWind(visual.x(),visual.z(),strength):CALM;
        }
    }

    enum Material {
        SAND(0,1.35,.065,5.2),DIRT(.12,.82,.045,4.4),GRAVEL(.22,.68,.038,3.8),
        STONE(.48,.28,.026,3.2),MUD(.72,.12,.014,2.3);
        final double onset,rate,lift,carry;
        Material(double onset,double rate,double lift,double carry) {
            this.onset=onset;this.rate=rate;this.lift=lift;this.carry=carry;
        }
    }

    private record Patch(int x,int y,int z,BlockState state,Material material,double weight) {}
    private final List<Patch> patches=new ArrayList<>();
    private Object lastLevel;
    private int gate;

    void reset(Object level) {lastLevel=level;patches.clear();gate=0;}

    double want(Air.State s) {
        if(s.level!=lastLevel)reset(s.level);
        if(DustTransition.blocked(s,LocalWeatherView.events(s.level))) {
            reset(s.level);
            return 0;
        }
        double wind=DebrisWind.of(s.localWeather,s.windX,s.windZ).strength();
        // The server sample is the authority for ordinary weather wind. A roof, dense canopy or cave is shelter.
        if(wind<=0||s.underwater||s.underground||!s.skyOpen)return 0;
        if(--gate<=0){gate=GATE;survey(s);}
        double wetness=wetness(s);
        double want=0;
        for(var patch:patches)want+=rate(patch.material,wind,wetness)*patch.weight;
        return want;
    }

    void emit(Air.State s,double share) {
        if(share<=0||patches.isEmpty()||DustTransition.blocked(s,LocalWeatherView.events(s.level))||!allowsParticles(s))return;
        var drift=DebrisWind.of(s.localWeather,s.windX,s.windZ);
        double wind=drift.strength();
        if(wind<=0)return;
        double wetness=wetness(s),total=0;
        for(var patch:patches)total+=rate(patch.material,wind,wetness)*patch.weight;
        if(total<=0)return;
        var engine=Minecraft.getInstance().particleEngine;var random=s.random;
        for(var patch:patches) {
            double patchRate=rate(patch.material,wind,wetness)*patch.weight;
            int count=Air.count(s,share*patchRate/total);
            for(int i=0;i<count;i++) {
                var ground=s.scratch.set(patch.x,patch.y,patch.z);
                if(!s.level.hasChunkAt(ground)||!s.level.getBlockState(ground).equals(patch.state))continue;
                var above=s.scratch.set(patch.x,patch.y+1,patch.z);
                if(!s.level.getBlockState(above).isAir())continue;
                double x=patch.x+.08+random.nextDouble()*.84;
                double y=patch.y+1.015+random.nextDouble()*.09;
                double z=patch.z+.08+random.nextDouble()*.84;
                if(!Air.inSight(s,x,y,z))continue;
                // Vanilla block-particle providers ignore constructor velocity; apply the real wind after creation.
                var particle=engine.createParticle(new BlockParticleOption(ParticleTypes.BLOCK,patch.state),x,y,z,0,0,0);
                if(particle==null)continue;
                double jitter=.012+.018*wind;
                particle.setParticleSpeed(drift.x()*patch.material.carry+(random.nextDouble()-.5)*jitter,
                        patch.material.lift*(.55+.9*random.nextDouble())*wind,
                        drift.z()*patch.material.carry+(random.nextDouble()-.5)*jitter);
            }
        }
    }

    private void survey(Air.State s) {
        patches.clear();var random=s.random;var pos=new BlockPos.MutableBlockPos();
        int px=s.player.getBlockX(),pz=s.player.getBlockZ();
        for(int n=0;n<PROBES;n++) {
            int x=px+random.nextInt(2*RADIUS+1)-RADIUS,z=pz+random.nextInt(2*RADIUS+1)-RADIUS;
            if(!s.level.hasChunkAt(pos.set(x,s.player.getBlockY(),z)))continue;
            int y=s.top(x,z);var state=s.level.getBlockState(pos.set(x,y,z));var material=material(state);
            if(material==null||!s.level.getBlockState(pos.set(x,y+1,z)).isAir()||!s.level.canSeeSky(pos))continue;
            double distance=Air.fade(s.distance(x+.5,y+1,z+.5),8,RADIUS+8);
            if(distance>0)patches.add(new Patch(x,y,z,state,material,distance));
        }
    }

    static Material material(BlockState state) {
        if(state==null)return null;
        if(state.is(Blocks.SAND)||state.is(Blocks.RED_SAND)||state.is(BlockTags.SAND)
                ||state.is(RockContent.SANDS_TAG))return Material.SAND;
        if(state.is(Blocks.GRAVEL)||state.is(RockContent.GRAVELS_TAG))return Material.GRAVEL;
        if(state.is(Blocks.MUD)||state.is(Blocks.PACKED_MUD)||state.is(Blocks.MUDDY_MANGROVE_ROOTS)
                ||state.is(Blocks.CLAY))return Material.MUD;
        if(state.is(Blocks.DIRT)||state.is(Blocks.COARSE_DIRT)||state.is(Blocks.ROOTED_DIRT)
                ||state.is(Blocks.PODZOL)||state.is(Blocks.DIRT_PATH)||state.is(Blocks.GRASS_BLOCK)
                ||state.is(WorldgenContent.DRIED_MUD)||state.is(Blocks.TERRACOTTA)||state.is(WorldgenContent.GYPSUM))
            return Material.DIRT;
        if(state.is(Blocks.STONE)||state.is(Blocks.GRANITE)||state.is(Blocks.DIORITE)||state.is(Blocks.ANDESITE)
                ||state.is(Blocks.DEEPSLATE)||state.is(BlockTags.BASE_STONE_OVERWORLD)||state.is(RockContent.ROCKS_TAG)
                ||state.is(Blocks.TUFF)||state.is(Blocks.CALCITE)||state.is(Blocks.SANDSTONE)
                ||state.is(Blocks.RED_SANDSTONE))return Material.STONE;
        return null;
    }

    static double windStrength(double wind) {
        if(!Double.isFinite(wind))return 0;
        return Math.clamp((wind-START)/(AirWind.STORM-START),0,1);
    }

    static double rate(Material material,double windStrength,double wetness) {
        if(material==null)return 0;
        double active=Math.clamp((windStrength-material.onset)/(1-material.onset),0,1);
        double dry=switch(material) {
            case SAND->1-.85*Math.clamp(wetness,0,1);
            case DIRT->1-Math.clamp(wetness*1.35,0,1);
            case GRAVEL->1-.35*Math.clamp(wetness,0,1);
            case STONE->1;
            case MUD->1-.60*Math.clamp(wetness,0,1);
        };
        return material.rate*active*active*dry;
    }

    static boolean allowsParticles(Air.State s) {
        return s.particles!=ParticleStatus.MINIMAL
                &&(s.particles!=ParticleStatus.DECREASED||s.random.nextInt(3)!=0);
    }

    private static double wetness(Air.State s) {
        var observed=LocalWeatherView.surfaceWetness(s.level);
        double surface=observed==null?0:Math.max(observed.fraction(),observed.rootFraction());
        return Math.max(Math.clamp(s.rain,0,1),surface);
    }
}
