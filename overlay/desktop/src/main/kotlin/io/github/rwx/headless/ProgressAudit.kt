package io.github.rwx.headless

import com.corrodinggames.rts.game.ai.AIController
import com.corrodinggames.rts.game.ai.strategy.AiContext
import com.corrodinggames.rts.game.units.BaseUnit
import com.corrodinggames.rts.game.units.OrderableUnit
import com.corrodinggames.rts.game.units.UnitTypeEnum
import kotlinx.serialization.json.add
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import java.io.File
import kotlin.math.hypot

/** Out-of-band diagnostics when a referee never reaches its native end marker. */
internal class ProgressAudit(private val file: File, private val teams: List<AIController>) {
    private val startingBases = teams.map { team ->
        BaseUnit.getGlobalUnitList().filterIsInstance<OrderableUnit>()
            .firstOrNull { it.team === team && it.r() == UnitTypeEnum.commandCenter }
            ?.let { it.posX to it.posY }
    }

    fun sample(tick: Int) {
        val all=BaseUnit.getGlobalUnitList().filterIsInstance<OrderableUnit>().filter { !it.isDead }
        val block=buildJsonObject {
            put("tick",tick)
            put("not_a_verdict",true)
            put("teams",buildJsonArray {
                for ((side, team) in teams.withIndex()) add(snapshotSide(side,team,all))
            })
        }
        file.appendText(block.toString()+"\n",Charsets.UTF_8)
    }

    private fun snapshotSide(side: Int, team: AIController, all: List<OrderableUnit>) = buildJsonObject {
        val own=all.filter { it.team===team }
        val units=own.filter { it.buildProgress>=1f }
        val armed=units.filter { it.canAttack() && it.canExecuteMovementCommands() && !it.r().isBuildingUnit }
        val visible=AiContext(team).visibleEnemies()
        val opposing=startingBases.getOrNull(1-side)
        put("side",side); put("credits",team.credits)
        put("living",own.size); put("finished_buildings",units.count { it.r().isBuildingUnit })
        put("finished_mines",units.count { it.r().p() })
        put("finished_workers_by_type",buildJsonObject {
            units.filter { it.r().l() }.groupingBy { it.r().v() }.eachCount().toSortedMap()
                .forEach { (type,count) -> put(type,count) }
        })

        put("visible_enemy_units",visible.size)
        put("visible_enemy_buildings",visible.count { it.r().isBuildingUnit })
        put("idle_armed",armed.count { it.currentWaypoint==null })
        put("armed_by_mobility",buildJsonObject {
            armed.groupingBy { it.movementType.name }.eachCount().toSortedMap()
                .forEach { (mode, count) -> put(mode,count) }
        })
        if (opposing!=null) {
            val distances=armed.map { hypot(it.posX-opposing.first,it.posY-opposing.second) }
            distances.minOrNull()?.let { put("closest_to_opposing_start",it) }
            put("combat_within_500_of_opposing_start",distances.count { it<500f })
        }
    }
}
