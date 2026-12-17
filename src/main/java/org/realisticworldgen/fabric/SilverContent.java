package org.realisticworldgen.fabric;

import net.fabricmc.fabric.api.creativetab.v1.CreativeModeTabEvents;
import net.minecraft.core.Direction;
import net.minecraft.core.Position;
import net.minecraft.core.Registry;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.Identifier;
import net.minecraft.resources.ResourceKey;
import net.minecraft.tags.BlockTags;
import net.minecraft.tags.TagKey;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.MobCategory;
import net.minecraft.world.entity.projectile.Projectile;
import net.minecraft.world.entity.projectile.arrow.AbstractArrow;
import net.minecraft.world.item.ArrowItem;
import net.minecraft.world.item.CreativeModeTabs;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.ToolMaterial;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.storage.ValueInput;
import net.minecraft.world.phys.EntityHitResult;

/** NO-11 (NEW-ORES 5.2). Silver: a sword and an arrow that hit the dead and the burnt harder.
 *
 *  <p>Both read one tag, {@code #realistic_worldgen:silver_bane}: {@code #minecraft:undead} (zombies, skeletons, phantoms, wither...),
 *  {@code realistic_worldgen:smoldered} and {@code realistic_worldgen:embered} (the volcanic undead are not in vanilla's tag). The sword
 *  adds {@link #SWORD_BONUS} through {@code Item.getAttackDamageBonus(Entity, float, DamageSource)}, which {@code Player.attack} calls;
 *  the arrow ({@link SilverArrow}) adds {@link #ARROW_BONUS} to the damage of its hit. Nothing else changes against a cow.
 *
 *  <p>Sword material: durability 160 (under copper's 190 and iron's 250, silver being soft), speed 6, attack bonus 1, enchantability 20
 *  (high, like gold); its mining tag is gold's (only a sword exists, so it mines nothing). It is repaired by silver ingots.
 *  <p>Arrow: 1 silver nugget + 1 stick + 1 feather make 4 (the proposal "1 nugget per 4 arrows"), the vanilla arrow's own shape. */
public final class SilverContent {
    private SilverContent() {}
    private static Identifier id(String path) {return Identifier.fromNamespaceAndPath(RealisticWorldgen.ID,path);}

    /** Extra damage of a silver sword against a target in the bane tag, and of a silver arrow's hit. */
    public static final float SWORD_BONUS=3F;
    public static final float ARROW_BONUS=2F;

    public static final TagKey<EntityType<?>> SILVER_BANE=TagKey.create(Registries.ENTITY_TYPE,id("silver_bane"));
    public static final TagKey<Item> SILVER_TOOL_MATERIALS=TagKey.create(Registries.ITEM,id("silver_tool_materials"));

    public static final ToolMaterial TOOL=new ToolMaterial(BlockTags.INCORRECT_FOR_GOLD_TOOL,160,6F,1F,20,SILVER_TOOL_MATERIALS);

    /** The one rule both weapons use: is this kind of creature in the bane tag. A type-level test, so it needs no world. */
    public static boolean isBane(EntityType<?> type) {return type.builtInRegistryHolder().is(SILVER_BANE);}
    public static float swordBonusAgainst(EntityType<?> type) {return isBane(type)?SWORD_BONUS:0F;}

    /** A sword whose bonus damage comes from the bane tag. {@code Player.attack} adds {@link #getAttackDamageBonus} to the attack's damage. */
    public static final class SilverSword extends Item {
        public SilverSword(Properties p) {super(p);}
        @Override public float getAttackDamageBonus(Entity target,float damage,DamageSource source) {return swordBonusAgainst(target.getType());}
    }

    /** The arrow in flight. Its base damage is vanilla's 2.0 (times speed, rounded up, by {@code AbstractArrow.onHitEntity}); against a
     *  bane creature the base is raised for the one hit by {@link #ARROW_BONUS} divided by the speed, so the pre-enchantment damage rises
     *  by exactly the bonus, then restored (a piercing arrow goes on to the next target). */
    public static final class SilverArrow extends AbstractArrow {
        private double base=2.0;
        public SilverArrow(EntityType<? extends SilverArrow> type,Level level) {super(type,level);}
        public SilverArrow(Level level,LivingEntity owner,ItemStack pickup,ItemStack weapon) {super(ARROW_TYPE,owner,level,pickup,weapon);}
        public SilverArrow(Level level,double x,double y,double z,ItemStack pickup,ItemStack weapon) {super(ARROW_TYPE,x,y,z,level,pickup,weapon);}
        @Override public void setBaseDamage(double d) {base=d;super.setBaseDamage(d);}
        @Override protected void readAdditionalSaveData(ValueInput in) {super.readAdditionalSaveData(in);base=in.getDoubleOr("damage",2.0);}
        @Override protected ItemStack getDefaultPickupItem() {return new ItemStack(ARROW);}
        /** Base damage for a hit at this speed on this kind of creature. Pure, so the test needs no world. */
        static double baseDamageFor(double stored,EntityType<?> target,double speed) {
            return isBane(target)&&speed>1e-6?stored+ARROW_BONUS/speed:stored;
        }
        @Override protected void onHitEntity(EntityHitResult hit) {
            double raised=baseDamageFor(base,hit.getEntity().getType(),getDeltaMovement().length());
            super.setBaseDamage(raised);
            try {super.onHitEntity(hit);} finally {super.setBaseDamage(base);}
        }
    }

    /** The arrow item: vanilla's {@code ArrowItem} with a silver arrow entity. */
    public static final class SilverArrowItem extends ArrowItem {
        public SilverArrowItem(Properties p) {super(p);}
        @Override public AbstractArrow createArrow(Level level,ItemStack ammo,LivingEntity owner,ItemStack weapon) {return new SilverArrow(level,owner,ammo.copyWithCount(1),weapon);}
        @Override public Projectile asProjectile(Level level,Position pos,ItemStack stack,Direction dir) {
            var a=new SilverArrow(level,pos.x(),pos.y(),pos.z(),stack.copyWithCount(1),null);
            a.pickup=AbstractArrow.Pickup.ALLOWED;
            return a;
        }
    }

    public static final ResourceKey<Item> SWORD_KEY=ResourceKey.create(Registries.ITEM,id("silver_sword")),ARROW_KEY=ResourceKey.create(Registries.ITEM,id("silver_arrow"));
    public static final Item SWORD=new SilverSword(new Item.Properties().sword(TOOL,3F,-2.4F).setId(SWORD_KEY));
    public static final Item ARROW=new SilverArrowItem(new Item.Properties().setId(ARROW_KEY));
    /** Sized and tracked as vanilla's arrow is. */
    public static final EntityType<SilverArrow> ARROW_TYPE=EntityType.Builder.<SilverArrow>of(SilverArrow::new,MobCategory.MISC)
            .noLootTable().sized(.5F,.5F).eyeHeight(.13F).clientTrackingRange(4).updateInterval(20)
            .build(ResourceKey.create(Registries.ENTITY_TYPE,id("silver_arrow")));

    private static boolean registered;
    /** Called from WorldgenContent.register next to BronzeContent, so the in-memory tests register the same way the game does. */
    static synchronized void register() {
        if(registered) return;
        registered=true;
        Registry.register(BuiltInRegistries.ITEM,id("silver_sword"),SWORD);
        Registry.register(BuiltInRegistries.ITEM,id("silver_arrow"),ARROW);
        Registry.register(BuiltInRegistries.ENTITY_TYPE,id("silver_arrow"),ARROW_TYPE);
        CreativeModeTabEvents.modifyOutputEvent(CreativeModeTabs.COMBAT).register(e->{e.accept(SWORD);e.accept(ARROW);});
    }
}
