package org.realisticworldgen.client;

import net.minecraft.core.BlockPos;
import org.realisticworldgen.fabric.AtmosphereContent;
import org.realisticworldgen.fabric.VolcanoStatesPayload;
import org.realisticworldgen.fabric.WorldgenContent;
import org.realisticworldgen.planet.atmosphere.FlashEvent;

/** R371 and R375. Ash falling downwind of a vent that is venting, and the lightning in the plume that throws it.
 *
 *  WHETHER THIS MOD HAS AN ERUPTING VOLCANO AT ALL is the question this effect had to answer before it could be
 *  written, and the answer is in the model rather than in anything invented here. {@link
 *  org.realisticworldgen.planet.Fumaroles}' district field says which volcanic country is VENTING NOW -- it is the bar
 *  the sulfur crusts, the sulfur flats and the lava tubes all read -- and {@link
 *  org.realisticworldgen.planet.ObsidianFlows} puts its vents only in districts that clear it, on silicic ground, and
 *  says why in its own words: obsidian devitrifies, so a flow that still reads as black glass belongs to country still
 *  venting. A rhyolite dome in a district the model calls active is not a guess about a volcano; it is the model's own
 *  statement that there is one, and the glass tongue running away downhill from it is the eruption's own deposit lying
 *  on the ground where a player can walk on it.
 *
 *  So the plume is that dome's, and it is the kind a dome actually carries: a small persistent ash-and-gas column of
 *  the sort Santiaguito and Sakurajima have stood under for decades, which is a STEADY STATE and can honestly stand in
 *  a world with no clock in it. What this is NOT is an eruption column. A Plinian stack is an event lasting hours, it
 *  would need a beginning and an end the mod has nowhere to keep, and a world where one stood forever over every glass
 *  flow would be teaching a player something false about what they were looking at. Every number in {@link AirPlume} is
 *  set at the small end for that reason.
 *
 *  THE VENT IS FOUND BY BLOCK, never by biome (R399). An obsidian flow is the only thing in this world that lays
 *  {@code pumice} and {@code banded_obsidian}, so a column whose top is either is a column of a flow, and the flow runs
 *  DOWNHILL from its vent by construction -- so the highest such column anywhere round the player is that flow's vent.
 *  It is kept once found, and only ever replaced by a higher one, so the plume stands still while a player walks the
 *  flow instead of sliding about after them; it is let go of when they are further from it than any of this is drawn.
 *
 *  WHAT IS DRAWN, in three parts and one rare fourth:
 *  <ul>
 *  <li>THE COLUMN, out of the vent and bent downwind, standing over the ridge so it is what a player sees first.</li>
 *  <li>THE FALL: ash in the air where the player is, as much of it as {@link AirPlume#deposit} says reaches there.
 *      Thick near the vent, thinning along the wind, and NOTHING upwind, which is what makes the wind readable.</li>
 *  <li>THE BED: ash lying on the ground it settled on, drawn flat on the top face, thickest under the plume's line and
 *      fading out along it -- R371's "greys the ground it settles on", said with the only thing a client may say it
 *      with. No block is changed by this and none could be: the server never hears about any of it.</li>
 *  <li>THE LIGHTNING (R375): rare, silent, inside the cloud and never outside it. Ash grains rubbing against each
 *      other in a plume separate charge exactly as ice does in a thunderhead, and the flash that follows is small,
 *      short and inside the ash. It is not vanilla's lightning, it strikes nothing, it sets nothing alight, and it
 *      says nothing: R375 asks for it to be silent at distance and remembered, and a thunderclap over a quiet dome
 *      would be neither.</li>
 *  </ul>
 *
 *  VO-10, ERUPTIONS. The same effect draws the column of an ERUPTING (or just COOLING) volcano that the server announced
 *  in {@link VolcanoStates}: the nearest one within {@link EruptionShow#seeRange} takes the place of the dome's plume, its
 *  height and strength are {@link EruptionShow}'s (Strombolian 60 to 150 and surging with each burst, a Vulcanian blast 200 to
 *  400, a Plinian column to the ceiling), the billows are {@link AtmosphereContent#ASH_BILLOW} (big and soft, a few of them
 *  glowing from the vent at night), the fall and the bed are the same shapes stretched by the column's height, and the
 *  lightning is {@link AtmosphereFlashes#path}: silent, inside the cloud, no fire and no damage.
 *
 *  IN RAIN the air clears: rain scavenges ash out of a plume within minutes, which is why an ash cloud in a shower is
 *  a grey rain and not a grey sky. The bed stays, because the ash on the ground is already down. */
final class AshFall implements AirEffect {
    /** How far round the player a vent is looked for, how many columns a sweep looks at, and ticks between sweeps. */
    static final int SEEK=96,PROBES=12,GATE=20;
    /** How far from a found vent it stops being this player's vent. Further than anything here is drawn, so the plume
     *  is never dropped while any part of it is still on the screen. */
    static final double FORGET=330;
    /** How far the column itself is worth drawing from: it is the thing a player sees over a ridge and walks toward. */
    static final double COLUMN_SEE=190;
    /** How far round the player the ground is sampled for the bed, and how many columns a sweep takes. */
    static final int BED_RADIUS=24,BED_PROBES=10;
    /** Particles a tick at full strength: the column standing over the vent, the ash in the air round the player, and
     *  the bed on the ground. Deliberately modest -- a player has already said this mod draws too many particles, and
     *  ash is a thing that must read as a haze rather than as a swarm. */
    static final double COLUMN_RATE=13,FALL_RATE=7,BED_RATE=3.5;
    /** Ticks between one flicker in the cloud and the next, and how many segments one is drawn with. */
    static final int BOLT_SHORTEST=1100,BOLT_LONGEST=5200,BOLT_SEGMENTS=9;
    /** How far off a flicker is worth drawing. Further than the column, because at distance it is all that can be seen
     *  of the plume at night. */
    static final double BOLT_SEE=240;

    /** A column of ground the bed may lie on: where its top face is, and how much ash reached it. */
    private record Bed(double x,double y,double z,double thickness) {}

    private double[] vent,dome,eruptVent;
    private Object owner;
    private String dimension="";
    /** The eruption anchoring the column now (null: the dome's), its plume, and the column's height, its power (0 to 1) and the stretch of the fall. */
    private VolcanoStatesPayload.Entry eruption;
    private EruptionShow.Plume plume=EruptionShow.Plume.NONE;
    private double height=AirPlume.COLUMN,power=1,stretch=1,seeColumn=COLUMN_SEE;
    private AtmosphereFlashes.Path pending;
    private int eruptId=-1;
    private final java.util.List<Bed> beds=new java.util.ArrayList<>();
    private int gate,bedGate;
    private long bolt;
    private boolean flashing;
    private double strength,wash,ux,uz,here;

    @Override public String name() {return "ash fall";}
    /** The most of a tick's budget this may take. */
    static final double CAP=42;
    @Override public double cap() {return CAP;}

    @Override public double want(Air.State s) {
        flashing=false;pending=null;
        if(s.level!=owner) {owner=s.level;dome=null;vent=null;beds.clear();eruption=null;dimension=s.level.dimension().identifier().toString();}
        if(s.underwater) {beds.clear();return 0;}
        if(--gate<=0) {gate=GATE;seek(s);}
        anchor(s);
        if(vent==null) {beds.clear();return 0;}
        double distance=s.distance(vent[0],vent[1],vent[2]);
        if(eruption==null&&distance>FORGET) {dome=null;vent=null;beds.clear();return 0;}
        double length=Math.hypot(s.windX,s.windZ);
        // No wind: a dome's ash has nowhere to go, but an eruption's column still stands, straight, with no fall.
        if(length<1e-6&&eruption==null) {beds.clear();return 0;}
        ux=length<1e-6?1:s.windX/length;uz=length<1e-6?0:s.windZ/length;
        strength=Math.clamp(s.wind/AirWind.STORM,0,1);
        // Rain takes ash out of the air within minutes, which is exactly why a plume in a shower is grey rain and not
        // a grey sky. The ground keeps what is already on it.
        wash=1-.85*s.rain;
        // Where the player stands in the sheet: along the wind from the vent, and across it.
        double dx=s.x-vent[0],dz=s.z-vent[2];
        here=length<1e-6?0:power*AirPlume.deposit((dx*ux+dz*uz)/stretch,Math.abs(-dx*uz+dz*ux)/stretch);
        if(--bedGate<=0) {bedGate=GATE;if(length<1e-6) beds.clear(); else ground(s);}
        // The flicker: rare, and only while there is a cloud near enough to hold one.
        if(eruption!=null) {
            // An eruption's own law: a Plinian column is electric, a surge less so, a quiet Strombolian plume not at all.
            if(distance<seeColumn&&s.random.nextDouble()<EruptionShow.boltChance(eruption,plume)) {
                pending=eruptionBolt(s);
                flashing=pending!=null;
            }
        } else {
            if(bolt==0) bolt=s.time+BOLT_SHORTEST;
            if(s.time>=bolt) {
                bolt=s.time+BOLT_SHORTEST+s.random.nextInt(BOLT_LONGEST-BOLT_SHORTEST);
                flashing=distance<BOLT_SEE;
            }
        }
        double want=column(s)+FALL_RATE*here*wash;
        for(var bed:beds) want+=BED_RATE*bed.thickness()*Air.fade(s.distance(bed.x(),bed.y(),bed.z()),10,BED_RADIUS+10);
        if(flashing) want+=pending!=null?pending.points():BOLT_SEGMENTS;
        return want;
    }

    /** What the standing column is worth from here. */
    private double column(Air.State s) {
        double size=eruption==null?1:Math.min(2.5,Math.sqrt(height/AirPlume.COLUMN));
        return COLUMN_RATE*size*power*wash*Air.fade(s.distance(vent[0],vent[1]+height*.5,vent[2]),40,seeColumn);
    }

    /** The vent: the highest column of a flow's own glass anywhere round the player.
     *
     *  Nothing but an obsidian flow lays pumice or banded obsidian, so the block IS the test, and a flow descends from
     *  its vent, so the highest of them is the head of it. A found vent is only ever replaced by a clearly higher one,
     *  because a plume that re-anchored every sweep would slide across the sky as a player walked. */
    private void seek(Air.State s) {
        var random=s.random;var pos=new BlockPos.MutableBlockPos();
        int px=s.player.getBlockX(),pz=s.player.getBlockZ();
        for(int i=0;i<PROBES;i++) {
            double angle=random.nextDouble()*Math.PI*2,radius=SEEK*Math.sqrt(random.nextDouble());
            int x=px+(int)Math.round(Math.cos(angle)*radius),z=pz+(int)Math.round(Math.sin(angle)*radius);
            int top=s.top(x,z);                                   // R399: the flow's own top, never a canopy over it
            var state=s.level.getBlockState(pos.set(x,top,z));
            if(!state.is(WorldgenContent.PUMICE)&&!state.is(WorldgenContent.BANDED_OBSIDIAN)) continue;
            if(!s.level.getBlockState(pos.set(x,top+1,z)).isAir()) continue;
            if(dome==null||top+1>dome[1]+2) dome=new double[]{x+.5,top+1,z+.5};
        }
    }

    /** The ground round the player that ash has reached, sampled once a second. Never water (R399: asked of the fluid),
     *  and never a canopy. */
    private void ground(Air.State s) {
        beds.clear();
        if(here<=.012) return;
        var random=s.random;var pos=new BlockPos.MutableBlockPos();
        int px=s.player.getBlockX(),pz=s.player.getBlockZ();
        for(int i=0;i<BED_PROBES;i++) {
            int x=px+random.nextInt(2*BED_RADIUS+1)-BED_RADIUS,z=pz+random.nextInt(2*BED_RADIUS+1)-BED_RADIUS;
            if(s.wet(x,z)) continue;                              // ash sinks in water; it does not lie on it
            int top=s.top(x,z);
            if(!s.level.getBlockState(pos.set(x,top+1,z)).isAir()) continue;
            double dx=x+.5-vent[0],dz=z+.5-vent[2];
            double thickness=power*AirPlume.deposit((dx*ux+dz*uz)/stretch,Math.abs(-dx*uz+dz*ux)/stretch);
            if(thickness<=.012) continue;
            beds.add(new Bed(x+.5,top+1.02,z+.5,thickness));
        }
    }

    @Override public void emit(Air.State s,double share) {
        if(vent==null||share<=0) return;
        double stack=column(s),fall=FALL_RATE*here*wash,flash=flashing?(pending!=null?pending.points():BOLT_SEGMENTS):0,bed=0;
        for(var b:beds) bed+=BED_RATE*b.thickness()*Air.fade(s.distance(b.x(),b.y(),b.z()),10,BED_RADIUS+10);
        double total=stack+fall+bed+flash;
        if(total<=0) return;
        var random=s.random;
        for(int i=0,n=Air.count(s,share*stack/total);i<n;i++) rise(s,random);
        for(int i=0,n=Air.count(s,share*fall/total);i<n;i++) drift(s,random);
        if(bed>0) for(var b:beds) {
            double weight=BED_RATE*b.thickness()*Air.fade(s.distance(b.x(),b.y(),b.z()),10,BED_RADIUS+10);
            for(int i=0,n=Air.count(s,share*weight/total);i<n;i++) lie(s,b,random);
        }
        if(flashing) {
            int segments=Air.count(s,share*flash/total);
            if(segments==0) return;
            if(pending!=null) strike(s,pending,segments);
            else flicker(s,random,segments);
        }
    }

    /** One mote in the standing column: up the throat, bent downwind as it climbs, and spreading as it goes. An eruption's
     *  column is the dome's shape stretched to its own height and drawn in big soft billows, a few of them glowing at its
     *  base at night. */
    private void rise(Air.State s,net.minecraft.util.RandomSource random) {
        double up=Math.pow(random.nextDouble(),.7);
        double fit=height/AirPlume.COLUMN,wide=eruption==null?1:Math.sqrt(fit),lean=eruption==null?1:Math.sqrt(fit);
        double lead=AirPlume.bend(up,strength)*lean,radius=AirPlume.width(up)*wide;
        double angle=random.nextDouble()*Math.PI*2,out=radius*Math.sqrt(random.nextDouble());
        double x=vent[0]+ux*lead+Math.cos(angle)*out,z=vent[2]+uz*lead+Math.sin(angle)*out;
        double y=vent[1]+.3+up*height;
        if(!Air.inSight(s,x,y,z)) return;
        // Rising fastest at the throat and drifting by the top: the plume runs out of its own lift as it goes.
        if(eruption==null) {
            Air.draw(s,AtmosphereContent.ASH,x,y,z,s.windX*(2+8*up),.10*(1-up)+.01,s.windZ*(2+8*up));
            return;
        }
        // Billows: bigger as the column is, and bigger from far off, where a small one would be a speck.
        double size=(1.5+radius*.35)*(.6+.8*up)*Math.max(1,Math.sqrt(s.distance(x,y,z)/160));
        // Lit from below: at night the lowest part of the column carries the glow of the vent.
        double glow=EruptionShow.underlight(s.night,power)*Math.max(0,1-up/.45);
        var type=random.nextDouble()<glow*.7?AtmosphereContent.ASH_BILLOW_LIT:AtmosphereContent.ASH_BILLOW;
        Air.draw(s,type,x,y,z,s.windX*(2+8*up),size,s.windZ*(2+8*up));
    }

    /** One fleck of ash coming down where the player is. Born overhead, so it is seen falling rather than appearing. */
    private void drift(Air.State s,net.minecraft.util.RandomSource random) {
        double x=s.x+(random.nextDouble()-.5)*30,z=s.z+(random.nextDouble()-.5)*30;
        double y=s.y+2+random.nextDouble()*18;
        if(!Air.inSight(s,x,y,z)) return;
        Air.draw(s,AtmosphereContent.ASH,x,y,z,s.windX*3,-.020-.016*random.nextDouble(),s.windZ*3);
    }

    /** One patch of the bed, lying flat on the top face of the ground it settled on. */
    private void lie(Air.State s,Bed bed,net.minecraft.util.RandomSource random) {
        double x=bed.x()+(random.nextDouble()-.5)*1.6,z=bed.z()+(random.nextDouble()-.5)*1.6;
        if(!Air.inSight(s,x,bed.y(),z)) return;
        Air.draw(s,AtmosphereContent.ASH_BED,x,bed.y(),z,0,Math.min(1,bed.thickness()*1.6),0);
    }

    /** A flicker inside the cloud: a jagged filament of light in the ash and nowhere else, gone in a few ticks. */
    private void flicker(Air.State s,net.minecraft.util.RandomSource random,int segments) {
        double low=AirPlume.BOLT_LOW+random.nextDouble()*(AirPlume.BOLT_HIGH-AirPlume.BOLT_LOW)*.35;
        double high=Math.min(AirPlume.BOLT_HIGH,low+.20+random.nextDouble()*.30);
        double angle=random.nextDouble()*Math.PI*2;
        double startOut=AirPlume.width(low)*.5*random.nextDouble();
        for(int i=0;i<segments;i++) {
            double up=low+(high-low)*i/(double)Math.max(1,segments-1);
            double lead=AirPlume.bend(up,strength);
            double out=startOut+(random.nextDouble()-.5)*AirPlume.width(up)*.45;
            double x=vent[0]+ux*lead+Math.cos(angle)*out,z=vent[2]+uz*lead+Math.sin(angle)*out;
            double y=vent[1]+.3+up*AirPlume.COLUMN;
            if(!Air.inSight(s,x,y,z)) continue;
            Air.draw(s,AtmosphereContent.BOLT,x,y,z,0,1,0);
        }
    }

    /** VO-10. The eruption that anchors the column now: the nearest erupting (or just cooling) edifice the server announced that
     *  shows a plume, or none, in which case the column is the dome's. Re-read every tick (a list scan that returns at once when
     *  the snapshot holds nothing erupting) because a burst changes the height from tick to tick. */
    private void anchor(Air.State s) {
        eruption=null;plume=EruptionShow.Plume.NONE;
        var entries=VolcanoStates.of(dimension).entries();
        if(!entries.isEmpty()) {
            for(var e:EruptionShow.shown(entries,s.x,s.z,s.time)) {
                var p=EruptionShow.plume(e,s.time);
                if(p.none()) continue;
                eruption=e;plume=p;
                break;
            }
        }
        if(eruption==null) {
            vent=dome;height=AirPlume.COLUMN;power=1;stretch=1;seeColumn=COLUMN_SEE;
            return;
        }
        if(eruptVent==null||eruptId!=eruption.id()) {
            eruptId=eruption.id();
            eruptVent=new double[]{eruption.x()+.5,eruption.y()+1,eruption.z()+.5};
        }
        vent=eruptVent;
        height=plume.height();power=plume.strength();
        stretch=Math.clamp(height/AirPlume.COLUMN,1,4);
        seeColumn=EruptionShow.seeRange(height);
    }

    /** A silent bolt inside the eruption's cloud, as {@link AtmosphereFlashes#path} lays one (the same jagged channel the
     *  atmosphere's own ground flashes use, sized by the viewer's distance so a far one is still a thin line). No bolt entity,
     *  no fire, no damage and no sound: only particles. Null when the channel would be too short to draw. */
    private AtmosphereFlashes.Path eruptionBolt(Air.State s) {
        var band=EruptionShow.boltBand(height);
        var random=s.random;
        double low=band[0]+random.nextDouble()*(band[1]-band[0])*.4;
        double top=Math.min(band[1],low+Math.clamp(height*.25,12,70));
        double up=(low+top)*.5/height;
        double lead=AirPlume.bend(up,strength)*Math.sqrt(height/AirPlume.COLUMN);
        double radius=AirPlume.width(up)*Math.sqrt(height/AirPlume.COLUMN);
        double angle=random.nextDouble()*Math.PI*2,out=radius*.45*Math.sqrt(random.nextDouble());
        double x=vent[0]+ux*lead+Math.cos(angle)*out,z=vent[2]+uz*lead+Math.sin(angle)*out;
        var flash=new FlashEvent(s.time,x,vent[1]+.3+top,z,true,false,eruption.id());
        return AtmosphereFlashes.path(flash,vent[1]+.3+low,s.distance(x,vent[1]+.3+low,z));
    }

    /** Draw {@code n} of a bolt's points, evenly spaced along it (a thinned bolt is a sparser one, never a shorter one). */
    private void strike(Air.State s,AtmosphereFlashes.Path path,int n) {
        int points=path.points();
        if(points==0) return;
        n=Math.min(n,points);
        for(int i=0;i<n;i++) {
            int at=n==1?0:(int)Math.round(i*(points-1)/(double)(n-1));
            Air.draw(s,AtmosphereContent.BOLT,path.x()[at],path.y()[at],path.z()[at],path.size(),1,0);
        }
    }

    /** Nothing. R375 asks that the flicker be silent at distance and remembered, and a dome that cracked like a
     *  thunderhead would be neither; the ash itself makes no sound a player standing in it would hear over the wind. */
    @Override public void voice(Air.State s) {}

}
