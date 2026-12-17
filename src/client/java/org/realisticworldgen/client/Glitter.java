package org.realisticworldgen.client;

import net.minecraft.core.BlockPos;
import net.minecraft.world.level.LightLayer;
import org.realisticworldgen.fabric.AtmosphereContent;
import org.realisticworldgen.fabric.WorldgenContent;

/** R376. Salt and selenite catching a light as it moves.
 *
 *  The point of this one is in the last four words. A texture that sparkles on its own is a texture; what halite and
 *  selenite actually do is throw back a flash when the angle between the face, the light and the eye passes through the
 *  right value -- so nothing happens while a player stands still with a torch, and the whole wall comes alive the moment
 *  they walk. That is the effect, and it is why the rate here is driven by the player's own MOVEMENT and by nothing
 *  else: a step, or a turn of the head, which sweeps the light across the faces just as surely.
 *
 *  HOW. Blocks round the player are probed for a face that is exposed to the air, made of something that glints, and
 *  standing in block light -- the player's own torch, in practice, since these caves have no daylight in them. A glint is
 *  born just off that face. A face in the dark throws nothing back, a face buried in rock is not a face, and a player
 *  standing still sees a still wall.
 *
 *  Halite's flash comes off a cleavage plane and is white; the crystal's carries a little of the stone's own warmth.
 *  Neither lights anything: a particle cannot, and the chamber is as dark after a flash as it was before.
 *
 *  WHAT GLINTS is the list in {@link #glints}, and it is the blocks the caves are actually MADE of rather than the
 *  minerals' names. The first version of this asked for gypsum in a crystal cave: gypsum is the sabkha's bed and the
 *  selenite chambers' HOST ROCK, so a player standing in R209's chamber, surrounded by metre-long blades of selenite,
 *  got nothing at all off any of them -- the one place in the world this effect was written for was the one place it
 *  did not fire. So the salt cave's halite is joined by its pointed halite and its clusters, and the crystal chamber's
 *  own {@code SELENITE} and {@code SELENITE_CLUSTER} are what catch the light there, which is what R376 asks for in
 *  words: "the crystal FACES catch that light and let it go". */
final class Glitter implements AirEffect {
    static final int RADIUS=9,TRIES=7;
    /** Below this block light there is nothing to throw back. */
    static final int LIT=5;
    /** Blocks a tick below which the player is standing still, and the wall is still with them. */
    static final double STILL=.02;
    private static final int[][] FACES={{1,0,0},{-1,0,0},{0,1,0},{0,-1,0},{0,0,1},{0,0,-1}};

    /** Ticks between one look for something that could glint and the next, and how many blocks that look reads. */
    static final int GATE=20,SCOUT=10;

    private double moving;
    private int gate;
    private boolean present;

    @Override public String name() {return "salt and selenite";}
    @Override public double cap() {return 16;}

    @Override public double want(Air.State s) {
        moving=0;
        // R399: gated on the BLOCK, not on the biome id. The biome is kept only as a fast accept, so a player walking
        // into a salt cave does not wait a second for the scout to find the first face; everywhere else the scout is
        // the whole test, which is what makes gypsum in a sabkha or a dune field catch a light the way gypsum does.
        // The biome-only version drew nothing at all outside the two cave biomes although the blocks were right there.
        if(--gate<=0) {gate=GATE;present=scout(s);}
        if(!present&&!s.nearby(WorldgenContent.SALT_CAVES_BIOME)&&!s.nearby(WorldgenContent.CRYSTAL_CAVES_BIOME)) return 0;
        double dx=s.player.getX()-s.player.xo,dy=s.player.getY()-s.player.yo,dz=s.player.getZ()-s.player.zo;
        double speed=Math.sqrt(dx*dx+dy*dy+dz*dz);
        double turn=Math.abs(s.player.getYRot()-s.player.yRotO)/45.0;
        if(speed<STILL&&turn<.02) return 0;
        moving=Math.clamp(speed/.18+turn,0,1.4);
        return 9*moving;
    }

    /** Ten block reads a second: is there anything round the player that could throw a light back at all. */
    private boolean scout(Air.State s) {
        var random=s.random;var pos=new BlockPos.MutableBlockPos();
        int px=s.player.getBlockX(),py=s.player.getBlockY(),pz=s.player.getBlockZ();
        for(int i=0;i<SCOUT;i++) {
            int x=px+random.nextInt(2*RADIUS+1)-RADIUS;
            int y=py+random.nextInt(2*RADIUS+1)-RADIUS;
            int z=pz+random.nextInt(2*RADIUS+1)-RADIUS;
            if(glints(s.level.getBlockState(pos.set(x,y,z)))!=0) return true;
        }
        return false;
    }

    @Override public void emit(Air.State s,double share) {
        if(moving<=0||share<=0) return;
        int count=Air.count(s,share);
        var random=s.random;var pos=new BlockPos.MutableBlockPos();
        int px=s.player.getBlockX(),py=s.player.getBlockY(),pz=s.player.getBlockZ();
        for(int i=0;i<count;i++) {
            for(int tries=0;tries<TRIES;tries++) {
                int x=px+random.nextInt(2*RADIUS+1)-RADIUS;
                int y=py+random.nextInt(2*RADIUS+1)-RADIUS;
                int z=pz+random.nextInt(2*RADIUS+1)-RADIUS;
                var state=s.level.getBlockState(pos.set(x,y,z));
                int glint=glints(state);
                if(glint==0) continue;
                boolean salt=glint==SALT;
                // A face, not a block: one of the six sides must open on air, and that is where the flash comes off.
                int[] face=null;
                for(int[] d:FACES) {
                    if(!s.level.getBlockState(pos.set(x+d[0],y+d[1],z+d[2])).isAir()) continue;
                    face=d;break;
                }
                if(face==null) continue;
                if(s.level.getBrightness(LightLayer.BLOCK,pos.set(x+face[0],y+face[1],z+face[2]))<LIT) continue;
                double fx=x+.5+face[0]*.58,fy=y+.5+face[1]*.58,fz=z+.5+face[2]*.58;
                if(!Air.inSight(s,fx,fy,fz)) continue;
                Air.draw(s,AtmosphereContent.GLINT,
                        fx+(random.nextDouble()-.5)*.5,fy+(random.nextDouble()-.5)*.5,fz+(random.nextDouble()-.5)*.5,
                        0,salt?.9:.65,0);
                break;
            }
        }
    }

    /** Nothing, salt or crystal. The blocks the two caves are built out of, and no others: a face has to be a face
     *  a player is actually standing in front of, or the effect is a light show in an empty room. */
    static int glints(net.minecraft.world.level.block.state.BlockState state) {
        if(state.is(WorldgenContent.HALITE)||state.is(WorldgenContent.POINTED_HALITE)
                ||state.is(WorldgenContent.HALITE_CLUSTER)||state.is(WorldgenContent.SALT_PILE)) return SALT;
        // Gypsum stays on this list although it is the host rock and not the crystal: it was here before the selenite
        // was, it is a crystalline evaporite that does catch a light, and R399's last rule says a thing that already
        // works is not taken away to make room for a new one. The blades are ADDED to the beds, not put over them.
        if(state.is(WorldgenContent.SELENITE)||state.is(WorldgenContent.SELENITE_CLUSTER)
                ||state.is(WorldgenContent.GYPSUM)) return CRYSTAL;
        return 0;
    }
    static final int SALT=1,CRYSTAL=2;
}
