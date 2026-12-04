package io.github.rwx.headless

import com.corrodinggames.rts.game.PlayerTeam
import com.corrodinggames.rts.game.units.BaseUnit
import com.corrodinggames.rts.game.units.OrderableUnit
import com.corrodinggames.rts.game.units.UnitMovementType
import com.corrodinggames.rts.game.units.UnitTypeEnum
import com.corrodinggames.rts.gameFramework.Command
import com.corrodinggames.rts.gameFramework.GameEngine
import com.corrodinggames.rts.gameFramework.utility.GameViewUtils
import io.github.rwx.geometry.PointF
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlin.math.hypot

/**
 * Noncompetitive test of native cargo transfer across different land components.
 * Only the fixture preplaces units. Every order afterward enters the normal command queue.
 */
internal class FerryProbe private constructor(
    private val engine: GameEngine, private val team: PlayerTeam,
    private val carrier: OrderableUnit, private val worker: OrderableUnit,
    private val landing: PointF, private val initialLand: Short, private val targetLand: Short,
) {
    private var next = 0
    private var loaded: Int? = null
    private var unloaded: Int? = null
    private var received: Int? = null

    private fun command(unit: OrderableUnit): Command =
        engine.commandController.newCommandForTeam(team).also { it.addUnitToCommand(unit) }

    fun sample(tick: Int) {
        if (tick < next || received != null || carrier.isDead || worker.isDead) return
        next = tick + 90
        if (worker.transportContainer === carrier) {
            if (loaded == null) loaded = tick
            if (hypot(carrier.posX - landing.x, carrier.posY - landing.y) > 25f) {
                command(carrier).setMoveTarget(landing.x, landing.y)
            } else if (!carrier.isTransportUnloadingActive) {
                command(carrier).setClearExistingOrders()
                command(carrier).setActionId(carrier.unloadActionId)
                if (unloaded == null) unloaded = tick
            }
        } else if (loaded == null) {
            command(worker).setLoadIntoTarget(carrier)
        } else if (GameViewUtils.b(worker.posX, worker.posY, UnitMovementType.LAND) == targetLand) {
            received = tick
        }
    }

    fun evidence() = buildJsonObject {
        put("diagnostic_only", true)
        put("side", team.teamId)
        put("initial_land_component", initialLand.toInt())
        put("destination_land_component", targetLand.toInt())
        put("direct_land_reachable", initialLand == targetLand)
        put("hovercraft_native_price", UnitTypeEnum.hovercraft.c())
        put("destination_x", landing.x)
        put("destination_y", landing.y)
        loaded?.let { put("loaded_observed_tick", it) }
        unloaded?.let { put("unload_order_tick", it) }
        received?.let { put("worker_on_other_shore_tick", it) }
        put("crossing_observed", received != null)
    }

    companion object {
        fun prepare(engine: GameEngine, team: PlayerTeam): FerryProbe {
            val land = UnitMovementType.LAND
            val hover = UnitMovementType.HOVER
            val home = BaseUnit.getGlobalUnitList().first {
                it.team === team && it.r() == UnitTypeEnum.commandCenter
            }
            val homePoints = (0..7).map { i ->
                val a = i * Math.PI / 4
                PointF(home.posX + 115f * kotlin.math.cos(a).toFloat(),
                    home.posY + 115f * kotlin.math.sin(a).toFloat())
            }
            val map = engine.tileMap
            val mines = map.unitObjects.map { raw ->
                val o = map.tileToWorldPoint(raw)
                PointF(o.x + map.halfTileWorldSizeX, o.y + map.halfTileWorldSizeY)
            }
            val search = mines.sortedBy { hypot(it.x - home.posX, it.y - home.posY) }
            for (start in homePoints) {
                val l = GameViewUtils.b(start.x, start.y, land)
                val h = GameViewUtils.b(start.x, start.y, hover)
                if (l <= 0 || h <= 0 || GameViewUtils.b(start.x + 16f, start.y, land) != l) continue
                for (mine in search) {
                    if (hypot(mine.x - start.x, mine.y - start.y) !in 260f..1800f) continue
                    for (i in 0..7) {
                        val a = i * Math.PI / 4
                        val dest = PointF(mine.x + 95f * kotlin.math.cos(a).toFloat(),
                            mine.y + 95f * kotlin.math.sin(a).toFloat())
                        val dst = GameViewUtils.b(dest.x, dest.y, land)
                        if (dst <= 0 || dst == l || GameViewUtils.b(dest.x, dest.y, hover) != h) continue
                        if (listOf(-32f, 0f, 32f).any { x ->
                                listOf(-32f, 0f, 32f).any { y -> GameViewUtils.b(dest.x+x, dest.y+y, land) != dst }
                            }) continue
                        val builder = RoleFixture.spawn(engine, UnitTypeEnum.builder, team, PointF(start.x+16f,start.y)) as OrderableUnit
                        val craft = RoleFixture.spawn(engine, UnitTypeEnum.hovercraft, team, start) as OrderableUnit
                        return FerryProbe(engine, team, craft, builder, dest, l, dst)
                    }
                }
            }
            error("No diagnostic landing spot in a different land component on the same hover graph")
        }
    }
}
