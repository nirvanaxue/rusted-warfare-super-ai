"""Apply Crimson III to a dedicated Android workspace."""
from pathlib import Path
import hashlib
import json

root=Path(__file__).resolve().parent
old=root/'.local/ct024-release/stage/rwx'
out=root/'.local/ct024-release/rwx'
java='core/src/main/java/com/corrodinggames/rts/game/ai/'
source=root/'overlay'/java/'custom/training'
app="core/src/main/kotlin/io/github/rwx/"
core=root/'.local/upstream'/json.loads((root/'environment.json').read_text())['rwx']['folder']

def write(p,value):
    p=out/p
    value=value.encode('utf8') if isinstance(value,str) else value
    if not p.exists() or p.read_bytes()!=value:
        p.parent.mkdir(exist_ok=True,parents=True)
        p.write_bytes(value)

def change(rel,pairs):
    s=(old/rel).read_text(encoding="utf8")
    for before,after in pairs:
        if s.count(before)!=1:raise ValueError((rel,before,s.count(before)))
        s=s.replace(before,after)
    write(rel,s)

def mobile_java(txt):
    # API 28 compatibility for recent Java collection conveniences.
    txt=txt.replace('.getFirst()', '.get(0)').replace('guns.getLast()', 'guns.get(guns.size() - 1)')
    txt=txt.replace('Math.clamp(flying, 4, 12)','Math.max(4, Math.min(flying, 12))')
    txt=txt.replace('.toList()', '.collect(java.util.stream.Collectors.toList())')
    txt=txt.replace('java.util.stream.Collectors.collect(java.util.stream.Collectors.toList())','java.util.stream.Collectors.toList()')
    txt=txt.replace('Collectors.collect(java.util.stream.Collectors.toList())','Collectors.toList()')
    txt=txt.replace('group.subList(start, Math.min(group.size(), start + 6)).toArray(OrderableUnit[]::new)', 'group.subList(start, Math.min(group.size(), start + 6)).toArray(new OrderableUnit[0])')
    txt=txt.replace('stop.toArray(OrderableUnit[]::new)','stop.toArray(new OrderableUnit[0])')
    return txt.replace('Math.clamp(distance(a,q)-95f,40f,139f)',
                       'Math.max(40f, Math.min(distance(a,q)-95f,139f))')

from android.ct3 import assemble

for name,code in assemble(root,source,core,java).items():
    txt=mobile_java(code)
    f=Path(name)
    if f.name=='TrainingStrategy.java':
        txt=txt.replace('Crimson II (','赤潮 (').replace('赤潮 II（','赤潮（')
        txt=txt.replace('private static final String DEFAULT = "adaptive:3:5:650:900";','private static final String DEFAULT = "crimson:6:5:500:900";')
        txt=txt.replace('Boolean.getBoolean("rwai.crimsonLobby")','"true".equals(System.getProperty("rwai.crimsonLobby", "true"))')
    write(java+('strategy/' if f.name=='AiOrders.java' else 'custom/training/')+f.name,txt)
for path in (root/'android/models').glob('*.bin'):
    write('core/src/main/resources/ct3/'+path.name,path.read_bytes())
catalog=java+'custom/CustomAiCatalog.java'
registered=(core/catalog).read_text(encoding='utf8')
assert registered.count("TrainingStrategy.duelDefinition(")==2
entry='com.corrodinggames.rts.game.ai.custom.training.TrainingStrategy.'
registered=registered.replace('                '+entry+'definition(),\n','')
registered=registered.replace(entry+'duelDefinition(',entry+'escortDefinition(')
write(catalog,registered)
# Keep the old numerical income identities in saved games and replays without extra selectable entries.
registry=java+'strategy/AiRegistry.java'
lookup=(core/registry).read_text('utf8')
assert lookup.count('return BY_CODE.get(code);')==lookup.count('return BY_ID.get(id);')==1
lookup=lookup.replace('return BY_CODE.get(code);','''return BY_CODE.get(switch(code){
        case 90,91,93 -> 95;
        case 92,94 -> 96;
        default -> code;
    });''')
lookup=lookup.replace('return BY_ID.get(id);','''if(id==null)return null;
        return switch(id){
            case "rwai.training.v1","rwai.crimson2.equal","rwai.town.equal" -> BY_CODE.get(95);
            case "rwai.crimson2.plus","rwai.town.plus" -> BY_CODE.get(96);
            default -> BY_ID.get(id);
        };''')
write(registry,lookup)
for part in ('map/TileMap.java', 'map/MapTile.java', 'map/MapObject.java', 'GameLogic.java'):
    rel = 'core/src/main/java/com/corrodinggames/rts/game/' + part
    data = (core / rel).read_bytes()
    if b'crimsonPreview' not in data:
        raise RuntimeError("Run bootstrap.ps1 to install the public map reader first")
    write(rel, data)
change('android/build.gradle.kts', [('versionCode = 10501','versionCode = 20401'),
    ('versionName = "1.15-CT-0.1.5"', 'versionName = "1.15-CT-0.2.4"')])
change(app+'ui/model/MainMenuViewModel.kt',[
    ('CrimsonDuel({ "赤潮挑战 · 1v1" }),','CrimsonDuel({ "赤潮 · 1.5×" }),\n    CrimsonFair({ "赤潮 · 同经济" }),'),
    ('        add(MainMenuAction.CrimsonDuel)\n        add(MainMenuAction.SinglePlayer)\n        add(MainMenuAction.WatchReplay)',
     '        add(MainMenuAction.CrimsonDuel)\n        add(MainMenuAction.CrimsonFair)\n        add(MainMenuAction.WatchReplay)\n        add(MainMenuAction.SinglePlayer)'),
    ('MainMenuAction.CrimsonDuel -> "1V1"', 'MainMenuAction.CrimsonDuel -> "1.5x"\n            MainMenuAction.CrimsonFair -> "1x"')])
change(app+'ui/MainMenuNavigation.kt',[
    ('MainMenuAction.CrimsonDuel, MainMenuAction.Sandbox -> MainMenuOutcome.Navigate(AppScreen.BattleRoom)',
     '''MainMenuAction.CrimsonDuel, MainMenuAction.CrimsonFair -> MainMenuOutcome.NavigateToLevelSelect(LevelSelectMode.Skirmish)
        MainMenuAction.Sandbox -> MainMenuOutcome.Navigate(AppScreen.BattleRoom)''')])
change('ui/src/commonMain/kotlin/io/github/rwx/ui/screen/MainMenuScreen.kt',[
    ('MainMenuAction.CrimsonDuel, MainMenuAction.SinglePlayer -> Icon.Map',
     'MainMenuAction.CrimsonDuel -> Icon.Sandbox\n        MainMenuAction.CrimsonFair, MainMenuAction.SinglePlayer -> Icon.Map')])
change(app+'app/ActionRouter.kt',[
    ('    private fun handleMenuAction(action: MainMenuAction) {','''    private var crimsonPlus: Boolean? = null

    private fun handleMenuAction(action: MainMenuAction) {
        crimsonPlus = when (action) {
            MainMenuAction.CrimsonDuel -> true
            MainMenuAction.CrimsonFair -> false
            else -> null
        }'''),
    ('''                } else if (action == MainMenuAction.CrimsonDuel) {
                    val enter: () -> Unit = {
                        if (battleRoomController.prepareCrimsonDuel()) navigator.navigateTo(AppScreen.BattleRoom)
                    }
                    if (canResume()) showStartNewGameDialog(enter) else enter()
''',''),
    ('''        battleRoomController.prepareForMap(map)
        navigator.navigateTo(AppScreen.BattleRoom)''','''        val plus = crimsonPlus
        if (plus != null && (map.type == LevelSelectMode.Skirmish || map.type == LevelSelectMode.CustomMaps)) {
            if (!battleRoomController.prepareCrimsonDuel(map, plus)) return
        } else {
            battleRoomController.prepareForMap(map)
        }
        navigator.navigateTo(AppScreen.BattleRoom)''')])
change(app+'app/BattleRoomController.kt',[
    ('''    fun prepareCrimsonDuel(): Boolean {
        val mode = LevelSelectMode.Skirmish
        val map = levelSelectViewModelFactory.create(mode).items()
            .firstOrNull { it.fileName.contains("Fire Bridge", ignoreCase = true) }
        if (map == null) {
            showUnavailableDialog("未找到 Fire Bridge 地图")
            return false
        }
        beginRoom()
        selectedMode = mode
        selectedMap = map
        returnScreen = AppScreen.MainMenu''','''    fun prepareCrimsonDuel(map: MapEntry, plus: Boolean): Boolean {
        if ((map.playerCount ?: 2) < 2) {
            showUnavailableDialog("请选择至少有两个出生点的地图")
            return false
        }
        beginRoom()
        selectedMode = map.type
        selectedMap = map
        returnScreen = AppScreen.LevelSelect'''),
    ('aiDifficulty = com.corrodinggames.rts.game.ai.custom.training.TrainingStrategy.CODE',
     '''aiDifficulty = when {
                plus -> com.corrodinggames.rts.game.ai.custom.training.TrainingStrategy.ESCORT_PLUS
                else -> com.corrodinggames.rts.game.ai.custom.training.TrainingStrategy.ESCORT
            }''')])
change(app+'app/BattleRoomHelpers.kt',[
    ('                settings = room.options,','''                settings = room.options,
                soloDifficulty = players.singleOrNull { it.isAI && !it.isSpectator }
                    ?.let { it.aiDifficultyOverride ?: room.options.aiDifficulty },'''),
    ('    settings: GameRoomSettings,\n    networkStatusText:', '    settings: GameRoomSettings,\n    soloDifficulty: Int? = null,\n    networkStatusText:'),
    ('options = listOf(0.5f, 1.0f, 1.5f, 2.0f, 3.0f, 5.0f).map',
     'options = listOf(0.5f, 1.0f, 1.5f, 2.0f, 2.5f, 3.0f, 5.0f).map'),
    ('''selectedIndex = listOf(0.5f, 1.0f, 1.5f, 2.0f, 3.0f, 5.0f)
                    .indexOf(options.incomeMultiplier)
                    .coerceAtLeast(1),''',
     '''selectedIndex = listOf(0.5f, 1.0f, 1.5f, 2.0f, 2.5f, 3.0f, 5.0f)
                    .indexOf(options.incomeMultiplier)
                    .let { if (it < 0) 1 else it },'''),
    ('    val lines = statusLines ?: buildList {','    val ordinaryLines = statusLines ?: buildList {'),
    ('    if (requiredModsSummary.isNullOrBlank() || lines.any { it.contains("Required Mods") }) {',
     '''    val lines = if (soloDifficulty != null && soloDifficulty in 91..96) {
        val room = settings.incomeMultiplier
        val effective = if (soloDifficulty == 92 || soloDifficulty == 94 || soloDifficulty == 96) room * 1.5f else room
        val detail = "玩家 ${room}×  ·  赤潮 ${effective}×"
        val result = ordinaryLines.filterNot { it.contains("income", ignoreCase = true) || it.contains("收入") }
        result + detail
    } else ordinaryLines
    if (requiredModsSummary.isNullOrBlank() || lines.any { it.contains("Required Mods") }) {''')])
change('core/src/main/java/com/corrodinggames/rts/gameFramework/ReplayEngine.java', [
    ('            int replayGlobalSeed = Integer.MIN_VALUE;',
     '''            int replayGlobalSeed = Integer.MIN_VALUE;
            int recordedCap = -1;'''),
    ('                replayGlobalSeed = this.gameInputStream.readInt();',
     '''                replayGlobalSeed = this.gameInputStream.readInt();
                // The legacy seed block held exactly one integer. Readers of earlier
                // versions skip extra bytes on leaving this length-delimited block.
                try {
                    if (this.gameInputStream.readInt() == 0x43544350) {
                        int cap=this.gameInputStream.readInt();
                        if (cap>0 && cap<=10000) recordedCap=cap;
                    }
                } catch (java.io.EOFException legacy) { /* old seed-only replay */ }'''),
    ('            a("--- Reply settings ---");',
     '''            // Even a serialized room may have inherited the hosted limit on replay load.
            if (recordedCap>0 || file.getName().matches("CT_(II|III)_(100|150)_.*")) {
                gameEngine.maxUnitCap = recordedCap>0 ? recordedCap : gameEngine.settingsEngine.teamUnitCapSinglePlayer;
                gameEngine.currentUnitCap = gameEngine.maxUnitCap;
            }
            a("--- Reply settings ---");'''),
    ('            this.gameOutputStream.writeInt(gameEngine.globalSeed);',
     '''            this.gameOutputStream.writeInt(gameEngine.globalSeed);
            if (str.startsWith("CT_III_")) {
                this.gameOutputStream.writeInt(0x43544350);
                this.gameOutputStream.writeInt(gameEngine.currentUnitCap);
            }'''),
    ('gameEngine.gameSaver.readSaveFromStream(this.gameInputStream, false, false, false);',
     '''gameEngine.gameSaver.readSaveFromStream(this.gameInputStream, false, false, false);
            if (gameEngine.currentTick == 0) {
                gameEngine.pathfindingEngine.a(com.corrodinggames.rts.game.units.UnitMovementType.WATER).a((OrderableUnit) null);
            }'''),
    ('d("CT_" + Utility.formatCurrentDate(', '''String label = switch (gameEngine.networkEngine.roomSettings.aiDifficulty) {
                case 96 -> "CT_III_150_024_";
                case 95 -> "CT_III_100_024_";
                case 94 -> "CT_III_150_021_";
                case 93 -> "CT_III_100_021_";
                case 92 -> "CT_III_150_";
                case 91 -> "CT_III_100_";
                default -> "CT_";
            };
            d(label + Utility.formatCurrentDate(''')])
print("Android overlay ready",out)
