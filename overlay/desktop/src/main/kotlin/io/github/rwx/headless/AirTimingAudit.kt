package io.github.rwx.headless

import com.corrodinggames.rts.game.PlayerTeam
import com.corrodinggames.rts.game.units.BaseUnit
import com.corrodinggames.rts.game.units.OrderableUnit
import com.corrodinggames.rts.game.units.UnitMovementType
import com.corrodinggames.rts.game.units.UnitTypeEnum
import com.corrodinggames.rts.gameFramework.utility.GameViewUtils
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlin.math.hypot

/** Opening milestones from a recorded match. The strategy never receives this view. */
internal class AirTimingAudit {
    companion object {
        const val SAMPLE_INTERVAL = 60
        private const val LAST_TICK = 36000
    }

    private class SiteThreat(val site: OrderableUnit, val first: JsonObject) {
        var coverage: JsonObject? = null
    }

    private class SideTiming {
        var baseRegion: Short? = null
        var rivalGroundReady: JsonObject? = null
        var rivalFactoryStarted: JsonObject? = null
        var rivalFactoryReady: JsonObject? = null
        var rivalFactorySeen: JsonObject? = null
        var rivalAirReady: JsonObject? = null
        var rivalStrikeReady: JsonObject? = null
        var rivalStrikeSeen: JsonObject? = null
        var aaReady: JsonObject? = null
        var mine: SiteThreat? = null
        var command: SiteThreat? = null
    }

    private val timings = List(2) { SideTiming() }
    private var lastSample = -1

    fun sample(tick: Int) {
        if (tick <= lastSample || tick > LAST_TICK) return
        lastSample = tick
        val armies = List(2) { mutableListOf<OrderableUnit>() }
        for (element in BaseUnit.getGlobalUnitList()) {
            val unit = element as? OrderableUnit ?: continue
            val side = unit.team?.teamId ?: continue
            if (side in armies.indices && !unit.isDead) armies[side].add(unit)
        }
        for (side in armies.indices) {
            val watcher = checkNotNull(PlayerTeam.k(side))
            val rival = armies[1 - side]
            val own = armies[side].filter { it.buildProgress >= 1f }
            val counters = own.filter { it.r() != UnitTypeEnum.commandCenter && it.canAttack() && it.canAttackFlyingUnits() }
            val strikes = rival.filter {
                it.buildProgress >= 1f && it.movementType == UnitMovementType.AIR && it.canAttack() && it.canAttackSurfaceUnits()
            }
            val record = timings[side]
            if (tick == 0) {
                record.baseRegion = own.firstOrNull { it.r() == UnitTypeEnum.commandCenter }
                    ?.let { GameViewUtils.b(it.posX, it.posY, UnitMovementType.LAND) }
            }
            if (record.rivalGroundReady == null) {
                record.rivalGroundReady = rival.firstOrNull {
                    it.buildProgress >= 1f && it.canExecuteMovementCommands() && it.movementType != UnitMovementType.AIR
                        && it.canAttack() && it.canAttackSurfaceUnits()
                }?.let { event(tick, it) }
            }
            if (record.rivalFactoryStarted == null) {
                record.rivalFactoryStarted = rival.firstOrNull { it.r() == UnitTypeEnum.airFactory }?.let { event(tick, it) }
            }
            if (record.rivalFactoryReady == null) {
                record.rivalFactoryReady = rival.firstOrNull { it.r() == UnitTypeEnum.airFactory && it.buildProgress >= 1f }
                    ?.let { event(tick, it) }
            }
            if (record.rivalFactorySeen == null) {
                record.rivalFactorySeen = rival.firstOrNull {
                    it.r() == UnitTypeEnum.airFactory && it.buildProgress > 0.5f && visible(it, watcher)
                }?.let { event(tick, it, watcher.credits) }
            }
            if (record.rivalAirReady == null) {
                record.rivalAirReady = rival.firstOrNull { it.buildProgress >= 1f && it.movementType == UnitMovementType.AIR }
                    ?.let { event(tick, it) }
            }
            if (record.rivalStrikeReady == null) record.rivalStrikeReady = strikes.firstOrNull()?.let { event(tick, it) }
            if (record.rivalStrikeSeen == null) {
                record.rivalStrikeSeen = strikes.firstOrNull { visible(it, watcher) }?.let { event(tick, it, watcher.credits) }
            }
            if (record.aaReady == null) record.aaReady = counters.firstOrNull()?.let { event(tick, it, watcher.credits) }
            if (strikes.isEmpty()) continue
            record.mine = updateSite(tick, watcher, record.mine,
                own.filter { it.r() == UnitTypeEnum.extractor || it.r().p() }, strikes, counters)
            record.command = updateSite(tick, watcher, record.command,
                own.filter { it.r() == UnitTypeEnum.commandCenter }, strikes, counters)
        }
    }

    private fun updateSite(
        tick: Int, watcher: PlayerTeam, existing: SiteThreat?, sites: List<OrderableUnit>,
        strikes: List<OrderableUnit>, counters: List<OrderableUnit>
    ): SiteThreat? {
        if (existing?.coverage != null) return existing
        for (site in sites) {
            if (existing != null && existing.site !== site) continue
            val approaching = strikes.filter { visible(site, it.team) && withinFire(it, site) }
            val first = approaching.firstOrNull() ?: continue
            val threat = existing ?: SiteThreat(site, fireEvent(tick, first, site))
            for (plane in approaching) {
                if (!visible(plane, watcher)) continue
                val counter = counters.firstOrNull { withinFire(it, plane) } ?: continue
                threat.coverage = fireEvent(tick, counter, plane)
                break
            }
            return threat
        }
        return existing
    }

    private fun visible(unit: BaseUnit, watcher: PlayerTeam) = watcher.c(unit.team) && unit.d(watcher) && !unit.t()

    private fun withinFire(attacker: OrderableUnit, target: BaseUnit) = attacker.canAttackUnitType(target)
        && attacker.isWithinEngagementRange(target) && attacker.canEngageTargetNow(target)

    private fun fireEvent(tick: Int, attacker: OrderableUnit, target: BaseUnit) = buildJsonObject {
        put("tick", tick)
        put("attacker", event(tick, attacker))
        put("target", event(tick, target))
        put("distance", hypot(attacker.posX - target.posX, attacker.posY - target.posY))
        put("engagement_range", attacker.getEngagementRange(target))
    }

    private fun event(tick: Int, unit: BaseUnit, credits: Double? = null) = buildJsonObject {
        put("tick", tick)
        put("type", unit.r().v())
        put("id", unit.objectId)
        put("x", unit.posX)
        put("y", unit.posY)
        credits?.let { put("credits", it) }
    }

    private fun site(threat: SiteThreat) = buildJsonObject {
        put("first_threat", threat.first)
        threat.coverage?.let { put("first_coverage", it) }
    }

    fun encode() = buildJsonObject {
        put("sample_interval_ticks", SAMPLE_INTERVAL)
        put("sampled_through_tick", lastSample)
        put("teams", buildJsonArray {
            for ((side, record) in timings.withIndex()) add(buildJsonObject {
                put("side", side)
                record.baseRegion?.let { put("base_land_region", it.toInt()) }
                record.rivalGroundReady?.let { put("rival_ground_ready", it) }
                record.rivalFactoryStarted?.let { put("rival_factory_started", it) }
                record.rivalFactoryReady?.let { put("rival_factory_ready", it) }
                record.rivalFactorySeen?.let { put("rival_factory_seen", it) }
                record.rivalAirReady?.let { put("rival_air_ready", it) }
                record.rivalStrikeReady?.let { put("rival_strike_ready", it) }
                record.rivalStrikeSeen?.let { put("rival_strike_seen", it) }
                record.aaReady?.let { put("aa_ready", it) }
                record.mine?.let { put("mine", site(it)) }
                record.command?.let { put("command", site(it)) }
            })
        })
    }.toString()
}
