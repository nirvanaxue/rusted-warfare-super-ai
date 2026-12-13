"""Install idempotent static map hooks in the pinned RWX source. No gameplay state is read."""
from pathlib import Path
import sys

game = Path(sys.argv[1]) / 'core/src/main/java/com/corrodinggames/rts/game'

def add(rel, anchor, line):
    p = game / rel
    txt = p.read_text(encoding='utf8')
    if line in txt:
        return
    if txt.count(anchor) != 1:
        raise ValueError(f'Unexpected map reader in {rel}')
    p.write_text(txt.replace(anchor, anchor + '\n' + line), encoding='utf8', newline='\n')

add('map/TileMap.java', '    public ArrayList<Point> unitObjects = new ArrayList();',
    '    public final com.corrodinggames.rts.game.ai.custom.training.MapPreview crimsonPreview = new com.corrodinggames.rts.game.ai.custom.training.MapPreview();')
add('map/TileMap.java','        this.unitObjects.clear();','        this.crimsonPreview.clear();')
# Read the raw marker before looking up a team. Empty spawn slots must stay in the preview.
add('map/MapTile.java','                String property4 = embeddedPngBase64.getProperty("team");',
    '''                tileMap.crimsonPreview.marker(property2, property3, property4,
                        s * tileMap.tileWorldSizeX + tileMap.halfTileWorldSizeX,
                        s2 * tileMap.tileWorldSizeY + tileMap.halfTileWorldSizeY);''')
add('map/MapObject.java','                String property3 = properties.getProperty("team");',
    '                tileMap.crimsonPreview.marker(property, property2, property3, fD, fE);')
add('GameLogic.java','            this.pathfindingEngine.a(this.tileMap, z2);',
    '            this.tileMap.crimsonPreview.prepare(this.tileMap);')
