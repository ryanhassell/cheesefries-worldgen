package org.realisticworldgen.client;

import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.GuiPipeline;
import net.minecraft.client.gui.components.Button;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import org.realisticworldgen.atlas.MapStyle;

/** The telescope brass and enamel are sliced around the available screen area.
 * Only the interiors stretch. Corners and instrument marks stay at native pitch. */
final class GlobeDesk {
    private static final Identifier FRAME=asset("instruments"),ICONS=asset("astrolabe"),SKY=asset("firmament");
    private static final int IVORY=0xffffe7ab, GOLD=0xffefbf65;
    private static Identifier asset(String name) {
        return Identifier.fromNamespaceAndPath("realistic_worldgen","textures/gui/globe_"+name+".png");
    }

    static MapStyle skyStyle(MapStyle s) {
        if(s.background()!=0xff0d1c29) return s;
        return new MapStyle(s.palette(),0,s.unexplored(),s.grid(),s.coast(),s.edge(),s.river(),s.player(),
                s.spawn(),s.waypoint(),s.others(),s.relief(),s.markerScale(),s.hillshade(),s.coastlines(),s.graticule());
    }

    private static void plate(GuiGraphicsExtractor g,int x,int y,int w,int h,int id) {
        int u=id%2*32,v=id/2*32,b=id<2?12:6;
        for(int j=0;j<3;j++) for(int i=0;i<3;i++) {
            if(id==0&&i==1&&j==1) continue;
            int a=x+(i==0?0:i==1?b:w-b),t=y+(j==0?0:j==1?b:h-b);
            int sw=i==1?32-2*b:b,sh=j==1?32-2*b:b;
            int dx=i==1?w-2*b:b,dy=j==1?h-2*b:b;
            int left=u+(i==0?0:i==1?b:32-b),top=v+(j==0?0:j==1?b:32-b);
            // Repeat etched trim along the rim, leaving no partial corner.
            if(id<2&&(i==1^j==1)) {
                for(int sy=0;sy<dy;sy+=sh) for(int sx=0;sx<dx;sx+=sw)
                    g.blit(GuiPipeline.TEXTURED,FRAME,a+sx,t+sy,left,top,Math.min(dx-sx,sw),Math.min(dy-sy,sh),64,64);
            } else g.blit(GuiPipeline.TEXTURED,FRAME,a,t,left,top,dx,dy,sw,sh,64,64);
        }
    }
    private static void icon(GuiGraphicsExtractor g,int slot,int x,int y) {
        g.blit(GuiPipeline.TEXTURED,ICONS,x,y,slot*16,0,16,16,128,16);
    }
    static void background(GuiGraphicsExtractor g,int width,int height,MapStyle style) {
        if(style.background()!=0xff0d1c29) {g.fill(0,0,width,height,style.background());return;}
        for(int y=0;y<height;y+=64) for(int x=0;x<width;x+=64)
            g.blit(GuiPipeline.TEXTURED,SKY,x,y,0,0,64,64,64,64);
    }

    static void desk(GuiGraphicsExtractor g,Font font,int width,int height,boolean flat) {
        int split=width-164;
        plate(g,2,2,split-4,height-4,0);
        plate(g,split,2,162,height-4,1);
        String title=Component.translatable(flat?"gui.realistic_worldgen.map.flat":"gui.realistic_worldgen.map.globe").getString();
        var pose=g.pose();pose.pushMatrix();pose.translate(split/2,14);pose.scale(1.5f,1.5f);
        g.text(font,AtlasLettering.ink(title),-AtlasLettering.width(font,title)/2,0,GOLD,false);
        pose.popMatrix();
        String tip=Component.translatable(flat?"gui.realistic_worldgen.map.region_subtitle":"gui.realistic_worldgen.map.globe_subtitle").getString();
        if(AtlasLettering.width(font,tip)<split-25)
            g.text(font,AtlasLettering.ink(tip),(split-AtlasLettering.width(font,tip))/2,29,0xff9cd1c1,false);
        String key=Component.translatable("gui.realistic_worldgen.map.navigation").getString();
        int start=split+81-AtlasLettering.width(font,key)/2;
        icon(g,0,start-20,15);
        g.text(font,AtlasLettering.ink(key),start+2,19,IVORY,false);
    }

    static final class Control extends Button {
        private final int slot;
        Control(int x,int y,int width,int height,Component name,int slot,Runnable action) {
            super(x,y,width,height,name,button->action.run(),DEFAULT_NARRATION);
            this.slot=slot;
        }
        @Override protected void extractContents(GuiGraphicsExtractor g) {
            Font font=net.minecraft.client.Minecraft.getInstance().font;
            int x=getX(),y=getY(),w=getWidth(),h=getHeight();
            boolean hot=(isHovered()||isFocused())&&active;
            plate(g,x,y,w,h,hot||!active?3:2);
            String text=getMessage().getString();
            int len=AtlasLettering.width(font,text);
            boolean withIcon=slot>=0;
            int room=w-(withIcon?24:8);
            if(room<20&&withIcon) {
                icon(g,slot,x+(w-16)/2,y+(h-16)/2);
                return;
            }
            float scale=Math.min(1f,(float)room/Math.max(1,len));
            int left=x+(w-Math.round(len*scale)-(withIcon?17:0))/2;
            if(withIcon) {icon(g,slot,left,y+(h-16)/2);left+=17;}
            var pose=g.pose();pose.pushMatrix();
            pose.translate(left,y+Math.round((h-8*scale)/2));pose.scale(scale,scale);
            g.text(font,AtlasLettering.ink(text),0,0,!active?GOLD:hot?0xffffffff:IVORY,false);
            pose.popMatrix();
        }
    }
}
