package org.realisticworldgen.client;

import java.util.*;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiPipeline;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import org.realisticworldgen.atlas.MapLabels;
import org.realisticworldgen.atlas.MapRaster;
import org.realisticworldgen.fabric.RealisticWorldgen;

import static org.realisticworldgen.client.ProspectingSites.Site;

/** Confirmed finds belong to the player. Red X marks belong only to the opened Atlas. */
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
    private boolean hoveringChart;
    private List<Site> charts=List.of();
    private int focus=-1;

    private Site revisit;
    private List<Site> snapshot, ordered;

    void revisit(Site site) { revisit=site; snapshot=ordered=null; }

    boolean centerFind(org.realisticworldgen.atlas.MapCamera camera,String dimension,
                       java.util.function.Supplier<List<Site>> current) {
        if(revisit==null) return false;
        if(revisit.ore().isEmpty()||!revisit.dimension().equals(dimension)) {
            revisit(null);
            return false;
        }
        prioritize(current.get());
        if(revisit==null) return false;
        camera.lookAt(revisit.x()+.5,revisit.z()+.5,false);
        return true;
    }

    // Nearby seals compete for space. Give this verified find first place, never a chart X.
    // Rebuild only on a new immutable projection, dropping the preference if it was revoked.
    List<Site> prioritize(List<Site> visible) {
        if(revisit==null) return visible;
        if(snapshot==visible) return ordered;
        int index=visible.indexOf(revisit);
        if(index<0) {
            revisit(null);
            return visible;
        }
        snapshot=visible;
        if(index==0) {
            ordered=visible;
            return visible;
        }
        var copy=new ArrayList<>(visible);
        copy.addFirst(copy.remove(index));
        ordered=List.copyOf(copy);
        return ordered;
    }

    void bind(List<org.realisticworldgen.fabric.AtlasProspects.Mark> marks) {
        clearFrame();
        charts=marks.reversed().stream().map(m->new Site(m.ore(),"minecraft:overworld",m.x(),m.z())).toList();
        focus=-1;
    }

    Site nextChart(String dimension,boolean reverse) {
        if(charts.isEmpty()||!charts.getFirst().dimension().equals(dimension))return null;
        focus=focus<0?(reverse?charts.size()-1:0):Math.floorMod(focus+(reverse?-1:1),charts.size());
        if(mode==Mode.OFF)mode=Mode.ELEMENTS;
        return charts.get(focus);
    }

    boolean hasCharts() {return !charts.isEmpty();}

    Site selectedChart(MapRaster.Camera cam,String dimension) {
        if(focus<0||mode==Mode.OFF)return null;
        var mark=charts.get(focus);
        return mark.dimension().equals(dimension)&&Math.abs(cam.centerX()-mark.x()-.5)<1
                &&Math.abs(cam.centerZ()-mark.z()-.5)<1?mark:null;
    }

    String displayName(Site site) {
        String title=name(site.ore());
        return site!=hover||hoveringChart?Component.translatable("gui.realistic_worldgen.atlas.chart_label",title).getString():title;
    }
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
    // A purchased lead can name its target without pairing it with an untested
    // specimen. As on the order screen, cache the pictures, never the viewer's decision.
    ItemStack picture(String ore,boolean chart,java.util.function.Predicate<ItemStack> hidden) {
        var sample=icons.computeIfAbsent(ore,AtlasMinerals::icon);
        return chart&&hidden.test(sample)?icons.computeIfAbsent("",k->new ItemStack(Items.MAP)):sample;
    }

    void draw(GuiGraphicsExtractor g,Font font,MapRaster.Camera cam,AtlasBook book,String dimension,
              List<MapLabels.Request> labels,double[] player,int resolution) {
        draw(g,font,cam,book,dimension,labels,player,resolution,prioritize(ProspectingSites.entries()));
    }

    // A chart carries its own coordinates and does not need an explored terrain tile.
    void pending(GuiGraphicsExtractor g,Font font,MapRaster.Camera cam,AtlasBook book,String dimension) {
        draw(g,font,cam,book,dimension,new ArrayList<>(),null,book.size(),List.of());
    }

    // Cull by the projected find, then fit the 24px seal and its one-pixel hover lift.
    static AtlasBook.Stamp seat(AtlasBook book,double[] point) {
        if(point[3]<=0) return null;
        int x=book.x()+Math.clamp((int)point[0],12,book.size()-12);
        int y=book.y()+Math.max(13,(int)point[1]-11);
        return book.underCompass(x,y)?null:new AtlasBook.Stamp(x,y);
    }

    // Only stamps painted on this page can obscure a flag. Keep the final position
    // after heading avoidance, crowding and hover lift, not the deposit coordinates.
    record Leader(int left,int end,int row) {}
    record Seal(int left,int top,int finish,boolean chart,Leader line) {}
    private final List<Seal> painted=new ArrayList<>();

    void clearFrame() {
        painted.clear();
        hover=null;
    }

    Seal stamp(int x,int y,int finish,boolean chart,boolean hot) {
        return stamp(x,y,finish,chart,hot,x,0);
    }

    Seal stamp(int x,int y,int finish,boolean chart,boolean hot,int anchor,int row) {
        // The margin line stays at the true column when hover lifts the seal above it.
        var line=anchor==x?null:new Leader(Math.min(anchor,x),Math.max(anchor,x)+1,row);
        var seal=new Seal(x-12,y-12-(hot?1:0),finish,chart,line);
        painted.add(seal);
        return seal;
    }

    AtlasBook.Cover cover(int[] strip) {
        if(painted.isEmpty()) return null;
        return (x,y)->{
            for(var seal:painted) {
                var line=seal.line();
                if(line!=null&&y==line.row()&&x>=line.left()&&x<line.end()) return true;
                int u=x-seal.left(),v=y-seal.top();
                if(u<0||u>=24||v<0||v>=24) continue;
                // The chart X and its offset highlight extend beyond the seal's ink.
                if(seal.chart()&&u>=17&&u<23&&v>=15&&v<23) return true;
                if(strip==null||(strip[v*72+24*seal.finish()+u]>>>24)!=0) return true;
            }
            return false;
        };
    }

    private void draw(GuiGraphicsExtractor g,Font font,MapRaster.Camera cam,AtlasBook book,String dimension,
                      List<MapLabels.Request> labels,double[] player,int resolution,List<Site> found) {
        clearFrame();
        if(mode==Mode.OFF) return;
        int start=labels.size();
        // Prefer verified seals at the same spot unless the user explicitly jumped to a chart.
        for(int i=focus<0?0:-1;i<found.size()+charts.size();i++) {
            boolean chart=i<0||i>=found.size();
            if(i>=found.size()&&i-found.size()==focus)continue;
            var site=i<0?charts.get(focus):chart?charts.get(i-found.size()):found.get(i);
            if(!site.dimension().equals(dimension)) continue;
            var p=WrappedMap.screen(book.size(),cam,site.x()+.5,site.z()+.5);
            var seat=seat(book,p);
            if(seat==null) continue;
            int x=seat.x(),y=seat.y();
            // Test the actual seal centre, including room for the one-pixel hover lift.
            var moved=book.clearHeading(x,y,13,p,player,resolution);
            if(moved!=null) {x=moved.x();y=moved.y();}
            boolean occupied=false;
            for(int j=start;j<labels.size();j++) {
                var old=labels.get(j);
                if(Math.abs(x-old.x())<24&&Math.abs(y-old.y())<24) {occupied=true;break;}
            }
            if(occupied) continue;
            boolean hot=g.mouseX()>=x-12&&g.mouseX()<x+12&&g.mouseY()>=y-12&&g.mouseY()<y+12;
            if(hot) {hover=site;hoveringChart=chart;}
            String text=mark(mode,site.ore());
            int finish=seal(site.ore());
            int edge=hot?0xffa1311c:switch(finish) {
                case 0 -> 0xff283947;
                case 1 -> 0xff175146;
                default -> 0xff643118;
            };
            // Keep the true column visible when the seal slides in from the margin.
            // Never draw a line back across the player arrow.
            int anchor=moved==null?book.x()+(int)p[0]:x;
            var stamp=stamp(x,y,finish,chart,hot,anchor,book.y()+(int)p[1]);
            var line=stamp.line();
            if(line!=null) g.fill(line.left(),line.row(),line.end(),line.row()+1,edge);
            int top=stamp.top();
            g.blit(GuiPipeline.TEXTURED,ORE_SEALS,stamp.left(),top,24*finish,0,24,24,72,24);
            if(text.isEmpty()) {
                var pose=g.pose();
                pose.pushMatrix();
                pose.translate(x-6,top+5);
                pose.scale(.75f,.75f);
                g.item(picture(site.ore(),chart,SampleDisplay::hidden),0,0);
                pose.popMatrix();
            } else {
                g.text(font,AtlasLettering.ink(text),x-AtlasLettering.width(font,text)/2,top+7,edge,false);
            }
            if(chart) {
                g.text(font,AtlasLettering.ink("X"),x+6,top+15,0xffffe3a5,false);
                g.text(font,AtlasLettering.ink("X"),x+5,top+14,0xffa42612,false);
            }
            labels.add(new MapLabels.Request(x,y,hot?displayName(site):"",edge,110,13));
        }
    }
}
