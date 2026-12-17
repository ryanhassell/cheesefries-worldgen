package org.realisticworldgen.client;

import net.minecraft.core.Direction;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;

/** Deterministically joins adjacent coplanar coating quads without filling holes. */
final class WeatherSurfaceCoatingFarMesh {
    record Quad<M>(M material,WeatherSurfaceCoatingMesh.Face face) {}
    private record Key<M>(M material,Direction direction,int layers,long plane) {}
    private record Rect(int u0,int v0,int u1,int v1) {}
    private WeatherSurfaceCoatingFarMesh() {}

    static <M> List<Quad<M>> merge(List<Quad<M>> input) {
        var groups=new LinkedHashMap<Key<M>,ArrayList<Rect>>();
        for(var quad:input) {
            var f=quad.face();var key=new Key<>(quad.material(),f.direction(),f.layers(),plane(f));
            groups.computeIfAbsent(key,ignored->new ArrayList<>()).add(rect(f));
        }
        var output=new ArrayList<Quad<M>>();
        for(var group:groups.entrySet())for(var rectangle:mergeRects(group.getValue()))
            output.add(new Quad<>(group.getKey().material(),face(group.getKey(),rectangle)));
        return List.copyOf(output);
    }

    private static List<Rect> mergeRects(List<Rect> source) {
        var horizontal=new ArrayList<Rect>();var sorted=new ArrayList<>(source);
        sorted.sort(Comparator.comparingInt(Rect::v0).thenComparingInt(Rect::v1).thenComparingInt(Rect::u0).thenComparingInt(Rect::u1));
        for(var next:sorted) {
            if(!horizontal.isEmpty()) {
                var previous=horizontal.getLast();
                if(previous.v0==next.v0&&previous.v1==next.v1&&previous.u1==next.u0) {
                    horizontal.set(horizontal.size()-1,new Rect(previous.u0,previous.v0,next.u1,previous.v1));continue;
                }
            }
            horizontal.add(next);
        }
        horizontal.sort(Comparator.comparingInt(Rect::u0).thenComparingInt(Rect::u1).thenComparingInt(Rect::v0).thenComparingInt(Rect::v1));
        var vertical=new ArrayList<Rect>();
        for(var next:horizontal) {
            if(!vertical.isEmpty()) {
                var previous=vertical.getLast();
                if(previous.u0==next.u0&&previous.u1==next.u1&&previous.v1==next.v0) {
                    vertical.set(vertical.size()-1,new Rect(previous.u0,previous.v0,previous.u1,next.v1));continue;
                }
            }
            vertical.add(next);
        }
        return vertical;
    }

    private static long plane(WeatherSurfaceCoatingMesh.Face f){return switch(f.direction().getAxis()){
        case X->Double.doubleToLongBits(f.x0());case Y->Double.doubleToLongBits(f.y0());case Z->Double.doubleToLongBits(f.z0());};}
    private static Rect rect(WeatherSurfaceCoatingMesh.Face f){return switch(f.direction().getAxis()){
        case X->new Rect(unit(f.z0()),unit(f.y0()),unit(f.z1()),unit(f.y1()));
        case Y->new Rect(unit(f.x0()),unit(f.z0()),unit(f.x1()),unit(f.z1()));
        case Z->new Rect(unit(f.x0()),unit(f.y0()),unit(f.x1()),unit(f.y1()));};}
    private static <M> WeatherSurfaceCoatingMesh.Face face(Key<M> key,Rect r) {
        double p=Double.longBitsToDouble(key.plane),u0=r.u0/16d,v0=r.v0/16d,u1=r.u1/16d,v1=r.v1/16d;
        return switch(key.direction.getAxis()){
            case X->new WeatherSurfaceCoatingMesh.Face(key.direction,key.layers,p,v0,u0,p,v1,u1);
            case Y->new WeatherSurfaceCoatingMesh.Face(key.direction,key.layers,u0,p,v0,u1,p,v1);
            case Z->new WeatherSurfaceCoatingMesh.Face(key.direction,key.layers,u0,v0,p,u1,v1,p);};
    }
    private static int unit(double coordinate){return (int)Math.round(coordinate*16);}
}
