package com.corrodinggames.rts.game.ai.custom.training;
import java.io.*;
import java.util.*;

/** Six conditional action advantages against leaving the current orders alone. */
final class MoveNet {
    final int width,count,supported,actions;
    final float floor;
    private final float[] mean,scale;
    private final float[][][] in,out;
    private final float[][] hiddenBias,outputBias;
    MoveNet(){
        try(var file=new DataInputStream(new BufferedInputStream(
                new FileInputStream(System.getProperty("field.net.moves"))))){
            if(file.readInt()!=0x42524331 || file.readInt()!=Engagement.DIM)throw new IOException("move feature schema");
            width=file.readInt();
            actions=file.readInt();
            if(width!=32 || actions!=6 && actions!=11)throw new IOException("move layers");
            count=file.readInt();supported=file.readInt();floor=file.readFloat();
            if(count!=3 || supported<2 || supported>=(1<<(actions+1)) || !Float.isFinite(floor) || floor<0 || floor>.5f)
                throw new IOException("move configuration");
            mean=read(file,Engagement.DIM);
            scale=read(file,Engagement.DIM);
            in=new float[count][width][];out=new float[count][actions][];
            hiddenBias=new float[count][];outputBias=new float[count][];
            for(int n=0;n<count;n++){
                for(int i=0;i<width;i++)in[n][i]=read(file,Engagement.DIM);
                hiddenBias[n]=read(file,width);
                for(int i=0;i<actions;i++)out[n][i]=read(file,width);
                outputBias[n]=read(file,actions);
            }
            if(file.read()!=-1)throw new IOException("extra weights");
        }catch(IOException e){throw new IllegalArgumentException(e);}
    }
    private static float[] read(DataInputStream file,int len)throws IOException{
        float[] v=new float[len];
        for(int i=0;i<len;i++)if(!Float.isFinite(v[i]=file.readFloat()))throw new IOException("nonfinite move parameter");
        return v;
    }
    double[] score(float[] raw){
        float[] x=new float[raw.length];
        for(int i=0;i<x.length;i++)x[i]=Math.max(-4,Math.min(4,(raw[i]-mean[i])*scale[i]));
        double[] a=new double[actions+1],b=new double[actions+1],h=new double[width];
        for(int k=0;k<count;k++){
            for(int j=0;j<width;j++){
                double z=hiddenBias[k][j];
                for(int i=0;i<x.length;i++)z+=in[k][j][i]*x[i];
                h[j]=Math.tanh(z);
            }
            for(int j=1;j<a.length;j++){
                double z=outputBias[k][j-1];
                for(int i=0;i<width;i++)z+=out[k][j-1][i]*h[i];
                a[j]+=z;b[j]+=z*z;
            }
        }
        for(int j=1;j<a.length;j++){
            double mu=a[j]/count;
            a[j]=mu-.5*Math.sqrt(Math.max(0,b[j]/count-mu*mu));
        }
        return a;
    }
    int choose(double[] scores,int permitted,double threshold){
        int selection=0;
        for(int j=1;j<=actions;j++)if(((supported&permitted)&(1<<j))!=0 && scores[j]>threshold){
            selection=j;threshold=scores[j];
        }
        return selection;
    }
}
