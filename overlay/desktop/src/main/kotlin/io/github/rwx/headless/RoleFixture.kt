package io.github.rwx.headless

import com.corrodinggames.rts.game.PlayerTeam
import com.corrodinggames.rts.game.ai.custom.util.AiUnits
import com.corrodinggames.rts.game.units.BaseUnit
import com.corrodinggames.rts.game.units.OrderableUnit
import com.corrodinggames.rts.game.units.UnitMovementType
import com.corrodinggames.rts.game.units.UnitType
import com.corrodinggames.rts.game.units.UnitTypeEnum
import com.corrodinggames.rts.gameFramework.GameEngine
import com.corrodinggames.rts.gameFramework.utility.GameViewUtils
import io.github.rwx.geometry.PointF
import kotlin.math.hypot

/** Explicit, noncompetitive unit tests with the normal native combat and command loop. */
internal object RoleFixture {
    fun prepare(name: String, engine: GameEngine, friendly: PlayerTeam, rival: PlayerTeam) {
        require(name in setOf("minigun", "flame", "air-wing", "fortress-drop")) { "Unknown native role fixture" }
        val home = commandCenter(friendly)
        val enemy = commandCenter(rival)
        val separation = hypot(enemy.posX - home.posX, enemy.posY - home.posY)
        val dx = (enemy.posX - home.posX) / separation
        val dy = (enemy.posY - home.posY) / separation
        fun point(forward: Float, across: Float) = PointF(home.posX + dx * forward - dy * across,
            home.posY + dy * forward + dx * across)

        friendly.credits = 68000.0
        for (i in 0 until 10) {
            spawn(engine, UnitTypeEnum.heavyTank, friendly, point(115f + 46f * (i / 5), (i % 5 - 2) * 49f))
        }
        val scout = checkNotNull(AiUnits.resolve("scout"))
        when (name) {
            "minigun", "flame" -> {
                spawn(engine, checkNotNull(AiUnits.mechFactoryT2()), friendly, point(-60f, 104f))
                spawn(engine, scout, friendly, point(352f, 0f))
                val light = checkNotNull(AiUnits.resolve("c_tank", "tank"))
                for (i in 0 until 6) {
                    val lateral = if (name == "flame") (i % 3 - 1) * 35f else (i - 2.5f) * 106f
                    spawn(engine, light, rival, point(488f + 43f * (i / 3), lateral))
                }
            }
            "air-wing" -> {
                spawn(engine, UnitTypeEnum.airFactory, friendly, point(-55f, 104f), 2)
                spawn(engine, scout, friendly, point(350f, 0f))
                val gunship = checkNotNull(AiUnits.resolve(AiUnits.LIGHT_GUNSHIP))
                spawn(engine, gunship, rival, point(505f, 35f))
                spawn(engine, gunship, rival, point(525f, -45f))
                spawn(engine, UnitTypeEnum.landFactory, rival, point(675f, 30f))
            }
            "fortress-drop" -> {
                spawn(engine, checkNotNull(AiUnits.resolve("experimentalDropship")), friendly, point(72f, -125f))
                val minePoint = engine.tileMap.unitObjects.map { tile ->
                    val origin = engine.tileMap.tileToWorldPoint(tile)
                    PointF(origin.x + engine.tileMap.halfTileWorldSizeX, origin.y + engine.tileMap.halfTileWorldSizeY)
                }.filter { site ->
                    hypot(site.x - home.posX, site.y - home.posY) in 570f..1250f &&
                        hypot(site.x - enemy.posX, site.y - enemy.posY) > 460f &&
                        GameViewUtils.b(site.x + 22f, site.y, UnitMovementType.LAND) > 0
                }.minByOrNull { hypot(it.x - home.posX, it.y - home.posY) } ?: error("Missing a usable landing fixture")
                spawn(engine, checkNotNull(AiUnits.extractorT1()), rival, minePoint)
                spawn(engine, scout, friendly, PointF(minePoint.x - dx * 110f, minePoint.y - dy * 110f))
            }
        }
    }

    private fun commandCenter(team: PlayerTeam) = BaseUnit.getGlobalUnitList().filterIsInstance<BaseUnit>().first {
        it.team === team && it.r() == UnitTypeEnum.commandCenter
    }

    private fun spawn(engine: GameEngine, type: UnitType, team: PlayerTeam, point: PointF, tier: Int = 1) {
        val unit = type.a()
        unit.posX = point.x
        unit.posY = point.y
        unit.buildProgress = 1f
        unit.paidBuildProgress = 1f
        unit.setUnitTeam(team)
        if (unit is OrderableUnit) {
            if (tier > 1) unit.a(tier)
            unit.br()
            if (unit.bI()) engine.pathfindingEngine.a(unit)
        }
        PlayerTeam.c(unit)
    }
}
