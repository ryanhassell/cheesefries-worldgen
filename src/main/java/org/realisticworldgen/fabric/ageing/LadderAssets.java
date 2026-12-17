package org.realisticworldgen.fabric.ageing;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;

import java.util.LinkedHashMap;
import java.util.Map;

/** THE FILES OF ONE AGEING LADDER (MU-2). Pure text, like {@link ShapeAssets}: the blockstates, models, item definitions, loot tables
 *  and recipes of every block in an {@link AgeingSet}, in vanilla 26.3's shapes. A model uses its age's block or cut tile: slabs, stairs and
 *  waxed twins have no tile of their own. The slab and stair files are {@link ShapeAssets#files}, one set per (age, waxed) with the cut as base.
 *
 *  <p>Recipes follow vanilla copper: a block from nine ingots and back, cut from four blocks, slab and stairs from the cut, a stonecutter
 *  row for each, and the waxed twin from the block and a honeycomb. Waxed twins cut as the unwaxed do. */
public final class LadderAssets {
    private LadderAssets() {}
    private static JsonObject o() {return new JsonObject();}
    private static JsonArray arr(String... s) {var a=new JsonArray();for(String x:s) a.add(x);return a;}
    private static JsonObject result(String id,int count) {var r=o();if(count!=1) r.addProperty("count",count);r.addProperty("id",id);return r;}
    private static JsonObject modelRef(String id) {var m=o();m.addProperty("model",id);return m;}

    /** The id a model texture or an item names: {@code ns:block/path}. */
    private static String blockId(String ns,String name) {return ns+":block/"+name;}

    /** The tile an entry's model draws: the unwaxed block or cut of its age. Slabs and stairs use the cut tile. */
    public static String tileName(AgeingMetal<?> metal,int stage,AgeShape shape) {
        return metal.blockName(stage,shape==AgeShape.BLOCK?AgeShape.BLOCK:AgeShape.CUT,false);
    }

    /** The English names, like vanilla's "Waxed Exposed Cut Copper Slab": {@code [Waxed ][age ]Bronze Block / Cut Bronze [Slab|Stairs]}. */
    public static String displayName(AgeingMetal<?> metal,int stage,AgeShape shape,boolean waxed,String[] ageWords) {
        String metalWord=Character.toUpperCase(metal.name().charAt(0))+metal.name().substring(1);
        String core=switch(shape) {
            case BLOCK->metalWord+" Block";case CUT->"Cut "+metalWord;case SLAB->"Cut "+metalWord+" Slab";case STAIRS->"Cut "+metalWord+" Stairs";
        };
        return (waxed?"Waxed ":"")+(ageWords[stage].isEmpty()?"":ageWords[stage]+" ")+core;
    }

    /** @param ns       the namespace of every file
     *  @param ingot    the metal's ingot id for the block recipes, or null for none (only the fresh block is crafted from ingots)
     *  @param honeycomb the wax item, {@code minecraft:honeycomb} */
    public static Map<String,JsonObject> files(AgeingSet<?> set,String ns,String ingot,String honeycomb) {
        var out=new LinkedHashMap<String,JsonObject>();
        var metal=set.metal();
        String a="assets/"+ns+"/",d="data/"+ns+"/";
        for(var e:set.entries()) {
            String n=e.name();
            if(e.shape().full()) {
                var state=o();var v=o();v.add("",modelRef(blockId(ns,n)));state.add("variants",v);
                out.put(a+"blockstates/"+n+".json",state);
                var model=o();model.addProperty("parent","minecraft:block/cube_all");var t=o();
                t.addProperty("all",blockId(ns,tileName(metal,e.stage(),e.shape())));model.add("textures",t);
                out.put(a+"models/block/"+n+".json",model);
                var item=o();var im=o();im.addProperty("type","minecraft:model");im.addProperty("model",blockId(ns,n));item.add("model",im);
                out.put(a+"items/"+n+".json",item);
                out.put(d+"loot_table/blocks/"+n+".json",simpleLoot(ns,n));
            }
        }
        for(int s=0;s<metal.stageCount();s++) for(boolean waxed:new boolean[]{false,true}) {
            String block=metal.blockName(s,AgeShape.BLOCK,waxed),cut=metal.blockName(s,AgeShape.CUT,waxed);
            String tile=blockId(ns,tileName(metal,s,AgeShape.CUT));
            out.putAll(ShapeAssets.files(ns,cut,tile,false,blockId(ns,cut)));
            out.put(d+"recipe/"+cut+".json",shaped(arr("##","##"),ns+":"+block,ns+":"+cut,4,cut));
            out.put(d+"recipe/"+cut+"_from_"+block+"_stonecutting.json",stonecutting(ns+":"+block,ns+":"+cut,4));
            out.put(d+"recipe/"+cut+"_slab_from_"+block+"_stonecutting.json",stonecutting(ns+":"+block,ns+":"+cut+"_slab",8));
            out.put(d+"recipe/"+cut+"_stairs_from_"+block+"_stonecutting.json",stonecutting(ns+":"+block,ns+":"+cut+"_stairs",4));
        }
        for(var e:set.entries()) if(!e.waxed()) {
            String unwaxed=e.name(),waxedName=metal.blockName(e.stage(),e.shape(),true);
            var r=o();r.addProperty("type","minecraft:crafting_shapeless");r.addProperty("category","building");
            r.addProperty("group",waxedName);r.add("ingredients",arr(ns+":"+unwaxed,honeycomb));r.add("result",result(ns+":"+waxedName,1));
            out.put(d+"recipe/"+waxedName+"_from_honeycomb.json",r);
        }
        if(ingot!=null) {
            String block=metal.blockName(0,AgeShape.BLOCK,false);
            out.put(d+"recipe/"+block+".json",shaped(arr("###","###","###"),ingot,ns+":"+block,1,null));
            var back=o();back.addProperty("type","minecraft:crafting_shapeless");back.addProperty("category","misc");
            back.add("ingredients",arr(ns+":"+block));back.add("result",result(ingot,9));
            out.put(d+"recipe/"+ingot.substring(ingot.indexOf(':')+1)+"_from_"+block+".json",back);
        }
        return out;
    }

    /** The tag listing every block of the ladder, for mining. */
    public static JsonObject tag(AgeingSet<?> set,String ns) {
        var t=o();t.addProperty("replace",false);var v=new JsonArray();
        for(var e:set.entries()) v.add(ns+":"+e.name());
        t.add("values",v);return t;
    }

    private static JsonObject shaped(JsonArray pattern,String ingredient,String result,int count,String group) {
        var r=o();r.addProperty("type","minecraft:crafting_shaped");r.addProperty("category","building");
        if(group!=null) r.addProperty("group",group);
        var key=o();key.addProperty("#",ingredient);r.add("key",key);r.add("pattern",pattern);r.add("result",result(result,count));return r;
    }
    private static JsonObject stonecutting(String ingredient,String result,int count) {
        var r=o();r.addProperty("type","minecraft:stonecutting");r.addProperty("ingredient",ingredient);r.add("result",result(result,count));return r;
    }
    private static JsonObject simpleLoot(String ns,String name) {
        var t=o();t.addProperty("type","minecraft:block");
        var pool=o();var cond=o();cond.addProperty("type","minecraft:survives_explosion");pool.add("condition",cond);
        var e=o();e.addProperty("type","minecraft:item");e.addProperty("name",ns+":"+name);var es=new JsonArray();es.add(e);pool.add("entries",es);
        pool.addProperty("rolls",1);var pools=new JsonArray();pools.add(pool);t.add("pools",pools);
        t.addProperty("random_sequence",ns+":blocks/"+name);return t;
    }
}
