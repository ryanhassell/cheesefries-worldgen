package org.realisticworldgen.client;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import org.realisticworldgen.atlas.MapRaster;
import org.realisticworldgen.atlas.AtlasSample;
import org.realisticworldgen.atlas.AtlasStore;

/** The survey remains discrete for picking. Only water and the extent of the
 * survey are contoured for print. All land shares one unruled sheet. */
final class AtlasPress {
    private static final int WATER=7,FIELD=8,SNOW=9;
    private static final int LAND_INK=0xffe6c887;
    // One page texel is one ink pixel, for both the pen and every sprite.
    private static final int TILE=16;
    private final int[][] plates;
    private final int[] variants;
    AtlasPress() {this(null,null,null,null);}
    AtlasPress(int[] cascades,int[] wildlands,int[] landforms) {
        this(cascades,wildlands,landforms,null);
    }
    AtlasPress(int[] cascades,int[] wildlands,int[] landforms,int[] variants) {
        this(cascades,wildlands,landforms,variants,null);
    }
    AtlasPress(int[] cascades,int[] wildlands,int[] landforms,int[] variants,int[] grasses) {
        plates=new int[][]{cascades,wildlands,landforms,grasses};
        this.variants=variants;
    }
    // Bit 6 preserves the measured water shape independently of the biome stamp.
    static boolean wet(int kind) {return kind==WATER||(kind&64)!=0;}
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
            coverage[i]=mask[i]==0?0:wet(mask[i])?0xff00ff:0xff0000;
        // At a four-way corner the water samples can touch diagonally. A
        // simple blur pinches the two banks together. Join the measured
        // corners before filtering, never writing into unknown territory.
        int reach=Math.max(2,(r*5+1)/2);
        for(int y=1;y<n;y++) for(int x=1;x<n;x++) {
            int p=y*n+x;
            boolean nw=wet(mask[p-n-1]),ne=wet(mask[p-n]);
            if(nw==ne||nw!=(wet(mask[p]))||ne!=(wet(mask[p-1]))) continue;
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
    private static int coast(int[] edge,int p,int n,int x,int y,boolean clearRiver) {
        int k=edge[p];
        if(k==0) return LAND_INK;
        int left=x>0?edge[p-1]:0,right=x+1<n?edge[p+1]:0;
        int top=y>0?edge[p-n]:0,bottom=y+1<n?edge[p+n]:0;
        if(k==2) {
            if((top==1&&bottom==2)||(left==1&&right==2)) return 0xffa7c9aa;
            if(bottom==1||right==1) return 0xff57948b;
            return clearRiver?0xff60b5b2:0xff68a29b;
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
    private static boolean wooded(int k) {return k==3||k==4||k>=26&&k<=30||k==32;}
    private static boolean water(int contour) {return (contour&255)*255>=(contour>>>16)*121;}

    private record Candidate(Stamp stamp,int rank) {}

    // Rank the patch, not the whole viewport. A small meadow among peaks gets
    // the first impression, even if the same symbol also fills a distant plain.
    private static int rank(byte[] mask,int n,int x,int y,int k,int stride) {
        if(k==WATER) return 5;
        int same=0,known=0;
        for(int j=-2;j<=2;j++) for(int i=-2;i<=2;i++) {
            int u=x+i*stride,v=y+j*stride;
            if(u<0||v<0||u>=n||v>=n) continue;
            int other=mask[v*n+u]&63;
            if(other==0) continue;
            known++;
            if(other==k) same++;
        }
        if(k==FIELD&&same*3<=known) return -1;
        if(ridge(k)) return 3;
        if(same*6<=known) return 0;
        if(same*3<=known) return 1;
        return k>=10&&k!=AtlasInk.PLAINS?2:3;
    }

    // Reuse the finished contour buffer for a summed area of unexplored
    // paper and reserved ink. Don't let an unprintable site crowd out a peer.
    private void obstacles(int n,byte[] mask) {
        for(int y=0,p=0;y<n;y++) {
            int row=0;
            for(int x=0;x<n;x++,p++) {
                if(mask[p]==0||pools[p]==OCCUPIED) row++;
                coverage[p]=row+(y==0?0:coverage[p-n]);
            }
        }
    }
    private boolean room(int n,int x,int y) {
        int left=x-TILE/2-1,top=y-TILE/2-1;
        int right=left+TILE,bottom=top+TILE;
        int count=coverage[bottom*n+right];
        if(left>=0) count-=coverage[bottom*n+left];
        if(top>=0) count-=coverage[top*n+right];
        if(left>=0&&top>=0) count+=coverage[top*n+left];
        return count==0;
    }

    private ArrayList<Stamp> plan(int n,MapRaster.Camera c,byte[] mask,List<AtlasStore.Cell> points) {
        double across=density(c.span()),pitch=n/across;
        double step=Integer.highestOneBit(Math.max(1,(int)(c.span()/across)));
        boolean wrap=c.surface().latitudeLongitude()&&c.surface().wrapsX()&&c.surface().wrapsZ();
        int period=Math.max(1,(int)Math.round(c.side()/step));
        if(wrap) step=c.side()/(double)period;
        double unit=step*n/c.span();
        double x0=(c.centerX()-c.span()/2)/step,z0=(c.centerZ()-c.span()/2)/step;
        int ix=(int)Math.floor(x0),iz=(int)Math.floor(z0);
        int count=(int)Math.ceil(n/unit);
        int stride=Math.max(TILE/2,(int)Math.round(.65*pitch));
        obstacles(n,mask);
        var candidates=new ArrayList<Candidate>();
        int[] at=new int[64],score=new int[64];
        // Anchor the jitter to world coordinates, including across the seam.
        // Each biome inside the cell gets a chance, even between grid points.
        for(int j=iz;j<=iz+count;j++) for(int i=ix;i<=ix+count;i++) {
            int h=wrap?key(Math.floorMod(i,period),Math.floorMod(j,period)):key(i,j);
            int ax=(int)Math.floor((i-x0+.5+((h&255)-128)*.00345)*unit);
            int ay=(int)Math.floor((j-z0+.5+(((h>>>8)&255)-128)*.00345)*unit);
            int l=Math.max(TILE/2,(int)Math.ceil((i-x0)*unit-.5));
            int r=Math.min(n-TILE/2+1,(int)Math.ceil((i+1-x0)*unit-.5));
            int t=Math.max(TILE/2,(int)Math.ceil((j-z0)*unit-.5));
            int b=Math.min(n-TILE/2+1,(int)Math.ceil((j+1-z0)*unit-.5));
            long seen=0;
            for(int y=t;y<b;y++) for(int x=l;x<r;x++) {
                int p=y*n+x,k=mask[p]&63;
                if(k==0||scratch[p]==0||!room(n,x,y)) continue;
                if(scratch[p]==2) {
                    if(!wet(mask[p])||wooded(k)) continue;
                } else if(k==WATER||k>=18&&k<=24) continue;
                int dx=x-ax,dy=y-ay,d=dx*dx+dy*dy;
                long bit=1L<<k;
                if((seen&bit)!=0&&d>=score[k]) continue;
                at[k]=p;
                score[k]=d;
                seen|=bit;
            }
            for(;seen!=0;seen&=seen-1) {
                int k=Long.numberOfTrailingZeros(seen),x=at[k]%n,y=at[k]/n;
                int rank=rank(mask,n,x,y,k,stride);
                if(k==WATER&&!clear(x,y,n,TILE/2,2)) continue;
                if(wooded(k)&&!clear(x,y,n,10,1)) continue;
                if(((k<10&&k!=WATER)||k==AtlasInk.PLAINS)&&!clear(x,y,n,7,1)) continue;
                candidates.add(new Candidate(new Stamp(x,y,h,k),rank));
            }
        }
        // Each group starts on a surveyed world anchor. Leave a gutter around
        // the whole group, rather than pushing its individual marks apart.
        relief(n,c,points,wrap);
        candidates.sort(Comparator.comparingInt(Candidate::rank)
                .thenComparingInt(a->ridge(a.stamp.kind)?-coverage[a.stamp.y*n+a.stamp.x]:0)
                .thenComparingInt(a->a.stamp.key));
        var chosen=new ArrayList<Stamp>();
        for(var candidate:candidates) {
            var s=candidate.stamp;
            boolean chain=ridge(s.kind),trees=wooded(s.kind);
            // Tight impressions within a ridge, copse or patch of grass. At
            // wide scales leave more space between groups, especially on water.
            boolean grass=s.kind==AtlasInk.PLAINS||s.kind==FIELD;
            double gap=chain?Math.max(27,1.40*pitch):trees?Math.max(26,1.46*pitch)
                    :grass?Math.max(27,1.53*pitch):s.kind==WATER?Math.max(47,2.8*pitch)
                    :Math.max(27,1.6*pitch);
            int start=chosen.size();
            if(!space(chosen,start,s,gap)) continue;
            chosen.add(s);
            if(!chain&&!trees&&!grass) continue;
            // Grow both ways from the summit even if one end hits the bank.
            // Trees stay within one short step of their shared centre.
            int length=(chain?6:grass?2:5)+((s.key>>>9)&1);
            Stamp tail=s,previous=null;
            for(int k=1;k<length;k++) {
                if(chain&&k==4) {
                    previous=chosen.get(start+1);
                    tail=s;
                }
                var next=neighbour(n,mask,candidates,chosen,start,tail,previous,gap);
                if(next==null) {
                    if(!chain||k==1||k>=4) break;
                    k=3;
                    continue;
                }
                chosen.add(next);
                previous=tail;
                tail=chain?next:s;
            }
        }
        return chosen;
    }

    private static boolean ridge(int kind) {return kind==1||kind==2;}

    // The obstacle prefix sums are no longer needed. Record measured heights
    // on the same cell footprints as the survey, never querying the world.
    private void relief(int n,MapRaster.Camera c,List<AtlasStore.Cell> points,boolean wrap) {
        java.util.Arrays.fill(coverage,0);
        int step=1<<c.level(),half=(c.side()+31)/32;
        double scale=n/c.span();
        for(var point:points) {
            var sample=point.sample();
            int stride=point.explored()==(long)step*step?step:1;
            int x=(Math.floorDiv(sample.chunkX()+half,stride)*stride-half)*16;
            int z=(Math.floorDiv(sample.chunkZ()+half,stride)*stride-half)*16;
            double u=WrappedMap.offset(c,x-c.centerX()),v=WrappedMap.offset(c,z-c.centerZ());
            int span=16*stride;
            int nx=wrap&&u+span>c.side()*.5?2:1,nz=wrap&&v+span>c.side()*.5?2:1;
            for(int j=0;j<nz;j++) for(int i=0;i<nx;i++) {
                double left=n*.5+(u-i*c.side())*scale,top=n*.5+(v-j*c.side())*scale;
                int l=Math.max(0,(int)Math.ceil(left-.5)),r=Math.min(n,(int)Math.ceil(left+span*scale-.5));
                int b=Math.min(n,(int)Math.ceil(top+span*scale-.5));
                if(l>=r) continue;
                for(int y=Math.max(0,(int)Math.ceil(top-.5));y<b;y++)
                    java.util.Arrays.fill(coverage,y*n+l,y*n+r,sample.height());
            }
        }
    }

    private static boolean space(ArrayList<Stamp> chosen,int start,Stamp s,double gap) {
        for(int i=0;i<chosen.size();i++) {
            var prior=chosen.get(i);
            int dx=s.x-prior.x,dy=s.y-prior.y;
            if(Math.abs(dx)<TILE&&Math.abs(dy)<TILE) return false;
            if(i>=start) continue;
            double distance=prior.kind==s.kind?gap:21;
            if(dx*dx+dy*dy<distance*distance) return false;
        }
        return true;
    }

    // Grow along connected samples only. Prefer a short step on high ground
    // continuing the previous bearing, with room for the next summit.
    private Stamp neighbour(int n,byte[] mask,ArrayList<Candidate> candidates,ArrayList<Stamp> chosen,
                            int start,Stamp tail,Stamp previous,double gap) {
        Stamp best=null;
        double score=Double.NEGATIVE_INFINITY;
        boolean chain=ridge(tail.kind);
        for(var option:candidates) {
            var s=option.stamp;
            if(s.kind!=tail.kind) continue;
            int dx=s.x-tail.x,dy=s.y-tail.y,d2=dx*dx+dy*dy;
            if(d2>27*27||Math.max(Math.abs(dx),Math.abs(dy))<TILE) continue;
            double quality=-Math.sqrt(d2);
            if(chain&&previous!=null) {
                int ax=tail.x-previous.x,ay=tail.y-previous.y;
                double alignment=(ax*dx+ay*dy)/Math.sqrt((ax*ax+ay*ay)*(double)d2);
                if(alignment<.55) continue;
                quality+=22*alignment;
            }
            if(chain) {
                int rise=coverage[s.y*n+s.x]-coverage[tail.y*n+tail.x];
                quality+=Math.clamp(rise,-24,24)*.55;
                int x=s.x+dx,y=s.y+dy;
                if(x>=0&&y>=0&&x<n&&y<n&&(mask[y*n+x]&63)==s.kind) quality+=5;
            }
            if(quality<=score||!space(chosen,start,s,gap)||!connected(mask,n,tail,s)) continue;
            score=quality;
            best=s;
        }
        return best;
    }

    private boolean connected(byte[] mask,int n,Stamp a,Stamp b) {
        int dx=b.x-a.x,dy=b.y-a.y,steps=Math.max(Math.abs(dx),Math.abs(dy));
        for(int t=1;t<steps;t++) {
            int p=(a.y+dy*t/steps)*n+a.x+dx*t/steps;
            if((mask[p]&63)!=a.kind||scratch[p]!=1||pools[p]==OCCUPIED) return false;
        }
        return true;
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
        } else if(k>=AtlasInk.FALLS) {
            if(wooded(k)&&!clear(s.x,s.y,n,10,1)) return;
            if(k>=18&&k<=24&&scratch[s.y*n+s.x]!=2) return;
            int index=k-AtlasInk.FALLS;
            sheet=plates[index/8];
            slot=k==AtlasInk.PLAINS?(s.key>>>21)%3:index%8;
        } else if(k>=10) {
            sheet=special;slot=k-10;
        } else if(k==FIELD||k==SNOW) {
            sheet=fields;slot=k==SNOW?1:0;
        } else if(wooded(k)&&pick<8&&fields!=null) {
            sheet=fields;slot=k==3?3:2;
        }
        // Select by world anchor, independent of the camera and the order in which
        // neighbours are visited. Keep riverbank details and the legend's original glyph.
        int rowOffset=0;
        if(variants!=null && sheet!=banks && k<=SNOW && k!=WATER) {
            int edition=(s.key>>>21)%3;
            if(edition!=0) {
                sheet=variants;
                slot=k<WATER?k-1:k-2;
                rowOffset=(edition-1)*8*TILE*TILE;
            }
        }
        if(sheet==null) return;
        int width=sheet==variants?8*TILE:sheet.length/TILE;
        int left=s.x-TILE/2,top=s.y-TILE/2;
        // Accept or reject the impression as a whole. Once placed, its ink
        // is above the bank and water. Nothing cuts a canopy or a peak in half.
        if(left<0||top<0||left+TILE>n||top+TILE>n) return;
        for(int pass=0;pass<2;pass++) {
            for(int y=0;y<TILE;y++) {
                int row=rowOffset+y*width+slot*TILE;
                for(int x=0;x<TILE;x++) {
                    int rgba=sheet[row+x];
                    if((rgba>>>24)<128) continue;
                    int p=(top+y)*n+left+x;
                    if(pass==0) {
                        if(mask[p]==0||pools[p]==OCCUPIED) return;
                        if(k==WATER&&scratch[p]!=2) return;
                        if(k==AtlasInk.PLAINS&&scratch[p]!=1) return;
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
        print(n,c,mask,out,sprites,special,fields,banks,false,List.of(),List.of());
    }
    void print(int n,MapRaster.Camera c,byte[] mask,int[] out,
               int[] sprites,int[] special,int[] fields,int[] banks,boolean local,List<MapRaster.Marker> markers) {
        print(n,c,mask,out,sprites,special,fields,banks,local,markers,List.of());
    }

    synchronized void print(int n,MapRaster.Camera c,byte[] mask,int[] out,
                            int[] sprites,int[] special,int[] fields,int[] banks,boolean local,List<MapRaster.Marker> markers,List<AtlasStore.Cell> points) {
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
            out[p]=coast(scratch,p,n,x,y,mask[p]==AtlasInk.CLEAR_RIVER);
        reserve(n,c,markers);
        // A fall is a location, never a repeatable biome pattern. Give it priority over
        // decorative stamps, while respecting the same explored and reserved pixels.
        for(var point:points) {
            var sample=point.sample();
            if(!sample.has(AtlasSample.WATERFALL)) continue;
            var p=WrappedMap.screen(n,c,16*sample.chunkX()+8,16*sample.chunkZ()+8);
            if(p[3]<=0) continue;
            stamp(n,out,mask,new Stamp((int)p[0],(int)p[1],0,AtlasInk.FALLS),sprites,special,fields,banks);
        }
        for(var s:plan(n,c,mask,points)) stamp(n,out,mask,s,sprites,special,fields,banks);
        feather(n,mask,out);
    }
}
