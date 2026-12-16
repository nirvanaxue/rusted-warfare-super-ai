package com.corrodinggames.rts.game.ai.custom.training;

import java.io.*;
import java.util.Arrays;
import io.github.rwx.geometry.PointF;
import com.corrodinggames.rts.game.units.OrderableUnit;
import static com.corrodinggames.rts.game.ai.custom.training.MechPlaybook.*;

/** Learn from the outcomes of earlier crossings. Predictions never bypass the route or visibility checks. */
final class CrossingNet {
    private final float[][] input,history,site,output;
    private final float[] bi,bh,bs,bo,hidden=new float[32];
    private final boolean gru;
    private final Maritime m;
    private int logged,steps;
    CrossingNet(Maritime m,String key) {
        this.m=m;
        try (var d=new DataInputStream(new BufferedInputStream(new FileInputStream(System.getProperty("field.net."+key))))){
            if (d.readInt()!=0x52574d32 || d.readInt()!=55 || d.readInt()!=9 || d.readInt()!=32 || d.readInt()!=32)
                throw new IOException("schema");
            gru=d.readInt()!=0;
            int size=gru?96:32;
            input=matrix(d,size,55);history=gru?matrix(d,size,32):null;
            bi=row(d,size);bh=gru?row(d,size):null;
            site=matrix(d,32,41);bs=row(d,32);
            output=matrix(d,3,32);bo=row(d,3);
            if(d.read()!=-1)throw new IOException("trailing bytes");
        }catch(IOException e){throw new IllegalArgumentException(e);}
    }
    static float[] row(DataInputStream d,int n)throws IOException{
        float[] a=new float[n]; for(int i=0;i<n;i++)if(!Float.isFinite(a[i]=d.readFloat()))throw new IOException("nonfinite");return a;
    }
    static float[][] matrix(DataInputStream d,int n,int k)throws IOException{
        float[][] a=new float[n][];
        for(int i=0;i<n;i++)a[i]=row(d,k);return a;
    }
    static float[] linear(float[][] w,float[] b,float[] x){
        float[] y=b.clone();
        for(int i=0;i<w.length;i++)for(int j=0;j<x.length;j++)y[i]+=w[i][j]*x[j];
        return y;
    }
    static float sigmoid(float v){return (float)(1/(1+Math.exp(-v)));}
    void step(){
        if (m.now!=25+steps*150)throw new IllegalStateException("crossing clock");
        steps++;
        float[] x=Arrays.copyOf(Dispatch.LOCAL.get().state,55);
        int[] extra={m.baseMines,m.away,m.upgraded,m.engineers,m.yards,m.ships,m.seenShips};
        float[] div={6,6,6,3,3,4,4};
        for(int i=0;i<7;i++)x[i+48]=Math.min(4,extra[i]/div[i]);
        float[] z=linear(input,bi,x),r=gru?linear(history,bh,hidden):null;
        for(int i=0;i<32;i++) {
            if(!gru)hidden[i]=(float)Math.tanh(z[i]);
            else {
                float reset=sigmoid(z[i]+r[i]),update=sigmoid(z[i+32]+r[i+32]);
                float proposal=(float)Math.tanh(z[i+64]+reset*r[i+64]);
                hidden[i]=proposal+update*(hidden[i]-proposal);
            }
        }
    }
    double cost(Maritime.Site s,OrderableUnit u) {
        if (m.rival==null || !s.remote() || m.sites.isEmpty())return 0;
        float span=Math.max(1,distance(m.home,m.rival));
        float[] x=Arrays.copyOf(hidden,41);
        x[32]=Math.min(5,Math.round(distance(point(u),s.q()))/1000f);
        x[33]=Math.min(5,s.other()/4f);
        x[34]=Math.min(5,s.depth()/1200f);
        x[35]=Math.min(5,s.rival()/1200f);
        x[36]=Math.min(3,s.depth()/span);
        x[37]=Math.min(3,s.rival()/span);
        x[38]=m.remote/(float)m.sites.size();x[39]=m.coastal/(float)m.sites.size();x[40]=m.seaRatio;
        float[] a=linear(site,bs,x);
        for(int i=0;i<a.length;i++)a[i]=(float)Math.tanh(a[i]);
        float[] y=linear(output,bo,a);
        for(int i=0;i<3;i++)y[i]=sigmoid(y[i]);
        if(logged!=m.now){
            logged=m.now;
            System.out.println("SEA_PRED ["+m.now+","+s.id()+","+Arrays.toString(Arrays.copyOfRange(x,32,41))+","+Arrays.toString(y)+"]");
        }
        return 480-1650*(.15*y[0]+.35*y[1]+.5*y[2]);
    }
}
