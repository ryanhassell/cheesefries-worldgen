package org.realisticworldgen.client.wind;

import org.realisticworldgen.planet.Noise;

/** One wisp: its head, a ring of the head's recent world positions, and its curl events. Pure and deterministic.
 *
 *  The head is advected every tick by the local air velocity ({@link WispField}). On top of that sit a gentle meander
 *  and up to three curls. A curl lives in a plane fixed in WORLD space at the tick it starts: it is spanned by the head's
 *  unit travel direction d and by u = normalize(d x v), v being the unit vector from the eye to the head, so the plane
 *  faces the viewer at that moment (its normal is the part of v perpendicular to d) and then stays put as the camera
 *  moves. The loop offset is added into the head position every tick, so the history ring records the loop and the trail
 *  keeps it as it drifts away. A loop is one closed turn, O(theta) = R (E sin(theta) d + h (cos(theta) - 1) u), with
 *  theta eased from 0 to 2 pi: the head leaves its line, winds once round and rejoins the same line, with the velocity
 *  continuous at both ends, so there is no kink and no lasting sideways shift. E stretches the loop along the travel. */
public final class WispPath {
    /** Is there anything solid at this point of the world? Unloaded air counts as solid. */
    public interface Solid {boolean at(double x,double y,double z);}

    private static final int SUB=WispTuning.SUBSAMPLES,CAP=(WispTuning.TRAIL_TICKS+2)*SUB+1;
    /** Peak angular speed of the eased turn in radians per tick for a loop of one tick: 2 pi times the smoothstep slope 1.5. */
    private static final double PEAK=2*Math.PI*1.5;

    private final long seed;
    private int lifetime;
    private int age;
    private double bx,by,bz,hx,hy,hz,dirX=1,dirY,dirZ;
    private boolean dying;
    private double risePending;
    private final double meanderAmp,m0x,m0y,m0z;
    private final double[] hist=new double[CAP*3];
    private int newest=-1,count,window=WispTuning.TRAIL_TICKS;
    private final int curlMinTicks;
    private final double[] vel=new double[3],meander=new double[3],meanderOld=new double[3],curlOld=new double[3];

    private final int curls;
    private final int[] cStart=new int[WispTuning.MAX_CURLS],cDur=new int[WispTuning.MAX_CURLS];
    private final double[] cElong=new double[WispTuning.MAX_CURLS],cRadius=new double[WispTuning.MAX_CURLS],cHand=new double[WispTuning.MAX_CURLS];
    private final double[] cAxes=new double[WispTuning.MAX_CURLS*6];
    private int active=-1;
    private double aElong,aRadius;
    private final double[] curl=new double[3];

    /** @param speed the wind speed at the spawn point (blocks per tick); @param turbulence 0 to 1 at the spawn point. */
    public WispPath(long seed,double x,double y,double z,double speed,double turbulence) {
        this.seed=seed;
        lifetime=WispTuning.MIN_LIFE+(int)(WispTuning.unit(seed,0,0,100)*WispTuning.LIFE_SPREAD);
        bx=hx=x;by=hy=y;bz=hz=z;
        // Lateral meander speed stays under a third of the drift, so a slow wisp never zigzags.
        meanderAmp=Math.min(WispTuning.MEANDER,WispTuning.MEANDER_LATERAL*speed*WispTuning.MEANDER_TICKS/3.75);
        meander(0,meander);m0x=meander[0];m0y=meander[1];m0z=meander[2];
        double s=Math.min(1,speed/.08);
        // The curl scales with the wind: smaller and slower at calm, wider and quicker in a gale, so it stays a loop.
        double p=Math.clamp(speed/WispTuning.CURL_FAST_SPEED,0,1);
        curlMinTicks=(int)Math.round(lerp(WispTuning.CURL_MIN_TICKS,WispTuning.CURL_FAST_MIN_TICKS,p));
        int curlMaxTicks=(int)Math.round(lerp(WispTuning.CURL_MAX_TICKS,WispTuning.CURL_FAST_MAX_TICKS,p));
        double minRadius=lerp(WispTuning.CURL_MIN_RADIUS,WispTuning.CURL_FAST_MIN_RADIUS,p),maxRadius=lerp(WispTuning.CURL_MAX_RADIUS,WispTuning.CURL_FAST_MAX_RADIUS,p);
        int n=0;
        if(WispTuning.unit(seed,0,0,101)<.30+.45*s+.20*turbulence) {
            n=1;
            if(WispTuning.unit(seed,0,0,102)<.20+.40*s+.20*turbulence) {
                n=2;
                if(WispTuning.unit(seed,0,0,103)<.10+.35*s)n=3;
            }
        }
        // Each curl needs its own window of ticks.
        int window=lifetime-WispTuning.CURL_FIRST-WispTuning.CURL_LAST_GAP;
        n=Math.min(n,window/(curlMinTicks+WispTuning.CURL_GAP));
        curls=n;
        if(n>0) {
            int slot=window/n;
            for(int i=0;i<n;i++) {
                int dur=curlMinTicks+(int)(WispTuning.unit(seed,0,i,110)*(curlMaxTicks-curlMinTicks+1));
                dur=Math.min(dur,slot-1);
                cDur[i]=dur;
                cStart[i]=WispTuning.CURL_FIRST+i*slot+(int)(WispTuning.unit(seed,0,i,111)*(slot-dur));
                cElong[i]=WispTuning.CURL_MIN_ELONGATION+WispTuning.CURL_ELONGATION_SPREAD*WispTuning.unit(seed,0,i,112);
                cRadius[i]=minRadius+(maxRadius-minRadius)*WispTuning.unit(seed,0,i,113);
                cHand[i]=WispTuning.unit(seed,0,i,114)<.5?-1:1;
            }
        }
        record(hx,hy,hz);
    }

    private static double lerp(double a,double b,double t) {return a+(b-a)*t;}

    private void meander(int a,double[] out) {
        double t=a/WispTuning.MEANDER_TICKS;
        out[0]=meanderAmp*Noise.value(seed^0x41L,t,.37,.11);
        out[1]=meanderAmp*.5*Noise.value(seed^0x42L,t,.53,.29);
        out[2]=meanderAmp*Noise.value(seed^0x43L,t,.71,.47);
    }

    /** Records the head at the end of a tick that left it where it was: SUB identical samples keep the trail's time scale. */
    private void hold() {for(int q=0;q<SUB;q++)record(hx,hy,hz);}

    private void record(double x,double y,double z) {
        newest=(newest+1)%CAP;
        hist[newest*3]=x;hist[newest*3+1]=y;hist[newest*3+2]=z;
        count=Math.min(count+1,CAP);
    }

    /** Advances one tick. Returns false once the wisp is over. {@code speedScale} is 0.4 under leaf shelter, else 1.
     *  (eyeX, eyeY, eyeZ) is the player's eye, used only to orient a curl plane at the tick the curl starts. */
    public boolean step(WispField field,double windX,double windZ,double eyeX,double eyeY,double eyeZ,long tick,double speedScale,Solid solid) {
        if(age>=lifetime)return false;
        age++;
        field.velocity(windX,windZ,bx,by,bz,tick,vel);
        // The head advects at the VISUAL speed of the wind (see WispField.visualSpeed), in the real wind's direction, with
        // the turbulence and lift keeping their share of it; leaf shelter slows it as before.
        double wind=Math.hypot(windX,windZ),k=wind>1e-9?WispField.visualSpeed(wind)/wind*speedScale:0;
        window=WispField.trailWindow(wind,speedScale);
        double sx=vel[0]*k,sy=vel[1]*k,sz=vel[2]*k;
        double speed=Math.sqrt(sx*sx+sy*sy+sz*sz);
        if(speed>1e-9) {dirX=sx/speed;dirY=sy/speed;dirZ=sz/speed;}
        if(dying) {hold();return age<lifetime;}
        if(active>=0&&age-cStart[active]>cDur[active])active=-1;
        for(int i=0;i<curls;i++)if(age==cStart[i]&&active<0)beginCurl(i,speed,wind,eyeX,eyeY,eyeZ);
        double slow=risePending>0?WispTuning.CLIMB_SPEED:1;
        double nbx=bx+sx*slow,nby=by+sy*slow,nbz=bz+sz*slow;
        if(risePending>0) {double c=Math.min(risePending,WispTuning.CLIMB_RATE);nby+=c;risePending-=c;}
        updateOffsets();
        meander(age,meander);
        double cx=nbx+meander[0]-m0x+curl[0],cy=nby+meander[1]-m0y+curl[1],cz=nbz+meander[2]-m0z+curl[2];
        // Walk the move in sub-steps of at most SUBSTEP blocks and stop at the first solid sample: a fast head cannot
        // skip a thin wall or pillar.
        double mx=cx-hx,my=cy-hy,mz=cz-hz;
        int steps=Math.max(1,(int)Math.ceil(Math.sqrt(mx*mx+my*my+mz*mz)/WispTuning.SUBSTEP));
        int hit=-1;
        for(int q=1;q<=steps;q++)if(solid.at(hx+mx*q/steps,hy+my*q/steps,hz+mz*q/steps)) {hit=q;break;}
        if(hit>0)return climb(solid,hx+mx*hit/steps,hy+my*hit/steps,hz+mz*hit/steps);
        // The history keeps SUB samples per tick, so a fast curl is still drawn round: the base and the meander move
        // linearly across the tick and the curl is evaluated at the fractional time.
        int previous=newest,previousCount=count;
        for(int q=1;q<SUB;q++) {
            double f=q/(double)SUB;
            curlAt(age-cStartOrNone()-1+f,curlOld);
            double x=bx+(nbx-bx)*f+meanderOld[0]+(meander[0]-m0x-meanderOld[0])*f+curlOld[0],
                    y=by+(nby-by)*f+meanderOld[1]+(meander[1]-m0y-meanderOld[1])*f+curlOld[1],
                    z=bz+(nbz-bz)*f+meanderOld[2]+(meander[2]-m0z-meanderOld[2])*f+curlOld[2];
            // A bend or a diagonal across a lip can put a drawn point in a third block.
            // Only those need a lookup. A climb overwrites the whole in-progress tick.
            if(!sameBlock(x,y,z,hx,hy,hz)&&!sameBlock(x,y,z,cx,cy,cz)&&solid.at(x,y,z)) {
                newest=previous;count=previousCount;
                return climb(solid,x,y,z);
            }
            record(x,y,z);
        }
        meanderOld[0]=meander[0]-m0x;meanderOld[1]=meander[1]-m0y;meanderOld[2]=meander[2]-m0z;
        bx=nbx;by=nby;bz=nbz;hx=cx;hy=cy;hz=cz;
        record(hx,hy,hz);
        return true;
    }

    private static boolean sameBlock(double x,double y,double z,double a,double b,double c) {
        return Math.floor(x)==Math.floor(a)&&Math.floor(y)==Math.floor(b)&&Math.floor(z)==Math.floor(c);
    }

    private boolean climb(Solid solid,double px,double py,double pz) {
        double need=-1;
        for(int q=1;q<=2*(int)WispTuning.MAX_RISE;q++)if(!solid.at(px,py+.5*q,pz)) {need=.5*q;break;}
        // Keep the climb vertical at the last clear head. Applying a new curl or meander
        // here can carry the trail straight through the face even with the base held still.
        double c=Math.min(need+WispTuning.CLEARANCE,WispTuning.CLIMB_RATE);
        if(need<0||(Math.floor(hy)!=Math.floor(hy+c)&&solid.at(hx,hy+c,hz))) {
            // Too high or blocked from above. Keep the last clear point and fade.
            fadeOut();
            hold();
            return true;
        }
        risePending=need+WispTuning.CLEARANCE-c;
        for(int q=1;q<=SUB;q++)record(hx,hy+c*q/SUB,hz);
        hy+=c;
        // Rebase at the lifted head so the next free tick resumes without a catch-up jump.
        meanderOld[0]=meander[0]-m0x;meanderOld[1]=meander[1]-m0y;meanderOld[2]=meander[2]-m0z;
        bx=hx-meanderOld[0]-curl[0];by=hy-meanderOld[1]-curl[1];bz=hz-meanderOld[2]-curl[2];
        return true;
    }

    private void beginCurl(int i,double speed,double wind,double eyeX,double eyeY,double eyeZ) {
        double vx=hx-eyeX,vy=hy-eyeY,vz=hz-eyeZ,vl=Math.sqrt(vx*vx+vy*vy+vz*vz);
        if(vl>1e-9) {vx/=vl;vy/=vl;vz/=vl;} else {vx=0;vy=0;vz=1;}
        double ux=dirY*vz-dirZ*vy,uy=dirZ*vx-dirX*vz,uz=dirX*vy-dirY*vx,ul=Math.sqrt(ux*ux+uy*uy+uz*uz);
        if(ul<WispTuning.CURL_PLANE_MIN) {
            // Looking along the travel: world up, made perpendicular to d.
            double k=dirY;
            ux=-dirX*k;uy=1-dirY*k;uz=-dirZ*k;
            ul=Math.sqrt(ux*ux+uy*uy+uz*uz);
            if(ul<1e-6) {ux=1;uy=0;uz=0;ul=1;}
        }
        ux/=ul;uy/=ul;uz/=ul;
        // The head must swing at least 1.5 times faster than it drifts or the loop would not close: shorten, then widen.
        int dur=cDur[i];
        double radius=cRadius[i],elong=cElong[i];
        double need=WispTuning.CURL_SPEED_RATIO*speed;
        // The fastest allowed loop at this wind: the duration floor shrinks as the wind grows.
        double p=Math.clamp(wind/WispTuning.CURL_FAST_SPEED,0,1);
        int minDur=(int)Math.round(lerp(WispTuning.CURL_MIN_TICKS,WispTuning.CURL_FAST_MIN_TICKS,p));
        if(need>0&&radius*elong*PEAK/dur<need)dur=Math.max(minDur,Math.min(dur,(int)Math.floor(radius*elong*PEAK/need)));
        double peak=PEAK/dur;
        if(radius*elong*peak<need)radius=Math.min(WispTuning.CURL_RADIUS_LIMIT,need/(elong*peak));
        cDur[i]=dur;cRadius[i]=radius;
        active=i;aElong=elong;aRadius=radius;
        int a=i*6;
        cAxes[a]=dirX;cAxes[a+1]=dirY;cAxes[a+2]=dirZ;cAxes[a+3]=ux;cAxes[a+4]=uy;cAxes[a+5]=uz;
    }

    /** Evaluates the active curl's offset this tick: one eased, closed turn in the curl's world plane. */
    private void updateOffsets() {
        if(active>=0&&age-cStart[active]>cDur[active])active=-1;
        curlAt(age-cStartOrNone(),curl);
    }

    private int cStartOrNone() {return active>=0?cStart[active]:age;}

    /** The active curl's offset k ticks after its start (k may be fractional); zero outside the loop. */
    private void curlAt(double k,double[] out) {
        if(active<0||k<=0||k>=cDur[active]) {out[0]=out[1]=out[2]=0;return;}
        int i=active;
        double f=k/cDur[i],theta=2*Math.PI*f*f*(3-2*f);
        double along=aRadius*aElong*Math.sin(theta),across=aRadius*cHand[i]*(Math.cos(theta)-1);
        int a=i*6;
        for(int c=0;c<3;c++) out[c]=along*cAxes[a+c]+across*cAxes[a+3+c];
    }

    private static double smooth(double t) {t=Math.clamp(t,0,1);return t*t*(3-2*t);}

    // --- reading the state ---
    public int age() {return age;}
    public int lifetime() {return lifetime;}
    /** How many recorded ticks of trail are shown now (8 to 44): the trail is 3 + 40 v blocks long. */
    public int window() {return window;}
    /** The q-th (1 to SUBSAMPLES) recorded sample of the tick just stepped, written to out={x,y,z}; q = SUBSAMPLES is the head. */
    public void sample(int q,double[] out) {
        int i=(newest-(SUB-q)+CAP*2)%CAP;
        out[0]=hist[i*3];out[1]=hist[i*3+1];out[2]=hist[i*3+2];
    }
    public boolean dying() {return dying;}
    public double headX() {return hx;}
    public double headY() {return hy;}
    public double headZ() {return hz;}
    public int curlCount() {return curls;}
    public int curlStart(int i) {return cStart[i];}
    public int curlDuration(int i) {return cDur[i];}
    /** The curl's fixed world plane once it has begun: {d.x,d.y,d.z,u.x,u.y,u.z}. */
    public double[] curlAxes(int i) {return java.util.Arrays.copyOfRange(cAxes,i*6,i*6+6);}
    /** Fades the wisp out early (an obstacle above, a roof, too far away): it finishes within the fade-out time. */
    public void fadeOut() {
        lifetime=Math.min(lifetime,age+WispTuning.FADE_OUT);
        dying=true;
    }

    /** Fade in over 12 ticks and out over 30, 0 to 1. */
    public double fade(float partial) {
        double a=age+partial;
        return smooth(a/WispTuning.FADE_IN)*smooth((lifetime-a)/WispTuning.FADE_OUT);
    }

    /** The drawn trail, oldest first: up to 8 to 44 ticks of the head (4 samples a tick), each vertex interpolated between
     *  its own positions one tick apart. Returns the vertex count. */
    public int fill(double[] x,double[] y,double[] z,float partial) {
        int v=Math.min(count-SUB,Math.min(window*SUB+1,CAP-SUB));
        if(v<1)return 0;
        double p=Math.clamp(partial,0,1);
        for(int m=0;m<v;m++) {
            int a=(newest-m+CAP*2)%CAP,b=(newest-m-SUB+CAP*2)%CAP,j=v-1-m;
            x[j]=hist[b*3]+(hist[a*3]-hist[b*3])*p;
            y[j]=hist[b*3+1]+(hist[a*3+1]-hist[b*3+1])*p;
            z[j]=hist[b*3+2]+(hist[a*3+2]-hist[b*3+2])*p;
        }
        return v;
    }
}
