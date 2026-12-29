package org.realisticworldgen.fabric;

import net.minecraft.core.BlockPos;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.core.registries.Registries;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.tags.TagKey;
import net.minecraft.util.Mth;
import net.minecraft.util.Prediction;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.entity.BrushableBlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.storage.loot.LootTable;
import net.minecraft.world.phys.Vec3;
import org.realisticworldgen.mixin.BrushableBlockEntityAccess;
import org.realisticworldgen.planet.Deposits;
import org.realisticworldgen.planet.Noise;
import org.realisticworldgen.planet.PanStock;
import org.realisticworldgen.planet.PanYield;
import org.realisticworldgen.planet.PlacerGold;
import org.realisticworldgen.planet.PlacerHost;
import org.realisticworldgen.planet.PlanetModel;

import java.util.List;
import java.util.Set;
import java.util.function.BooleanSupplier;
import java.util.function.LongFunction;
import java.util.function.Supplier;

/** GOLD-PANNING 2.2, the server side of a finished pan: what the pan finds, what it does to the world, and what it tells the player.
 *
 *  <p><b>A gilded block</b> is consumed exactly as a brush would: its find is the entity's already-unpacked {@code getItem()} when a
 *  partial brush opened it, else the first stack of the entity's OWN loot table rolled with the entity's OWN seed (read through
 *  {@link BrushableBlockEntityAccess}), else the block's default table with the position seed. So a pan gives the find a brush would
 *  have given and there is no reroll exploit. The block turns into its host. The column's stock is not touched (the gold was in the
 *  block).
 *
 *  <p><b>Diamond gravel</b> also turns into its host. Its only source is the brushable entity's held find or
 *  pending diamond table. Neither the visual density nor an absent entity supplies a fallback roll.
 *
 *  <p><b>A plain host</b> (sand, gravel, black sand) is never consumed: the yield is {@link PanYield} over the SAME
 *  {@link PlacerGold.Reading} the generator laid its gilded blocks by, scaled by the column's remaining stock ({@link PanStock}), and
 *  the pan draws that stock down once. A missed draw can retain cassiterite or pyrope, even without gold.
 *
 *  <p>The pure seams ({@link #gildedSource}, {@link #plain}, {@link #consumesBed}) hold the rules; {@link #complete} wires them to a
 *  level. Nothing here changes world generation. */
public final class GoldPanning {
    private GoldPanning() {}

    /** The tag of sands other than vanilla's two (black, olivine, coral, pink, quartz, quartz pebble, gypsum). */
    public static final TagKey<Block> SANDS=TagKey.create(Registries.BLOCK,Identifier.fromNamespaceAndPath(RealisticWorldgen.ID,"sands"));

    // ------------------------------------------------------------------------------------------ pure seams

    /** Where a gilded pan's find comes from. */
    public enum Origin {
        /** A partial brush already unpacked the entity: its {@code getItem()} is the find. */
        HELD,
        /** The entity's own pending table and seed. */
        ENTITY_TABLE,
        /** No entity or no table: the block's default table with the position seed (a gilded block never pans to nothing). */
        DEFAULT_TABLE
    }

    /** The resolved source of a gilded find. {@code table} and {@code seed} are unused for {@link Origin#HELD}. */
    public record GildedSource(Origin origin,ResourceKey<LootTable> table,long seed) {}

    /** The rule of the gilded find, in order: the held item, then the entity's table and seed, then the default table. */
    public static GildedSource gildedSource(boolean heldItem,ResourceKey<LootTable> entityTable,long entitySeed,
                                            ResourceKey<LootTable> defaultTable,BlockPos pos) {
        if(heldItem) return new GildedSource(Origin.HELD,null,0L);
        if(entityTable!=null) return new GildedSource(Origin.ENTITY_TABLE,entityTable,entitySeed);
        return new GildedSource(Origin.DEFAULT_TABLE,defaultTable,Mth.getSeed(pos));
    }

    /** Whether a pan consumes the bed block: gilded sediment and diamond gravel revert to their hosts. */
    public static boolean consumesBed(boolean oneShot) {return oneShot;}

    /** One pan of a plain host at column (x, z): reads the stock, takes the pan's draw from the stock and its four edge neighbours, and
     *  returns {@link PanYield}'s verdict at the stock the pan SAW. A null reading (off a gold river's own water) finds nothing and
     *  leaves the stock file alone, so a pan on a dead reach never grows it. Touches only {@code stock}: never a block. */
    public static PanYield.Pan plain(PanStock stock,PlacerGold.Reading reading,PlacerHost host,int x,int z,long now,double u,double pocketRoll) {
        return StreamTin.draw(stock,new StreamTin.Sample(reading,null),host,x,z,now,u,pocketRoll).gold();
    }

    /** The placer class of a plain bed block: black sand, loose sand (vanilla's two and the {@code #sands} tag) or coarse (gravel). */
    public static PlacerHost hostOf(BlockState state) {
        boolean black=state.is(WorldgenContent.BLACK_SAND);
        boolean sand=state.is(Blocks.SAND)||state.is(Blocks.RED_SAND)||state.is(SANDS);
        return PanYield.host(black,sand);
    }

    /** Plain beds use the same four layers and boulder veto as generation. The sample height
     *  is the natural bed, independent of any pond a player builds above or below that column. */
    static PlanetModel.Sample bed(PlacerGold.Inputs inputs,int x,int y,int z) {
        var sample=inputs.column(x,z);
        double depth=Math.floor(sample.height())-y;
        if(!(depth>=0&&depth<=3)||!PlacerGold.wet(inputs.seaLevel(),sample)||inputs.boulder(x,z,sample)) return null;
        return sample;
    }

    static PlacerGold.Reading reading(PlacerGold.Inputs inputs,int x,int y,int z) {
        var sample=bed(inputs,x,y,z);
        return sample==null?null:PlacerGold.evaluate(inputs,x,z,sample);
    }

    // ------------------------------------------------------------------------------------------ the server side

    /** What a finished pan did. */
    public enum Kind {GILDED,PLAIN,NONE,DIAMOND_GRAVEL}
    public record Result(Kind kind,ItemStack find,PanYield.Pan pan) {
        public boolean found() {return !find.isEmpty();}
    }

    // A glimpse of the grains just washed out, private to the pan that actually won the claim.
    static boolean showGarnetWash(BeachGarnet.Wash wash,boolean unknown,boolean lens) {
        return wash==BeachGarnet.Wash.FRESH&&!unknown&&!lens;
    }

    /** The pan finishes at {@code pos} (the bed block, already passed by {@code PanAction.check}) with the player's hands on {@code tool}.
     *  Gives the find to the player, plays the feedback and reports the bed visually with an offhand lens. Server only. */
    public static Result complete(ServerLevel level,ServerPlayer player,BlockPos pos,BlockState state,ItemStack tool,Vec3 at) {
        // Permissions may change during the 80-tick swirl. Defer both the entity read and the loot draw.
        Supplier<Result> consume=null;
        if(state.getBlock() instanceof GildedBlock gilded)
            consume=()->completeGilded(level,player,pos,gilded,tool,at);
        else if(state.getBlock() instanceof DiamondGravelBlock gravel)
            consume=()->completeDiamond(level,player,pos,gravel,tool,at);
        if(consume!=null)
            return finishOneShot(player.isSpectator(),player.mayBuild(),()->level.mayInteract(player,pos),consume);
        if(!(level.getChunkSource().getGenerator() instanceof PlanetChunkGenerator generator))
            return new Result(Kind.NONE,ItemStack.EMPTY,null);
        var model=generator.model();
        var inputs=RiverGold.of(model);
        var host=hostOf(state);
        var bed=StreamGarnet.bed(inputs,pos.getX(),pos.getY(),pos.getZ(),host);
        var reading=bed.gold();
        boolean isGravel=DepositBlocks.gravel(state);
        boolean comparing=player.isShiftKeyDown()&&level.dimension()==Level.OVERWORLD;
        var grains=StreamCorundum.sample(bed,host,isGravel,
                cell->Deposits.of(model).placer(Deposits.Ore.RUBY,cell),
                cell->Deposits.of(model).placer(Deposits.Ore.SAPPHIRE,cell));
        double platinum=StreamPlatinum.grade(bed,host,isGravel,
                cell->Deposits.of(model).placer(Deposits.Ore.PLATINUM,cell));
        double grade=isGravel
                ?StreamGarnet.grade(bed,host,cell->Deposits.of(model).placer(Deposits.Ore.GARNET,cell)):0;
        var tinSample=StreamTin.sample(inputs,pos.getX(),pos.getZ(),host,bed,
                cell->Deposits.of(model).placer(Deposits.Ore.TIN,cell),
                cell->Deposits.of(model).placerReach(Deposits.Ore.TIN,cell));
        if(reading==null&&grade==0&&platinum==0&&tinSample.tin()==null&&!grains.present()) {
            var empty=PanYield.pan(null,host,1,0,0);
            var beach=BeachGarnet.wash(level,player,model,pos,state,tool);
            if(beach!=null) {
                var gem=beach.find();
                deliver(level,player,at,gem);
                boolean unknown=SampleKnowledge.unknown(player,gem);
                if(showGarnetWash(beach,unknown,player.isHolding(GoldPanContent.HAND_LENS))&&player.connection!=null)
                    level.sendParticles(player,GoldPanContent.GARNET_WASH,false,false,
                            pos.getX()+.5,pos.getY()+1.0+1.0/128,pos.getZ()+.5,1,0,0,0,0);
                report(player,pos,gem,unknown?null:beach.line(),LensCue.Tier.NEUTRAL);
                return new Result(Kind.PLAIN,gem,empty);
            }
            deliver(level,player,at,ItemStack.EMPTY);
            // No supplies and no stock row. Keep this exit free of draws and saved-data lookups.
            var cue=PlatinumCheck.quiet(tool,player.getOffhandItem(),comparing,
                    pos,bed,host,isGravel,platinum,1,empty,LensCue.Tier.NEUTRAL);
            FieldSurvey.feedback(player,pos,OchreStreams.pan(level,pos,state,empty,colourLine(empty)),cue);
            return new Result(Kind.PLAIN,ItemStack.EMPTY,empty);
        }
        long now=level.getGameTime();
        var data=GoldPanStockService.data(level);
        data.touch(now);
        var random=level.getRandom();
        double u=random.nextDouble(),pocket=random.nextDouble();
        var gravel=StreamGarnet.draw(data.stock(),reading,host,grade,grains.present()||platinum>0||tinSample.tin()!=null,
                pos.getX(),pos.getZ(),now,u,pocket);
        data.setDirty();
        var pan=gravel.gold();
        var draw=StreamTin.resolve(pan,tinSample.tin(),gravel.seen(),pocket);
        var grey=StreamPlatinum.sign(draw,platinum,gravel.seen(),pocket);
        var crystal=StreamCorundum.sign(grains,gravel,draw,grey,pocket);
        if(crystal!=StreamCorundum.Sign.NONE) {
            var find=crystal.recovered
                    ?first(PlacerLoot.roll(level,pos,player,tool,crystal.gem.table,random.nextLong())):ItemStack.EMPTY;
            deliver(level,player,at,find);
            boolean recovered=crystal.recovered&&crystal.gem.matches(find);
            if(recovered) crystal.gem.note(level,player);
            if(!crystal.recovered||recovered) {
                var visible=SampleKnowledge.unknown(player,find)
                        ?(crystal==StreamCorundum.Sign.RUBY?StreamCorundum.Sign.RED:StreamCorundum.Sign.BLUE):crystal;
                var line=Component.translatable(visible.key(false));
                report(player,pos,find,FieldSurvey.pan(player,RiverSamples.crystal(pos,crystal,find),line),
                        crystal==StreamCorundum.Sign.SPENT?LensCue.Tier.NEUTRAL:LensCue.Tier.TRACE);
            }
            return new Result(Kind.PLAIN,find,pan);
        }
        if(gravel.sign()!=StreamGarnet.Sign.NONE) {
            var gem=gravel.sign().find();
            deliver(level,player,at,gem);
            if(!gem.isEmpty()) StreamGarnet.note(level,player);
            // The pan has already paid out. Read only the water over this same, just-validated bed.
            var visible=SampleKnowledge.unknown(player,gem)?StreamGarnet.Sign.TRACE:gravel.sign();
            var line=Component.translatable(visible.key());
            report(player,pos,gem,RiverBearings.pyrope(visible,player.getOffhandItem(),
                    level.dimension()==Level.OVERWORLD&&!player.isSpectator(),pos,
                    n->SalmonRun.swimWater(level.getBlockState(pos.above(n))),
                    ()->RiverFlow.sample(level,pos.getX(),pos.getY()+1,pos.getZ()),line),
                    visible==StreamGarnet.Sign.TRACE?LensCue.Tier.TRACE:LensCue.Tier.NEUTRAL);
            return new Result(Kind.PLAIN,gem,pan);
        }
        var known=SampleKnowledge.known(player);
        if(grey!=StreamPlatinum.Sign.NONE) {
            var grain=grey==StreamPlatinum.Sign.NUGGET
                    ?first(PlacerLoot.roll(level,pos,player,tool,StreamPlatinum.TABLE,random.nextLong())):ItemStack.EMPTY;
            deliver(level,player,at,grain);
            boolean recovered=grain.is(NewOreItems.PLATINUM_NUGGET);
            if(recovered) StreamPlatinum.note(level,player);
            if(grey!=StreamPlatinum.Sign.NUGGET||recovered) {
                PlatinumCheck.observed(tool,player.getOffhandItem(),comparing,grey,recovered);
                report(player,pos,grain,FieldSurvey.pan(player,RiverSamples.platinum(pos,grey,grain),
                        platinumLine(grey,known)),
                        grey==StreamPlatinum.Sign.TRACE?LensCue.Tier.TRACE:LensCue.Tier.NEUTRAL);
            }
            return new Result(Kind.PLAIN,grain,pan);
        }
        if(draw.showsTin()) {
            var tin=draw.recovered()?first(PlacerLoot.roll(level,pos,player,tool,StreamTin.TABLE,random.nextLong())):ItemStack.EMPTY;
            deliver(level,player,at,tin);
            var line=tinLine(draw,known,()->RiverBearings.panUpstream(player.getOffhandItem(),
                    level.dimension()==Level.OVERWORLD&&!player.isSpectator(),pos,
                    n->SalmonRun.swimWater(level.getBlockState(pos.above(n))),
                    ()->RiverFlow.sample(level,pos.getX(),pos.getY()+1,pos.getZ())));
            report(player,pos,tin,FieldSurvey.pan(player,FieldSurvey.tin(pos,draw,tin),line),
                    draw.spent()||draw.recovered()?LensCue.Tier.NEUTRAL:LensCue.Tier.TRACE);
            return new Result(Kind.PLAIN,tin,pan);
        }
        var find=ItemStack.EMPTY;
        boolean silver=false;
        if(pan.find()) {
            long lootSeed=random.nextLong();
            find=first(PlacerLoot.roll(level,pos,player,tool,GoldPanContent.panTable(pan.found()),lootSeed));
            if(!pan.pannedOut()&&!find.isEmpty()&&gold(find.getItem())) {
                int cell=inputs.cell(pos.getX(),pos.getZ());
                double supply=Deposits.of(model).placer(Deposits.Ore.SILVER,cell);
                silver=cofind(pan,supply,lootSeed);
            }
        }
        deliver(level,player,at,find);
        if(silver) offer(player,new ItemStack(NewOreItems.SILVER_NUGGET));
        var line=washLine(pan,reading,silver,known);
        line=OchreStreams.pan(level,pos,state,pan,line);
        var cue=PlatinumCheck.quiet(tool,player.getOffhandItem(),comparing,pos,bed,host,isGravel,
                platinum,gravel.seen(),pan,residue(pan,reading));
        report(player,pos,find,FieldSurvey.pan(player,FieldSurvey.gold(pos,pan,reading,find,silver),line),cue);
        if(isGravel&&!silver&&find.isEmpty()) GravelWash.show(level,player,model,pos,at,pan,reading);
        return new Result(Kind.PLAIN,find,pan);
    }

    // Only change the description. The original draw and recovered item still drive the lens journal.
    static Component platinumLine(StreamPlatinum.Sign sign,Set<String> known) {
        if(sign==StreamPlatinum.Sign.NUGGET&&!known.contains(Deposits.Ore.PLATINUM.id()))
            return Component.translatable(StreamPlatinum.Sign.TRACE.key(true));
        return Component.translatable(sign.key(false));
    }

    // A compass adds a local direction to a visible trace, even if the pan paid no nugget.
    static Component tinLine(StreamTin.Draw draw,Set<String> known,Supplier<Component> bearing) {
        if(!draw.showsTin()) return null;
        var up=draw.spent()?null:bearing.get();
        if(up==null) return tinLine(draw,known);
        String size=draw.tin().coarse()?"coarse":"fine";
        if(!known.contains(Deposits.Ore.TIN.id())) return RiverBearings.text("grains."+size,up);
        return Component.translatable("message."+RealisticWorldgen.ID+".stream_tin."+size+".upstream",up);
    }

    static Component tinLine(StreamTin.Draw draw,Set<String> known) {
        // A trace has no stack to check, but the grain size is still visible.
        if(draw.spent()||known.contains(Deposits.Ore.TIN.id())) return draw.line();
        boolean coarse=draw.tin().coarse();
        return Component.translatable("message."+RealisticWorldgen.ID+".gold_pan.field",
                FieldSurvey.text(coarse?"grain.coarse":"grain.fine"),
                FieldSurvey.text(coarse?"bearing.bank.tin":"repeat"));
    }

    static Component washLine(PanYield.Pan pan,PlacerGold.Reading reading,boolean silver,Set<String> known) {
        // Raw vanilla gold can also carry the bonus. Neither stack alone authorizes naming both.
        if(silver&&known.contains(Deposits.Ore.GOLD.id())&&known.contains(Deposits.Ore.SILVER.id()))
            return Component.translatable("message."+RealisticWorldgen.ID+".gold_pan.silver");
        return fieldLine(pan,reading);
    }

    static Component silverLine(Component recovered,boolean copied,Set<String> known) {
        // Resolve the observation before filtering. A copied item has no bank to describe.
        if(recovered==null||known.contains(Deposits.Ore.SILVER.id())) return recovered;
        return copied?null:FieldSurvey.text("bearing.bank.silver");
    }

    static boolean gold(Item item) {
        return item==Items.GOLD_NUGGET||item==Items.RAW_GOLD||item==GoldPanContent.GOLD_FLAKE;
    }

    /** A pale grain alongside actual gold. Renewable beds get half the conditional
     *  rate of natural gilded sediment. Use the same draw and no additional stock. */
    static boolean cofind(PanYield.Pan pan,double supply,long lootSeed) {
        return pan.find()&&!pan.pannedOut()&&supply>0&&Noise.unit(lootSeed^0xE1EC7A11L)<.04*supply;
    }

    static Result finishOneShot(boolean spectator,boolean mayBuild,BooleanSupplier mayInteract,Supplier<Result> consume) {
        if(!spectator&&mayBuild&&mayInteract.getAsBoolean()) return consume.get();
        return new Result(Kind.NONE,ItemStack.EMPTY,null);
    }

    // Only this mod's river placer. Ordinary suspicious gravel and other archaeology sites stay brush-only.
    private static Result completeDiamond(ServerLevel level,ServerPlayer player,BlockPos pos,DiamondGravelBlock gravel,
                                          ItemStack tool,Vec3 at) {
        if(!(level.getBlockEntity(pos) instanceof BrushableBlockEntity entity)||!entity.getBlockState().is(gravel))
            return new Result(Kind.NONE,ItemStack.EMPTY,null);
        var access=(BrushableBlockEntityAccess)entity;
        var result=washDiamond(entity.getItem(),access.realisticWorldgen$lootTable(),access.realisticWorldgen$lootTableSeed(),
                ()->level.setBlock(pos,gravel.getTurnsInto().defaultBlockState(),3),
                seed->PlacerLoot.roll(level,pos,player,tool,PlacerLoot.DIAMOND,seed));
        if(result.kind()!=Kind.NONE) {
            level.playSound(null,pos,gravel.getBrushCompletedSound(),SoundSource.BLOCKS,1f,1f);
            deliver(level,player,at,result.find());
        }
        return result;
    }

    /** A first brush stroke clears the pending table and stores its find. Accept exactly one source.
     *  Snapshot that item before changing the block. A failed swap spends neither a draw nor durability. */
    static Result washDiamond(ItemStack held,ResourceKey<LootTable> table,long seed,BooleanSupplier replace,
                              LongFunction<List<ItemStack>> draw) {
        boolean pending=held.isEmpty();
        if(pending ? !PlacerLoot.DIAMOND.equals(table) : table!=null)
            return new Result(Kind.NONE,ItemStack.EMPTY,null);
        var saved=held.copy();
        if(!replace.getAsBoolean()) return new Result(Kind.NONE,ItemStack.EMPTY,null);
        return new Result(Kind.DIAMOND_GRAVEL,pending?first(draw.apply(seed)):saved,null);
    }

    private static Result completeGilded(ServerLevel level,ServerPlayer player,BlockPos pos,GildedBlock gilded,ItemStack tool,Vec3 at) {
        ItemStack held=ItemStack.EMPTY;ResourceKey<LootTable> table=null;long seed=0L;
        boolean copied=false;
        if(level.getBlockEntity(pos) instanceof BrushableBlockEntity entity) {
            copied=GildedBlock.River.copied(entity.components());
            held=entity.getItem();
            var access=(BrushableBlockEntityAccess)entity;
            table=access.realisticWorldgen$lootTable();
            seed=access.realisticWorldgen$lootTableSeed();
        }
        var source=gildedSource(!held.isEmpty(),table,seed,gilded.defaultTable(),pos);
        var find=source.origin()==Origin.HELD?held.copy()
                :first(PlacerLoot.roll(level,pos,player,tool,source.table(),source.seed()));
        if(!level.setBlock(pos,gilded.getTurnsInto().defaultBlockState(),3))
            return new Result(Kind.NONE,ItemStack.EMPTY,null);
        level.playSound(null,pos,gilded.getBrushCompletedSound(),SoundSource.BLOCKS,1f,1f);
        deliver(level,player,at,find);
        if(find.is(NewOreItems.SILVER_NUGGET)) {
            var lens=player.isShiftKeyDown()?GildedFind.journal(level,player.getOffhandItem()):ItemStack.EMPTY;
            var line=GildedFind.recovered(gilded,find,pos,lens,copied);
            FieldSurvey.feedback(player,pos,silverLine(line,copied,SampleKnowledge.known(player)),null);
        } else if(!copied&&gilded instanceof GildedBlock.River&&!find.isEmpty()&&gold(find.getItem())
                &&player.isShiftKeyDown()&&player.getOffhandItem().is(GoldPanContent.HAND_LENS)&&level.dimension()==Level.OVERWORLD
                &&level.getChunkSource().getGenerator() instanceof PlanetChunkGenerator generator) {
            var reading=gildedReading(source,pos,()->{
                var model=generator.model();
                return RiverGold.of(model);
            });
            if(reading!=null) gildedLine(reading,pos,player.getOffhandItem());
        }
        return new Result(Kind.GILDED,find,null);
    }

    /** Only a recovered gold find with the original river seed can describe the bed.
     *  Placed blocks use Mth.getSeed. Unpacked and legacy fallback finds lack provenance. */
    static PlacerGold.Reading gildedReading(GildedSource source,BlockPos pos,Supplier<PlacerGold.Inputs> inputs) {
        if(source.origin()!=Origin.ENTITY_TABLE||source.seed()==0||source.seed()==Mth.getSeed(pos)) return null;
        var in=inputs.get();
        int x=pos.getX(),y=pos.getY(),z=pos.getZ();
        // DepositBlocks.gold stamps this seed on the brushable. Never rerun the lottery or loot.
        if(source.seed()!=Noise.mix(in.seed()^x*31L^y*17L^z)) return null;
        return reading(in,x,y,z);
    }

    /** Caller supplies the offhand lens only for a sneak finish. Empty means read without writing. */
    static Component gildedLine(PlacerGold.Reading reading,BlockPos pos,ItemStack journal) {
        var line=withTrap(grainLine(reading.fining()),reading);
        if(journal.isEmpty()) return line;
        var sample=new FieldSurvey.Sample(FieldSurvey.Clue.PAN_GOLD,pos.getX(),pos.getZ(),
                FieldSurvey.Grain.of(reading.fining()));
        var notes=FieldSurvey.read(journal);
        if(notes!=null&&(notes.second()==null||notes.river())) {
            // Refine one visual observation in place. It cannot corroborate its own pan.
            if(notes.second()==null&&notes.first().clue()==FieldSurvey.Clue.FLECKS
                    &&notes.first().within(pos.getX(),pos.getZ(),0)) {
                FieldSurvey.save(journal,new FieldSurvey.Notes(sample,null));
                return Component.translatable(FieldSurvey.KEY+"logged",line);
            }
            line=RiverSamples.compareBed(notes.river()?notes.second():notes.first(),sample,line);
        }
        return FieldSurvey.logPan(journal,sample,line);
    }

    /** The first stack of a roll (the brush keeps the first stack), or empty. */
    static ItemStack first(List<ItemStack> stacks) {
        return stacks.isEmpty()?ItemStack.EMPTY:stacks.get(0).copy();
    }

    /** A find goes to the inventory, else drops at the player, with three amber glints and a soft chime; nothing sloshes an empty pan. */
    private static void deliver(ServerLevel level,ServerPlayer player,Vec3 at,ItemStack find) {
        BlockPos sound=BlockPos.containing(at);
        if(find.isEmpty()) {
            level.playSound(null,sound,SoundEvents.BUCKET_EMPTY,SoundSource.PLAYERS,.5f,1f);
            return;
        }
        level.sendParticles(ParticleTypes.WAX_ON,at.x,at.y,at.z,3,.15,.1,.15,0);
        level.playSound(null,sound,SoundEvents.AMETHYST_BLOCK_CHIME,SoundSource.PLAYERS,.35f,1.6f);
        offer(player,find);
    }

    private static void offer(ServerPlayer player,ItemStack find) {
        // Inventory.add mutates the offered stack. Keep the result intact for the caller.
        var remainder=find.copy();
        player.getInventory().add(remainder);
        if(!remainder.isEmpty()) player.drop(remainder,false,Prediction.SERVER_ONLY);
    }

    private static void report(ServerPlayer player,BlockPos pos,ItemStack find,Component ordinary,LensCue.Tier tier) {
        FieldSurvey.feedback(player,pos,ordinary,find.isEmpty()?tier:null);
    }

    /** Only magnify a real missed draw. No second lookup, no pulses for already paid finds. */
    static LensCue.Tier residue(PanYield.Pan pan,PlacerGold.Reading reading) {
        if(reading==null||pan.find()||pan.pannedOut()) return LensCue.Tier.NEUTRAL;
        return switch(pan.colour()) {
            case NONE -> LensCue.Tier.NEUTRAL;
            case TRACE -> LensCue.Tier.TRACE;
            case GOOD -> LensCue.Tier.CLEAR;
            case RICH -> LensCue.Tier.RICH;
        };
    }

    private static Component grainLine(PlacerGold.Fining fining) {
        String grain=switch(fining) {
            case PROXIMAL -> "coarse";
            case MEDIAL -> "fine";
            case DISTAL -> "flour";
        };
        return Component.translatable("message."+RealisticWorldgen.ID+".hand_lens."+grain);
    }

    /** Read only the local sediment trap. A reach model cannot guarantee an upstream vein.
     *  A depleted bed keeps the recovery message instead of a second hint. */
    static Component fieldLine(PanYield.Pan pan,PlacerGold.Reading reading) {
        var line=colourLine(pan);
        if(reading==null||pan.pannedOut()||pan.colour()==PanYield.Colour.NONE) return line;
        return withTrap(line,reading);
    }

    private static Component withTrap(Component line,PlacerGold.Reading reading) {
        String key="message."+RealisticWorldgen.ID+".gold_pan.trap."
                +reading.trap().name().toLowerCase(java.util.Locale.ROOT);
        return Component.translatable("message."+RealisticWorldgen.ID+".gold_pan.field",line,Component.translatable(key));
    }

    /** The action-bar line of a plain pan: the colour, and "This spot is panned out" when the stock was low where fresh gold read well. */
    static Component colourLine(PanYield.Pan pan) {
        var key="message."+RealisticWorldgen.ID+".gold_pan.";
        var line=Component.translatable(key+switch(pan.colour()) {
            case NONE->"none";case TRACE->"trace";case GOOD->"good";case RICH->"rich";
        });
        return pan.pannedOut()?line.append(Component.literal(". ")).append(Component.translatable(key+"panned_out")):line;
    }
}
