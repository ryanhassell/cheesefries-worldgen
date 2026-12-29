package org.realisticworldgen.fabric;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.WeakHashMap;
import java.util.function.BiFunction;
import java.util.function.BooleanSupplier;
import java.util.function.Function;
import java.util.function.Consumer;
import java.util.function.Supplier;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.Future;
import java.util.concurrent.FutureTask;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import net.minecraft.core.BlockPos;
import net.minecraft.core.component.DataComponents;
import net.minecraft.network.chat.Component;
import net.minecraft.network.protocol.game.ClientboundSetPlayerInventoryPacket;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.border.WorldBorder;
import net.minecraft.world.level.saveddata.maps.MapId;
import net.minecraft.world.level.saveddata.maps.MapItemSavedData;
import org.realisticworldgen.planet.PlanetModel;

/** Paid, planet-wide table surveys. The menu owns interaction and the empty result slot. */
final class ProspectorOrders {
    private ProspectorOrders() {}
    private static final int PER_ORDER=4, MAX_CHECKED=16;

    // Only the open table remembers confirmed misses. No draft or worker survives a batch.
    record Resume(int index,List<BlockPos> skipped) {
        Resume {skipped=List.copyOf(skipped);}
        List<BlockPos> forMineral(int i) {return index==i?skipped:List.of();}
    }

    record Result(ItemStack chart,Component line,Pending retry,Resume resume,
                  List<ClientboundSetPlayerInventoryPacket> debits) {
        Result(ItemStack chart,Component line,Pending retry,Resume resume) {this(chart,line,retry,resume,List.of());}
        Result(ItemStack chart,Component line) {this(chart,line,null,null);}
    }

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
        return valid(i)&&quote(inventory,i).ready();
    }

    static ProspectorMenu.Payment quote(Inventory inventory,int i) {
        return payment(inventory,price(i),null);
    }

    // Same walk for quoting and committing. Only commit after a successful check and issue
    // in the same server action. Equipment, offhand, cursor and table slots never participate.
    private static ProspectorMenu.Payment payment(Inventory inventory,int cost,
                                                  List<ClientboundSetPlayerInventoryPacket> debits) {
        int emeralds=cost,compass=1;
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
            if(debits!=null) {
                inventory.removeItem(slot,take);
                debits.add(inventory.createInventoryUpdatePacket(slot));
            }
            if(emeralds==0&&compass==0) break;
        }
        return new ProspectorMenu.Payment(cost-emeralds,cost,compass==0);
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

    // Like /planet locate, start the cold index and all geometry work off the tick thread.
    // Give table orders their own bounded queue so operator commands cannot starve them.
    private static final ThreadPoolExecutor SEARCH=new ThreadPoolExecutor(1,1,30,TimeUnit.SECONDS,
            new ArrayBlockingQueue<>(16),r->{
        var t=new Thread(r,"prospecting-survey");
        t.setDaemon(true);
        t.setPriority(Thread.NORM_PRIORITY-1);
        return t;
    });
    static {SEARCH.allowCoreThreadTimeOut(true);}

    record Draft(MineralSurvey.Find target,byte[] sketch) {}

    /** A pending order belongs to a single open menu. It owns no living object, stack, level or map ID.
     * Never wait in broadcastChanges. If the bounded worker is full, keep the order in the menu until it fits. */
    static final class Pending {
        final int index;
        private final AtomicBoolean cancelled=new AtomicBoolean();
        private final FutureTask<Draft> task;
        private boolean submitted;
        private final List<BlockPos> exhausted;
        private final BiFunction<BooleanSupplier,List<BlockPos>,Draft> work;

        Pending(int i,Function<BooleanSupplier,Draft> work) {
            this(i,(stop,ignored)->work.apply(stop),List.of());
        }

        Pending(int i,BiFunction<BooleanSupplier,List<BlockPos>,Draft> work,List<BlockPos> exhausted) {
            index=i;
            this.work=work;
            this.exhausted=List.copyOf(exhausted);
            task=new FutureTask<>(()->work.apply(cancelled::get,this.exhausted));
        }

        // At most three alternatives per click. Each goes back through the bounded
        // queue on a later menu tick. Never hold a previous draft, player or level.
        private Result depleted(BlockPos pos) {
            if(cancelled.get()||exhausted.contains(pos))return fail("failed");
            var skipped=new ArrayList<>(exhausted);
            skipped.add(pos.immutable());
            if(skipped.size()>=MAX_CHECKED)return fail("worked",name(index));
            if(skipped.size()%PER_ORDER==0)
                return new Result(ItemStack.EMPTY,Component.translatable(KEY+"continue",name(index)),
                        null,new Resume(index,skipped));
            return new Result(ItemStack.EMPTY,searching(index),new Pending(index,work,skipped),null);
        }

        boolean ready() {
            if(!submitted&&!task.isDone()&&SEARCH.getQueue().remainingCapacity()>0) {
                try {
                    SEARCH.execute(task);
                    submitted=true;
                } catch(RejectedExecutionException full) {
                    // Another world took the last slot. Retry on a later broadcast.
                }
            }
            return task.isDone();
        }

        void cancel() {
            cancelled.set(true);
            task.cancel(false);
            SEARCH.remove(task);
        }

        Draft result() {
            return cancelled.get()||task.isCancelled()?null:task.resultNow();
        }

        Throwable problem() {
            return task.exceptionNow();
        }

        boolean failed() {
            return task.state()==Future.State.FAILED;
        }
    }

    static Component preflight(Inventory inventory,int i,BooleanSupplier claim) {
        int cost=price(i);
        if(cost==0)return Component.translatable(KEY+"invalid");
        if(!payment(inventory,cost,null).ready())return Component.translatable(KEY+"payment",cost);
        if(!claim.getAsBoolean())return Component.translatable(KEY+"wait");
        return null;
    }

    /** Construct the worker from immutable input, never from an open menu or its owner. */
    static Component start(ServerPlayer player,BlockPos origin,int i,Resume resume,Consumer<Pending> accept) {
        var world=player.level();
        if(world.dimension()!=Level.OVERWORLD||!(world.getChunkSource().getGenerator() instanceof PlanetChunkGenerator generator))
            return Component.translatable(KEY+"world");
        var server=world.getServer();
        var attempts=LIMITS.computeIfAbsent(server,s->new Attempts());
        var error=preflight(player.getInventory(),i,()->attempts.claim(player.getUUID(),server.getTickCount()));
        if(error!=null)return error;
        accept.accept(search(i,origin,generator::model,resume,bounds(world.getWorldBorder())));
        return null;
    }

    static ProspectingLocator.Bounds bounds(WorldBorder border) {
        return new ProspectingLocator.Bounds(border.getMinX(),border.getMaxX(),border.getMinZ(),border.getMaxZ());
    }

    static Pending search(int i,BlockPos origin,Supplier<PlanetModel> source,Resume resume) {
        return search(i,origin,source,resume,null);
    }

    static Pending search(int i,BlockPos origin,Supplier<PlanetModel> source,Resume resume,
                          ProspectingLocator.Bounds bounds) {
        var ore=ProspectorGuide.ALL.get(i).ore;
        BlockPos point=origin.immutable();
        return new Pending(i,(cancelled,exhausted)->{
            var model=source.get();
            if(cancelled.getAsBoolean())return null;
            var target=ProspectingLocator.find(model,point,ore,cancelled,exhausted,bounds);
            if(target==null||cancelled.getAsBoolean())return null;
            byte[] sketch=SurveySketch.draw(model,target.surface(),cancelled);
            return sketch==null||cancelled.getAsBoolean()?null:new Draft(target,sketch);
        },resume==null?List.of():resume.forMineral(i));
    }

    static Component searching(int i) {
        return Component.translatable(KEY+"searching",name(i));
    }

    static Result finish(ServerPlayer owner,Pending pending) {
        var world=owner.level();
        return finish(owner.getInventory(),pending,MineralSurvey.loaded(world),world.getWorldBorder(),
                ()->owner.connection!=null&&owner.connection.isAcceptingMessages(),data->{
            var id=world.getFreeMapId();
            world.setMapData(id,data);
            return id;
        });
    }

    static Result finish(Inventory inventory,Pending pending,MineralSurvey.Loaded chunks,
                         BooleanSupplier connected,Function<MapItemSavedData,MapId> save) {
        return finish(inventory,pending,chunks,null,connected,save);
    }

    static Result finish(Inventory inventory,Pending pending,MineralSurvey.Loaded chunks,WorldBorder border,
                         BooleanSupplier connected,Function<MapItemSavedData,MapId> save) {
        if(pending.failed()) {
            RealisticWorldgen.LOGGER.error("Planet survey for {} failed",ProspectorGuide.ALL.get(pending.index).ore.id(),pending.problem());
            return fail("failed");
        }
        var draft=pending.result();
        // The playable area may have changed since the order. An unloaded X has no Ground to ask.
        if(border!=null&&draft!=null&&draft.target()!=null) {
            var pos=draft.target().surface();
            if(!border.isWithinBounds(pos.getX()+.5,pos.getZ()+.5))return fail("failed");
        }
        return complete(inventory,pending.index,draft,chunks,connected,save,pending);
    }

    private static Result fail(String reason,Object... args) {
        return new Result(ItemStack.EMPTY,Component.translatable(KEY+reason,args));
    }

    // The worker sees original geology. Do not charge for a known exhausted X.
    // A silk-touched replacement can still have real ore below it in the same column.
    private static MineralSurvey.Find recheck(MineralSurvey.Find find,MineralSurvey.Ground ground) {
        var pos=find.surface();
        int x=pos.getX(),z=pos.getZ(),y=pos.getY()-find.depth();
        // Test the predicted block at its original Y. Measure both its depth and
        // the fallback search from today's surface, just like Check X.
        int top=ground.height(x,z);
        if(y<=top&&ground.naturalOre(x,y,z,ground.state(x,y,z))==find.ore())
            return new MineralSurvey.Find(find.ore(),pos.atY(top),top-y);
        for(int depth=0;depth<=MineralSurvey.DEPTH;depth++) {
            int at=top-depth;
            if(at==y)continue;
            if(ground.naturalOre(x,at,z,ground.state(x,at,z))==find.ore())
                return new MineralSurvey.Find(find.ore(),pos.atY(top),depth);
        }
        return null;
    }

    /** Called only on the server after revalidating the open menu and its empty output.
     * Nothing from a stale search allocates map data or takes items. */
    static Result complete(Inventory inventory,int i,Draft draft,MineralSurvey.Loaded chunks,
                           BooleanSupplier connected,Function<MapItemSavedData,MapId> save) {
        return complete(inventory,i,draft,chunks,connected,save,null);
    }

    private static Result complete(Inventory inventory,int i,Draft draft,MineralSurvey.Loaded chunks,
                                   BooleanSupplier connected,Function<MapItemSavedData,MapId> save,Pending pending) {
        int cost=price(i);
        if(cost==0)return fail("invalid");
        if(draft==null||draft.target()==null) {
            if(pending!=null&&pending.cancelled.get())return fail("failed");
            return pending!=null&&!pending.exhausted.isEmpty()?fail("worked",name(i)):fail("missing",name(i));
        }
        var find=draft.target();
        var pos=find.surface();
        if(find.ore()!=ProspectorGuide.ALL.get(i).ore||!SurveyTable.validCoordinate(pos.getX())
                ||!SurveyTable.validCoordinate(pos.getZ())||draft.sketch()==null||draft.sketch().length!=128*128)
            return fail("failed");
        if(!payment(inventory,cost,null).ready())return fail("payment",cost);
        // A closed channel can precede ServerPlayer.disconnect() by a menu tick.
        if(!connected.getAsBoolean())return fail("failed");
        int cx=pos.getX()>>4,cz=pos.getZ()>>4;
        var target=chunks.chunk(cx,cz);
        if(target!=null) {
            if(!target.inside(pos.getX(),pos.getZ()))return fail("failed");
            find=recheck(find,target);
            if(find==null)return pending!=null&&connected.getAsBoolean()?pending.depleted(pos):fail("failed");
        }
        var data=ProspectingMap.sheet(pos.getX(),pos.getZ());
        System.arraycopy(draft.sketch(),0,data.colors,0,data.colors.length);
        var chart=new ItemStack(Items.FILLED_MAP);
        // Overprint known terrain, but never load a missing chunk for the preview.
        ProspectingMap.chart(chart,data,find,(x,z)->x==cx&&z==cz?target:chunks.chunk(x,z));
        if(!payment(inventory,cost,null).ready())return fail("payment",cost);
        // The channel may also close during the loaded-terrain preview.
        if(!connected.getAsBoolean())return fail("failed");
        chart.set(DataComponents.MAP_ID,save.apply(data));
        var debits=new ArrayList<ClientboundSetPlayerInventoryPacket>();
        payment(inventory,cost,debits);
        inventory.setChanged();
        return new Result(chart,Component.translatable(KEY+"ready",name(i)),null,null,List.copyOf(debits));
    }
}
