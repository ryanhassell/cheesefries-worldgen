package org.realisticworldgen.fabric;

import com.google.gson.JsonParser;
import com.mojang.serialization.JsonOps;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import net.minecraft.SharedConstants;
import net.minecraft.core.BlockPos;
import net.minecraft.core.RegistryAccess;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.NbtAccounter;
import net.minecraft.nbt.NbtIo;
import net.minecraft.resources.RegistryOps;
import net.minecraft.server.Bootstrap;
import net.minecraft.world.entity.npc.villager.VillagerData;
import net.minecraft.world.entity.npc.villager.VillagerProfession;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.trading.ItemCost;
import net.minecraft.world.item.trading.MerchantOffer;
import net.minecraft.world.item.trading.MerchantOffers;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.saveddata.maps.MapDecorationTypes;
import net.minecraft.world.level.saveddata.maps.MapId;
import net.minecraft.world.level.saveddata.maps.MapItemSavedData;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.realisticworldgen.planet.Deposit;
import org.realisticworldgen.planet.Deposits;
import static org.junit.jupiter.api.Assertions.*;
import static org.realisticworldgen.fabric.MineralSurvey.District.*;
import static org.realisticworldgen.planet.Deposits.Ore.*;

class ProspectorTests {
    static final Path DATA=Path.of("src/main/resources/data/realistic_worldgen");
    static final BlockPos ORIGIN=new BlockPos(0,112,0);
    static final Deposit PIPE=new Deposit(Deposits.Type.KIMBERLITE_PIPE,19,-104,-104,108,
            17,148,.5,.5,.05,-.08,7,0,true,true,null);

    @BeforeAll static void setup() {
        SharedConstants.tryDetectVersion();
        Bootstrap.bootStrap();
        // Standalone vanilla bootstrap runs before the data-pack component bind.
        for(var item:List.of(Items.FILLED_MAP,Items.COMPASS,Items.EMERALD)) {
            var holder=item.builtInRegistryHolder();
            if(!holder.areComponentsBound()) holder.bindComponents(DataComponents.COMMON_ITEM_COMPONENTS);
        }
    }

    static final class Bed implements MineralSurvey.Ground,MineralSurvey.Loaded {
        int chunks,reads,top=112;
        boolean mined,denied,blocked,wrong;
        public MineralSurvey.Ground chunk(int x,int z) {chunks++;return x== -7&&z== -7?this:null;}
        public int height(int x,int z) {return top;}
        public boolean inside(int x,int z) {return !denied;}
        public BlockState state(int x,int y,int z) {
            reads++;
            if(y>top) return Blocks.AIR.defaultBlockState();
            if(blocked&&y==top-1) return Blocks.LAVA.defaultBlockState();
            if(!mined&&PIPE.part(x,y,z)==Deposits.Part.ORE)
                return (wrong?Blocks.EMERALD_ORE:Blocks.DIAMOND_ORE).defaultBlockState();
            return Blocks.STONE.defaultBlockState();
        }
        public Deposits.Ore ore(BlockState state) {
            return state.is(Blocks.DIAMOND_ORE)?DIAMOND:state.is(Blocks.EMERALD_ORE)?EMERALD:null;
        }
        MineralSurvey.Find find() {
            chunks=reads=0;
            var f=MineralSurvey.locate(ORIGIN,GEMS,List.of(PIPE),this);
            assertTrue(chunks<=MineralSurvey.MAX_CHUNKS&&reads<=MineralSurvey.MAX_READS);
            return f;
        }
    }

    @Test void bodyAndLiveOreMustAgreeEvenForTwoGems() {
        var b=new Bed();
        var hit=b.find();
        assertEquals(DIAMOND,hit.ore());
        var p=hit.surface().below(hit.depth());
        assertEquals(Deposits.Part.ORE,PIPE.part(p.getX(),p.getY(),p.getZ()));
        b.wrong=true;assertNull(b.find());
        b.mined=true;assertNull(b.find());
        assertNull(MineralSurvey.locate(ORIGIN,GEMS,List.of(),b));
        assertNull(MineralSurvey.locate(ORIGIN,PRECIOUS,List.of(PIPE),b));
    }

    @Test void skipDangerDepthBorderAndUnloadedChunks() {
        var b=new Bed();
        b.blocked=true;assertNull(b.find());
        b.blocked=false;b.denied=true;assertNull(b.find());
        b.denied=false;b.top=220;assertNull(b.find());
        assertNull(MineralSurvey.locate(ORIGIN,GEMS,List.of(PIPE),(x,z)->null));
        assertNull(MineralSurvey.locate(new BlockPos(1000,112,1000),GEMS,List.of(PIPE),(x,z)->fail("out of range")));
    }

    @Test void edgeCoordinatesDoNotLoseRedXAtNegativeGridSeams() {
        for(int x:new int[]{-320,-64,192,448}) {
            assertFalse(MineralSurvey.onPaper(x));
            assertFalse(MineralSurvey.onPaper(x-1));
            assertTrue(MineralSurvey.onPaper(x-8));
            assertTrue(MineralSurvey.onPaper(x+8));
            var data=MapItemSavedData.createFresh(x+8,x-8,(byte)1,true,true,Level.OVERWORLD);
            assertEquals(120,Math.abs(x+8-data.centerX));
            assertEquals(120,Math.abs(x-8-data.centerZ));
        }
    }

    static MerchantOffer offer(Bed b) {
        var hit=b.find();
        var pos=hit.surface();
        var stack=new ItemStack(Items.FILLED_MAP);
        stack.set(DataComponents.MAP_ID,new MapId(17));
        var map=MapItemSavedData.createFresh(pos.getX(),pos.getZ(),(byte)1,true,true,Level.OVERWORLD);
        b.chunks=b.reads=0;
        ProspectingMap.chart(stack,map,hit,b);
        assertEquals(256,b.chunks);
        assertEquals(4,b.reads);
        var marker=stack.get(DataComponents.MAP_DECORATIONS).decorations().get("prospect/diamond");
        assertEquals(MapDecorationTypes.RED_X,marker.type());
        assertEquals(pos.getX(),marker.x());assertEquals(pos.getZ(),marker.z());
        assertTrue(stack.get(DataComponents.CUSTOM_NAME).toString().contains("prospector.diamond"));
        return new MerchantOffer(new ItemCost(Items.EMERALD,26),java.util.Optional.of(new ItemCost(Items.COMPASS)),stack,3,25,.05f);
    }

    @Test void merchantCopiesShareOneSavedMapAcrossRestock() {
        var sale=offer(new Bed());
        var ops=RegistryOps.create(JsonOps.INSTANCE,RegistryAccess.fromRegistryOfRegistries(BuiltInRegistries.REGISTRY));
        var player=sale.assemble();
        sale.increaseUses();
        var restored=MerchantOffer.CODEC.parse(ops,MerchantOffer.CODEC.encodeStart(ops,sale).getOrThrow()).getOrThrow();
        assertEquals(1,restored.getUses());
        restored.resetUses();
        var next=restored.assemble();
        assertNotSame(player,next);
        assertTrue(ItemStack.isSameItemSameComponents(player,next));
        player.shrink(1);
        assertEquals(new MapId(17),next.get(DataComponents.MAP_ID));
    }

    @Test void lastStaleListingFallsBackWithoutRevokingPurchasedMaps() {
        var b=new Bed();var offers=new MerchantOffers();
        var sale=offer(b);var copy=sale.assemble();offers.add(sale);
        ProspectorRestock.renew(offers,5,b,n->n-1,level->{assertEquals(4,level);return null;});
        assertEquals(1,offers.size());
        b.mined=true;
        ProspectorRestock.renew(offers,5,(x,z)->null,n->n-1,level->{assertEquals(4,level);return null;});
        assertEquals(1,offers.size());
        var attempts=new java.util.ArrayList<Integer>();
        ProspectorRestock.renew(offers,5,b,n->n-1,level->{attempts.add(level);return null;});
        assertTrue(offers.isEmpty());assertEquals(List.of(5,2,3,4),attempts);
        assertEquals(new MapId(17),copy.get(DataComponents.MAP_ID));
        ProspectorRestock.renew(offers,1,b,n->fail("novice"),level->fail("novice"));
        b.mined=false;
        ProspectorRestock.renew(offers,5,b,n->n-1,level->offer(b));
        assertEquals(1,offers.size());
    }

    @Test void mapFreeTradingCanReachMasterAndEachDistrictHasAName() throws IOException {
        var lang=JsonParser.parseString(Files.readString(Path.of("src/main/resources/assets/realistic_worldgen/lang/en_us.json"))).getAsJsonObject();
        for(var ore:Deposits.Ore.values()) {
            if(ore==URANIUM||Deposits.Type.carrying(ore).isEmpty()) {assertNull(forOre(ore));continue;}
            assertNotNull(forOre(ore));assertTrue(lang.has("map.realistic_worldgen.prospector."+ore.id()));
        }
        for(int level=1;level<=5;level++) {
            var set=JsonParser.parseString(Files.readString(DATA.resolve("trade_set/prospector/level_"+level+".json"))).getAsJsonObject();
            int ordinaryXp=0,maps=0;
            for(var ref:set.getAsJsonArray("trades")) {
                var path=ref.getAsString().split(":")[1];
                var deal=JsonParser.parseString(Files.readString(DATA.resolve("villager_trade/"+path+".json"))).getAsJsonObject();
                if(deal.has("given_item_modifier")) {
                    assertEquals(level,deal.getAsJsonObject("given_item_modifier").get("level").getAsInt());
                    assertEquals("minecraft:compass",deal.getAsJsonObject("additional_wants").get("id").getAsString());
                    maps++;
                } else ordinaryXp+=deal.get("xp").getAsInt()*deal.get("max_uses").getAsInt();
            }
            assertEquals(level==1?0:1,maps);
            assertTrue(ordinaryXp>0);
            if(level<5) assertTrue(ordinaryXp>=VillagerData.getMaxXpPerLevel(level)-VillagerData.getMinXpPerLevel(level));
        }
    }

    @Test void everyVillageHasAnAdultByASingleTableWithBedAndExit() throws IOException {
        for(var style:ProspectorHouses.STYLES) {
            String path="village/"+style+"/prospector";
            var extension=JsonParser.parseString(Files.readString(DATA.resolve("worldgen/template_pool/"+path+".json")))
                    .getAsJsonObject().getAsJsonArray("elements").get(0).getAsJsonObject();
            assertEquals(2,extension.get("weight").getAsInt());
            assertEquals("realistic_worldgen:"+path,extension.getAsJsonObject("element").get("location").getAsString());
            var tag=NbtIo.readCompressed(DATA.resolve("structure/"+path+".nbt"),NbtAccounter.unlimitedHeap());
            var palette=(ListTag)tag.get("palette");
            int tables=0,beds=0,doors=0,exits=0;
            for(var entry:(ListTag)tag.get("blocks")) {
                var row=(CompoundTag)entry;
                var name=((CompoundTag)palette.get(row.getIntOr("state",-1))).getStringOr("id","");
                if(name.endsWith("_bed")) beds++;
                if(name.endsWith("_door")) doors++;
                if(name.equals("minecraft:jigsaw")) exits++;
                if(name.equals("realistic_worldgen:prospecting_table")) {
                    tables++;
                    assertEquals("[6,1,5]",row.get("pos").toString());
                }
            }
            assertEquals(1,tables);assertEquals(2,beds);assertEquals(2,doors);assertEquals(1,exits);
            var residents=(ListTag)tag.get("entities");assertEquals(1,residents.size());
            var resident=(CompoundTag)residents.getFirst();
            assertEquals("[5,1,5]",resident.get("blockPos").toString());
            var person=(CompoundTag)resident.get("nbt");
            assertEquals("minecraft:villager",person.getStringOr("id",""));
            assertEquals(0,person.getIntOr("Age",-1));
            assertFalse(person.contains("UUID"));
            var info=(CompoundTag)person.get("VillagerData");
            assertEquals(VillagerProfession.NONE.identifier().toString(),info.getStringOr("profession",""));
            assertEquals("minecraft:"+(style.equals("snowy")?"snow":style),info.getStringOr("type",""));
        }
    }
}
