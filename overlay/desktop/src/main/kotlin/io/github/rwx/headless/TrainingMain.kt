package io.github.rwx.headless

import com.corrodinggames.rts.game.PlayerTeam
import com.corrodinggames.rts.game.ai.AIController
import com.corrodinggames.rts.game.ai.custom.training.TrainingStrategy
import com.corrodinggames.rts.game.ai.custom.util.AiUnits
import com.corrodinggames.rts.game.ai.strategy.AiContext
import com.corrodinggames.rts.game.units.BaseUnit
import com.corrodinggames.rts.game.units.OrderableUnit
import com.corrodinggames.rts.game.units.UnitMovementType
import com.corrodinggames.rts.game.units.UnitTypeEnum
import com.corrodinggames.rts.gameFramework.GameEngine
import com.corrodinggames.rts.gameFramework.utility.GameViewUtils
import io.github.rwx.PlatformStorage
import io.github.rwx.app.AppOptions
import io.github.rwx.di.coreModule
import io.github.rwx.di.desktopModule
import io.github.rwx.i18n.LocaleSettings
import io.github.rwx.render.frame.GameViewport
import io.github.rwx.ui.BattleRoomUiBridge
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.put
import org.koin.core.context.GlobalContext
import org.koin.dsl.module
import java.io.File
import kotlin.system.exitProcess

/** Runs one isolated match in a JVM using the exact fixed-step headless game loop. */
object TrainingMain {
    private val viewport = GameViewport(640, 480)

    @JvmStatic
    fun main(args: Array<String>) {
        try {
            val options = AppOptions.parseArgs(arrayOf("--headless", "--no-steam"), isDesktop = true)
            val koin = GlobalContext.startKoin {
                modules(coreModule, desktopModule, module { single { options } })
            }.koin
            try {
                koin.get<PlatformStorage>().createDirectories()
                LocaleSettings.initialize()
                koin.get<HeadlessGameSession>().use { session ->
                    val engine = session.preload(viewport)
                    when (args.firstOrNull()) {
                        "--verify-replay", "--inspect-replay" -> {
                            require(args.size == 3) { "Expected replay filename and expected ticks" }
                            verifyReplay(session, engine, args[1], args[2].toInt(), args[0] == "--inspect-replay")
                        }
                        else -> runMatch(session, engine, args)
                    }
                }
            } finally {
                GlobalContext.stopKoin()
            }
        } catch (error: Throwable) {
            error.printStackTrace()
            exitProcess(1)
        }
        exitProcess(0)
    }

    private fun runMatch(session: HeadlessGameSession, engine: GameEngine, args: Array<String>) {
        require(args.size == 6) { "Expected map, two policies, seed, duration and peace period" }
        val (map, left, right, seedText, secondsText) = args
        require(map.startsWith("maps/skirmish/") && map.endsWith(".tmx") && ".." !in map) {
            "Only built-in skirmish maps are accepted"
        }
        val seed = seedText.toInt()
        val seconds = secondsText.toInt()
        val peaceSeconds = args[5].toInt()
        require(seed in 1..1_000_000_000 && seconds in 1..7_200)
        require(peaceSeconds in 0 until seconds)
        System.setProperty("rwai.policy.0", left)
        System.setProperty("rwai.policy.1", right)
        System.setProperty("rwai.seed", seedText)
        System.setProperty("rwai.peaceTicks", (peaceSeconds * 60).toString())

        val network = engine.networkEngine
        PlayerTeam.resetTeamRegistry()
        val teams = listOf(left, right).mapIndexed { side, policy ->
            AIController(side).also {
                it.teamAIDifficultyOverride = TrainingStrategy.policyCode(policy)
                it.teamColorId = side
                it.isTeamReady = true
            }
        }
        engine.playerTeam = teams[0]
        engine.currentMapPath = map
        network.selectedMapPath = map
        check(network.startSingleplayerServer()) { "Could not start local skirmish" }
        check(teams.all { PlayerTeam.k(it.teamId) === it }) { "Local room lost a training team" }
        network.roomSettings.apply {
            fogMode = 2
            revealedMap = false
            incomeMultiplier = 1f
            startingCredits = 0 // Upstream room code for 4,000 credits.
            startingUnits = 1
            randomSeed = seed
            noNukes = false
            sharedControl = false
        }
        network.refreshAIDifficultyForTeams()
        check(network.startBattleRoomGame()) { "Local room could not start the game" }
        // Some hosting paths choose a new seed on start. Bind the fixture
        // before the map reads the settings and the recorder snapshots tick 0.
        network.roomSettings.randomSeed = seed
        BattleRoomUiBridge.setupGame()
        check(engine.hasLoadedLevel && engine.tileMap.fogEnabled && engine.globalSeed == seed) {
            "Map, fog, or seed did not initialize as requested"
        }
        check(teams.all { it.getTeamUnitCountInt() > 0 }) { "Both sides need starting units on this map" }
        check(teams.all { it.spectatorEnergyFactor == 1f }) { "Training requires equal income for both teams" }
        // The caller-driven upstream headless backend advertises itself as a
        // dedicated server and skips local auto-recording. Open the same native
        // writer here while the world is still at tick zero.
        check(engine.currentTick == 0)
        engine.replayEngine.d("match.replay")
        check(engine.replayEngine.isRecording) { "Native replay recorder did not open" }
        engine.isStopped = false
        engine.isPaused = false
        val replayName = engine.replayEngine.replayFilePath
        val replayFile = engine.replayEngine.a(replayName, false)
        val startUnits = teams.map { it.getTeamUnitCountInt() }
        val startCredits = teams.map { it.credits }
        val startingVisibleEnemies = teams.map { AiContext(it).visibleEnemies().size }
        val peaks = startUnits.toMutableList()
        var teamAtMinuteEight: List<Int>? = null
        var idle = 0
        val deadline = seconds * 60
        while (engine.currentTick < deadline && teams.none { defeated(it) || it.isTeamVictory }) {
            val previous = engine.currentTick
            session.step()
            idle = if (engine.currentTick == previous) idle + 1 else 0
            check(idle < 3_600) { "Simulation stopped advancing at tick ${engine.currentTick}" }
            if (engine.currentTick % 120 == 0) {
                teams.forEachIndexed { index, team ->
                    peaks[index] = maxOf(peaks[index], team.getTeamUnitCountInt())
                }
                if (engine.currentTick == 28_800) teamAtMinuteEight = teams.map { it.getTeamUnitCountInt() }
                Thread.yield()
            }
        }
        val winner = when {
            teams[0].isTeamVictory && !teams[1].isTeamVictory -> 0
            teams[1].isTeamVictory && !teams[0].isTeamVictory -> 1
            defeated(teams[0]) && !defeated(teams[1]) -> 1
            defeated(teams[1]) && !defeated(teams[0]) -> 0
            else -> null
        }
        val outcome = when {
            winner != null -> "win"
            teams.all(::defeated) -> "draw"
            else -> "timeout"
        }
        val ticks = engine.currentTick
        val endingUnits = teams.map { it.getTeamUnitCountInt() }
        val endingCredits = teams.map { it.credits }
        engine.replayEngine.e()
        check(replayFile.isFile && replayFile.length() > 0L) { "Native replay file is missing" }
        val directory = File(System.getProperty("launch.dir")).canonicalFile
        val result = buildJsonObject {
            put("seed", seed)
            put("map", map)
            put("outcome", outcome)
            if (winner != null) put("winner", winner)
            put("ticks", ticks)
            put("replay", replayFile.canonicalFile.relativeTo(directory).invariantSeparatorsPath)
            put("start_units", intArray(startUnits))
            put("peak_units", intArray(peaks))
            put("end_units", intArray(endingUnits))
            teamAtMinuteEight?.let { put("minute_eight_units", intArray(it)) }
            put("start_credits", moneyArray(startCredits))
            put("starting_visible_enemies", intArray(startingVisibleEnemies))
            put("end_credits", moneyArray(endingCredits))
            put("fog", "line-of-sight")
            put("income", 1)
            put("peace_seconds", peaceSeconds)
        }
        File(directory, "engine.json").writeText(result.toString())
        println("RWAI_RESULT " + result)
    }

    private fun intArray(values: List<Int>) = buildJsonArray {
        values.forEach { add(kotlinx.serialization.json.JsonPrimitive(it)) }
    }

    private fun moneyArray(values: List<Double>) = buildJsonArray {
        values.forEach { add(kotlinx.serialization.json.JsonPrimitive(it)) }
    }

    private fun defeated(team: PlayerTeam): Boolean =
        team.isTeamWipedOut || team.isTeamDefeatedTech || team.isTeamDefeated

    private fun verifyReplay(
        session: HeadlessGameSession, engine: GameEngine, filename: String, expectedTick: Int, inspect: Boolean
    ) {
        require(filename == File(filename).name && filename.endsWith(".replay"))
        check(engine.replayEngine.loadReplay(filename)) { "Native replay reader rejected $filename" }
        engine.isStopped = false
        engine.isPaused = false
        val audit = if (inspect) ReplayAudit() else null
        audit?.sample(engine.currentTick)
        var sampleTick = 3600
        var remainingSteps = expectedTick * 4 + 3600
        // A render-loop step need not advance the simulation by one tick.
        // Step beyond the recorded stop tick so playback can consume its end block.
        while (engine.replayEngine.isReplaying && engine.currentTick < expectedTick + 2) {
            check(remainingSteps-- > 0) {
                "Replay did not reach its end marker near tick $expectedTick"
            }
            session.step()
            if (audit != null && engine.currentTick >= sampleTick) {
                audit.sample(engine.currentTick)
                sampleTick += 3600
            }
        }
        check(engine.currentTick in (expectedTick - 1)..(expectedTick + 60)) {
            "Replay stopped at ${engine.currentTick}, expected tick $expectedTick"
        }
        check(engine.replayEngine.lastCommandTick >= 0) { "Replay contained no applied commands" }
        if (audit != null) {
            audit.sample(engine.currentTick)
            File(System.getProperty("launch.dir"), "replay-state.json").writeText(audit.encode())
        }
        println("RWAI_REPLAY_OK tick=${engine.currentTick} command_tick=${engine.replayEngine.lastCommandTick}")
    }

    /** Both sides are visible here because this runs only on a completed replay. */
    private class ReplayAudit {
        private val snapshots = mutableListOf<JsonObject>()
        private val bases = (0..1).map { side ->
            units(side).firstOrNull { it.r() == UnitTypeEnum.commandCenter }
        }.map { base -> base?.let { Pair(it.posX, it.posY) } }

        fun sample(tick: Int) {
            snapshots += buildJsonObject {
                put("tick", tick)
                put("teams", buildJsonArray {
                    for (side in 0..1) add(team(side))
                })
            }
        }

        fun encode(): String = buildJsonArray { snapshots.forEach { add(it) } }.toString()

        private fun team(side: Int): JsonObject {
            val own = units(side)
            val finished = own.filter { it.buildProgress >= 1f }
            val army = finished.filterIsInstance<OrderableUnit>()
                .filter { it.canExecuteMovementCommands() && AiUnits.isCombatUnit(it) }
            val artillery = AiUnits.resolve("c_artillery", "artillery")
            val rivalDefenses = units(1 - side).filter {
                it.buildProgress >= 1f && it.r().isBuildingUnit && it.canAttack()
            }
            val rivalBase = bases[1 - side]
            val rivalLandGroup = rivalBase?.let { (x, y) -> GameViewUtils.b(x, y, UnitMovementType.LAND) }
            val ownBase = bases[side]
            val ownLandGroup = ownBase?.let { (x, y) -> GameViewUtils.b(x, y, UnitMovementType.LAND) }
            val opponent = PlayerTeam.k(side)
            return buildJsonObject {
                put("side", side)
                put("credits", opponent?.credits ?: 0.0)
                put("buildings", finished.count { it.r().isBuildingUnit })
                put("unfinished", own.size - finished.size)
                put("strength_credits", army.sumOf { it.r().c() })
                put("idle_combat", army.count { it.currentWaypoint == null })
                put("artillery_in_range_of_armed_structure", army.count { gun ->
                    gun.r() == artillery && rivalDefenses.any { target ->
                        val dx = gun.posX - target.posX
                        val dy = gun.posY - target.posY
                        gun.canAttackUnitType(target) && dx * dx + dy * dy <= gun.m() * gun.m()
                    }
                })
                put("units", buildJsonObject {
                    finished.groupingBy { it.r().v() }.eachCount().toSortedMap()
                        .forEach { (kind, count) -> put(kind, count) }
                })
                put("army_by_movement", buildJsonObject {
                    army.groupingBy { it.movementType.name }.eachCount().toSortedMap()
                        .forEach { (mode, count) -> put(mode, count) }
                })
                ownLandGroup?.let { put("base_land_group", it.toInt()) }
                rivalLandGroup?.let { put("opponent_base_land_group", it.toInt()) }
                if (rivalBase != null) {
                    val (x, y) = rivalBase
                    put("fighters_within_450_of_enemy_base", army.count {
                        val dx = it.posX - x
                        val dy = it.posY - y
                        dx * dx + dy * dy <= 450f * 450f
                    })
                }
            }
        }

        private fun units(side: Int) = BaseUnit.getGlobalUnitList().filter {
            !it.isDead && it.team?.teamId == side
        }
    }
}
