package org.realisticworldgen.client;

import net.minecraft.core.BlockPos;
import org.realisticworldgen.fabric.AtmosphereContent;
import org.realisticworldgen.fabric.LimnicGas;
import java.util.ArrayList;
import java.util.List;

/** R376, and the client half of R269. The heavy gas lying in the hollows under a limnic lake, made visible.
 *
 *  R376 asks for a still, low haze that thickens in the deepest ground, so that the killing floor can be READ by a
 *  player paying attention and is never a trap that cannot be seen. That is the whole brief and every line here is
 *  one of its words:
 *
 *  STILL. Carbon dioxide three times as dense as the air over it does not drift, and it is the one thing in this
 *  mod's air that the wind does not carry: a mote is given almost no horizontal speed at all and no rise, only the
 *  slow roll of a heavy fluid settling. That stillness is itself the tell -- everything else in this mod's air moves,
 *  and a player who has seen fog on a river or steam off a spring will notice that this does not.
 *
 *  LOW. Every mote is born between the ground and the TOP OF THE LAYER, never above it, and the top is not a number
 *  this class invents. It is {@link LimnicGas#hazeTop}: the top of the gas ground's own biome column, which is the
 *  world's own gas surface rounded UP to the quart the biome source claims. So the haze is drawn over the harmful air
 *  and a little of the clean air over it, never less -- a player can see the layer before they can be hurt by it, and
 *  can never be hurt by air that was not drawn. There is no second field here and nothing is sent from the server.
 *  {@link AirLayer#body} is the line that keeps that promise and is checked offline.
 *
 *  THICKER IN THE DEEPEST GROUND. A column's bid is its own depth of gas, so the shallow skirt at the edge shows a
 *  mote now and then round a player's boots and the deep middle of a hollow is milky. Walking down into one, a player
 *  watches it close over them, which is the only warning that works for somebody who has already ignored the dead
 *  grass and the silence.
 *
 *  <h2>Read from outside it, and from above it</h2>
 *  The gas lake's own census says a third to a half of this ground is currently met with no warning at all, and the
 *  reason is that a player meets a pool from its RIM: standing on rock twenty blocks above it, looking down into a
 *  hollow. Three things here are that case and nothing else:
 *  <ul>
 *  <li>THE SKIN. A share of every column's motes ({@link AirLayer#skin}) is spent not in the body of the layer but on
 *      its TOP FACE, and more of it where the layer is shallow. A gas pool seen from above is its surface, and a
 *      surface is a thing a player recognises at a glance where a scatter of motes in a hollow is not. It is also
 *      what draws the EDGE: the thin skirt where the layer is a metre deep is where a player's feet stop being safe,
 *      and it is now the most sharply drawn part of the whole effect rather than the faintest.</li>
 *  <li>THE REACH. The layer is drawn out to {@link #SEEN_FAR} blocks rather than to the couple of dozen everything
 *      else in this lane uses, because unlike pollen or a footfall it is worth seeing before it is worth touching.</li>
 *  <li>THE SCOUT. {@link Air.State#nearby} asks whether a biome is near AT THE PLAYER'S OWN HEIGHT, and the gas
 *      biome is a few quarts of air lying on the ground -- so a player on the rim above a pool is not "near" it by
 *      that test at all, and the first version of this class drew nothing for exactly the player it was written for.
 *      So when that gate says no, a handful of columns round the player are still probed AT THEIR OWN GROUND, which
 *      is where the gas is, and finding one turns the full sweep on.</li>
 *  </ul>
 *
 *  It costs a handful of columns a second and draws nothing anywhere else on the planet. */
final class GasHaze implements AirEffect {
    /** How far round the player columns are probed when standing in the gas, and when looking into it from outside. */
    static final int NEAR=26,FAR=60;
    /** Columns kept, tries spent finding them, and ticks between one sweep and the next. */
    static final int PROBES=16,TRIES=48,GATE=15;
    /** Tries spent per sweep when no gas has been seen lately: the scout that finds a pool from its rim. */
    static final int SCOUT=6;
    /** Sweeps the full probe keeps running after gas was last seen, so walking the rim does not flicker. */
    static final int WARM=8;
    /** The most of a tick's budget this may take. Generous, because unlike a passing shower this is a hazard: what it
     *  draws is the difference between a player seeing the floor and walking into it. */
    static final int CAP=40;
    /** Motes a tick per metre of gas over one probed column, and per column for the layer's own top face.
     *
     *  Together these come to less than the rate the version that was never installed asked for, and they are spent
     *  better: a player reported from play that this mod has too many particles, and the answer to that is not to
     *  thin a hazard evenly but to put fewer motes where they say something -- which is the top face and the edge. */
    static final double PER_METRE=.12,PER_SKIN=.32;
    /** The layer is full strength this close and gone this far off. */
    static final double SEEN_NEAR=16,SEEN_FAR=88;

    /** One column of gas: where its ground is and how high the layer stands over it. */
    private record Floor(int x,int ground,int z,double depth) {}
    private final List<Floor> floors=new ArrayList<>();
    private final Air.SurveyClock clock=new Air.SurveyClock();
    private int gate,warm;

    @Override public String name() {return "the heavy gas";}
    @Override public double cap() {return CAP;}

    @Override public double want(Air.State s) {
        if(clock.changed(s)) {floors.clear();gate=warm=0;}
        if(s.level!=null&&--gate<=0) {gate=GATE;probe(s);}
        if(floors.isEmpty()) return 0;
        double want=0;
        for(var floor:floors) want+=weight(s,floor);
        return want;
    }

    /** What one column is worth this tick: its own depth of gas, plus its top face, faded by how far off it is. */
    private double weight(Air.State s,Floor floor) {
        double near=Air.fade(s.distance(floor.x()+.5,floor.ground()+floor.depth()*.5,floor.z()+.5),SEEN_NEAR,SEEN_FAR);
        return near*(PER_METRE*floor.depth()+PER_SKIN);
    }

    /** A few columns a tick: the ground round the player, and how deep the gas over each stands.
     *
     *  The biome gate is a fast ACCEPT here rather than a gate, for the reason in the class comment: a player on the
     *  rim above a pool fails it while looking straight down into the thing. When it says no, the sweep still spends
     *  {@link #SCOUT} tries on the ground round the player, which costs six column reads a second and is what finds a
     *  hollow that the player is standing over rather than in. */
    private void probe(Air.State s) {
        floors.clear();
        boolean hot=s.nearby(LimnicGas.LIMNIC_GAS_BIOME)||warm>0;
        int tries=hot?TRIES:SCOUT;
        double reach=s.standingIn(LimnicGas.LIMNIC_GAS_BIOME)?NEAR:FAR;
        var random=s.random;var pos=new BlockPos.MutableBlockPos();
        int px=s.player.getBlockX(),pz=s.player.getBlockZ();
        for(int i=0;i<tries&&floors.size()<PROBES;i++) {
            // A disc rather than a square, so the far columns that carry the view from the rim are sampled as evenly
            // as the ones round the player's boots.
            double angle=random.nextDouble()*Math.PI*2,radius=reach*Math.sqrt(random.nextDouble());
            int x=px+(int)Math.round(Math.cos(angle)*radius),z=pz+(int)Math.round(Math.sin(angle)*radius);
            int ground=s.top(x,z)+1;                             // R399: the ground, past any canopy over it
            if(!s.level.getBiome(pos.set(x,ground,z)).is(LimnicGas.LIMNIC_GAS_BIOME)) continue;
            int top=LimnicGas.hazeTop(s.level,x,z);
            if(top==Integer.MIN_VALUE||top<=ground) continue;
            floors.add(new Floor(x,ground,z,top-ground));
        }
        if(!floors.isEmpty()) warm=WARM;
        else if(warm>0) warm--;
    }

    @Override public void emit(Air.State s,double share) {
        if(floors.isEmpty()||share<=0) return;
        double total=0;
        for(var floor:floors) total+=weight(s,floor);
        if(total<=0) return;
        var random=s.random;
        for(var floor:floors) {
            int count=Air.count(s,share*weight(s,floor)/total);
            double skin=AirLayer.skin(floor.depth());
            for(int i=0;i<count;i++) {
                double x=floor.x()+random.nextDouble(),z=floor.z()+random.nextDouble();
                boolean top=random.nextDouble()<skin;
                // The top face sits a hand's breadth under the top, so the sheet a player sees from the rim stands
                // INSIDE the layer and never over it; the body is weighted low, so the layer reads as something
                // lying on the ground rather than as a cloud hanging over it.
                double up=top?Math.max(0,floor.depth()-.15)
                        :AirLayer.body(floor.depth(),random.nextDouble());
                double y=floor.ground()+.05+up;
                if(!Air.inSight(s,x,y,z)) continue;
                // The fog sprite, given a drift small enough to read as a fluid settling rather than as anything the
                // wind is doing. The wind is deliberately not consulted: this gas does not answer to it, and that is
                // the point of the effect. The skin is drawn a little stronger than the body, because it is the part
                // that has to carry across a valley.
                Air.draw(s,AtmosphereContent.FOG,x,y,z,
                        (random.nextDouble()-.5)*.0015,top?.62:.18+.30*(1-up/Math.max(.5,floor.depth())),
                        (random.nextDouble()-.5)*.0015);
            }
        }
    }
}
