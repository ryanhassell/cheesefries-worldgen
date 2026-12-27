package org.realisticworldgen.fabric;

import java.util.function.Consumer;
import net.minecraft.advancements.triggers.CriteriaTriggers;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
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

/** A reading belongs to the clicked specimen, even if the vein has since been mined away. */
final class HandLensItem extends Item {
    private static final String KEY="message."+RealisticWorldgen.ID+".hand_lens.";
    static final String COUNTER_RECIPE="recipes/tools/geiger_counter";
    static final String OBSERVED="observed_with_lens";

    HandLensItem(Properties properties) {super(properties);}

    // A missed use after clicking an unrecognized block must never erase a survey.
    @Override public InteractionResult use(Level level,Player player,InteractionHand hand) {
        var lens=player.getItemInHand(hand);
        if(!player.isShiftKeyDown()) return SurveyNotes.use(player,hand,lens);
        if(hand!=InteractionHand.MAIN_HAND||player.isUsingItem()
                ||player.getXRot()>-30f||FieldSurvey.read(lens)==null||player.getCooldowns().isOnCooldown(lens)
                ||player.pick(player.blockInteractionRange(),1f,false).getType()!=HitResult.Type.MISS)
            return InteractionResult.PASS;
        if(player instanceof ServerPlayer server) {
            FieldSurvey.clear(lens);
            server.sendOverlayMessage(FieldSurvey.text("cleared"));
            server.getCooldowns().addCooldown(lens,12);
        }
        return InteractionResult.SUCCESS;
    }

    @Override public InteractionResult useOn(UseOnContext context) {
        var player=context.getPlayer();
        if(player==null||player.isUsingItem()) return InteractionResult.PASS;
        var pos=context.getClickedPos();
        var map=context.getHand()==InteractionHand.MAIN_HAND?player.getOffhandItem():ItemStack.EMPTY;
        if(player instanceof ServerPlayer server) {
            // Confirm the first visible hit before reading a block or recording any observation.
            if(!sees(pos,server.pick(server.blockInteractionRange(),1f,false))) return InteractionResult.PASS;
            if(server.getCooldowns().isOnCooldown(context.getItemInHand())) return InteractionResult.PASS;
            var state=server.level().getBlockState(pos);
            // A metal comparison is read-only, including a mismatch or a placed decoy.
            if(OutcropCheck.equipped(context.getHand(),server.isShiftKeyDown(),server.isSpectator(),map,state)) {
                if(OutcropCheck.silent(server.isCreative(),server.level().dimension())) return InteractionResult.PASS;
                server.sendOverlayMessage(OutcropCheck.inspect(server.level(),pos,state,map));
                server.getCooldowns().addCooldown(context.getItemInHand(),12);
                return InteractionResult.SUCCESS;
            }
            if(SaltLedge.eligible(server,context.getHand(),state)) {
                if(!server.level().mayInteract(server,pos)) return InteractionResult.PASS;
                server.sendOverlayMessage(SaltLedge.inspect(server.level(),pos));
                server.getCooldowns().addCooldown(context.getItemInHand(),12);
                return InteractionResult.SUCCESS;
            }
            if(SpringStrike.eligible(context.getHand(),server.isShiftKeyDown(),server.isSpectator(),state.getBlock(),map)) {
                server.sendOverlayMessage(SpringStrike.inspect(server.level(),pos,context.getItemInHand(),map));
                server.getCooldowns().addCooldown(context.getItemInHand(),12);
                return InteractionResult.SUCCESS;
            }
            boolean sheet=!server.isShiftKeyDown()&&PegmatiteStudy.eligible(map,state);
            boolean pipe=!server.isShiftKeyDown()&&PipeStudy.reference(map);
            // A silk-touched gem put back in its original cell still matches the deposit geometry.
            // Reject it before either study awards credit. Keep ordinary rock and cap readings intact.
            if((sheet||pipe&&PipeStudy.candidate(state))&&HostOreContent.oreOf(state.getBlock())!=null
                    &&server.level().dimension()==Level.OVERWORLD
                    &&server.level().getChunkSource().getGenerator() instanceof PlanetChunkGenerator) {
                var chunk=server.level().getChunkSource().getChunkNow(pos.getX()>>4,pos.getZ()>>4);
                var refusal=studyRefusal(state,chunk==null?null:chunk.getBlockState(pos),
                        chunk!=null&&MineralDiscoveries.wasPlaced(chunk,pos.asLong()));
                if(refusal!=null) {
                    server.sendOverlayMessage(refusal);
                    server.getCooldowns().addCooldown(context.getItemInHand(),12);
                    return InteractionResult.SUCCESS;
                }
            }
            var route=RiverBearings.route(context,server,state);
            if(route==null&&RiverBearings.equipped(context.getHand(),map,server.isShiftKeyDown(),server.isSpectator())
                    &&RibBearing.rock(state.getBlock())) {
                server.sendOverlayMessage(RibBearing.inspect(server,pos,state.getBlock()));
                server.getCooldowns().addCooldown(context.getItemInHand(),12);
                return InteractionResult.SUCCESS;
            }
            var line=observe(state,map,page->note(server,page));
            var rock=line==null?outcrop(context,server,state):null;
            if(route!=null) line=RiverBearings.inspect(server.level(),pos,route);
            else if(rock!=null) line=FieldSurvey.compareRock(server,context.getItemInHand(),pos,rock);
            else if(sheet)
                line=PegmatiteStudy.inspect(server,map,pos,state,()->note(server,"pegmatite"));
            else if(line==null) {
                if(JadeTrail.eligible(context,server,state)) line=JadeTrail.bank(server,context.getItemInHand(),pos);
                else {
                    line=OutcropCheck.edge(server,pos,state,map);
                    if(line==null) return InteractionResult.PASS;
                }
            } else if(context.getHand()==InteractionHand.MAIN_HAND) {
                if(pipe) line=PipeStudy.inspect(server,pos,state,line);
                else if(!server.isShiftKeyDown()&&FossilStudy.equipped(map,state))
                    line=FossilStudy.inspect(server,pos,state,line);
                else if(!server.isShiftKeyDown()&&!server.isSpectator()&&map.is(Items.BRICK))
                    line=StreakTesting.compare(map,FieldSurvey.Clue.of(state),line);
                else line=FieldSurvey.inspect(server,context.getItemInHand(),pos,state,line);
            }
            MineralDiscoveries.specimen(server,pos,state,false);
            server.sendOverlayMessage(line);
            server.getCooldowns().addCooldown(context.getItemInHand(),12);
        } else {
            var state=context.getLevel().getBlockState(pos);
            if(OutcropCheck.equipped(context.getHand(),player.isShiftKeyDown(),player.isSpectator(),map,state)) {
                if(OutcropCheck.silent(player.isCreative(),context.getLevel().dimension())
                        ||player.getCooldowns().isOnCooldown(context.getItemInHand())) return InteractionResult.PASS;
                return InteractionResult.SUCCESS;
            }
            if(SaltLedge.eligible(player,context.getHand(),state))
                return player.getCooldowns().isOnCooldown(context.getItemInHand())?InteractionResult.PASS:InteractionResult.SUCCESS;
            if(SpringStrike.eligible(context.getHand(),player.isShiftKeyDown(),player.isSpectator(),state.getBlock(),map))
                return InteractionResult.SUCCESS;
            if(RiverBearings.route(context,player,state)!=null) return InteractionResult.SUCCESS;
            if(!player.isShiftKeyDown()&&PegmatiteStudy.eligible(map,state)) return InteractionResult.SUCCESS;
            if(observe(state,map,page->{})==null&&outcrop(context,player,state)==null
                    &&!JadeTrail.eligible(context,player,state)
                    &&(player.getCooldowns().isOnCooldown(context.getItemInHand())
                    ||OutcropCheck.edge(player,pos,state,map)==null)) return InteractionResult.PASS;
        }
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

    static Component studyRefusal(BlockState hit,BlockState current,boolean placed) {
        if(current!=hit) return FieldSurvey.text("unready");
        return placed?Component.translatable(OutcropCheck.KEY+"placed"):null;
    }

    static boolean sees(BlockPos pos,HitResult hit) {
        return hit instanceof BlockHitResult block&&block.getType()==HitResult.Type.BLOCK&&pos.equals(block.getBlockPos());
    }

    static Component observe(BlockState state) {
        return observe(state,page->{});
    }

    /** Observation can teach a page without awarding any harvest or pan criterion. A garden plant is the same species. */
    static Component observe(BlockState state,Consumer<String> learn) {
        return observe(state,ItemStack.EMPTY,learn);
    }

    static Component observe(BlockState state,ItemStack map,Consumer<String> learn) {
        var block=state.getBlock();
        var drip=FieldSurvey.Clue.drip(block);
        if(drip!=null) return Component.translatable(KEY+drip.id());
        var flower=IndicatorFlowers.species(block);
        if(flower!=null) {
            learn.accept(flower.path);
            if(flower==SurfaceProspecting.Flower.MILKVETCH) learn.accept(COUNTER_RECIPE);
            return Component.translatable(KEY+flower.path,block.getName());
        }
        if(block instanceof OreFloatBlock) {
            learn.accept("float");
            // This pile can drop raw uranium. Leave it in place and take a visual observation.
            if(block==OreFloatBlock.of(Ore.URANIUM)) {
                learn.accept(COUNTER_RECIPE);
                return Component.translatable(KEY+"uranium_float");
            }
            if(block==OreFloatBlock.of(Ore.JADE)&&state.getValue(OreFloatBlock.WATERLOGGED)) {
                learn.accept("jade_float");
                return Component.translatable(KEY+"jade_float");
            }
            if(block==OreFloatBlock.of(Ore.LAPIS)) return Component.translatable(KEY+"lapis_float");
            if(block==OreFloatBlock.of(Ore.GARNET)) return Component.translatable(KEY+"garnet_float");
            if(block==OreFloatBlock.of(Ore.IRON)||block==OreFloatBlock.of(Ore.COPPER))
                return Component.translatable(OutcropCheck.KEY+"float",block.getName());
            return Component.translatable(KEY+"float",block.getName());
        }
        if(block instanceof GildedBlock) {
            boolean dense=state.hasProperty(GildedBlock.RICH)&&state.getValue(GildedBlock.RICH);
            return Component.translatable(KEY+(dense?"dense_gold":"gold_flecks"));
        }
        if(state.is(VolcanoContent.OXIDE_ROCK)) {
            learn.accept("rust");
            return Component.translatable(KEY+state.getValue(OxideRockBlock.BOXWORK).getSerializedName());
        }
        if(state.is(GossanContent.GREEN)||state.is(GossanContent.BLUE)) {
            learn.accept("copper");
            return Component.translatable(KEY+(state.is(GossanContent.GREEN)?"green":"blue"));
        }
        // A chart is a mineral key here. Only the table checks the marked column.
        var lead=SurveyTable.lead(map);
        if(block==Chromite.ORE) return Component.translatable(KEY+"chromite");
        var detail=OreTooltips.keyForBlock(block);
        if(detail!=null) return oreLine(block.getName(),Component.translatable(detail),HostOreContent.oreOf(block),lead);
        if(lead!=null) {
            var example=HostOreContent.of(lead.ore(),block);
            if(example!=null) return Component.translatable(KEY+"host",block.getName(),
                    ProspectingMap.mineral(lead.ore()),example.getName());
        }
        if(state.is(GreisenContent.GREISEN)) return Component.translatable(KEY+"greisen");
        if(state.is(Blocks.BONE_BLOCK)) return FossilStudy.text("brush");
        if(state.is(Blocks.CALCITE)) return Component.translatable(KEY+"calcite");
        if(state.is(TepuiContent.QUARTZITE)) return Component.translatable(KEY+"quartzite");
        if(PipeStudy.reference(map)&&PipeStudy.candidate(state)) return PipeStudy.line("reference");
        return null;
    }

    static Component oreLine(Component name,Component detail,Ore actual,SurveyTable.Lead lead) {
        if(lead==null||MineralSurvey.District.forOre(actual)==null) return Component.translatable(KEY+"ore",name,detail);
        if(actual==lead.ore()) return Component.translatable(KEY+"same",name,detail);
        return Component.translatable(KEY+"other",name,ProspectingMap.mineral(actual),ProspectingMap.mineral(lead.ore()));
    }
}
