package io.github.rwx.headless

import com.corrodinggames.rts.game.PlayerTeam
import com.corrodinggames.rts.game.units.BaseUnit
import com.corrodinggames.rts.game.units.UnitTypeEnum
import com.corrodinggames.rts.gameFramework.GameEngine
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/** Checks each side's native fog and extractor sightings, exclusively during replay. */
internal class MineVisionAudit(private val engine: GameEngine, private val finalTick: Int) {
    private data class Site(val tileX: Int, val tileY: Int, val x: Float, val y: Float)

    private class Sight {
        var firstTerrainTick = -1
        var firstClearTick = -1
        var lastClearTick = -1
        var clearTicks = 0
        var firstEnemyExtractorTick = -1
        var firstEnemyExtractorReadyTick = -1
        var firstSeenExtractorTick = -1
        var seenExtractorTicks = 0
    }

    private val map = engine.tileMap
    private val sites = map.unitObjects.map { tile ->
        val point = map.tileToWorldPoint(tile)
        Site(tile.worldX, tile.worldY, point.x + map.halfTileWorldSizeX, point.y + map.halfTileWorldSizeY)
    }
    private val siteIndices = sites.mapIndexed { i, site -> tileKey(site.tileX, site.tileY) to i }.toMap()
    private val observers = List(2) { checkNotNull(PlayerTeam.k(it)) }
    private val sightings = List(2) { List(sites.size) { Sight() } }
    private val present = List(2) { arrayOfNulls<BaseUnit>(sites.size) }
    private var lastTick = -1
    private var samples = 0
    private var skippedTicks = 0

    fun sample(tick: Int) {
        if (tick <= lastTick || tick > finalTick) return
        skippedTicks += tick - lastTick - 1
        lastTick = tick
        samples++
        check(map.fogEnabled && observers.all { it.fogOfWarData != null })
        present.forEach { it.fill(null) }
        for (value in BaseUnit.getGlobalUnitList()) {
            val unit = value as? BaseUnit ?: continue
            val side = unit.team?.teamId ?: continue
            if (side !in observers.indices || unit.isDead || !(unit.r() == UnitTypeEnum.extractor || unit.r().p())) continue
            val index = siteIndices[tileKey((unit.posX * map.tileScaleX).toInt(), (unit.posY * map.tileScaleY).toInt())]
                ?: continue
            present[side][index] = unit
        }
        for ((side, observer) in observers.withIndex()) {
            for ((index, site) in sites.withIndex()) {
                val sight = sightings[side][index]
                val fog = observer.fogOfWarData[site.tileX][site.tileY].toInt()
                if (fog < 10 && sight.firstTerrainTick < 0) sight.firstTerrainTick = tick
                if (map.isTileVisibleForTeam(site.tileX, site.tileY, observer)) {
                    if (sight.firstClearTick < 0) sight.firstClearTick = tick
                    sight.lastClearTick = tick
                    sight.clearTicks++
                }
                val extractor = present[1 - side][index] ?: continue
                if (sight.firstEnemyExtractorTick < 0) sight.firstEnemyExtractorTick = tick
                if (extractor.buildProgress >= 1f && sight.firstEnemyExtractorReadyTick < 0) {
                    sight.firstEnemyExtractorReadyTick = tick
                }
                if (extractor.d(observer) && !extractor.t()) {
                    if (sight.firstSeenExtractorTick < 0) sight.firstSeenExtractorTick = tick
                    sight.seenExtractorTicks++
                }
            }
        }
    }

    fun encode(): String = buildJsonObject {
        put("sample_interval_ticks", 1)
        put("last_observed_tick", lastTick)
        put("samples", samples)
        put("missing_ticks", skippedTicks + finalTick - lastTick)
        put("observers", buildJsonArray {
            for ((side, scout) in sightings.withIndex()) {
                add(buildJsonObject {
                    put("side", side)
                    put("sites", buildJsonArray {
                        for ((index, site) in sites.withIndex()) {
                            val sight = scout[index]
                            add(buildJsonObject {
                                put("x", site.x)
                                put("y", site.y)
                                put("first_terrain_tick", sight.firstTerrainTick)
                                put("first_current_sight_tick", sight.firstClearTick)
                                put("last_current_sight_tick", sight.lastClearTick)
                                put("current_sight_ticks", sight.clearTicks)
                                put("first_enemy_extractor_tick", sight.firstEnemyExtractorTick)
                                put("first_enemy_extractor_ready_tick", sight.firstEnemyExtractorReadyTick)
                                put("first_seen_enemy_extractor_tick", sight.firstSeenExtractorTick)
                                put("seen_enemy_extractor_ticks", sight.seenExtractorTicks)
                            })
                        }
                    })
                })
            }
        })
    }.toString()

    private fun tileKey(x: Int, y: Int): Long = (x.toLong() shl 32) or (y.toLong() and 0xffffffffL)
}
