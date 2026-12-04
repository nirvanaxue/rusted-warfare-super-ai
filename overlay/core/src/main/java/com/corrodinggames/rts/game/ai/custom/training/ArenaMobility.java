package com.corrodinggames.rts.game.ai.custom.training;

import com.corrodinggames.rts.game.units.UnitMovementType;
import com.corrodinggames.rts.gameFramework.utility.GameViewUtils;
import io.github.rwx.geometry.PointF;

import java.util.List;

/** Detect when Hover movement reaches public resources that ground units cannot approach. */
final class ArenaMobility {
    private record Reach(int land,int hover,int total) {}
    private static final float[][] OFFSETS={{0,0},{24,0},{-24,0},{0,24},{0,-24},
            {38,38},{38,-38},{-38,38},{-38,-38}};

    private static short region(float x,float y,UnitMovementType type) {
        for(float[] o:OFFSETS) {
            short b=GameViewUtils.b(x+o[0],y+o[1],type);
            if(b>0)return b;
        }
        return -1;
    }

    private static boolean hasApproach(PointF p,short home,UnitMovementType m) {
        if(home<=0)return false;
        for(float[] o:OFFSETS)if(GameViewUtils.b(p.x+o[0],p.y+o[1],m)==home)return true;
        return false;
    }

    static long landApproaches(float x,float y,List<PointF> points) {
        short land=region(x,y,UnitMovementType.LAND);
        return points.stream().filter(q->hasApproach(q,land,UnitMovementType.LAND)).count();
    }

    static boolean preferHover(float x,float y,List<PointF> points,int team) {
        short land=region(x,y,UnitMovementType.LAND);
        short hover=region(x,y,UnitMovementType.HOVER);
        int g=0,h=0;
        for(var q:points) {
            if(hasApproach(q,land,UnitMovementType.LAND))g++;
            if(hasApproach(q,hover,UnitMovementType.HOVER))h++;
        }
        var f=new Reach(g,h,points.size());
        boolean useHover=f.total>=5 && f.hover>=5 && f.hover-f.land>=Math.max(4,f.total*.22)
                && f.land*1.65<f.hover;
        System.out.printf("RWAI_MOBILITY team=%d land=%d hover=%d sites=%d prefer=%s%n",team,g,h,points.size(),useHover);
        return useHover;
    }
}
