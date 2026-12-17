package com.corrodinggames.rts.game.ai.custom.training;

import com.corrodinggames.rts.game.ai.custom.util.AiUnits;
import com.corrodinggames.rts.game.ai.strategy.AiContext;
import com.corrodinggames.rts.game.units.*;
import io.github.rwx.geometry.PointF;
import java.util.*;
import static com.corrodinggames.rts.game.ai.custom.training.MechPlaybook.distance;
import static com.corrodinggames.rts.game.ai.custom.training.MechPlaybook.point;
import static com.corrodinggames.rts.game.ai.custom.training.TidePlan.*;
import java.io.*;

/** Bounded feed-forward estimate for a local exchange, trained on 15 s group attrition. */
final class ClashNet {
    private final float[][] w=new float[32][Clash.DIM];
    private final float[] b=new float[32],v=new float[32];
    private final float offset;
    ClashNet(){
        try(DataInputStream in=new DataInputStream(new BufferedInputStream(
                new FileInputStream(System.getProperty("field.net.clash"))))){
            if(in.readInt()!=0x43544c31 || in.readInt()!=Clash.DIM || in.readInt()!=w.length)
                throw new IOException("Bad contact network shape");
            for(float[] row:w)fill(in,row);
            fill(in,b);fill(in,v);offset=in.readFloat();
            if(!Float.isFinite(offset)||in.read()!=-1)throw new IOException("Bad network payload");
        }catch(IOException io){throw new IllegalArgumentException(io);}
    }
    private static void fill(DataInputStream in,float[] row)throws IOException{
        for(int i=0;i<row.length;i++)if(!Float.isFinite(row[i]=in.readFloat()))throw new IOException("invalid float");
    }
    double score(float[] x){
        double z=offset;
        for(int j=0;j<w.length;j++){
            double a=b[j];
            for(int i=0;i<x.length;i++)a+=w[j][i]*x[i];
            z+=v[j]*Math.tanh(a);
        }
        return 1/(1+Math.exp(-z));
    }
}
