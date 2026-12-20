package org.realisticworldgen.client;

import net.minecraft.core.BlockPos;
import net.minecraft.tags.EntityTypeTags;
import net.minecraft.world.entity.LivingEntity;
import org.realisticworldgen.fabric.AtmosphereContent;
import java.util.ArrayList;
import java.util.List;

/** R373. Below freezing, everything that breathes steams.
 *
 *  A musk ox herd in a tundra dawn is a row of breath plumes before it is a row of animals, and that is the point of it:
 *  in cold country the air tells a player where the living things are, at a distance, before anything else does. So this
 *  is not the player's effect with the mobs added on -- it is every breathing thing in the shared list {@link Air} keeps,
 *  the player among them, treated alike.
 *
 *  WHAT BREATHES. Everything alive except the things that do not: the undead, which are not breathing, anything immune to
 *  fire, which is not cold, and anything under water, where a plume of warm air would be bubbles and not breath. A fish
 *  in the sea is left alone for the same reason.
 *
 *  HOW OFTEN, AND HOW BIG. Each animal has a rhythm of its own, {@link #REST} ticks at rest falling toward {@link #HARD}
 *  when it is working, with a phase taken from its network id so a herd does not breathe in unison. A plume leaves the
 *  mouth in the direction the head is pointing, at a speed that carries how cold it is and how hard the animal is
 *  working: colder air condenses more of the breath and a running animal pushes more of it out, which is the same
 *  statement twice and is why one number does both. Nothing steams above freezing, and the cold is asked of each
 *  animal's own position, so a beast standing in a warm spring's steam does not breathe while the one on the ridge above
 *  it does.
 *
 *  The cost is one tag test and one rhythm test per animal per tick over a list that already exists, and the biome read
 *  only for the ones that are actually about to breathe. */
final class Breath implements AirEffect {
    /** Ticks between breaths at rest and at full effort. */
    static final int REST=54,HARD=22;
    /** How far a breath is seen from. Beyond this a plume is a pixel and costs a particle for nothing. */
    static final double FAR=34;
    /** Below this biome temperature nothing steams at all, before the per-animal snow test is even asked. */
    static final float COLD=.30F;

    private final List<LivingEntity> breathing=new ArrayList<>();
    private final List<Double> force=new ArrayList<>();

    @Override public String name() {return "breath";}
    @Override public double cap() {return 30;}

    @Override public double want(Air.State s) {
        breathing.clear();force.clear();
        // The player's own country decides whether this is cold country at all; the per-animal test below decides which
        // of them are actually standing in it.
        if(s.temperature>COLD+.25F&&!s.freezing) return 0;
        for(var entity:s.living) {
            if(!breathes(entity)) continue;
            double distance=s.distance(entity.getX(),entity.getEyeY(),entity.getZ());
            if(distance>FAR) continue;
            double effort=effort(entity);
            int period=(int)Math.round(REST-(REST-HARD)*effort);
            if(Math.floorMod(s.time+entity.getId()*13L,period)!=0) continue;
            var pos=BlockPos.containing(entity.getX(),entity.getEyeY(),entity.getZ());
            var biome=s.level.getBiome(pos);
            if(!biome.value().coldEnoughToSnow(pos,s.level.getSeaLevel())) continue;
            // How hard the cold bites: a biome only just cold enough barely shows, deep cold makes a plume.
            double bite=Math.clamp((COLD-biome.value().getBaseTemperature())/.55,.15,1);
            double near=Air.fade(distance,12,FAR);
            if(near<=0) continue;
            breathing.add(entity);
            force.add(.020+.045*bite+.030*effort);
        }
        return breathing.size()*2.4;
    }

    @Override public void emit(Air.State s,double share) {
        if(breathing.isEmpty()||share<=0) return;
        // Round the share once and rotate the first animal so a small bid reaches every
        // part of the herd over time. A synchronized group can otherwise force one puff each.
        int count=Air.count(s,share);
        if(count==0) return;
        int first=s.random.nextInt(breathing.size());
        var wind=WindAir.ParticleWind.of(s.localWeather,s.windX,s.windZ);
        for(int p=0;p<count;p++) {
            int i=(first+p)%breathing.size();
            var entity=breathing.get(i);
            double push=force.get(i);
            var look=entity.getLookAngle();
            // The mouth: at the front of the head, a little below the eyes, which is where a plume looks like breath and
            // not like something coming out of the top of a skull.
            double x=entity.getX()+look.x*entity.getBbWidth()*.55;
            double y=entity.getEyeY()-.10+look.y*.2;
            double z=entity.getZ()+look.z*entity.getBbWidth()*.55;
            if(!Air.inSight(s,x,y,z)) continue;
            double spray=.22;
            Air.draw(s,AtmosphereContent.BREATH,x,y,z,
                    look.x*push+(s.random.nextDouble()-.5)*push*spray+wind.x()*.4,
                    look.y*push*.6+.004+(s.random.nextDouble()-.5)*push*spray,
                    look.z*push+(s.random.nextDouble()-.5)*push*spray+wind.z()*.4);
        }
    }

    /** Whether this thing breathes air in the first place. */
    static boolean breathes(LivingEntity entity) {
        if(entity.isUnderWater()||entity.isInWater()) return false;
        if(entity.getType().builtInRegistryHolder().is(EntityTypeTags.UNDEAD)) return false;
        return !entity.getType().fireImmune()&&entity.isAlive();
    }
    /** How hard it is working, 0 at rest and 1 flat out: what it is doing, not what it is. */
    static double effort(LivingEntity entity) {
        double dx=entity.getX()-entity.xo,dz=entity.getZ()-entity.zo;
        double speed=Math.sqrt(dx*dx+dz*dz);
        return Math.clamp(speed/.28+(entity.isSprinting()?.35:0),0,1);
    }
}
