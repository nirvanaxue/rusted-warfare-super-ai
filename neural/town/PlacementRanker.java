package com.corrodinggames.rts.game.ai.custom.training;

import com.corrodinggames.rts.game.ai.custom.util.*;
import com.corrodinggames.rts.game.ai.strategy.AiContext;
import com.corrodinggames.rts.game.units.*;
import com.corrodinggames.rts.gameFramework.GameEngine;
import io.github.rwx.geometry.PointF;
import java.util.*;
import static com.corrodinggames.rts.game.ai.custom.training.MechPlaybook.distance;
import static com.corrodinggames.rts.game.ai.custom.training.MechPlaybook.point;
import static com.corrodinggames.rts.game.ai.custom.training.TidePlan.*;
import static com.corrodinggames.rts.game.ai.custom.training.CrimsonEconomy.make;
import static com.corrodinggames.rts.game.ai.custom.training.CrimsonEconomy.idle;
import static com.corrodinggames.rts.game.ai.custom.training.CrimsonEconomy.building;

/** Small 22 -> 24 -> 1 player preference model. It never makes a site legal. */
final class PlacementRanker {
    private final float[][] input=new float[24][22];
    private final float[] bias=new float[24],head=new float[24];
    private final Town z;
    private final float[] x=new float[22];
    private int logged;
    PlacementRanker(Town town){
        z=town;
        try(var in=new java.io.DataInputStream(new java.io.BufferedInputStream(
                new java.io.FileInputStream(System.getProperty("field.net.urban"))))){
            if(in.readInt()!=0x43544750 || in.readInt()!=22 || in.readInt()!=24)throw new java.io.IOException("shape");
            for(var r:input)read(in,r);
            read(in,bias);read(in,head);
            if(in.read()!=-1)throw new java.io.IOException("trailing weights");
        }catch(java.io.IOException e){throw new IllegalArgumentException(e);}
    }
    private static void read(java.io.DataInputStream in,float[] v)throws java.io.IOException{
        for(int i=0;i<v.length;i++)if(!Float.isFinite(v[i]=in.readFloat()))throw new java.io.IOException("nonfinite");
    }
    int kind(UnitType r){
        if(z.generator(r))return 0;
        if(r==z.hangar)return 1;
        if(z.groundPlant(r))return 2;
        if(r==z.lab)return 3;
        if(r==z.aa || r==z.aa2 || r==z.aa3)return 4;
        if(r==z.repair || r==z.screen)return 6;
        if(z.post(r))return 5;
        return r.p() || r==AiUnits.extractorT1()?-2:-1;
    }
    float choose(UnitType r,TownGrid.Plot site){
        int role=kind(r);
        if(role<0)return 0;
        float near=850,kin=850,fort=850,shop=850,mine=850;
        int adjacent=0,cover=0,line=0,align=0;
        PointF q=site.q();
        for(var u:z.sites){
            float dx=Math.abs(q.x-u.posX),dy=Math.abs(q.y-u.posY);
            if(dx>850 || dy>850)continue;
            int k=kind(u.r());
            float d=(float)Math.sqrt(dx*dx+dy*dy);
            near=Math.min(d,near);
            if(k==role){
                kin=Math.min(d,kin);
                if(d<=245)adjacent++;
                if(Math.min(dx,dy)<3 && d<=210)line++;
                if(Math.min(dx,dy)<3 && d<=480)align++;
            }
            if(k>=4){fort=Math.min(fort,d);if(d<=290)cover++;}
            if(k>=0 && k<4)shop=Math.min(shop,d);
            if(k==-2)mine=Math.min(mine,d);
        }
        Arrays.fill(x,0);
        x[role]=1;
        x[7]=Math.min(2,site.d()/800);
        x[8]=Math.min(2,Math.max(-1,site.depth()/750));
        x[9]=Math.min(2,Math.abs(site.flank())/600);
        x[10]=Math.min(1,Math.max(-.25f,site.depth()/z.span));
        x[11]=near/850;x[12]=kin/850;x[13]=fort/850;x[14]=shop/850;x[15]=mine/850;
        x[16]=Math.min(1,adjacent/6f);x[17]=Math.min(1,cover/6f);
        x[18]=Math.min(1,line/2f);x[19]=Math.min(1,align/5f);
        x[20]=kin>0 && kin<=85?1:0;x[21]=near>0 && near<48?1:0;
        float total=0;
        for(int i=0;i<24;i++){
            float v=bias[i];
            for(int j=0;j<22;j++)v+=input[i][j]*x[j];
            total+=head[i]*(float)Math.tanh(v);
        }
        if(logged<z.now){
            logged=z.now+900;
            System.out.println("TOWN_SCORE "+z.p.fieldTeam+" "+z.now+" "+total+" "+Arrays.toString(x));
        }
        return total;
    }
}
