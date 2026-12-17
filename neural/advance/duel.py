"""Direct edition comparison. The runtime adapter only routes the two different Clash weight files."""
from unittest.mock import patch
from .. import field
from . import schedule
from ..field import ARENA,arena,sha,change

def main():
    old=arena.read(ARENA/'x_protocol_update.json')
    new=arena.read(ARENA/'x_rematch_challenge.json')
    assert old['weights']['clash']==sha(ARENA/'weights/clash2/clash.bin')
    assert new['model']==sha(ARENA/'weights/clash3/clash.bin')
    assert 'Bearing' in new['recipe'].split('+') and 'seaBearing' not in old['candidate']
    assert old['weights']==dict(arena.read(ARENA/'town_follow.json')['models'],clash=old['weights']['clash'])
    prepare=field.prepare_field
    def adapter(root):
        assert root.name=='town_roomX23pair'
        folder=prepare(root)
        for file in (ARENA/'build/town_roomX23/sources').glob('*.java'):
            if sha(folder/file.name)!=sha(file):raise ValueError('strategy source drift: '+file.name)
        change(folder/'ContactOrder.java','new ClashNet()','new ClashNet(z.has("seaBearing"))')
        change(folder/'ClashNet.java','ClashNet(){','ClashNet(boolean latest){')
        change(folder/'ClashNet.java','System.getProperty("field.net.clash")',
               'System.getProperty(latest?"field.net.clash":"field.net.previous")')
        return folder
    def launch(args):
        args.model.append('previous='+str(ARENA/'weights/clash2/clash.bin'))
        field.launch(args)
    with patch.object(field,'prepare_field',adapter),patch.object(schedule,'launch',launch),\
         patch.dict(field.POLICIES,previous=field.POLICIES['v111']),patch.dict(field.TOWN_RIVALS,previous=old['candidate']):
        schedule.run('face','23pair',new['recipe'],'4,12,20,3,1,23,22,45,2,6,15,24','previous',
                     3600,5,seed=940921,weight='clash3')

if __name__=='__main__':main()
