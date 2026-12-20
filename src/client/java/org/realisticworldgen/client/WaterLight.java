package org.realisticworldgen.client;

import net.minecraft.core.BlockPos;
import net.minecraft.tags.FluidTags;
import net.minecraft.world.level.LightLayer;
import net.minecraft.world.level.block.Blocks;
import org.realisticworldgen.fabric.WorldgenContent;

/** R370. The water round a player who is under it: how deep, and what it is carrying.
 *
 *  Read from the blocks, the way everything in this lane is. DEPTH is the water standing over the player's eyes,
 *  counted block by block up the column to the surface; where the column meets rock before it meets air the water is
 *  roofed, and the sky light left at the eye says how much came in from the side. WHAT IS SUSPENDED is read off the BED:
 *  a few columns round the player are followed down to the first thing that is not water, and what that is says what
 *  the water can be carrying -- mud and clay give fine sediment, peat gives tannin, glacial flour gives rock flour. How
 *  hard the water is moving decides how much of the sediment is actually up in it: water in a column that is flowing,
 *  or the surf field's own river speed where the player is ({@link Surf#current}), which R396 already worked out.
 *  Plankton is R215's upwelling, read the way {@link WaterAir} reads it: a kelp forest near is the model's own mark of it.
 *
 *  Nothing is drawn here. {@link AirSky} turns the answer into the fog a player sees under water, and
 *  {@link #specks} into how many of the game's own water specks are kept. */
final class WaterLight {
    private WaterLight() {}
    /** Ticks between one measure of depth and the next, and one survey of the bed and the next. */
    static final int DEPTH_GATE=4,BED_GATE=20;
    /** How far up a column the surface is looked for, how far down the bed, and how far out the bed is read. */
    static final int UP=64,DOWN=40,AROUND=4;
    /** The colours water takes from what it carries: silt, tannin, rock flour, plankton. */
    static final float[] SILT={.30F,.30F,.20F},TANNIN={.26F,.19F,.09F},FLOUR={.42F,.66F,.68F},PLANKTON={.13F,.33F,.26F};

    private static int depthGate,bedGate;
    private static double depth;
    private static boolean roofed,under;
    private static int sky=15;
    private static double turbidity;
    private static final float[] tint=new float[3];
    private static float tintShare;
    private static final double[] light=new double[3];
    private static final BlockPos.MutableBlockPos POS=new BlockPos.MutableBlockPos();

    /** Once a tick from {@link AirSky#tick}. */
    static void tick(Air.State s) {
        BlueGrottoLight.tick(s);
        under=s.underwater;
        if(!under) {depthGate=0;bedGate=0;return;}
        if(--depthGate<=0) {depthGate=DEPTH_GATE;measure(s);}
        if(--bedGate<=0) {bedGate=BED_GATE;survey(s);}
        AirWater.light(depth,roofed,sky,light);
    }

    /** The water over the player's eyes, and whether it is open to the sky. */
    private static void measure(Air.State s) {
        int x=(int)Math.floor(s.x),z=(int)Math.floor(s.z),eye=(int)Math.floor(s.y);
        int y=eye;
        while(y<eye+UP&&s.level.getFluidState(POS.set(x,y,z)).is(FluidTags.WATER)) y++;
        // The top water block's own surface, not its top edge (R399).
        var top=s.level.getFluidState(POS.set(x,y-1,z));
        double surface=y-1+(top.is(FluidTags.WATER)?top.getHeight(s.level,POS):1);
        depth=Math.max(0,surface-s.y);
        roofed=!s.level.getBlockState(POS.set(x,y,z)).isAir();
        sky=s.level.getBrightness(LightLayer.SKY,POS.set(x,eye,z));
    }

    /** The bed round the player, and how fast the water over it is moving. */
    private static void survey(Air.State s) {
        int px=(int)Math.floor(s.x),pz=(int)Math.floor(s.z),eye=(int)Math.floor(s.y);
        int fines=0,tannin=0,flour=0,beds=0;
        for(int dz=-1;dz<=1;dz++) for(int dx=-1;dx<=1;dx++) {
            int x=px+dx*AROUND,z=pz+dz*AROUND;
            int y=eye;
            while(y>eye-DOWN&&s.level.getFluidState(POS.set(x,y,z)).is(FluidTags.WATER)) y--;
            if(y<=eye-DOWN) continue;
            var bed=s.level.getBlockState(POS.set(x,y,z));
            if(bed.isAir()) continue;
            beds++;
            if(bed.is(Blocks.MUD)||bed.is(Blocks.CLAY)||bed.is(Blocks.PACKED_MUD)||bed.is(Blocks.MUDDY_MANGROVE_ROOTS)
                    ||bed.is(WorldgenContent.GREY_MUD)) fines++;
            else if(bed.is(WorldgenContent.PEAT)||bed.is(WorldgenContent.SPHAGNUM_MOSS)) tannin++;
            else if(bed.is(WorldgenContent.GLACIAL_FLOUR)) flour++;
        }
        double share=Math.max(1,beds);
        double flow=0;
        var here=s.level.getFluidState(POS.set(px,eye,pz));
        if(here.is(FluidTags.WATER)&&!here.isSource()) flow=1;
        var field=Surf.current(s.level);
        if(field!=null&&field.holds(px,pz)) flow=Math.max(flow,Math.clamp(field.speed[field.index(px,pz)]/1.5,0,1));
        double plankton=s.nearby(org.realisticworldgen.fabric.KelpForestContent.KELP_FOREST_BIOME)?1:0;
        double f=fines/share,t=tannin/share,r=flour/share;
        turbidity=AirWater.turbidity(f,t,r,plankton,flow);
        // The cast: each thing the water carries pulls toward its own colour by how much of it there is.
        double silt=f*(.3+.7*flow),tea=.55*t,milk=.75*r,green=.5*plankton;
        double weight=silt+tea+milk+green;
        if(weight<=1e-6) {tintShare=0;return;}
        for(int c=0;c<3;c++) tint[c]=(float)((SILT[c]*silt+TANNIN[c]*tea+FLOUR[c]*milk+PLANKTON[c]*green)/weight);
        tintShare=(float)Math.min(.7,turbidity);
    }

    /** Whether the player is under the water right now. */
    static boolean under() {return under;}
    static double turbidity() {return under?turbidity:0;}
    static float tintShare() {return under?tintShare:0;}
    static float tint(int channel) {return tint[channel];}
    static double light(int channel) {return under?light[channel]:1;}

    /** The share of the game's own water specks to keep. Unchanged unless the player is under the water, since the
     *  specks are what a player in the water sees and the bed survey is only made while they are. */
    static double specks() {return under?AirWater.specks(turbidity):1;}

    /** Forget everything on leaving a world. */
    static void forget() {
        // A wet-to-wet portal has no intervening dry tick to restart either survey.
        depthGate=bedGate=0;
        under=roofed=false;
        sky=15;
        depth=turbidity=0;
        tintShare=0;
        light[0]=light[1]=light[2]=1;
        BlueGrottoLight.forget();
    }
}
