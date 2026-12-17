package org.realisticworldgen.client;

import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.*;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.gui.screens.options.controls.KeyBindsScreen;
import net.minecraft.network.chat.Component;
import org.realisticworldgen.atlas.MapStyle;
import java.util.*;
import java.util.function.*;

/** Every map preference in one place, each with a tooltip. Changes apply immediately and are saved on Done. */
public final class PlanetMapSettingsScreen extends Screen {
    private final Screen parent;
    private final MapPreferences preferences;
    private final Runnable changed;
    /** Named ground colours for unexplored terrain; any other hex value can be set in the file. */
    private static final int[] UNEXPLORED={0,0xff344754,0xffc9d3d8,0xff000000,0xff4a3d5c};
    private static final String[] UNEXPLORED_NAMES={"palette","slate","fog","black","dusk"};
    PlanetMapSettingsScreen(Screen parent,MapPreferences preferences,Runnable changed) {
        super(Component.translatable("gui.realistic_worldgen.map_settings"));this.parent=parent;this.preferences=preferences;this.changed=changed;
    }
    @Override protected void init() {
        int left=width/2-155,right=width/2+5,y=28;
        slider(left,y,"UI scale",.5,2,preferences.uiScale,v->preferences.uiScale=v,"ui_scale");
        toggle(right,y,"Palette",()->preferences.style.palette().name().toLowerCase(Locale.ROOT).replace('_',' '),()->{
            var p=MapStyle.Palette.values()[(preferences.style.palette().ordinal()+1)%MapStyle.Palette.values().length];
            var old=preferences.style;preferences.style=MapStyle.defaults(p).withRelief(old.relief()).withMarkerScale(old.markerScale()).withOverlays(old.hillshade(),old.coastlines(),old.graticule());
        },"palette");y+=22;
        slider(left,y,"Relief exaggeration",0,4,preferences.style.relief(),v->preferences.style=preferences.style.withRelief(v),"relief");
        toggle(right,y,"Unexplored colour",this::unexploredName,this::cycleUnexplored,"unexplored");y+=22;
        slider(left,y,"Rotation sensitivity",.1,3,preferences.sensitivity,v->preferences.sensitivity=v,"sensitivity");
        slider(right,y,"Marker size",.5,3,preferences.style.markerScale(),v->preferences.style=preferences.style.withMarkerScale(v),"marker_scale");y+=22;
        slider(left,y,"Zoom sensitivity",.25,3,preferences.zoomSensitivity,v->preferences.zoomSensitivity=v,"zoom_sensitivity");
        toggle(right,y,"Labels",()->onOff(preferences.labels),()->preferences.labels=!preferences.labels,"labels");y+=22;
        toggle(left,y,"Animations",()->onOff(preferences.animations),()->preferences.animations=!preferences.animations,"animations");
        toggle(right,y,"Follow reduced motion",()->onOff(preferences.followAccessibility),()->preferences.followAccessibility=!preferences.followAccessibility,"follow_accessibility");y+=22;
        toggle(left,y,"Hillshade",()->onOff(preferences.style.hillshade()),()->{var s=preferences.style;preferences.style=s.withOverlays(!s.hillshade(),s.coastlines(),s.graticule());},"hillshade");
        toggle(right,y,"Coastlines",()->onOff(preferences.style.coastlines()),()->{var s=preferences.style;preferences.style=s.withOverlays(s.hillshade(),!s.coastlines(),s.graticule());},"coastlines");y+=22;
        toggle(left,y,"Show player",()->onOff(preferences.showPlayer),()->preferences.showPlayer=!preferences.showPlayer,"show_player");
        toggle(right,y,"Show spawn",()->onOff(preferences.showSpawn),()->preferences.showSpawn=!preferences.showSpawn,"show_spawn");y+=22;
        toggle(left,y,"Waypoints",()->onOff(preferences.showWaypoints),()->preferences.showWaypoints=!preferences.showWaypoints,"show_waypoints");
        toggle(right,y,"Other players",()->onOff(preferences.showOthers),()->preferences.showOthers=!preferences.showOthers,"show_others");y+=22;
        toggle(left,y,"Controller",()->onOff(preferences.controller),()->preferences.controller=!preferences.controller,"controller");
        toggle(right,y,"Legend",()->onOff(preferences.legend),()->preferences.legend=!preferences.legend,"legend");y+=22;
        // R476: the grid is off by default. Anyone who navigates by it puts it back here.
        toggle(left,y,"Grid",()->onOff(preferences.style.graticule()),()->{var s=preferences.style;preferences.style=s.withOverlays(s.hillshade(),s.coastlines(),!s.graticule());},"graticule");
        addRenderableWidget(Button.builder(Component.literal("Map key: ").append(PlanetClient.mapKey.getTranslatedKeyMessage()),b->minecraft.gui.setScreen(new KeyBindsScreen(this,minecraft.options)))
                .bounds(width/2-155,height-26,100,20).tooltip(Tooltip.create(Component.translatable("gui.realistic_worldgen.map_settings.tooltip.key"))).build());
        addRenderableWidget(Button.builder(Component.literal("Reset defaults"),b->{
            preferences.style=MapStyle.defaults();preferences.uiScale=1;preferences.sensitivity=1;preferences.zoomSensitivity=1;
            preferences.labels=preferences.legend=preferences.animations=preferences.followAccessibility=true;
            preferences.showPlayer=preferences.showSpawn=preferences.showWaypoints=preferences.showOthers=preferences.controller=true;
            changed.run();rebuildWidgets();
        }).bounds(width/2-50,height-26,100,20).build());
        addRenderableWidget(Button.builder(Component.translatable("gui.done"),b->onClose()).bounds(width/2+55,height-26,100,20).build());
    }
    private static String onOff(boolean value) {return value?"on":"off";}
    private String unexploredName() {
        int current=preferences.style.unexplored();
        for(int i=1;i<UNEXPLORED.length;i++) if(UNEXPLORED[i]==current) return UNEXPLORED_NAMES[i];
        return current==MapStyle.defaults(preferences.style.palette()).unexplored()?"palette":String.format(Locale.ROOT,"#%06x",current&0xffffff);
    }
    private void cycleUnexplored() {
        String name=unexploredName();int index=Arrays.asList(UNEXPLORED_NAMES).indexOf(name);int next=(Math.max(0,index)+1)%UNEXPLORED.length;
        int value=next==0?MapStyle.defaults(preferences.style.palette()).unexplored():UNEXPLORED[next];
        preferences.style=preferences.style.withColor("unexplored",value);
    }
    private void toggle(int x,int y,String label,Supplier<String> value,Runnable action,String tooltip) {
        addRenderableWidget(Button.builder(Component.literal(label+": "+value.get()),b->{action.run();changed.run();b.setMessage(Component.literal(label+": "+value.get()));})
                .bounds(x,y,150,20).tooltip(Tooltip.create(Component.translatable("gui.realistic_worldgen.map_settings.tooltip."+tooltip))).build());
    }
    private void slider(int x,int y,String label,double min,double max,double initial,DoubleConsumer consumer,String tooltip) {
        var slider=addRenderableWidget(new AbstractSliderButton(x,y,150,20,Component.empty(),(Math.clamp(initial,min,max)-min)/(max-min)) {
            {updateMessage();}
            private double number() {return min+value*(max-min);}
            @Override protected void updateMessage() {setMessage(Component.literal(label+": "+String.format(Locale.ROOT,"%.2f",number())));}
            @Override protected void applyValue() {consumer.accept(number());changed.run();}
        });
        slider.setTooltip(Tooltip.create(Component.translatable("gui.realistic_worldgen.map_settings.tooltip."+tooltip)));
    }
    @Override public void extractBackground(GuiGraphicsExtractor g,int x,int y,float delta) {g.fill(0,0,width,height,0xff0b1924);}
    @Override public void extractRenderState(GuiGraphicsExtractor g,int x,int y,float delta) {
        g.text(font,title,width/2-155,10,0xffa0e6d5,false);
        super.extractRenderState(g,x,y,delta);
    }
    @Override public void onClose() {preferences.save();changed.run();minecraft.gui.setScreen(parent);}
}
