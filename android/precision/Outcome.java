package com.corrodinggames.rts.game.ai.custom.training;
import java.io.*;
final class Outcome{
    static final float[] w=new float[4];
    static {
        try(var f=new DataInputStream(MobilePolicy.open("push"))){
            for(int i=0;i<4;i++){w[i]=f.readFloat();if(!Float.isFinite(w[i]))throw new IOException("push");}
            if(f.read()!=-1 || w[0]<=0 || w[1]>=0)throw new IOException("invalid");
        }catch(IOException e){throw new IllegalStateException(e);}
    }
    static float test(float power,float enemy,boolean combined){
        double logit=w[0]*(power/40)+w[1]*(enemy/7)+(combined?w[2]:0)+w[3];
        return (float)(1/(1+Math.exp(-logit)));
    }
    static float need(float enemy){return Math.max(6,(.24f-w[1]*enemy/7-w[2]-w[3])*40/w[0]);}
}
