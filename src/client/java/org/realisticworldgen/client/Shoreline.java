package org.realisticworldgen.client;

import net.minecraft.core.BlockPos;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.tags.BlockTags;
import net.minecraft.tags.FluidTags;
import net.minecraft.world.level.block.state.BlockState;
import org.realisticworldgen.fabric.AtmosphereContent;
import org.realisticworldgen.fabric.WorldgenContent;
import org.realisticworldgen.surf.SurfField;
import java.util.ArrayList;
import java.util.List;

/** R370 and R374. What the sea does where it meets the land, on the beat of the waves R379 already draws.
 *
 *  Three things, and they are all the same swell arriving with different rock in front of it.
 *
 *  SPRAY UP A CLIFF. Where the water runs straight into a face, a wave has nowhere to go but up. The first version of
 *  this worked out its own "swell" from the rain and the wind and threw a steady trickle of spray up every face it
 *  found, which was a second computation of a sea the surf field had already computed, and a trickle besides. Now the
 *  foot of every face near the player is a CELL OF THE SURF FIELD, and spray is thrown on the tick that cell's own
 *  phase comes round to a crest ({@link AirSurge#arrived}) -- as tall as that crest stands there, as white as it is
 *  past breaking, and as high as the field's own wind drives it ({@link AirSurge#climb}). A cliff on an exposed coast
 *  in a gale goes white to the top on every set; the same cliff in a sheltered cove in calm weather slaps and does
 *  nothing else; and between the waves there is nothing at all, which is most of the time.
 *
 *  THE NOTCH BOOMS. Where the sea has cut under the rock and runs on under an overhang with air over it, a wave big
 *  enough to fill the notch traps that air at the back of it, and the notch booms ({@link AirSurge#booms}). That is a
 *  sound authored for it, {@code water.sea.boom}, raised on the arrival that fills the notch. The field itself calls
 *  such a notch dry land -- a column's search down to the water stops at the air -- so the notch is found by the
 *  blocks, water at the waterline under rock within reach, and not by anything the field inferred.
 *
 *  A BLOWHOLE is the same surge squeezed up through a hole in the rock: a column of open water with rock standing over
 *  it on every side and the sea running in under that rock. It fires on the arrival as a column. The version this
 *  replaced looked for "a column of air going down through rock to water" by starting at the column's top block and
 *  counting air downward -- but the top block of a column is never air, so it counted nothing and never fired once.
 *
 *  FOAM ALONG A BEACH. In a storm the same water beaten into foam blows along the sand. It is born where the field says
 *  waves are really breaking at that beach, in proportion to how hard, and driven by {@link AirWind}'s wind.
 *
 *  R399. Every face, notch and roof is asked of the BLOCKS, never of a biome; nothing that burns is rock, so a trunk on
 *  a bank or a dock over the water is not a cliff and not a notch; every particle leaves the water at the fluid's own
 *  top face. And none of it exists at a shore the field has no waves at. */
final class Shoreline implements AirEffect {
    static final int RADIUS=30,PROBES=14,GATE=20;
    /** How far round the player feet of cliff are looked for, how many are watched at once, and how close two may be. */
    static final int REACH=34,FEET=12,APART=4;
    /** How far from the waterline a foot may be, in the field's own shore distance, and how shallow it may be. */
    static final float SHORE=1.6F,SHALLOW=.6F;
    /** Tallest face worth reading, in blocks over the water. */
    static final int TALLEST=28;
    /** How far a boom is heard from. */
    static final double HEAR=44;
    /** How far a puff of spray climbs for each block a tick it leaves at: {@link AirPuffParticle} keeps .92 of its lift
     *  every tick, so it rises one over (1 - .92) times its starting speed. */
    static final double RISE=12.5;
    private static final int[][] SIDES={{1,0},{-1,0},{0,1},{0,-1}};

    /** A foot of rock at a field cell: where the water is, which way the face is, how high it stands, and -- where the
     *  sea has cut under it -- how high the notch's roof is over the water. A hole is a blowhole's shaft. */
    private record Foot(int x,int z,double surface,int nx,int nz,double face,double roof,int cell,boolean hole) {}
    /** One crest arriving at one foot this tick. */
    private record Burst(Foot foot,double height,double breaking,double climb,int count,double near) {}
    /** Sand at the waterline, and the field cell of the water in front of it. */
    private record Beach(double x,double y,double z,int cell) {}

    private final List<Foot> feet=new ArrayList<>();
    private final List<Beach> beaches=new ArrayList<>();
    private final List<Burst> bursts=new ArrayList<>();
    private SurfField field;
    private int gate;
    private double foam,total;

    @Override public String name() {return "shoreline";}
    @Override public double cap() {return 40;}

    @Override public double want(Air.State s) {
        bursts.clear();foam=0;total=0;
        var now=Surf.current(s.level);
        // A rebuilt field has new cell indices and a new phase origin, so what was found in the old one is re-found.
        if(now!=field) {field=now;gate=0;feet.clear();beaches.clear();}
        if(field==null||s.underwater) return 0;
        if(--gate<=0) {gate=GATE;survey(s);}
        double t=AirSurge.clock(s.time,0),before=t-AirSurge.TICK;
        int n=field.cells();
        for(var foot:feet) {
            double near=Air.fade(s.distance(foot.x+.5,foot.surface,foot.z+.5),18,REACH+14);
            if(near<=0) continue;
            for(int train=0;train<SurfField.TRAINS;train++) {
                int at=train*n+foot.cell;
                // The phase the sheet draws the crest at: the field's, bent by the same warp the drawing bends it by.
                double cell=field.phase[at]+org.realisticworldgen.surf.SurfLook.warp(field,train,foot.x+.5F,foot.z+.5F);
                double base=field.phaseBase[train],omega=SurfField.omega(train);
                if(!AirSurge.arrived(AirSurge.phase(cell,base,omega,before),AirSurge.phase(cell,base,omega,t))) continue;
                double height=field.height[at],breaking=field.breaking[at];
                int count=AirSurge.burst(height,breaking);
                if(count<=0) continue;
                // A shaft is climbed to its rim and out of it: the column is the shaft's own depth plus what the surge
                // has left over the top.
                double climb=foot.hole?foot.face+AirSurge.climb(height,breaking,field.windSpeed,3)
                        :AirSurge.climb(height,breaking,field.windSpeed,foot.face);
                bursts.add(new Burst(foot,height,breaking,climb,count,near));
                total+=count*near;
            }
        }
        // Foam blown along the sand: only where the field has waves breaking in front of that sand, and only in a
        // wind strong enough to lift it off the water.
        double blow=org.realisticworldgen.surf.SurfWaves.step(7F,13F,field.windSpeed);
        if(blow>0) for(var beach:beaches) {
            double energy=0;
            for(int train=0;train<SurfField.TRAINS;train++) {
                int at=train*n+beach.cell;
                energy+=field.height[at]*field.breaking[at];
            }
            // No more than the old ceiling of this foam, which was nearer two a beach than three and a half.
            foam+=1.8*Math.min(1,energy)*blow*Air.fade(s.distance(beach.x,beach.y,beach.z),14,RADIUS+16);
        }
        total+=foam;
        return total;
    }

    /** Once a second: the feet of rock in the field round the player, and the beaches in a few probes. */
    private void survey(Air.State s) {
        feet.clear();beaches.clear();
        var candidates=new ArrayList<Foot>();
        var pos=new BlockPos.MutableBlockPos();
        int px=(int)Math.floor(s.x),pz=(int)Math.floor(s.z);
        for(int z=pz-REACH;z<=pz+REACH;z++) for(int x=px-REACH;x<=px+REACH;x++) {
            if(!field.holds(x,z)) continue;
            int i=field.index(x,z);
            int flags=field.flags[i];
            if((flags&SurfField.WATER)==0||(flags&(SurfField.COVERED|SurfField.UNLOADED))!=0) continue;
            if(field.depth[i]<SHALLOW) continue;
            // Next to land, or next to water with rock over it: the field counts the sea under a notch as water, so
            // the open water at the mouth of a deep notch can stand several blocks from the nearest dry column.
            if(field.shore[i]>SHORE&&!besideRoofed(x,z)) continue;
            var foot=foot(s,pos,x,z,i);
            if(foot!=null) candidates.add(foot);
        }
        // Nearest first, and never two feet within a few blocks of each other: one stretch of face is one voice and one
        // spray, not a row of them firing on the same crest.
        candidates.sort((a,b)->Double.compare(s.distanceSqr(a.x+.5,a.surface,a.z+.5),s.distanceSqr(b.x+.5,b.surface,b.z+.5)));
        for(var candidate:candidates) {
            if(feet.size()>=FEET) break;
            boolean crowded=false;
            for(var kept:feet) if(Math.abs(kept.x-candidate.x)<APART&&Math.abs(kept.z-candidate.z)<APART) {crowded=true;break;}
            if(!crowded) feet.add(candidate);
        }
        // The beaches, as before: a few probes a second for sand at the waterline.
        var random=s.random;
        int sea=s.level.getSeaLevel();
        for(int p=0;p<PROBES;p++) {
            int x=px+random.nextInt(2*RADIUS+1)-RADIUS,z=pz+random.nextInt(2*RADIUS+1)-RADIUS;
            int top=s.top(x,z);
            if(Math.abs(top-sea)>2||s.wet(x,z)) continue;
            // R399. The ground has to be ground: the canopy is already past, and anything that does not stop motion is
            // not a beach to blow foam along.
            if(!WorldgenContent.blocksMotion(s.level.getBlockState(pos.set(x,top,z)))) continue;
            for(int[] d:new int[][]{{3,0},{-3,0},{0,3},{0,-3},{2,0},{-2,0},{0,2},{0,-2}}) {
                int wx=x+d[0],wz=z+d[1];
                if(!field.holds(wx,wz)) continue;
                int cell=field.index(wx,wz);
                if((field.flags[cell]&SurfField.WATER)==0||(field.flags[cell]&SurfField.COVERED)!=0) continue;
                if(!s.level.getFluidState(pos.set(wx,sea-1,wz)).is(FluidTags.WATER)) continue;
                beaches.add(new Beach(x+.5,top+1.0,z+.5,cell));
                break;
            }
        }
    }

    private boolean besideRoofed(int x,int z) {
        for(int[] d:SIDES) {
            if(!field.holds(x+d[0],z+d[1])) continue;
            int flags=field.flags[field.index(x+d[0],z+d[1])];
            if((flags&SurfField.WATER)!=0&&(flags&SurfField.COVERED)!=0) return true;
        }
        return false;
    }

    /** Whether the open water at a cell stands at the foot of a face, a notch or a shaft, read off the blocks. */
    private Foot foot(Air.State s,BlockPos.MutableBlockPos pos,int x,int z,int i) {
        double surface=field.surface[i];
        if(Double.isNaN(surface)) return null;
        int wy=(int)Math.floor(surface);
        Foot best=null;
        int high=0,under=0;
        double shaft=Double.MAX_VALUE;
        for(int[] d:SIDES) {
            int jx=x+d[0],jz=z+d[1];
            if(!field.holds(jx,jz)) return null;
            int j=field.index(jx,jz);
            int flags=field.flags[j];
            if((flags&SurfField.UNLOADED)!=0) return null;
            boolean land=(flags&SurfField.WATER)==0;
            boolean roofed=!land&&(flags&SurfField.COVERED)!=0;
            if(!land&&!roofed) continue;
            // R399: the column past any canopy, and the height of rock over the water is the rock's own.
            int top=s.top(jx,jz);
            double face=top+1-surface;
            if(face<AirSurge.FACE) continue;
            face=Math.min(face,TALLEST);
            double roof=Double.NaN;
            var waterline=s.level.getBlockState(pos.set(jx,wy+1,jz));
            if(land&&rock(waterline)&&rock(s.level.getBlockState(pos.set(jx,wy+2,jz)))) {
                // A face, and not a bank with a tree on it: the two blocks at the waterline both stop motion and neither
                // is something that burns.
            } else if(!WorldgenContent.blocksMotion(waterline)&&!s.level.getFluidState(pos.set(jx,wy,jz)).is(FluidTags.WATER)) {
                continue;
            } else {
                // The sea running on UNDER the rock. The field sees two kinds of it and both are read here. Rock lying
                // right on the water is roofed water to the field, and has no air in it. A NOTCH -- the sea running in
                // under an overhang with air over it -- is dry land to the field, because a column's search stops at
                // the air, so it is found here by the blocks: water at the waterline, and rock over it within reach.
                // Either way the roof is the first thing over the water that stops motion, and it has to be rock.
                if(land&&WorldgenContent.blocksMotion(waterline)) continue;
                for(int up=1;up<=(int)Math.ceil(AirSurge.NOTCH)+1;up++) {
                    var state=s.level.getBlockState(pos.set(jx,wy+up,jz));
                    if(!WorldgenContent.blocksMotion(state)) continue;
                    if(rock(state)) roof=wy+up-surface;
                    break;
                }
                if(Double.isNaN(roof)) continue;
                under++;
            }
            high++;
            shaft=Math.min(shaft,face);
            // An undercut beats a plain face, and a taller face beats a lower one.
            boolean better=best==null||(!Double.isNaN(roof)&&Double.isNaN(best.roof))
                    ||(Double.isNaN(roof)==Double.isNaN(best.roof)&&face>best.face);
            if(better) best=new Foot(x,z,surface,d[0],d[1],face,roof,i,false);
        }
        // A shaft: rock over the water on every side, and the sea coming in under at least one of them.
        if(high==4&&under>0) return new Foot(x,z,surface,0,0,shaft,Double.NaN,i,true);
        return best;
    }

    /** Rock, for this purpose: something solid a wave stops against that is not wood or anything else that burns. */
    private static boolean rock(BlockState state) {
        return WorldgenContent.blocksMotion(state)&&!state.ignitedByLava()&&!state.is(BlockTags.LOGS)&&!state.is(BlockTags.LEAVES);
    }

    /** The boom of a notch filling, raised on the arrival that fills it. Outside the particle budget, as every voice in
     *  this lane is, and through {@link Air#speak}'s gap, so a coast of notches is a boom now and then and not a drum. */
    @Override public void voice(Air.State s) {
        Burst loudest=null;double best=0;
        for(var burst:bursts) {
            var foot=burst.foot;
            if(Double.isNaN(foot.roof)||!AirSurge.booms(burst.height,foot.roof)) continue;
            double distance=s.distance(foot.x+.5,foot.surface,foot.z+.5);
            if(distance>HEAR) continue;
            double loud=burst.height/(1+distance*.05);
            if(loud>best) {best=loud;loudest=burst;}
        }
        if(loudest==null) return;
        var foot=loudest.foot;
        float volume=(float)Math.clamp(.45+.6*loudest.height/1.6,.45,1.1);
        // A deeper notch has more air in it, and a lower note.
        float pitch=(float)Math.clamp(1.05-.07*foot.roof,.8,1.05)*(.94F+s.random.nextFloat()*.12F);
        Air.speak(s,"water.sea.boom",foot.x+.5+foot.nx,foot.surface+foot.roof*.5,foot.z+.5+foot.nz,volume,pitch);
    }

    @Override public void emit(Air.State s,double share) {
        if(share<=0||total<=0) return;
        for(var burst:bursts) {
            int count=Air.count(s,share*burst.count*burst.near/total);
            for(int i=0;i<count;i++) spray(s,burst);
        }
        if(foam<=0||beaches.isEmpty()) return;
        int count=Air.count(s,share*foam/total);
        var random=s.random;
        for(int i=0;i<count;i++) {
            // Foam blown along the sand, slowing as it goes, the way a patch of it does.
            var beach=beaches.get(random.nextInt(beaches.size()));
            double x=beach.x+(random.nextDouble()-.5)*3,z=beach.z+(random.nextDouble()-.5)*3;
            double y=beach.y+.06+random.nextDouble()*.35;
            if(!Air.inSight(s,x,y,z)) continue;
            Air.draw(s,AtmosphereContent.SEA_FOAM,x,y,z,
                    s.windX*5+(random.nextDouble()-.5)*.03,.004+.01*random.nextDouble(),
                    s.windZ*5+(random.nextDouble()-.5)*.03);
        }
    }

    /** One particle of one arrival: water thrown off the foot, or white water climbing the face. */
    private void spray(Air.State s,Burst burst) {
        var random=s.random;
        var foot=burst.foot;
        double x,z;
        if(foot.hole) {
            x=foot.x+.5+(random.nextDouble()-.5)*.6;
            z=foot.z+.5+(random.nextDouble()-.5)*.6;
        } else {
            // Along the face, a little off it: the rock is the plane half a block past the cell's middle.
            double along=(random.nextDouble()-.5)*1.8;
            x=foot.x+.5+foot.nx*.25-foot.nz*along;
            z=foot.z+.5+foot.nz*.25+foot.nx*along;
        }
        // R399. Off the water's own top face.
        double y=foot.surface+.04+random.nextDouble()*.3;
        if(!Air.inSight(s,x,y+burst.climb*.5,z)) return;
        var at=s.level.getBlockState(s.scratch.set((int)Math.floor(x),(int)Math.floor(y),(int)Math.floor(z)));
        if(!at.isAir()&&!at.getFluidState().is(FluidTags.WATER)) return;
        // Most of a burst climbs; the least of it is the water itself, thrown back off the foot as drops.
        double lift=burst.climb*Math.pow(random.nextDouble(),.6);
        if(!foot.hole&&lift<1.2&&random.nextFloat()<.45F) {
            Air.draw(s,ParticleTypes.SPLASH,x,y,z,-foot.nx*.12+(random.nextDouble()-.5)*.1,
                    .25+.35*Math.min(1,burst.height),-foot.nz*.12+(random.nextDouble()-.5)*.1);
            return;
        }
        // White water leaving the foot at the speed that carries it to its height, falling back off the face a little
        // and taken by the wind.
        Air.draw(s,AtmosphereContent.SEA_FOAM,x,y,z,-foot.nx*.02+s.windX*2+(random.nextDouble()-.5)*.02,lift/RISE,
                -foot.nz*.02+s.windZ*2+(random.nextDouble()-.5)*.02);
    }
}
