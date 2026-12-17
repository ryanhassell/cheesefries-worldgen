package org.realisticworldgen.client;

import net.minecraft.core.Direction;
import net.minecraft.world.phys.AABB;

import java.util.ArrayList;
import java.util.List;

/** Greedy sixteenth-grid skinning for the boolean cover shapes. */
final class WeatherLoggedCoverMesh {
    record Face(Direction direction,double x0,double y0,double z0,double x1,double y1,double z1) {}
    /** Every drawn cover face is pushed this far along its own normal so it can never share a plane with a host face: a top
     *  rises off whatever it lies on, and a side that meets a host wall sinks into the wall instead of z-fighting with it. */
    static final double LIFT=1d/512d;
    private WeatherLoggedCoverMesh() {}

    /** The face as drawn: moved {@link #LIFT} along its normal. Skinning and shared-face culling stay on the exact grid. */
    static Face lift(Face f) {
        double dx=f.direction().getStepX()*LIFT,dy=f.direction().getStepY()*LIFT,dz=f.direction().getStepZ()*LIFT;
        return new Face(f.direction(),f.x0()+dx,f.y0()+dy,f.z0()+dz,f.x1()+dx,f.y1()+dy,f.z1()+dz);
    }

    static List<Face> skin(List<AABB> boxes) {
        boolean[][][] filled=new boolean[16][16][16];
        for(var box:boxes)for(int y=lo(box.minY);y<hi(box.maxY);y++)for(int z=lo(box.minZ);z<hi(box.maxZ);z++)
            for(int x=lo(box.minX);x<hi(box.maxX);x++)filled[x][y][z]=true;
        var faces=new ArrayList<Face>();
        for(var direction:new Direction[]{Direction.UP,Direction.NORTH,Direction.SOUTH,Direction.WEST,Direction.EAST})
            for(int plane=0;plane<=16;plane++)greedy(filled,direction,plane,faces);
        return List.copyOf(faces);
    }

    private static void greedy(boolean[][][] filled,Direction direction,int plane,List<Face> out) {
        boolean[][] mask=new boolean[16][16];
        for(int v=0;v<16;v++)for(int u=0;u<16;u++)mask[u][v]=exposed(filled,direction,plane,u,v);
        for(int v=0;v<16;v++)for(int u=0;u<16;u++)if(mask[u][v]) {
            int width=1;while(u+width<16&&mask[u+width][v])width++;
            int height=1;outer:while(v+height<16){for(int q=0;q<width;q++)if(!mask[u+q][v+height])break outer;height++;}
            for(int dv=0;dv<height;dv++)for(int du=0;du<width;du++)mask[u+du][v+dv]=false;
            out.add(face(direction,plane,u,v,u+width,v+height));
        }
    }

    private static boolean exposed(boolean[][][] f,Direction d,int p,int u,int v) {return switch(d) {
        case UP -> p>0&&cell(f,u,p-1,v)&&(p==16||!cell(f,u,p,v));
        case NORTH -> p<16&&cell(f,u,v,p)&&(p==0||!cell(f,u,v,p-1));
        case SOUTH -> p>0&&cell(f,u,v,p-1)&&(p==16||!cell(f,u,v,p));
        case WEST -> p<16&&cell(f,p,v,u)&&(p==0||!cell(f,p-1,v,u));
        case EAST -> p>0&&cell(f,p-1,v,u)&&(p==16||!cell(f,p,v,u));
        default -> false;
    };}
    private static boolean cell(boolean[][][] f,int x,int y,int z){return x>=0&&x<16&&y>=0&&y<16&&z>=0&&z<16&&f[x][y][z];}
    private static Face face(Direction d,int p,int u0,int v0,int u1,int v1) {
        double a=p/16d,b0=u0/16d,c0=v0/16d,b1=u1/16d,c1=v1/16d;
        return switch(d) {
            case UP -> new Face(d,b0,a,c0,b1,a,c1);
            case NORTH,SOUTH -> new Face(d,b0,c0,a,b1,c1,a);
            case WEST,EAST -> new Face(d,a,c0,b0,a,c1,b1);
            default -> throw new IllegalArgumentException("unsupported cover face "+d);
        };
    }
    private static int lo(double value){return Math.clamp((int)Math.floor(value*16+1e-7),0,16);}
    private static int hi(double value){return Math.clamp((int)Math.ceil(value*16-1e-7),0,16);}
}
