package com.corrodinggames.rts.game.ai.custom.training;

import java.io.*;
import java.util.*;

/** Context-conditioned optional projects alongside the classic economy. One categorical choice per clock. */
final class Intent {
    final int h,roles;
    private final float[][] in,mem,out;
    private final float[] state,bi,bm,bo;
    private final boolean recurrent;
    final boolean sample;
    final Random random;
    Intent(String key,boolean sample,long seed) {
        this.sample=sample;
        this.random=new Random(seed);
        try(DataInputStream d=new DataInputStream(new BufferedInputStream(new FileInputStream(System.getProperty("field.net."+key))))) {
            if (d.readInt()!=0x43544932 || d.readInt()!=101) throw new IOException("schema");
            recurrent=d.readInt()!=0;h=d.readInt();roles=d.readInt();
            if (h<1 || h>128 || (roles&1)!=1 || roles>=(1<<17)) throw new IOException("shape");
            int dim=recurrent?3*h:h;
            in=matrix(d,dim,101);
            mem=recurrent?matrix(d,dim,h):null;
            bi=row(d,dim);bm=recurrent?row(d,dim):null;
            out=matrix(d,18,h);bo=row(d,18);
            state=new float[h];
            if(d.read()!=-1)throw new IOException("trailing");
        } catch(IOException e) {throw new IllegalArgumentException(e);}
    }
    private static float[] row(DataInputStream d,int n) throws IOException {
        float[] a=new float[n];
        for (int i=0;i<n;i++) if(!Float.isFinite(a[i]=d.readFloat()))throw new IOException("bad weights");
        return a;
    }
    private static float[][] matrix(DataInputStream d,int m,int n) throws IOException {
        float[][] a=new float[m][];
        for(int i=0;i<m;i++)a[i]=row(d,n);
        return a;
    }
    private static float[] linear(float[] x,float[][] w,float[] b) {
        float[] y=b.clone();
        for(int i=0;i<w.length;i++)for(int j=0;j<x.length;j++)y[i]+=x[j]*w[i][j];
        return y;
    }
    private static double sigmoid(double x) {return 1/(1+Math.exp(-x));}
    int step(Dispatch d,float[] forecast,int available) {
        int mask=available&roles;
        float[] x=Arrays.copyOf(d.state,101);
        for(int i=0;i<17;i++){
            x[48+i]=Math.min(2,d.previous[i]);
            x[65+i]=(mask>>i)&1;
        }
        System.arraycopy(forecast,0,x,82,19);
        float[] a=linear(x,in,bi),b=recurrent?linear(state,mem,bm):null;
        for(int j=0;j<h;j++) {
            if(!recurrent){state[j]=(float)Math.tanh(a[j]);continue;}
            double r=sigmoid(a[j]+b[j]),keep=sigmoid(a[h+j]+b[h+j]);
            double n=Math.tanh(a[2*h+j]+r*b[2*h+j]);
            state[j]=(float)(n+keep*(state[j]-n));
        }
        float[] s=linear(state,out,bo);
        int choice=0;
        for(int i=1;i<17;i++)if((mask&(1<<i))!=0 && s[i]>s[choice])choice=i;
        double high=s[choice],sum=0;
        for(int i=0;i<17;i++)if((mask&(1<<i))!=0)sum+=Math.exp(s[i]-high);
        if(sample && mask>1) {
            double draw=sum*random.nextDouble();
            for(int i=0;i<17;i++)if((mask&(1<<i))!=0 && (draw-=Math.exp(s[i]-high))<=0){choice=i;break;}
        }
        double lp=s[choice]-high-Math.log(sum);
        Dispatch.report("F_POLICY ["+d.tick+","+mask+","+choice+","+lp+","+s[17]+"]");
        return choice;
    }
}
