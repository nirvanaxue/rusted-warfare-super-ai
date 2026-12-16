package com.corrodinggames.rts.game.ai.custom.training;

import java.util.Arrays;
import java.io.*;

/** Eval-only FP32 layers in PyTorch r,z,n gate order. A fresh instance per seat per match. */
final class Forecaster {
    private final int h;
    private final float[][] in,mem,out;
    private final float[] state,bi,bm,bo;
    private final boolean recurrent;
    Forecaster(String path) {
        try(DataInputStream d=new DataInputStream(new BufferedInputStream(new FileInputStream(path)))) {
            if (d.readInt()!=0x43544631 || d.readInt()!=65) throw new IOException("schema");
            recurrent=d.readInt()!=0;h=d.readInt();
            if (h<1 || h>128) throw new IOException("hidden");
            int dim=recurrent?3*h:h;
            in=matrix(d,dim,65);
            mem=recurrent?matrix(d,dim,h):null;
            bi=row(d,dim);bm=recurrent?row(d,dim):null;
            out=matrix(d,19,h);bo=row(d,19);
            state=new float[h];
            if(d.read()!=-1) throw new IOException("trailing");
        } catch(IOException e) {throw new IllegalArgumentException(e);}
    }
    private static float[] row(DataInputStream d,int n) throws IOException {
        float[] a=new float[n];
        for (int i=0;i<n;i++) if(!Float.isFinite(a[i]=d.readFloat())) throw new IOException("bad weights");
        return a;
    }
    private static float[][] matrix(DataInputStream d,int m,int n) throws IOException {
        float[][] a=new float[m][];
        for (int i=0;i<m;i++) a[i]=row(d,n);
        return a;
    }
    private static float[] linear(float[] x,float[][] w,float[] b) {
        float[] y=b.clone();
        for (int i=0;i<w.length;i++) for (int j=0;j<x.length;j++) y[i]+=x[j]*w[i][j];
        return y;
    }
    private static double sigmoid(double x) {return 1/(1+Math.exp(-x));}
    float[] step(Dispatch d) {
        float[] z=Arrays.copyOf(d.state,65);
        for(int i=0;i<17;i++) z[48+i]=Math.min(2,d.previous[i]);
        float[] a=linear(z,in,bi),b=recurrent?linear(state,mem,bm):null;
        for (int j=0;j<h;j++) {
            if (!recurrent) {state[j]=(float)Math.tanh(a[j]);continue;}
            double r=sigmoid(a[j]+b[j]),keep=sigmoid(a[h+j]+b[h+j]);
            double n=Math.tanh(a[2*h+j]+r*b[2*h+j]);
            state[j]=(float)(n+keep*(state[j]-n));
        }
        float[] score=linear(state,out,bo);
        for(int i=0;i<score.length;i++)score[i]=(float)sigmoid(score[i]);
        return score;
    }
}
