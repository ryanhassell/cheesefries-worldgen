package org.realisticworldgen.fabric;

import net.fabricmc.fabric.api.event.lifecycle.v1.*;
import net.fabricmc.fabric.api.entity.event.v1.ServerEntityLevelChangeEvents;
import net.fabricmc.fabric.api.networking.v1.*;
import net.fabricmc.fabric.api.command.v2.CommandRegistrationCallback;
import net.minecraft.commands.arguments.IntegerArgument;
import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.commands.CommandPermissionLevels;
import net.minecraft.commands.arguments.EntityArgument;
import net.minecraft.world.level.GameType;
import net.minecraft.core.BlockPos;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.network.chat.Component;
import net.minecraft.tags.FluidTags;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.level.storage.LevelResource;
import org.realisticworldgen.atlas.*;
import org.realisticworldgen.planet.PlanetConfig;
import java.io.*;
import java.nio.file.*;
import java.lang.ref.WeakReference;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;

/** Authoritative exploration sampling. Disk work never touches levels or chunk objects. */
public final class AtlasService implements AutoCloseable {
    private static volatile AtlasService active;
    /** Who may see other players on the map. SELF shows only the viewer; OPERATORS lets game masters see everyone;
     *  EXPLORED also shows players to anyone whose atlas already contains the chunk they stand in. */
    public enum Tracking {SELF,OPERATORS,EXPLORED}
    public record Statistics(long observations,long observeNanos,long maxObserveNanos,long requests,long maxRequestNanos,long rebuilds,long repairs) {}
    public static final int SETTINGS_FORMAT=2, OBSERVATIONS_PER_PASS=4;
    /** R248. Largest half-width of {@code /planet atlas fill <radius>}, in blocks, and revealed views queued at once. */
    public static final int MAX_FILL_RADIUS=65536, REVEAL_QUEUE=4;
    private static final long REBUILD_INTERVAL=30_000_000_000L;
    private final MinecraftServer server;
    private final Path root;
    private final ThreadPoolExecutor io=new ThreadPoolExecutor(1,1,0,TimeUnit.SECONDS,new ArrayBlockingQueue<>(256),r->{
        var t=new Thread(r,"planet-atlas-io");t.setDaemon(true);return t;
    });
    private record StoreKey(String dimension,String owner,int side) {}
    private final LinkedHashMap<StoreKey,AtlasStore> stores=new LinkedHashMap<>(8,.75f,true);
    private final Map<StoreKey,Long> lastRebuild=new HashMap<>();
    private final Map<UUID,Visit> lastVisit=new HashMap<>();
    private final Map<UUID,Long> lastRequest=new HashMap<>();
    // A confirmation can be sent on publication, but must not share
    // a player's tick with a previous survey's last (possibly full) batch.
    private final Map<UUID,Integer> sentTick=new HashMap<>();
    static boolean claimSend(Map<UUID,Integer> ticks,UUID id,int tick) {
        if(ticks.getOrDefault(id,-1)==tick) return false;
        ticks.put(id,tick);
        return true;
    }
    record Tracked(WeakReference<ServerPlayer> subject,AtlasPackets.PlayerMarker marker) {}
    static final class Delivery {
        final ServerPlayer player;AtlasPackets.View view;int page;
        private AtlasPackets.Batch[] batches;
        private List<Tracked> subjects;
        private boolean privileged;
        Delivery(ServerPlayer player,AtlasPackets.View view) {this(player,view,false);}
        AtlasPackets.Unchanged confirmation;
        Delivery(ServerPlayer player,AtlasPackets.View view,boolean compact) {this(player,view,compact,null);}
        Delivery(ServerPlayer player,AtlasPackets.View view,boolean compact,AtlasPackets.Stamp offered) {
            this.player=player;this.view=view;
            confirmation=AtlasPackets.Unchanged.confirm(view,offered);
            int count=Math.ceilDiv(view.points().size(),AtlasPackets.PAGE_POINTS);
            batches=confirmation==null&&compact&&count>2?AtlasPackets.Batch.prepare(count,this::at):null;
        }

        // A respawn can reuse the entity id, UUID and connection. Only the
        // original player instance may authorize its snapshot. Never keep it alive.
        void track(List<Tracked> subjects,boolean privileged) {
            this.subjects=subjects;
            this.privileged=privileged;
        }
        void recheckPlayers() {
            if(view.others().isEmpty()) return;
            var level=player.level();
            boolean allowed=!privileged||debugAllowed(player);
            retainPlayers(row->{
                var other=row.subject().get();
                return allowed&&other!=null&&other.level()==level&&!other.isRemoved()&&!other.hasDisconnected()
                        &&level.getEntity(other.getId())==other
                        &&(privileged||!other.isSpectator()&&!other.isInvisible());
            });
        }
        void retainPlayers(java.util.function.Predicate<Tracked> allowed) {
            if(!subjects.removeIf(allowed.negate())) return;
            var kept=subjects.stream().map(Tracked::marker).toList();
            view=view.withOthers(kept);
            // The compressed bytes contain the old roster. Continue at the unsent
            // page without recompressing or restarting the terrain survey.
            batches=null;
            if(confirmation!=null) confirmation=new AtlasPackets.Unchanged(
                    confirmation.header().withOthers(kept),confirmation.stamp());
        }

        // Capability may disappear while the worker prepares the view. Resume v2
        // at the next unsent page, even if a prior group was delivered together.
        AtlasPackets.Batch takeBatch(boolean supported) {
            return takeBatch(supported,AtlasPackets.MAX_PAGE_BYTES);
        }
        AtlasPackets.Batch takeBatch(boolean supported,int remaining) {
            if(!supported||batches==null) return null;
            // A paired tail can start its second group one page early. After
            // plain pages, resume only at the actual first unsent page.
            int slot=Math.ceilDiv(page,AtlasPackets.Batch.PAGES);
            if(slot>=batches.length) return null;
            var batch=batches[slot];
            if(batch==null||batch.pages().getFirst().page()!=page||batch.budgetBytes()>remaining) return null;
            page+=batch.pages().size();
            return batch;
        }

        int pagesThisTick() {
            int first=page*AtlasPackets.PAGE_POINTS;
            if(first+AtlasPackets.PAGE_POINTS>=view.points().size()) return 1;
            int end=Math.min(view.points().size(),first+2*AtlasPackets.PAGE_POINTS);
            // Bound two v2 packets without encoding either twice. Each has 50 fixed bytes, up to three
            // length bytes, modified UTF-8 dimension text and up to 58 bytes per 16-character marker.
            int header=53+3*view.dimension().length()+58*view.others().size();
            // Each cell has 8 coverage bytes and a 65-byte sample plus its validated ASCII biome id.
            int remaining=AtlasPackets.MAX_PAGE_BYTES-2*header-73*(end-first);
            for(int i=first;i<end;i++) {
                remaining-=view.points().get(i).sample().biome().length();
                if(remaining<0) return 1;
            }
            return 2;
        }

        AtlasPackets.View next() {return at(page++);}
        private AtlasPackets.View at(int page) {
            int first=page*AtlasPackets.PAGE_POINTS,end=Math.min(view.points().size(),first+AtlasPackets.PAGE_POINTS);
            return view.withPage(page,end==view.points().size(),view.points().subList(first,end));
        }
    }
    private final Map<UUID,Delivery> deliveries=new HashMap<>();
    private volatile boolean shared;
    private volatile Tracking tracking=Tracking.SELF;
    /** R248. Every planet revealed for every player: set once when the world is created in Creative with commands allowed,
     *  and afterwards only by {@code /planet atlas fill|unfill everyone}. {@code creation} records what the world was created
     *  as, once, so a later change of game mode or cheats never re-decides it. */
    private volatile boolean revealAll;
    private volatile String creation;
    private final boolean settingsLocked;
    /** Per-atlas grants, read from {@code reveal.properties} on first use. Confined to the IO worker, like the stores. */
    private record GrantKey(String dimension,String owner) {}
    private final Map<GrantKey,AtlasReveal> grants=new HashMap<>();
    private final Map<String,RevealedTerrain> revealed=new ConcurrentHashMap<>();
    /** Revealed views are sampled here, off both the server thread and the IO worker, a few threads wide. */
    private final ForkJoinPool revealPool=new ForkJoinPool(Math.clamp(Runtime.getRuntime().availableProcessors()/4,1,4),pool->{
        var t=ForkJoinPool.defaultForkJoinWorkerThreadFactory.newThread(pool);t.setName("planet-atlas-reveal-"+t.getPoolIndex());t.setDaemon(true);return t;
    },null,false);
    private final AtomicInteger revealPending=new AtomicInteger();
    // The server thread starts and supersedes views. Workers may retire only their own task.
    private final Map<UUID,ViewTask> activeRequests=new ConcurrentHashMap<>();

    static final class ViewTask {
        final int token;
        private volatile boolean cancelled;
        ViewTask(int token) {this.token=token;}
        void cancel() {cancelled=true;}

        // The reveal pool can already be inside a parallel 64x64 survey when a new centre arrives.
        // Stop before the next model call and discard the entire obsolete window, never a partial page.
        private static final class Superseded extends RuntimeException {}
        List<AtlasStore.Cell> window(List<AtlasStore.Cell> recorded,AtlasReveal grant,int sideChunks,int lod,
                                     int x,int z,AtlasReveal.Samples samples) {
            return window(recorded,grant,sideChunks,lod,x,z,false,samples);
        }
        List<AtlasStore.Cell> window(List<AtlasStore.Cell> recorded,AtlasReveal grant,int sideChunks,int lod,
                                     int x,int z,boolean wrapped,AtlasReveal.Samples samples) {
            if(cancelled) return null;
            try {
                var cells=AtlasReveal.window(recorded,grant,sideChunks,lod,x,z,wrapped,(cx,cz)->{
                    if(cancelled) throw new Superseded();
                    return samples.at(cx,cz);
                });
                return cancelled?null:cells;
            } catch(Superseded ignored) {return null;}
        }
    }

    private void cancelView(UUID id) {
        deliveries.remove(id);
        var task=activeRequests.remove(id);
        if(task!=null) task.cancel();
    }
    // Handle closing on the server thread. A delayed close must never cancel a
    // newer survey or affect another player, tracking, observations or rebuilds.
    static void closeSurvey(UUID id,int token,Map<UUID,ViewTask> running,Map<UUID,Delivery> queued) {
        var task=running.get(id);
        if(task!=null&&task.token==token&&running.remove(id,task)) task.cancel();
        var delivery=queued.get(id);
        if(delivery!=null&&delivery.view.token()==token) queued.remove(id,delivery);
    }
    private void invalidateViews() {
        deliveries.clear();
        activeRequests.values().forEach(ViewTask::cancel);
        activeRequests.clear();
    }
    // Unfill can withdraw a cached window without changing shared or debug.
    // Include viewers in other dimensions who could return to that window.
    private void forgetSurveys(Set<String> owners) {
        if(owners.isEmpty()) return;
        boolean all=owners.contains("shared");
        for(var player:server.getPlayerList().getPlayers())
            if((all||owners.contains(player.getUUID().toString()))&&ServerPlayNetworking.canSend(player,AtlasPackets.ForgetSurvey.TYPE))
                ServerPlayNetworking.send(player,new AtlasPackets.ForgetSurvey());
    }
    private int cursor;
    private final AtomicLong observations=new AtomicLong(),observeNanos=new AtomicLong(),maxObserveNanos=new AtomicLong(),
            requests=new AtomicLong(),maxRequestNanos=new AtomicLong(),rebuilds=new AtomicLong(),repairs=new AtomicLong();
    private AtlasService(MinecraftServer server) {
        this.server=server;root=server.getWorldPath(LevelResource.ROOT).resolve("realistic_worldgen/atlas");
        // A pool thread must exist before close() queues its final flush directly; otherwise a server that stops
        // before any atlas task ran would wait out the whole shutdown timeout for a worker that never starts.
        io.prestartCoreThread();
        Path settings=root.resolve("settings.properties");
        var policy=readSettings(settings,message->RealisticWorldgen.LOGGER.warn("{}",message));
        settingsLocked=policy.locked();
        shared=policy.shared();
        tracking=policy.tracking();
        creation=policy.creation();
        revealAll=policy.revealAll();
        if(creation==null) {
            // SERVER_STARTING runs before the levels load, and the overworld's data is marked initialized only once its spawn
            // has been set on first load, so an uninitialized world is one being created now and its game mode and cheats are
            // the ones it was created with. A world already initialized with no record predates this setting: explored-only.
            var data=server.getWorldData();
            boolean creating=!data.overworldData().isInitialized();
            creation=creationRecord(creating,data.getGameType(),data.isAllowCommands());
            revealAll=startsRevealed(creating,data.getGameType(),data.isAllowCommands());
            if(revealAll) RealisticWorldgen.LOGGER.info("World created in Creative with commands allowed: every planet map starts revealed");
            saveSettings();
        }
    }
    record Settings(boolean locked,boolean shared,Tracking tracking,String creation,boolean revealAll) {}

    // Never activate a partially parsed sharing policy or downgrade an unknown file on first load.
    static Settings readSettings(Path file,java.util.function.Consumer<String> warn) {
        try {
            if(Files.notExists(file)) return new Settings(false,false,Tracking.SELF,null,false);
            var props=new Properties();
            try(var reader=Files.newBufferedReader(file)) {props.load(reader);}
            int format=Integer.parseInt(props.getProperty("format","1").strip());
            if(format<1||format>SETTINGS_FORMAT) throw new IOException("Unsupported atlas format "+format);
            String creation=props.getProperty("creation");
            if(format==2&&(creation==null||creation.isBlank()||!props.containsKey("reveal_all")))
                throw new IOException("Incomplete atlas settings");
            for(String field:List.of("shared","reveal_all")) {
                String value=props.getProperty(field,"false");
                if(!value.equalsIgnoreCase("true")&&!value.equalsIgnoreCase("false"))
                    throw new IOException("Invalid atlas setting "+field);
            }
            Tracking tracking;
            try {tracking=Tracking.valueOf(props.getProperty("player_tracking","self").trim().toUpperCase(Locale.ROOT));}
            catch(IllegalArgumentException e) {
                warn.accept("Unknown atlas player_tracking value; showing only each player's own position");
                tracking=Tracking.SELF;
            }
            return new Settings(false,Boolean.parseBoolean(props.getProperty("shared")),tracking,creation,
                    creation!=null&&Boolean.parseBoolean(props.getProperty("reveal_all")));
        } catch(IOException|IllegalArgumentException|SecurityException e) {
            warn.accept("Cannot read "+file+" ("+e+"). Keeping atlas settings read-only and private.");
            return new Settings(true,false,Tracking.SELF,"unknown",false);
        }
    }

    private boolean canChangeSettings(CommandSourceStack source) {
        if(!settingsLocked) return true;
        source.sendFailure(Component.literal("Atlas settings are read-only. Check settings.properties and the server log before restarting."));
        return false;
    }

    /** R248's rule, decided once: only a world being created now, in Creative, with commands allowed, starts revealed. */
    static boolean startsRevealed(boolean creating,GameType mode,boolean commands) {return creating&&mode==GameType.CREATIVE&&commands;}
    static String creationRecord(boolean creating,GameType mode,boolean commands) {
        return creating?mode.getName()+(commands?"_with_commands":""):"unknown";
    }
    /** What the world was created as ({@code creative_with_commands}, {@code survival}, or {@code unknown} for a world created
     *  before this was recorded), and whether every map is revealed. For tests and diagnostics. */
    public static String creation() {var s=active;return s==null?null:s.creation;}
    public static boolean revealedForEveryone() {var s=active;return s!=null&&s.revealAll;}
    public static Statistics statistics() {
        var s=active;if(s==null) return new Statistics(0,0,0,0,0,0,0);
        return new Statistics(s.observations.get(),s.observeNanos.get(),s.maxObserveNanos.get(),s.requests.get(),s.maxRequestNanos.get(),s.rebuilds.get(),s.repairs.get());
    }
    public static void register() {
        AtlasPackets.register();
        ServerLifecycleEvents.SERVER_STARTING.register(server->active=new AtlasService(server));
        ServerTickEvents.END_SERVER_TICK.register(server->{var service=active;if(service!=null) service.tick();});
        ServerLifecycleEvents.BEFORE_SAVE.register((server,flush,force)->{var service=active;if(service!=null) service.submit(()->{for(var store:service.stores.values()) store.flush();});});
        ServerLifecycleEvents.SERVER_STOPPING.register(server->{var service=active;if(service!=null) {service.close();active=null;}});
        // A round trip through a non-planet level can return to the same chunk.
        ServerEntityLevelChangeEvents.AFTER_PLAYER_CHANGE_LEVEL.register((player,from,to)->{
            var service=active;
            if(service!=null) {
                var id=player.getUUID();
                service.lastVisit.remove(id);
                service.cancelView(id);
            }
        });
        ServerPlayConnectionEvents.DISCONNECT.register((handler,server)->{
            var service=active;
            if(service!=null) {var id=handler.player.getUUID();service.lastVisit.remove(id);service.lastRequest.remove(id);service.sentTick.remove(id);service.cancelView(id);}
        });
        ServerPlayNetworking.registerGlobalReceiver(AtlasPackets.Request.TYPE,(request,context)->{var service=active;if(service!=null) service.request(context.player(),request,null);});
        ServerPlayNetworking.registerGlobalReceiver(AtlasPackets.Check.TYPE,(check,context)->{
            var service=active;if(service!=null) service.request(context.player(),check.request(),check.stamp());
        });
        ServerPlayNetworking.registerGlobalReceiver(AtlasPackets.Cancel.TYPE,(packet,context)->{
            var service=active;
            if(service!=null) closeSurvey(context.player().getUUID(),packet.token(),service.activeRequests,service.deliveries);
        });
        CommandRegistrationCallback.EVENT.register((dispatcher,access,environment)->{
            // Joins the operator-only /planet root registered by PlanetCommands; Brigadier keeps that root's requirement.
            dispatcher.register(atlasTree());
            dispatcher.register(planetmapTree());
        });
    }
    /** The {@code /planet atlas} branch, under a bare {@code planet} literal that merges into PlanetCommands' root. */
    public static LiteralArgumentBuilder<CommandSourceStack> atlasTree() {
        return Commands.literal("planet")
            .then(Commands.literal("atlas")
                .then(Commands.literal("resurvey").executes(c->resurvey(c.getSource())))
                .then(Commands.literal("rebuild").executes(c->rebuild(c.getSource(),false))
                    .then(Commands.literal("shared").requires(Commands.hasPermission(CommandPermissionLevels.LEVEL_OWNERS)).executes(c->rebuild(c.getSource(),true))))
                .then(Commands.literal("shared").requires(Commands.hasPermission(CommandPermissionLevels.LEVEL_OWNERS))
                    .then(Commands.literal("on").executes(c->setShared(c.getSource(),true)))
                    .then(Commands.literal("off").executes(c->setShared(c.getSource(),false))))
                .then(Commands.literal("players").requires(Commands.hasPermission(CommandPermissionLevels.LEVEL_OWNERS))
                    .then(Commands.literal("self").executes(c->setTracking(c.getSource(),Tracking.SELF)))
                    .then(Commands.literal("operators").executes(c->setTracking(c.getSource(),Tracking.OPERATORS)))
                    .then(Commands.literal("explored").executes(c->setTracking(c.getSource(),Tracking.EXPLORED))))
                // R248. Reveal: the caller's atlas (the shared one while sharing is on), a square around the caller, named
                // players, or every atlas; and back to explored-only.
                .then(Commands.literal("fill").executes(c->fill(c.getSource(),0))
                    .then(Commands.argument("radius",IntegerArgument.integer(16,MAX_FILL_RADIUS)).executes(c->fill(c.getSource(),IntegerArgument.getInteger(c,"radius"))))
                    .then(Commands.literal("player").then(Commands.argument("targets",EntityArgument.players())
                        .executes(c->grantPlayers(c.getSource(),EntityArgument.getPlayers(c,"targets"),true))))
                    .then(Commands.literal("everyone").requires(Commands.hasPermission(CommandPermissionLevels.LEVEL_OWNERS)).executes(c->setRevealAll(c.getSource(),true))))
                .then(Commands.literal("unfill").executes(c->unfill(c.getSource()))
                    .then(Commands.literal("player").then(Commands.argument("targets",EntityArgument.players())
                        .executes(c->grantPlayers(c.getSource(),EntityArgument.getPlayers(c,"targets"),false))))
                    .then(Commands.literal("everyone").requires(Commands.hasPermission(CommandPermissionLevels.LEVEL_OWNERS)).executes(c->setRevealAll(c.getSource(),false)))));
    }
    /** Every player may repair their own atlas: rebuilding reads only what that player already recorded. */
    public static LiteralArgumentBuilder<CommandSourceStack> planetmapTree() {
        return Commands.literal("planetmap")
            .then(Commands.literal("rebuild").executes(c->rebuild(c.getSource(),false)))
            .then(Commands.literal("resurvey").executes(c->resurvey(c.getSource())));
    }

    // ---- R248: revealing the map ----
    private record Target(String dimension,int side,String owner,String name) {}
    private static Target caller(CommandSourceStack source,AtlasService service) throws com.mojang.brigadier.exceptions.CommandSyntaxException {
        if(!(source.getLevel().getChunkSource().getGenerator() instanceof PlanetChunkGenerator generator)) {
            source.sendFailure(Component.literal("This dimension has no planet atlas."));return null;
        }
        String dimension=source.getLevel().dimension().identifier().toString();
        if(service.shared) return new Target(dimension,generator.config.side(),"shared","the shared atlas");
        var player=source.getPlayerOrException();
        return new Target(dimension,generator.config.side(),player.getUUID().toString(),player.getName().getString()+"'s atlas");
    }
    private static final String EVERYONE="The planet map is revealed for everyone%s; /planet atlas unfill everyone returns every atlas to what was explored.";
    private static int fill(CommandSourceStack source,int radius) throws com.mojang.brigadier.exceptions.CommandSyntaxException {
        var service=active;if(service==null) return 0;
        var target=caller(source,service);if(target==null) return 0;
        if(service.revealAll) {source.sendSuccess(()->Component.literal(String.format(Locale.ROOT,EVERYONE,service.createdRevealed())),false);return 1;}
        List<AtlasReveal.Region> squares;
        if(radius<=0) squares=null;
        else {
            var at=source.getPosition();var generator=(PlanetChunkGenerator)source.getLevel().getChunkSource().getGenerator();
            squares=squareRegions(generator.config,Math.floorDiv((int)Math.floor(at.x-radius),16),Math.floorDiv((int)Math.floor(at.z-radius),16),
                    Math.floorDiv((int)Math.floor(at.x+radius),16),Math.floorDiv((int)Math.floor(at.z+radius),16));
            if(squares.isEmpty()) {source.sendFailure(Component.literal("That square lies wholly off the planet."));return 0;}
        }
        String what=squares==null?"The whole planet is now revealed on "+target.name()+".":
                String.format(Locale.ROOT,"Revealed a %d-block square around you on %s.",2*radius,target.name());
        service.changeGrant(source,List.of(target),grant->{
            if(squares==null) {grant.revealAll();return true;}
            var copy=new AtlasReveal();
            for(var r:grant.regions()) copy.add(r);
            for(var r:squares) if(!copy.add(r)) return false;
            for(var r:squares) grant.add(r);
            return true;
        },what,"That atlas already holds "+AtlasReveal.MAX_REGIONS+" separate revealed squares; reveal the whole planet with /planet atlas fill instead.");
        return 1;
    }
    private static int unfill(CommandSourceStack source) throws com.mojang.brigadier.exceptions.CommandSyntaxException {
        var service=active;if(service==null) return 0;
        var target=caller(source,service);if(target==null) return 0;
        if(service.revealAll) {source.sendFailure(Component.literal(String.format(Locale.ROOT,EVERYONE,service.createdRevealed())));return 0;}
        service.changeGrant(source,List.of(target),grant->{grant.clear();return true;},capital(target.name())+" shows only what was explored again.",null);
        return 1;
    }
    private static int grantPlayers(CommandSourceStack source,Collection<ServerPlayer> players,boolean reveal) {
        var service=active;if(service==null) return 0;
        if(!(source.getLevel().getChunkSource().getGenerator() instanceof PlanetChunkGenerator generator)) {
            source.sendFailure(Component.literal("This dimension has no planet atlas."));return 0;
        }
        String dimension=source.getLevel().dimension().identifier().toString();
        var targets=players.stream().map(p->new Target(dimension,generator.config.side(),p.getUUID().toString(),p.getName().getString()+"'s atlas")).toList();
        String names=String.join(", ",targets.stream().map(Target::name).toList());
        service.changeGrant(source,targets,grant->{if(reveal) grant.revealAll();else grant.clear();return true;},
                reveal?"The whole planet is now revealed on "+names+".":capital(names)+" show"+(targets.size()==1?"s":"")+" only what was explored again.",null);
        if(reveal&&service.shared) source.sendSuccess(()->Component.literal("Sharing is on, so these players see the shared atlas together with their own reveal."),false);
        return targets.size();
    }
    private static int setRevealAll(CommandSourceStack source,boolean value) {
        var service=active;if(service==null||!service.canChangeSettings(source)) return 0;
        service.revealAll=value;service.invalidateViews();service.saveSettings();
        if(!value) service.forgetSurveys(Set.of("shared"));
        if(!value) service.submit(()->{
            // Every per-atlas grant goes with it: "everyone" back to explored-only means every atlas.
            service.grants.clear();
            if(Files.isDirectory(root(service))) try(var files=Files.find(root(service),3,(p,a)->p.getFileName().toString().equals(AtlasReveal.FILE))) {
                for(var file:(Iterable<Path>)files::iterator) Files.deleteIfExists(file);
            }
        });
        source.sendSuccess(()->Component.literal(value?"The planet map is now revealed for every player.":"Every atlas shows only what was explored again."),true);
        return 1;
    }
    private static Path root(AtlasService service) {return service.root;}
    private String createdRevealed() {return creation!=null&&creation.startsWith("creative")&&creation.endsWith("_with_commands")?" (the world was created in Creative with commands allowed)":"";}
    private static String capital(String text) {return text.isEmpty()?text:Character.toUpperCase(text.charAt(0))+text.substring(1);}
    /** Chunk rectangles of a square, clamped to a bounded planet or wrapped into a wrapped one's chunk range. */
    static List<AtlasReveal.Region> squareRegions(PlanetConfig config,int minX,int minZ,int maxX,int maxZ) {
        int half=(config.side()+31)/32;
        var xs=axis(config,half,minX,maxX);var zs=axis(config,half,minZ,maxZ);
        var out=new ArrayList<AtlasReveal.Region>();
        for(int[] x:xs) for(int[] z:zs) out.add(new AtlasReveal.Region(x[0],z[0],x[1],z[1]));
        return out;
    }
    private static List<int[]> axis(PlanetConfig config,int half,int min,int max) {
        if(config.topology()!=PlanetConfig.Topology.WRAPPED) {
            int lo=Math.max(min,-half),hi=Math.min(max,half-1);
            return lo>hi?List.of():List.<int[]>of(new int[]{lo,hi});
        }
        if((long)max-min+1>=2L*half) return List.<int[]>of(new int[]{-half,half-1});
        int lo=Math.floorMod(min+half,2*half)-half,hi=lo+(max-min);
        if(hi<=half-1) return List.<int[]>of(new int[]{lo,hi});
        return List.of(new int[]{lo,half-1},new int[]{-half,hi-2*half});
    }
    private interface GrantChange {boolean apply(AtlasReveal grant);}
    /** Applies a change to each target's grant on the IO worker, writes it, and reports back on the server thread. */
    private void changeGrant(CommandSourceStack source,List<Target> targets,GrantChange change,String success,String refused) {
        boolean accepted=submit(()->{
            boolean ok=true;
            var revoked=new HashSet<String>();
            for(var target:targets) {
                var key=new GrantKey(target.dimension(),target.owner());
                var grant=grant(key);
                boolean hadGrant=!grant.isEmpty();
                if(!change.apply(grant)) {ok=false;continue;}
                grant.write(grantFile(key));
                if(hadGrant&&grant.isEmpty()) revoked.add(target.owner());
            }
            boolean done=ok;
            server.execute(()->{
                // Views already paging out were made under the old grant.
                invalidateViews();
                forgetSurveys(revoked);
                if(done) source.sendSuccess(()->Component.literal(success),true);
                else source.sendFailure(Component.literal(refused));
            });
        });
        if(!accepted) source.sendFailure(Component.literal("The atlas is busy; try again shortly."));
    }
    private Path grantFile(GrantKey key) {
        String dimension=UUID.nameUUIDFromBytes(key.dimension().getBytes(java.nio.charset.StandardCharsets.UTF_8)).toString();
        return root.resolve(dimension).resolve(key.owner()).resolve(AtlasReveal.FILE);
    }
    /** IO worker only. */
    private AtlasReveal grant(GrantKey key) {
        return grants.computeIfAbsent(key,k->AtlasReveal.read(grantFile(k),RealisticWorldgen.LOGGER::warn));
    }
    private static int resurvey(CommandSourceStack source) throws com.mojang.brigadier.exceptions.CommandSyntaxException {
        var service=active;if(service==null) return 0;service.observe(source.getPlayerOrException(),true);
        source.sendSuccess(()->Component.literal("Resurveying loaded chunks around you; unseen chunks remain unknown."),false);return 1;
    }
    private static int rebuild(CommandSourceStack source,boolean sharedStore) throws com.mojang.brigadier.exceptions.CommandSyntaxException {
        var service=active;var player=source.getPlayerOrException();
        if(service==null||!(player.level().getChunkSource().getGenerator() instanceof PlanetChunkGenerator generator)) {
            source.sendFailure(Component.literal("This dimension has no planet atlas."));return 0;
        }
        service.observe(player,true);
        service.rebuild(new StoreKey(player.level().dimension().identifier().toString(),sharedStore?"shared":player.getUUID().toString(),generator.config.side()),player);
        source.sendSuccess(()->Component.literal("Rebuilding the "+(sharedStore?"shared":"private")+" atlas from recorded observations; unvisited chunks stay unknown."),false);
        return 1;
    }
    private static int setShared(CommandSourceStack source,boolean value) {
        var service=active;if(service==null||!service.canChangeSettings(source)) return 0;
        service.shared=value;service.lastVisit.clear();service.invalidateViews();service.saveSettings();
        source.sendSuccess(()->Component.literal("Atlas exploration is now "+(value?"shared. Only visits made while sharing is on enter the shared atlas.":"private.")),true);return 1;
    }
    private static int setTracking(CommandSourceStack source,Tracking value) {
        var service=active;if(service==null||!service.canChangeSettings(source)) return 0;
        service.tracking=value;service.invalidateViews();service.saveSettings();
        source.sendSuccess(()->Component.literal("Map player tracking is now "+value.name().toLowerCase(Locale.ROOT)+"."),true);return 1;
    }
    private void saveSettings() {
        boolean sharedValue=shared,revealValue=revealAll;var trackingValue=tracking;String created=creation;
        submit(()->{
            Files.createDirectories(root);Path temporary=root.resolve("settings.properties.tmp");
            Files.writeString(temporary,"format="+SETTINGS_FORMAT+"\nshared="+sharedValue+"\nplayer_tracking="+trackingValue.name().toLowerCase(Locale.ROOT)+
                    "\ncreation="+created+"\nreveal_all="+revealValue+"\n");
            Files.move(temporary,root.resolve("settings.properties"),StandardCopyOption.REPLACE_EXISTING);
        });
    }
    private interface Task {void run() throws IOException;}
    private boolean submit(Task task) {
        try {
            io.execute(()->{
                try {task.run();repairQuarantined();}
                catch(IOException|RuntimeException e) {RealisticWorldgen.LOGGER.error("Atlas task failed; no unknown terrain will be substituted",e);}
            });
            return true;
        } catch(RejectedExecutionException e) {return false;}
    }
    /** A quarantined tile leaves the coarse levels describing data that is gone. Recompute them from the recorded
     *  observations instead of waiting for a player to notice, at most once per interval per store. */
    private void repairQuarantined() throws IOException {
        long now=System.nanoTime();
        for(var entry:stores.entrySet()) {
            if(!entry.getValue().repairDue()) continue;
            var last=lastRebuild.get(entry.getKey());if(last!=null&&now-last<REBUILD_INTERVAL) continue;
            var report=entry.getValue().rebuild();lastRebuild.put(entry.getKey(),now);repairs.incrementAndGet();
            RealisticWorldgen.LOGGER.warn("Repaired atlas {} after quarantine: {}",entry.getKey().owner(),report);
        }
    }
    private void rebuild(StoreKey key,ServerPlayer player) {
        boolean accepted=submit(()->{
            long now=System.nanoTime();var last=lastRebuild.get(key);
            Component message;
            if(last!=null&&now-last<REBUILD_INTERVAL) message=Component.literal("This atlas was rebuilt moments ago; try again in half a minute.");
            else {
                var report=store(key).rebuild();lastRebuild.put(key,now);rebuilds.incrementAndGet();
                message=Component.literal(String.format(Locale.ROOT,"Atlas rebuilt: %d journal records replayed, %d chunks restored, %d coarse tiles recomputed, %d unreadable files set aside%s. %d chunks explored; unvisited chunks stay unknown.",
                        report.journalRecords(),report.restoredCells(),report.lodTiles(),report.quarantinedFiles(),report.tornJournal()?", torn journal tail truncated":"",report.explored()));
                RealisticWorldgen.LOGGER.info("Atlas rebuild for {}: {}",key.owner(),report);
            }
            var text=message;server.execute(()->{if(!player.hasDisconnected()) player.sendSystemMessage(text);});
        });
        if(!accepted) player.sendSystemMessage(Component.literal("The atlas is busy; try the rebuild again shortly."));
    }
    private AtlasStore store(StoreKey key) throws IOException {
        var existing=stores.get(key);if(existing!=null) return existing;
        if(stores.size()>=8) {var iterator=stores.entrySet().iterator();var old=iterator.next();old.getValue().close();iterator.remove();}
        String dimension=UUID.nameUUIDFromBytes(key.dimension.getBytes(java.nio.charset.StandardCharsets.UTF_8)).toString();
        var created=new AtlasStore(root.resolve(dimension).resolve(key.owner),key.side,RealisticWorldgen.LOGGER::warn);stores.put(key,created);
        if(created.migratedTiles()>0) RealisticWorldgen.LOGGER.info("Upgraded {} atlas tiles for {} to format {}",created.migratedTiles(),key.owner,AtlasStore.FORMAT);
        return created;
    }
    private void tick() {
        // At most two prepared batches or two ordinary pages, sharing 32 KiB per player per tick.
        var iterator=deliveries.values().iterator();
        while(iterator.hasNext()) {
            var delivery=iterator.next();var player=delivery.player;var p=delivery.view;
            if(player.hasDisconnected()||player.isRemoved()) {iterator.remove();continue;}
            if(!claimSend(sentTick,player.getUUID(),server.getTickCount())) continue;
            int remaining=AtlasPackets.MAX_PAGE_BYTES;
            for(int sent=0,limit=2;sent<limit;sent++) {
                if(player.hasDisconnected()||shared!=p.shared()||!player.level().dimension().identifier().toString().equals(p.dimension())||
                        (p.debug()&&!debugAllowed(player))) {iterator.remove();break;}
                if(sent==0) delivery.recheckPlayers();
                if(delivery.confirmation!=null&&delivery.page==0&&ServerPlayNetworking.canSend(player,AtlasPackets.Unchanged.TYPE)) {
                    ServerPlayNetworking.send(player,delivery.confirmation);
                    iterator.remove();break;
                }
                // Recheck permission and capability before taking a second group. Never mix
                // encodings within a tick: a plain tail or over-budget batch waits in place.
                if(sent==0||remaining<AtlasPackets.MAX_PAGE_BYTES) {
                    var batch=delivery.takeBatch(delivery.batches!=null&&ServerPlayNetworking.canSend(player,AtlasPackets.Batch.TYPE),remaining);
                    if(batch!=null) {
                        ServerPlayNetworking.send(player,batch);
                        if(batch.pages().getLast().last()) {iterator.remove();break;}
                        remaining-=batch.budgetBytes();
                        continue;
                    }
                    if(sent!=0) break;
                    limit=delivery.pagesThisTick();
                }
                var page=delivery.next();
                ServerPlayNetworking.send(player,page);
                if(page.last()) {iterator.remove();break;}
            }
        }
        if(server.getTickCount()%5!=0) return;
        var players=server.getPlayerList().getPlayers();if(players.isEmpty()) return;
        // Every player is visited each pass, but only a few fresh observations are paid for, so a crowd of
        // travellers spreads its cost over later ticks instead of landing on one.
        int fresh=0;boolean periodic=server.getTickCount()%600==0;
        for(int i=0;i<players.size()&&fresh<OBSERVATIONS_PER_PASS;i++)
            if(observe(players.get(Math.floorMod(cursor++,players.size())),periodic)) fresh++;
        if(server.getTickCount()%1200==0) submit(()->{for(var store:stores.values()) store.flush();});
    }
    private static boolean snowOrIce(BlockState block) {
        return block.is(Blocks.SNOW)||block.is(Blocks.SNOW_BLOCK)||block.is(Blocks.POWDER_SNOW)||block.is(Blocks.ICE)||
                block.is(Blocks.BRITTLE_ICE)||block.is(WorldgenContent.SEASONAL_ICE)||
                block.is(Blocks.PACKED_ICE)||block.is(Blocks.BLUE_ICE)||block.is(Blocks.FROSTED_ICE);
    }
    // Chunk offsets are relative to the visitor, before wrapping for storage. Keep only
    // masks, never chunk references. A new survey starts with the former 27-chunk view.
    record Visit(String dimension,int x,int z,boolean submerged,int quadrant,
                 BitSet sampled,BitSet pending,BitSet missing,int retryAt,List<Visit.Receipt> owners) {
        static final int RADIUS=6, WIDTH=2*RADIUS+1, COUNT=135, BATCH=27, RETRY_TICKS=20;
        // A late failure may arrive after more batches, movement or a new survey.
        // Keep only one opaque identity per sampled offset. Never retain the task or its model.
        static final class Receipt {}
        private static final List<Receipt> EMPTY=Collections.nCopies(WIDTH*WIDTH,null);
        private static final int[][] ORDER=orders();
        static int index(int dx,int dz) {return (dz+RADIUS)*WIDTH+dx+RADIUS;}

        // Rank once from the southeast quadrant's centre, in quarter chunks. Stable row
        // order breaks ties. Rotate the same nearest-first list for the other quadrants.
        private static int[][] orders() {
            var cells=new ArrayList<Integer>(WIDTH*WIDTH);
            for(int i=0;i<WIDTH*WIDTH;i++) cells.add(i);
            cells.sort(Comparator.comparingInt(i->{
                int dx=4*(i%WIDTH-RADIUS)-1,dz=4*(i/WIDTH-RADIUS)-1;
                return dx*dx+dz*dz;
            }));
            int[][] order=new int[4][COUNT];
            for(int rank=0;rank<COUNT;rank++) {
                int i=cells.get(rank),dx=i%WIDTH-RADIUS,dz=i/WIDTH-RADIUS;
                order[3][rank]=index(dx,dz);
                order[2][rank]=index(-dz,dx);
                order[0][rank]=index(-dx,-dz);
                order[1][rank]=index(dz,-dx);
            }
            return order;
        }

        static Visit at(Visit last,String dimension,int blockX,int blockZ,boolean submerged,boolean force,int tick) {
            int x=blockX>>4,z=blockZ>>4,q=((blockX&8)>>3)|((blockZ&8)>>2);
            boolean reuse=!force&&last!=null&&last.submerged==submerged&&last.dimension.equals(dimension);
            if(reuse&&x==last.x&&z==last.z&&q==last.quadrant) {
                // Finish the full sweep before retrying, even when the centre is still loading.
                if(!last.pending.isEmpty()||last.missing.isEmpty()||tick-last.retryAt<0) return last;
                return new Visit(dimension,x,z,submerged,q,last.sampled,last.missing,new BitSet(),0,last.owners);
            }
            var retained=new BitSet(WIDTH*WIDTH);
            var owners=new ArrayList<>(EMPTY);
            if(reuse) {
                // Keep successes just outside the circle too, so a step back is cheap.
                for(int i=last.sampled.nextSetBit(0);i>=0;i=last.sampled.nextSetBit(i+1)) {
                    int dx=i%WIDTH-RADIUS+last.x-x,dz=i/WIDTH-RADIUS+last.z-z;
                    if(Math.abs(dx)<=RADIUS&&Math.abs(dz)<=RADIUS) {
                        int j=index(dx,dz);
                        retained.set(j);
                        owners.set(j,last.owners.get(i));
                    }
                }
            }
            var pending=new BitSet(WIDTH*WIDTH);
            for(int i:ORDER[q]) if(!retained.get(i)) pending.set(i);
            return new Visit(dimension,x,z,submerged,q,retained,pending,new BitSet(),0,owners);
        }

        BitSet batch() {
            if(pending.cardinality()<=BATCH) return (BitSet)pending.clone();
            var batch=new BitSet(WIDTH*WIDTH);
            int count=0;
            for(int i:ORDER[quadrant]) if(pending.get(i)) {
                batch.set(i);
                if(++count==BATCH) break;
            }
            return batch;
        }

        // Commit only when the I/O queue has accepted the samples. Skip height- and
        // seam-excluded cells until the next survey.
        Visit recorded(BitSet batch,BitSet successes,BitSet unavailable,int tick) {
            return recorded(batch,successes,unavailable,tick,new Receipt());
        }
        Visit recorded(BitSet batch,BitSet successes,BitSet unavailable,int tick,Receipt receipt) {
            var left=(BitSet)pending.clone();left.andNot(batch);
            var done=(BitSet)sampled.clone();done.or(successes);
            var retry=(BitSet)missing.clone();retry.or(unavailable);
            var next=new ArrayList<>(owners);
            for(int i=successes.nextSetBit(0);i>=0;i=successes.nextSetBit(i+1)) next.set(i,receipt);
            return new Visit(dimension,x,z,submerged,quadrant,done,left,retry,tick+RETRY_TICKS,next);
        }

        // Server thread only. Forget failed offsets even in the retained fringe, but
        // retry only inside the current footprint, after finishing the normal sweep.
        Visit failed(Receipt receipt) {
            var failed=new BitSet(WIDTH*WIDTH);
            for(int i=sampled.nextSetBit(0);i>=0;i=sampled.nextSetBit(i+1))
                if(owners.get(i)==receipt) failed.set(i);
            if(failed.isEmpty()) return this;
            var done=(BitSet)sampled.clone();done.andNot(failed);
            var retry=(BitSet)missing.clone();
            for(int i:ORDER[quadrant]) if(failed.get(i)) retry.set(i);
            return new Visit(dimension,x,z,submerged,quadrant,done,pending,retry,retryAt,owners);
        }
    }

    // Only live world values cross the queue, never the player, chunk, block state or biome holder.
    // Keep raw lookup coordinates separate from the wrapped keys used for storage.
    private record Observation(int chunkX,int chunkZ,int bx,int bz,int y,int floor,int color,int biomeColor,String biome,
                               boolean water,boolean depth,boolean frozen,int snow,int inland,int iced,int firstX,int firstZ) {
        AtlasSample sample(org.realisticworldgen.planet.PlanetModel model,PlanetConfig config) {
            var column=model.column(bx,bz);
            boolean river=inland>0&&model.column(firstX,firstZ).channelDistance()<1.25;
            boolean lake=!river&&inland>=2;
            // A snowy bank alone cannot freeze open water. For an off-centre channel,
            // only the measured water columns vote on the ice cover.
            boolean snowy=water?frozen:(river||lake)?iced*2>=inland:snow>=8;
            int flags=(water?AtlasSample.WATER:0)|(depth?AtlasSample.DEPTH_KNOWN:0)|(snowy?AtlasSample.SNOW:0)|
                    (river?AtlasSample.RIVER:0)|(lake?AtlasSample.LAKE:0);
            int n=model.grid.n,cell=model.grid.index(0,(int)Math.floor((bx/(double)config.side()+.5)*n),(int)Math.floor((bz/(double)config.side()+.5)*n));
            return new AtlasSample(chunkX,chunkZ,y,floor,color,biomeColor,biome,
                    (float)column.temperature(),(float)column.moisture(),(float)column.age(),(float)column.uplift(),(float)column.flow(),
                    column.basin(),column.plate(),column.sediment().ordinal(),(float)column.currentX(),(float)column.currentZ(),
                    model.geology.at(bx,bz).ordinal(),model.boundary(cell),flags);
        }
    }

    /** Records the loaded chunks around a player. Returns whether any sampling work was done. */
    private boolean observe(ServerPlayer player,boolean force) {
        var level=player.level();if(!(level.getChunkSource().getGenerator() instanceof PlanetChunkGenerator generator)) return false;
        String dimension=level.dimension().identifier().toString();
        var id=player.getUUID();boolean submerged=player.isUnderWater();int tick=server.getTickCount();
        var visit=Visit.at(lastVisit.get(id),dimension,player.getBlockX(),player.getBlockZ(),submerged,force,tick);
        if(visit.pending.isEmpty()) {
            if(visit!=lastVisit.get(id)) lastVisit.put(id,visit);
            return false;
        }
        var wanted=visit.batch();
        var missing=new BitSet(Visit.WIDTH*Visit.WIDTH);
        var sampled=new BitSet(Visit.WIDTH*Visit.WIDTH);
        long start=System.nanoTime();
        var config=generator.config;int sea=config.seaLevel(),halfChunks=(config.side()+31)/32;
        var readings=new ArrayList<Observation>(wanted.cardinality());
        for(int i=wanted.nextSetBit(0);i>=0;i=wanted.nextSetBit(i+1)) {
            int x=visit.x+i%Visit.WIDTH-Visit.RADIUS,z=visit.z+i/Visit.WIDTH-Visit.RADIUS;
            // R226: on a seamless cube the chunks past an edge are other faces' real chunks, turned; the atlas samples
            // blocks by raw position, so it records only the chunks that are where they stand.
            if(generator.cubeSeams!=null&&!generator.cubeSeams.onNetChunk(x,z)) continue;
            var chunk=level.getChunkSource().getChunkNow(x,z);
            if(chunk==null) {missing.set(i);continue;}
            int bx=x*16+8,bz=z*16+8,y=Heights.top(chunk,Heightmap.Types.WORLD_SURFACE,8,8);
            if(y>player.getY()+32&&!submerged) continue;
            sampled.set(i);
            var pos=new BlockPos(bx,y,bz);var block=chunk.getBlockState(pos);var biome=level.getBiome(pos);
            var winterIce=SeasonalIceService.entries(chunk);
            boolean frozen=AtlasWater.isFrozenAbove(chunk,pos,block,Integer.MIN_VALUE,winterIce);
            boolean water=frozen||block.getFluidState().is(FluidTags.WATER);
            // OCEAN_FLOOR treats the ice itself as solid. Leave the depth unmeasured
            // here so AtlasStore can retain the player's last real depth measurement.
            boolean depth=water&&submerged&&!frozen;
            int floor=depth?Heights.top(chunk,Heightmap.Types.OCEAN_FLOOR,8,8):y;
            // Surface water and snow are read from a 4x4 grid of this chunk's own columns: a creek narrower than a
            // chunk rarely crosses the one centre column. Water standing above sea level is inland water; the model
            // is asked only whether the first such column lies in a mapped channel, which bounds its cost per chunk.
            int snow=snowOrIce(block)?8:0,inland=0,iced=0,firstX=0,firstZ=0;
            for(int oz=2;oz<16;oz+=4) for(int ox=2;ox<16;ox+=4) {
                int top=Heights.top(chunk,Heightmap.Types.WORLD_SURFACE,ox,oz);
                var probe=new BlockPos(x*16+ox,top,z*16+oz);
                var state=chunk.getBlockState(probe);
                if(snowOrIce(state)) snow++;
                if(top<=sea) continue;
                if(AtlasWater.isFrozenAbove(chunk,probe,state,sea,winterIce)) iced++;
                else if(!state.getFluidState().is(FluidTags.WATER)) continue;
                if(inland++==0) {firstX=probe.getX();firstZ=probe.getZ();}
            }
            int color=0xff000000|block.getMapColor(level,pos).col;
            // Grass texture lookup tables are initialized by the client, not a dedicated server.
            // Send the registered override/base color; the receiving client applies its biome/resource-pack tint.
            int biomeColor=0xff000000|(water?biome.value().getWaterColor():biome.value().getSpecialEffects().grassColorOverride().orElse(0x7fb238));
            // A wrapped planet's chunks just past a seam are the same ground as those inside the opposite edge.
            int chunkX=x,chunkZ=z;
            if(config.topology()==PlanetConfig.Topology.WRAPPED) {chunkX=Math.floorMod(x+halfChunks,2*halfChunks)-halfChunks;chunkZ=Math.floorMod(z+halfChunks,2*halfChunks)-halfChunks;}
            readings.add(new Observation(chunkX,chunkZ,bx,bz,y,floor,color,biomeColor,biome.unwrapKey().orElseThrow().identifier().toString(),
                    water,depth,frozen,snow,inland,iced,firstX,firstZ));
        }
        var model=readings.isEmpty()?null:generator.model();
        long spent=System.nanoTime()-start;observations.incrementAndGet();observeNanos.addAndGet(spent);maxObserveNanos.accumulateAndGet(spent,Math::max);
        var personal=new StoreKey(dimension,player.getUUID().toString(),config.side());boolean publish=shared;
        // Even a loaded chunk can miss the model cache and wait for an erosion tile.
        // Finish the batch in the existing FIFO before any following view reads either store.
        var receipt=new Visit.Receipt();
        if(readings.isEmpty()||submit(()->{
            var samples=new ArrayList<AtlasSample>(readings.size());
            try {
                for(var reading:readings) samples.add(reading.sample(model,config));
            } catch(RuntimeException failure) {
                // Nothing has reached either store. Reuse the normal loaded-chunk retry on the server.
                server.execute(()->{
                    // During shutdown execute() can run inline on the calling worker.
                    if(server.isSameThread()) lastVisit.computeIfPresent(id,(key,current)->current.failed(receipt));
                });
                throw failure;
            }
            var own=store(personal);for(var sample:samples) own.record(sample);
            if(publish) {var common=store(new StoreKey(dimension,"shared",config.side()));for(var sample:samples) common.record(sample);}
        })) lastVisit.put(id,visit.recorded(wanted,sampled,missing,tick,receipt));
        return true;
    }
    private static boolean debugAllowed(ServerPlayer player) {return Commands.hasPermission(CommandPermissionLevels.LEVEL_GAMEMASTERS).test(player.createCommandSourceStack());}
    private record Candidate(WeakReference<ServerPlayer> subject,String name,int x,int z,double distance) {}
    private void request(ServerPlayer player,AtlasPackets.Request request,AtlasPackets.Stamp offered) {
        if(!ServerPlayNetworking.canSend(player,AtlasPackets.View.TYPE)||request.level()>16) return;
        var level=player.level();if(!(level.getChunkSource().getGenerator() instanceof PlanetChunkGenerator generator)) return;
        var id=player.getUUID();var queued=deliveries.get(id);var running=activeRequests.get(id);
        if(running!=null&&running.token==request.token()||queued!=null&&queued.view.token()==request.token()) return;
        long now=System.nanoTime();if(now-lastRequest.getOrDefault(player.getUUID(),0L)<250_000_000L) return;
        lastRequest.put(player.getUUID(),now);observe(player,request.mode()!=AtlasPackets.VIEW);
        boolean operator=debugAllowed(player),debug=request.debug()&&operator,sharedView=shared;
        String dimension=level.dimension().identifier().toString();
        var key=new StoreKey(dimension,sharedView?"shared":player.getUUID().toString(),generator.config.side());
        if(request.mode()==AtlasPackets.REBUILD)
            rebuild(sharedView&&!operator?new StoreKey(dimension,player.getUUID().toString(),generator.config.side()):key,player);
        int px=player.getBlockX(),pz=player.getBlockZ();var spawn=level.getRespawnData().pos();
        var mode=tracking;var candidates=new ArrayList<Candidate>();
        if(mode==Tracking.EXPLORED||mode==Tracking.OPERATORS&&operator) {
            for(var other:level.players()) {
                if(other==player||!operator&&(other.isSpectator()||other.isInvisible())) continue;
                candidates.add(new Candidate(new WeakReference<>(other),other.getName().getString(),other.getBlockX(),other.getBlockZ(),other.distanceToSqr(player)));
            }
            candidates.sort(Comparator.comparingDouble(Candidate::distance));
        }
        boolean filterByAtlas=mode==Tracking.EXPLORED&&!operator;
        var config=generator.config;
        // The client discards all other tokens, including pages already being streamed.
        cancelView(id);
        int token=request.token();var task=new ViewTask(token);activeRequests.put(id,task);
        boolean everyone=revealAll;
        boolean compact=ServerPlayNetworking.canSend(player,AtlasPackets.Batch.TYPE);
        var proof=offered!=null&&ServerPlayNetworking.canSend(player,AtlasPackets.Unchanged.TYPE)?offered:null;
        var terrain=revealed.compute(dimension,(d,old)->old!=null&&old.generator()==generator?old:new RevealedTerrain(generator,d));
        maxRequestNanos.accumulateAndGet(System.nanoTime()-now,Math::max);requests.incrementAndGet();
        boolean accepted=submit(()->{
            try {
                if(task.cancelled) return;
                var atlas=store(key);int lod=Math.min(request.level(),atlas.levels);
                boolean wrapped=config.topology()==PlanetConfig.Topology.WRAPPED;
                var recorded=atlas.view(request.centerX(),request.centerZ(),lod,wrapped,
                        revealPending.get()==0?revealPool:null);
                // R248. What this viewer is granted beyond their exploration: every atlas, or their own grant with, while sharing,
                // the shared atlas's. A viewer with no grant gets exactly the recorded view below.
                var grant=everyone?AtlasReveal.everything():sharedView
                        ?AtlasReveal.union(grant(new GrantKey(dimension,"shared")),grant(new GrantKey(dimension,id.toString())))
                        :grant(new GrantKey(dimension,id.toString()));
                boolean spawnKnown=atlas.known(spawn.getX()>>4,spawn.getZ()>>4)!=null||grant.covers(spawn.getX()>>4,spawn.getZ()>>4);
                var subjects=new ArrayList<Tracked>();
                for(var c:candidates) {
                    if(subjects.size()>=AtlasPackets.MAX_OTHERS) break;
                    // The same privacy rule as terrain: a player outside what this atlas has explored is not revealed. A reveal
                    // grants terrain, not company: the rule reads what was explored, never what was revealed.
                    if(filterByAtlas&&atlas.known(c.x()>>4,c.z()>>4)==null) continue;
                    var marker=new AtlasPackets.PlayerMarker(c.name().length()>16?c.name().substring(0,16):c.name(),c.x(),c.z());
                    subjects.add(new Tracked(c.subject(),marker));
                }
                var others=subjects.stream().map(Tracked::marker).toList();
                long explored=atlas.explored();int sideChunks=atlas.sideChunks;
                Runnable finish=()->{
                    var cells=task.window(recorded,grant,sideChunks,lod,request.centerX(),request.centerZ(),wrapped,terrain::sample);
                    if(cells==null) return;
                    var points=cells.stream().map(cell->terrain.waterfalls.forView(cell,lod,debug)).toList();
                    var packet=new AtlasPackets.View(token,dimension,config.side(),config.topology().ordinal(),config.seaLevel(),lod,debug,sharedView,
                            explored,px,pz,spawnKnown?spawn.getX():0,spawnKnown?spawn.getZ():0,spawnKnown,others,0,true,points);
                    if(task.cancelled) return;
                    // Never bypass grants, observations or the final waterfall/public filter.
                    var delivery=new Delivery(player,packet,compact,proof);
                    server.execute(()->{
                        try {
                            if(player.hasDisconnected()||shared!=sharedView||player.isRemoved()||!player.level().dimension().identifier().toString().equals(dimension)||
                                    (debug&&!debugAllowed(player))||task.cancelled) return;
                            delivery.track(subjects,operator);
                            delivery.recheckPlayers();
                            if(delivery.confirmation!=null&&ServerPlayNetworking.canSend(player,AtlasPackets.Unchanged.TYPE)
                                    &&claimSend(sentTick,id,server.getTickCount())) {
                                ServerPlayNetworking.send(player,delivery.confirmation);
                            } else deliveries.put(id,delivery);
                        } finally {activeRequests.remove(id,task);}
                    });
                };
                if(task.cancelled) return;
                if(grant.isEmpty()) {finish.run();return;}
                // A revealed window samples up to 4,096 chunks from the model. A retry of this exact request is coalesced
                // above, so generation may take as long as it needs without its own five-second heartbeat cancelling it.
                if(revealPending.incrementAndGet()>REVEAL_QUEUE) {revealPending.decrementAndGet();activeRequests.remove(id,task);return;}
                try {
                    revealPool.execute(()->{
                        try {
                            finish.run();
                        } catch(RuntimeException e) {
                            activeRequests.remove(id,task);
                            RealisticWorldgen.LOGGER.error("Revealed atlas view failed; nothing unexplored is sent",e);
                        } finally {revealPending.decrementAndGet();}
                    });
                } catch(RejectedExecutionException e) {revealPending.decrementAndGet();activeRequests.remove(id,task);}
            } catch(IOException|RuntimeException e) {
                activeRequests.remove(id,task);throw e;
            }
        });
        if(!accepted) activeRequests.remove(id,task);
    }
    @Override public void close() {
        // Revealed views are never written, so the pool is simply stopped.
        invalidateViews();
        revealPool.shutdownNow();
        // Drain all previously accepted writes before closing cached tiles. The queue insert blocks rather than
        // being rejected, because this final flush must not be lost to a full queue.
        try {
            io.getQueue().put(()->{for(var store:stores.values()) try {store.close();}catch(IOException e) {RealisticWorldgen.LOGGER.error("Cannot flush atlas",e);}stores.clear();});
            io.prestartCoreThread();
            io.shutdown();if(!io.awaitTermination(15,TimeUnit.SECONDS)) RealisticWorldgen.LOGGER.error("Atlas shutdown exceeded 15 seconds; writes are still draining");
        } catch(InterruptedException e) {Thread.currentThread().interrupt();RealisticWorldgen.LOGGER.error("Atlas shutdown interrupted",e);}
    }
}
