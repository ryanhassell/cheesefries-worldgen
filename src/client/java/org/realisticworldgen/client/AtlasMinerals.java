package org.realisticworldgen.client;

import java.util.*;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiPipeline;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import net.minecraft.world.item.ItemStack;
import org.realisticworldgen.atlas.MapLabels;
import org.realisticworldgen.atlas.MapRaster;
import org.realisticworldgen.fabric.RealisticWorldgen;

import static org.realisticworldgen.client.ProspectingSites.Site;

/** Only player-verified outcrops. An unexamined lead never enters this layer. */
final class AtlasMinerals {
    enum Mode {
        ELEMENTS, ICONS, OFF;
        Mode next(){return switch(this){case ELEMENTS->ICONS;case ICONS->OFF;case OFF->ELEMENTS;};}
        String label(){return Component.translatable("gui.realistic_worldgen.atlas."+name().toLowerCase(Locale.ROOT)).getString();}
    }
    private static final Identifier ORE_SEALS=Identifier.fromNamespaceAndPath(RealisticWorldgen.ID,
            "textures/gui/atlas_oreseals.png");
    static int seal(String ore) {
        return switch(ore) {
            case "","iron","silver","platinum","tin","lead","zinc","lignite","anthracite","coal" -> 0;
            case "copper","uranium","emerald","diamond","lapis" -> 1;
            default -> 2;
        };
    }
    private final Map<String,ItemStack> icons=new HashMap<>();
    Mode mode=Mode.ELEMENTS;
    Site hover;
    static String symbol(String ore) {
        return switch(ore) {
            case "iron" -> "Fe";
            case "copper" -> "Cu";
            case "gold" -> "Au";
            case "silver" -> "Ag";
            case "tin" -> "Sn";
            case "lead" -> "Pb";
            case "zinc" -> "Zn";
            case "uranium" -> "U";
            case "platinum" -> "Pt";
            default -> "";
        };
    }

    // Both modes use the same neutral stamp. Empty text would select the item renderer.
    static String mark(Mode mode,String ore) {
        if(ore.isEmpty()) return "?";
        return mode==Mode.ELEMENTS?symbol(ore):"";
    }

    static String name(String ore) {
        if(ore.isEmpty()) return Component.translatableWithFallback("gui.realistic_worldgen.atlas.untested","Untested find").getString();
        String key="map.realistic_worldgen.prospector."+ore;
        String label=Component.translatable(key).getString();
        return label.equals(key)?org.realisticworldgen.atlas.PlaceDescription.pretty(ore):label;
    }
    private static ItemStack icon(String ore) {
        String id=switch(ore) {
            case "lignite","anthracite","coal" -> "minecraft:coal";
            case "emerald","diamond","redstone" -> "minecraft:"+ore;
            case "lapis" -> "minecraft:lapis_lazuli";
            case "iron","gold","copper" -> "minecraft:raw_"+ore;
            default -> RealisticWorldgen.ID+":"+(symbol(ore).isEmpty()?"":"raw_")+ore;
        };
        var item=BuiltInRegistries.ITEM.getValue(Identifier.parse(id));
        return item==null?ItemStack.EMPTY:new ItemStack(item);
    }
    void draw(GuiGraphicsExtractor g,Font font,MapRaster.Camera cam,AtlasBook book,String dimension,
              List<MapLabels.Request> labels,double[] player,int resolution) {
        hover=null;
        if(mode==Mode.OFF) return;
        int start=labels.size();
        for(var site:ProspectingSites.entries()) {
            if(!site.dimension().equals(dimension)) continue;
            var p=WrappedMap.screen(book.size(),cam,site.x()+.5,site.z()+.5);
            if(p[3]<=0) continue;
            int x=book.x()+(int)p[0],y=book.y()+(int)p[1];
            // Seat the tip on the find. A pin too close to the head of the
            // page stays inside it. Keep the tip clear of the player arrow.
            int siteY=y;
            y=Math.max(book.y()+12,y-11);
            if(book.underCompass(x,y)||x<book.x()+12||x>book.x()+book.size()-12) continue;
            if(player!=null&&player[3]>0&&Math.abs(p[0]-player[0]*book.size()/resolution)<16
                    &&Math.abs(p[1]-player[1]*book.size()/resolution)<16) {
                int clear=siteY-book.y()>38?-1:1;
                y=Math.clamp(siteY+clear*26,book.y()+12,book.y()+book.size()-12);
            }
            boolean occupied=false;
            for(int i=start;i<labels.size();i++) {
                var old=labels.get(i);
                if(Math.abs(x-old.x())<24&&Math.abs(y-old.y())<24) {occupied=true;break;}
            }
            if(occupied) continue;
            boolean hot=Math.abs(g.mouseX()-x)<=11&&Math.abs(g.mouseY()-y)<=12;
            if(hot) hover=site;
            String text=mark(mode,site.ore());
            int finish=seal(site.ore());
            int edge=hot?0xffa1311c:switch(finish) {
                case 0 -> 0xff283947;
                case 1 -> 0xff175146;
                default -> 0xff643118;
            };
            int top=y-12-(hot?1:0);
            g.blit(GuiPipeline.TEXTURED,ORE_SEALS,x-12,top,24*finish,0,24,24,72,24);
            if(text.isEmpty()) {
                var pose=g.pose();
                pose.pushMatrix();
                pose.translate(x-6,top+5);
                pose.scale(.75f,.75f);
                g.item(icons.computeIfAbsent(site.ore(),AtlasMinerals::icon),0,0);
                pose.popMatrix();
            } else {
                g.text(font,AtlasLettering.ink(text),x-AtlasLettering.width(font,text)/2,top+7,edge,false);
            }
            labels.add(new MapLabels.Request(x,y,hot?name(site.ore()):"",edge,110,13));
        }
    }
}
