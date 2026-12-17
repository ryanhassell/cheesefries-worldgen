package org.realisticworldgen.client;

import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.core.BlockPos;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.tags.FluidTags;
import org.realisticworldgen.fabric.CaveDripPackets;
import org.realisticworldgen.planet.CaveCeilingDrips;
import java.util.ArrayList;
import java.util.ArrayDeque;
import java.util.Comparator;
import java.util.List;
import java.util.PriorityQueue;

/** Water observed falling from loaded cave ceilings: live rain through sky holes and modeled recharge through solid roofs. */
public final class CaveDrips implements AirEffect {
    private static ClientLevel world;
    private static CaveDripPackets.State state;
    private static long heard,sounded;
    private static long checked;
    private static List<CaveDripPackets.Site> active=List.of();
    private record Falling(CaveDripPackets.Site site,long due) {}
    private record Impact(CaveDripPackets.Site site,long expires) {}
    private static final PriorityQueue<Falling> falling=new PriorityQueue<>(Comparator.comparingLong(Falling::due));
    private static final ArrayDeque<Impact> impacts=new ArrayDeque<>();

    public static void receive(CaveDripPackets.State packet,ClientLevel level) {
        if(!packet.dimension().equals(level.dimension().identifier().toString()))return;
        if(world!=level)forget();
        if(state!=null&&packet.observedTick()<=state.observedTick())return;
        falling.removeIf(drop->!retained(packet,drop.site()));
        impacts.removeIf(impact->!retained(packet,impact.site()));
        world=level;state=packet;heard=level.getGameTime();checked=0;active=List.of();
    }
    public static void forget(){world=null;state=null;heard=0;sounded=0;checked=0;active=List.of();falling.clear();impacts.clear();}

    private static boolean fresh(Air.State air) {
        if(world!=air.level){forget();world=air.level;}
        if(state==null)return false;
        boolean fresh=CaveDripPackets.fresh(air.time,heard,state.observedTick());
        if(!fresh&&(air.time-heard>CaveDripPackets.FRESH_TICKS
                ||air.time-state.observedTick()>CaveDripPackets.FRESH_TICKS)) {
            falling.clear();impacts.clear();active=List.of();
        }
        return fresh;
    }

    /** Keep a real in-flight drop across packet refreshes only while the server still observes its physical path. */
    private static boolean retained(CaveDripPackets.State packet,CaveDripPackets.Site old) {
        for(var site:packet.sites())if(site.x()==old.x()&&site.airY()==old.airY()&&site.z()==old.z()
                &&site.impactY()==old.impactY()&&site.kind()==old.kind()&&site.waterImpact()==old.waterImpact())return true;
        return false;
    }

    @Override public String name(){return "cave ceiling drips";}
    @Override public double want(Air.State air) {
        if(!fresh(air))return 0;
        refresh(air);
        while(!impacts.isEmpty()&&impacts.getFirst().expires()<air.time)impacts.removeFirst();
        if(active.isEmpty()&&impacts.isEmpty())return 0;
        double wanted=0;
        for(var site:active) {
            double distance=Math.sqrt(distance2(site,air));
            if(distance>CaveDripPackets.REACH)continue;
            wanted+=(site.kind()==CaveCeilingDrips.Kind.RAIN?.055:.018+.025*site.strength())
                *Air.fade(distance,10,CaveDripPackets.REACH);
        }
        return Math.min(2,wanted+Math.min(1,impacts.size()));
    }
    @Override public double cap(){return 2;}
    @Override public void emit(Air.State air,double share) {
        int count=Air.count(air,share);if(count==0||!fresh(air))return;
        for(int i=0;i<count;i++) {
            boolean spent=false;
            while(!impacts.isEmpty()) {
                var impact=impacts.removeFirst();var site=impact.site();
                if(impact.expires()>=air.time&&site.waterImpact()&&valid(air,site)) {
                    Air.draw(air,ParticleTypes.SPLASH,site.x()+.5+(air.random.nextDouble()-.5)*.28,site.impactY()+1.01,
                        site.z()+.5+(air.random.nextDouble()-.5)*.28,0,.035,0);
                    spent=true;
                }
                if(spent)break;
            }
            if(spent)continue;
            var site=pick(air);if(site==null)return;
            double x=site.x()+.5+(air.random.nextDouble()-.5)*.18;
            double z=site.z()+.5+(air.random.nextDouble()-.5)*.18;
            double y=site.airY()+.92;
            // WaterFallProvider ignores the supplied velocity in 26.3, so both sources begin with native zero velocity.
            Air.draw(air,ParticleTypes.FALLING_WATER,x,y,z,0,0,0);
            if(falling.size()<32)falling.add(new Falling(site,air.time+flightTicks(
                site.airY()-site.impactY())));
        }
    }
    @Override public void voice(Air.State air) {
        if(!fresh(air))return;
        while(!falling.isEmpty()&&falling.peek().due()<=air.time) {
            var site=falling.remove().site();if(!valid(air,site))continue;
            // Native FALLING_WATER creates SPLASH on solid collision, but fluid-surface removal creates no child.
            if(site.waterImpact()&&impacts.size()<16)impacts.addLast(new Impact(site,air.time+5));
            if(air.time-sounded>=80&&air.random.nextDouble()<.18+.22*site.strength()) {
                var sound=site.waterImpact()?SoundEvents.GENERIC_SPLASH:SoundEvents.POINTED_DRIPSTONE_DRIP_WATER;
                float volume=.025F+.035F*site.strength();
                if(Air.speak(air,sound,site.x()+.5,site.impactY()+1,site.z()+.5,volume,
                        .92F+air.random.nextFloat()*.22F))sounded=air.time;
            }
        }
    }

    private static CaveDripPackets.Site pick(Air.State air) {
        int n=active.size();
        for(int tries=0;tries<Math.min(12,n*2);tries++) {
            var site=active.get(air.random.nextInt(n));
            if(distance2(site,air)<=CaveDripPackets.REACH*CaveDripPackets.REACH&&valid(air,site))return site;
        }
        return null;
    }
    /** Amortise the full list check; only the one site actually emitted or sounded is then rechecked. */
    private static void refresh(Air.State air) {
        if(checked!=0&&air.time-checked<10)return;
        checked=air.time;var next=new ArrayList<CaveDripPackets.Site>();
        for(var site:state.sites())if(distance2(site,air)<=CaveDripPackets.REACH*CaveDripPackets.REACH&&valid(air,site))next.add(site);
        active=List.copyOf(next);
    }
    private static boolean valid(Air.State air,CaveDripPackets.Site site) {
        if(!air.level.hasChunk(site.x()>>4,site.z()>>4))return false;
        var at=new BlockPos.MutableBlockPos(site.x(),site.airY(),site.z());
        var start=air.level.getBlockState(at);
        if(!start.isAir()||!start.getFluidState().isEmpty())return false;
        if(site.kind()==CaveCeilingDrips.Kind.RAIN) {
            if(!air.level.canSeeSky(at)||!air.level.isRainingAt(at))return false;
        } else {
            at.setY(site.airY()+1);var roof=air.level.getBlockState(at);
            if(!roof.getFluidState().isEmpty()||!roof.isCollisionShapeFullBlock(air.level,at))return false;
        }
        for(int y=site.airY()-1;y>site.impactY();y--) {
            at.setY(y);var path=air.level.getBlockState(at);
            if(!path.isAir()||!path.getFluidState().isEmpty())return false;
        }
        at.setY(site.impactY());var impact=air.level.getBlockState(at);
        return site.waterImpact()?impact.getFluidState().is(FluidTags.WATER)
                &&impact.getCollisionShape(air.level,at).isEmpty()
            :impact.getFluidState().isEmpty()&&impact.isCollisionShapeFullBlock(air.level,at);
    }
    private static double distance2(CaveDripPackets.Site site,Air.State air) {
        double dx=site.x()+.5-air.x,dy=site.airY()+.5-air.y,dz=site.z()+.5-air.z;
        return dx*dx+dy*dy+dz*dz;
    }
    /**
     * Approximate the native falling-water particle's 0.06-block gravity and 0.98 velocity damping. The scheduled sound
     * remains cosmetic and rechecks the entire loaded path at arrival; native particle collision still owns its visual.
     */
    static int flightTicks(int blocks) {
        double remaining=Math.max(.1,blocks-.09);
        double speed=0;
        for(int tick=1;tick<=64;tick++) {
            speed+=.06;remaining-=speed;
            if(remaining<=0)return Math.max(3,tick);
            speed*=.98;
        }
        return 64;
    }
}
