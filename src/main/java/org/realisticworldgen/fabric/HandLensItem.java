package org.realisticworldgen.fabric;

import java.util.function.Consumer;
import net.minecraft.advancements.triggers.CriteriaTriggers;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.contents.TranslatableContents;
import net.minecraft.resources.Identifier;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.context.UseOnContext;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;
import org.realisticworldgen.planet.Deposits.Ore;
import org.realisticworldgen.fabric.LensCue.Tier;
import org.realisticworldgen.fabric.mob.MobSpawns;

/** A reading belongs to the clicked specimen, even if the vein has since been mined away. */
final class HandLensItem extends Item {
    static final String COUNTER_RECIPE="recipes/tools/geiger_counter";
    static final String OBSERVED="observed_with_lens";

    HandLensItem(Properties properties) {super(properties);}

    // A missed use after clicking an unrecognized block must never erase a survey.
    @Override public InteractionResult use(Level level,Player player,InteractionHand hand) {
        var lens=player.getItemInHand(hand);
        if(!player.isShiftKeyDown()) return SurveyNotes.use(player,hand,lens);
        if(hand!=InteractionHand.MAIN_HAND||player.isUsingItem()||player.isSpectator()||!player.isAlive()
                ||player.getXRot()>-30f||FieldSurvey.read(lens)==null||player.getCooldowns().isOnCooldown(lens)
                ||player.pick(player.blockInteractionRange(),1f,false).getType()!=HitResult.Type.MISS)
            return InteractionResult.PASS;
        if(player instanceof ServerPlayer server) {
            FieldSurvey.clear(lens);
            server.getCooldowns().addCooldown(lens,12);
        }
        return InteractionResult.SUCCESS;
    }

    @Override public InteractionResult useOn(UseOnContext context) {
        var player=context.getPlayer();
        if(player==null||player.isUsingItem()||player.isSpectator()||!player.isAlive()
                ||player.getCooldowns().isOnCooldown(context.getItemInHand())) return InteractionResult.PASS;
        var pos=context.getClickedPos();
        var map=context.getHand()==InteractionHand.MAIN_HAND?player.getOffhandItem():ItemStack.EMPTY;
        boolean plain=observationOnly(player,player.isShiftKeyDown(),map);
        if(player instanceof ServerPlayer server) {
            // Confirm the first visible hit before reading a block or recording any observation.
            var hit=LensCue.first(pos,server.pick(server.blockInteractionRange(),1f,false));
            if(hit==null) return InteractionResult.PASS;
            var state=server.level().getBlockState(pos);
            // A concealed sample cannot select a comparison or record a site.
            if(plain) {
                var tier=observe(state,ItemStack.EMPTY,page->note(server,page));
                return tier==null?InteractionResult.PASS:respond(server,context,hit,tier);
            }
            if(PeridotStudy.equipped(context.getHand(),server.isShiftKeyDown(),map,state))
                return respond(server,context,hit,PeridotStudy.inspect(server,hit));
            // A metal comparison is read-only, including a mismatch or a placed decoy.
            if(OutcropCheck.equipped(context.getHand(),server.isShiftKeyDown(),server.isSpectator(),map,state)) {
                if(OutcropCheck.silent(server.isCreative(),server.level().dimension())) return InteractionResult.PASS;
                return respond(server,context,hit,comparison(OutcropCheck.inspect(server.level(),pos,state,map),Tier.NEUTRAL));
            }
            if(SaltLedge.eligible(server,context.getHand(),state)) {
                if(!server.level().mayInteract(server,pos)) return InteractionResult.PASS;
                return respond(server,context,hit,comparison(SaltLedge.inspect(server.level(),pos),Tier.NEUTRAL));
            }
            if(SpringStrike.eligible(context.getHand(),server.isShiftKeyDown(),server.isSpectator(),state.getBlock(),map)) {
                return respond(server,context,hit,comparison(SpringStrike.inspect(server.level(),pos,context.getItemInHand(),map),Tier.NEUTRAL));
            }
            boolean sheet=!server.isShiftKeyDown()&&PegmatiteStudy.eligible(map,state);
            boolean pipe=!server.isShiftKeyDown()&&PipeStudy.reference(map);
            // A silk-touched gem put back in its original cell still matches the deposit geometry.
            // Reject it before either study awards credit. Keep ordinary rock and cap readings intact.
            if((sheet||pipe&&PipeStudy.candidate(state))&&HostOreContent.oreOf(state.getBlock())!=null
                    &&server.level().dimension()==Level.OVERWORLD
                    &&server.level().getChunkSource().getGenerator() instanceof PlanetChunkGenerator) {
                var chunk=server.level().getChunkSource().getChunkNow(pos.getX()>>4,pos.getZ()>>4);
                if(studyRefusal(state,chunk==null?null:chunk.getBlockState(pos),
                        chunk!=null&&MineralDiscoveries.wasPlaced(chunk,pos.asLong())))
                    return respond(server,context,hit,Tier.NEUTRAL);
            }
            var route=RiverBearings.route(context,server,state);
            if(route==null&&RiverBearings.equipped(context.getHand(),map,server.isShiftKeyDown(),server.isSpectator())
                    &&RibBearing.rock(state.getBlock()))
                return respond(server,context,hit,comparison(RibBearing.inspect(server,pos,state.getBlock()),Tier.NEUTRAL));

            var tier=observe(state,map,page->note(server,page));
            var rock=tier==null?outcrop(context,server,state):null;
            if(route!=null) tier=comparison(RiverBearings.inspect(server.level(),pos,route),Tier.NEUTRAL);
            else if(rock!=null) tier=comparison(FieldSurvey.compareRock(server,context.getItemInHand(),pos,rock),Tier.NEUTRAL);
            else if(sheet)
                tier=comparison(PegmatiteStudy.inspect(server,map,pos,state,()->note(server,"pegmatite")),Tier.NEUTRAL);
            else if(tier==null) {
                if(JadeTrail.eligible(context,server,state))
                    tier=comparison(JadeTrail.bank(server,context.getItemInHand(),pos),Tier.NEUTRAL);
                else {
                    var edge=OutcropCheck.edge(server,pos,state,map);
                    if(edge==null) return InteractionResult.PASS;
                    tier=comparison(edge,Tier.NEUTRAL);
                }
            } else if(context.getHand()==InteractionHand.MAIN_HAND) {
                // The shared study methods return their ordinary input if no comparison applies.
                // Use null for that result. Only a coarse signal can leave this method.
                Component study;
                if(pipe) study=PipeStudy.inspect(server,pos,state,null);
                else if(!server.isShiftKeyDown()&&FossilStudy.equipped(map,state))
                    study=FossilStudy.inspect(server,pos,state,null);
                else if(!server.isShiftKeyDown()&&map.is(Items.BRICK))
                    study=StreakTesting.compare(map,FieldSurvey.Clue.of(state),null);
                else study=FieldSurvey.inspect(server,context.getItemInHand(),pos,state,null);
                tier=comparison(study,tier);
            }
            MineralDiscoveries.specimen(server,pos,state,false);
            return respond(server,context,hit,tier);
        }
        var state=context.getLevel().getBlockState(pos);
        if(plain) return observe(state,ItemStack.EMPTY,page->{})==null?InteractionResult.PASS:InteractionResult.SUCCESS;
        if(PeridotStudy.equipped(context.getHand(),player.isShiftKeyDown(),map,state)) return InteractionResult.SUCCESS;
        if(OutcropCheck.equipped(context.getHand(),player.isShiftKeyDown(),false,map,state))
            return OutcropCheck.silent(player.isCreative(),context.getLevel().dimension())
                    ?InteractionResult.PASS:InteractionResult.SUCCESS;
        if(SaltLedge.eligible(player,context.getHand(),state)
                ||SpringStrike.eligible(context.getHand(),player.isShiftKeyDown(),false,state.getBlock(),map)
                ||RiverBearings.route(context,player,state)!=null
                ||!player.isShiftKeyDown()&&PegmatiteStudy.eligible(map,state))
            return InteractionResult.SUCCESS;
        if(observe(state,map,page->{})==null&&outcrop(context,player,state)==null
                &&!JadeTrail.eligible(context,player,state)&&OutcropCheck.edge(player,pos,state,map)==null)
            return InteractionResult.PASS;
        return InteractionResult.SUCCESS;
    }

    private static InteractionResult respond(ServerPlayer player,UseOnContext context,BlockHitResult hit,Tier tier) {
        LensCue.emit(player,hit,tier);
        player.getCooldowns().addCooldown(context.getItemInHand(),12);
        return InteractionResult.SUCCESS;
    }

    private static FieldSurvey.Clue outcrop(UseOnContext context,Player player,BlockState state) {
        if(context.getHand()!=InteractionHand.MAIN_HAND||!player.isShiftKeyDown()||player.isSpectator()) return null;
        return FieldSurvey.outcrop(context.getItemInHand(),player.getOffhandItem(),state);
    }

    private static void note(ServerPlayer player,String page) {
        var id=Identifier.fromNamespaceAndPath(RealisticWorldgen.ID,page.equals(COUNTER_RECIPE)?page:"prospecting/"+page);
        var entry=player.level().getServer().getAdvancements().get(id);
        if(entry==null) return;
        var criterion=entry.value().criteria().get(OBSERVED);
        if(criterion==null||criterion.trigger()!=CriteriaTriggers.IMPOSSIBLE) return;
        var book=player.getAdvancements();
        if(!book.getOrStartProgress(entry).isDone()) book.award(entry,OBSERVED);
    }

    // Sneak-use logs the clicked sign. Only a counter can finish the uranium survey.
    static boolean observationOnly(Player viewer,boolean sneaking,ItemStack reference) {
        return !sneaking&&SampleKnowledge.unknown(viewer,reference);
    }

    static boolean studyRefusal(BlockState hit,BlockState current,boolean placed) {
        return current!=hit||placed;
    }

    static boolean sees(BlockPos pos,HitResult hit) {
        return LensCue.first(pos,hit)!=null;
    }

    // Status tokens from shared comparisons are server-side only. Never resolve their names,
    // arguments, directional hints or labels. Unknown results cannot claim a positive match.
    static Tier comparison(Component outcome,Tier ordinary) {
        if(outcome==null) return ordinary;
        if(!(outcome.getContents() instanceof TranslatableContents status)) return Tier.NEUTRAL;
        var key=status.getKey();
        // Only the exposed, checked foot of a short quartzite rib strengthens the trace.
        if(key.equals(RibBearing.KEY+"tin_contact")||key.equals(RibBearing.KEY+"lime_contact")) return Tier.CLEAR;
        if(key.equals(OutcropCheck.KEY+"fits")||key.equals(SaltLedge.KEY+"ready")
                ||key.equals(FossilStudy.KEY+"report")||key.equals(PipeStudy.KEY+"record")||key.startsWith(PipeStudy.KEY+"seen.")
                ||key.equals(PegmatiteStudy.KEY+"verified")||key.equals(PegmatiteStudy.KEY+"continues")
                ||key.equals(StreakTesting.KEY+"fits")||key.startsWith(StreakTesting.KEY+"wild.")
                ||key.equals(FieldSurvey.KEY+"known")||key.equals(FieldSurvey.KEY+"verified")
                ||key.startsWith(FieldSurvey.KEY+"seek.")||key.startsWith(FieldSurvey.KEY+"drip.seek.")
                ||key.equals(FieldSurvey.KEY+"pile.here")||key.equals(RiverBearings.KEY+"bank"))
            return Tier.CLEAR;
        if(key.equals(OutcropCheck.KEY+"edge")||key.equals(SaltLedge.KEY+"count")
                ||key.equals(PegmatiteStudy.KEY+"sheet")||key.equals(SpringStrike.KEY+"source")
                ||key.equals(SpringStrike.KEY+"fault")||key.equals(SpringStrike.KEY+"bed")
                ||key.equals(StreakTesting.KEY+"vein")||key.equals(StreakTesting.KEY+"pod")
                ||key.startsWith(FieldSurvey.KEY+"start.")||key.startsWith(FieldSurvey.KEY+"drip.start.")
                ||key.startsWith(FieldSurvey.KEY+"float.")||key.startsWith(FieldSurvey.KEY+"jade.")
                ||key.equals(RiverBearings.KEY+"move")||key.equals(RiverBearings.KEY+"coarser")
                ||key.equals(RiverBearings.KEY+"compare")||key.equals(RiverBearings.KEY+"latest")
                ||key.equals(RibBearing.KEY+"calcite")||key.equals(RibBearing.KEY+"greisen")
                ||key.equals(RibBearing.KEY+"quartzite")||key.equals(RibBearing.KEY+"fluorite"))
            return Tier.TRACE;
        return Tier.NEUTRAL;
    }

    // A natural face shows mineralization. Mining tier and species say nothing about grade.
    static Tier fieldNote(Identifier id,boolean face) {
        if(id==null||!RealisticWorldgen.ID.equals(id.getNamespace())) return null;
        if(face&&id.getPath().endsWith("_ore")) return Tier.CLEAR;
        return ProspectorGuide.fieldRock(id)?Tier.NEUTRAL:null;
    }

    static Tier fieldNote(BlockState state) {
        var block=state.getBlock();
        // Honor the shared face tag, excluding placeable lookalikes supplied by data packs.
        return fieldNote(BuiltInRegistries.BLOCK.getKey(block),
                state.is(MobSpawns.FIELD_MINERAL_FACES)&&block.asItem()==Items.AIR);
    }

    // Only a visible, explicit grade can give the strongest response.
    static Tier gravel(BlockState state) {
        if(state.getBlock() instanceof GildedBlock)
            return placer(state.hasProperty(GildedBlock.RICH)&&state.getValue(GildedBlock.RICH));
        if(state.getBlock() instanceof DiamondGravelBlock)
            return placer(state.getValue(DiamondGravelBlock.RICH));
        return null;
    }

    static Tier placer(boolean rich) {return rich?Tier.RICH:Tier.TRACE;}

    static Tier pile(boolean wet,int pieces) {
        return !wet&&pieces>=3&&pieces<=OreFloatBlock.MAX?Tier.CLEAR:Tier.TRACE;
    }

    /** Observation can teach a page without claiming a harvest or pan result. */
    static Tier observe(BlockState state,ItemStack map,Consumer<String> learn) {
        var block=state.getBlock();
        var field=fieldNote(state);
        if(field!=null) return field;
        var bed=gravel(state);
        if(bed!=null) return bed;
        if(FieldSurvey.Clue.drip(block)!=null) return Tier.TRACE;
        var flower=IndicatorFlowers.species(block);
        if(flower!=null) {
            learn.accept(flower.path);
            if(flower==SurfaceProspecting.Flower.MILKVETCH) learn.accept(COUNTER_RECIPE);
            return Tier.TRACE;
        }
        if(block instanceof OreFloatBlock) {
            learn.accept("float");
            if(block==OreFloatBlock.of(Ore.URANIUM)) learn.accept(COUNTER_RECIPE);
            if(block==OreFloatBlock.of(Ore.JADE)&&state.getValue(OreFloatBlock.WATERLOGGED)) learn.accept("jade_float");
            // A pile is an exposed clue. Its size never predicts a buried vein.
            return pile(state.getValue(OreFloatBlock.WATERLOGGED),state.getValue(OreFloatBlock.PIECES));
        }
        if(state.is(VolcanoContent.OXIDE_ROCK)) {
            learn.accept("rust");
            return state.getValue(OxideRockBlock.BOXWORK)==OxideRockBlock.Boxwork.PLAIN?Tier.TRACE:Tier.CLEAR;
        }
        if(state.is(GossanContent.GREEN)||state.is(GossanContent.BLUE)) {
            learn.accept("copper");
            return Tier.TRACE;
        }
        var lead=SurveyTable.lead(map);
        if(block==Chromite.ORE) return Tier.CLEAR;
        var ore=HostOreContent.oreOf(block);
        if(ore!=null||HostOreContent.isModOre(block)||PeridotContent.isOre(block)
                ||state.is(Blocks.NETHER_GOLD_ORE)||state.is(Blocks.NETHER_QUARTZ_ORE)) return oreTier(ore,lead);
        if(lead!=null&&HostOreContent.of(lead.ore(),block)!=null) return Tier.TRACE;
        if(state.is(GreisenContent.GREISEN)||state.is(Blocks.BONE_BLOCK)||state.is(Blocks.CALCITE)
                ||state.is(TepuiContent.QUARTZITE)||PipeStudy.reference(map)&&PipeStudy.candidate(state)) return Tier.NEUTRAL;
        return null;
    }

    static Tier oreTier(Ore actual,SurveyTable.Lead lead) {
        if(lead==null||MineralSurvey.District.forOre(actual)==null) return Tier.CLEAR;
        return actual==lead.ore()?Tier.CLEAR:Tier.NEUTRAL;
    }
}
