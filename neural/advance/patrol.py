"""Post-freeze test on an already examined lesson. Never alter the packaged implementation.
A diagnostic JVM intercepts only build-time code generation for two optional ablations.
"""
from unittest.mock import patch
from .schedule import run,ARENA,arena,b
from .. import field
from ..field import change,sha,RELEASE21

def trial():
    pinned=arena.read(ARENA/'x_protocol_final.json')
    source=field.prepare_field
    recipe=pinned['arm']
    for mode in ('Hold','Escort'):
        stamp='15'+mode
        def instrument(root):
            d=source(root)
            from .revision import restore_initial
            restore_initial(d)
            if d.parent!=root or root.name!='town_roomX'+stamp:raise ValueError('not isolated')
            # Withhold bombers while there are fresh, observed anti-air sites covering the submarine.
            change(d/'Strike.java','    boolean hqCleared;', '''    boolean hqCleared;
    boolean protectedWater(PointF q){
        if(q==null)return false;
        for(var m:sites.values())if(m.range>0 && distance(q,m.at)<m.range+225)return true;
        return false;
    }''')
            f=d/'MaritimeCleanup.java'
            change(f,'        int need=cleared?', '''        if(cleared && z.has("seaDepthCharge") && z.sortie.protectedWater(last))return false;
        int need=cleared?''')
            if mode=='Escort':
                # Leave the direct flight planner in control until it has opened a route.
                change(f,'        var rest=new ArrayList<OrderableUnit>();','''        if(cleared && z.sortie.protectedWater(last))return army;
        var rest=new ArrayList<OrderableUnit>();''')
                change(d/'Strike.java','            if(hqCleared && m.rank==8)v-=8;','''            if(hqCleared && m.rank==8)v-=8;
            if(hqCleared && z.cleanup.on() && m.rank==4)v-=16;''')
                change(d/'Strike.java','                desired=Math.max(desired,minimum);','''                desired=Math.max(desired,minimum);
                if(hqCleared && z.cleanup.on() && posts>5)desired=Math.min(195,desired+50);''')
            return d
        with patch.object(field,'prepare_field',instrument):
            run('probe'+mode,stamp,recipe,'23','lesson',7200,1,course='shore',points=(3000,),weight='clash2')
        info=arena.read(ARENA/'build'/('town_roomX'+stamp)/'build.json')
        if info['engine']==pinned['engine']:raise ValueError('no change')
if __name__=='__main__':trial()
