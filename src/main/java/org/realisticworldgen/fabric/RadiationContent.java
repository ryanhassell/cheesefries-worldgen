package org.realisticworldgen.fabric;

import net.fabricmc.fabric.api.creativetab.v1.CreativeModeTabEvents;
import net.minecraft.core.Holder;
import net.minecraft.core.Registry;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.effect.MobEffect;
import net.minecraft.world.effect.MobEffectCategory;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.ai.attributes.Attribute;
import net.minecraft.world.entity.ai.attributes.AttributeMap;
import net.minecraft.world.entity.ai.attributes.AttributeModifier;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.item.CreativeModeTabs;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.TooltipFlag;
import net.minecraft.world.item.component.TooltipDisplay;
import org.realisticworldgen.planet.HostOreTable;
import org.realisticworldgen.planet.Radiation;
import java.util.function.BiConsumer;
import java.util.function.Consumer;

/** NO-13, NEW-ORES 5.4: the Geiger counter, radiation sickness, and the dose a player keeps. The rules are {@link Radiation}'s pure statics;
 *  this class holds the registered pieces ({@code realistic_worldgen:geiger_counter}, {@code radiation_sickness}, the dose attachment) and
 *  the reading of what a player carries. {@link RadiationService} runs them once a second. */
public final class RadiationContent {
    private RadiationContent() {}
    private static Identifier id(String path) {return Identifier.fromNamespaceAndPath(RealisticWorldgen.ID,path);}

    // ---------------------------------------------------------------- the sickness

    /** The attribute modifier tier 2 and 3 carry: weakness, as a lowered attack. Tier 1 carries none, so tier 1 is hunger only. */
    static final Identifier WEAKNESS_ID=id("radiation_sickness_weakness");
    static final double WEAKNESS_ATTACK=-3.0;
    /** Hunger exhaustion a second, for each tier (vanilla's hunger effect is 0.1 a second a level). */
    static final float EXHAUSTION_PER_SECOND=.1F;

    /** Tier 1 (amplifier 0) hunger, tier 2 weakness as well, tier 3 slow damage as well down to one heart. Players only: a mob that somehow
     *  carries it is untouched, and creative and spectator are immune. The amplifier is the tier minus one. */
    public static final class SicknessEffect extends MobEffect {
        SicknessEffect() {super(MobEffectCategory.HARMFUL,0x9BB23A);}

        /** The pure rule of who feels it: a living player who is not creative and not spectator. */
        static boolean affects(LivingEntity entity) {
            return entity instanceof ServerPlayer player&&!player.isCreative()&&!player.isSpectator();
        }

        @Override public boolean shouldApplyEffectTickThisTick(int remaining,int amplifier) {return remaining%20==0;}

        @Override public boolean applyEffectTick(ServerLevel level,LivingEntity entity,int amplifier) {
            if(!affects(entity)) return true;
            ((ServerPlayer)entity).causeFoodExhaustion(EXHAUSTION_PER_SECOND*(amplifier+1));
            float damage=Radiation.sicknessDamage(amplifier+1,entity.getHealth());
            if(damage>0) entity.hurtServer(level,level.damageSources().magic(),damage);
            return true;
        }

        /** Weakness from tier 2 on: the modifier is absent at amplifier 0. Kept for callers of the 26.3 template path, but the game does NOT
         *  call it when an effect is applied (see {@link #addAttributeModifiers}). */
        @Override public void createModifiers(int amplifier,BiConsumer<Holder<Attribute>,AttributeModifier> into) {
            if(amplifier>=1) into.accept(Attributes.ATTACK_DAMAGE,weakness());
        }

        private static AttributeModifier weakness() {
            return new AttributeModifier(WEAKNESS_ID,WEAKNESS_ATTACK,AttributeModifier.Operation.ADD_VALUE);
        }

        /** The path 26.3's LivingEntity really takes when an effect is added or its amplifier changes: remove first (as vanilla does), then
         *  add the weakness only from amplifier 1 on. Not {@code addAttributeModifier}, whose template scales with the amplifier. */
        @Override public void addAttributeModifiers(AttributeMap map,int amplifier) {
            super.addAttributeModifiers(map,amplifier);
            var attack=map.getInstance(Attributes.ATTACK_DAMAGE);
            if(attack==null) return;
            attack.removeModifier(WEAKNESS_ID);
            if(amplifier>=1) attack.addPermanentModifier(weakness());
        }

        /** Always removed when the effect ends or is removed. */
        @Override public void removeAttributeModifiers(AttributeMap map) {
            super.removeAttributeModifiers(map);
            var attack=map.getInstance(Attributes.ATTACK_DAMAGE);
            if(attack!=null) attack.removeModifier(WEAKNESS_ID);
        }
    }

    public static final Identifier SICKNESS_ID=id("radiation_sickness");
    public static final SicknessEffect SICKNESS=new SicknessEffect();
    private static Holder<MobEffect> sicknessHolder;
    /** The registered holder of the sickness (null before registration). */
    public static Holder<MobEffect> sickness() {return sicknessHolder;}

    // ---------------------------------------------------------------- the Geiger counter

    public static final Identifier GEIGER_ID=id("geiger_counter");
    /** The counter: it does nothing in the hand but be held ({@link RadiationService} clicks to a player holding it in either hand). It shows
     *  no arrow, no number and no direction: only a rate. */
    public static final Item GEIGER=new Item(new Item.Properties().setId(ResourceKey.create(Registries.ITEM,GEIGER_ID)).stacksTo(1)) {
        @Override public void appendHoverText(ItemStack stack,Item.TooltipContext context,TooltipDisplay display,Consumer<Component> lines,TooltipFlag flag) {
            super.appendHoverText(stack,context,display,lines,flag);
            lines.accept(Component.translatable("tooltip.realistic_worldgen.geiger_counter"));
        }
    };

    private static final Identifier FEVER_ID = id("fever_thermometer");
    public static final Item FEVER_THERMOMETER = new FeverThermometerItem(
            new Item.Properties().setId(ResourceKey.create(Registries.ITEM, FEVER_ID)).stacksTo(1));

    // ---------------------------------------------------------------- what a player carries

    /** The item paths of the uranium ore blocks: the uranium rows of {@code HostOreTable.MOD_ROWS}, so a renamed ore block (a mineral name)
     *  stays counted as long as the table is kept. */
    static final java.util.Set<String> URANIUM_ORE_PATHS=HostOreTable.MOD_ROWS.stream().filter(r->r.ore().equals("uranium"))
            .map(r->r.blockId().substring(r.blockId().indexOf(':')+1)).collect(java.util.stream.Collectors.toUnmodifiableSet());

    /** Whether a stack is uranium: raw uranium or any uranium ore block of the host-ore table (a mod item). */
    public static boolean isUranium(ItemStack stack) {
        if(stack.isEmpty()) return false;
        var key=BuiltInRegistries.ITEM.getKey(stack.getItem());
        if(key==null||!RealisticWorldgen.ID.equals(key.getNamespace())) return false;
        String path=key.getPath();
        return path.equals("raw_uranium")||URANIUM_ORE_PATHS.contains(path);
    }

    public static int stacksIn(ItemStack stack) {
        if(stack.isEmpty()||stack.getItem()==LeadContent.CHEST_ITEM) return 0;
        int n=isUranium(stack)?1:0;
        var box=stack.get(DataComponents.CONTAINER);
        if(box!=null) n+=(int)box.nonEmptyItemCopyStream().filter(RadiationContent::isUranium).count();
        var bundle=stack.get(DataComponents.BUNDLE_CONTENTS);
        if(bundle!=null) n+=(int)bundle.itemCopies().filter(RadiationContent::isUranium).count();
        return n;
    }

    /** The uranium stacks a list of carried stacks gives. */
    public static int carried(Iterable<ItemStack> stacks) {
        int n=0;
        for(var s:stacks) n+=stacksIn(s);
        return n;
    }

    private static boolean registered;
    /** Called from WorldgenContent.register next to LeadContent, so the in-memory tests register the same way the game does. */
    static synchronized void register() {
        if(registered) return;
        registered=true;
        sicknessHolder=Registry.registerForHolder(BuiltInRegistries.MOB_EFFECT,SICKNESS_ID,SICKNESS);
        Registry.register(BuiltInRegistries.ITEM,GEIGER_ID,GEIGER);
        Registry.register(BuiltInRegistries.ITEM, FEVER_ID, FEVER_THERMOMETER);
        CreativeModeTabEvents.modifyOutputEvent(CreativeModeTabs.TOOLS_AND_UTILITIES).register(entries -> {
            entries.accept(GEIGER);
            entries.accept(FEVER_THERMOMETER);
        });
    }
}
