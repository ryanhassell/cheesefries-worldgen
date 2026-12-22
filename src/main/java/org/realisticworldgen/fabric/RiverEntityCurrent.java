package org.realisticworldgen.fabric;

import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.ToDoubleFunction;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.Identifier;
import net.minecraft.tags.TagKey;
import net.minecraft.world.entity.EntityType;
import net.minecraft.tags.EntityTypeTags;
import net.minecraft.tags.FluidTags;
import net.minecraft.world.effect.MobEffects;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.ExperienceOrb;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.entity.vehicle.boat.AbstractBoat;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.material.FluidState;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import org.realisticworldgen.mixin.LivingEntityWaterDragInvoker;
import org.realisticworldgen.planet.RiverFlowSample;
import org.realisticworldgen.planet.RiverPushLaw;
import org.realisticworldgen.planet.RiverPushLaw.Kind;

/**
 * The river push (design 3.3): replaces vanilla's fixed-strength WATER push, at the water scale lookup in
 * {@code EntityFluidInteraction.applyCurrentsTo}, for the entities that stand in river water.
 *
 * <p>Handled entities get {@link RiverPushLaw}'s displacement-true drag relative to the water, so a passive body's
 * POSITION drifts at the river's speed and a swimmer keeps exactly their lake speed on top of it. Only the copy that
 * simulates the entity's movement ({@code canSimulateMovement}, 3.3.5) runs the law; every other copy (the server copy of
 * a player or of a player-driven boat or mount, a client's interpolated copy of a mob) has vanilla's push cancelled and
 * gets nothing added, so it cannot accumulate a velocity the next hit would send back to the player.</p>
 */
public final class RiverEntityCurrent {
    /** The old law's response, kept only as the reference the swim-law picture draws beside the new law. */
    private static final double RESPONSE=.35;
    private RiverEntityCurrent() {}

    /** What {@link #apply} does for one entity this tick. */
    enum Verdict {
        /** Not a river (or not handled): vanilla keeps the push. */
        VANILLA,
        /** River water on a copy that does not simulate the entity: vanilla's push is cancelled, nothing is added. */
        INERT,
        /** River water on the simulating copy: the law runs. */
        PUSH
    }

    /** Returns true when vanilla's WATER push was replaced (the law ran, or the copy was kept inert). */
    public static boolean apply(Entity entity) {
        Kind kind=classify(entity);
        if(kind==null)return false;
        Level level=entity.level();
        AABB box=entity.getFluidInteractionBox();
        if(box==null)return false;
        int minX=(int)Math.floor(box.minX),minY=(int)Math.floor(box.minY),minZ=(int)Math.floor(box.minZ);
        int maxX=(int)Math.ceil(box.maxX)-1,maxY=(int)Math.ceil(box.maxY)-1,maxZ=(int)Math.ceil(box.maxZ)-1;
        BlockPos.MutableBlockPos pos=new BlockPos.MutableBlockPos();
        Scan scan=new Scan();
        for(int x=minX;x<=maxX;x++)for(int z=minZ;z<=maxZ;z++) {
            // Reading a fluid state must never become a chunk ticket. EntityFluidInteraction makes a wider FULL-chunk
            // check of its own, but retain this guard so the helper is safe if vanilla moves that check later.
            if(!level.hasChunk(x>>4,z>>4))return false;
            RiverFlowSample column=null;boolean sampled=false;
            for(int y=minY;y<=maxY;y++) {
                pos.set(x,y,z);FluidState fluid=level.getFluidState(pos);
                if(!fluid.is(FluidTags.WATER))continue;
                double surface=y+fluid.getHeight(level,pos);
                double immersed=Math.min(box.maxY,surface)-Math.max(box.minY,y);
                if(immersed<=0)continue;
                if(!sampled){column=RiverFlow.sampleColumn(level,x,z);sampled=true;}
                if(column!=null&&isRiverVoxel(y,column.minY(),column.maxY()))
                    scan.river(immersed,column.dirX()*(double)column.speed(),column.dirZ()*(double)column.speed());
                else scan.other(immersed);
            }
            scan.endColumn();
        }
        double cx=scan.meanX(),cz=scan.meanZ();
        Verdict verdict=verdict(scan.riverMajority(),entity.canSimulateMovement()&&!entity.isPassenger(),isPushing(cx,cz));
        if(verdict==Verdict.INERT)return true;
        if(verdict==Verdict.VANILLA)return false;
        pushed(entity,kind,level,scan,cx,cz);
        return true;
    }

    /** The gate in one place so a test can drive every combination (a null entity class never reaches it). */
    static Verdict verdict(boolean riverMajority,boolean simulates,boolean pushing) {
        if(!riverMajority)return Verdict.VANILLA;
        if(!simulates)return Verdict.INERT;
        return pushing?Verdict.PUSH:Verdict.VANILLA;
    }

    /** An immersed WATER voxel counts as river when the column has a sample and y is in [minY, maxY + {@link RiverFlow#LIP}] (risers and lips included; the cells the client draws as river, RW-F3). */
    static boolean isRiverVoxel(int y,int minY,int maxY) {return y>=minY&&y<=maxY+RiverFlow.LIP;}

    private static void pushed(Entity entity,Kind kind,Level level,Scan scan,double cx,double cz) {
        double sigma=RiverFlow.strength(level);
        double modifier=leeAndCoupling(entity,cx,cz);
        double[] eff=effectiveVelocity(cx,cz,sigma,modifier);
        double effX=eff[0],effZ=eff[1];
        if(effX==0&&effZ==0)return; // rule strength 0 makes the river still water: nothing is added, and no kappa pull brakes an item
        double drag=kind==Kind.LIVING?livingDrag((LivingEntity)entity):0;
        double phi=kind==Kind.LIVING?RiverPushLaw.immersion(scan.immersedHeight(),entity.getBbHeight()):1;
        Vec3 v=entity.getDeltaMovement();
        var step=step(kind,effX,effZ,v,drag,phi,RiverFlow.danger(level),kind==Kind.LIVING&&LeadBoots.planted(entity));
        entity.setDeltaMovement(v.x+step.dx(),v.y+step.dy(),v.z+step.dz());
        RiverEntityState state=RiverEntityState.of(entity);
        if(state!=null)state.record(cx,cz,entity.tickCount,step.push());
    }

    static RiverPushLaw.Step step(Kind kind,double effX,double effZ,Vec3 v,double drag,double phi,boolean danger,boolean planted) {
        double stored=Math.hypot(effX,effZ);
        // Scale the wearer's carry after the nonlinear rapid boost. Stroke and aeration still see the full speed.
        if(kind==Kind.LIVING) {
            double boost=RiverPushLaw.rapidPushScale(stored)*(planted?.30:1);
            effX*=boost;effZ*=boost;
        }
        return RiverPushLaw.step(kind,effX,effZ,v.x,v.z,kind.a,RiverPushLaw.post(kind,drag),phi,danger,stored);
    }

    /**
     * The effective water velocity {@code sigma x modifier x c}, clamped to {@link org.realisticworldgen.planet.RiverFlowLaw#ABS_CAP}
     * in length: strength 3 on a flood of 0.30 must not push at 0.9 b/t. The stroke and the aeration read its length.
     */
    static double[] effectiveVelocity(double cx,double cz,double sigma,double modifier) {
        double x=RiverPushLaw.effective(cx,sigma,modifier),z=RiverPushLaw.effective(cz,sigma,modifier);
        double s=RiverPushLaw.capScale(x,z);
        return new double[]{x*s,z*s};
    }

    /**
     * The seam of 14a, connected (3.3.2, 3.3.3): {@code k (1 - 0.8 L)(1 - B)} for this entity in the water running along
     * (cx, cz). The lee and blocked answers are cached on the entity's {@link RiverEntityState} for
     * {@link RiverLee#CACHE_TICKS} ticks. A null entity (a test) is the identity, 1.0.
     */
    static double leeAndCoupling(Entity entity) {
        if(entity==null)return 1.0;
        RiverEntityState state=RiverEntityState.of(entity);
        return combine(coupling(entity),state==null?0:state.lee,state!=null&&state.blocked);
    }

    /** Refreshes the cached lee (when the current is at least {@link RiverLee#MIN_CURRENT}) and the blocked flag, then combines. */
    static double leeAndCoupling(Entity entity,double cx,double cz) {
        RiverEntityState state=RiverEntityState.of(entity);
        if(state!=null&&stale(entity.tickCount,state.leeTick)) {
            double speed=Math.hypot(cx,cz);
            RiverLee.Probe probe=speed>0?RiverLee.probe(entity.level(),entity.getX(),entity.getY(),entity.getZ(),cx/speed,cz/speed)
                    :RiverLee.Probe.CLEAR;
            state.lee=speed>=RiverLee.MIN_CURRENT?probe.lee():0;
            state.blocked=probe.blocked();
            state.leeTick=entity.tickCount;
        }
        return leeAndCoupling(entity);
    }

    /** True when a lee probe taken at {@code leeTick} is older than {@link RiverLee#CACHE_TICKS} (or from the future: a reset clock). */
    static boolean stale(int tickCount,int leeTick) {
        long age=(long)tickCount-leeTick;
        return age>=RiverLee.CACHE_TICKS||age<0;
    }

    /** {@code k (1 - 0.8 L)(1 - B)} (3.3.1), pure. */
    static double combine(double k,double lee,boolean blocked) {return k*(1-.8*lee)*(blocked?0:1);}

    // ------------------------------------------------------------------ the coupling registry (3.3.2)

    /** The tag of the swimmers the river moves at about a third of its speed: beaver, river otter, frog, drowned. */
    public static final TagKey<EntityType<?>> RIVER_SWIMMERS=
            TagKey.create(Registries.ENTITY_TYPE,Identifier.fromNamespaceAndPath(RealisticWorldgen.ID,"river_swimmers"));
    /** Fallback couplings: the river_swimmers tag, the aquatic tag (vanilla fish hold station), the class row. */
    static final double SWIMMER_COUPLING=.35,AQUATIC_COUPLING=.15;

    private static final CopyOnWriteArrayList<ToDoubleFunction<Entity>> PROVIDERS=new CopyOnWriteArrayList<>();

    /**
     * Registers a coupling provider (3.3.2). Providers are asked in registration order and the first FINITE answer wins;
     * NaN means "no opinion", and the tags and the class table are the fallback. A provider must be cheap and must not
     * throw: it runs once per entity per tick in river water, on the simulating side.
     */
    public static void registerCoupling(ToDoubleFunction<Entity> provider) {
        if(provider==null)throw new IllegalArgumentException("provider");
        PROVIDERS.add(provider);
    }

    /** Test hook: forgets every provider. */
    static void clearCouplings() {PROVIDERS.clear();}

    /** The first finite registered answer for the entity, or NaN when no provider has an opinion. */
    static double providerCoupling(Entity entity) {
        for(ToDoubleFunction<Entity> provider:PROVIDERS) {
            double k=provider.applyAsDouble(entity);
            if(Double.isFinite(k))return k;
        }
        return Double.NaN;
    }

    /** The whole coupling k: registered providers, then river_swimmers, then aquatic, then the class row. */
    static double coupling(Entity entity) {
        double k=providerCoupling(entity);
        if(Double.isFinite(k))return k;
        Kind kind=classify(entity);
        RiverEntityState state=RiverEntityState.of(entity);
        return fallback(kind,entity.typeHolder().is(RIVER_SWIMMERS),kind==Kind.AQUATIC,state!=null&&state.beached);
    }

    /** The tag and class fallback, pure: swimmers first, then aquatic, then the class row (a beached item or boat gets 0). */
    static double fallback(Kind kind,boolean swimmer,boolean aquatic,boolean beached) {
        if(swimmer)return SWIMMER_COUPLING;
        if(aquatic||kind==Kind.AQUATIC)return AQUATIC_COUPLING;
        if(beached&&(kind==Kind.ITEM||kind==Kind.BOAT))return 0;
        return 1.0;
    }

    /** The class of an entity the law handles, or null for everything vanilla keeps (TNT, minecarts, projectiles...). */
    static Kind classify(Entity entity) {
        if(entity instanceof ItemEntity||entity instanceof ExperienceOrb)return Kind.ITEM;
        if(entity instanceof AbstractBoat)return Kind.BOAT;
        if(entity instanceof LivingEntity)return entity.typeHolder().is(EntityTypeTags.AQUATIC)?Kind.AQUATIC:Kind.LIVING;
        return null;
    }

    /** The post-move drag {@code LivingEntity.travelInWater} will apply this tick, through the real overridable method. */
    private static double livingDrag(LivingEntity living) {
        return RiverPushLaw.livingDrag(living.isSprinting(),((LivingEntityWaterDragInvoker)(Object)living).realisticWorldgen$waterSlowDown(),
                living.getAttributeValue(Attributes.WATER_MOVEMENT_EFFICIENCY),living.onGround(),
                living.hasEffect(MobEffects.DOLPHINS_GRACE));
    }

    /** Immersion-weighted accumulator over the water voxels of the fluid box (allocation-free apart from itself). */
    static final class Scan {
        private double total,river,sx,sz;
        private int columns;
        void river(double immersed,double cx,double cz) {total+=immersed;river+=immersed;sx+=cx*immersed;sz+=cz*immersed;}
        void other(double immersed) {total+=immersed;}
        void endColumn() {columns++;}
        double meanX() {return river>0?sx/river:0;}
        double meanZ() {return river>0?sz/river:0;}
        /** River voxels must carry at least half of the immersed weight, else a pond or player pool decides (vanilla). */
        boolean riverMajority() {return river>0&&river*2>=total;}
        /** Mean immersed height over the box columns, for the wading smoothstep. */
        double immersedHeight() {return columns>0?total/columns:0;}
    }

    /** Below this weighted authored speed (blocks per tick) vanilla runs instead of braking the entity toward zero. */
    static final double MIN_PUSH_SPEED=RiverPushLaw.MIN_PUSH_SPEED;
    static boolean isPushing(Vec3 target) {return isPushing(target.x,target.z);}
    static boolean isPushing(double x,double z) {return Math.hypot(x,z)>=MIN_PUSH_SPEED;}

    /** The OLD law: relaxes horizontal motion toward the water velocity (the velocity, not the position, settles on c). */
    static Vec3 approach(Vec3 movement,Vec3 current) {
        return new Vec3(movement.x+(current.x-movement.x)*RESPONSE,movement.y,
                movement.z+(current.z-movement.z)*RESPONSE);
    }
}
