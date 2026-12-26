package org.realisticworldgen.fabric;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Registry;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.network.syncher.SynchedEntityData;
import net.minecraft.resources.Identifier;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.MobCategory;
import net.minecraft.world.entity.MoverType;
import net.minecraft.world.level.Explosion;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.storage.ValueInput;
import net.minecraft.world.level.storage.ValueOutput;
import net.minecraft.world.phys.Vec3;

/**
 * VOLCANOES-V2 2.5, card VO-11: a volcanic bomb in flight. A custom entity, not a vanilla {@code FallingBlockEntity}: a falling
 * block places itself where it lands and breaks what it lands in without asking anyone, and a bomb must never do either. This
 * entity only flies (gravity, a little drag, the vanilla collision of {@link #move}); when it touches ground, a wall, water or a
 * living thing it hands the landing to {@link VolcanicBombs#land}, which asks the eruption block-write policy for every block, and
 * removes itself. It places and breaks nothing itself.
 *
 * <p>Never saved (it would be a stale projectile after a restart), never summoned, fire-immune, not pickable. The client draws a
 * tumbling magma block ({@code VolcanicBombRenderer}) and a smoke and ember trail; both sides run the same flight, the server's
 * position updates correct the client.
 */
public final class VolcanicBombEntity extends Entity {
    public static final ResourceKey<EntityType<?>> KEY =
            ResourceKey.create(Registries.ENTITY_TYPE, Identifier.fromNamespaceAndPath(RealisticWorldgen.ID, "volcanic_bomb"));
    public static final EntityType<VolcanicBombEntity> TYPE = EntityType.Builder.<VolcanicBombEntity>of(VolcanicBombEntity::new, MobCategory.MISC)
            .sized(.8f, .8f).clientTrackingRange(10).updateInterval(2).fireImmune().noSave().noSummon().build(KEY);

    /** The block the client draws. */
    public static final BlockState LOOK = Blocks.MAGMA_BLOCK.defaultBlockState();

    private float damage = (VolcanicBombs.DAMAGE_MIN + VolcanicBombs.DAMAGE_MAX) / 2;
    private int age;
    VolcanicBombs.ImpactSounds impacts; // server only, never saved or synced

    public boolean repeatImpact(ServerLevel server, double x, double y, double z) {
        return impacts != null && isRemoved() && level() == server
                && impacts.repeats(server.getGameTime(), new Vec3(x, y, z),
                        server.players(), Entity::position);
    }

    public VolcanicBombEntity(EntityType<VolcanicBombEntity> type, Level level) {
        super(type, level);
    }

    /** Registers the entity type (from {@code WorldgenContent}, so the test bootstrap gets it too). */
    public static void register() {
        Registry.register(BuiltInRegistries.ENTITY_TYPE, KEY.identifier(), TYPE);
    }

    void setDamage(float damage) {
        this.damage = Math.clamp(damage, VolcanicBombs.DAMAGE_MIN, VolcanicBombs.DAMAGE_MAX);
    }

    float damage() {
        return damage;
    }

    @Override
    protected void defineSynchedData(SynchedEntityData.Builder builder) {}

    @Override
    protected double getDefaultGravity() {
        return VolcanicBombs.GRAVITY;
    }

    @Override
    public void tick() {
        super.tick();
        applyGravity();
        move(MoverType.SELF, getDeltaMovement());
        setDeltaMovement(getDeltaMovement().scale(VolcanicBombs.DRAG));
        if(level() instanceof ServerLevel server) {
            age++;
            if(isRemoved()) return;
            if(!server.hasChunkAt(blockPosition()) || age > VolcanicBombs.MAX_AGE) {
                discard();
                return;
            }
            boolean landed = horizontalCollision || verticalCollision || onGround() || isInWater() || isInLava()
                    || age > 2 && !server.getEntities(this, getBoundingBox().inflate(.15), VolcanicBombEntity::hittable).isEmpty();
            if(landed) land(server);
        } else {
            // the trail: smoke every tick, an ember now and then
            level().addParticle(ParticleTypes.LARGE_SMOKE, getX(), getY() + .4, getZ(), 0, 0, 0);
            if(age++ % 2 == 0) level().addParticle(ParticleTypes.FLAME, getX(), getY() + .4, getZ(), 0, 0, 0);
        }
    }

    private static boolean hittable(Entity e) {
        return e instanceof LivingEntity living && living.isAlive() && !living.isSpectator();
    }

    private void land(ServerLevel server) {
        double x = getX(), y = getY() + .4, z = getZ();
        discard();
        VolcanicBombs.land(new VolcanicBombs.LiveEnv(server, this), x, y, z, damage, server.getRandom().nextDouble());
    }

    @Override
    public boolean hurtServer(ServerLevel level, DamageSource source, float amount) {
        return false;
    }

    @Override
    public boolean isPickable() {
        return false;
    }

    @Override
    public boolean isAttackable() {
        return false;
    }

    @Override
    public boolean ignoreExplosion(Explosion explosion) {
        return true;
    }

    @Override
    protected MovementEmission getMovementEmission() {
        return MovementEmission.NONE;
    }

    @Override
    protected void readAdditionalSaveData(ValueInput input) {}

    @Override
    protected void addAdditionalSaveData(ValueOutput output) {}

    /** The cell the bomb is in now (for tests and the renderer's light). */
    BlockPos cell() {
        return BlockPos.containing(getX(), getY() + .4, getZ());
    }
}
