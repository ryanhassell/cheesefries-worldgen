package org.realisticworldgen.fabric.ageing;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;

import java.util.LinkedHashMap;
import java.util.Map;

/** THE FILES OF A SLAB, STAIRS AND WALL (MU-1). Pure text: the blockstates, models, item definitions, loot tables and recipes a
 *  shape set needs, in the shapes vanilla 26.3 uses (a test compares them with vanilla's own cut copper and cobblestone files).
 *  A slab, stairs or wall needs no new tile: every model points at the base block's tile.
 *
 *  <p>A card that registers a {@link ShapeSet} writes these files with {@link #files} (path relative to the resource root).
 *  Walls are for stone sets only. */
public final class ShapeAssets {
    private ShapeAssets() {}

    private static JsonObject o() {return new JsonObject();}
    private static JsonObject model(String id) {var m=o();m.addProperty("model",id);return m;}
    private static JsonObject sidedModel(String parent,String texture,String... keys) {
        var m=o();m.addProperty("parent",parent);var t=o();for(String k:keys) t.addProperty(k,texture);m.add("textures",t);return m;
    }
    private static JsonObject itemDef(String modelId) {var d=o();var m=o();m.addProperty("type","minecraft:model");m.addProperty("model",modelId);d.add("model",m);return d;}
    private static JsonArray arr(String... s) {var a=new JsonArray();for(String x:s) a.add(x);return a;}
    private static JsonObject result(String id,int count) {var r=o();if(count!=1) r.addProperty("count",count);r.addProperty("id",id);return r;}

    /** @param ns       the namespace of the files, ids and recipes
     *  @param base     the base block's name, for example {@code polished_jaspilite}
     *  @param texture  the base block's tile, for example {@code realistic_worldgen:block/polished_jaspilite}
     *  @param wall     whether the set has a wall
     *  @param baseModel the model the double slab uses: the base block's own model id */
    public static Map<String,JsonObject> files(String ns,String base,String texture,boolean wall,String baseModel) {
        var out=new LinkedHashMap<String,JsonObject>();
        String slab=base+"_slab",stairs=base+"_stairs",wallName=base+"_wall";
        String a="assets/"+ns+"/",d="data/"+ns+"/";

        var slabState=o();var sv=o();
        sv.add("type=bottom",model(ns+":block/"+slab));sv.add("type=double",model(baseModel));sv.add("type=top",model(ns+":block/"+slab+"_top"));
        slabState.add("variants",sv);
        out.put(a+"blockstates/"+slab+".json",slabState);
        out.put(a+"models/block/"+slab+".json",sidedModel("minecraft:block/slab",texture,"bottom","side","top"));
        out.put(a+"models/block/"+slab+"_top.json",sidedModel("minecraft:block/slab_top",texture,"bottom","side","top"));
        out.put(a+"items/"+slab+".json",itemDef(ns+":block/"+slab));

        var stairState=o();var tv=o();
        String[] facings={"east","south","west","north"};
        for(int f=0;f<4;f++) for(String half:new String[]{"bottom","top"}) for(String shape:new String[]{"inner_left","inner_right","outer_left","outer_right","straight"}) {
            boolean left=shape.endsWith("_left"),right=shape.endsWith("_right"),top=half.equals("top");
            int y=f*90;
            if(top?right:left) y+= top?90:-90;
            y=((y%360)+360)%360;
            int x=top?180:0;
            String kind=shape.startsWith("inner")?"_inner":shape.startsWith("outer")?"_outer":"";
            var v=model(ns+":block/"+stairs+kind);
            if(x!=0||y!=0) v.addProperty("uvlock",true);
            if(x!=0) v.addProperty("x",x);
            if(y!=0) v.addProperty("y",y);
            tv.add("facing="+facings[f]+",half="+half+",shape="+shape,v);
        }
        stairState.add("variants",tv);
        out.put(a+"blockstates/"+stairs+".json",stairState);
        out.put(a+"models/block/"+stairs+".json",sidedModel("minecraft:block/stairs",texture,"bottom","side","top"));
        out.put(a+"models/block/"+stairs+"_inner.json",sidedModel("minecraft:block/inner_stairs",texture,"bottom","side","top"));
        out.put(a+"models/block/"+stairs+"_outer.json",sidedModel("minecraft:block/outer_stairs",texture,"bottom","side","top"));
        out.put(a+"items/"+stairs+".json",itemDef(ns+":block/"+stairs));

        out.put(d+"loot_table/blocks/"+slab+".json",slabLoot(ns,slab));
        out.put(d+"loot_table/blocks/"+stairs+".json",simpleLoot(ns,stairs));
        out.put(d+"recipe/"+slab+".json",shaped(arr("###"),ns+":"+base,ns+":"+slab,6));
        out.put(d+"recipe/"+stairs+".json",shaped(arr("#  ","## ","###"),ns+":"+base,ns+":"+stairs,4));
        out.put(d+"recipe/"+slab+"_from_"+base+"_stonecutting.json",stonecutting(ns+":"+base,ns+":"+slab,2));
        out.put(d+"recipe/"+stairs+"_from_"+base+"_stonecutting.json",stonecutting(ns+":"+base,ns+":"+stairs,1));

        if(wall) {
            var parts=new JsonArray();
            parts.add(part(model(ns+":block/"+wallName+"_post"),"up","true"));
            String[] dirs={"north","east","south","west"};
            for(String h:new String[]{"low","tall"}) for(int i=0;i<4;i++) {
                var m=model(ns+":block/"+wallName+(h.equals("low")?"_side":"_side_tall"));
                m.addProperty("uvlock",true);if(i>0) m.addProperty("y",i*90);
                parts.add(part(m,dirs[i],h));
            }
            var wallState=o();wallState.add("multipart",parts);
            out.put(a+"blockstates/"+wallName+".json",wallState);
            out.put(a+"models/block/"+wallName+"_post.json",sidedModel("minecraft:block/template_wall_post",texture,"wall"));
            out.put(a+"models/block/"+wallName+"_side.json",sidedModel("minecraft:block/template_wall_side",texture,"wall"));
            out.put(a+"models/block/"+wallName+"_side_tall.json",sidedModel("minecraft:block/template_wall_side_tall",texture,"wall"));
            out.put(a+"models/block/"+wallName+"_inventory.json",sidedModel("minecraft:block/wall_inventory",texture,"wall"));
            out.put(a+"items/"+wallName+".json",itemDef(ns+":block/"+wallName+"_inventory"));
            out.put(d+"loot_table/blocks/"+wallName+".json",simpleLoot(ns,wallName));
            out.put(d+"recipe/"+wallName+".json",shaped(arr("###","###"),ns+":"+base,ns+":"+wallName,6));
            out.put(d+"recipe/"+wallName+"_from_"+base+"_stonecutting.json",stonecutting(ns+":"+base,ns+":"+wallName,1));
        }
        return out;
    }

    private static JsonObject part(JsonObject apply,String key,String value) {
        var p=o();p.add("apply",apply);var w=o();w.addProperty(key,value);p.add("when",w);return p;
    }
    private static JsonObject shaped(JsonArray pattern,String ingredient,String result,int count) {
        var r=o();r.addProperty("type","minecraft:crafting_shaped");r.addProperty("category","building");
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
    private static JsonObject slabLoot(String ns,String name) {
        var t=o();t.addProperty("type","minecraft:block");
        var setCount=o();setCount.addProperty("type","minecraft:set_count");
        var cond=o();cond.addProperty("type","minecraft:match_block");cond.addProperty("blocks",ns+":"+name);
        var st=o();st.addProperty("type","double");cond.add("state",st);setCount.add("condition",cond);setCount.addProperty("count",2);
        var decay=o();decay.addProperty("type","minecraft:explosion_decay");
        var mods=new JsonArray();mods.add(setCount);mods.add(decay);
        var e=o();e.addProperty("type","minecraft:item");e.add("modifier",mods);e.addProperty("name",ns+":"+name);
        var es=new JsonArray();es.add(e);var pool=o();pool.add("entries",es);pool.addProperty("rolls",1);
        var pools=new JsonArray();pools.add(pool);t.add("pools",pools);
        t.addProperty("random_sequence",ns+":blocks/"+name);return t;
    }
}
