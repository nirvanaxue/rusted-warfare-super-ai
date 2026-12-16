package com.corrodinggames.rts.game.ai.custom.training;
import java.io.*;
import java.util.Arrays;
import static com.corrodinggames.rts.game.ai.custom.training.MechPlaybook.distance;
import static com.corrodinggames.rts.game.ai.custom.training.CrossingNet.*;

final class Opening {
    private final float[][] w,o;
    private final float[] b,t;
    Opening(String file) {
        try(var in=new DataInputStream(new BufferedInputStream(new FileInputStream(file)))){
            if(in.readInt()!=0x53454131 || in.readInt()!=24 || in.readInt()!=16 || in.readInt()!=4)
                throw new IOException("wrong opening schema");
            w=matrix(in,16,24);b=row(in,16);o=matrix(in,4,16);t=row(in,4);
            if(in.read()!=-1)throw new IOException("trailing data");
        }catch(IOException e){throw new IllegalArgumentException(e);}
    }
    int suggest(Maritime m,TidePlan p) {
        float n=m.sites.size(),div=Math.max(n,1);
        float[] x=new float[24];
        x[0]=m.seaRatio;x[1]=m.remote/div;x[2]=m.coastal/div;x[3]=Math.min(2,n/24);
        x[4]=m.rival==null?0:Math.min(2,distance(m.home,m.rival)/2800);
        x[5]=Math.min(2,m.shore/6500f);x[6]=p.islands?1:0;
        x[7]=Math.min(2,p.nearby/6f);x[8]=p.nearby/div;x[9]=p.nearby<=1?1:0;
        x[10]=m.shore>=420?1:0;x[11]=Math.min(2,p.accessible/15f);
        int index=12;
        var source=Dispatch.LOCAL.get().state;
        for(int j:new int[]{2,4,5,6,9,10,24,26,30,36,37,46})x[index++]=source[j];
        float[] h=linear(w,b,x);
        for(int i=0;i<h.length;i++)h[i]=(float)Math.tanh(h[i]);
        float[] values=linear(o,t,h);
        int choice=0;
        float high=.06f;
        if(x[0]>=.065 && x[2]>0)for(int i=0;i<values.length;i++){
            if(!p.islands && (i==1 || i==2)) continue;
            if(values[i]>high){choice=i+1;high=values[i];}
        }
        System.out.println("SEA_NAV ["+m.now+","+choice+","+Arrays.toString(x)+","+Arrays.toString(values)+"]");
        return new int[]{0,1,2,12,16}[choice];
    }
}
