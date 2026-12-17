package org.realisticworldgen.client;

import net.minecraft.core.Direction;
import net.minecraft.world.phys.AABB;

import java.util.ArrayList;
import java.util.List;

/** Builds thin, world-space skins over the exposed faces of a native voxel shape. */
final class WeatherSurfaceCoatingMesh {
    private static final double DEPTH_PER_LAYER=1d/128d;

    record Face(Direction direction,int layers,double x0,double y0,double z0,double x1,double y1,double z1) {}

    private WeatherSurfaceCoatingMesh() {}

    static List<Face> skin(List<AABB> boxes,int faceLayers) {
        boolean[][][] filled=new boolean[16][16][16];
        for(var box:boxes)for(int y=lo(box.minY);y<hi(box.maxY);y++)for(int z=lo(box.minZ);z<hi(box.maxZ);z++)
            for(int x=lo(box.minX);x<hi(box.maxX);x++)filled[x][y][z]=true;
        var faces=new ArrayList<Face>();
        for(var direction:Direction.values()) {
            int layers=layers(faceLayers,direction);if(layers==0)continue;
            for(int plane=0;plane<=16;plane++)greedy(filled,direction,plane,layers,faces);
        }
        return List.copyOf(faces);
    }

    static int layers(int packed,Direction direction) {
        return packed>>>direction.get3DDataValue()*4&15;
    }

    /** Clips only faces on the cell boundary against the neighboring native shape; recessed host faces remain. */
    static List<Face> cullBoundary(List<Face> source,Direction direction,List<AABB> neighborBoxes) {
        int layers=source.stream().filter(face->face.direction()==direction&&boundary(face)).mapToInt(Face::layers).findFirst().orElse(0);
        if(layers==0||neighborBoxes.isEmpty())return source;
        boolean[][][] neighbor=fill(neighborBoxes);boolean[][] visible=new boolean[16][16];var result=new ArrayList<Face>();double plane=0;
        for(var face:source) {
            if(face.direction()!=direction||!boundary(face)){result.add(face);continue;}
            plane=axisPlane(face);var r=rect(face);
            for(int v=r[1];v<r[3];v++)for(int u=r[0];u<r[2];u++)if(!neighborBoundary(neighbor,direction,u,v))visible[u][v]=true;
        }
        greedyMask(visible,direction,plane,layers,result);return List.copyOf(result);
    }
    static boolean hasBoundary(List<Face> source,Direction direction){return source.stream().anyMatch(face->face.direction()==direction&&boundary(face));}

    private static void greedy(boolean[][][] filled,Direction direction,int plane,int layers,List<Face> out) {
        boolean[][] mask=new boolean[16][16];
        for(int v=0;v<16;v++)for(int u=0;u<16;u++)mask[u][v]=exposed(filled,direction,plane,u,v);
        for(int v=0;v<16;v++)for(int u=0;u<16;u++)if(mask[u][v]) {
            int width=1;while(u+width<16&&mask[u+width][v])width++;
            int height=1;outer:while(v+height<16){for(int q=0;q<width;q++)if(!mask[u+q][v+height])break outer;height++;}
            for(int dv=0;dv<height;dv++)for(int du=0;du<width;du++)mask[u+du][v+dv]=false;
            out.add(face(direction,plane,u,v,u+width,v+height,layers));
        }
    }

    private static void greedyMask(boolean[][] mask,Direction direction,double plane,int layers,List<Face> out) {
        for(int v=0;v<16;v++)for(int u=0;u<16;u++)if(mask[u][v]) {
            int width=1;while(u+width<16&&mask[u+width][v])width++;
            int height=1;outer:while(v+height<16){for(int q=0;q<width;q++)if(!mask[u+q][v+height])break outer;height++;}
            for(int dv=0;dv<height;dv++)for(int du=0;du<width;du++)mask[u+du][v+dv]=false;
            out.add(faceAtPlane(direction,plane,u,v,u+width,v+height,layers));
        }
    }

    private static boolean exposed(boolean[][][] f,Direction d,int p,int u,int v) {return switch(d) {
        case DOWN -> p<16&&cell(f,u,p,v)&&(p==0||!cell(f,u,p-1,v));
        case UP -> p>0&&cell(f,u,p-1,v)&&(p==16||!cell(f,u,p,v));
        case NORTH -> p<16&&cell(f,u,v,p)&&(p==0||!cell(f,u,v,p-1));
        case SOUTH -> p>0&&cell(f,u,v,p-1)&&(p==16||!cell(f,u,v,p));
        case WEST -> p<16&&cell(f,p,v,u)&&(p==0||!cell(f,p-1,v,u));
        case EAST -> p>0&&cell(f,p-1,v,u)&&(p==16||!cell(f,p,v,u));
    };}

    private static Face face(Direction d,int p,int u0,int v0,int u1,int v1,int layers) {
        double offset=layers*DEPTH_PER_LAYER;
        double a=p/16d+axisSign(d)*offset,b0=u0/16d,c0=v0/16d,b1=u1/16d,c1=v1/16d;
        return faceAtPlane(d,a,u0,v0,u1,v1,layers);
    }
    private static Face faceAtPlane(Direction d,double plane,int u0,int v0,int u1,int v1,int layers) {
        double b0=u0/16d,c0=v0/16d,b1=u1/16d,c1=v1/16d;
        return switch(d) {
            case DOWN,UP -> new Face(d,layers,b0,plane,c0,b1,plane,c1);
            case NORTH,SOUTH -> new Face(d,layers,b0,c0,plane,b1,c1,plane);
            case WEST,EAST -> new Face(d,layers,plane,c0,b0,plane,c1,b1);
        };
    }

    private static boolean[][][] fill(List<AABB> boxes) {
        boolean[][][] filled=new boolean[16][16][16];
        for(var box:boxes)for(int y=lo(box.minY);y<hi(box.maxY);y++)for(int z=lo(box.minZ);z<hi(box.maxZ);z++)
            for(int x=lo(box.minX);x<hi(box.maxX);x++)filled[x][y][z]=true;
        return filled;
    }
    private static boolean boundary(Face f) {
        double expected=(f.direction().getAxisDirection()==Direction.AxisDirection.POSITIVE?1:-1)*f.layers()*DEPTH_PER_LAYER;
        if(f.direction().getAxisDirection()==Direction.AxisDirection.POSITIVE)expected+=1;
        return Math.abs(axisPlane(f)-expected)<1e-7;
    }
    private static double axisPlane(Face f){return switch(f.direction().getAxis()){case X->f.x0();case Y->f.y0();case Z->f.z0();};}
    private static int[] rect(Face f){return switch(f.direction().getAxis()){
        case X->new int[]{lo(f.z0()),lo(f.y0()),hi(f.z1()),hi(f.y1())};
        case Y->new int[]{lo(f.x0()),lo(f.z0()),hi(f.x1()),hi(f.z1())};
        case Z->new int[]{lo(f.x0()),lo(f.y0()),hi(f.x1()),hi(f.y1())};};}
    private static boolean neighborBoundary(boolean[][][] f,Direction d,int u,int v){return switch(d){
        case DOWN->cell(f,u,15,v);case UP->cell(f,u,0,v);case NORTH->cell(f,u,v,15);case SOUTH->cell(f,u,v,0);
        case WEST->cell(f,15,v,u);case EAST->cell(f,0,v,u);};}

    private static int axisSign(Direction direction){return direction.getAxisDirection()==Direction.AxisDirection.POSITIVE?1:-1;}
    private static boolean cell(boolean[][][] f,int x,int y,int z){return x>=0&&x<16&&y>=0&&y<16&&z>=0&&z<16&&f[x][y][z];}
    private static int lo(double value){return Math.clamp((int)Math.floor(value*16+1e-7),0,16);}
    private static int hi(double value){return Math.clamp((int)Math.ceil(value*16-1e-7),0,16);}
}
