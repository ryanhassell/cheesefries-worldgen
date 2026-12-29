package org.realisticworldgen.client;

import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.GuiPipeline;
import net.minecraft.network.chat.Component;
import org.realisticworldgen.atlas.MapRaster;
import org.realisticworldgen.atlas.Waypoints;
import java.util.ArrayList;
import java.util.BitSet;
import java.util.List;
import org.realisticworldgen.atlas.BookBinding;
import net.minecraft.resources.Identifier;

/** Facing page and binding. All measurements, including hit boxes, use scaled GUI pixels. */
record AtlasBook(int x,int y,int size,int page) {
    private static final int INK=0xff482b20,
            RUST=0xff963a24, FAINT=0xff9e7141, TEAL=0xff235854, CREAM=0xffffe6aa;
    static final int[] KEY={17,1,2,3,4,5,6,7,AtlasInk.PLAINS,8,9,10,11,12,13,14,15,16,18,19,20,21,22,23,24,25,26,27,28,29,30,31,32,33,34,35,36,37,38,39,40};
    private static void sample(GuiGraphicsExtractor g,int id,int x,int y) {
        int u=id<=7?id-1:id<=9?id-8:id<=16?id-10:(id-17)%8;
        int width=id<=7?112:id<=9?64:id<=16?112:id==AtlasInk.PLAINS?48:128;
        var sheet=id<=7?AtlasInk.SYMBOLS:id<=9?AtlasInk.FIELDS:id<=16?AtlasInk.SPECIAL:
                id<=24?AtlasInk.CASCADES:id<=32?AtlasInk.WILDLANDS:id==AtlasInk.PLAINS?AtlasInk.GRASSES:AtlasInk.LANDFORMS;
        g.blit(GuiPipeline.TEXTURED,sheet,x,y,u*16,0,16,16,width,16);
    }
    private int keyY(){return y+(size>245?38:30)+53;}
    private int keySpace(){return foot()-85-keyY()-14;}
    private int keyRows(){return Math.clamp(keySpace()/16,1,11);}
    int pages(){return (KEY.length+keyRows()-1)/keyRows();}
    int firstKey(int index){
        int count=pages();
        return index*(KEY.length/count)+Math.min(index,KEY.length%count);
    }
    private static final String[] COMMANDS={"minus","center","plus","close"};
    private static String tr(String key) {return Component.translatable("gui.realistic_worldgen.atlas."+key).getString();}
    private int left(){return x+size+24;}
    private int middle(){return left()+page/2;}
    private int foot(){return y+size;}
    static AtlasBook fit(int w,int h) {
        int page=Math.clamp(w/5,98,158);
        int size=Math.clamp(Math.min(h-54,w-page-74),64,512);
        return new AtlasBook((w-size-page-24)/2,(h-size)/2,size,page);
    }

    private void rule(GuiGraphicsExtractor g,int v) {
        g.fill(left()+3,v,left()+page-3,v+1,FAINT);
        int a=middle();
        g.fill(a-5,v-1,a+5,v+2,AtlasInk.PAPER);
        g.fill(a-2,v-1,a+2,v+2,RUST);
        g.fill(a-1,v-2,a+1,v+3,RUST);
    }
    private static final Identifier BINDING=Identifier.fromNamespaceAndPath("realistic_worldgen",BookBinding.TEXTURE);
    private static final Identifier TRIM=Identifier.fromNamespaceAndPath("realistic_worldgen","textures/gui/atlas_trim.png");

    void binding(GuiGraphicsExtractor g) {
        int scale=size>=280?2:1;
        int a=x-22,b=y-23,r=left()+page+22,d=foot()+23;
        BookBinding.spread((dx,dy,w,h,u,v,sw,sh)->g.blit(GuiPipeline.TEXTURED,BINDING,
                dx,dy,u,v,w,h,sw,sh,BookBinding.WIDTH,BookBinding.HEIGHT),a,b,x+size+12,r,d,scale);
        g.blit(GuiPipeline.TEXTURED,TRIM,r-47,b-1,32,0,32,32,96,32);
    }
    int radius(){return Math.clamp(size/12,15,28);}
    int compassX(){return x+size-radius()-5;}
    int compassY(){return y+radius()+5;}
    boolean underCompass(int u,int v) {
        return Math.abs(u-compassX())<=radius()&&Math.abs(v-compassY())<=radius();
    }
    record Stamp(int x,int y) {}
    // The player arrow rotates inside an eight-pixel radius. Move an overlapping
    // stamp just clear of it, on the same side of the player as the find.
    Stamp clearHeading(int u,int v,int half,double[] point,double[] player,int resolution) {
        if(player==null||player[3]<=0) return null;
        double scale=size/(double)resolution,px=player[0]*scale,py=player[1]*scale;
        int cx=x+(int)Math.round(px),cy=y+(int)Math.round(py),gap=8+half;
        if(Math.abs(u-cx)>=gap||Math.abs(v-cy)>=gap) return null;
        int dx=point[0]>px?gap:-gap,dy=point[1]>py?gap:-gap;
        int col=Math.clamp(u,x+half,x+size-half),row=Math.clamp(v,y+half,y+size-half);
        // Use the projected positions before rounding so a one-pixel pan cannot
        // reverse the offset. Try the other axis at a page edge or the compass.
        boolean side=Math.abs(point[0]-px)>Math.abs(point[1]-py)+1e-7;
        if(side&&room(cx+dx,row,half)) return new Stamp(cx+dx,row);
        if(room(col,cy+dy,half)) return new Stamp(col,cy+dy);
        if(!side&&room(cx+dx,row,half)) return new Stamp(cx+dx,row);
        if(room(col,cy-dy,half)) return new Stamp(col,cy-dy);
        if(room(cx-dx,row,half)) return new Stamp(cx-dx,row);
        return null;
    }
    private boolean room(int u,int v,int half) {
        return u>=x+half&&u<=x+size-half&&v>=y+half&&v<=y+size-half&&!underCompass(u,v);
    }

    int markerLeft(int u,boolean flag) {return Math.clamp(u-(flag?3:8),x,x+size-16);}
    int markerTop(int v,boolean flag) {return Math.clamp(v-(flag?14:8),y,y+size-16);}

    // Pocket flags use the third wayfinder cell, clamped wholly onto the page.
    // A visible cloth pixel wins over a nearby anchor, in reverse paint order.
    int pinAt(List<Waypoints.Waypoint> pins,String dimension,MapRaster.Camera cam,
              double mouseX,double mouseY,int[] wayfinders) {
        return pinAt(pins,dimension,cam,mouseX,mouseY,wayfinders,null);
    }

    @FunctionalInterface interface Cover {boolean covers(int x,int y);}

    int pinAt(List<Waypoints.Waypoint> pins,String dimension,MapRaster.Camera cam,
              double mouseX,double mouseY,int[] wayfinders,Cover cover) {
        double px=mouseX-x,py=mouseY-y;
        if(!(px>=0&&py>=0&&px<size&&py<size)||underCompass((int)mouseX,(int)mouseY)) return -1;
        if(cover!=null&&cover.covers((int)mouseX,(int)mouseY)) return -1;
        double radius=size*.04,limit=radius*radius;
        record Flag(int index,int left,int top,double distance) {}
        List<Flag> nearby=null;
        int nearest=-1;
        for(int i=pins.size()-1;i>=0;i--) {
            var pin=pins.get(i);
            if(!pin.dimension().equals(dimension)) continue;
            var p=WrappedMap.screen(size,cam,pin.x(),pin.z());
            if(p[3]<=0) continue;
            double dx=p[0]-px,dy=p[1]-py,d=dx*dx+dy*dy;
            // A flag up to two sprite widths beyond the click radius may hide a nearer one.
            if(Math.abs(dx)>radius+32||Math.abs(dy)>radius+32) continue;
            int u=x+(int)p[0],v=y+(int)p[1];
            if(underCompass(u,v)) continue;
            int left=markerLeft(u,true),top=markerTop(v,true);
            int col=(int)mouseX-left,row=(int)mouseY-top;
            if(wayfinders!=null&&col>=0&&col<16&&row>=0&&row<16
                    &&(wayfinders[row*64+32+col]>>>24)!=0) return i;
            if(d<limit||nearest<0&&d==limit) {nearest=i;limit=d;}
            if(nearby==null) nearby=new ArrayList<>(4);
            nearby.add(new Flag(i,left,top,d));
        }
        if(nearest<0||wayfinders==null||cover==null&&nearby.getFirst().index()==nearest) return nearest;

        // On blank paper, clamping can leave the nearest foot behind another
        // flag or seal. Check only the area reachable by a nearby foot plus its sprite.
        int reach=(int)Math.ceil(radius)+16, width=2*reach+1;
        var covered=new BitSet(width*width);
        limit=radius*radius;
        int visible=-1;
        for(var flag:nearby) {
            int sx=flag.left()-(int)mouseX+reach,sy=flag.top()-(int)mouseY+reach;
            boolean exposed=false;
            for(int r=Math.max(0,-sy);r<16&&sy+r<width;r++) {
                for(int c=Math.max(0,-sx);c<16&&sx+c<width;c++) {
                    if((wayfinders[r*64+32+c]>>>24)==0||underCompass(flag.left()+c,flag.top()+r)) continue;
                    int bit=(sy+r)*width+sx+c;
                    if(!exposed&&!covered.get(bit)
                            &&(cover==null||!cover.covers(flag.left()+c,flag.top()+r))) exposed=true;
                    covered.set(bit);
                }
            }
            if(!exposed) continue;
            if(flag.index()==nearest) return nearest;
            if(flag.distance()<limit||visible<0&&flag.distance()==limit) {
                visible=flag.index();
                limit=flag.distance();
            }
        }
        return visible;
    }

    private void compass(GuiGraphicsExtractor g) {
        int diameter=radius()*2;
        g.blit(GuiPipeline.TEXTURED,TRIM,compassX()-radius(),compassY()-radius(),
                0,0,diameter,diameter,32,32,96,32);
    }
    private void button(GuiGraphicsExtractor g,int a,int b,int width,boolean hot) {
        int cap=Math.min(14,(width-1)/2);
        g.blit(GuiPipeline.TEXTURED,TRIM,a,b,65,10,cap,12,cap,12,96,32);
        g.blit(GuiPipeline.TEXTURED,TRIM,a+cap,b,79,10,width-2*cap,12,2,12,96,32);
        g.blit(GuiPipeline.TEXTURED,TRIM,a+width-cap,b,95-cap,10,cap,12,cap,12,96,32);
        if(hot) g.fill(a+1,b+1,a+width-1,b+11,0x45ffc458);
    }

    private void center(GuiGraphicsExtractor g,Font f,String text,int v,int ink) {
        var styled=AtlasLettering.ink(text);
        int w=f.width(styled);
        float scale=Math.min(1f,(page-2f)/Math.max(1,w));
        var pose=g.pose();pose.pushMatrix();pose.translate(middle(),v);
        pose.scale(scale,scale);
        g.text(f,styled,-w/2,0,ink,false);
        pose.popMatrix();
    }
    private int commandX(int i){return switch(i){case 5,4,0->middle()-45;case 1->middle()-28;case 2->middle()+30;default->middle()-26;};}
    private int commandWidth(int i){return switch(i){case 4,5->90;case 1->56;case 3->52;default->15;};}
    private int commandY(int i){return foot()-(i==5?83:i==4?68:i==3?12:27);}
    int command(double u,double v) {
        if(foot()-87-keyY()>=32&&v>=keyY()&&v<keyY()+12&&Math.abs(u-middle())<=44)
            return u<middle()?6:7;
        for(int i=0;i<6;i++) if(u>=commandX(i)&&u<commandX(i)+commandWidth(i)
                &&v>=commandY(i)&&v<commandY(i)+12) return i;
        return -1;
    }

    void notes(GuiGraphicsExtractor g,Font f,String title,String name,String coords,MapRaster.Camera cam,boolean sighting,AtlasMinerals.Mode minerals,boolean labels,int keyPage) {
        int m=middle(),bot=foot();
        compass(g);
        float scale=page>=120?1.75f:1.25f;
        var pose=g.pose();pose.pushMatrix();pose.translate(m,y+3);pose.scale(scale,scale);
        g.text(f,AtlasLettering.ink(title),-AtlasLettering.width(f,title)/2,0,INK,false);
        pose.popMatrix();
        rule(g,y+22);
        int line=keyY()-53;
        if(sighting&&size>245) center(g,f,tr("sighting"),line-12,RUST);
        center(g,f,name,line,sighting?RUST:TEAL);
        center(g,f,coords,line+12,INK);
        int blocks=Integer.highestOneBit(Math.max(1,(int)(cam.span()*(page-16)/size)));
        int bar=(int)Math.round(size*blocks/cam.span());
        int l=m-bar/2,h=line+26;
        g.fill(l,h,l+bar,h+4,INK);
        for(int i=0;i<4;i+=2) g.fill(l+i*bar/4,h+1,l+(i+1)*bar/4,h+3,CREAM);
        center(g,f,Component.translatable("gui.realistic_worldgen.atlas.scale",blocks).getString(),h+7,FAINT);
        int v=line+49;
        rule(g,v);
        int available=bot-91-v;
        if(available>=32) {
            int pageIndex=Math.floorMod(keyPage,pages());
            int first=firstKey(pageIndex),rows=firstKey(pageIndex+1)-first;
            int hot=command(g.mouseX(),g.mouseY());
            for(int i=0;i<2;i++) {
                int left=m+(i==0?-44:29);
                button(g,left,keyY(),15,hot==6+i);
                g.text(f,AtlasLettering.ink(i==0?"<":">"),left+5,keyY()+2,CREAM,false);
            }
            center(g,f,tr("key")+" "+(pageIndex+1)+"/"+pages(),keyY()+2,INK);
            int pitch=Math.min(21,keySpace()/rows);
            for(int i=0;i<rows&&first+i<KEY.length;i++) {
                int top=keyY()+14+i*pitch,id=KEY[first+i];
                sample(g,id,m-40,top);
                String text=tr("key_"+id);
                g.text(f,AtlasLettering.ink(text),m-20,top+5,INK,false);
            }
        }
        if(size>=160) {
            center(g,f,tr("pin"),bot-51,RUST);
            center(g,f,tr("remove"),bot-40,FAINT);
        }
        int hot=command(g.mouseX(),g.mouseY());
        for(int i=0;i<6;i++) {
            int a=commandX(i),b=commandY(i),w=commandWidth(i);
            button(g,a,b,w,hot==i);
            String label=i==5?tr(labels?"labels_on":"labels_off"):i==4?minerals.label():tr(COMMANDS[i]);
            g.text(f,AtlasLettering.ink(label),a+(w-AtlasLettering.width(f,label))/2,b+2,CREAM,false);
        }
    }
}
