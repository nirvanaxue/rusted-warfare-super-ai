"""Follow-up development variants. Keep the frozen release and all its competitors untouched."""
from pathlib import Path
import shutil

def attach(out,change):
    shutil.copyfile(Path(__file__).with_name("probes")/"Relief.java",out/"Relief.java")
    town=out/'Town.java'
    change(town,'    final GuardPosts guard;','    final GuardPosts guard;\n    final Relief relief;')
    change(town,'        guard=new GuardPosts(this);','        guard=new GuardPosts(this);\n        relief=new Relief(this);')
    change(town,'        if(response.shift(c,economy,own,crew,free,hubs,seen))return true;',
        '''        if(relief.active()){
            if(relief.run(c,economy,free,seen))return true;
            if(relief.quiet())return false;
        }
        if(response.shift(c,economy,own,crew,free,hubs,seen))return true;''')
    change(out/'Dispatch.java','        return d.city.response.allow(type) && d.city.cycle.allow(type)',
        '''        return d.city.relief.allow(type) && d.city.response.allow(type) && d.city.cycle.allow(type)''')
