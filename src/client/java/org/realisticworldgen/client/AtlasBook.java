package org.realisticworldgen.client;

import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.GuiPipeline;
import net.minecraft.network.chat.Component;
import org.realisticworldgen.atlas.MapRaster;
import org.realisticworldgen.atlas.BookBinding;
import net.minecraft.resources.Identifier;

/** Facing page and binding. All measurements, including hit boxes, use scaled GUI pixels. */
record AtlasBook(int x,int y,int size,int page) {
    private static final int INK=0xff482b20,
            RUST=0xff963a24, FAINT=0xff9e7141, TEAL=0xff235854, CREAM=0xffffe6aa;
    private static final String[] SYMBOL_NAMES={"peaks","hills","taiga","woods","wetlands","dunes","water"};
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
        for(int i=0;i<6;i++) if(u>=commandX(i)&&u<commandX(i)+commandWidth(i)
                &&v>=commandY(i)&&v<commandY(i)+12) return i;
        return -1;
    }

    void notes(GuiGraphicsExtractor g,Font f,String title,String name,String coords,MapRaster.Camera cam,boolean sighting,AtlasMinerals.Mode minerals,boolean labels) {
        int m=middle(),bot=foot();
        compass(g);
        float scale=page>=120?1.75f:1.25f;
        var pose=g.pose();pose.pushMatrix();pose.translate(m,y+3);pose.scale(scale,scale);
        g.text(f,AtlasLettering.ink(title),-AtlasLettering.width(f,title)/2,0,INK,false);
        pose.popMatrix();
        rule(g,y+22);
        int line=y+(size>245?40:30);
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
        if(available>=58) {
            boolean full=available>=184;
            int rows=full?10:Math.min(7,available/14);
            int row=Math.min(22,available/rows);
            int offset=(available-row*rows)/2;
            for(int i=0;i<rows;i++) {
                int top=v+5+i*row+offset;
                g.blit(GuiPipeline.TEXTURED,i<7?AtlasInk.SYMBOLS:AtlasInk.SPECIAL,m-37,top,16*(i%7),0,16,16,112,16);
                String key=i<7?SYMBOL_NAMES[i]:i==7?"volcano":i==8?"springs":"oasis";
                g.text(f,AtlasLettering.ink(tr(key)),m-15,top+5,INK,false);
            }
        } else if(available>=30) {
            for(int i=0;i<7;i++) {
                g.blit(GuiPipeline.TEXTURED,AtlasInk.SYMBOLS,m-36+19*(i%4)+(i>=4?9:0),v+4+i/4*16,16*i,0,16,16,112,16);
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
