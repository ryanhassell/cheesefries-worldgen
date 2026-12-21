package org.realisticworldgen.client;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import org.realisticworldgen.atlas.MapRaster;

/** The survey remains discrete for picking. Only water and the extent of the
 * survey are contoured for print. All land shares one unruled sheet. */
final class AtlasPress {
    private static final int WATER=7,FIELD=8,SNOW=9;
    private static final int LAND_INK=0xffe6c887;
    // One page texel is one ink pixel, for both the pen and every sprite.
    private static final int TILE=16;
    private int[] scratch,coverage;
    // Pool classification is finished before printing, so reuse its buffer
    // for the footprint of each accepted sprite.
    private static final byte OCCUPIED=4;
    private byte[] pools;
    private record Stamp(int x,int y,int key,int kind) {}

    // Low channel is water, high channel is measured area. Keep the layers
    // separate so an unexplored coast never gains an invented shoreline.
    private void contours(byte[] mask,int n,int r) {
        if(coverage==null||coverage.length!=mask.length) {
            coverage=new int[mask.length];
            scratch=new int[mask.length];
        }
        for(int i=0;i<mask.length;i++)
            coverage[i]=mask[i]==0?0:mask[i]==WATER?0xff00ff:0xff0000;
        // At a four-way corner the water samples can touch diagonally. A
        // simple blur pinches the two banks together. Join the measured
        // corners before filtering, never writing into unknown territory.
        int reach=Math.max(2,(r*5+1)/2);
        for(int y=1;y<n;y++) for(int x=1;x<n;x++) {
            int p=y*n+x;
            boolean nw=mask[p-n-1]==WATER,ne=mask[p-n]==WATER;
            if(nw==ne||nw!=(mask[p]==WATER)||ne!=(mask[p-1]==WATER)) continue;
            if(mask[p]==0||mask[p-1]==0||mask[p-n]==0||mask[p-n-1]==0) continue;
            for(int j=0;j<reach;j++) for(int i=0;i<reach-j;i++) {
                int u=nw?x+i:x-1-i,v=nw?x-1-i:x+i;
                if(y>j&&u>=0&&u<n) {
                    int a=(y-1-j)*n+u;
                    if(mask[a]!=0) coverage[a]=0xff00ff;
                }
                if(y+j<n&&v>=0&&v<n) {
                    int b=(y+j)*n+v;
                    if(mask[b]!=0) coverage[b]=0xff00ff;
                }
            }
        }
        for(int pass=0;pass<2;pass++) {
            sweep(coverage,scratch,n,r,1,n);
            sweep(scratch,coverage,n,r,n,1);
        }
    }
    private static void sweep(int[] in,int[] out,int n,int r,int step,int line) {
        int width=2*r+1;
        for(int j=0;j<n;j++) {
            int base=j*line,sum=(r+1)*in[base];
            for(int i=1;i<=r;i++) sum+=in[base+i*step];
            for(int i=0;i<n;i++) {
                out[base+i*step]=(((sum>>>16)+r)/width<<16)|((sum&65535)+r)/width;
                sum+=in[base+Math.min(n-1,i+r+1)*step]-in[base+Math.max(0,i-r)*step];
            }
        }
    }

    // Print a staircase of square pen marks. One block of dark ink sits on
    // dry ground, so even a one-mark stream keeps its blue centre. Light
    // catches north- and west-facing banks, not the full perimeter.
    private static int coast(int[] edge,int p,int n,int x,int y) {
        int k=edge[p];
        if(k==0) return LAND_INK;
        int left=x>0?edge[p-1]:0,right=x+1<n?edge[p+1]:0;
        int top=y>0?edge[p-n]:0,bottom=y+1<n?edge[p+n]:0;
        if(k==2) {
            if((top==1&&bottom==2)||(left==1&&right==2)) return 0xffa7c9aa;
            if(bottom==1||right==1) return 0xff57948b;
            return 0xff68a29b;
        }
        if(top==2||left==2) return 0xff385d55;
        if(bottom==2||right==2) return 0xff615537;
        if((y>=2&&edge[p-2*n]==2)||(x>=2&&edge[p-2]==2))
            return 0xfff6dea2;
        return LAND_INK;
    }

    private static int key(int x,int z) {
        int a=x*0x92837111+z*0x689824ef;
        a=(a^(a>>>16))*0x7feb352d;
        return a^(a>>>15);
    }

    // Zoom changes how many impressions describe a stand of trees, never
    // their pixel size. Distant stands read as a grove.
    static double density(double span) {
        return 11+15/(1+span/840.0);
    }
    private static boolean wooded(int k) {return k==3||k==4;}
    private static boolean water(int contour) {return (contour&255)*255>=(contour>>>16)*121;}

    private ArrayList<Stamp> plan(int n,MapRaster.Camera c,byte[] mask) {
        double across=density(c.span());
        double pitch=n/across;
        int step=Integer.highestOneBit(Math.max(1,(int)(c.span()/across)));
        double unit=step*n/c.span();
        double x0=(c.centerX()-c.span()/2)/step,z0=(c.centerZ()-c.span()/2)/step;
        int ix=(int)Math.floor(x0),iz=(int)Math.floor(z0);
        int count=(int)Math.ceil(n/unit)+2;
        var candidates=new ArrayList<Stamp>();
        for(int j=iz-1;j<=iz+count;j++) for(int i=ix-1;i<=ix+count;i++) {
            int h=key(i,j);
            int x=(int)Math.floor((i-x0+.5+((h&255)-128)*.00345)*unit);
            int y=(int)Math.floor((j-z0+.5+(((h>>>8)&255)-128)*.00345)*unit);
            if(x<0||y<0||x>=n||y>=n) continue;
            int p=y*n+x,k=mask[p];
            if(k==0||scratch[p]==0) continue;
            if(scratch[p]==2) k=WATER;
            else if(k==WATER) k=FIELD;
            candidates.add(new Stamp(x,y,h,k));
        }
        // Deterministic priority means dragging does not reshuffle the woods.
        // Rare landforms take precedence over ordinary ground cover.
        candidates.sort(Comparator.<Stamp>comparingInt(s->s.kind>=10?0:1).thenComparingInt(Stamp::key));
        var chosen=new ArrayList<Stamp>();
        next: for(var s:candidates) {
            double spacing=pitch*(wooded(s.kind)?.77:s.kind==WATER?1.23:s.kind==FIELD?1.04:.90);
            for(var prior:chosen) {
                int dx=s.x-prior.x,dy=s.y-prior.y;
                if(dx*dx+dy*dy<spacing*spacing) continue next;
            }
            chosen.add(s);
        }
        chosen.sort(Comparator.<Stamp>comparingInt(s->s.kind>=10?0:s.kind==WATER?2:1).thenComparingInt(Stamp::y));
        return chosen;
    }

    // Check the entire neighbourhood, including diagonal banks and single-
    // pixel channels. Sampling only the four tips misses narrow bends.
    private boolean clear(int x,int y,int n,int radius,int terrain) {
        for(int j=Math.max(0,y-radius);j<=Math.min(n-1,y+radius);j++) {
            int dy=j-y;
            for(int i=Math.max(0,x-radius);i<=Math.min(n-1,x+radius);i++) {
                int dx=i-x;
                if(dx*dx+dy*dy<=radius*radius&&scratch[j*n+i]!=terrain) return false;
            }
        }
        return true;
    }

    private void stamp(int n,int[] out,byte[] mask,Stamp s,
                       int[] sprites,int[] special,int[] fields,int[] banks) {
        int k=s.kind,pick=(s.key>>>16)&15;
        int[] sheet=sprites;
        int slot=k-1;
        if(k==WATER) {
            if(pick<11&&banks!=null) {sheet=banks;slot=2;}
            // Ripples belong on open water, never on a bank.
            if(!clear(s.x,s.y,n,TILE/2,2)) return;
        } else if(k>=10) {
            sheet=special;slot=k-10;
        } else if(!clear(s.x,s.y,n,wooded(k)?10:7,1)) {
            // Leave space beside a channel. Where there is a dry ledge,
            // place a whole small bank detail in place of a tree or hill.
            if(k==SNOW||banks==null||pick>=6||!clear(s.x,s.y,n,4,1)) return;
            sheet=banks;slot=pick&1;
        } else if(k==FIELD||k==SNOW) {
            if(k==FIELD&&pick<5&&banks!=null) {sheet=banks;slot=3;}
            else {sheet=fields;slot=k==SNOW?1:0;}
        } else if(wooded(k)&&pick<8&&fields!=null) {
            sheet=fields;slot=k==3?3:2;
        }
        if(sheet==null) return;
        int width=sheet.length/TILE;
        int left=s.x-TILE/2,top=s.y-TILE/2;
        // Accept or reject the impression as a whole. Once placed, its ink
        // is above the bank and water. Nothing cuts a canopy or a peak in half.
        if(left<0||top<0||left+TILE>n||top+TILE>n) return;
        for(int pass=0;pass<2;pass++) {
            for(int y=0;y<TILE;y++) {
                int row=y*width+slot*TILE;
                for(int x=0;x<TILE;x++) {
                    int rgba=sheet[row+x];
                    if((rgba>>>24)<128) continue;
                    int p=(top+y)*n+left+x;
                    if(pass==0) {
                        if(mask[p]==0||pools[p]==OCCUPIED) return;
                        if(k==WATER&&scratch[p]!=2) return;
                    } else {
                        out[p]=rgba;
                        pools[p]=OCCUPIED;
                    }
                }
            }
        }
    }

    // Expose the actual bound page through the outside of the chart. A soft
    // corner has no horizontal or vertical stroke, even over a solid ocean.
    static int[] margin(int n) {
        int[] weight=new int[n];
        for(int x=0;x<n;x++) {
            double t=Math.min(1,Math.min(x,n-1-x)*9.0/n);
            weight[x]=(int)Math.round(255*t*t*(3-2*t));
        }
        return weight;
    }

    // A partially returned survey page must feather too. Measure the distance
    // inward from gaps, separately from the fixed edge of the book.
    private void feather(int n,byte[] mask,int[] out) {
        int[] fade=margin(n);
        int reach=Math.max(4,n/13);
        for(int p=0,y=0;y<n;y++) for(int x=0;x<n;x++,p++) {
            int d=x==0?reach:Math.min(reach,scratch[p-1]+1);
            if(y>0) d=Math.min(d,scratch[p-n]+1);
            scratch[p]=mask[p]==0?0:d;
        }
        for(int p=out.length-1,y=n-1;y>=0;y--) for(int x=n-1;x>=0;x--,p--) {
            int d=scratch[p];
            if(x+1<n) d=Math.min(d,scratch[p+1]+1);
            if(y+1<n) d=Math.min(d,scratch[p+n]+1);
            scratch[p]=d;
            int amount=fade[x]*fade[y]/255;
            if(d<reach) {
                float t=d/(float)reach;
                amount=Math.round(amount*t*t*(3-2*t));
            }
            out[p]=(out[p]&0xffffff)|(amount<<24);
        }
    }

    // Offset the pen along the route, in world blocks. Two crossing sets of
    // bearings carry parallel banks together through bends. The slow stroke
    // follows a reach and the short stroke cuts small shelves into its banks.
    // This is a chart convention only. The cursor and pins still use the survey.
    private static double stroke(double blocks,int period,int salt) {
        double at=blocks/period;
        int a=(int)Math.floor(at);
        double t=at-a;
        t=t*t*(3-2*t);
        double from=(key(a,salt)&65535)/32768.0-1;
        double to=(key(a+1,salt)&65535)/32768.0-1;
        return from+t*(to-from);
    }
    private record Guide(int[] bend,int[] bank) {}
    private static Guide guide(int n,MapRaster.Camera c,double centre,int salt,double weight) {
        double dots=n/c.span();
        double offset=centre*dots-n*.5;
        int[] bend=new int[n],bank=new int[n];
        for(int i=0;i<n;i++) {
            double b=(i+offset)/dots;
            // Alternate the side of the cut bank, but vary the length and
            // strength of each reach so tributaries do not look like rulers.
            double run=(b+stroke(b,71,salt)*12)/(salt==41?29:38);
            int segment=(int)Math.floor(run);
            double t=run-segment;
            t=t*t*(3-2*t);
            double a=4.5+(key(segment,salt)&255)/64.0;
            double z=4.5+(key(segment+1,salt)&255)/64.0;
            double bendAt=(a-(a+z)*t)*((segment&1)==0?1:-1);
            bend[i]=(int)Math.round(dots*weight*(bendAt+stroke(b,17,salt+1)*1.6));
            bank[i]=(int)Math.round(dots*weight*stroke(b,13,salt+2)*1.55);
        }
        return new Guide(bend,bank);
    }

    // A pool known from just one sample has no downstream course. Keep its
    // outline anchored to that observation. A diagonal counts as connected.
    private void findPools(int n,int span) {
        if(pools==null||pools.length!=coverage.length) pools=new byte[coverage.length];
        for(int i=0;i<pools.length;i++) pools[i]=(byte)((coverage[i]&255)>0&&water(coverage[i])?1:0);
        for(int p=0;p<pools.length;p++) {
            if(pools[p]!=1) continue;
            int count=1,west=n,east=0,north=n,south=0;
            scratch[0]=p;
            pools[p]=2;
            for(int j=0;j<count;j++) {
                int at=scratch[j],x=at%n,y=at/n;
                west=Math.min(west,x);east=Math.max(east,x);
                north=Math.min(north,y);south=Math.max(south,y);
                for(int row=Math.max(0,y-1);row<=Math.min(n-1,y+1);row++) {
                    int stop=row*n+Math.min(n-1,x+1);
                    for(int t=row*n+Math.max(0,x-1);t<=stop;t++) if(pools[t]==1) {
                        scratch[count++]=t;
                        pools[t]=2;
                    }
                }
            }
            if(east-west<span&&south-north<span)
                for(int j=0;j<count;j++) pools[scratch[j]]=3;
        }
    }

    // Navigation marks are drawn live. Leave their footprints free of decoration,
    // but preserve the coastline underneath them. Reject a whole tree, never part of it.
    private void reserve(int n,MapRaster.Camera c,List<MapRaster.Marker> markers) {
        for(var marker:markers) {
            var p=WrappedMap.screen(n,c,marker.x(),marker.z());
            if(p[3]<=0) continue;
            boolean flag=marker.shape()==MapRaster.Marker.Shape.WAYPOINT;
            int x=Math.clamp((int)p[0]-(flag?3:8),0,n-16)+8;
            int y=Math.clamp((int)p[1]-(flag?14:8),0,n-16)+8;
            int pad=switch(marker.shape()) {
                case OTHER -> 5;
                case PLAYER -> 10;
                default -> 9;
            };
            for(int row=Math.max(0,y-pad);row<Math.min(n,y+pad);row++)
                java.util.Arrays.fill(pools,row*n+Math.max(0,x-pad),row*n+Math.min(n,x+pad),OCCUPIED);
        }
    }

    void print(int n,MapRaster.Camera c,byte[] mask,int[] out,
               int[] sprites,int[] special,int[] fields,int[] banks) {
        print(n,c,mask,out,sprites,special,fields,banks,false,List.of());
    }
    synchronized void print(int n,MapRaster.Camera c,byte[] mask,int[] out,
                            int[] sprites,int[] special,int[] fields,int[] banks,boolean local,List<MapRaster.Marker> markers) {
        double cell=16.0*(1<<c.level())*n/c.span();
        // Reduce smoothing and decorative meander as real shore detail emerges.
        double weight=local?Math.clamp((c.span()-80)/432.0,0,1):1;
        int radius=Math.clamp(Math.round(cell*(local?.07+.10*weight:.32)),1,Math.min(24,n/12));
        contours(mask,n,radius);
        findPools(n,Math.max(2,(int)Math.ceil(cell*1.35)));
        var east=guide(n,c,c.centerX(),41,weight);
        var south=guide(n,c,c.centerZ(),129,weight);
        for(int y=0,p=0;y<n;y++) for(int x=0;x<n;x++,p++) {
            int u=Math.clamp(x+south.bend[y]+east.bank[x],0,n-1);
            int v=Math.clamp(y+east.bend[x]+south.bank[y],0,n-1);
            int sample=v*n+u;
            if(pools[p]==3||pools[sample]==3) sample=p;
            scratch[p]=(coverage[sample]>>>16)==0?0:pools[sample]!=0?2:1;
        }
        for(int y=0,p=0;y<n;y++) for(int x=0;x<n;x++,p++)
            out[p]=coast(scratch,p,n,x,y);
        reserve(n,c,markers);
        for(var s:plan(n,c,mask)) stamp(n,out,mask,s,sprites,special,fields,banks);
        feather(n,mask,out);
    }
}
