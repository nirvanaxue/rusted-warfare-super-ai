package io.github.rwx.headless

import com.corrodinggames.rts.game.PlayerTeam
import com.corrodinggames.rts.game.ai.custom.util.AiUnits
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
    private var carrier: OrderableUnit?, private val worker: OrderableUnit,
    private val factory: OrderableUnit?, private val deposit: PointF,
    private val landing: PointF, private val initialLand: Short, private val targetLand: Short,
) {
    private var next = 0
    private var loaded: Int? = null
    private var unloaded: Int? = null
    private var received: Int? = null
    private var upgradeOrder: Int? = null
    private var shipOrder: Int? = null
    private var mineOrder: Int? = null
    private var mined: Int? = null
    private var upgradePrice: Int? = null
    private var shipPrice: Int? = null
    private var minePrice: Int? = null

    private fun command(unit: OrderableUnit): Command =
        engine.commandController.newCommandForTeam(team).also { it.addUnitToCommand(unit) }

    private fun mineVisible(): Boolean {
        val map = engine.tileMap
        val fog = team.fogOfWarData ?: return false
        if (!map.fogEnabled) return false
        for (dx in -45..45 step 15) for (dy in -45..45 step 15) {
            map.setCursorTileIndexFromWorldPoint(deposit.x + dx, deposit.y + dy)
            val x = map.cursorTileX
            val y = map.cursorTileY
            if (x !in fog.indices || y !in fog[x].indices || fog[x][y] >= 5) return false
        }
        return true
    }

    private fun orderFerry(tick: Int) {
        val plant = factory ?: return
        if (plant.isDead) return
        if (plant.upgradeLevel < 2) {
            if (upgradeOrder != null) return
            val action = plant.validateActionId(plant.cm()) ?: return
            if (action.canAfford(plant, false)) {
                upgradePrice = action.getPrice().a()
                command(plant).setActionId(action.getActionId())
                upgradeOrder = tick
            }
            return
        }
        val unit = BaseUnit.getGlobalUnitList().filterIsInstance<OrderableUnit>()
            .firstOrNull { it.team === team && it.r() == UnitTypeEnum.hovercraft &&
                it.buildProgress >= 1f && !it.isDead }
        if (unit != null) {
            carrier = unit
            return
        }
        if (shipOrder != null) return
        val action = plant.getUnitAction(UnitTypeEnum.hovercraft) ?: return
        if (action.canAfford(plant, false)) {
            shipPrice = action.getPrice().a()
            command(plant).setActionId(action.getActionId())
            shipOrder = tick
        }
    }

    private fun orderMine(tick: Int) {
        if (factory == null || mined != null) return
        val extractor = AiUnits.extractorT1() ?: return
        val exists = BaseUnit.getGlobalUnitList().any {
            it.team === team && it.r() == extractor && !it.isDead && it.buildProgress >= 1f &&
                hypot(it.posX-deposit.x,it.posY-deposit.y) < 45f
        }
        if (exists) {
            mined = tick
            return
        }
        if (mineOrder != null || !mineVisible()) return
        val action = worker.findActionForUnitType(extractor, true) ?: return
        if (action.canAfford(worker, false)) {
            minePrice = action.getPrice().a()
            if (action.usesActionTarget())
                command(worker).setActionTarget(action.getActionId(), deposit, null)
            else
                command(worker).setBuildTarget(deposit.x, deposit.y, extractor, action.getQueueSize())
            mineOrder = tick
        }
    }

    fun sample(tick: Int) {
        if (tick < next || worker.isDead) return
        next = tick + 90
        if (received != null) {
            orderMine(tick)
            return
        }
        val craft = carrier
        if (craft == null) {
            orderFerry(tick)
            return
        }
        if (craft.isDead) return
        if (worker.transportContainer === craft) {
            if (loaded == null) loaded = tick
            if (hypot(craft.posX - landing.x, craft.posY - landing.y) > 25f) {
                command(craft).setMoveTarget(landing.x, landing.y)
            } else if (!craft.isTransportUnloadingActive) {
                command(craft).setClearExistingOrders()
                command(craft).setActionId(craft.unloadActionId)
                if (unloaded == null) unloaded = tick
            }
        } else if (loaded == null) {
            command(worker).setLoadIntoTarget(craft)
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
        put("started_with_t1_land_factory", factory != null)
        upgradeOrder?.let { put("upgrade_order_tick", it) }
        shipOrder?.let { put("ferry_purchase_order_tick", it) }
        mineOrder?.let { put("extractor_order_tick", it) }
        mined?.let { put("extractor_finished_tick", it) }
        upgradePrice?.let { put("upgrade_native_action_price", it) }
        shipPrice?.let { put("ferry_native_action_price", it) }
        minePrice?.let { put("extractor_native_action_price", it) }
        if (factory != null) put("full_cycle_observed", mined != null && received != null &&
            shipOrder != null && upgradeOrder != null)
    }

    companion object {
        fun prepare(engine: GameEngine, team: PlayerTeam, mineCycle: Boolean = false): FerryProbe {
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
                        val craft = if (!mineCycle) RoleFixture.spawn(engine, UnitTypeEnum.hovercraft, team, start) as OrderableUnit else null
                        val plant = if (mineCycle) RoleFixture.spawn(engine, UnitTypeEnum.landFactory, team, start) as OrderableUnit else null
                        return FerryProbe(engine, team, craft, builder, plant, mine, dest, l, dst)
                    }
                }
            }
            error("No diagnostic landing spot in a different land component on the same hover graph")
        }
    }
}
