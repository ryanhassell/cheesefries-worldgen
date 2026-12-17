package org.realisticworldgen.fabric;

import org.realisticworldgen.planet.Noise;

/** Pure conversion from authoritative/intraday snow depth to sparse visible layers. */
final class SurfaceStormSnowVisualPolicy {
    static final double METRES_PER_LAYER=.125,FRESH_SNOW_DENSITY_KG_M3=100;
    static final int COMMAND_TICKS_PER_LAYER=40;
    /** Twenty positive degree-seconds melt one visual layer; elapsed warm history makes this visit-independent. */
    static final double MELT_POSITIVE_CELSIUS_TICKS_PER_LAYER=400;
    private SurfaceStormSnowVisualPolicy() {}

    /**
     * Uses deterministic patch coverage for the fractional layer. A 1 mm SWE dusting at fresh-snow density therefore
     * covers about eight percent of sampled columns instead of remaining invisible until every column reaches 12.5 mm.
     * Position hashing spreads only the fractional layer, so bare and thin columns fill evenly before deeper layers.
     */
    static int naturalLayers(double persistedDepthMetres,double intradaySnowSweMm,boolean blizzard,
                             long position,long sourceSalt) {
        if(!Double.isFinite(persistedDepthMetres)||persistedDepthMetres<0
                ||!Double.isFinite(intradaySnowSweMm)||intradaySnowSweMm<0)
            throw new IllegalArgumentException("invalid live snow depth");
        double freshDepth=intradaySnowSweMm/FRESH_SNOW_DENSITY_KG_M3;
        return sampledLayers(persistedDepthMetres+freshDepth,position,sourceSalt);
    }

    /** Commanded blizzards request one layer immediately and a full-block floor after at most 14 seconds. */
    static int commandedFloor(double intensity,long elapsedTicks) {
        if(!Double.isFinite(intensity)||intensity<0||intensity>1||elapsedTicks<0)
            throw new IllegalArgumentException("invalid commanded snowfall");
        if(intensity<=0)return 0;
        return Math.min(8,1+(int)Math.floor(elapsedTicks*intensity/COMMAND_TICKS_PER_LAYER));
    }

    static int commandedFloorFromExposure(double intensityTicks) {
        if(!Double.isFinite(intensityTicks)||intensityTicks<0)throw new IllegalArgumentException("invalid commanded snow exposure");
        if(intensityTicks<=0)return 0;
        return Math.min(8,1+(int)Math.floor(intensityTicks/COMMAND_TICKS_PER_LAYER));
    }

    /**
     * Internal visual-depth units used while chronologically replaying command weather. The first non-zero snowfall
     * earns the same immediate layer as {@link #commandedFloor(double, long)}; further exposure is capped once the
     * eight visible layers are full, so a long command cannot leave an invisible reserve that takes days to melt.
     */
    static double commandUnitsFromExposure(double intensityTicks) {
        if(!Double.isFinite(intensityTicks)||intensityTicks<0)
            throw new IllegalArgumentException("invalid commanded snow exposure");
        return intensityTicks==0?0:Math.min(8d*COMMAND_TICKS_PER_LAYER,
                COMMAND_TICKS_PER_LAYER+intensityTicks);
    }

    static double addCommandExposure(double commandUnits,double intensityTicks) {
        if(!Double.isFinite(commandUnits)||commandUnits<0||commandUnits>8d*COMMAND_TICKS_PER_LAYER
                ||!Double.isFinite(intensityTicks)||intensityTicks<0)
            throw new IllegalArgumentException("invalid commanded snow chronology");
        if(intensityTicks==0)return commandUnits;
        double seeded=commandUnits==0?COMMAND_TICKS_PER_LAYER:commandUnits;
        return Math.min(8d*COMMAND_TICKS_PER_LAYER,seeded+intensityTicks);
    }

    static double meltCommandUnits(double commandUnits,double positiveCelsiusTicks) {
        if(!Double.isFinite(commandUnits)||commandUnits<0||commandUnits>8d*COMMAND_TICKS_PER_LAYER
                ||!Double.isFinite(positiveCelsiusTicks)||positiveCelsiusTicks<0)
            throw new IllegalArgumentException("invalid commanded snow melt exposure");
        double melted=positiveCelsiusTicks*COMMAND_TICKS_PER_LAYER/MELT_POSITIVE_CELSIUS_TICKS_PER_LAYER;
        return Math.max(0,commandUnits-melted);
    }

    static int commandedFloorFromUnits(double commandUnits) {
        if(!Double.isFinite(commandUnits)||commandUnits<0||commandUnits>8d*COMMAND_TICKS_PER_LAYER)
            throw new IllegalArgumentException("invalid commanded snow units");
        return Math.min(8,(int)Math.floor(commandUnits/COMMAND_TICKS_PER_LAYER+1e-12));
    }

    /** Returns the absolute elapsed-weather target; scheduling, rather than visit count, controls write cost. */
    static int accumulatedTarget(int observedLayers,int naturalLayers,int storedFloor,int commandedFloor) {
        if(observedLayers<0||observedLayers>8||naturalLayers<0||naturalLayers>8
                ||storedFloor<0||storedFloor>8||commandedFloor<0||commandedFloor>8)
            throw new IllegalArgumentException("invalid accumulated snow target");
        return Math.max(naturalLayers,Math.max(storedFloor,commandedFloor));
    }

    /**
     * The visible layer count of a column: the whole layers, plus one more where the column's cover threshold is below the
     * fractional part. The threshold is a SPATIALLY COHERENT field (see {@link #threshold}), so a partial depth lays snow in
     * drifts and patches instead of one more layer on a random half of the columns (a checkerboard of one-layer slabs).
     * The mean over a large area is still the fractional depth, because the threshold is uniform on [0, 1).
     */
    static int sampledLayers(double depthMetres,long position,long sourceSalt) {
        if(!Double.isFinite(depthMetres)||depthMetres<0)throw new IllegalArgumentException("invalid snow depth");
        double exact=Math.min(8,depthMetres/METRES_PER_LAYER);int complete=(int)Math.floor(exact);
        if(complete>=8)return 8;
        double fraction=exact-complete;
        if(fraction<=0)return complete;
        return complete+(threshold(position,sourceSalt)<fraction?1:0);
    }

    /** Weather alone never draws a whole cube of snow: the eighth layer is for drifts and powder, as the vanilla snow block is
     *  for the player. Natural cover tops out at seven layers however deep the pack under it is. */
    static final int MAX_WEATHER_LAYERS=7;
    /** Pack depth (metres) at which the drawn cover has risen through 63 percent of its range. Sublinear: a metre of pack
     *  is a hand of layers, not a block, and the first dusting still shows at its true depth. */
    static final double SATURATION_METRES=.8;
    /** The depth the weather draws for a pack of {@code packMetres}; about the pack for a dusting, saturating below eight layers. */
    static double drawnDepthMetres(double packMetres) {
        if(!Double.isFinite(packMetres)||packMetres<0)throw new IllegalArgumentException("invalid snow depth");
        return METRES_PER_LAYER*MAX_WEATHER_LAYERS*(1-Math.exp(-packMetres/SATURATION_METRES));
    }
    /** Visible layers (0..7) of weather snow over a pack of {@code packMetres}. */
    static int weatherLayers(double packMetres,long position,long sourceSalt) {
        return sampledLayers(drawnDepthMetres(packMetres),position,sourceSalt);
    }

    /** Drift wavelength range in blocks: patches about 6 to 11 blocks across. */
    static final double WAVELENGTH_MIN=12,WAVELENGTH_SPAN=10;
    static final int WAVES=12;
    private static final int QUANTILES=1024;

    /** The wave parameters of one salt: a sum of plane waves (spectral synthesis), kept per thread for the last salt used. */
    private static final class Waves {
        final long salt;final double[] kx=new double[WAVES],kz=new double[WAVES],phase=new double[WAVES];
        Waves(long salt) {
            this.salt=salt;
            for(int k=0;k<WAVES;k++) {
                long h1=Noise.mix(salt+0x9E3779B97F4A7C15L*(k+1)),h2=Noise.mix(h1),h3=Noise.mix(h2);
                double angle=(k+(h1>>>11)*0x1.0p-53)*Math.PI/WAVES;      // directions spread evenly over a half circle
                double wavelength=WAVELENGTH_MIN+WAVELENGTH_SPAN*((h2>>>11)*0x1.0p-53);
                kx[k]=2*Math.PI*Math.cos(angle)/wavelength;kz[k]=2*Math.PI*Math.sin(angle)/wavelength;
                phase[k]=2*Math.PI*((h3>>>11)*0x1.0p-53);
            }
        }
        double at(int x,int z) {
            double sum=0,px=x+.5,pz=z+.5;
            for(int k=0;k<WAVES;k++)sum+=Math.cos(kx[k]*px+kz[k]*pz+phase[k]);
            return sum/Math.sqrt(WAVES/2.0);
        }
    }
    private static final ThreadLocal<Waves> LAST=new ThreadLocal<>();
    private static Waves waves(long salt) {
        Waves w=LAST.get();
        if(w==null||w.salt!=salt){w=new Waves(salt);LAST.set(w);}
        return w;
    }

    /** The marginal distribution of the wave sum, tabulated once: the field value at each of {@link #QUANTILES} quantiles. */
    private static final double[] QUANTILE_TABLE=buildQuantiles();
    private static double[] buildQuantiles() {
        int side=128,salts=4;double[] all=new double[side*side*salts];int n=0;
        for(int s=0;s<salts;s++) {
            var w=new Waves(0x51ED270B0000L+s*7919L);
            for(int x=0;x<side;x++)for(int z=0;z<side;z++)all[n++]=w.at(x,z);
        }
        java.util.Arrays.sort(all);
        double[] q=new double[QUANTILES];
        for(int i=0;i<QUANTILES;i++)q[i]=all[(int)((i+.5)/QUANTILES*all.length)];
        return q;
    }

    /**
     * The cover threshold of a column, uniform on [0, 1) over the plane and smooth at the 6 to 11 block scale. A pure function
     * of the column (x and z unpacked from the {@code BlockPos.asLong} position; the height bits are ignored) and the salt:
     * order independent, the same on both sides of a chunk seam, never a function of time or of iteration order.
     */
    static double threshold(long position,long salt) {
        int x=(int)(position>>38),z=(int)(position<<26>>38);
        double v=waves(salt).at(x,z);
        double[] q=QUANTILE_TABLE;
        int lo=0,hi=QUANTILES-1;
        if(v<=q[0])return .5/QUANTILES;
        if(v>=q[hi])return 1-.5/QUANTILES;
        while(hi-lo>1){int mid=(lo+hi)>>>1;if(q[mid]<=v)lo=mid;else hi=mid;}
        double t=q[hi]>q[lo]?(v-q[lo])/(q[hi]-q[lo]):0;
        return Math.min(1-1e-12,(lo+.5+t)/QUANTILES);
    }
}
