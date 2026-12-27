package org.realisticworldgen.fabric;

import java.util.function.BooleanSupplier;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.material.MapColor;
import net.minecraft.world.level.material.MapColor.Brightness;
import org.realisticworldgen.planet.Freezing;
import org.realisticworldgen.planet.PlanetModel;
import org.realisticworldgen.planet.Soil;
import org.realisticworldgen.planet.Wetlands;

/** The scale-one map beneath the surveyor's local observations. Only the planet is sampled here. */
final class SurveySketch {
    private SurveySketch() {}

    private static final int SIZE=128, BLOCKS=2, STRIDE=4, N=SIZE/STRIDE+1;

    // createFresh at scale one snaps to 256-block sheets with the first corner at (-64,-64).
    static int origin(int coordinate) {
        int span=SIZE*BLOCKS;
        return Math.floorDiv(coordinate+64,span)*span-64;
    }

    // The sketch and saved sheet share this centre. At a seam, centre the affected
    // axis on the seam itself (at most seven blocks from the X). This keeps each
    // 8x8-pixel preview tile inside the single chunk that ProspectingMap reads.
    static int center(int coordinate) {
        int middle=origin(coordinate)+SIZE;
        if(MineralSurvey.onPaper(coordinate)) return middle;
        return coordinate<middle?middle-SIZE:middle+SIZE;
    }

    static byte[] draw(PlanetModel model,BlockPos target,BooleanSupplier cancelled) {
        if(cancelled.getAsBoolean()) return null;
        int x0=center(target.getX())-SIZE,z0=center(target.getZ())-SIZE,sea=model.config.seaLevel();
        var samples=new PlanetModel.Sample[N*N];
        double[] ground=new double[N*N],water=new double[N*N];
        // One column at the centre of every fourth pixel, plus the far edges for interpolation.
        // The model canonicalises each column independently, including sheets which cross a seam.
        for(int j=0;j<N;j++) for(int i=0;i<N;i++) {
            if(cancelled.getAsBoolean()) return null;
            int k=i+j*N;
            var s=model.column(x0+1+i*STRIDE*BLOCKS,z0+1+j*STRIDE*BLOCKS);
            samples[k]=s;
            ground[k]=s.height();
            water[k]=Math.max(0,Math.floor(s.water())-s.top(sea));
        }
        double[] heights=transpose(transpose(ground,N),SIZE);
        byte[] pixels=new byte[SIZE*SIZE];
        for(int v=0;v<SIZE;v++) {
            if(cancelled.getAsBoolean()) return null;
            for(int u=0;u<SIZE;u++) {
                int p=u+v*SIZE,k=u/STRIDE+v/STRIDE*N;
                var a=samples[k];var b=samples[k+1];var c=samples[k+N];var d=samples[k+N+1];
                double x=(u%STRIDE)/(double)STRIDE,z=(v%STRIDE)/(double)STRIDE;
                double t=blend(x,z,a.temperature(),b.temperature(),c.temperature(),d.temperature());
                // Thin streams can run between lattice points. Trace banks at pixel resolution, leaving
                // uninterrupted slopes and broad areas of open water on the sparse grid.
                double nw=water[k],ne=water[k+1],sw=water[k+N],se=water[k+N+1];
                double depth=blend(x,z,nw,ne,sw,se);
                boolean open=nw>0&&ne>0&&sw>0&&se>0;
                if(!open&&(x!=0||z!=0)&&(nw+ne+sw+se>0
                        ||a.channelBuilt(sea)||b.channelBuilt(sea)||c.channelBuilt(sea)||d.channelBuilt(sea))) {
                    if(cancelled.getAsBoolean()) return null;
                    var exact=model.column(x0+1+u*BLOCKS,z0+1+v*BLOCKS);
                    depth=Math.floor(exact.water())-exact.top(sea);
                    t=exact.temperature();
                }
                if(depth>0) {
                    var colour=Freezing.freezesMovingWater(t)?MapColor.ICE:MapColor.WATER;
                    var shade=depth<3?Brightness.HIGH:depth<8?Brightness.NORMAL:depth<24?Brightness.LOW:Brightness.LOWEST;
                    pixels[p]=colour.getPackedId(shade);
                    continue;
                }
                double east=slope(heights,p,u,1),south=slope(heights,p,v,SIZE);
                double grade=Math.sqrt(east*east+south*south);
                double moisture=blend(x,z,a.moisture(),b.moisture(),c.moisture(),d.moisture());
                double uplift=blend(x,z,a.uplift(),b.uplift(),c.uplift(),d.uplift());
                double wetland=blend(x,z,a.wetland(),b.wetland(),c.wetland(),d.wetland());
                double sand=blend(x,z,a.sand(),b.sand(),c.sand(),d.sand());
                MapColor colour;
                if(grade>=Soil.holdingSlope(t,moisture,uplift)) colour=MapColor.STONE;
                else if(t<=Freezing.MOVING_WATER) colour=MapColor.SNOW;
                else if(wetland>=Wetlands.BIOME_BAR) colour=MapColor.PLANT;
                else if(sand>=Surfaces.SAND_MIN||heights[p]<sea+2||moisture<.15&&t>.35) colour=MapColor.SAND;
                else colour=moisture>.65?MapColor.PLANT:MapColor.GRASS;
                // Vanilla maps lighten southward rises. A little western light also resolves north-south ridges.
                double rise=south+.45*east;
                var shade=rise>.09?Brightness.HIGH:rise<-.65?Brightness.LOWEST:rise<-.09?Brightness.LOW:Brightness.NORMAL;
                pixels[p]=colour.getPackedId(shade);
            }
        }
        return cancelled.getAsBoolean()?null:pixels;
    }

    private static double slope(double[] heights,int p,int axis,int step) {
        int lo=p-Math.min(2,axis)*step,hi=p+Math.min(2,SIZE-1-axis)*step;
        return (heights[hi]-heights[lo])/((hi-lo)/step*BLOCKS);
    }

    private static double blend(double x,double z,double a,double b,double c,double d) {
        return (a+(b-a)*x)*(1-z)+(c+(d-c)*x)*z;
    }

    // Interpolate a row, transposing the result so the second pass treats columns identically.
    // Clamp the cubic to its endpoints so it cannot invent a ridge or depression.
    private static double[] transpose(double[] grid,int rows) {
        double[] result=new double[SIZE*rows];
        for(int row=0;row<rows;row++) for(int i=0;i<N-1;i++) {
            int k=row*N+i;
            double a=grid[i==0?k:k-1],b=grid[k],c=grid[k+1],d=grid[i==N-2?k+1:k+2];
            for(int j=0;j<STRIDE;j++) {
                double t=j/(double)STRIDE;
                double value=b+.5*t*((c-a)+t*((2*a-5*b+4*c-d)+t*(3*(b-c)+d-a)));
                result[(i*STRIDE+j)*rows+row]=Math.clamp(value,Math.min(b,c),Math.max(b,c));
            }
        }
        return result;
    }
}
