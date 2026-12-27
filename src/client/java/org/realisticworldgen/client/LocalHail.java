package org.realisticworldgen.client;

import net.minecraft.client.Minecraft;
import net.minecraft.core.particles.BlockParticleOption;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.server.level.ParticleStatus;
import net.minecraft.sounds.SoundEvent;
import net.minecraft.sounds.SoundSource;
import net.minecraft.tags.BlockTags;
import net.minecraft.tags.FluidTags;
import net.minecraft.util.Mth;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.sounds.BlockSoundSets;
import net.minecraft.world.level.block.sounds.BlockSoundSet;
import net.minecraft.resources.ResourceKey;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.levelgen.Heightmap;
import org.realisticworldgen.fabric.AtmosphereContent;

/** A bounded hail shower made from vanilla block particles (white snow-block chips, small). Diameter is a visual event field, not new water. */
final class LocalHail implements AirEffect {
    private static final double MIN_DIAMETER_MM=2,MAX_DIAMETER_MM=60;
    /** The pellet's look: the white of packed snow. The ice block's sprite is mid-blue and, in a storm's dim light and scaled up to
     *  0.6 block, read as a dark blue square in every rain frame rather than as hail. */
    /** How far from the player, in blocks, a stone's impact may be heard. */
    static final double SOUND_REACH=10;
    record Pellet(double x,double y,double z,double dx,double dy,double dz,double diameterMm,float scale) {}

    @Override public String name(){return "local hail";}
    @Override public double cap(){return 18;}
    /** What falls this tick: how strong and how big. */
    record Shower(double intensity,double diameterMm,double minMm,double maxMm) {}

    /** P2-7. The feet sample's {@code hailMm} (2 mm and up) is the shower; the server event only gates damage. Null off a
     *  planet level, while no frame is held, and underwater. */
    static Shower shower(Air.State s) {
        if(!AtmosphereFacade.active(s.level)||s.underwater||!AtmosphereView.localPrecipitation(s))return null;
        // Fabric still fires END_LEVEL_TICK during /tick freeze. The sound engine runs,
        // but the particle queue stops draining. Only emit impacts and chips on simulation steps.
        if(s.level!=null&&!s.level.tickRateManager().runsNormally())return null;
        var feet=AtmosphereView.player().feet();
        return atmosphereShower(feet.hailMm(),feet.rain());
    }
    static Shower atmosphereShower(double hailMm,double feetRain) {
        if(AtmospherePrecipitation.hailClass(hailMm)<0)return null;
        double intensity=AtmospherePrecipitation.hailIntensity(feetRain,hailMm);
        int cls=AtmospherePrecipitation.hailClass(hailMm);
        return intensity<.04?null:new Shower(intensity,hailMm,
            AtmospherePrecipitation.hailClassMin(cls),AtmospherePrecipitation.hailClassMax(cls));
    }

    @Override public double want(Air.State s) {
        var shower=shower(s);
        return shower==null?0:16*Math.clamp(shower.intensity(),0,1);
    }
    private final HailLandings landings=new HailLandings();

    @Override public void emit(Air.State s,double share) {
        var shower=shower(s);
        if(shower==null)return;
        int count=Air.count(s,share);
        var ice=new BlockParticleOption(ParticleTypes.BLOCK,Blocks.SNOW_BLOCK.defaultBlockState());
        for(int i=0;i<count;i++) {
            long key=seed(s.time,i,s.x,s.z);
            if(!allowed(s.particles,key))continue;
            Pellet pellet=sample(s.time,i,s.x,s.y,s.z,s.windX,s.windZ,shower.diameterMm(),
                shower.minMm(),shower.maxMm());
            int blockX=Mth.floor(pellet.x),blockZ=Mth.floor(pellet.z);
            boolean loaded=PrecipitationPass.loadedColumn(s.level,blockX,blockZ);
            int openY=loaded?org.realisticworldgen.fabric.Heights.free(
                s.level,Heightmap.Types.MOTION_BLOCKING,blockX,blockZ):Integer.MAX_VALUE;
            if(!candidateVisible(loaded,openY,pellet.y)||!Air.inSight(s,pellet.x,pellet.y,pellet.z))continue;
            // ParticleEngine returns the actual vanilla BlockParticle. Scaling that instance preserves its ice atlas
            // sprite, lighting, collision and lifetime while making the event's characteristic diameter visible.
            var particle=Minecraft.getInstance().particleEngine.createParticle(ice,pellet.x,pellet.y,pellet.z,
                pellet.dx,pellet.dy,pellet.dz);
            if(particle!=null) {
                particle.scale(pellet.scale);
                particle.setParticleSpeed(pellet.dx,pellet.dy,pellet.dz);
                landings.watch(particle,pellet.diameterMm,pellet.dy);
            }
        }
    }

    /** Hail you can hear. Each stone this tick lands on a column within {@link #SOUND_REACH} blocks, and the impact is
     *  the sound of the block it would strike: glass for stone and ice, the wood knock, the leaf rattle, snow's thud, or
     *  a small splash on water. Under a roof, the stones strike the roof block just over the player's head instead.
     *  It has its own limiter ({@link HailAudio#MAX_PER_TICK}) and never speaks through the ambient gate. */
    @Override public void voice(Air.State s) {
        // This hook runs once per level tick, even after the last shower.
        landings.tick(s);
        var shower=shower(s);
        if(shower==null)return;
        if(!s.skyOpen) {roofHits(s);return;}
        int count=HailAudio.count(shower.intensity(),shower.diameterMm());
        for(int i=0;i<count;i++) {
            int bx=Mth.floor(s.x+(s.random.nextDouble()*2-1)*SOUND_REACH);
            int bz=Mth.floor(s.z+(s.random.nextDouble()*2-1)*SOUND_REACH);
            if(!PrecipitationPass.loadedColumn(s.level,bx,bz))continue;
            // R399. The first blocking surface from above is what the stone meets, leaves and water included: the
            // canopy is what the hail strikes, so this read keeps the leaves in on purpose.
            int free=org.realisticworldgen.fabric.Heights.free(s.level,Heightmap.Types.MOTION_BLOCKING,bx,bz);
            var struck=s.level.getBlockState(s.scratch.set(bx,free-1,bz));
            var hit=HailAudio.ground(surface(struck),shower.intensity(),s.random.nextDouble());
            play(s,hit,bx+s.random.nextDouble(),free,bz+s.random.nextDouble());
        }
    }
    /** Under a roof the stones strike the roof over the player's own column, if it is within reach of their head. The
     *  roof is the first blocking block from above, as on open ground, so it is what the stones really meet; a cave with
     *  the surface far above it is silent, and a house roof a few blocks up is heard. */
    private void roofHits(Air.State s) {
        int bx=s.player.getBlockX(),bz=s.player.getBlockZ(),feetY=s.player.getBlockY();
        if(!PrecipitationPass.loadedColumn(s.level,bx,bz))return;
        // R399. A roof is whatever blocks the stones, leaves included: a player under a canopy is under a roof, so this
        // read keeps the leaves in on purpose.
        int roofY=org.realisticworldgen.fabric.Heights.free(s.level,Heightmap.Types.MOTION_BLOCKING,bx,bz)-1;
        if(!HailAudio.roofInReach(feetY,roofY))return;
        var surface=surface(s.level.getBlockState(s.scratch.set(bx,roofY,bz)));
        int count=HailAudio.roofHits(s.random.nextDouble());
        for(int i=0;i<count;i++) {
            play(s,HailAudio.roof(surface,s.random.nextDouble()),bx+s.random.nextDouble(),roofY+1,bz+s.random.nextDouble());
        }
    }
    private static void play(Air.State s,HailAudio.Hit hit,double x,double y,double z) {
        s.level.playLocalSound(x,y,z,event(hit.sound()),SoundSource.WEATHER,hit.volume(),hit.pitch(),false);
    }
    /** The mod's own sound for each impact, so the synthesized hail can replace it by editing sounds.json alone. */
    static SoundEvent event(HailAudio.Sound sound) {
        String name=switch(sound) {
            case GLASS_HIT -> "weather.hail.hard";
            case WOOD_HIT -> "weather.hail.wood";
            case AZALEA_LEAVES_HIT -> "weather.hail.leaves";
            case SNOW_HIT -> "weather.hail.snow";
            case SOFT_HIT -> "weather.hail.soft";
            case SPLASH -> "weather.hail.water";
        };
        return AtmosphereContent.sound(name).value();
    }
    /** The surface a stone makes its sound on, by what the block is and not by its name: fluid first, then leaves, then
     *  the sound type the block itself declares. Ice rings like glass because vanilla gives it glass's sound type. */
    static HailAudio.Surface surface(BlockState state) {
        if(state.getFluidState().is(FluidTags.WATER))return HailAudio.Surface.WATER;
        if(state.is(BlockTags.LEAVES))return HailAudio.Surface.LEAVES;
        var type=state.getSounds().orElse(null);
        if(type==BlockSoundSets.SNOW)return HailAudio.Surface.SNOW;
        if(type==BlockSoundSets.GLASS)return HailAudio.Surface.GLASS;
        if(type==BlockSoundSets.METAL)return HailAudio.Surface.METAL;
        if(isWood(type))return HailAudio.Surface.WOOD;
        if(isSoft(type))return HailAudio.Surface.SOFT;
        return HailAudio.Surface.STONE;
    }
    /** Every wood sound type vanilla declares for a block, bamboo and the cherry and nether woods included. These are
     *  predicates rather than static sets: a static set would load vanilla's sound registry when this class loads. */
    private static boolean isWood(ResourceKey<BlockSoundSet> t) {
        return t==BlockSoundSets.WOOD||t==BlockSoundSets.BAMBOO||t==BlockSoundSets.BAMBOO_WOOD||t==BlockSoundSets.CHERRY_WOOD
            ||t==BlockSoundSets.NETHER_WOOD;
    }
    /** Soft ground and fabric, which a stone thuds into rather than rings off. Dirt uses vanilla's gravel sound. */
    private static boolean isSoft(ResourceKey<BlockSoundSet> t) {
        return t==BlockSoundSets.GRAVEL||t==BlockSoundSets.GRASS||t==BlockSoundSets.WET_GRASS||t==BlockSoundSets.SAND||t==BlockSoundSets.MOSS
            ||t==BlockSoundSets.ROOTED_DIRT||t==BlockSoundSets.MUD||t==BlockSoundSets.MUDDY_MANGROVE_ROOTS||t==BlockSoundSets.PACKED_MUD
            ||t==BlockSoundSets.POWDER_SNOW||t==BlockSoundSets.WOOL||t==BlockSoundSets.SOUL_SAND||t==BlockSoundSets.SOUL_SOIL
            ||t==BlockSoundSets.NYLIUM||t==BlockSoundSets.ROOTS;
    }

    static boolean candidateVisible(boolean loaded,int firstOpenY,double spawnY) {
        return loaded&&Double.isFinite(spawnY)&&spawnY>=firstOpenY;
    }
    /** ALL draws the budgeted pellets, DECREASED thins deterministically, and MINIMAL suppresses this optional effect. */
    static boolean allowed(ParticleStatus status,long key) {
        return status==ParticleStatus.ALL||(status==ParticleStatus.DECREASED&&Math.floorMod(key,3)!=0);
    }

    /** Stable synthetic layout used both by the live emitter and the offline exact-code preview. */
    static Pellet sample(long tick,int index,double x,double y,double z,double windX,double windZ,double characteristicMm) {
        return sample(tick,index,x,y,z,windX,windZ,characteristicMm,MIN_DIAMETER_MM,MAX_DIAMETER_MM);
    }
    /** The same layout with the diameter held to a size class (P2-7: 2 to 9, 10 to 24, 25 and up). */
    static Pellet sample(long tick,int index,double x,double y,double z,double windX,double windZ,double characteristicMm,
                         double minMm,double maxMm) {
        long key=seed(tick,index,x,z);
        double diameter=Math.clamp(characteristicMm*(.5+unit(mix(key+3))),minMm,maxMm);
        double sway=(unit(mix(key+4))-.5)*.035;
        var drift=LocalPrecipitationWind.hail(windX,windZ,sway);
        double normalized=(diameter-MIN_DIAMETER_MM)/(MAX_DIAMETER_MM-MIN_DIAMETER_MM);
        double fall=-.24-.18*Math.sqrt(Math.max(0,normalized))-.08*unit(mix(key+5));
        double ox=(unit(key)-.5)*24,oz=(unit(mix(key+1))-.5)*24,oy=5+unit(mix(key+2))*13;
        // Block-particle chips are stylized rather than millimetre geometry. This bounded scale keeps 2 mm visible while
        // preserving the diameter ordering supplied by the physical event classifier.
        float scale=(float)Math.clamp(diameter/48,.12,1);
        return new Pellet(x+ox,y+oy,z+oz,drift.x(),fall,drift.z(),diameter,scale);
    }
    private static long seed(long tick,int index,double x,double z) {
        return mix(tick*0x632be59bd9b4e019L^((long)Math.floor(x)*0x9e3779b97f4a7c15L)
            ^((long)Math.floor(z)*0xc2b2ae3d27d4eb4fL)^index*0x94d049bb133111ebL);
    }
    private static long mix(long x){x^=x>>>33;x*=0xff51afd7ed558ccdL;x^=x>>>33;x*=0xc4ceb9fe1a85ec53L;return x^(x>>>33);}
    private static double unit(long x){return (x>>>11)*0x1.0p-53;}
}
