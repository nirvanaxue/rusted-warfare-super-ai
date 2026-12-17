package io.github.rwx.watch;
import java.io.File;
import javax.imageio.ImageIO;
public class Logo {
    public static void main(String[] args)throws Exception {
        for(int size:new int[]{16,32,48,64,128,256})
            ImageIO.write(Style.logo(size),"png",new File(args[0],"logo"+size+".png"));
    }
}
