package org.realisticworldgen.fabric;

import java.util.List;
import java.util.Locale;
import java.util.function.Function;
import java.util.function.Supplier;
import net.minecraft.ChatFormatting;
import net.minecraft.advancements.triggers.CriteriaTriggers;
import net.minecraft.core.BlockPos;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.component.CustomData;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.dimension.DimensionType;
import org.realisticworldgen.planet.Deposit;
import org.realisticworldgen.planet.Deposits;
import org.realisticworldgen.planet.Deposits.Ore;
import org.realisticworldgen.planet.Geology;
import org.realisticworldgen.planet.PanYield;
import org.realisticworldgen.planet.PlacerGold;
import org.realisticworldgen.planet.Speleothems.Family;

/** A single field comparison travels with the lens. Only the final exposed specimen consults geology. */
final class FieldSurvey {
    private FieldSurvey() {}
    static final String KEY="message."+RealisticWorldgen.ID+".field_survey.";
    static final String TAG=RealisticWorldgen.ID+":field_survey";
    static final int PAN_SPACING=8,PAN_SPAN=192;
    // Two cave readings must come from different columns in the same vicinity.
    static final int DRIP_SPAN=24,DRIP_HEIGHT=16,DRIP_SPACING=4;
    enum Kind {PAN,FLOAT,RUST,FLOWER,STAIN,VEIN,FLECKS,BANK,COBBLE,DRIP,OUTCROP}
    enum Clue {
        PAN_SILVER(Kind.PAN,Ore.SILVER),PAN_GOLD(Kind.PAN,Ore.GOLD),PAN_TIN(Kind.PAN,Ore.TIN),
        SILVER(Kind.FLOAT,Ore.SILVER),GOLD(Kind.FLOAT,Ore.GOLD),TIN(Kind.FLOAT,Ore.TIN),IRON(Kind.FLOAT,Ore.IRON),
        COPPER(Kind.FLOAT,Ore.COPPER),LEAD(Kind.FLOAT,Ore.LEAD),ZINC(Kind.FLOAT,Ore.ZINC),
        WIRY(Kind.RUST,Ore.SILVER),FLAKY(Kind.RUST,Ore.GOLD),PRISMATIC(Kind.RUST,Ore.TIN),
        BANDED(Kind.RUST,Ore.IRON),CUBIC(Kind.RUST,Ore.LEAD),SPONGY(Kind.RUST,Ore.ZINC),
        LAPIS(Kind.FLOAT,Ore.LAPIS),GARNET(Kind.FLOAT,Ore.GARNET),
        LAPIS_BAND(Kind.BANK,Ore.LAPIS),GNEISS(Kind.BANK,Ore.GARNET),
        VIOLET(Kind.FLOWER,Ore.LEAD,Ore.ZINC),FLOWER(Kind.FLOWER,Ore.COPPER),STAIN(Kind.STAIN,Ore.COPPER),
        CALCITE(Kind.VEIN,Ore.GOLD,Ore.SILVER),GREISEN(Kind.VEIN,Ore.TIN),FLECKS(Kind.FLECKS,Ore.GOLD),
        MILKVETCH(Kind.FLOWER,Ore.URANIUM),URANIUM(Kind.FLOAT,Ore.URANIUM),
        PAN_RUBY(Kind.PAN,Ore.RUBY),PAN_SAPPHIRE(Kind.PAN,Ore.SAPPHIRE),PAN_PLATINUM(Kind.PAN,Ore.PLATINUM),
        RUBY(Kind.FLOAT,Ore.RUBY),SAPPHIRE(Kind.FLOAT,Ore.SAPPHIRE),PLATINUM(Kind.FLOAT,Ore.PLATINUM),
        MARBLE(Kind.BANK,Ore.RUBY),BASALT(Kind.BANK,Ore.SAPPHIRE),ULTRAMAFIC(Kind.BANK,Ore.PLATINUM),
        JADE(Kind.FLOAT,Ore.JADE),COBBLE(Kind.COBBLE,Ore.JADE),CLUSTER(Kind.COBBLE,Ore.JADE),
        ALYSSUM(Kind.FLOWER,Ore.JADE,Ore.PLATINUM),SERPENTINITE(Kind.BANK,Ore.JADE),
        BED_SILVER(Kind.PAN,Ore.SILVER),
        LIMONITE(Kind.DRIP,Ore.IRON),MALACHITE(Kind.DRIP,Ore.COPPER),
        RUBY_MARBLE(Kind.OUTCROP,Ore.RUBY),SAPPHIRE_BASALT(Kind.OUTCROP,Ore.SAPPHIRE),
        PLATINUM_REEF(Kind.OUTCROP,Ore.PLATINUM);

        final Kind kind;
        final Ore ore,other;
        Clue(Kind kind,Ore ore) {this(kind,ore,null);}
        Clue(Kind kind,Ore ore,Ore other) {this.kind=kind;this.ore=ore;this.other=other;}
        boolean canStart() {return kind!=Kind.VEIN&&kind!=Kind.BANK&&kind!=Kind.OUTCROP;}
        boolean supports(Ore target) {return target!=null&&(target==ore||target==other);}
        String id() {return name().toLowerCase(Locale.ROOT);}
        static Clue parse(String id) {
            for(var c:ALL) if(c.id().equals(id)) return c;
            return null;
        }
        private static final Clue[] ALL=values();
        // Identify only the two registered ore-fed formations. A carried or placed tip
        // is still a mineral specimen. Neither it nor a second tip proves a deposit.
        static Clue drip(Block block) {
            if(!(block instanceof MineralSpeleothemBlock)) return null;
            if(block==SpeleoContent.speleothem(Family.LIMONITE)) return LIMONITE;
            if(block==SpeleoContent.speleothem(Family.MALACHITE)) return MALACHITE;
            return null;
        }
        static Clue of(BlockState state) {
            var b=state.getBlock();
            if(b instanceof MineralSpeleothemBlock) return drip(b);
            if(b instanceof OreFloatBlock) {
                if(b==OreFloatBlock.of(Ore.JADE)) return JadeTrail.stone(state);
                for(var c:ALL) if(c.kind==Kind.FLOAT&&b==OreFloatBlock.of(c.ore)) return c;
            } else if(b==VolcanoContent.OXIDE_ROCK) {
                var texture=state.getValue(OxideRockBlock.BOXWORK);
                for(var c:ALL) if(c.kind==Kind.RUST&&texture==OxideRockBlock.Boxwork.of(c.ore)) return c;
            } else if(b==GossanContent.GREEN||b==GossanContent.BLUE) return STAIN;
            else if(b==Blocks.CALCITE) return CALCITE;
            else if(b==GreisenContent.GREISEN) return GREISEN;
            else if(b instanceof GildedBlock) return FLECKS;
            else {
                var species=IndicatorFlowers.species(b);
                if(species==SurfaceProspecting.Flower.COPPER) return FLOWER;
                if(species==SurfaceProspecting.Flower.VIOLET) return VIOLET;
                if(species==SurfaceProspecting.Flower.ALYSSUM) return ALYSSUM;
                if(species==SurfaceProspecting.Flower.MILKVETCH) return MILKVETCH;
            }
            return null;
        }
    }

    enum Grain {
        NONE,FLOUR,FINE,COARSE;
        static Grain of(PlacerGold.Fining fining) {
            return switch(fining) {case DISTAL->FLOUR;case MEDIAL->FINE;case PROXIMAL->COARSE;};
        }
    }

    record Sample(Clue clue,int x,int z,Grain grain,int y,int pieces) {
        Sample(Clue clue,int x,int z,Grain grain,int y) {this(clue,x,z,grain,y,0);}
        Sample(Clue clue,int x,int z,Grain grain) {this(clue,x,z,grain,0);}
        Sample(Clue clue,int x,int z) {this(clue,x,z,Grain.NONE);}
        Sample(Clue clue,BlockPos pos) {this(clue,pos,null);}
        Sample(Clue clue,BlockPos pos,BlockState state) {
            this(clue,pos.getX(),pos.getZ(),Grain.NONE,clue.kind==Kind.DRIP?pos.getY():0,
                    clue.kind==Kind.FLOAT&&state!=null&&state.getBlock() instanceof OreFloatBlock
                    &&!state.getValue(OreFloatBlock.WATERLOGGED)?state.getValue(OreFloatBlock.PIECES):0);
        }
        boolean drip() {return clue.kind==Kind.DRIP;}
        boolean nearDrip(int bx,int by,int bz) {
            return within(bx,bz,DRIP_SPAN)&&Math.abs((long)y-by)<=DRIP_HEIGHT;
        }
        Component label() {
            if(drip()||clue.kind==Kind.OUTCROP) return text("kind."+clue.id());
            if(clue==Clue.BED_SILVER) return text("kind.bed_silver");
            if(grain!=Grain.NONE) return text("grain."+grain.name().toLowerCase(Locale.ROOT));
            if(clue.kind==Kind.BANK||clue.kind==Kind.COBBLE) return text("bank."+clue.id());
            return text("kind."+clue.kind.name().toLowerCase(Locale.ROOT));
        }
        boolean within(int bx,int bz,int radius) {
            long dx=(long)x-bx,dz=(long)z-bz;
            return Math.abs(dx)<=radius&&Math.abs(dz)<=radius&&dx*dx+dz*dz<=radius*radius;
        }
        CompoundTag save() {
            var t=new CompoundTag();
            t.putString("clue",clue.id());t.putInt("x",x);t.putInt("z",z);
            if(drip()) t.putInt("y",y);
            if(pieces>0) t.putInt("pieces",pieces);
            if(grain!=Grain.NONE) t.putString("grain",grain.name());
            return t;
        }
        static Sample load(CompoundTag t) {
            var clue=Clue.parse(t.getStringOr("clue",""));
            var x=t.getInt("x");var z=t.getInt("z");
            if(clue==null||x.isEmpty()||z.isEmpty()) return null;
            if(clue.kind==Kind.DRIP) {
                var y=t.getInt("y");
                if(y.isEmpty()||y.get()<DimensionType.MIN_Y||y.get()>DimensionType.MAX_Y||t.contains("grain")) return null;
                return new Sample(clue,x.get(),z.get(),Grain.NONE,y.get());
            }
            var kind=t.getStringOr("grain","NONE");
            for(var g:Grain.values()) if(g.name().equals(kind)) {
                if(g!=Grain.NONE&&clue!=Clue.PAN_GOLD&&(clue!=Clue.PAN_TIN||g==Grain.FLOUR)) return null;
                // Older observations have no count. Bad counts cannot give an unrelated clue a grade.
                int pieces=clue.kind==Kind.FLOAT&&t.get("pieces") instanceof net.minecraft.nbt.IntTag
                        ?t.getIntOr("pieces",0):0;
                return new Sample(clue,x.get(),z.get(),g,0,pieces>=1&&pieces<=OreFloatBlock.MAX?pieces:0);
            }
            return null;
        }
    }

    record Notes(Sample first,Sample second) {
        Ore target() {
            if(second==null) return null;
            return second.clue.supports(first.clue.ore)?first.clue.ore:first.clue.other;
        }
        boolean river() {
            return second!=null&&first.clue.kind==Kind.PAN&&second.clue.kind==Kind.PAN;
        }
        int sorting() {
            if(!river()||first.grain==Grain.NONE||second.grain==Grain.NONE) return 0;
            return second.grain.compareTo(first.grain);
        }
        Sample anchor() {
            if(river()) return sorting()<0?first:second;
            return second.clue.kind==Kind.PAN||second.clue.kind==Kind.COBBLE?first:second;
        }
        boolean local(BlockPos pos) {
            if(second==null) return false;
            // Keep the ore near each cave reading in height as well as on the map.
            if(first.drip()||second.drip()) {
                return (!first.drip()||first.nearDrip(pos.getX(),pos.getY(),pos.getZ()))
                        &&(!second.drip()||second.nearDrip(pos.getX(),pos.getY(),pos.getZ()));
            }
            // Prefer the on-land observation irrespective of which clue came first.
            return anchor().within(pos.getX(),pos.getZ(),river()?96:48);
        }
        Component status() {
            if(sorting()!=0) return text((sorting()<0?"earlier.":"later.")+target().id());
            if(river()) return text("river."+target().id());
            if(first.drip()||second!=null&&second.drip())
                return text(second==null?"drip.start."+first.clue.id():"drip.seek."+target().id());
            if(second!=null) return text("seek."+target().id());
            if(first.clue==Clue.VIOLET) return text("start.violet");
            if(first.clue==Clue.ALYSSUM) return text("start.alyssum");
            if(first.clue.kind==Kind.COBBLE) return text("start."+first.clue.id());
            if(first.clue==Clue.URANIUM) return text("float.uranium");
            if(first.clue==Clue.RUBY||first.clue==Clue.SAPPHIRE||first.clue==Clue.PLATINUM)
                return text("float."+first.clue.ore.id());
            return text("start."+first.clue.ore.id());
        }
    }

    // Different signs, separate patches of riverbed or distinct mineral drip columns.
    static String conflict(Sample first,Sample next) {
        var a=first.clue;var b=next.clue;
        if(b.kind==Kind.OUTCROP) {
            var study=HillsideStudy.of(a.ore);
            if(study==null||a!=study.loose) return "host";
            if(b!=study.host) return "other."+a.ore.id();
        }
        if(b.kind==Kind.BANK) {
            if(a==Clue.LAPIS||a==Clue.GARNET) {
                if(b!=(a==Clue.LAPIS?Clue.LAPIS_BAND:Clue.GNEISS)) return "other."+a.ore.id();
            } else if(b==Clue.SERPENTINITE) {
                if(!JadeTrail.jade(a)) return "host";
            } else if(a.kind!=Kind.PAN) return "host";
        }
        boolean pans=a.kind==Kind.PAN&&b.kind==Kind.PAN;
        if(!a.supports(b.ore)&&!a.supports(b.other)) return "different";
        if(first.drip()&&next.drip()) {
            if(!first.nearDrip(next.x,next.y,next.z)) return "apart";
            int dx=first.x-next.x,dz=first.z-next.z;
            return dx*dx+dz*dz<DRIP_SPACING*DRIP_SPACING?"drip.repeat":null;
        }
        if(a.kind==b.kind&&!pans) return "repeat";
        int radius=b.kind==Kind.OUTCROP?HillsideStudy.SPAN:
                first.drip()||next.drip()?DRIP_SPAN:
                a.kind==Kind.PAN||b.kind==Kind.PAN?PAN_SPAN:
                a.kind==Kind.COBBLE||b.kind==Kind.COBBLE?JadeCobble.RANGE:80;
        if(!first.within(next.x,next.z,radius)) return "apart";
        int dx=first.x-next.x,dz=first.z-next.z;
        if(dx*dx+dz*dz<(pans?PAN_SPACING*PAN_SPACING:1)) return "repeat";
        return null;
    }

    // Separate from RiverSamples. Marble alone identifies neither lapis nor ruby.
    // Only the matching loose stone enables this comparison with bare rock.
    static Clue outcrop(ItemStack lens,ItemStack off,BlockState state) {
        if(off.is(Items.BRICK))
            return HillsideStudy.outcrop(read(lens),off,BuiltInRegistries.BLOCK.getKey(state.getBlock()).toString());
        if(!off.isEmpty()) return null;
        var notes=read(lens);
        if(notes==null||notes.second!=null||notes.first.clue!=Clue.LAPIS&&notes.first.clue!=Clue.GARNET) return null;
        if(state.is(RockContent.rock(org.realisticworldgen.planet.RockFamily.MARBLE))) return Clue.LAPIS_BAND;
        if(state.is(RockContent.rock(org.realisticworldgen.planet.RockFamily.GNEISS))) return Clue.GNEISS;
        return null;
    }

    static Component compareRock(ServerPlayer player,ItemStack lens,BlockPos pos,Clue rock) {
        var level=player.level();
        if(player.isSpectator()||level.dimension()!=Level.OVERWORLD
                ||!(level.getChunkSource().getGenerator() instanceof PlanetChunkGenerator)) return text("unsupported");
        return record(lens,new Sample(rock,pos));
    }

    static Notes read(ItemStack lens) {
        var data=lens.get(DataComponents.CUSTOM_DATA);
        if(data==null) return null;
        var t=data.copyTag().getCompoundOrEmpty(TAG);
        var first=Sample.load(t.getCompoundOrEmpty("first"));
        if(first==null||!first.clue.canStart()) return null;
        var second=Sample.load(t.getCompoundOrEmpty("second"));
        if(t.contains("second")&&second==null) return null;
        if(second!=null&&conflict(first,second)!=null) return null;
        return new Notes(first,second);
    }
    static void clear(ItemStack lens) {
        CustomData.update(DataComponents.CUSTOM_DATA,lens,t->t.remove(TAG));
    }
    static Component record(ItemStack lens,Sample sample) {
        var previous=read(lens);
        if(previous==null&&!sample.clue.canStart()) return text("host");
        if(previous!=null) {
            if(previous.second!=null) {
                if(!previous.river()) return previous.status();
                // Compare the last two pans, or follow the coarser sample onto land.
                previous=new Notes(sample.clue.kind==Kind.PAN?previous.second:previous.anchor(),null);
            }
            if(previous.first.clue.kind==Kind.COBBLE&&sample.clue.kind==Kind.COBBLE)
                return JadeTrail.follow(lens,previous.first,sample);
            if(sample.pieces>0&&sample.clue==previous.first.clue)
                return comparePiles(lens,previous.first,sample);
            var conflict=conflict(previous.first,sample);
            if(conflict!=null) return text(conflict);
        }
        var notes=previous==null?new Notes(sample,null):new Notes(previous.first,sample);
        save(lens,notes);
        return notes.status();
    }
    // HillsideFloat.fall leaves more pieces after a shorter fall. Compare only the two
    // observations. They can have different sources and never constitute two kinds of evidence.
    private static Component comparePiles(ItemStack lens,Sample first,Sample next) {
        if(!first.within(next.x,next.z,HillsideStudy.SPAN)) return text("apart");
        boolean same=first.x==next.x&&first.z==next.z;
        if(first.pieces==0) {
            if(!same) return text("pile.recheck");
            var counted=new Notes(next,null);
            save(lens,counted);
            return counted.status();
        }
        if(same) return text("repeat");
        if(first.pieces==next.pieces) return Component.translatable(KEY+"pile.equal",next.pieces);
        if(next.pieces>first.pieces) return Component.translatable(KEY+"pile.here",next.pieces,first.pieces);
        var back=Component.translatable(SalmonReading.KEY+PlanetCommands.direction(first.x-next.x,first.z-next.z));
        return Component.translatable(KEY+"pile.back",next.pieces,first.pieces,back);
    }

    static void save(ItemStack lens,Notes notes) {
        var tag=new CompoundTag();
        tag.put("first",notes.first.save());
        if(notes.second!=null) tag.put("second",notes.second.save());
        CustomData.update(DataComponents.CUSTOM_DATA,lens,t->t.put(TAG,tag));
    }

    static Component text(String key) {return Component.translatable(KEY+key);}
    static void tooltip(ItemStack lens,List<Component> lines) {
        var notes=read(lens);
        if(notes==null) return;
        if(RiverBearings.active(notes))
            lines.set(3,RiverBearings.text("tip").copy().withStyle(ChatFormatting.GRAY));
        else if(PanChart.landPair(notes))
            lines.set(3,PanChart.text("land_tip").copy().withStyle(ChatFormatting.GRAY));
        var one=notes.second==null&&notes.first.pieces>0
                ?Component.translatable(KEY+"pile.tip",notes.first.pieces,HillsideStudy.SPAN):notes.first.label();
        var signs=notes.second==null?one:Component.translatable(KEY+"pair",one,notes.second.label());
        lines.add(4,Component.translatable(KEY+"notes",signs).withStyle(ChatFormatting.YELLOW));
        lines.add(5,notes.status().copy().withStyle(ChatFormatting.AQUA));
        lines.add(6,Component.translatable(KEY+"erase").withStyle(ChatFormatting.GRAY));
        // A completed land pair cannot log pans until cleared. Reuse the pan tip.
        if(ProspectorGuide.flowerEntry(notes)!=null)
            lines.set(2,ProspectorGuide.text("river").copy().withStyle(ChatFormatting.GRAY));
        if(ProspectorGuide.riverEntry(notes)!=null)
            lines.add(7,ProspectorGuide.text("river").copy().withStyle(ChatFormatting.GRAY));
        if(SpringStrike.reference(notes)!=null)
            lines.add(7,Component.translatable("tooltip.realistic_worldgen.spring_strike").withStyle(ChatFormatting.GRAY));
    }

    static Clue panClue(PanYield.Pan pan,boolean silver,boolean gold,boolean tin) {
        if(pan.pannedOut()) return null;
        if(tin&&!pan.find()) return Clue.PAN_TIN;
        if(!pan.find()||!gold) return null;
        return silver?Clue.PAN_SILVER:Clue.PAN_GOLD;
    }
    static Sample gold(BlockPos pos,PanYield.Pan pan,PlacerGold.Reading reading,ItemStack payout,boolean silver) {
        var clue=panClue(pan,silver,!payout.isEmpty()&&GoldPanning.gold(payout.getItem()),false);
        // A lens can also see gold residue in an otherwise empty pan. Never borrow gold's grade for silver.
        if(!pan.find()&&!pan.pannedOut()&&reading!=null&&pan.colour()!=PanYield.Colour.NONE) clue=Clue.PAN_GOLD;
        if(clue==null) return null;
        var grain=clue==Clue.PAN_GOLD&&reading!=null?Grain.of(reading.fining()):Grain.NONE;
        return new Sample(clue,pos.getX(),pos.getZ(),grain);
    }
    static Sample tin(BlockPos pos,StreamTin.Draw draw,ItemStack payout) {
        if(!draw.showsTin()||draw.spent()||draw.recovered()&&!payout.is(NewOreItems.TIN_NUGGET)) return null;
        var clue=panClue(draw.gold(),false,false,true);
        return clue==null?null:new Sample(clue,pos.getX(),pos.getZ(),draw.tin().coarse()?Grain.COARSE:Grain.FINE);
    }
    // Offhand inspection is visual even where a journal cannot be written. A null tier
    // means that the action already supplied its own visible feedback (a pan payout).
    static void feedback(ServerPlayer player,BlockPos pos,Component ordinary,LensCue.Tier tier) {
        if(player.getOffhandItem().getItem() instanceof HandLensItem) {
            if(tier!=null) LensCue.show(player,pos,tier);
        } else if(ordinary!=null) player.sendOverlayMessage(ordinary);
    }

    static Component pan(ServerPlayer player,Sample sample,Component ordinary) {
        if(!player.isShiftKeyDown()||player.level().dimension()!=Level.OVERWORLD) return ordinary;
        return logPan(player.getOffhandItem(),sample,ordinary);
    }
    static Component logPan(ItemStack lens,Sample sample,Component ordinary) {
        if(sample==null||!lens.is(GoldPanContent.HAND_LENS)) return ordinary;
        var notes=read(lens);
        if(notes!=null&&notes.second!=null&&!notes.river()) return ordinary;
        if(notes!=null) {
            var earlier=notes.river()?notes.second:notes.first;
            if(conflict(earlier,sample)!=null) return RiverSamples.contrast(earlier,sample,ordinary);
        }
        record(lens,sample);
        return Component.translatable(KEY+"logged",ordinary);
    }

    static boolean matches(Deposit body,Geology.Province province,BlockPos pos,BlockState state,Ore target) {
        if(!body.promoted&&!body.type.hosts.contains(province)) return false;
        if(HostOreContent.oreOf(state.getBlock())!=target||
                !MineralSurvey.matches(body,pos.getX(),pos.getY(),pos.getZ(),target)) return false;
        return DepositBlocks.matchesHost(body,target,state.getBlock());
    }

    static Component inspect(ServerPlayer player,ItemStack lens,BlockPos pos,BlockState state,Component ordinary) {
        if(!player.isShiftKeyDown()) return ordinary;
        var level=player.level();
        if(level.dimension()!=Level.OVERWORLD||!(level.getChunkSource().getGenerator() instanceof PlanetChunkGenerator generator))
            return text("unsupported");
        if(IndicatorFlowers.species(state.getBlock())!=null) {
            var chunk=level.getChunkSource().getChunkNow(pos.getX()>>4,pos.getZ()>>4);
            // Ordinary observation already taught the page. Only a wild sign can enter the survey.
            if(chunk==null||chunk.getBlockState(pos)!=state||MineralDiscoveries.wasPlaced(chunk,pos.asLong()))
                return ordinary;
        }
        return inspect(lens,pos,state,ordinary,player.getOffhandItem(),ore->{
            // A silk-touched replacement can have the correct host and exact body coordinates.
            var chunk=level.getChunkSource().getChunkNow(pos.getX()>>4,pos.getZ()>>4);
            if(chunk==null||chunk.getBlockState(pos)!=state) return null;
            if(MineralDiscoveries.wasPlaced(chunk,pos.asLong())) return false;
            return verify(generator,pos,state,ore);
        },ore->grant(player,ore));
    }

    static Component inspect(ItemStack lens,BlockPos pos,BlockState state,Component ordinary,
                             Function<Ore,Boolean> verify,Function<Ore,Boolean> grant) {
        return inspect(lens,pos,state,ordinary,ItemStack.EMPTY,verify,grant);
    }

    static Component inspect(ItemStack lens,BlockPos pos,BlockState state,Component ordinary,ItemStack off,
                             Function<Ore,Boolean> verify,Function<Ore,Boolean> grant) {
        var clue=Clue.of(state);
        if(clue!=null) return record(lens,new Sample(clue,pos,state));
        var ore=HostOreContent.oreOf(state.getBlock());
        if(ore==null||read(lens)==null) return ordinary;
        return finish(lens,pos,ore,off,()->verify.apply(ore),()->grant.apply(ore));
    }

    // Do no geology work on an incomplete, contradictory or distant survey.
    static Component finish(ItemStack lens,BlockPos pos,Ore ore,Supplier<Boolean> verify,Supplier<Boolean> grant) {
        return finish(lens,pos,ore,ItemStack.EMPTY,verify,grant);
    }

    static Component finish(ItemStack lens,BlockPos pos,Ore ore,ItemStack off,Supplier<Boolean> verify,Supplier<Boolean> grant) {
        var notes=read(lens);
        if(notes==null) return text("host");
        if(notes.second==null) return notes.status();
        if(ore!=notes.target()) return text("different");
        if(!notes.local(pos)) return text("apart");
        // The player can listen while inspecting the exposed mineral. Clicks alone never verify a lode.
        if(ore==Ore.URANIUM&&(off.isEmpty()||!off.is(RadiationContent.GEIGER))) return text("counter");
        Boolean witness=verify.get();
        if(witness==null) return text("unready");
        if(!witness) return text("unconfirmed");
        Boolean first=grant.get();
        if(first==null) return text("unready");
        clear(lens);
        return Component.translatable(KEY+(first?"verified":"known"),ProspectingMap.mineral(ore));
    }

    static Boolean verify(PlanetChunkGenerator generator,BlockPos pos,BlockState state,Ore ore) {
        var model=generator.model();
        var deposits=model.derived(Deposits.class);
        if(deposits==null) return null;
        int x=pos.getX(),z=pos.getZ();
        var province=model.geology.at(x+.5,z+.5);
        for(var body:deposits.near(x,z,x,z)) if(matches(body,province,pos,state,ore)) return true;
        return false;
    }

    private static Boolean grant(ServerPlayer player,Ore ore) {
        var id=Identifier.fromNamespaceAndPath(RealisticWorldgen.ID,"prospecting/survey_"+ore.id());
        var entry=player.level().getServer().getAdvancements().get(id);
        var criterion=entry==null?null:entry.value().criteria().get("verified");
        if(criterion==null||criterion.trigger()!=CriteriaTriggers.IMPOSSIBLE) return null;
        return player.getAdvancements().award(entry,"verified");
    }
}
