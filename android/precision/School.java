package com.corrodinggames.rts.game.ai.custom.training;
import java.io.*;
final class School {
    final float[][][] w;
    final int size,out;
    School(String name,int inputs,int classes){
        size=inputs;out=classes;w=new float[3][][];
        try(var f=new DataInputStream(new BufferedInputStream(MobilePolicy.open(name)))){
            if(f.readInt()!=201218||f.readInt()!=inputs||f.readInt()!=classes)throw new IOException("schema");
            for(int i=0;i<3;i++){
                int[] n={64*size,64,32*64,32,out*32,out};
                w[i]=new float[6][];
                for(int k=0;k<6;k++){
                    float[] v=w[i][k]=new float[n[k]];
                    for(int j=0;j<v.length;j++)if(!Float.isFinite(v[j]=f.readFloat()))throw new IOException("nonfinite");
                }
            }
            if(f.read()!=-1)throw new IOException("length");
        }catch(IOException e){throw new IllegalStateException(e);}
    }
    static void layer(float[] x,float[] m,float[] b,float[] y,boolean activate){
        for(int i=0;i<y.length;i++){
            float z=b[i];
            for(int k=0;k<x.length;k++)z+=m[x.length*i+k]*x[k];
            y[i]=activate?Math.max(0,z):z;
        }
    }
    final float[] hidden=new float[64],mid=new float[32],logits=new float[5];
    void predict(float[] x,float[] result){
        java.util.Arrays.fill(result,0);
        for(int k=0;k<x.length;k++)x[k]=Math.max(-5,Math.min(5,x[k]));
        for(float[][] m:w){
            layer(x,m[0],m[1],hidden,true);layer(hidden,m[2],m[3],mid,true);
            for(int i=0;i<out;i++){
                float z=m[5][i];for(int j=0;j<32;j++)z+=m[4][i*32+j]*mid[j];
                result[i]+=z/3f;
            }
        }
        float max=result[0],s=0;
        for(float f:result)max=Math.max(max,f);
        for(int i=0;i<out;i++){result[i]=(float)Math.exp(result[i]-max);s+=result[i];}
        for(int i=0;i<out;i++)result[i]/=s;
    }
}
