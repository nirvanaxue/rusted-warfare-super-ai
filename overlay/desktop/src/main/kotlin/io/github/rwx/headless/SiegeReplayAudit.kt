package io.github.rwx.headless

import com.corrodinggames.rts.game.PlayerTeam
import com.corrodinggames.rts.game.Projectile
import com.corrodinggames.rts.game.units.BaseUnit
import com.corrodinggames.rts.game.units.OrderableUnit
import com.corrodinggames.rts.game.units.UnitCommandType
import com.corrodinggames.rts.game.units.UnitMovementType
import com.corrodinggames.rts.game.units.UnitTypeEnum
import com.corrodinggames.rts.gameFramework.GameEngine
import com.corrodinggames.rts.gameFramework.UnitEventListener
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.add
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlin.math.hypot

/** Post-match siege evidence. Native damage callbacks identify the unit that hit each target. */
internal class SiegeReplayAudit(private val engine: GameEngine) : UnitEventListener() {
    companion object {
        const val SAMPLE_INTERVAL = 60
        private const val ESCORT_RADIUS = 180f
    }

    private val frames = mutableListOf<JsonObject>()
    private val shots = mutableListOf<JsonObject>()
    private val hits = mutableListOf<JsonObject>()
    private val losses = mutableListOf<JsonObject>()
    private val projectileIds = mutableSetOf<Long>()
    private var lastFrame = -1
    private var lastProjectileTick = -1

    override fun a(unit: BaseUnit?, other: BaseUnit?, info: Any?) = Unit

    override fun damaged(unit: BaseUnit, attacker: BaseUnit?, healthBefore: Float, shieldBefore: Float) {
        if (!isCannon(unit) && !isArtillery(unit) && !isProductionSite(unit) && unit.r().v() != "c_laserTank") return
        hits += buildJsonObject {
            eventUnit(unit, attacker)
            put("hp_lost", (healthBefore - unit.currentHealth).coerceAtLeast(0f))
            put("shield_lost", (shieldBefore - unit.shield).coerceAtLeast(0f))
            put("hp", unit.currentHealth)
        }
    }

    override fun removed(unit: BaseUnit, attacker: BaseUnit?) {
        // The native death callback runs before bu() marks the unit dead.
        if (!isCannon(unit) && !isArtillery(unit) && !isProductionSite(unit)) return
        losses += buildJsonObject { eventUnit(unit, attacker) }
    }

    private fun kotlinx.serialization.json.JsonObjectBuilder.eventUnit(unit: BaseUnit, attacker: BaseUnit?) {
        put("tick", engine.currentTick)
        put("unit", unit.objectId)
        put("unit_type", unit.r().v())
        put("unit_side", unit.team?.teamId ?: -1)
        put("unit_x", unit.posX)
        put("unit_y", unit.posY)
        attacker?.let {
            put("attacker", it.objectId)
            put("attacker_type", it.r().v())
            put("attacker_side", it.team?.teamId ?: -1)
            if (it is OrderableUnit && it.r().v() == "c_laserTank" && unit is OrderableUnit) {
                put("attacker_distance", hypot(it.posX - unit.posX, it.posY - unit.posY))
                put("defender_range", unit.getEngagementRange(it))
            }
        }
    }

    fun projectiles(tick: Int) {
        if (tick <= lastProjectileTick) return
        lastProjectileTick = tick
        for (entry in Projectile.a) {
            val projectile = entry as? Projectile ?: continue
            val gun = projectile.sourceUnit as? OrderableUnit ?: continue
            if (!isArtillery(gun) || !projectileIds.add(projectile.objectId)) continue
            val owner = gun.team ?: continue
            val aimed = projectile.targetUnit ?: gun.attackTarget?.takeIf { target ->
                projectile.hasFixedTarget && hypot(projectile.targetX - target.posX, projectile.targetY - target.posY) <= 46f
            }
            shots += buildJsonObject {
                put("tick", tick)
                put("gun", gun.objectId)
                put("side", owner.teamId)
                put("type", gun.r().v())
                put("ground", projectile.hasFixedTarget)
                aimed?.let {
                    put("aim", it.objectId)
                    put("aim_type", it.r().v())
                    put("visible", visible(it, owner))
                }
            }
        }
    }

    fun sample(tick: Int) {
        if (tick <= lastFrame) return
        lastFrame = tick
        val teams = List(2) { mutableListOf<OrderableUnit>() }
        for (value in BaseUnit.getGlobalUnitList()) {
            val unit = value as? OrderableUnit ?: continue
            val side = unit.team?.teamId ?: continue
            if (side in teams.indices && !unit.isDead && unit.buildProgress >= 1f) teams[side].add(unit)
        }
        frames += buildJsonObject {
            put("tick", tick)
            put("sides", buildJsonArray {
                for (side in teams.indices) add(teamSample(side, teams[side], teams[1 - side]))
            })
        }
    }

    private fun teamSample(side: Int, own: List<OrderableUnit>, enemy: List<OrderableUnit>): JsonObject {
        val observer = checkNotNull(PlayerTeam.k(side))
        val guns = own.filter(::isArtillery)
        val screens = own.filter { !isArtillery(it) && !it.r().isBuildingUnit && it.canExecuteMovementCommands()
            && it.movementType != UnitMovementType.AIR && it.canAttack() && it.canAttackSurfaceUnits()
            && it.currentHealth >= 0.55f * it.maxHealth }
        return buildJsonObject {
            put("side", side)
            put("guns", buildJsonArray {
                for (gun in guns) add(buildJsonObject {
                    put("id", gun.objectId)
                    put("x", gun.posX)
                    put("y", gun.posY)
                    put("hp", gun.currentHealth)
                    put("type", gun.r().v())
                    put("escorts", screens.count { distance(it, gun) <= ESCORT_RADIUS })
                    gun.attackTarget?.takeIf { !it.isDead }?.let { put("aim", it.objectId) }
                    gun.currentWaypoint?.let { order ->
                        put("order", order.commandType.name)
                        order.targetUnit?.takeIf { !it.isDead }?.let { put("order_target", it.objectId) }
                    }
                })
            })
            put("cannons", buildJsonArray {
                for (cannon in enemy.filter(::isCannon)) add(buildJsonObject {
                    put("id", cannon.objectId)
                    put("type", cannon.r().v())
                    put("x", cannon.posX)
                    put("y", cannon.posY)
                    put("hp", cannon.currentHealth)
                    put("max_hp", cannon.maxHealth)
                    put("visible", visible(cannon, observer))
                    put("repair_orders", enemy.count { it.currentWaypoint?.let { order ->
                        order.commandType == UnitCommandType.repair && order.targetUnit === cannon
                    } == true })
                    put("in_range", buildJsonArray {
                        for (gun in guns) if (gun.canAttackUnitType(cannon) && gun.isWithinEngagementRange(cannon)) {
                            add(gun.objectId)
                        }
                    })
                })
            })
        }
    }

    fun encode() = buildJsonObject {
        put("sample_ticks", SAMPLE_INTERVAL)
        put("frames", buildJsonArray { frames.forEach { add(it) } })
        put("shots", buildJsonArray { shots.forEach { add(it) } })
        put("hits", buildJsonArray { hits.forEach { add(it) } })
        put("losses", buildJsonArray { losses.forEach { add(it) } })
    }.toString()

    private fun visible(unit: BaseUnit, observer: PlayerTeam) = unit.d(observer) && !unit.t()

    private fun distance(unit: BaseUnit, other: BaseUnit) = hypot(unit.posX - other.posX, unit.posY - other.posY)

    private fun isCannon(unit: BaseUnit) = unit is OrderableUnit && unit.r().isBuildingUnit
        && unit.r() != UnitTypeEnum.commandCenter && unit.canAttack() && unit.canAttackSurfaceUnits()

    private fun isProductionSite(unit: BaseUnit) = unit.r() == UnitTypeEnum.commandCenter
        || unit.r() == UnitTypeEnum.landFactory || unit.r() == UnitTypeEnum.extractor || unit.r().p()

    private fun isArtillery(unit: BaseUnit) = when (unit.r().v()) {
        "c_artillery", "artillery", "heavyArtillery", "mechArtillery" -> true
        else -> false
    }
}
