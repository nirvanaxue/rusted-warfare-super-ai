package io.github.rwx.headless

import com.corrodinggames.rts.game.units.buildings.FactoryQueueInterface
import com.corrodinggames.rts.game.PlayerTeam
import com.corrodinggames.rts.game.ai.AIController
import com.corrodinggames.rts.game.ai.custom.training.TrainingStrategy
import com.corrodinggames.rts.game.ai.custom.util.AiMapGraph
import com.corrodinggames.rts.game.ai.custom.util.AiUnits
import com.corrodinggames.rts.game.ai.strategy.AiContext
import com.corrodinggames.rts.game.units.BaseUnit
import com.corrodinggames.rts.game.units.OrderableUnit
import com.corrodinggames.rts.game.units.UnitCommandType
import com.corrodinggames.rts.game.units.UnitMovementType
import com.corrodinggames.rts.game.units.UnitTypeEnum
import com.corrodinggames.rts.gameFramework.GameEngine
import com.corrodinggames.rts.gameFramework.GameStatistics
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
                        "--verify-replay", "--inspect-replay", "--trace-replay", "--audit-air-replay", "--audit-siege-replay", "--audit-mine-sight", "--audit-approach-replay", "--audit-air-outcome" -> {
                            require(args.size == 3) { "Expected replay filename and expected ticks" }
                            verifyReplay(session, engine, args[1], args[2].toInt(), args[0])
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
        require(args.size == 6 || args.size == 7) { "Expected map, policies, seed, duration, peace period and optional role fixture" }
        val (map, left, right, seedText, secondsText) = args
        require(map.startsWith("maps/skirmish/") && map.endsWith(".tmx") && ".." !in map) {
            "Only built-in skirmish maps are accepted"
        }
        val seed = seedText.toInt()
        val seconds = secondsText.toInt()
        val peaceSeconds = args[5].toInt()
        val income = System.getProperty("rwai.roomIncome", "1").toFloat()
        require(income in 0.1f..100f) { "Invalid room income multiplier" }
        val roleFixture = args.getOrNull(6)
        require(seed in 1..1_000_000_000 && seconds in 0..7_200)
        require(if (seconds == 0) peaceSeconds == 0 else peaceSeconds in 0 until seconds)
        require(roleFixture == null || peaceSeconds == 0)
        val ferrySide = if (roleFixture?.matches(Regex("ferry-(crossing|mine)-[01]")) == true)
            roleFixture?.last()?.digitToInt() else null
        when (roleFixture) {
            "ferry-crossing-0", "ferry-crossing-1", "ferry-mine-0", "ferry-mine-1" -> require(seconds in 1..150 &&
                left == "arena-allocator-drill" && right == "arena-allocator-drill")
            "cohort-contact" -> require(seconds in 1..90 &&
                setOf(left, right) == setOf("arena-cohort-drill", "arena-allocator-drill"))
            "air-escort-contact" -> require(seconds in 1..90 &&
                setOf(left, right) == setOf("arena-escort-drill", "arena-intercept-drill"))
            else -> require(!left.endsWith("-drill") && !right.endsWith("-drill"))
        }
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
            incomeMultiplier = income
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
        check(teams.all { it.spectatorEnergyFactor == 1f } && network.roomSettings.incomeMultiplier == income) {
            "Both teams must use the requested room income"
        }
        val ferry = ferrySide?.let { FerryProbe.prepare(engine, teams[it], roleFixture?.startsWith("ferry-mine-") == true) }
        if (roleFixture != null && ferry == null) RoleFixture.prepare(roleFixture, engine, teams[0], teams[1])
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
        val progressAudit = if (java.lang.Boolean.getBoolean("rwai.auditProgress")) {
            ProgressAudit(File(System.getProperty("launch.dir"), "native-progress.jsonl"),teams)
        } else null
        progressAudit?.sample(engine.currentTick)
        var teamAtMinuteEight: List<Int>? = null
        var idle = 0
        val deadline = if (seconds == 0) null else seconds * 60
        while ((deadline == null || engine.currentTick < deadline) && teams.none { defeated(it) || it.isTeamVictory }) {
            val previous = engine.currentTick
            ferry?.sample(engine.currentTick)
            session.step()
            idle = if (engine.currentTick == previous) idle + 1 else 0
            check(idle < 3_600) { "Simulation stopped advancing at tick ${engine.currentTick}" }
            if (progressAudit != null && engine.currentTick != previous && engine.currentTick % 3600 == 0)
                progressAudit.sample(engine.currentTick)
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
            deadline != null && engine.currentTick >= deadline -> "timeout"
            else -> error("Match ended without a native verdict")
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
            if (income == 1f) put("income", 1) else put("income", income)
            put("peace_seconds", peaceSeconds)
            if (deadline == null) put("termination", "native")
            roleFixture?.let { put("role_fixture", it) }
            ferry?.let { put("ferry_fixture", it.evidence()) }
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
        session: HeadlessGameSession, engine: GameEngine, filename: String, expectedTick: Int,
        mode: String
    ) {
        require(filename == File(filename).name && filename.endsWith(".replay"))
        check(engine.replayEngine.loadReplay(filename)) { "Native replay reader rejected $filename" }
        engine.isStopped = false
        engine.isPaused = false
        val trace = mode == "--trace-replay"
        val audit = if (trace || mode == "--inspect-replay") ReplayAudit(trace) else null
        val airAudit = if (mode == "--audit-air-replay") AirTimingAudit() else null
        val airOutcome = if (mode == "--audit-air-outcome") AirOutcomeAudit(engine) else null
        val siegeAudit = if (mode == "--audit-siege-replay") SiegeReplayAudit(engine) else null
        val mineAudit = if (mode == "--audit-mine-sight") MineVisionAudit(engine, expectedTick) else null
        val approachAudit = if (mode == "--audit-approach-replay") ApproachReplayAudit(engine) else null
        val interval = when {
            approachAudit != null -> ApproachReplayAudit.SAMPLE_INTERVAL
            siegeAudit != null -> SiegeReplayAudit.SAMPLE_INTERVAL
            airAudit != null -> AirTimingAudit.SAMPLE_INTERVAL
            trace -> 600
            else -> 3600
        }
        audit?.sample(engine.currentTick)
        airAudit?.sample(engine.currentTick)
        siegeAudit?.sample(engine.currentTick)
        mineAudit?.sample(engine.currentTick)
        approachAudit?.sample(engine.currentTick)
        var sampleTick = interval
        var remainingSteps = expectedTick * 4 + 3600
        // A render-loop step need not advance the simulation by one tick.
        // Step beyond the recorded stop tick so playback can consume its end block.
        siegeAudit?.let { GameStatistics.f.addObserver(it) }
        airOutcome?.let { GameStatistics.f.addObserver(it) }
        try {
            while (engine.replayEngine.isReplaying && engine.currentTick < expectedTick + 2) {
                check(remainingSteps-- > 0) { "Replay did not reach its end marker near tick $expectedTick" }
                session.step()
                siegeAudit?.projectiles(engine.currentTick)
                mineAudit?.sample(engine.currentTick)
                if ((audit != null || airAudit != null || siegeAudit != null || approachAudit != null) && engine.currentTick >= sampleTick) {
                    audit?.sample(engine.currentTick)
                    airAudit?.sample(engine.currentTick)
                    siegeAudit?.sample(engine.currentTick)
                    approachAudit?.sample(engine.currentTick)
                    sampleTick += interval
                }
            }
        } finally {
            siegeAudit?.let { GameStatistics.f.removeObserver(it) }
            airOutcome?.let { GameStatistics.f.removeObserver(it) }
        }
        check(engine.currentTick in (expectedTick - 1)..(expectedTick + 60)) {
            "Replay stopped at ${engine.currentTick}, expected tick $expectedTick"
        }
        check(engine.replayEngine.lastCommandTick >= 0) { "Replay contained no applied commands" }
        if (audit != null) {
            audit.sample(engine.currentTick)
            val file = if (trace) "replay-trace.json" else "replay-state.json"
            File(System.getProperty("launch.dir"), file).writeText(audit.encode())
        }
        if (airAudit != null) {
            airAudit.sample(minOf(engine.currentTick, expectedTick))
            File(System.getProperty("launch.dir"), "replay-air.json").writeText(airAudit.encode())
        }
        if (siegeAudit != null) {
            siegeAudit.sample(engine.currentTick)
            File(System.getProperty("launch.dir"), "replay-siege.json").writeText(siegeAudit.encode())
        }
        if (mineAudit != null) {
            File(System.getProperty("launch.dir"), "replay-mine-sight.json").writeText(mineAudit.encode())
        }
        if (approachAudit != null) {
            approachAudit.sample(engine.currentTick)
            File(System.getProperty("launch.dir"), "replay-approach.json").writeText(approachAudit.encode())
        }
        airOutcome?.let {
            File(System.getProperty("launch.dir"), "replay-air-outcome.json").writeText(it.encode())
        }
        println("RWAI_REPLAY_OK tick=${engine.currentTick} command_tick=${engine.replayEngine.lastCommandTick}")
    }

    /** Both sides are visible here because this runs only on a completed replay. */
    private class ReplayAudit(private val trace: Boolean) {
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
            val rival = units(1 - side)
            val rivalDefenses = rival.filter {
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
                val production = own.filterIsInstance<OrderableUnit>().filter {
                    it is FactoryQueueInterface && (it.r() in setOf(UnitTypeEnum.landFactory, UnitTypeEnum.airFactory, UnitTypeEnum.seaFactory, UnitTypeEnum.experimentalLandFactory) || it.r().v() in setOf("mechFactory", "mechFactoryT2"))
                }
                put("finished_factories", production.count { it.buildProgress >= 1f })
                put("unfinished_factories", production.count { it.buildProgress < 1f })
                put("idle_factories", production.count {
                    it.buildProgress >= 1f && (it as FactoryQueueInterface).dy()
                })
                put("free_workers", finished.filterIsInstance<OrderableUnit>().count {
                    it.r().l() && it.currentWaypoint == null
                })
                put("visible_enemy_units", rival.count { opponent != null && it.d(opponent) && !it.t() })
                put("visible_surface_attack_aircraft", rival.filterIsInstance<OrderableUnit>().count {
                    opponent != null && it.d(opponent) && !it.t()
                            && it.movementType == UnitMovementType.AIR && it.canAttack() && it.canAttackSurfaceUnits()
                })
                put("ready_anti_air_types", buildJsonObject {
                    finished.filterIsInstance<OrderableUnit>().filter {
                        it.canAttack() && it.canAttackFlyingUnits()
                    }.groupingBy { it.r().v() }.eachCount().toSortedMap().forEach { (type,count) -> put(type,count) }
                })
                if (trace) {
                    val workers = finished.filterIsInstance<OrderableUnit>().filter {
                        (it.r().l() || it.r().v() == "mechEngineer") && it.canExecuteMovementCommands()
                    }
                    put("factory_trace", buildJsonArray {
                        for (factory in production) {
                            val nearby = workers.minOfOrNull { worker ->
                                val dx = worker.posX - factory.posX
                                val dy = worker.posY - factory.posY
                                kotlin.math.sqrt(dx * dx + dy * dy)
                            }
                            add(buildJsonObject {
                                put("id", factory.objectId)
                                put("type", factory.r().v())
                                put("x", factory.posX)
                                put("y", factory.posY)
                                put("progress", factory.buildProgress)
                                put("hp_fraction", factory.currentHealth / factory.maxHealth.coerceAtLeast(1f))
                                put("assigned_workers", workers.count { it.currentWaypoint?.targetUnit === factory })
                                nearby?.let { put("nearest_worker_distance", it) }
                            })
                        }
                    })
                    ownBase?.let { (x, y) -> put("base_x", x); put("base_y", y) }
                    put("worker_trace", buildJsonArray {
                        val map = GameEngine.getInstance().tileMap
                        val routeContext = (opponent as? AIController)?.let(::AiContext)
                        for (worker in finished.filterIsInstance<OrderableUnit>().filter { it.r().l() && it.canExecuteMovementCommands() }) {
                            add(buildJsonObject {
                                put("id", worker.objectId)
                                put("x", worker.posX)
                                put("y", worker.posY)
                                worker.currentWaypoint?.let { put("order", it.commandType.name) }
                                if (routeContext != null) put("reachable_mine_centers", map.unitObjects.count { tile ->
                                    val origin = map.tileToWorldPoint(tile)
                                    routeContext.canReach(worker, origin.x + map.halfTileWorldSizeX, origin.y + map.halfTileWorldSizeY)
                                })
                            })
                        }
                    })
                    put("resource_sites", buildJsonArray {
                        for (unit in own.filter { it.r() == UnitTypeEnum.extractor || it.r().p() }) add(buildJsonObject {
                            put("id", unit.objectId)
                            put("type", unit.r().v())
                            put("x", unit.posX)
                            put("y", unit.posY)
                            put("hp", unit.currentHealth)
                            put("build_progress", unit.buildProgress)
                        })
                    })
                    put("transports", buildJsonArray {
                        for (unit in finished.filterIsInstance<OrderableUnit>().filter { it.canTransportUnits() }) {
                            add(buildJsonObject {
                                put("id", unit.objectId)
                                put("type", unit.r().v())
                                put("x", unit.posX)
                                put("y", unit.posY)
                                put("cargo", buildJsonArray {
                                    for (item in unit.getTransportedUnitList()) {
                                        if (item is BaseUnit) add(kotlinx.serialization.json.JsonPrimitive(item.objectId))
                                    }
                                })
                            })
                        }
                    })
                    put("army_trace", buildJsonArray {
                        for (unit in army) add(buildJsonObject {
                            put("id", unit.objectId)
                            put("type", unit.r().v())
                            put("x", unit.posX)
                            put("y", unit.posY)
                            put("hp", unit.currentHealth)
                            put("max_hp", unit.maxHealth)
                            put("movement_type", unit.movementType.name)
                            put("over_water", unit.isOverWater())
                            unit.attackTarget?.let { target ->
                                if (!target.isDead && opponent != null && target.d(opponent) && !target.t()) {
                                    put("visible_combat_target", target.objectId)
                                }
                            }
                            unit.currentWaypoint?.let { order ->
                                put("order", order.commandType.name)
                                put("target_x", order.targetX)
                                put("target_y", order.targetY)
                                order.targetUnit?.let { target ->
                                    put("target_id", target.objectId)
                                    put("target_visible", !target.isDead && opponent != null && target.d(opponent) && !target.t())
                                }
                            }
                        })
                    })
                }
                put("army_orders", buildJsonObject {
                    army.groupingBy { it.currentWaypoint?.commandType?.name ?: "idle" }
                        .eachCount().toSortedMap().forEach { (order, count) -> put(order, count) }
                })
                put("movement_orders_outside_static_region", army.count { unit ->
                    val order = unit.currentWaypoint
                    order != null && (order.commandType == UnitCommandType.move || order.commandType == UnitCommandType.attackMove)
                        && !AiMapGraph.sameRegion(unit.posX, unit.posY, order.targetX, order.targetY, unit.movementType)
                })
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
