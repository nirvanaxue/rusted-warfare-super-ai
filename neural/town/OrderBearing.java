package com.corrodinggames.rts.game.ai.custom.training;

import com.corrodinggames.rts.game.units.*;
import com.corrodinggames.rts.gameFramework.Utility;
import io.github.rwx.geometry.PointF;

/** Mirrors the clipped enemy waypoint drawn by BaseUnit.O(). No target range leaves this adapter. */
final class OrderBearing {
    final float x,y,dx,dy;
    private OrderBearing(float x,float y,float angle){
        this.x=x;this.y=y;
        dx=Utility.fastCos(angle);dy=Utility.fastSin(angle);
    }
    static OrderBearing read(OrderableUnit owner,UnitCommand attack){
        if(owner.getCurrentWaypoint()!=attack || attack==null || attack.getCommandType()!=UnitCommandType.attack ||
                !attack.isUnitTargetCommand() || attack.getTargetUnit()==null || owner.isDead ||
                owner.transportContainer!=null)return null;
        float angle=Utility.getAngleBetweenPoints(owner.posX,owner.posY,attack.getTargetX(),attack.getTargetY());
        return new OrderBearing(owner.posX,owner.posY,angle);
    }
    PointF tip(){return new PointF(x+400f*dx,y+400f*dy);}
    PointF meet(OrderBearing b){
        float cross=dx*b.dy-dy*b.dx;
        if(Math.abs(cross)<.18f)return null;
        float u=((b.x-x)*b.dy-(b.y-y)*b.dx)/cross;
        float v=((b.x-x)*dy-(b.y-y)*dx)/cross;
        if(!(u>=10 && u<=1150 && v>=10 && v<=1150))return null;
        return new PointF(x+dx*u,y+dy*u);
    }
}
