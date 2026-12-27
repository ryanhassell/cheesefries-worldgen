package org.realisticworldgen.fabric;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.WeakHashMap;
import java.util.function.BooleanSupplier;
import java.util.function.Function;
import java.util.function.IntFunction;
import net.minecraft.core.BlockPos;
import net.minecraft.core.component.DataComponents;
import net.minecraft.network.chat.Component;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.saveddata.maps.MapId;
import net.minecraft.world.level.saveddata.maps.MapItemSavedData;
import org.realisticworldgen.planet.Deposit;
import org.realisticworldgen.planet.Deposits;

/** Paid, local table surveys. The menu owns interaction and the empty result slot. */
final class ProspectorOrders {
    private ProspectorOrders() {}
    record Result(ItemStack chart,Component line) {}

    private static final String KEY="menu."+RealisticWorldgen.ID+".prospector.order.";
    private static final Map<MinecraftServer,Attempts> LIMITS=Collections.synchronizedMap(new WeakHashMap<>());

    static int count() {return ProspectorGuide.ALL.size();}
    private static boolean valid(int i) {return i>=0&&i<count();}

    static Component name(int i) {
        return valid(i)?ProspectorGuide.ALL.get(i).nameLabel():Component.translatable(KEY+"invalid");
    }

    // Resolve registered items only when the screen asks. Each call returns its own stack.
    static ItemStack icon(int i) {
        if(!valid(i)) return ItemStack.EMPTY;
        return new ItemStack(switch(ProspectorGuide.ALL.get(i)) {
            case COAL -> Items.COAL;
            case IRON -> Items.RAW_IRON;
            case COPPER -> Items.RAW_COPPER;
            case TIN -> NewOreItems.RAW_TIN;
            case LEAD -> NewOreItems.RAW_LEAD;
            case ZINC -> NewOreItems.RAW_ZINC;
            case REDSTONE -> Items.REDSTONE;
            case FLUORITE -> NewOreItems.FLUORITE;
            case LAPIS -> Items.LAPIS_LAZULI;
            case SILVER -> NewOreItems.RAW_SILVER;
            case GOLD -> Items.RAW_GOLD;
            case PLATINUM -> NewOreItems.RAW_PLATINUM;
            case GARNET -> NewOreItems.GARNET;
            case JADE -> NewOreItems.JADE;
            case OPAL -> NewOreItems.OPAL;
            case EMERALD -> Items.EMERALD;
            case DIAMOND -> Items.DIAMOND;
            case RUBY -> NewOreItems.RUBY;
            case SAPPHIRE -> NewOreItems.SAPPHIRE;
        });
    }

    static int price(int i) {
        if(!valid(i)) return 0;
        return switch(MineralSurvey.District.forOre(ProspectorGuide.ALL.get(i).ore)) {
            case WORKINGS -> 10;
            case BASE -> 14;
            case PRECIOUS -> 20;
            case GEMS -> 26;
            case null -> 0;
        };
    }

    static boolean afford(Inventory inventory,int i) {
        int cost=price(i);
        return cost>0&&payment(inventory,cost,false);
    }

    // Same walk for quoting and committing. Only commit after a successful check and issue
    // in the same server action. Equipment, offhand, cursor and table slots never participate.
    private static boolean payment(Inventory inventory,int emeralds,boolean commit) {
        int compass=1;
        var items=inventory.getNonEquipmentItems();
        for(int slot=0;slot<items.size();slot++) {
            var stack=items.get(slot);
            if(stack.isEmpty()) continue;
            int take;
            if(emeralds>0&&stack.is(Items.EMERALD)&&stack.getComponentsPatch().isEmpty()) {
                take=Math.min(emeralds,stack.getCount());
                emeralds-=take;
            } else if(compass>0&&stack.is(Items.COMPASS)&&stack.getComponentsPatch().isEmpty()) {
                take=1;
                compass=0;
            } else continue;
            if(commit) inventory.removeItem(slot,take);
            if(emeralds==0&&compass==0) return true;
        }
        return false;
    }

    // Server ticks survive menu reopens, dimension changes and player object replacement.
    // Expire in insertion order, retaining neither players nor a reference to the server.
    static final class Attempts {
        private final LinkedHashMap<UUID,Integer> recent=new LinkedHashMap<>();
        boolean claim(UUID id,int tick) {
            while(!recent.isEmpty()&&Integer.compareUnsigned(tick-recent.firstEntry().getValue(),20)>=0)
                recent.pollFirstEntry();
            return recent.putIfAbsent(id,tick)==null;
        }
    }

    static Result order(ServerPlayer player,BlockPos origin,int i) {
        var world=player.level();
        if(world.dimension()!=Level.OVERWORLD||!(world.getChunkSource().getGenerator() instanceof PlanetChunkGenerator generator))
            return fail("world");
        // A click must never build the planet-wide deposit index.
        var deposits=generator.model().derived(Deposits.class);
        if(deposits==null) return fail("cold");
        var server=world.getServer();
        var limits=LIMITS.computeIfAbsent(server,s->new Attempts());
        int x=origin.getX(),z=origin.getZ();
        var survey=new Survey(origin,r->deposits.near(x-r,z-r,x+r,z+r),
                MineralSurvey.loaded(world),data->{
                    var id=world.getFreeMapId();
                    world.setMapData(id,data);
                    return id;
                });
        return survey.buy(player.getInventory(),i,()->limits.claim(player.getUUID(),server.getTickCount()));
    }

    private static Result fail(String reason,Object... args) {
        return new Result(ItemStack.EMPTY,Component.translatable(KEY+reason,args));
    }

    record Survey(BlockPos origin,IntFunction<List<Deposit>> bodies,MineralSurvey.Loaded chunks,
                  Function<MapItemSavedData,MapId> save) {
        Result buy(Inventory inventory,int i,BooleanSupplier claim) {
            int cost=price(i);
            if(cost==0) return fail("invalid");
            if(!payment(inventory,cost,false)) return fail("payment",cost);
            if(!claim.getAsBoolean()) return fail("wait");
            var ore=ProspectorGuide.ALL.get(i).ore;
            var find=MineralSurvey.survey(origin,MineralSurvey.District.forOre(ore),ore,bodies,chunks);
            if(find==null) return fail("missing",name(i));

            // Vanilla scale-one map, but finish the entire sketch before allocating its ID.
            var pos=find.surface();
            var data=MapItemSavedData.createFresh(pos.getX(),pos.getZ(),(byte)1,true,true,Level.OVERWORLD);
            var chart=new ItemStack(Items.FILLED_MAP);
            ProspectingMap.chart(chart,data,find,chunks);
            if(!payment(inventory,cost,false)) return fail("payment",cost);
            chart.set(DataComponents.MAP_ID,save.apply(data));
            payment(inventory,cost,true);
            inventory.setChanged();
            return new Result(chart,Component.translatable(KEY+"ready",name(i)));
        }
    }
}
