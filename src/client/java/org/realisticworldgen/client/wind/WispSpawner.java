package org.realisticworldgen.client.wind;

/** How many wisps there should be, how fast they arrive and where they appear. Pure, no Minecraft classes. */
public final class WispSpawner {
    private WispSpawner() {}

    /** Target number of live wisps for a wind speed (blocks per tick), before the particle setting is applied. */
    public static double target(double v) {
        double[] x=WispTuning.KNOT_SPEED,y=WispTuning.KNOT_COUNT;
        if(!(v>0))return 0;
        if(v<WispTuning.TINY_SPEED)return WispTuning.TINY_COUNT*v/WispTuning.TINY_SPEED;
        if(v<x[0])return WispTuning.TINY_COUNT+(y[0]-WispTuning.TINY_COUNT)*(v-WispTuning.TINY_SPEED)/(x[0]-WispTuning.TINY_SPEED);
        int last=x.length-1;
        if(v>=x[last])return y[last];
        int k=0;
        while(v>=x[k+1])k++;
        double h=x[k+1]-x[k],t=(v-x[k])/h;
        double t2=t*t,t3=t2*t;
        return (2*t3-3*t2+1)*y[k]+(t3-2*t2+t)*h*slope(k)+(-2*t3+3*t2)*y[k+1]+(t3-t2)*h*slope(k+1);
    }

    /** Monotone (Fritsch-Carlson) tangent at a knot of the main curve. */
    private static double slope(int k) {
        double[] x=WispTuning.KNOT_SPEED,y=WispTuning.KNOT_COUNT;
        int last=x.length-1;
        if(k==0)return (y[1]-y[0])/(x[1]-x[0]);
        if(k==last)return (y[last]-y[last-1])/(x[last]-x[last-1]);
        double h0=x[k]-x[k-1],h1=x[k+1]-x[k],d0=(y[k]-y[k-1])/h0,d1=(y[k+1]-y[k])/h1;
        if(d0*d1<=0)return 0;
        double w1=2*h1+h0,w2=h1+2*h0;
        return (w1+w2)/(w1/d0+w2/d1);
    }

    /** The target scaled by the particle setting and capped at the hard maximum. */
    public static double target(double v,double particleScale) {
        return Math.min(WispTuning.MAX_LIVE,target(v))*particleScale;
    }

    /** The gust pulse on the spawn rate: the gust envelope over its mean, held to the +-35 percent band. */
    public static double pulse(double gust) {
        return Math.clamp(gust/WispTuning.GUST_MEAN,WispTuning.GUST_LOW,WispTuning.GUST_HIGH);
    }

    /** Expected spawns this tick: replace the dying and make up the shortfall, shaped by pulse, weather and shelter. */
    public static double rate(double target,int live,double pulse,double weather,double shelter) {
        if(live>=WispTuning.MAX_LIVE)return 0;
        double e=target/WispTuning.MEAN_LIFE+(target-live)/WispTuning.REFILL_TICKS;
        return Math.min(WispTuning.MAX_SPAWN_PER_TICK,Math.max(0,e)*pulse*weather*shelter);
    }

    /** How many wisps to spawn this tick, from one uniform random number: never more than two. */
    public static int count(double target,int live,double pulse,double weather,double shelter,double u) {
        double e=rate(target,live,pulse,weather,shelter);
        int n=(int)Math.floor(e);
        if(u<e-n)n++;
        return Math.min(WispTuning.MAX_SPAWN_PER_TICK,n);
    }

    /** A spawn offset from the eye, written to out={dx,dy,dz}. Five uniform numbers choose it. Between 3 and 26
     *  blocks away (up to 30 upwind in fast wind), weighted to the view cone but all round, 0 to 7 blocks above the eye, upwind more than downwind. */
    public static void offset(double lookX,double lookZ,double windX,double windZ,double u1,double u2,double u3,double u4,double u5,double[] out) {
        double look=Math.hypot(lookX,lookZ);
        double fx,fz;
        if(look>1e-6) {fx=lookX/look;fz=lookZ/look;}
        else {double w=Math.hypot(windX,windZ);if(w>1e-9) {fx=windX/w;fz=windZ/w;} else {fx=0;fz=1;}}
        double r=WispTuning.NEAR+(WispTuning.FAR-WispTuning.NEAR)*Math.pow(u1,1.3);
        double theta=u3<WispTuning.CONE_SHARE?(u2*2-1)*WispTuning.CONE_HALF_ANGLE:(u2*2-1)*Math.PI;
        double c=Math.cos(theta),s=Math.sin(theta);
        double dx=(fx*c-fz*s)*r,dz=(fx*s+fz*c)*r;
        double w=Math.hypot(windX,windZ);
        if(w>1e-9) {
            double wx=windX/w,wz=windZ/w,along=dx*wx+dz*wz;
            if(along>0&&u4<WispTuning.UPWIND_FLIP) {dx-=2*along*wx;dz-=2*along*wz;}
        }
        if(w>1e-9) {
            // Fast wind: reach farther upwind so the wisps cross the view instead of leaving it at once.
            double wx=windX/w,wz=windZ/w;
            if(dx*wx+dz*wz<0) {
                double t=Math.clamp((w-WispTuning.UPWIND_FROM)/(WispTuning.UPWIND_TO-WispTuning.UPWIND_FROM),0,1);
                double f=1+(WispTuning.UPWIND_FAR/WispTuning.FAR-1)*t;
                dx*=f;dz*=f;
            }
        }
        out[0]=dx;out[1]=WispTuning.MAX_ABOVE*Math.pow(u5,1.2);out[2]=dz;
    }
}
