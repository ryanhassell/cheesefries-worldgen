package org.realisticworldgen.fabric;
import org.realisticworldgen.planet.*;import java.util.*;
/** Pure fail-closed projection of persisted shallow water into one ordered aeolian stencil. */
public final class SurfaceWetnessAeolianAdapter {
 public static final long POLICY_ID=0x5745544455535431L;
 public record Selection(int width,int height,List<Long> cellIds,List<Double> capacityMm){
  public Selection{long n=(long)width*height;if(width<1||height<1||n>AeolianTransport.Policy.bounded().maxCells()||cellIds==null||capacityMm==null||cellIds.size()!=n||capacityMm.size()!=n)throw new IllegalArgumentException("invalid wetness stencil selection");for(int i=0;i<n;i++)if(cellIds.get(i)==null||capacityMm.get(i)==null||!Double.isFinite(capacityMm.get(i))||capacityMm.get(i)<=0||capacityMm.get(i)>SurfaceWetnessSavedData.MAX_STORAGE_MM)throw new IllegalArgumentException("invalid wetness stencil cell");if(new HashSet<>(cellIds).size()!=n)throw new IllegalArgumentException("duplicate wetness stencil cell");cellIds=List.copyOf(cellIds);capacityMm=List.copyOf(capacityMm);}
  public long identity(){long h=Noise.mix(POLICY_ID^((long)width<<32)^height);for(int i=0;i<cellIds.size();i++)h=Noise.mix(h^cellIds.get(i)^Double.doubleToLongBits(capacityMm.get(i)));return h==0?POLICY_ID:h;}
 }
 /** Dust steps are whole live-wetness intervals. Catalog seconds are derived at each boundary, not multiplied by a rounded step length. */
 public record Authority(String wetnessSourceId,long selectionId,long ticksPerDustStep){public Authority{if(wetnessSourceId==null||wetnessSourceId.isBlank()||selectionId==0||ticksPerDustStep<SurfaceWetnessLiveService.INTERVAL_TICKS||ticksPerDustStep%SurfaceWetnessLiveService.INTERVAL_TICKS!=0)throw new IllegalArgumentException("invalid wetness-to-dust authority");}}
 private SurfaceWetnessAeolianAdapter(){}
 public static AeolianDustBridge.Wetness project(SurfaceWetnessSavedData data,AeolianDustBridge.State dust,
                                                 Selection selection,Authority authority){
  if(data==null||dust==null||selection==null||authority==null||!data.initialized())throw new IllegalArgumentException("complete persisted wetness projection required");
  var snapshot=data.snapshot();if(!snapshot.sourceId().equals(authority.wetnessSourceId())||!dust.wetnessSourceId().equals(authority.wetnessSourceId())||selection.identity()!=authority.selectionId()||dust.width()!=selection.width()||dust.height()!=selection.height())throw new IllegalArgumentException("wetness source, selection, and dust shape must match exactly");
  final long endSecond;try{endSecond=SurfaceWetnessLiveService.secondAtTick(Math.multiplyExact(Math.addExact(dust.endStep(),1),authority.ticksPerDustStep()));}catch(ArithmeticException e){throw new IllegalArgumentException("wetness-to-dust cursor overflows",e);}
  var storage=new ArrayList<Double>(selection.cellIds().size());for(int i=0;i<selection.cellIds().size();i++){long cell=selection.cellIds().get(i);var state=snapshot.cells().get(cell);if(state==null)throw new IllegalArgumentException("selected wetness cell is not persisted: "+cell);if(state.endSecond()!=endSecond)throw new IllegalArgumentException("selected wetness cell cursor does not match dust step: "+cell);if(state.storageMm()>selection.capacityMm().get(i))throw new IllegalArgumentException("persisted wetness exceeds selected capacity: "+cell);storage.add(state.storageMm());}
  return new AeolianDustBridge.Wetness(snapshot.sourceId(),dust.endStep(),storage,selection.capacityMm());
 }
}
