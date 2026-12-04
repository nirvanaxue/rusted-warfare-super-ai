package io.github.rwx.headless

import com.corrodinggames.rts.game.PlayerTeam
import com.corrodinggames.rts.game.ai.custom.util.AiMapGraph
import com.corrodinggames.rts.game.ai.custom.util.AiUnits
import com.corrodinggames.rts.game.units.BaseUnit
import com.corrodinggames.rts.game.units.OrderableUnit
import com.corrodinggames.rts.game.units.UnitCommandType
import com.corrodinggames.rts.game.units.UnitMovementType
import com.corrodinggames.rts.game.units.UnitTypeEnum
import com.corrodinggames.rts.gameFramework.GameEngine
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.add
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlin.math.hypot

/** Offline observations of sight, fire range, staging and static routes during replay. */
internal class ApproachReplayAudit(private val engine: GameEngine) {
    companion object { const val SAMPLE_INTERVAL = 60 }

    private val spawn = List(2) { side ->
        BaseUnit.getGlobalUnitList().filterIsInstance<BaseUnit>().first {
            it.team?.teamId == side && it.r() == UnitTypeEnum.commandCenter
        }.let { it.posX to it.posY }
    }
    private val frames = mutableListOf<JsonObject>()
    private var lastTick = -1

    private val topology = buildJsonArray {
        for (side in 0..1) {
            val (fromX, fromY) = spawn[side]
            val (toX, toY) = spawn[1 - side]
            for (kind in listOf(UnitMovementType.LAND, UnitMovementType.OVER_CLIFF, UnitMovementType.HOVER)) {
                val map = AiMapGraph.of(kind) ?: continue
                val tileX = AiMapGraph.worldToTileX(fromX)
                val tileY = AiMapGraph.worldToTileY(fromY)
                val source = (-3..3).flatMap { dx -> (-3..3).map { dy -> (tileX + dx) to (tileY + dy) } }
                    .filter { (x, y) -> map.passable(x, y) }
                    .minByOrNull { (x, y) -> hypot((x - tileX).toDouble(), (y - tileY).toDouble()) }
                val field = source?.let { (x, y) -> map.distanceFieldFrom(x, y) }
                val destinationX = AiMapGraph.worldToTileX(toX)
                val destinationY = AiMapGraph.worldToTileY(toY)
                val reachable = (-23..23).flatMap { dx -> (-23..23).map { dy -> destinationX + dx to destinationY + dy } }
                    .filter { (x, y) -> hypot(AiMapGraph.tileCenterX(x) - toX, AiMapGraph.tileCenterY(y) - toY) <= 450f }
                    .mapNotNull { (x, y) ->
                        val steps = field?.distanceAt(x, y) ?: -1
                        if (steps >= 0) Triple(x, y, steps) else null
                    }.sortedBy { it.third }
                add(buildJsonObject {
                    put("side", side)
                    put("movement", kind.name)
                    put("reachable_tiles_within_450_of_enemy_hq", reachable.size)
                    reachable.firstOrNull()?.let { (x, y, steps) ->
                        put("shortest_path_tiles", steps)
                        put("first_arrival_x", AiMapGraph.tileCenterX(x))
                        put("first_arrival_y", AiMapGraph.tileCenterY(y))
                    }
                })
            }
        }
    }

    fun sample(tick: Int) {
        if (tick <= lastTick) return
        lastTick = tick
        val teams = List(2) { mutableListOf<OrderableUnit>() }
        for (entry in BaseUnit.getGlobalUnitList()) {
            val unit = entry as? OrderableUnit ?: continue
            val side = unit.team?.teamId ?: continue
            if (side in teams.indices && !unit.isDead && unit.buildProgress >= 1f) teams[side].add(unit)
        }
        frames += buildJsonObject {
            put("tick", tick)
            put("sides", buildJsonArray {
                for (side in 0..1) add(approach(side, teams[side], teams[1 - side]))
            })
        }
    }

    private fun approach(side: Int, own: List<OrderableUnit>, rival: List<OrderableUnit>): JsonObject {
        val observer = checkNotNull(PlayerTeam.k(side))
        val (x, y) = spawn[1 - side]
        val fighters = own.filter { it.canExecuteMovementCommands() && AiUnits.isCombatUnit(it) }
        val buildings = rival.filter { it.r().isBuildingUnit }
        val visible = buildings.filter { it.d(observer) && !it.t() }
        val towers = buildings.filter { it.r() != UnitTypeEnum.commandCenter && it.canAttackSurfaceUnits() && it.canAttack() }
        val defenders = fighters.filter { it.getMovementType() == UnitMovementType.LAND && it.canAttackFlyingUnits() }
        val lead = fighters.filter { it.canAttackSurfaceUnits() }.minByOrNull { hypot(it.posX - x, it.posY - y) }
        return buildJsonObject {
            put("side", side)
            put("fighters", fighters.size)
            put("hq_visible", visible.any { it.r() == UnitTypeEnum.commandCenter })
            put("enemy_buildings_visible", visible.size)
            put("towers_visible", visible.count { it in towers })
            put("visible_enemy_structure_ids", buildJsonArray { for (unit in visible) add(unit.objectId) })
            put("fighters_in_range_of_visible_tower", fighters.count { unit ->
                towers.any { it in visible && unit.canAttackUnitType(it) && unit.isWithinEngagementRange(it) }
            })
            put("fighters_with_explicit_tower_order", fighters.count { unit ->
                unit.currentWaypoint?.let { it.commandType == UnitCommandType.attack && it.targetUnit in towers } == true
            })
            put("with_ground_aa_role", defenders.size)
            put("with_ground_aa_within_210_of_lead", if (lead == null) 0 else defenders.count {
                hypot(it.posX - lead.posX, it.posY - lead.posY) <= 210f
            })
            put("movement_groups", buildJsonArray {
                for ((kind, group) in fighters.groupBy { it.getMovementType() }) {
                    add(buildJsonObject {
                        put("type", kind.name)
                        put("count", group.size)
                        put("nearest_enemy_hq_distance", group.minOf { hypot(it.posX - x, it.posY - y) })
                        put("within_450", group.count { hypot(it.posX - x, it.posY - y) <= 450f })
                    })
                }
            })
        }
    }

    fun encode() = buildJsonObject {
        put("sample_ticks", SAMPLE_INTERVAL)
        put("terrain", topology)
        put("frames", buildJsonArray { for (row in frames) add(row) })
    }.toString()
}
