package io.github.rwx.headless

import com.corrodinggames.rts.game.units.BaseUnit
import com.corrodinggames.rts.game.units.OrderableUnit
import com.corrodinggames.rts.game.units.UnitMovementType
import com.corrodinggames.rts.gameFramework.GameEngine
import com.corrodinggames.rts.gameFramework.UnitEventListener
import kotlinx.serialization.json.add
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/** Post-match only: native attribution, not a combat simulation or a policy input. */
internal class AirOutcomeAudit(private val engine: GameEngine) : UnitEventListener() {
    private data class Key(val side: Int, val from: String, val targetSide: Int, val to: String,
                           val direction: String)
    private data class Totals(var first: Int, var last: Int, var hits: Int = 0, var deaths: Int = 0,
                              var hp: Double = 0.0, var shield: Double = 0.0,
                              var firstDeath: Int? = null)
    private val rows = linkedMapOf<Key, Totals>()

    override fun a(unit: BaseUnit?, other: BaseUnit?, info: Any?) = Unit

    private fun key(unit: BaseUnit, attacker: BaseUnit?): Key? {
        val defender = unit as? OrderableUnit ?: return null
        val source = attacker as? OrderableUnit ?: return null
        val side = source.team?.teamId ?: return null
        val other = defender.team?.teamId ?: return null
        if (side !in 0..1 || other !in 0..1 || side == other) return null
        val a = source.movementType == UnitMovementType.AIR
        val d = defender.movementType == UnitMovementType.AIR
        if (!a && !d) return null
        val orientation = if (a && d) "air_air" else if (a) "air_surface" else "surface_air"
        return Key(side, source.r().v(), other, defender.r().v(), orientation)
    }

    private fun totals(k: Key): Totals {
        val tick = engine.currentTick
        return rows.getOrPut(k) { Totals(tick,tick) }.also { it.last = tick }
    }

    override fun damaged(unit: BaseUnit, attacker: BaseUnit?, healthBefore: Float, shieldBefore: Float) {
        val k = key(unit,attacker) ?: return
        totals(k).apply {
            hits++
            hp += (healthBefore - unit.currentHealth.coerceAtLeast(0f)).coerceAtLeast(0f)
            shield += (shieldBefore - unit.shield.coerceAtLeast(0f)).coerceAtLeast(0f)
        }
    }

    override fun removed(unit: BaseUnit, attacker: BaseUnit?) {
        val k = key(unit,attacker) ?: return
        totals(k).apply {
            deaths++
            if (firstDeath == null) firstDeath = engine.currentTick
        }
    }

    fun encode() = buildJsonObject {
        put("source", "native replay damage/removal callbacks only")
        put("interactions", buildJsonArray {
            for ((key, value) in rows) add(buildJsonObject {
                put("side", key.side); put("from", key.from)
                put("target_side", key.targetSide); put("to", key.to)
                put("direction", key.direction)
                put("first_tick", value.first); put("last_tick", value.last)
                put("damage_callbacks", value.hits); put("attributed_removals", value.deaths)
                value.firstDeath?.let { put("first_removal_tick", it) }
                put("hp_lost", value.hp); put("shield_lost", value.shield)
            })
        })
    }.toString()
}
