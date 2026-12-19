import javax.imageio.ImageIO;
import java.io.File;
class Export {
 public static void main(String[] args) throws Exception {
  var sheet=ImageIO.read(new File(args[0]));
  if(sheet.getWidth()!=32||sheet.getHeight()!=32) throw new IllegalArgumentException();
  var names=new String[]{"spring_vent","spring_vent_b","spring_vent_c","spring_vent_d"};
  for(int i=0;i<4;i++)
   ImageIO.write(sheet.getSubimage((i%2)*16,(i/2)*16,16,16),"png",new File(args[1],names[i]+".png"));
 }
}
