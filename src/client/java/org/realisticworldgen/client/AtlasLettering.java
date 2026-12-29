package org.realisticworldgen.client;

import java.util.*;
import java.util.function.ToIntFunction;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.GuiPipeline;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.FontDescription;
import net.minecraft.resources.Identifier;
import org.realisticworldgen.atlas.MapLabels;
import org.realisticworldgen.atlas.Waypoints;
import org.realisticworldgen.fabric.RealisticWorldgen;

/** A private name describes a regional feature. Its representative survey point
 * may move as more ground is visited, so never store the label's screen position. */
final class AtlasLettering {
    private static final FontDescription FACE=new FontDescription.Resource(
            Identifier.fromNamespaceAndPath(RealisticWorldgen.ID,"folio"));
    private static final Identifier SCROLLS=Identifier.fromNamespaceAndPath(RealisticWorldgen.ID,"textures/gui/atlas_labels.png");
    static final int LAND=0xff5a301c,WATER=0xff174e57,PIN=0xff932c1b;
    // Client thread only. A warm reopen can reuse widths for still-live names,
    // without keeping any text, survey, marker positions or hit boxes alive.
    static final class Widths {
        private final Map<String,Integer> measured=new WeakHashMap<>();
        private Object font;
        private boolean uniform,japanese;

        void clear() {measured.clear();font=null;}

        ToIntFunction<String> forFont(Object font,boolean uniform,boolean japanese,ToIntFunction<String> measure) {
            if(this.font!=font||this.uniform!=uniform||this.japanese!=japanese) {
                clear();
                this.font=font;
                this.uniform=uniform;
                this.japanese=japanese;
            }
            return text->{
                Integer known=measured.get(text);
                if(known!=null) return known;
                int width=measure.applyAsInt(text);
                if(measured.size()>=2*Waypoints.MAX) measured.clear();
                measured.put(text,width);
                return width;
            };
        }
    }
    static final Widths WIDTHS=new Widths();

    private record Hit(int x,int y,int width,AtlasPlaces.Place place) {
        boolean inside(double u,double v) {return u>=x&&v>=y&&u<x+width&&v<y+14;}
    }
    private final List<Hit> hits=new ArrayList<>();
    private final Map<String,AtlasPlaces.Place> drawn=new HashMap<>();
    private final Map<String,String> aliases=new HashMap<>();
    private final WaypointFile file;
    private final String dimension;
    private AtlasPlaces.Place editing;
    EditBox input;
    private Component error;
    private int boxX,boxY,boxWidth;

    AtlasLettering(WaypointFile source,String dimension) {
        file=source.landmarkNames();
        this.dimension=dimension;
        refresh();
    }
    private static String id(String set,int x,int z) {return set+"|"+x+"|"+z;}
    private String set(AtlasPlaces.Place place) {return dimension+"/atlas/"+place.type();}
    private void refresh() {
        aliases.clear();
        for(var row:file.points()) aliases.put(id(row.dimension(),row.x(),row.z()),row.name());
    }
    String label(AtlasPlaces.Place place) {
        return aliases.getOrDefault(id(set(place),place.col(),place.row()),place.text());
    }
    static Component ink(String value) {return Component.literal(value).withStyle(s->s.withFont(FACE));}
    static int width(Font f,String s) {return f.width(ink(s));}
    void clear() {hits.clear();drawn.clear();}
    void register(String label,AtlasPlaces.Place place) {drawn.put(label,place);}

    void render(GuiGraphicsExtractor g,Font f,AtlasBook book,List<MapLabels.Request> labels,
                boolean uniform,boolean japanese) {
        var scroll=WIDTHS.forFont(f,uniform,japanese,s->width(f,s)+20);
        int inset=Math.max(5,book.size()/17);
        var bounds=new MapLabels.Bounds(book.x()+inset,book.y()+inset,book.size()-2*inset,book.size()-2*inset);
        for(var label:MapLabels.place(labels,bounds,scroll)) {
            int x=label.x(),y=label.y()-2,w=scroll.applyAsInt(label.text());
            int v=label.color()==WATER?14:label.color()==LAND?0:28;
            g.blit(GuiPipeline.TEXTURED,SCROLLS,x,y,0,v,9,14,40,42);
            g.blit(GuiPipeline.TEXTURED,SCROLLS,x+9,y,19,v,w-18,14,2,14,40,42);
            g.blit(GuiPipeline.TEXTURED,SCROLLS,x+w-9,y,31,v,9,14,40,42);
            boolean hover=false;
            var place=drawn.get(label.text());
            if(place!=null&&(v==0||v==14)) {
                var hit=new Hit(x,y,w,place);
                hits.add(hit);
                hover=hit.inside(g.mouseX(),g.mouseY());
            }
            if(hover&&input==null) g.setTooltipForNextFrame(Component.translatable("gui.realistic_worldgen.atlas.rename"),g.mouseX(),g.mouseY());
            g.text(f,ink(label.text()),x+10,y+3,hover?0xff983219:label.color(),false);
        }
    }
    boolean begin(MouseButtonEvent event,Font f,AtlasBook book) {
        for(var hit:hits) if(hit.inside(event.x(),event.y())) {
            editing=hit.place;error=null;
            boxWidth=Math.min(220,book.size()-8);
            boxX=book.x()+(book.size()-boxWidth)/2;
            boxY=book.y()+book.size()/2-27;
            input=new EditBox(f,boxX+6,boxY+16,boxWidth-12,16,Component.translatable("gui.realistic_worldgen.atlas.rename"));
            input.setMaxLength(Waypoints.MAX_NAME);
            input.setValue(label(editing));
            input.setFocused(true);
            input.setHighlightPos(0);
            return true;
        }
        return false;
    }
    void editor(GuiGraphicsExtractor g,Font f) {
        if(input==null) return;
        g.fill(boxX-2,boxY-2,boxX+boxWidth+2,boxY+56,0xff4a281a);
        g.fill(boxX,boxY,boxX+boxWidth,boxY+54,0xffffe0a1);
        g.text(f,ink(Component.translatable("gui.realistic_worldgen.atlas.rename").getString()),boxX+6,boxY+4,LAND,false);
        input.extractRenderState(g);
        var hint=error==null?Component.translatable("gui.realistic_worldgen.atlas.save"):error;
        int yy=boxY+35;
        for(var line:f.split(hint,boxWidth-10)) {g.text(f,line,boxX+5,yy,LAND,false);yy+=9;}
    }
    void cancel() {input=null;editing=null;}
    void save() {
        String name=input.getValue().replace(';',' ').strip();
        String group=set(editing);
        int x=editing.col(),z=editing.row();
        var rows=file.points();
        if(file.writable()) {
            rows.removeIf(row->row.dimension().equals(group)&&row.x()==x&&row.z()==z);
            if(!name.isEmpty()&&!name.equals(editing.text())) {
                if(rows.size()>=Waypoints.MAX) {error=Component.translatable("gui.realistic_worldgen.atlas.full");return;}
                rows.add(new Waypoints.Waypoint(name,group,x,z,LAND));
            }
            if(file.save()) {refresh();cancel();return;}
        }
        error=Component.translatable("gui.realistic_worldgen.atlas.failed");
    }
}
