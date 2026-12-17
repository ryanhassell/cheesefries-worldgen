package org.realisticworldgen.client;
/** Pure bounded cumulonimbus sampling for the particle-budget share already assigned to distant cloud. */
final class DistantStormCloudGeometry{
 record Sample(double dx,double dz,double heightFraction){}
 private DistantStormCloudGeometry(){}
 static Sample sample(int index,int count,double strength,long time,double windX,double windZ){
  return sample(index,count,strength,time,windX,windZ,1);
 }
 static Sample sample(int index,int count,double strength,long time,double windX,double windZ,double anvilScale){
  if(index<0||count<1||index>=count)throw new IllegalArgumentException("invalid cloud sample");
  double storm=Math.clamp(strength,0,1),height=Math.clamp(.06+.89*fraction(index*.7548776662466927+.23),0,1);
  double fill=.68*Math.sqrt(fraction(index*.5698402909980532+.17)),angle=index*2.399963229728653+time*.004;
  double rise=Math.sin(Math.PI*Math.clamp((height-.05)/.84,0,1));
  double lump=1+.14*Math.sin(height*Math.PI*7+.4);
  double body=(height<.16?18+5*storm:15+31*rise)*lump;
  double upper=Math.clamp((height-.70)/.25,0,1),anvil=upper*upper*(3-2*upper)*(8+55*storm)*Math.clamp(anvilScale,.75,1.5);
  double wx=windX,wz=windZ,length=Math.hypot(wx,wz);if(length<1e-9){wx=1;wz=0;length=1;}wx/=length;wz/=length;
  double crossX=-wz,crossZ=wx,along=Math.cos(angle)*(body+anvil)*fill*(1+.24*storm)+anvil*.48;
  double across=Math.sin(angle)*(body+anvil*.30)*fill*.78;
  return new Sample(wx*along+crossX*across,wz*along+crossZ*across,height);
 }
 private static double fraction(double value){return value-Math.floor(value);}
}
