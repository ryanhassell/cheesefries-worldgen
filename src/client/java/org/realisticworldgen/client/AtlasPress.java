package org.realisticworldgen.client;

import java.util.ArrayList;
import java.util.BitSet;
import java.util.Comparator;
import java.util.List;
import org.realisticworldgen.atlas.BoundedCache;
import org.realisticworldgen.atlas.MapRaster;
import org.realisticworldgen.atlas.AtlasSample;
import org.realisticworldgen.atlas.AtlasStore;

/** Picking uses the discrete survey. The press blends pigments and contours banks for print only. */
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
    static boolean wet(int kind) {return (kind&63)==WATER||(kind&64)!=0;}
    private int[] scratch,coverage;
    // Pool classification is finished before printing, so reuse its buffer
    // for the footprint of each accepted sprite.
    private static final byte CROSSING=3,OCCUPIED=4,ICE=5;
    private byte[] pools;
    // x/y are the printed centre. u/v are unrounded coordinates at the
    // widest view of this detail band, used for all spacing decisions.
    private record Stamp(int x,int y,int key,int kind,double u,double v,boolean restored) {
        Stamp(int x,int y,int key,int kind,double u,double v) {this(x,y,key,kind,u,v,false);}
    }

    // Low channel is water, high channel is measured area. Keep the layers
    // separate so an unexplored coast never gains an invented shoreline.
    private static final int HAS_CLEAR=1;
    private int contours(byte[] mask,int n,int r,boolean local) {
        if(coverage==null||coverage.length!=mask.length) {
            coverage=new int[mask.length];
            scratch=new int[mask.length];
        }
        int flags=0;
        for(int i=0;i<mask.length;i++) {
            flags|=mask[i]&AtlasInk.FROZEN;
            if((mask[i]&127)==AtlasInk.CLEAR_RIVER) flags|=HAS_CLEAR;
            coverage[i]=mask[i]==0?0:wet(mask[i])?0xff00ff:0xff0000;
        }
        // At a four-way corner the water samples can touch diagonally. A
        // simple blur pinches the two banks together. Join the measured
        // corners before filtering, never writing into unknown territory.
        int reach=Math.max(2,(r*5+1)/2);
        for(int y=1;y<n;y++) for(int x=1;x<n;x++) {
            int p=y*n+x;
            boolean nw=wet(mask[p-n-1]),ne=wet(mask[p-n]);
            if(nw==ne||nw!=(wet(mask[p]))||ne!=(wet(mask[p-1]))) continue;
            if(mask[p]==0||mask[p-1]==0||mask[p-n]==0||mask[p-n-1]==0) continue;
            // A thin measured crossing is anchored below. Inflating its
            // corners as well would put a pond on every diagonal step.
            int d=2*r;
            if(local&&x>d&&x<n-d&&y>d&&y<n-d
                    &&stream(mask,n,nw?p-n-1:p-n,d)&&stream(mask,n,nw?p:p-1,d)) continue;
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
        return flags;
    }

    // Only water samples vote for the fill. Keep ice and river colour separate from the
    // shoreline, but carry them through the same displaced coordinates as the wet outline.
    private static final int[] WATER_INKS={0xff68a29b,0xff67a49e,0xff66a7a1,0xff65a9a4,0xff64aca7,
            0xff63aeaa,0xff62b0ac,0xff61b3af,0xff60b5b2};
    private void waterInk(byte[] mask,int[] out,int n,int r,boolean ice,boolean local) {
        for(int p=0;p<mask.length;p++) {
            boolean marked=ice?(mask[p]&AtlasInk.FROZEN)!=0:(mask[p]&127)==AtlasInk.CLEAR_RIVER;
            out[p]=!wet(mask[p])?0:marked?0xff00ff:0xff0000;
        }
        for(int pass=0;pass<2;pass++) {
            sweep(out,scratch,n,r,1,n);
            sweep(scratch,out,n,r,n,1);
        }
        for(int p=0;p<mask.length;p++) {
            int marked=out[p]&255,total=out[p]>>>16;
            if(marked==0) continue;
            if(ice) {
                boolean frozen=water(out[p]);
                // A narrow crossing can survive the wash and still break when the
                // bank warp samples its neighbour. Anchor it like a measured stream.
                if(local&&total==255&&marked<total&&band(mask,n,p,2*r)) {
                    frozen=iced(mask[p]);
                    pools[p]=CROSSING;
                }
                if(frozen) coverage[p]|=Integer.MIN_VALUE;
            } else {
                // A single clear chunk among ordinary water should never draw a turquoise
                // square. Let only a clear majority colour the reach, in soft pixel steps.
                int shade=Math.clamp(20*marked/total-11,0,8);
                coverage[p]|=shade<<8;
            }
        }
    }

    private static boolean iced(byte sample) {return (sample&AtlasInk.FROZEN)!=0;}

    // Opposite cover on both flanks and a continuous crossing within the
    // filter support. An isolated square never qualifies.
    private static boolean band(byte[] mask,int n,int p,int d) {
        int x=p%n,y=p/n;
        if(x<d||x>=n-d||y<d||y>=n-d||!wet(mask[p])) return false;
        return band(mask,p,1,n,d)||band(mask,p,n,1,d);
    }

    private static boolean band(byte[] mask,int p,int across,int along,int d) {
        boolean ice=iced(mask[p]);
        byte a=mask[p-d*across],b=mask[p+d*across];
        if(!wet(a)||!wet(b)||iced(a)==ice||iced(b)==ice) return false;
        for(int i=1;i<=d;i++) {
            byte u=mask[p-i*along],v=mask[p+i*along];
            if(!sameCover(u,ice)||!sameCover(v,ice))
                return diagonal(mask,p,along,across,d,ice)&&diagonal(mask,p,-along,-across,d,ice)
                        ||diagonal(mask,p,along,-across,d,ice)&&diagonal(mask,p,-along,across,d,ice);
        }
        return true;
    }

    private static boolean sameCover(byte sample,boolean ice) {
        return wet(sample)&&iced(sample)==ice;
    }

    // At fractional zoom a diagonal can step around a pixel corner. Follow
    // the corner and its two inside neighbours. Without a matching corner,
    // only the same side can reach the next step without jumping a gap.
    private static boolean diagonal(byte[] mask,int p,int dx,int dy,int d,boolean ice) {
        boolean corner=true,left=false,right=false;
        for(int i=0;i<d;i++) {
            p+=dx+dy;
            boolean a=sameCover(mask[p-dx],ice),b=sameCover(mask[p-dy],ice);
            if(!corner&&!(left&&a||right&&b)) return false;
            corner=sameCover(mask[p],ice);
            if(!corner&&!a&&!b) return false;
            left=a;
            right=b;
        }
        return true;
    }

    static void sweep(int[] in,int[] out,int n,int r,int step,int line) {
        int width=2*r+1;
        // Two 8-bit channels, width <= 255. Even with the rounding bias, each
        // numerator is < 65536. Rounding this reciprocal up therefore adds
        // < 1/256 to the quotient, less than the smallest possible gap 1/255.
        // Products fit an unsigned int. Use the unsigned shift for both.
        int inverse=((1<<24)+width-1)/width;
        for(int j=0;j<n;j++) {
            int base=j*line,sum=(r+1)*in[base];
            for(int i=1;i<=r;i++) sum+=in[base+i*step];
            for(int i=0;i<n;i++) {
                int high=((sum>>>16)+r)*inverse>>>24;
                int low=((sum&65535)+r)*inverse>>>24;
                out[base+i*step]=(high<<16)|low;
                sum+=in[base+Math.min(n-1,i+r+1)*step]-in[base+Math.max(0,i-r)*step];
            }
        }
    }

    // Print a staircase of square pen marks. One block of dark ink sits on
    // dry ground, so even a one-mark stream keeps its blue centre. Light
    // catches north- and west-facing banks, not the full perimeter.
    private static int coast(int[] edge,int p,int n,int x,int y,int fill,boolean ice,int u,int v) {
        int k=edge[p];
        if(k==0) return fill;
        int left=x>0?edge[p-1]:0,right=x+1<n?edge[p+1]:0;
        int top=y>0?edge[p-n]:0,bottom=y+1<n?edge[p+n]:0;
        if(k==2) {
            if((top==1&&bottom==2)||(left==1&&right==2)) return ice?0xffd4e7d8:0xffa7c9aa;
            if(bottom==1||right==1) return ice?0xff7fa7ad:0xff57948b;
            if(ice) return frozenInk(u,v);
            return fill;
        }
        if(top==2||left==2) return 0xff385d55;
        if(bottom==2||right==2) return 0xff615537;
        if((y>=2&&edge[p-2*n]==2)||(x>=2&&edge[p-2]==2))
            return 0xfff6dea2;
        return fill;
    }

    // Short, broken reflections aligned with the pixel grid, anchored in map space.
    private static int frozenInk(int x,int z) {
        int h=key(x>>5,z>>4);
        int u=(x&31)-6-(h&15),v=(z&15)-5-((h>>>5)&7);
        if((h&16)==0) {
            if(v==0&&u>=0&&u<=3||v==-1&&u>=3&&u<=5) return 0xffe0eee1;
            if(v==2&&u>=-1&&u<2) return 0xff92b7bc;
        }
        return 0xffaacbd0;
    }

    // Small differences in the parchment wash distinguish the biomes. Saturated colours
    // belong to the stamps, the navigational ink and the water. No outlines between biomes.
    private static int pigment(int k) {
        return switch(k) {
            case 1,13,35,39 -> 0xd4bc98;   // stone
            case 2 -> 0xd4c488;            // hills
            case 3 -> 0xacb48c;            // conifers
            case 4,29 -> 0xbcc080;         // broadleaf forest
            case 5,28,38,40 -> 0xb0bc98;   // reed beds and deltas
            case 6,16,26 -> 0xe8c880;      // dunes and savanna
            case 8,12 -> 0xccc480;         // meadows
            case 9,14,37 -> 0xe4dcbc;      // snow and glacial fields
            case 10,25,34 -> 0xd8ac80;     // volcanic rock and badlands
            case 11,36 -> 0xe4d4a0;        // mineral ground
            case 15,30,31 -> 0xd8b898;     // heather, cherry and mushroom
            case 27,32 -> 0xa8b87c;        // jungle
            case 33 -> 0xb8c0a0;           // gorge
            case AtlasInk.PLAINS -> 0xd8cc88;
            default -> 0xe4c888;
        };
    }

    // A 31 x 31 window of six-bit pigments fits in four independent 16-bit sums.
    // Unknown paper and water have zero weight. No dark fringe at a survey gap.
    private static final long[] WASH=new long[128];
    static {
        for(int k=1;k<64;k++) if(!wet(k)) {
            int rgb=pigment(k);
            long r=rgb>>>18,g=(rgb>>>10)&63,b=(rgb>>>2)&63;
            WASH[k]=(1L<<48)|(r<<32)|(g<<16)|b;
        }
    }

    // Sliding columns keep the cost linear even when the camera fills a page with a few
    // chunks. Quantize the blend in ink pixels. The two-by-two dither follows the world.
    private void wash(int n,byte[] mask,int radius,int ox,int oz) {
        long[] columns=new long[n];
        for(int p=0;p<radius*n;p++) columns[p%n]+=WASH[mask[p]&127];
        for(int y=0,p=0;y<n;y++) {
            int add=(y+radius)*n,remove=(y-radius-1)*n;
            for(int x=0;x<n;x++) {
                if(y+radius<n) columns[x]+=WASH[mask[add+x]&127];
                if(y>radius) columns[x]-=WASH[mask[remove+x]&127];
            }
            long sum=0;
            for(int i=0;i<radius;i++) sum+=columns[i];
            for(int x=0;x<n;x++,p++) {
                if(x+radius<n) sum+=columns[x+radius];
                if(x>radius) sum-=columns[x-radius-1];
                int count=(int)(sum>>>48);
                if(count==0) {coverage[p]=LAND_INK;continue;}
                int dither=(((x+ox)^(y+oz))&1)*2+((y+oz)&1);
                int bias=count*(2*dither+1)/8;
                int r=((int)(sum>>>32)&65535)+bias;
                int g=((int)(sum>>>16)&65535)+bias;
                int b=((int)sum&65535)+bias;
                coverage[p]=0xff000000|(r/count<<18)|(g/count<<10)|(b/count<<2);
            }
        }
    }

    // A single stair-step of ink on the surveyed side only. The book's bounds
    // are not part of the frontier, even if the survey continues off the page.
    private static int frontier(byte[] mask,int p,int n,int x,int y) {
        if((y>0&&mask[p-n]==0)||(x>0&&mask[p-1]==0)) return 0xff906643;
        if((y+1<n&&mask[p+n]==0)||(x+1<n&&mask[p+1]==0)) return 0xffa87c4c;
        return 0;
    }

    private static int key(int x,int z) {
        int a=x*0x92837111+z*0x689824ef;
        a=(a^(a>>>16))*0x7feb352d;
        return a^(a>>>15);
    }

    // Zoom changes how many impressions describe a stand of trees, never
    // their pixel size. Distant stands read as a grove.
    static double band(double span) {
        int base=Integer.highestOneBit(Math.max(1,(int)span));
        if(span<=base) return base;
        if(span<=base*1.25) return base*1.25;
        if(span<=base*1.5) return base*1.5;
        if(span<=base*1.75) return base*1.75;
        return base*2.0;
    }
    static double density(double span) {
        return 26+34/(1+band(span)/768.0);
    }
    private static boolean wooded(int k) {return k==3||k==4||k>=26&&k<=30||k==32;}
    private static boolean water(int contour) {return (contour&255)*255>=(contour>>>16)*121;}

    // A search cannot cross more than one strip on either axis. Intersect the
    // two masks in list order, so equal scores still pick the same first stamp.
    // Use layout units (u,v), never the rounded ink position between zoom stops.
    static final class Neighbours {
        private BitSet[] columns=new BitSet[0],rows=new BitSet[0];
        private final BitSet matches=new BitSet();
        private int width;

        void reset(double extent,double reach,int expected) {
            width=(int)Math.ceil(reach);
            int count=(int)extent/width+3;
            if(count>columns.length) {
                columns=new BitSet[count];
                rows=new BitSet[count];
                for(int i=0;i<count;i++) {
                    columns[i]=new BitSet(expected);
                    rows[i]=new BitSet(expected);
                }
            } else {
                for(int i=0;i<count;i++) {
                    columns[i].clear();
                    rows[i].clear();
                }
            }
        }

        void add(int index,double u,double v) {
            int x=(int)u/width,y=(int)v/width;
            for(int i=0;i<3;i++) {
                columns[x+i].set(index);
                rows[y+i].set(index);
            }
        }

        // Scratch result, valid until the next search in this index.
        BitSet near(double u,double v) {
            matches.clear();
            matches.or(columns[(int)u/width+1]);
            matches.and(rows[(int)v/width+1]);
            return matches;
        }
    }

    private static final int STEP=27;
    private final Neighbours options=new Neighbours(),placed=new Neighbours();

    private void choose(ArrayList<Stamp> chosen,Stamp stamp) {
        placed.add(chosen.size(),stamp.u,stamp.v);
        chosen.add(stamp);
    }

    private record Candidate(Stamp stamp,int rank) {}
    private record Anchor(double x,double z,int key,int kind,boolean restored) {}
    // Coarse previews and the broader river bends before local readings
    // arrive can each hide fine anchors. Keep their layouts separate and
    // recheck every position against the live mask.
    private record Layout(int band,int level,boolean local) {}
    private record Impressions(int surveyed,int complete,int level,List<Anchor> marks) {}
    private static final Impressions EMPTY=new Impressions(0,0,-1,List.of());
    private record Page(MapRaster.Camera view,int size,Impressions incoming,Impressions printed,boolean exchanged) {}
    private final java.util.Map<Layout,Page> layouts=new java.util.HashMap<>();
    // A short drag or wheel reversal can visit several poses inside one band.
    // Replay their incoming anchors, never pixels or survey data. A changed
    // point count must still take the normal discovery / meadow priority path.
    private record Pose(MapRaster.Camera camera,int size,Layout layout,int surveyed,int complete) {
        // Inverse drags and wheel steps can leave rounding noise, even in the
        // derived orientation. Only the history key uses this grid. At 512 px
        // over 64 blocks, one grid step is less than half a millionth of a pixel.
        private static double grid(double v) {return Math.round(v*0x1p24)*0x1p-24;}
        Pose {
            var c=camera;
            if(c.regional()) camera=new MapRaster.Camera(true,grid(c.yaw()),grid(c.pitch()),grid(c.zoom()),
                    grid(c.centerX()),grid(c.centerZ()),grid(c.span()),c.side(),c.sea(),
                    c.layer(),c.style(),c.level(),c.surface());
        }
    }
    private final BoundedCache<Pose,Impressions> recent=new BoundedCache<>(24,8192,i->i.marks.size());
    private Impressions previous=EMPTY;
    private boolean previousLocal;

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

    private ArrayList<Stamp> plan(int n,MapRaster.Camera c,byte[] mask,List<AtlasStore.Cell> points,boolean local,int complete,
                                  java.util.function.Predicate<Stamp> canPrint) {
        double width=band(c.span()),scale=c.span()/width;
        double across=Math.min(density(width),n/7.5),pitch=n/across;
        double step=width/across;
        boolean wrap=c.surface().latitudeLongitude()&&c.surface().wrapsX()&&c.surface().wrapsZ();
        int period=Math.max(1,(int)Math.round(c.side()/step));
        if(wrap) step=c.side()/(double)period;
        double unit=step*n/c.span();
        double x0=(c.centerX()-c.span()/2)/step,z0=(c.centerZ()-c.span()/2)/step;
        int ix=(int)Math.floor(x0),iz=(int)Math.floor(z0);
        int count=(int)Math.ceil(n/unit);
        int stride=(int)Math.round(Math.max(TILE/2,.65*pitch)/scale);
        obstacles(n,mask);
        var chosen=new ArrayList<Stamp>();
        double waterGap=Math.max(44,3.1*pitch); // largest of the spacing tests below
        placed.reset(n*scale,waterGap,n);
        // Return to the exact old layout when zooming back out. On entering
        // a new band, keep existing ink first, then fill newly available space.
        var layout=new Layout((int)width,c.level(),local);
        // Keep the last view per band. A partial shore can temporarily
        // hide a valid anchor, even when another zoom interrupts the sweep.
        // Revalidate the same incoming list on every refinement and return.
        var page=layouts.get(layout);
        Impressions returning=null;
        if(page!=null&&(page.size!=n||!c.equals(page.view))) {
            returning=recent.get(new Pose(c,n,layout,points.size(),complete));
            recent.put(new Pose(page.view,page.size,layout,page.printed.surveyed,page.printed.complete),page.incoming);
        }
        Impressions retained;
        if(returning!=null) retained=returning;
        // Replaying a one-for-one exchange must not pack a second mark into
        // the vacated space on the next frame. Restart from the same anchors.
        else if(page!=null&&page.size==n&&c.equals(page.view)
                &&(local||page.exchanged&&page.printed.surveyed==points.size()&&page.printed.complete==complete))
            retained=page.incoming;
        else if(page!=null) retained=page.printed;
        // A preview may or may not have printed before the first local reading.
        else retained=local&&!previousLocal?EMPTY:previous;
        // A new grid on zoom must not demote old peaks. Allow a correction
        // when the survey grows, or if the last correction failed to reproject.
        boolean grew=!retained.marks.isEmpty()&&points.size()>retained.surveyed;
        // A final visit can expand a coarse cell from one chunk to its whole
        // footprint without adding a point. Only compare within this detail level.
        boolean expanded=c.level()==retained.level&&points.size()==retained.surveyed&&complete>retained.complete;
        ArrayList<Stamp> lost=null;
        for(var a:retained.marks) {
            double u=n*.5+WrappedMap.offset(c,a.x-c.centerX())*n/c.span();
            double v=n*.5+WrappedMap.offset(c,a.z-c.centerZ())*n/c.span();
            int x=(int)Math.floor(u),y=(int)Math.floor(v);
            if(x<TILE/2||y<TILE/2||x>n-TILE/2||y>n-TILE/2) continue;
            boolean valid=(mask[y*n+x]&63)==a.kind&&printable(n,mask,x,y,a.kind);
            if(!valid&&!a.restored) continue;
            var s=new Stamp(x,y,a.key,a.kind,u*scale,v*scale,a.restored);
            if(valid&&space(chosen,0,s,0)) choose(chosen,s);
            else if(a.restored) {
                if(lost==null) lost=new ArrayList<>();
                lost.add(s);
            }
        }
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
                if(!printable(n,mask,x,y,k)) {
                    // A small grove can have just one grid cell. If the nearest
                    // trunk is too close to the bank, try its dry side before
                    // handing the space to peaks. Leave common stands alone.
                    if(rank!=0||!wooded(k)) continue;
                    int alt=treeSite(n,mask,k,ax,ay,l,t,r,b);
                    if(alt<0) continue;
                    x=alt%n;
                    y=alt/n;
                    rank=rank(mask,n,x,y,k,stride);
                }
                candidates.add(new Candidate(new Stamp(x,y,h,k,(x+.5)*scale,(y+.5)*scale),rank));
            }
        }
        // Each group starts on a surveyed world anchor. Leave a gutter around
        // the whole group, rather than pushing its individual marks apart.
        relief(n,c,points,wrap);
        candidates.sort(Comparator.comparingInt(Candidate::rank)
                .thenComparingInt(a->ridge(a.stamp.kind)?-coverage[a.stamp.y*n+a.stamp.x]:0)
                .thenComparingInt(a->a.stamp.key));
        record Swap(int index,Stamp stamp,double gap) {}
        ArrayList<Swap> swaps=null;
        boolean indexed=false;
        for(var candidate:candidates) {
            var s=candidate.stamp;
            boolean chain=ridge(s.kind),trees=wooded(s.kind);
            // Tight impressions within a ridge, copse or patch of grass. At
            // wide scales leave more space between groups, especially on water.
            boolean grass=s.kind==AtlasInk.PLAINS||s.kind==FIELD;
            double gap=chain?Math.max(21,1.5*pitch):trees?Math.max(19,1.5*pitch)
                    :grass?Math.max(19,1.55*pitch):s.kind==WATER?waterGap
                    :Math.max(19,1.65*pitch);
            int start=chosen.size();
            boolean restore=candidate.rank==-1&&lost!=null&&lost.stream().anyMatch(a->overlaps(a.u-s.u,a.v-s.v));
            if(!space(chosen,start,s,gap)) {
                // An isolated patch ranks ahead of relief on a fresh sheet.
                // Defer any exchange so the rest of this layout packs unchanged.
                if(expanded&&candidate.rank==0) {
                    var nearby=placed.near(s.u,s.v);
                    for(int i=nearby.nextSetBit(0);i>=0;i=nearby.nextSetBit(i+1)) {
                        var a=chosen.get(i);
                        if(!ridge(a.kind)||!overlaps(a.u-s.u,a.v-s.v)) continue;
                        if(swaps==null) swaps=new ArrayList<>();
                        swaps.add(new Swap(i,s,gap));
                        break;
                    }
                    continue;
                }
                // A partial survey can print a ridge beside an unread meadow.
                // Honour the same first pick as a fresh page, yielding only the
                // conflicting ridge ink. Keep all other reservations.
                if(candidate.rank!=-1||!(grew||restore||expanded)) continue;
                // An expanded cell may trade one summit for a meadow, never
                // thin a group of summits to fit a new mark.
                if(!space(chosen,start,s,gap,grew||restore?Integer.MAX_VALUE:1)) continue;
                if(!chosen.removeIf(a->ridge(a.kind)&&overlaps(a.u-s.u,a.v-s.v))) continue;
                // Removing earlier ridges renumbers the surviving stamps.
                placed.reset(n*scale,waterGap,n);
                for(int i=0;i<chosen.size();i++) placed.add(i,chosen.get(i).u,chosen.get(i).v);
                restore=true;
                start=chosen.size();
            }
            choose(chosen,restore?new Stamp(s.x,s.y,s.key,s.kind,s.u,s.v,true):s);
            if(!chain&&!trees&&!grass) continue;
            if(!indexed) {
                options.reset(n*scale,STEP,candidates.size());
                for(int i=0;i<candidates.size();i++) {
                    var point=candidates.get(i).stamp;
                    options.add(i,point.u,point.v);
                }
                indexed=true;
            }
            // Grow both ways from the summit even if one end hits the bank.
            // Trees stay within one short step of their shared centre.
            int length=(chain?6:grass?2:5)+((s.key>>>9)&1);
            Stamp tail=s,prior=null;
            for(int k=1;k<length;k++) {
                if(chain&&k==4) {
                    prior=chosen.get(start+1);
                    tail=s;
                }
                var next=neighbour(n,mask,candidates,chosen,start,tail,prior,gap);
                if(next==null) {
                    if(!chain||k==1||k>=4) break;
                    k=3;
                    continue;
                }
                choose(chosen,next);
                prior=tail;
                tail=chain?next:s;
            }
        }
        // Only one retained ridge may yield. Recheck the completed layout,
        // including earlier exchanges, and the actual ink against the shore.
        boolean exchanged=false;
        if(swaps!=null) for(var swap:swaps) {
            var s=swap.stamp;
            if(!ridge(chosen.get(swap.index).kind)||!space(chosen,chosen.size(),s,swap.gap,1)||!canPrint.test(s)) continue;
            chosen.set(swap.index,s);
            exchanged=true;
            placed.add(swap.index,s.u,s.v);
        }
        var anchors=new ArrayList<Anchor>(chosen.size());
        for(var s:chosen) {
            double x=c.centerX()+(s.u-n*.5*scale)*width/n;
            double z=c.centerZ()+(s.v-n*.5*scale)*width/n;
            anchors.add(new Anchor(x,z,s.key,s.kind,s.restored));
        }
        previous=new Impressions(points.size(),complete,c.level(),anchors);
        layouts.put(layout,new Page(c,n,retained,previous,exchanged));
        previousLocal=local;
        return chosen;
    }

    private int treeSite(int n,byte[] mask,int k,int ax,int ay,int l,int t,int r,int b) {
        int at=-1,best=Integer.MAX_VALUE;
        for(int y=t;y<b;y++) for(int x=l;x<r;x++) {
            int p=y*n+x;
            // The dry reading and the printed bank must agree.
            if(mask[p]!=k||scratch[p]!=1) continue;
            int dx=x-ax,dy=y-ay,d=dx*dx+dy*dy;
            if(d<best&&printable(n,mask,x,y,k)) {
                at=p;
                best=d;
            }
        }
        return at;
    }

    private boolean printable(int n,byte[] mask,int x,int y,int k) {
        int p=y*n+x;
        if(k==0||scratch[p]==0||!room(n,x,y)) return false;
        if(scratch[p]==2) {
            if(!wet(mask[p])||wooded(k)) return false;
        } else if(k==WATER||k>=18&&k<=24) return false;
        if(k==WATER) return pools[p]!=ICE&&clear(x,y,n,TILE/2,2);
        // The wash can smooth over a narrow inlet. Check the measured
        // trunk as well as the painted canopy for both new and reused anchors.
        if(wooded(k)) return !wet(mask[p])&&clear(x,y,n,10,1);
        return k>=10&&k!=AtlasInk.PLAINS||clear(x,y,n,7,1);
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

    private static boolean overlaps(double dx,double dy) {
        return Math.abs(dx)<TILE-1e-7&&Math.abs(dy)<TILE-1e-7;
    }

    private boolean space(ArrayList<Stamp> chosen,int start,Stamp s,double gap) {
        return space(chosen,start,s,gap,0);
    }

    private boolean space(ArrayList<Stamp> chosen,int start,Stamp s,double gap,int replaceableRidges) {
        var matches=placed.near(s.u,s.v);
        for(int i=matches.nextSetBit(0);i>=0;i=matches.nextSetBit(i+1)) {
            var prior=chosen.get(i);
            double dx=s.u-prior.u,dy=s.v-prior.v;
            if(overlaps(dx,dy)) {
                if(replaceableRidges==0||!ridge(prior.kind)) return false;
                replaceableRidges--;
                continue;
            }
            if(i>=start) continue;
            double distance=prior.kind==s.kind?gap:16;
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
        var matches=options.near(tail.u,tail.v);
        for(int i=matches.nextSetBit(0);i>=0;i=matches.nextSetBit(i+1)) {
            var s=candidates.get(i).stamp;
            if(s.kind!=tail.kind) continue;
            double dx=s.u-tail.u,dy=s.v-tail.v,d2=dx*dx+dy*dy;
            if(d2>STEP*STEP||Math.max(Math.abs(dx),Math.abs(dy))<TILE) continue;
            double quality=-Math.sqrt(d2);
            if(chain&&previous!=null) {
                double ax=tail.u-previous.u,ay=tail.v-previous.v;
                double alignment=(ax*dx+ay*dy)/Math.sqrt((ax*ax+ay*ay)*(double)d2);
                if(alignment<.55) continue;
                quality+=22*alignment;
            }
            if(chain) {
                int rise=coverage[s.y*n+s.x]-coverage[tail.y*n+tail.x];
                quality+=Math.clamp(rise,-24,24)*.55;
                int x=s.x*2-tail.x,y=s.y*2-tail.y;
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

    private boolean stamp(int n,int[] out,byte[] mask,Stamp s,
                       int[] sprites,int[] special,int[] fields,int[] banks) {
        int k=s.kind,pick=(s.key>>>16)&15;
        int[] sheet=sprites;
        int slot=k-1;
        if(k==WATER) {
            if(pick<11&&banks!=null) {sheet=banks;slot=2;}
            // Both ripple sheets can be transparent at the anchor. Check it
            // after spacing so a frozen centre cannot move neighbouring marks.
            if((mask[s.y*n+s.x]&AtlasInk.FROZEN)!=0) return false;
        } else if(k>=AtlasInk.FALLS) {
            if(k>=18&&k<=24&&scratch[s.y*n+s.x]!=2) return false;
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
        if(sheet==null) return false;
        int width=sheet==variants?8*TILE:sheet.length/TILE;
        int left=s.x-TILE/2,top=s.y-TILE/2;
        // printable already checked the same bank around new and reused
        // anchors. Check the actual ink too, including corners outside that
        // radius. A wet block field shares the rock plate with dry stony shore.
        boolean dry=k<=SNOW&&k!=WATER||k>=25&&k<=32||k==AtlasInk.PLAINS
                ||k==39&&!wet(mask[s.y*n+s.x]);
        if(left<0||top<0||left+TILE>n||top+TILE>n) return false;
        boolean ink=false;
        for(int pass=0;pass<2;pass++) {
            if(pass==1&&out==null) return ink;
            for(int y=0;y<TILE;y++) {
                int row=rowOffset+y*width+slot*TILE;
                for(int x=0;x<TILE;x++) {
                    int rgba=sheet[row+x];
                    if((rgba>>>24)<128) continue;
                    int p=(top+y)*n+left+x;
                    if(pass==0) {
                        ink=true;
                        if(mask[p]==0||pools[p]==OCCUPIED) return false;
                        // The pen can bend a shore away from its surveyed samples.
                        if(k==WATER&&(scratch[p]!=2||pools[p]==ICE
                                ||!wet(mask[p])||(mask[p]&AtlasInk.FROZEN)!=0)) return false;
                        if(dry&&(scratch[p]!=1||wet(mask[p]))) return false;
                    } else {
                        out[p]=rgba;
                        pools[p]=OCCUPIED;
                    }
                }
            }
        }
        return true;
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

    private static void feather(int n,byte[] mask,int[] out) {
        int[] fade=margin(n);
        for(int y=0,p=0;y<n;y++) for(int x=0;x<n;x++,p++)
            out[p]=mask[p]==0?0:(out[p]&0xffffff)|(fade[x]*fade[y]/255<<24);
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
    private record Guide(int[] bend,int[] bank,int[] ink) {}
    private static Guide guide(int n,MapRaster.Camera c,double centre,int salt,double weight) {
        double dots=n/c.span();
        // Keep ink fixed to whole page pixels. An even period preserves the
        // wash parity and gives both copies of a wrapped edge the same phase.
        boolean wrap=c.surface().latitudeLongitude()&&c.surface().wrapsX()&&c.surface().wrapsZ();
        int half=wrap?Math.max(1,(int)Math.round(c.side()*.5*dots)):0;
        double grid=wrap?2.0*half/c.side():dots;
        int origin=(int)Math.round(centre*grid);
        int[] bend=new int[n],bank=new int[n],ink=new int[n];
        for(int i=0;i<n;i++) {
            ink[i]=wrap?Math.floorMod(origin+i+half,2*half)-half:origin+i;
            double b=WrappedMap.offset(c,(ink[i]-n*.5)/grid);
            // Alternate the side of the cut bank, but vary the length and
            // strength of each reach so tributaries do not look like rulers.
            double run=(b+stroke(b,71,salt)*12)/(salt==41?29:38);
            int segment=(int)Math.floor(run);
            double t=run-segment;
            t=t*t*(3-2*t);
            double a=4.5+(key(segment,salt)&255)/64.0;
            double z=4.5+(key(segment+1,salt)&255)/64.0;
            double bendAt=(a-(a+z)*t)*((segment&1)==0?1:-1);
            // The two ends of a non-periodic stroke meet on the measured
            // bank. Ease only the decorative displacement in the last chunk.
            double gain=dots*weight;
            if(wrap) gain*=Math.clamp((c.side()*.5-Math.abs(b))/16,0,1);
            bend[i]=(int)Math.round(gain*(bendAt+stroke(b,17,salt+1)*1.6));
            bank[i]=(int)Math.round(gain*stroke(b,13,salt+2)*1.55);
        }
        return new Guide(bend,bank,ink);
    }

    // A pool known from just one sample has no downstream course. Keep its
    // outline anchored to that observation. A diagonal counts as connected.
    private void findPools(int n,int span) {
        if(pools==null||pools.length!=coverage.length) pools=new byte[coverage.length];
        for(int i=0;i<pools.length;i++) pools[i]=(byte)((coverage[i]&255)>0&&water(coverage[i])?1:0);
        classifyPools(n,span,pools,scratch);
    }

    // A close-up channel narrower than the blur can vanish, or the pen
    // can pull its two ends apart. Anchor a measured crossing like a small
    // pool. Require both banks and continuing water, never fill dry pixels.
    private static boolean stream(byte[] mask,int n,int p,int d) {
        if(!wet(mask[p])) return false;
        int row=d*n;
        return bank(mask[p-d])&&bank(mask[p+d])
                &&(wet(mask[p-n-1])||wet(mask[p-n])||wet(mask[p-n+1]))
                &&(wet(mask[p+n-1])||wet(mask[p+n])||wet(mask[p+n+1]))
                ||bank(mask[p-row])&&bank(mask[p+row])
                &&(wet(mask[p-n-1])||wet(mask[p-1])||wet(mask[p+n-1]))
                &&(wet(mask[p-n+1])||wet(mask[p+1])||wet(mask[p+n+1]));
    }

    private static boolean bank(byte sample) {return sample!=0&&!wet(sample);}

    // Each queue entry owns a complete horizontal run, marked on enqueue.
    // Look one pixel past each end in the adjacent rows to preserve diagonal
    // connections. The existing scratch can hold even one entry per wet pixel.
    static void classifyPools(int n,int span,byte[] pools,int[] queue) {
        for(int p=0;p<pools.length;p++) {
            if(pools[p]!=1) continue;
            int count=enqueueRuns(n,pools,queue,0,p,p+1);
            int west=n,east=0,north=p/n,south=north;
            for(int j=0;j<count;j++) {
                int start=queue[j],y=start/n,row=y*n,end=start+1;
                while(end<row+n&&pools[end]==2) end++;
                west=Math.min(west,start-row);
                east=Math.max(east,end-1-row);
                south=Math.max(south,y);
                int left=Math.max(row,start-1),right=Math.min(row+n,end+1);
                if(y>0) count=enqueueRuns(n,pools,queue,count,left-n,right-n);
                if(y+1<n) count=enqueueRuns(n,pools,queue,count,left+n,right+n);
            }
            if(east-west<span&&south-north<span) {
                for(int j=0;j<count;j++) {
                    int start=queue[j],limit=start-start%n+n;
                    for(int i=start;i<limit&&pools[i]==2;i++) pools[i]=3;
                }
            }
        }
    }

    private static int enqueueRuns(int n,byte[] pools,int[] queue,int count,int from,int to) {
        int row=from-from%n;
        for(int i=from;i<to;) {
            if(pools[i]!=1) {i++;continue;}
            int start=i;
            while(start>row&&pools[start-1]==1) start--;
            do {i++;} while(i<row+n&&pools[i]==1);
            java.util.Arrays.fill(pools,start,i,(byte)2);
            queue[count++]=start;
        }
        return count;
    }

    // Navigation marks are drawn live. Leave their footprints free of decoration,
    // but preserve the coastline underneath them. Reject a whole tree, never part of it.
    private void reserve(int n,MapRaster.Camera c,List<MapRaster.Marker> markers) {
        for(var marker:markers) {
            var p=WrappedMap.screen(n,c,marker.x(),marker.z());
            if(p[3]<=0) continue;
            boolean flag=marker.shape()==MapRaster.Marker.Shape.WAYPOINT;
            // The player heading is drawn at the nearest pixel, including at a seam.
            boolean player=marker.shape()==MapRaster.Marker.Shape.PLAYER;
            int x=Math.clamp((player?(int)Math.round(p[0]):(int)p[0])-(flag?3:8),0,n-16)+8;
            int y=Math.clamp((player?(int)Math.round(p[1]):(int)p[1])-(flag?14:8),0,n-16)+8;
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

    private void paint(int n,MapRaster.Camera c,byte[] mask,int[] out,boolean local) {
        double cell=16.0*(1<<c.level())*n/c.span();
        // Reduce smoothing and decorative meander as real shore detail emerges.
        double weight=local?Math.clamp((c.span()-80)/432.0,0,1):1;
        int radius=Math.clamp(Math.round(cell*(local?.07+.10*weight:.32)),1,Math.min(24,n/12));
        int washRadius=Math.clamp(Math.round(cell*.60),1,Math.min(15,n-1));
        int sway=washRadius/2;
        int kinds=contours(mask,n,radius,local&&c.level()==0);
        findPools(n,Math.max(2,(int)Math.ceil(cell*1.35)));
        if(local&&c.level()==0) {
            int d=2*radius; // support of the two box passes
            for(int y=d;y<n-d;y++) for(int x=d;x<n-d;x++) {
                int p=y*n+x;
                if(stream(mask,n,p,d)) pools[p]=CROSSING;
            }
        }
        if((kinds&AtlasInk.FROZEN)!=0) waterInk(mask,out,n,radius,true,local&&c.level()==0);
        if((kinds&HAS_CLEAR)!=0) {
            // At most 255 samples per line fit the two unsigned 16-bit running sums.
            int reach=Math.clamp(Math.round(cell*.70),2,Math.min(127,n-1));
            waterInk(mask,out,n,reach,false,false);
        }
        var east=guide(n,c,c.centerX(),41,weight);
        var south=guide(n,c,c.centerZ(),129,weight);
        for(int y=0,p=0;y<n;y++) for(int x=0;x<n;x++,p++) {
            int u=Math.clamp(x+south.bend[y]+east.bank[x],0,n-1);
            int v=Math.clamp(y+east.bend[x]+south.bank[y],0,n-1);
            int sample=v*n+u;
            if(pools[p]==CROSSING||pools[sample]==CROSSING) sample=p;
            scratch[p]=(coverage[sample]>>>16)==0?0:pools[sample]!=0?2:1;
            // Retain the filtered water flags or the location of the gently warped land
            // pigment before the wash reuses the coverage buffer.
            out[p]=scratch[p]==2?coverage[sample]:Math.clamp(v,y-sway,y+sway)*n+Math.clamp(u,x-sway,x+sway);
        }
        wash(n,mask,washRadius,east.ink[0],south.ink[0]);
        for(int y=0,p=0;y<n;y++) for(int x=0;x<n;x++,p++) {
            if(mask[p]==0) {out[p]=0;continue;}
            int line=frontier(mask,p,n,x,y);
            boolean ice=out[p]<0&&scratch[p]==2;
            if(ice) pools[p]=ICE;
            int fill=scratch[p]==2?WATER_INKS[(out[p]>>>8)&255]:coverage[out[p]];
            out[p]=line!=0?line:coast(scratch,p,n,x,y,fill,ice,east.ink[x],south.ink[y]);
        }
    }

    // Alpha is assigned by feather after stamping. Use that byte in the
    // private copy for the terrain class (0..2) and pool state (0..5).
    // Publish a complete immutable array so a closing worker cannot share
    // its mutable buffers with a new screen. At 512 pixels the two arrays
    // total 1.25 MiB. Even one changed ice pixel must redo the whole wash.
    static final class Ground {
        private record Paint(boolean local,byte[] mask,int[] ink) {}
        private volatile Paint saved;
    }

    void print(int n,MapRaster.Camera c,byte[] mask,int[] out,
               int[] sprites,int[] special,int[] fields,int[] banks,boolean local,List<MapRaster.Marker> markers,List<AtlasStore.Cell> points) {
        print(n,c,mask,out,sprites,special,fields,banks,local,markers,points,null);
    }

    synchronized void print(int n,MapRaster.Camera c,byte[] mask,int[] out,
                            int[] sprites,int[] special,int[] fields,int[] banks,boolean local,List<MapRaster.Marker> markers,
                            List<AtlasStore.Cell> points,Ground ground) {
        var cached=ground==null?null:ground.saved;
        if(cached==null||cached.local()!=local||!java.util.Arrays.equals(mask,cached.mask())) {
            paint(n,c,mask,out,local);
            if(ground!=null) {
                int[] copy=new int[out.length];
                for(int i=0;i<copy.length;i++) copy[i]=(out[i]&0xffffff)|(scratch[i]<<24)|(pools[i]<<28);
                ground.saved=new Ground.Paint(local,mask.clone(),copy);
            }
        } else {
            var saved=cached.ink();
            if(coverage==null||coverage.length!=saved.length) {
                coverage=new int[saved.length];
                scratch=new int[saved.length];
                pools=new byte[saved.length];
            }
            for(int i=0;i<saved.length;i++) {
                out[i]=saved[i]&0xffffff;
                scratch[i]=(saved[i]>>>24)&15;
                pools[i]=(byte)(saved[i]>>>28);
            }
        }
        reserve(n,c,markers);
        // A fall is a location, never a repeatable biome pattern. Give it priority over
        // decorative stamps, while respecting the same explored and reserved pixels.
        int complete=0;
        long area=1L<<(2*c.level());
        for(var point:points) {
            if(area>1&&point.explored()==area) complete++;
            var sample=point.sample();
            if(!sample.has(AtlasSample.WATERFALL)) continue;
            var p=WrappedMap.screen(n,c,16*sample.chunkX()+8,16*sample.chunkZ()+8);
            if(p[3]<=0) continue;
            stamp(n,out,mask,new Stamp((int)p[0],(int)p[1],0,AtlasInk.FALLS,0,0),sprites,special,fields,banks);
        }
        var chosen=plan(n,c,mask,points,local,complete,s->stamp(n,null,mask,s,sprites,special,fields,banks));
        for(var s:chosen) stamp(n,out,mask,s,sprites,special,fields,banks);
        feather(n,mask,out);
    }
}
