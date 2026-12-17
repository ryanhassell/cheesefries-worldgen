package org.realisticworldgen.client;

import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.*;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;
import org.realisticworldgen.planet.PlanetConfig;
import java.util.*;
import java.util.function.*;

/** Creation-only edits. Applying produces a new immutable generator configuration.
 *
 *  Safe presets are the size presets (each with its tested resolution and plate count) and Reset, which restores
 *  the preset's defaults; everything else is an advanced setting bounded to the range the generator accepts.
 *  Validation reports the rule that failed, and the generator itself is asked whether it accepts the result, so
 *  a topology this build refuses is shown with the generator's own reason rather than failing at world load. */
public final class PlanetSettingsScreen extends Screen {
    private final Screen parent;
    private final Consumer<PlanetConfig> apply;
    private final Function<PlanetConfig,String> generatorCheck;
    private final Supplier<String> seedGetter;
    private final Consumer<String> seedSetter;
    private String sideText,seedText,error="";
    private double relief,erosion,ocean,rivers,lakes;private int sea,resolution,plates;private boolean latitude;
    private Button done;
    public PlanetSettingsScreen(Screen parent,PlanetConfig config,Consumer<PlanetConfig> apply) {this(parent,config,apply,c->"",null,null);}
    public PlanetSettingsScreen(Screen parent,PlanetConfig config,Consumer<PlanetConfig> apply,Function<PlanetConfig,String> generatorCheck,Supplier<String> seedGetter,Consumer<String> seedSetter) {
        super(Component.literal("Planet settings"));this.parent=parent;this.apply=apply;this.generatorCheck=generatorCheck;this.seedGetter=seedGetter;this.seedSetter=seedSetter;
        seedText=seedGetter==null?"":seedGetter.get();load(config);
    }
    private void load(PlanetConfig config) {
        sideText=Integer.toString(config.side());relief=config.relief();erosion=config.erosion();ocean=config.oceanFraction();
        rivers=config.riverDensity();lakes=config.lakeFrequency();sea=config.seaLevel();resolution=config.resolution();plates=config.plates();latitude=config.latitude();
    }
    @Override protected void init() {
        explained.clear();int left=width/2-174,right=width/2+4;
        var side=addRenderableWidget(new EditBox(font,left,44,170,20,Component.literal("Planet side in blocks")));
        side.setMaxLength(7);side.setValue(sideText);side.setResponder(text->{sideText=text;validateInput();});
        explained.add(side);side.setTooltip(tip("Square side in blocks: 4,096 to 1,048,576, a multiple of 16. Fixed forever once the world is created."));
        explain(Button.builder(Component.literal("Cycle size preset"),b->{
            var values=PlanetConfig.Size.values();int index=-1;for(int i=0;i<values.length;i++) if(sideText.equals(Integer.toString(values[i].side))) index=i;
            var size=values[(index+1)%values.length];sideText=Integer.toString(size.side);resolution=size.resolution;plates=size.plates;rebuildWidgets();
        }).bounds(right,44,170,20).tooltip(tip("Safe presets: Small 16 km, Medium 66 km, Large 262 km, Very Large 1,049 km, each with its benchmarked model resolution and plate count.")).build());
        slider(left,68,"Terrain intensity",.25,1.4,relief,v->relief=v,false,"Overall relief: mountain height, valley depth and continental shelf steepness. 1.00 is the tested default.");
        slider(right,68,"Erosion",0,1,erosion,v->erosion=v,false,"How strongly rivers and weathering wear terrain down.");
        slider(left,90,"Ocean fraction",.5,.9,ocean,v->ocean=v,false,"Share of the planet below sea level. 0.70 gives an Earth-like ocean-majority world; below 0.5 is not offered.");
        slider(right,90,"Sea level",32,96,sea,v->sea=(int)Math.round(v),true,"Block height of the sea surface.");
        slider(left,112,"River density",.25,4,rivers,v->rivers=v,false,"How much catchment a stream needs before it becomes a river. Higher means more, smaller rivers.");
        slider(right,112,"Lake frequency",0,3,lakes,v->lakes=v,false,"How often closed basins hold standing water instead of draining.");
        slider(left,134,"Global resolution",32,1024,resolution,v->resolution=(int)Math.round(v),true,
                "Cells per side of the coarse planet model. Higher is finer continents, longer creation and more memory.");
        slider(right,134,"Tectonic plates",8,96,plates,v->plates=(int)Math.round(v),true,"Number of plates. Density (shown below) sets continent size and mountain belt spacing.");
        explain(Button.builder(Component.literal("Latitude climate: "+(latitude?"on":"off")),b->{latitude=!latitude;rebuildWidgets();})
                .bounds(left,156,170,20).tooltip(tip("On: poles are cold and the equator hot. Off: climate follows elevation, ocean and moisture only.")).build());
        if(seedSetter!=null) {
            var seed=addRenderableWidget(new EditBox(font,left,178,170,20,Component.literal("Seed")));
            seed.setMaxLength(32);seed.setValue(seedText);seed.setHint(Component.literal("Seed (blank = random)"));
            seed.setResponder(text->{seedText=text;seedSetter.accept(text);});
            explained.add(seed);seed.setTooltip(tip("The world seed, shared with the World tab. Planet, plates and climate are derived from it."));
        }
        explain(Button.builder(Component.literal("Reset to preset defaults"),b->{
            var size=Arrays.stream(PlanetConfig.Size.values()).filter(s->sideText.equals(Integer.toString(s.side))).findFirst().orElse(PlanetConfig.Size.SMALL);
            var defaults=size.config();load(defaults);rebuildWidgets();
        }).bounds(right,178,170,20).tooltip(tip("Restore the tested defaults for the nearest size preset.")).build());
        cancel=addRenderableWidget(Button.builder(Component.translatable("gui.cancel"),b->onClose()).bounds(width/2-154,height-26,150,20).build());
        done=addRenderableWidget(Button.builder(Component.literal("Apply planet settings"),b->{apply.accept(configuration());onClose();}).bounds(width/2+4,height-26,150,20).build());
        validateInput();
    }
    private final java.util.Set<AbstractWidget> explained=java.util.Collections.newSetFromMap(new java.util.IdentityHashMap<>());
    private Tooltip tip(String text) {return Tooltip.create(Component.literal(text));}
    /** True when every control except Cancel and Apply carries an explanatory tooltip. */
    public boolean everyControlExplained() {
        return children().stream().filter(AbstractWidget.class::isInstance).map(AbstractWidget.class::cast)
                .filter(w->!w.getMessage().getString().equals("Apply planet settings")&&w!=cancel).allMatch(explained::contains);
    }
    public Screen parentScreen() {return parent;}
    private Button cancel;
    private Button explain(Button button) {addRenderableWidget(button);explained.add(button);return button;}
    public PlanetConfig configuration() {return new PlanetConfig(Integer.parseInt(sideText),resolution,plates,ocean,relief,erosion,sea,PlanetConfig.Topology.BOUNDED,latitude,rivers,lakes);}
    private void validateInput() {
        String problem;
        try {problem=generatorCheck.apply(configuration());}
        catch(NumberFormatException e) {problem="Side must be a whole number of blocks.";}
        catch(IllegalArgumentException e) {problem=e.getMessage();}
        error=problem==null?"":problem;if(done!=null) done.active=error.isEmpty();
    }
    public String validationMessage() {return error;}
    private void slider(int x,int y,String label,double min,double max,double initial,DoubleConsumer consumer,boolean integer,String tooltip) {
        var slider=addRenderableWidget(new AbstractSliderButton(x,y,170,20,Component.empty(),(Math.clamp(initial,min,max)-min)/(max-min)) {
            {updateMessage();}
            private double number() {double v=min+value*(max-min);return integer?Math.round(v):v;}
            @Override protected void updateMessage() {setMessage(Component.literal(label+": "+(integer?Integer.toString((int)number()):String.format(Locale.ROOT,"%.2f",number()))));}
            @Override protected void applyValue() {consumer.accept(number());validateInput();}
        });
        explained.add(slider);slider.setTooltip(tip(tooltip+String.format(Locale.ROOT," Range %s to %s.",integer?Integer.toString((int)min):String.format(Locale.ROOT,"%.2f",min),integer?Integer.toString((int)max):String.format(Locale.ROOT,"%.2f",max))));
    }
    @Override public void extractBackground(GuiGraphicsExtractor g,int x,int y,float delta) {g.fill(0,0,width,height,0xff0b1924);}
    @Override public void extractRenderState(GuiGraphicsExtractor g,int x,int y,float delta) {
        g.text(font,"PLANET SETTINGS",width/2-174,8,0xffa0e6d5,false);
        g.text(font,error.isEmpty()?"Saved permanently with the new world. Hover any control for details.":font.plainSubstrByWidth(error,348),width/2-174,20,error.isEmpty()?0xffa2b8c8:0xffffb692,false);
        g.text(font,"Square side in blocks",width/2-174,34,0xffb4cbd4,false);
        try {
            int side=Integer.parseInt(sideText);double km=side/1000.0;
            g.text(font,String.format(Locale.ROOT,"%.1f km, %d chunks; %,.0f km2 per plate",km,side/16,km*km/plates),width/2+4,34,0xffb4cbd4,false);
        } catch(NumberFormatException ignored) {}
        super.extractRenderState(g,x,y,delta);
    }
    @Override public void onClose() {minecraft.gui.setScreen(parent);}
}
