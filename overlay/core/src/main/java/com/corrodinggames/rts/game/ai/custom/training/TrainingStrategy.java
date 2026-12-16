package com.corrodinggames.rts.game.ai.custom.training;

import com.corrodinggames.rts.game.ai.custom.util.AiUnits;
import com.corrodinggames.rts.game.ai.strategy.AiContext;
import com.corrodinggames.rts.game.ai.strategy.AiDefinition;
import com.corrodinggames.rts.game.ai.strategy.AiStrategy;
import com.corrodinggames.rts.game.units.BaseUnit;
import com.corrodinggames.rts.game.units.OrderableUnit;
import com.corrodinggames.rts.game.units.UnitCommandType;
import com.corrodinggames.rts.game.units.UnitMovementType;
import com.corrodinggames.rts.game.units.UnitType;
import com.corrodinggames.rts.game.units.UnitTypeEnum;
import com.corrodinggames.rts.game.units.buildings.FactoryQueueInterface;
import com.corrodinggames.rts.gameFramework.GameEngine;
import com.corrodinggames.rts.gameFramework.utility.GameViewUtils;
import io.github.rwx.geometry.PointF;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.SplittableRandom;

/** All enemy contacts originate from the acting team's line of sight. */
public final class TrainingStrategy implements AiStrategy {
    public static final int CODE = 90;
    public static final int TIDE = 91;
    public static final int TIDE_PLUS = 92;
    private static final String ID = "rwai.training.v1";
    private final String stableId;
    private final boolean next;

    public TrainingStrategy() { this(ID, false); }

    private TrainingStrategy(String id, boolean next) {
        this.stableId = id;
        this.next = next;
    }

    /** Persist the difficulty in saves and replays. Only this AI's regular income is scaled. */
    public static AiDefinition duelDefinition(boolean plus) {
        String id = plus ? "rwai.crimson2.plus" : "rwai.crimson2.equal";
        String rate = plus ? "1.5x" : "1x";
        return AiDefinition.custom(plus ? TIDE_PLUS : TIDE, id, "Crimson II (" + rate + ")",
                "赤潮 II（收入 " + rate + "）", () -> new TrainingStrategy(id, true))
                .withIncomeMultiplier(plus ? 1.5f : 1f);
    }
    private static final String DEFAULT = "adaptive:3:5:650:900";
    private static final float POOL_RADIUS = 36f;
    private static final float EXPLORED_RADIUS = 200f;
    private static final int EXPLORE_INTERVAL = 840;
    private static final int OPENING_DEFENSE_TICKS = 10800;
    private static final int AIR_SWITCH_TICK = 12000;

    private enum Mode {
        ADAPTIVE, COHESIVE, SIEGE, SCREENED, LAND_ECONOMY, LAND_SIEGE, LAND_ASSAULT,
        LAND_MUSTER, LAND_BATTERY, LAND_BREAKTHROUGH, LAND_GUARDED, LAND_NAVIGATOR, LAND_PRESSURE, LAND_SUPPLY,
        LAND_RELIEF, LAND_RELIEF_ROUTES, LAND_COMBINED, LAND_STANDOFF, LAND_PREPARED, LAND_RESERVE, LAND_COVER,
        LAND_LOGISTICS, LAND_BARRAGE, LAND_BREACH,
        LAND_BUILDUP, LAND_ARMOR, LAND_COUNTERGUARD, LAND_ROLE_RESPONSE,
        LAND_CONTACT_FIRE, LAND_CONTACT_ROUTES,
        LAND_OUTPOST, LAND_OUTPOST_SCREEN,
        LAND_SPECIALIST, LAND_SPECIALIST_SCREEN,
        LAND_SPECIALIST_WINDOW, LAND_SPECIALIST_SURGE,
        LAND_RECON, LAND_RECON_FOLLOW,
        LAND_FLANK, LAND_RECON_FLANK,
        LAND_LOCAL_RALLY,
        LAND_COVERED_RALLY, LAND_COVERED_REJOIN,
        LAND_FIELD_SERVICE, LAND_MECH_MIX, LAND_MECH_OPENING,
        LAND_MECH_RESPONSE, LAND_MECH_BALANCED, LAND_HOVER_SCOUT, LAND_MINESITE_DEFENSE,
        LAND_MECH_RESERVE, LAND_FACTORY_READ, LAND_MECH_WORKER_WINDOW, LAND_MECH_WORKER_QUEUE,
        LAND_MECH_SAFE_ORDER, LAND_MECH_GRID_ORDER, LAND_MECH_VALIDATED_ORDER,
        LAND_FORWARD_CLAIM, LAND_CLAIM_ESCORT,
        LAND_RECON_COUNTER, LAND_HOVER_AA, LAND_HOVER_SCREEN, LAND_SITE_AA,
        LAND_SIEGE_FOCUS, LAND_SIEGE_FOCUS_SCREEN, LAND_SIEGE_FOLLOW_THROUGH, LAND_SIEGE_ESCORT,
        LAND_COMBINED_GROUND, LAND_COMBINED_AIR, LAND_COMBINED_DROP, LAND_COMBINED_REACTIVE,
        LAND_COMBINED_SURVEY, LAND_COMBINED_REVISIT, LAND_COMBINED_CLEANUP, LAND_COMBINED_FORT_TECH,
        LAND_COMBINED_BREACH, LAND_COMBINED_BREACH_LASER, LAND_PLAYER_MECH, LAND_PLAYER_MECH_ADVANCE, LAND_MECH_ROOM,
        CRIMSON, RUSH, GROUND_RUSH, BOOM, AIR_RAID, DELAYED_AIR_RAID, AIR_FEINT
    }

    private record Profile(Mode mode, int attackSize, int expansion, int reserve, int siege) {
        static Profile parse(String text) {
            if (text.equals("rush")) return new Profile(Mode.RUSH, 2, 2, 100, 1600);
            if (text.equals("ground-rush")) return new Profile(Mode.GROUND_RUSH, 2, 2, 100, 1600);
            if (text.equals("boom")) return new Profile(Mode.BOOM, 13, 9, 500, 1600);
            if (text.equals("air-raid")) return new Profile(Mode.AIR_RAID, 3, 2, 250, 900);
            if (text.equals("delayed-air-raid")) return new Profile(Mode.DELAYED_AIR_RAID, 4, 2, 250, 900);
            if (text.equals("air-feint")) return new Profile(Mode.AIR_FEINT, 4, 2, 220, 900);
            String[] parts = text.split(":", -1);
            if (parts.length != 5) {
                throw new IllegalArgumentException("Unknown training policy: " + text);
            }
            int[] values = new int[4];
            for (int index = 0; index < values.length; index++) {
                values[index] = Integer.parseInt(parts[index + 1]);
                if (values[index] < 1 || values[index] > 20000) {
                    throw new IllegalArgumentException("Training policy parameter out of range: " + text);
                }
            }
            Mode mode = switch (parts[0]) {
                case "adaptive" -> Mode.ADAPTIVE;
                case "cohesive" -> Mode.COHESIVE;
                case "siege" -> Mode.SIEGE;
                case "screened" -> Mode.SCREENED;
                case "land-economy" -> Mode.LAND_ECONOMY;
                case "land-siege" -> Mode.LAND_SIEGE;
                case "land-assault" -> Mode.LAND_ASSAULT;
                case "land-muster" -> Mode.LAND_MUSTER;
                case "land-battery" -> Mode.LAND_BATTERY;
                case "land-breakthrough" -> Mode.LAND_BREAKTHROUGH;
                case "land-guarded" -> Mode.LAND_GUARDED;
                case "land-navigator" -> Mode.LAND_NAVIGATOR;
                case "land-pressure" -> Mode.LAND_PRESSURE;
                case "land-supply" -> Mode.LAND_SUPPLY;
                case "land-relief" -> Mode.LAND_RELIEF;
                case "land-relief-routes" -> Mode.LAND_RELIEF_ROUTES;
                case "land-combined" -> Mode.LAND_COMBINED;
                case "land-standoff" -> Mode.LAND_STANDOFF;
                case "land-prepared" -> Mode.LAND_PREPARED;
                case "land-reserve" -> Mode.LAND_RESERVE;
                case "land-cover" -> Mode.LAND_COVER;
                case "land-logistics" -> Mode.LAND_LOGISTICS;
                case "land-barrage" -> Mode.LAND_BARRAGE;
                case "land-breach" -> Mode.LAND_BREACH;
                case "land-buildup" -> Mode.LAND_BUILDUP;
                case "land-armor" -> Mode.LAND_ARMOR;
                case "land-counterguard" -> Mode.LAND_COUNTERGUARD;
                case "land-role-response" -> Mode.LAND_ROLE_RESPONSE;
                case "land-contact-fire" -> Mode.LAND_CONTACT_FIRE;
                case "land-contact-routes" -> Mode.LAND_CONTACT_ROUTES;
                case "land-outpost" -> Mode.LAND_OUTPOST;
                case "land-outpost-screen" -> Mode.LAND_OUTPOST_SCREEN;
                case "land-specialist" -> Mode.LAND_SPECIALIST;
                case "land-specialist-screen" -> Mode.LAND_SPECIALIST_SCREEN;
                case "land-specialist-window" -> Mode.LAND_SPECIALIST_WINDOW;
                case "land-specialist-surge" -> Mode.LAND_SPECIALIST_SURGE;
                case "land-recon" -> Mode.LAND_RECON;
                case "land-recon-follow" -> Mode.LAND_RECON_FOLLOW;
                case "land-flank" -> Mode.LAND_FLANK;
                case "land-recon-flank" -> Mode.LAND_RECON_FLANK;
                case "land-local-rally" -> Mode.LAND_LOCAL_RALLY;
                case "land-covered-rally" -> Mode.LAND_COVERED_RALLY;
                case "land-covered-rejoin" -> Mode.LAND_COVERED_REJOIN;
                case "land-field-service" -> Mode.LAND_FIELD_SERVICE;
                case "land-mech-mix" -> Mode.LAND_MECH_MIX;
                case "land-mech-opening" -> Mode.LAND_MECH_OPENING;
                case "land-mech-response" -> Mode.LAND_MECH_RESPONSE;
                case "land-mech-balanced" -> Mode.LAND_MECH_BALANCED;
                case "land-hover-scout" -> Mode.LAND_HOVER_SCOUT;
                case "land-minesite-defense" -> Mode.LAND_MINESITE_DEFENSE;
                case "land-mech-reserve" -> Mode.LAND_MECH_RESERVE;
                case "land-factory-read" -> Mode.LAND_FACTORY_READ;
                case "land-mech-worker-window" -> Mode.LAND_MECH_WORKER_WINDOW;
                case "land-mech-worker-queue" -> Mode.LAND_MECH_WORKER_QUEUE;
                case "land-mech-safe-order" -> Mode.LAND_MECH_SAFE_ORDER;
                case "land-mech-grid-order" -> Mode.LAND_MECH_GRID_ORDER;
                case "land-mech-validated-order" -> Mode.LAND_MECH_VALIDATED_ORDER;
                case "land-forward-claim" -> Mode.LAND_FORWARD_CLAIM;
                case "land-claim-escort" -> Mode.LAND_CLAIM_ESCORT;
                case "land-recon-counter" -> Mode.LAND_RECON_COUNTER;
                case "land-hover-aa" -> Mode.LAND_HOVER_AA;
                case "land-hover-screen" -> Mode.LAND_HOVER_SCREEN;
                case "land-site-aa" -> Mode.LAND_SITE_AA;
                case "land-siege-focus" -> Mode.LAND_SIEGE_FOCUS;
                case "land-siege-focus-screen" -> Mode.LAND_SIEGE_FOCUS_SCREEN;
                case "land-siege-follow-through" -> Mode.LAND_SIEGE_FOLLOW_THROUGH;
                case "land-siege-escort" -> Mode.LAND_SIEGE_ESCORT;
                case "land-combined-ground" -> Mode.LAND_COMBINED_GROUND;
                case "land-combined-air" -> Mode.LAND_COMBINED_AIR;
                case "land-combined-drop" -> Mode.LAND_COMBINED_DROP;
                case "land-combined-reactive" -> Mode.LAND_COMBINED_REACTIVE;
                case "land-combined-survey" -> Mode.LAND_COMBINED_SURVEY;
                case "land-combined-revisit" -> Mode.LAND_COMBINED_REVISIT;
                case "land-combined-cleanup" -> Mode.LAND_COMBINED_CLEANUP;
                case "land-combined-fort-tech" -> Mode.LAND_COMBINED_FORT_TECH;
                case "land-combined-breach" -> Mode.LAND_COMBINED_BREACH;
                case "land-combined-breach-laser" -> Mode.LAND_COMBINED_BREACH_LASER;
                case "land-player-mech" -> Mode.LAND_PLAYER_MECH;
                case "land-player-mech-advance" -> Mode.LAND_PLAYER_MECH_ADVANCE;
                case "land-mech-room" -> Mode.LAND_MECH_ROOM;
                case "crimson" -> Mode.CRIMSON;
                default -> throw new IllegalArgumentException("Unknown training policy: " + text);
            };
            return new Profile(mode, values[0], values[1], values[2], values[3]);
        }
    }

    private record Contact(float x, float y, int tick, boolean structure) {}
    private record FlankCandidate(BaseUnit target, OrderableUnit lead) {}

    private Profile profile;
    private PointF home;
    private List<PointF> pools = List.of();
    private List<PointF> landmarks = List.of();
    private List<PointF> hoverReconMarks = List.of();
    private final Map<Integer, Integer> explored = new HashMap<>();
    private final Map<Long, Contact> contacts = new HashMap<>();
    private SplittableRandom random;
    private int economyOrders;
    private int combatOrders;
    private int peakArmy;
    private int nextAirGroup;
    private int peaceTicks;
    private int sightings;
    private int reportAt = 3600;
    private PointF assembly;
    private int assemblyExpires;
    private boolean islandOpening;
    private short homeLandGroup;
    private PointF airRally;
    private int airRallyExpires;
    private int lastEnemySight;
    private int lastEnemyAir;
    private long siegeTargetId = -1;
    private PointF siegeTargetPosition;
    private int siegeTargetTick;
    private long damagedSiegeTargetId = -1;
    private PointF openBreach;
    private int openBreachUntil;
    private long breachObjectiveId = -1;
    private int lastFortifiedTick;
    private int firstFortifiedTick;
    private int lastAirDefenseTick;
    private boolean airReliefOrdered;
    private boolean reliefWingCommitted;
    private boolean launchedLandAttack;
    private LandNavigation navigation;
    private LandSurvey landSurvey;
    private MechPlaybook mechPlaybook;
    private CrimsonEconomy crimson;
    private CrimsonForce force;
    private LandBreach landBreach;
    private LaserStandoff laserStandoff;
    private FieldService fieldService;
    private ForwardClaim forwardClaim;
    private AirCover airCover;
    private CombinedArmsProduction combinedProduction;
    private CombinedArmsTactics combinedTactics;
    private boolean hoverScoutOrdered;
    private int mechReserveUntil;
    private boolean mechReserveAttempted;
    private int lastEnemyAirFactory;
    private boolean auditMechOpening;
    private boolean decoyOrdered;
    private MechFactoryAssignment mechAssignment;
    private int firstMobileContact;
    private PointF lastFront;
    private int lastFrontTick;
    private long frontId = -1;
    private boolean committedFront;
    private boolean loggedRouting;
    private PointF reservePoint;
    private boolean reserveSupplied;
    private boolean barrageReady;
    private boolean armorInvestment;
    private boolean openingAborted;
    private int contactInterceptions;
    private int reconCoverOrders;
    private int contactFollowOrders;
    private long reconScoutId = -1;
    private List<Long> flankers = List.of();
    private long flankObjectiveId = -1;
    private PointF flankLastPosition;
    private int flankObjectiveSeenAt;
    private int flankCheckAt;
    private PointF localRally;
    private List<Long> localRallyUnits = List.of();
    private List<Long> localCoverUnits = List.of();
    private int localRallyUntil;
    private int localRallyAgain;
    private PointF outpost;
    private int outpostOrderedAt;
    private int outpostUpgradeFrom;
    private int outpostRetryAt;
    private boolean outpostUpgraded;
    private int specialistReserveUntil;
    private int specialistRetryAt;
    private int reservePeak;
    private int reservePeakAt;
    private int lastMobileThreat;

    public static AiDefinition definition() {
        if (Boolean.getBoolean("rwai.crimsonLobby")) {
            return AiDefinition.custom(CODE, ID, "Crimson Tide", "超级 AI · 赤潮", TrainingStrategy::new);
        }
        return AiDefinition.custom(CODE, ID, "Super AI (training)", "超级 AI（训练）", TrainingStrategy::new);
    }

    public static int policyCode(String policy) {
        if (policy.equals("impossible")) return 13;
        if (policy.equals("crimson-ii")) return TIDE;
        if (policy.equals("crimson-ii-plus") || policy.equals("crimson-ref-plus")) return TIDE_PLUS;
        if (policy.equals("rwx-high")) return 4;
        if (policy.equals("rwx-s")) return 7;
        if (policy.equals("native-max")) return 3;
        Profile.parse(policy);
        return CODE;
    }

    @Override
    public String id() {
        return stableId;
    }

    @Override
    public void onStart(AiContext context, boolean restored) {
        int team = context.team().teamId;
        String requested = System.getProperty("rwai.policy." + team, System.getProperty("rwai.defaultPolicy", DEFAULT));
        boolean upgraded = next && !requested.equals("crimson-ref-plus");
        profile = Profile.parse(next ? "crimson:6:5:500:900" : requested);
        if (profile.mode == Mode.LAND_MECH_ROOM) {
            float income = GameEngine.getInstance().networkEngine.roomSettings.incomeMultiplier;
            Mode selected = income == 2.5f ? Mode.LAND_PLAYER_MECH_ADVANCE : Mode.LAND_GUARDED;
            profile = new Profile(selected, profile.attackSize, profile.expansion, profile.reserve, profile.siege);
            System.out.printf("RWAI_ROOM_POLICY team=%d income=%.1f mode=%s%n", team, income, selected);
        }
        random = new SplittableRandom(Long.getLong("rwai.seed", 1L) ^ (31L * team));
        peaceTicks = Integer.getInteger("rwai.peaceTicks", 0);
        var map = GameEngine.getInstance().tileMap;
        // Upstream AiContext anchors are one tile south of the resource tile
        // for connectivity probing. Building placement needs the tile centre.
        List<PointF> deposits = new ArrayList<>();
        for (var tile : map.unitObjects) {
            PointF origin = map.tileToWorldPoint(tile);
            deposits.add(new PointF(origin.x + map.halfTileWorldSizeX, origin.y + map.halfTileWorldSizeY));
        }
        pools = List.copyOf(deposits);
        List<PointF> survey = new ArrayList<>(pools);
        for (int row = 1; row <= 5; row++) {
            for (int column = 1; column <= 5; column++) {
                survey.add(new PointF(map.getWorldWidth() * column / 6f, map.getWorldHeight() * row / 6f));
            }
        }
        landmarks = List.copyOf(survey);
        List<OrderableUnit> units = context.ownUnits();
        // A map may list a builder first, so prefer the anchored command centre.
        OrderableUnit anchor = units.stream().filter(unit -> unit.r().isBuildingUnit())
                .findFirst().orElse(units.isEmpty() ? null : units.getFirst());
        home = anchor == null ? new PointF(0f, 0f) : new PointF(anchor.posX, anchor.posY);
        if (profile.mode == Mode.LAND_RECON_COUNTER) {
            hoverReconMarks = landmarks.stream().filter(point -> {
                float forward = distance(point.x, point.y, home.x, home.y);
                return forward >= 530f && forward <= 1550f;
            }).toList();
        }
        if (usesSiege()) {
            homeLandGroup = GameViewUtils.b(home.x, home.y, UnitMovementType.LAND);
            long connectedPools = pools.stream().filter(point ->
                    reachableDeposit(point, map.tileWorldSizeX, map.tileWorldSizeY)).count();
            long inland = landmarks.stream().filter(point ->
                    GameViewUtils.b(point.x, point.y, UnitMovementType.LAND) > 0).count();
            long connected = landmarks.stream().filter(point ->
                    GameViewUtils.b(point.x, point.y, UnitMovementType.LAND) == homeLandGroup).count();
            if (needsLocalSupply()) {
                // A delayed assault relies on an opening resource supply that
                // the defending ground cohort can actually cover.
                reserveSupplied = homeLandGroup > 0 && connectedPools * 3 >= pools.size() * 2
                        && pools.stream().anyMatch(point -> distance(point.x, point.y, home.x, home.y) < 610f
                        && reachableDeposit(point, map.tileWorldSizeX, map.tileWorldSizeY));
                System.out.printf("RWAI_RESERVE team=%d supplied=%s%n", team, reserveSupplied);
            }
            islandOpening = homeLandGroup > 0 && pools.size() >= 2 && connectedPools * 2 <= pools.size()
                    && connected * 3 < inland * 2;
            // Sparse islands can supply many of the 25 land samples while most mines
            // are across the channel. Evaluate deposit access independently of that grid.
            if (upgraded && homeLandGroup > 0 && pools.size() >= 4 && connectedPools * 5 <= pools.size() * 2)
                islandOpening = true;
            if (islandOpening && !upgraded && (improvesLandEconomy() || improvesLandSiege())) {
                profile = new Profile(Mode.SCREENED, profile.attackSize, profile.expansion, profile.reserve, profile.siege);
            }
            System.out.printf("RWAI_SIEGE team=%d island_opening=%s connected_pools=%d/%d land_marks=%d/%d%n",
                    team, islandOpening, connectedPools, pools.size(), connected, inland);
        }
        if (profile.mode == Mode.CRIMSON && AiUnits.mechFactory() != null) {
            PointF center = new PointF(map.getWorldWidth() * .5f, map.getWorldHeight() * .5f);
            TidePlan plan = upgraded ? new TidePlan(home, center, pools, islandOpening, team) : null;
            crimson = new CrimsonEconomy(home, center, pools, plan, team);
            force = new CrimsonForce(home, center, pools, landmarks, plan);
            System.out.printf("TIDE_RULES team=%d code=%d upgraded=%s rate=%.2f%n", team,
                    context.definition().code(), upgraded, context.team().getSpectatorEnergyFactor());
            System.out.printf("RWAI_CRIMSON team=%d income=%.1f%n", team,
                    GameEngine.getInstance().networkEngine.roomSettings.incomeMultiplier);
        } else if (playerMech() && AiUnits.mechFactory() != null) {
            PointF center = new PointF(map.getWorldWidth() * .5f, map.getWorldHeight() * .5f);
            MechAdvance advance = profile.mode == Mode.LAND_PLAYER_MECH_ADVANCE ? new MechAdvance(home, center, landmarks) : null;
            mechPlaybook = new MechPlaybook(home, pools, center, advance);
        }
        if (navigatesLand()) navigation = new LandNavigation();
        if (profile.mode == Mode.LAND_FIELD_SERVICE) fieldService = new FieldService();
        if (usesForwardClaim()) forwardClaim = new ForwardClaim(profile.mode == Mode.LAND_CLAIM_ESCORT);
        if (usesAirCover()) airCover = new AirCover();
        boolean laser = profile.mode == Mode.LAND_COMBINED_BREACH_LASER;
        boolean breach = profile.mode == Mode.LAND_COMBINED_BREACH || laser;
        boolean fortTech = breach || profile.mode == Mode.LAND_COMBINED_FORT_TECH;
        if (combinedPlan() != null) {
            combinedProduction = new CombinedArmsProduction(combinedPlan(), fortTech, laser);
            combinedTactics = new CombinedArmsTactics();
        }
        if (breach) landBreach = new LandBreach();
        if (laser) laserStandoff = new LaserStandoff();
        boolean cleanup = profile.mode == Mode.LAND_COMBINED_CLEANUP || fortTech;
        if (profile.mode == Mode.LAND_COMBINED_SURVEY || profile.mode == Mode.LAND_COMBINED_REVISIT || cleanup) {
            landSurvey = new LandSurvey(profile.mode != Mode.LAND_COMBINED_SURVEY, cleanup);
        }
        if (usesMechAssignment()) mechAssignment = new MechFactoryAssignment(profile.mode == Mode.LAND_MECH_WORKER_QUEUE);
        auditMechOpening = usesMechs() && Boolean.parseBoolean(System.getenv("RWAI_MECH_AUDIT"));
        System.out.printf("RWAI_START team=%d pools=%d home=%.0f,%.0f closest_pool=%.0f%n",
                team, pools.size(), home.x, home.y, pools.stream()
                        .mapToDouble(pool -> distance(pool.x, pool.y, home.x, home.y)).min().orElse(-1));
    }

    private boolean reachableDeposit(PointF point, float stepX, float stepY) {
        return GameViewUtils.b(point.x + stepX, point.y, UnitMovementType.LAND) == homeLandGroup
                || GameViewUtils.b(point.x - stepX, point.y, UnitMovementType.LAND) == homeLandGroup
                || GameViewUtils.b(point.x, point.y + stepY, UnitMovementType.LAND) == homeLandGroup
                || GameViewUtils.b(point.x, point.y - stepY, UnitMovementType.LAND) == homeLandGroup;
    }

    @Override
    public void onEconomy(AiContext context, float elapsedFrames) {
        List<OrderableUnit> own = context.ownUnits();
        if (crimson != null) {
            List<BaseUnit> visible = context.visibleEnemies();
            crimson.update(context, own, visible);
            if (context.tick() >= peaceTicks) {
                force.update(context, own.stream().filter(TrainingStrategy::combat).toList(), visible);
            }
            return;
        }
        if (mechPlaybook != null) {
            mechPlaybook.economy(context, own, context.visibleEnemies());
            return;
        }
        int factories = count(own, UnitTypeEnum.landFactory);
        UnitType mechFactory = usesMechs() ? AiUnits.mechFactory() : null;
        int mechFactories = mechFactory == null ? 0 : count(own, mechFactory) + count(own, AiUnits.mechFactoryT2());
        int groundFactories = factories + mechFactories;
        int airFactories = count(own, UnitTypeEnum.airFactory);
        int extractors = countExtractors(own);
        int builders = count(own, UnitTypeEnum.builder);
        int army = (int) own.stream().filter(TrainingStrategy::combat).count();
        peakArmy = Math.max(peakArmy, army);
        List<BaseUnit> visible = context.visibleEnemies();
        boolean fortified = visible.stream().filter(unit -> unit.r().isBuildingUnit() && unit.canAttack()).count() >= 2;
        boolean airThreat = visible.stream().anyMatch(unit -> unit.r().o() == UnitMovementType.AIR);
        boolean landEconomy = improvesLandEconomy() && !islandOpening;
        if (raidAirPhase(context.tick())) {
            islandEconomy(context, own, visible, extractors);
            return;
        }
        if (usesSiege()) {
            if (islandOpening) {
                islandEconomy(context, own, visible, extractors);
                return;
            }
            if (profile.mode == Mode.SIEGE && context.tick() >= 6000
                    && siegeSupply(context, own, visible, army, fortified)) return;
        }
        boolean landSiege = improvesLandSiege() && !islandOpening && hasLandSiegeTarget(context.tick());
        boolean guardedOpening = guardedLand() && context.tick() < OPENING_DEFENSE_TICKS;
        float threatRadius = guardedOpening ? 590f : 440f;
        boolean homeThreat = (landEconomy || landSiege) && visible.stream().anyMatch(enemy ->
                enemy.canAttack() && distance(enemy.posX, enemy.posY, home.x, home.y) < threatRadius);
        if (combinedProduction != null) {
            var threats = CombinedArmsProduction.Threats.observe(visible);
            int productiveMines = (int) own.stream().filter(unit -> isExtractor(unit) && unit.buildProgress >= 1f).count();
            int ground = (int) own.stream().filter(unit -> combat(unit) && unit.canAttackSurfaceUnits()
                    && unit.getMovementType() != UnitMovementType.AIR && unit.currentHealth >= unit.maxHealth * 0.55f).count();
            UnitType wanted = combinedProduction.additionalFactory(context, own, threats, productiveMines, ground, homeThreat);
            if (wanted != null) {
                for (OrderableUnit builder : own) {
                    if (builder.r().l() && builder.canExecuteMovementCommands() && builder.getCurrentWaypoint() == null
                            && distance(builder.posX, builder.posY, home.x, home.y) <= 520f
                            && buildNear(context, builder, wanted, 146f)) {
                        System.out.printf("RWAI_COMBINED_FACTORY team=%d tick=%d type=%s%n",
                                context.team().teamId, context.tick(), wanted.v());
                        return;
                    }
                }
            }
            if (combinedProduction.produce(context, own, threats, productiveMines, ground, homeThreat)) return;
        }
        if (airCover != null && context.tick() >= peaceTicks) {
            boolean responding = profile.mode == Mode.LAND_SITE_AA ? airCover.placeTurret(context, own, visible)
                    : airCover.produce(context, own, visible, army);
            if (responding) {
                economyOrders++;
                return;
            }
        }
        if (profile.mode == Mode.LAND_MINESITE_DEFENSE && context.tick() >= 4800
                && context.tick() >= peaceTicks && extractors >= 1 && army >= 4
                && defendMinesite(context, own, visible)) return;
        if (usesHoverScout() && !hoverScoutOrdered && !homeThreat && !scoutedAirProduction(context.tick())
                && context.tick() >= peaceTicks && context.tick() < 12000 && groundFactories > 0
                && extractors >= 1 && army >= (profile.mode == Mode.LAND_RECON_COUNTER ? 2 : 3)
                && context.credits() >= (profile.mode == Mode.LAND_RECON_COUNTER ? 850 : 900)) {
            UnitType scout = AiUnits.resolve("scout");
            for (OrderableUnit command : own) {
                if (command.r() == UnitTypeEnum.commandCenter && queue(context, scout, command)) {
                    hoverScoutOrdered = true;
                    System.out.printf("RWAI_HOVER_SCOUT team=%d tick=%d%n", context.team().teamId, context.tick());
                    return;
                }
            }
        }
        if (fieldService != null && earlyEngagement(context.tick()) && !homeThreat && extractors >= 2
                && army >= 6 && fieldService.build(context, own, visible, home, profile.reserve)) return;
        if (forwardClaim != null && !homeThreat && factories > 0 && context.tick() >= peaceTicks
                && forwardClaim.economy(context, home, pools, own, visible, army, extractors)) return;
        if (mechFactory != null) {
            boolean naturalReady = mechFactories == 0
                    && ((profile.mode == Mode.LAND_MECH_OPENING || profile.mode == Mode.LAND_MECH_BALANCED) && groundFactories == 0
                    || factories > 0 && !homeThreat && mechFollowup(context, visible, extractors, army, mechFactory));
            int tick = context.tick();
            boolean pendingAssignment = mechFactories == 0 && (mechAssignment != null
                    && MechFactoryAssignment.hasPending(own, mechFactory)
                    || checksPendingSafety() && naturalReady
                    && MechFactoryAssignment.hasSafePending(context, own, visible, mechFactory,
                    profile.mode == Mode.LAND_MECH_VALIDATED_ORDER));
            boolean assigning = mechAssignment != null && tick >= peaceTicks && tick <= 24000
                    && mechFactories == 0 && factories > 0 && !homeThreat && army >= 4 && extractors >= 1
                    && !pendingAssignment;
            boolean waiting = assigning && mechAssignment.waiting(tick) && context.credits() >= mechFactory.c() + 300;
            boolean ready = !pendingAssignment && (naturalReady || waiting);
            var audit = auditMechOpening && tick >= 6000 && tick <= 30000 ? new MechOpeningAudit() : null;
            boolean ordered = ready && placeMechFactory(context, own, mechFactory, audit);
            if (!ordered && ready && assigning && mechAssignment.placeFromOutside(context, home, mechFactory, own, visible, audit)) {
                economyOrders++;
                ordered = true;
            }
            if (audit != null) {
                audit.record(context, home, own, visible, mechFactory, factories, extractors, army,
                        firstMobileContact, homeThreat, naturalReady, pendingAssignment, ready, ordered);
            }
            if (ordered || ready && usesMechReserve() && reserveMechBudget(context, own, visible, army, mechFactory)) return;
            if (assigning && naturalReady) {
                mechAssignment.remember(tick);
                if (mechAssignment.requestWorker(context, home, own)) {
                    economyOrders++;
                    return;
                }
            }
        }
        if (usesOutpost() && !homeThreat && extractors >= 2 && army >= 5
                && outpostEconomy(context, own, visible)) return;
        if (usesSpecialists() && !homeThreat && extractors >= 2 && army >= 7
                && specialistEconomy(context, own, visible, army)) return;
        if (usesAirRelief() && (airReliefOrdered || needsAirRelief(context.tick())) && !homeThreat
                && airReliefEconomy(context, own, extractors, factories, army, airFactories, airThreat)) return;
        if (landEconomy && groundFactories > 0 && !homeThreat
                && landExpansion(context, own, visible, extractors, army)) return;
        if (usesArmor() && reserveSupplied && !openingAborted && !homeThreat && !airThreat
                && armouredProduction(context, own, extractors, army)) return;
        if (combinedProduction == null && landSiege && supplyLandArtillery(context, own, army, homeThreat)) return;

        float turretBuilderDistance = (mustersLandForce() || guardedOpening) && homeThreat ? 340f : 180f;
        for (OrderableUnit unit : own) {
            if (!unit.r().l() || !unit.canExecuteMovementCommands() || unit.getCurrentWaypoint() != null) continue;
            if (groundFactories == 0 && buildNear(context, unit, UnitTypeEnum.landFactory, 78f)) return;
            if (profile.mode == Mode.AIR_FEINT && !decoyOrdered && factories > 0
                    && context.tick() >= 2400 && context.tick() <= 10800
                    && buildNear(context, unit, UnitTypeEnum.airFactory, 134f)) {
                decoyOrdered = true;
                System.out.printf("RWAI_AIR_DECOY team=%d tick=%d%n", context.team().teamId, context.tick());
                return;
            }
            if (usesSquads() && context.tick() > 2400
                    && count(own, AiUnits.turretT1()) < 1
                    && distance(unit.posX, unit.posY, home.x, home.y) < turretBuilderDistance
                    && buildNear(context, unit, AiUnits.turretT1(), 100f)) return;
            if (!landEconomy && extractors < profile.expansion
                    && capturePool(context, unit, own, visible, army >= 2)) return;
            if (profile.mode == Mode.BOOM && context.tick() > 2000
                    && count(own, AiUnits.turretT1()) < Math.min(8, 2 + context.tick() / 3000)
                    && buildNear(context, unit, AiUnits.turretT1(), 130f)) return;
            if (airThreat && count(own, AiUnits.antiAirTurret()) < 2
                    && buildNear(context, unit, AiUnits.antiAirTurret(), 118f)) return;
            int desiredFactories = 1 + extractors / 2;
            boolean mixedCapacity = profile.mode == Mode.LAND_MECH_BALANCED && mechFactories > 0 && factories == 0
                    && extractors >= 1 && army >= 5 && !homeThreat;
            if ((groundFactories < desiredFactories || mixedCapacity
                    || groundFactories > 0 && factories == 0 && landSiege && army >= 6)
                    && context.credits() > 850 + profile.reserve
                    && buildNear(context, unit, UnitTypeEnum.landFactory, 140f)) return;
            if (profile.mode != Mode.GROUND_RUSH && profile.mode != Mode.DELAYED_AIR_RAID && profile.mode != Mode.AIR_FEINT
                    && (!landEconomy || airThreat) && airFactories == 0
                    && context.tick() > 3600 && context.credits() > 1900 + profile.reserve
                    && (fortified || extractors >= 3 || context.tick() > 10000)
                    && buildNear(context, unit, UnitTypeEnum.airFactory, 165f)) return;
            if (!landEconomy && usesSquads() && airFactories == 0 && context.tick() > 5000
                    && (fortified || !hasLandAccess(context, unit)) && context.credits() > 1050
                    && buildNear(context, unit, UnitTypeEnum.airFactory, 140f)) return;
            if (usesSquads() && extractors >= 2 && army >= 8
                    && count(own, AiUnits.fabricatorT1()) < 2 && context.credits() > 2600 + profile.reserve
                    && buildNear(context, unit, AiUnits.fabricatorT1(), 118f)) return;
        }

        // Limit one economic order per economy callback so costs reserved by
        // the command queue can't be spent a second time in this frame.
        if (mechFactories > 0 && queueMechs(context, own, visible, army, factories == 0)) return;
        for (OrderableUnit unit : own) {
            if (builders < Math.min(5, 1 + extractors / 2) && (army > 1 || builders == 0)
                    && queue(context, UnitTypeEnum.builder, unit)) return;
            if (unit.r() == UnitTypeEnum.landFactory) {
                if (combinedProduction == null && !landSiege && fortified && army >= profile.attackSize && context.credits() >= profile.siege
                        && queue(context, AiUnits.resolve("c_artillery", "artillery"), unit)) return;
                if (army >= 7 && context.credits() > 2400 + profile.reserve
                        && context.orders().tryUpgrade(unit, null)) {
                    economyOrders++;
                    return;
                }
                if (army >= 3 && context.credits() > 1000 + profile.reserve
                        && queue(context, UnitTypeEnum.heavyTank, unit)) return;
                if (queue(context, AiUnits.resolve("c_tank", "tank"), unit)) return;
            }
            if (unit.r() == UnitTypeEnum.airFactory && profile.mode != Mode.AIR_FEINT) {
                if (airReliefOrdered && !homeThreat) continue;
                if (airThreat && queue(context, AiUnits.heavyInterceptor(), unit)) return;
                if (queue(context, UnitTypeEnum.gunShip, unit)) return;
            }
        }
        if (!rushes() && context.credits() > 1400 + profile.reserve && army >= 2) {
            for (OrderableUnit unit : own) {
                if (isExtractor(unit) && context.orders().tryUpgrade(unit, null)) {
                    economyOrders++;
                    return;
                }
            }
        }
    }

    private boolean rushes() {
        return profile.mode == Mode.RUSH || profile.mode == Mode.GROUND_RUSH;
    }

    private boolean raidAirPhase(int tick) {
        return profile.mode == Mode.AIR_RAID || profile.mode == Mode.DELAYED_AIR_RAID && tick >= AIR_SWITCH_TICK;
    }

    private boolean usesSquads() {
        return profile.mode == Mode.COHESIVE || usesSiege();
    }

    private boolean usesSiege() {
        return profile.mode == Mode.SIEGE || profile.mode == Mode.SCREENED || improvesLandEconomy() || improvesLandSiege();
    }

    private boolean improvesLandEconomy() {
        return profile.mode == Mode.LAND_ECONOMY || profile.mode == Mode.LAND_ASSAULT
                || mustersLandForce() || usesSelectiveLandSiege();
    }

    private boolean improvesLandSiege() {
        return profile.mode == Mode.LAND_SIEGE || profile.mode == Mode.LAND_ASSAULT || usesSelectiveLandSiege();
    }

    private boolean mustersLandForce() {
        return profile.mode == Mode.LAND_MUSTER || profile.mode == Mode.LAND_BREAKTHROUGH;
    }

    private boolean usesSelectiveLandSiege() {
        return profile.mode == Mode.LAND_BATTERY || profile.mode == Mode.LAND_BREAKTHROUGH
                || guardedLand();
    }

    private boolean guardedLand() {
        return profile.mode == Mode.LAND_GUARDED || profile.mode == Mode.CRIMSON || playerMech() || routesOpening() || usesAirRelief()
                || usesMatchups() || preparesLand() || usesBarrage() || usesContactFire() || usesOutpost()
                || usesSpecialists() || usesRecon() || usesFlank() || usesLocalRally() || usesMechs()
                || profile.mode == Mode.LAND_FIELD_SERVICE || usesHoverScout()
                || profile.mode == Mode.LAND_MINESITE_DEFENSE || usesForwardClaim()
                || profile.mode == Mode.LAND_SUPPLY || usesAirCover() || focusesSiege() || combinedPlan() != null;
    }

    private boolean playerMech() {
        return profile.mode == Mode.LAND_PLAYER_MECH || profile.mode == Mode.LAND_PLAYER_MECH_ADVANCE;
    }

    private boolean navigatesLand() {
        return routesOpening() || usesMatchups() || preparesLand() || usesBarrage()
                || profile.mode == Mode.LAND_RELIEF_ROUTES || usesContactRoutes() || usesSpecialists() || usesRecon()
                || usesFlank() || usesLocalRally() || profile.mode == Mode.LAND_FIELD_SERVICE
                || usesHoverScout() || usesMechResponse()
                || usesMechReserve() || usesForwardClaim();
    }

    private boolean usesForwardClaim() {
        return profile.mode == Mode.LAND_FORWARD_CLAIM || profile.mode == Mode.LAND_CLAIM_ESCORT;
    }

    private boolean usesAirCover() {
        return profile.mode == Mode.LAND_HOVER_AA || profile.mode == Mode.LAND_HOVER_SCREEN
                || profile.mode == Mode.LAND_SITE_AA;
    }

    private boolean focusesSiege() {
        return profile.mode == Mode.LAND_SIEGE_FOCUS || screensSiege();
    }

    private boolean screensSiege() {
        return profile.mode == Mode.LAND_SIEGE_FOCUS_SCREEN || profile.mode == Mode.LAND_SIEGE_FOLLOW_THROUGH
                || profile.mode == Mode.LAND_SIEGE_ESCORT;
    }

    private CombinedArmsProduction.Plan combinedPlan() {
        return switch (profile.mode) {
            case LAND_COMBINED_GROUND -> CombinedArmsProduction.Plan.GROUND;
            case LAND_COMBINED_AIR -> CombinedArmsProduction.Plan.AIR;
            case LAND_COMBINED_DROP -> CombinedArmsProduction.Plan.DROP;
            case LAND_COMBINED_REACTIVE, LAND_COMBINED_SURVEY, LAND_COMBINED_REVISIT, LAND_COMBINED_CLEANUP,
                    LAND_COMBINED_FORT_TECH, LAND_COMBINED_BREACH, LAND_COMBINED_BREACH_LASER ->
                    CombinedArmsProduction.Plan.REACTIVE;
            default -> null;
        };
    }

    private boolean usesMechs() {
        return profile.mode == Mode.LAND_MECH_MIX || profile.mode == Mode.LAND_MECH_OPENING
                || usesMechResponse() || profile.mode == Mode.LAND_MECH_BALANCED
                || usesMechReserve();
    }

    private boolean usesMechResponse() {
        return profile.mode == Mode.LAND_MECH_RESPONSE || usesMechAssignment() || checksPendingSafety();
    }

    private boolean checksPendingSafety() {
        return profile.mode == Mode.LAND_MECH_SAFE_ORDER || profile.mode == Mode.LAND_MECH_GRID_ORDER
                || profile.mode == Mode.LAND_MECH_VALIDATED_ORDER;
    }

    private boolean usesMechAssignment() {
        return profile.mode == Mode.LAND_MECH_WORKER_WINDOW || profile.mode == Mode.LAND_MECH_WORKER_QUEUE;
    }

    private boolean usesMechReserve() {
        return profile.mode == Mode.LAND_MECH_RESERVE || observesAirFactory();
    }

    private boolean usesHoverScout() {
        return profile.mode == Mode.LAND_HOVER_SCOUT || profile.mode == Mode.LAND_RECON_COUNTER;
    }

    private boolean observesAirFactory() {
        return profile.mode == Mode.LAND_FACTORY_READ || profile.mode == Mode.LAND_RECON_COUNTER;
    }

    private boolean scoutedAirProduction(int tick) {
        return observesAirFactory() && lastEnemyAirFactory > 0
                && tick - lastEnemyAirFactory < 5700;
    }

    private boolean mechFollowup(AiContext context, List<BaseUnit> visible, int mines, int army, UnitType factory) {
        if (!usesMechReserve() && context.credits() < factory.c() + 300) return false;
        if (usesMechResponse() || usesMechReserve()) {
            int tick = context.tick();
            boolean military = firstMobileContact > 0 && firstMobileContact <= 14400
                    && visible.stream().filter(enemy -> enemy.canAttack() && !enemy.r().isBuildingUnit())
                    .limit(3).count() == 3;
            return tick >= 6000 && tick <= 24000 && army >= 4 && mines >= 1
                    && (military || scoutedAirProduction(tick));
        }
        return context.tick() >= 7200 && mines >= 2 && army >= 6
                && visible.stream().filter(enemy -> enemy.canAttack() && !enemy.r().isBuildingUnit())
                        .limit(5).count() == 5;
    }

    private boolean reserveMechBudget(AiContext context, List<OrderableUnit> own, List<BaseUnit> visible,
                                      int army, UnitType factory) {
        int tick = context.tick();
        double credits = context.credits();
        if (army < 6 || credits < factory.c() * 0.50 || credits >= factory.c()) return false;
        boolean readyBuilder = own.stream().anyMatch(unit -> unit.r().l()
                && unit.canExecuteMovementCommands() && unit.getCurrentWaypoint() == null
                && distance(unit.posX, unit.posY, home.x, home.y) <= 510f
                && unit.findActionForUnitType(factory, true) != null);
        if (!readyBuilder) return false;
        List<OrderableUnit> defenders = own.stream().filter(TrainingStrategy::combat)
                .filter(unit -> unit.getMovementType() == UnitMovementType.LAND
                        && unit.currentHealth >= 0.55f * unit.maxHealth).toList();
        if (defenders.size() < 5 || underStrongOpeningPressure(own, defenders, visible)) {
            mechReserveUntil = 0;
            return false;
        }
        if (!mechReserveAttempted) {
            mechReserveAttempted = true;
            mechReserveUntil = tick + 1800;
            System.out.printf("RWAI_MECH_RESERVE team=%d tick=%d%n", context.team().teamId, tick);
        }
        return tick < mechReserveUntil;
    }

    private boolean defendMinesite(AiContext context, List<OrderableUnit> own, List<BaseUnit> visible) {
        UnitType gun = AiUnits.turretT1();
        UnitType aa = AiUnits.antiAirTurret();
        List<OrderableUnit> attackers = visible.stream().filter(OrderableUnit.class::isInstance)
                .map(OrderableUnit.class::cast).filter(enemy -> !enemy.r().isBuildingUnit() && enemy.canAttack())
                .toList();
        if (attackers.isEmpty() || own.stream().filter(unit -> unit.r() == gun || unit.r() == aa).count() >= 3) {
            return false;
        }
        for (OrderableUnit mine : own) {
            if (!isExtractor(mine) || mine.buildProgress < 1f
                    || distance(mine.posX, mine.posY, home.x, home.y) < 225f) continue;
            List<OrderableUnit> threats = attackers.stream().filter(enemy -> CombatMatchup.canFight(enemy, mine)
                    && distance(mine.posX, mine.posY, enemy.posX, enemy.posY) < enemy.getEngagementRange(mine) + 285f)
                    .toList();
            long air = threats.stream().filter(unit -> unit.getMovementType() == UnitMovementType.AIR).count();
            UnitType response = air > 0 ? aa : threats.size() >= 2 ? gun : null;
            if (response == null || context.credits() < response.c() + 220
                    || own.stream().anyMatch(existing -> {
                        if (existing.r() == response
                                && distance(existing.posX, existing.posY, mine.posX, mine.posY) < 230f) return true;
                        var order = existing.getCurrentWaypoint();
                        return order != null && order.getCommandType() == UnitCommandType.build
                                && order.getBuildUnitType() == response
                                && distance(order.getTargetX(), order.getTargetY(), mine.posX, mine.posY) < 230f;
                    })) continue;
            for (OrderableUnit builder : own) {
                if (!builder.r().l() || !builder.canExecuteMovementCommands() || builder.getCurrentWaypoint() != null
                        || distance(builder.posX, builder.posY, mine.posX, mine.posY) > 330f) continue;
                double inward = Math.atan2(home.y - mine.posY, home.x - mine.posX);
                for (int slot = 0; slot < 6; slot++) {
                    double angle = inward + slot * Math.PI / 3;
                    float x = mine.posX + 113f * (float) Math.cos(angle);
                    float y = mine.posY + 113f * (float) Math.sin(angle);
                    if (!context.canReach(builder, x, y)
                            || threats.stream().anyMatch(enemy -> distance(x, y, enemy.posX, enemy.posY) < enemy.m() + 35f)) {
                        continue;
                    }
                    if (context.orders().tryBuildBuilding(response, x, y, builder)) {
                        economyOrders++;
                        System.out.printf("RWAI_MINE_DEFENSE team=%d tick=%d unit=%s%n",
                                context.team().teamId, context.tick(), response.v());
                        return true;
                    }
                }
            }
        }
        return false;
    }

    private boolean queueMechs(AiContext context, List<OrderableUnit> own, List<BaseUnit> visible,
                               int army, boolean primaryFactory) {
        UnitType gun = AiUnits.mechGun();
        UnitType airGuard = AiUnits.mechMissile();
        long enemyAir = visible.stream().filter(enemy -> enemy.getMovementType() == UnitMovementType.AIR
                && enemy.canAttack()).limit(4).count();
        int missileCount = count(own, airGuard);
        int gunCount = count(own, gun);
        for (OrderableUnit factory : own) {
            if (factory.r() != AiUnits.mechFactory() && factory.r() != AiUnits.mechFactoryT2()) continue;
            if ((enemyAir > 0 || scoutedAirProduction(context.tick()))
                    && missileCount < (enemyAir > 2 ? 2 : 1) && queue(context, airGuard, factory)) {
                System.out.printf("RWAI_MECH_COUNTER team=%d tick=%d air=%d%n",
                        context.team().teamId, context.tick(), enemyAir);
                return true;
            }
            if ((primaryFactory || gunCount < 2 + army / 3) && queue(context, gun, factory)) {
                System.out.printf("RWAI_MECH_GUN team=%d tick=%d%n", context.team().teamId, context.tick());
                return true;
            }
        }
        return false;
    }

    private boolean usesLocalRally() {
        return profile.mode == Mode.LAND_LOCAL_RALLY || profile.mode == Mode.LAND_COVERED_RALLY
                || profile.mode == Mode.LAND_COVERED_REJOIN;
    }

    private boolean usesRecon() {
        return profile.mode == Mode.LAND_RECON || profile.mode == Mode.LAND_RECON_FOLLOW
                || profile.mode == Mode.LAND_RECON_FLANK;
    }

    private boolean usesFlank() {
        return profile.mode == Mode.LAND_FLANK || profile.mode == Mode.LAND_RECON_FLANK;
    }

    private boolean usesContactFire() {
        return profile.mode == Mode.LAND_CONTACT_FIRE || usesContactRoutes();
    }

    private boolean usesContactRoutes() {
        return profile.mode == Mode.LAND_CONTACT_ROUTES || profile.mode == Mode.LAND_OUTPOST_SCREEN
                || profile.mode == Mode.LAND_SPECIALIST_SCREEN;
    }

    private boolean usesOutpost() {
        return profile.mode == Mode.LAND_OUTPOST || profile.mode == Mode.LAND_OUTPOST_SCREEN;
    }

    private boolean usesSpecialists() {
        return profile.mode == Mode.LAND_SPECIALIST || profile.mode == Mode.LAND_SPECIALIST_SCREEN
                || boundedSpecialists();
    }

    private boolean boundedSpecialists() {
        return profile.mode == Mode.LAND_SPECIALIST_WINDOW || profile.mode == Mode.LAND_SPECIALIST_SURGE;
    }

    private static UnitType heavyArtillery() {
        return AiUnits.resolve("heavyArtillery");
    }

    private boolean isBatteryUnit(OrderableUnit unit, UnitType artillery) {
        return unit.r() == artillery || usesSpecialists() && unit.r() == heavyArtillery();
    }

    private boolean contactFireActive(int tick) {
        return usesContactFire() && firstMobileContact > 0 && firstMobileContact <= 21600
                && tick >= 6000 && tick - firstMobileContact >= 360 && tick >= peaceTicks;
    }

    private boolean routesOpening() {
        return profile.mode == Mode.LAND_NAVIGATOR || profile.mode == Mode.LAND_PRESSURE;
    }

    private boolean usesAirRelief() {
        return profile.mode == Mode.LAND_RELIEF || profile.mode == Mode.LAND_RELIEF_ROUTES
                || profile.mode == Mode.LAND_COMBINED;
    }

    private boolean usesMatchups() {
        return profile.mode == Mode.LAND_COMBINED || profile.mode == Mode.LAND_STANDOFF;
    }

    private boolean usesBarrage() {
        return profile.mode == Mode.LAND_BARRAGE || profile.mode == Mode.LAND_BREACH;
    }

    private boolean barrageStage(int tick) {
        return usesBarrage() && earlyEngagement(tick) && tick >= 30000 && firstFortifiedTick > 0
                && tick - firstFortifiedTick >= 6000 && tick - lastFortifiedTick < 7200;
    }

    private boolean preparesLand() {
        return profile.mode == Mode.LAND_PREPARED || profile.mode == Mode.LAND_RESERVE
                || profile.mode == Mode.LAND_COVER || needsLocalSupply();
    }

    private boolean needsLocalSupply() {
        return profile.mode == Mode.LAND_LOGISTICS || profile.mode == Mode.LAND_BUILDUP || usesArmor();
    }

    private boolean usesArmor() {
        return profile.mode == Mode.LAND_ARMOR || adaptsReserve();
    }

    private boolean adaptsReserve() {
        return profile.mode == Mode.LAND_COUNTERGUARD || profile.mode == Mode.LAND_ROLE_RESPONSE;
    }

    private boolean needsAirRelief(int tick) {
        return earlyEngagement(tick) && tick >= 21600 && firstFortifiedTick > 0
                && tick - firstFortifiedTick >= 2400 && tick - lastFortifiedTick < 7200;
    }

    private boolean knownAirDefense(int tick) {
        return lastAirDefenseTick > 0 && tick - lastAirDefenseTick < 7200;
    }

    private boolean earlyEngagement(int tick) {
        // An opening fight can disperse a force before its first assault. A
        // later first encounter already has the normal prepared assault plan.
        return firstMobileContact > 0 && firstMobileContact <= 21600
                && tick >= OPENING_DEFENSE_TICKS && tick - firstMobileContact >= 1800;
    }

    private boolean hasLandSiegeTarget(int tick) {
        boolean sustained = (routesOpening() || profile.mode == Mode.LAND_SUPPLY) && earlyEngagement(tick);
        int memory = sustained || usesMatchups() && needsAirRelief(tick) || barrageStage(tick) ? 7200 : 3600;
        return !usesSelectiveLandSiege() || lastFortifiedTick > 0 && tick - lastFortifiedTick < memory;
    }

    private static boolean isLandDefense(BaseUnit unit) {
        return unit.r().isBuildingUnit() && unit.r() != UnitTypeEnum.commandCenter && unit.canAttack()
                && unit instanceof OrderableUnit defense && defense.canAttackSurfaceUnits();
    }

    private void islandEconomy(AiContext context, List<OrderableUnit> own, List<BaseUnit> visible, int mines) {
        int factories = count(own, UnitTypeEnum.airFactory);
        int air = (int) own.stream().filter(unit -> combat(unit) && unit.getMovementType() == UnitMovementType.AIR).count();
        int builders = count(own, UnitTypeEnum.builder);
        if (builders == 0) {
            for (OrderableUnit unit : own) if (queue(context, UnitTypeEnum.builder, unit)) return;
        }
        for (OrderableUnit builder : own) {
            if (!builder.r().l() || !builder.canExecuteMovementCommands() || builder.getCurrentWaypoint() != null) {
                continue;
            }
            if (factories == 0 && buildNear(context, builder, UnitTypeEnum.airFactory, 88f)) return;
            if (mines < 2 && capturePool(context, builder, own, visible, true)) return;
            int secondFactoryArmy = profile.mode == Mode.SCREENED ? 10 : 6;
            if (factories < 2 && air >= secondFactoryArmy && mines >= 1 && context.credits() >= 1350
                    && buildNear(context, builder, UnitTypeEnum.airFactory, 110f)) return;
        }
        boolean rivalAir = visible.stream().anyMatch(unit -> unit.getMovementType() == UnitMovementType.AIR);
        if (profile.mode == Mode.SCREENED && factories > 0
                && airDefenseEconomy(context, own, visible, rivalAir, air)) return;
        boolean defended = visible.stream().anyMatch(TrainingStrategy::canHitAir);
        for (OrderableUnit factory : own) {
            if (factory.r() != UnitTypeEnum.airFactory || !idleFactory(factory)) continue;
            boolean upgrade = defended || profile.mode == Mode.SIEGE && hasScoutedStructure();
            if (air >= 5 && context.tick() >= 7200 && upgrade
                    && factory.getUpgradeLevel() == 1) {
                if (context.orders().tryUpgrade(factory, null)) {
                    economyOrders++;
                    return;
                }
                if (context.credits() < 1500) return;
            }
            if (rivalAir && queue(context, AiUnits.heavyInterceptor(), factory)) return;
            if ((rivalAir || (profile.mode == Mode.SIEGE && air > 0 && air % 4 == 0))
                    && queue(context, AiUnits.helicopter(), factory)) return;
            if (queue(context, UnitTypeEnum.gunShip, factory)) return;
            if (queue(context, AiUnits.resolve(AiUnits.LIGHT_GUNSHIP), factory)) return;
        }
    }

    private boolean airDefenseEconomy(AiContext context, List<OrderableUnit> own, List<BaseUnit> visible,
                                      boolean rivalAir, int air) {
        int tick = context.tick();
        if (rivalAir) lastEnemyAir = tick;
        boolean hostileAir = remembersAirThreat(tick);
        boolean homeThreat = visible.stream().anyMatch(enemy ->
                enemy.canAttack() && distance(enemy.posX, enemy.posY, home.x, home.y) < 650f);
        UnitType antiAir = AiUnits.antiAirTurret();
        if (hostileAir && antiAir != null && count(own, antiAir) < (homeThreat ? 2 : 1)) {
            for (OrderableUnit builder : own) {
                if (!builder.r().l() || !builder.canExecuteMovementCommands() || builder.getCurrentWaypoint() != null
                        || distance(builder.posX, builder.posY, home.x, home.y) > 210f) continue;
                if (buildNear(context, builder, antiAir, 76f)) return true;
                if (homeThreat && context.credits() < antiAir.c()) return true;
            }
        }
        UnitType turret = AiUnits.turretT1();
        if (homeThreat && turret != null && count(own, turret) < 1
                && visible.stream().anyMatch(enemy -> enemy.canAttack() && enemy.getMovementType() != UnitMovementType.AIR
                        && distance(enemy.posX, enemy.posY, home.x, home.y) < 430f)) {
            for (OrderableUnit builder : own) {
                if (builder.r().l() && builder.canExecuteMovementCommands() && builder.getCurrentWaypoint() == null
                        && distance(builder.posX, builder.posY, home.x, home.y) < 210f
                        && buildNear(context, builder, turret, 88f)) return true;
            }
        }

        UnitType interceptor = AiUnits.resolve("c_interceptor", "interceptor");
        int guards = count(own, interceptor) + count(own, AiUnits.heavyInterceptor()) + count(own, AiUnits.helicopter());
        int needed = hostileAir ? (homeThreat ? 5 : 3) : (tick >= 3600 && air >= 2 ? 1 : 0);
        if (interceptor != null && guards < needed) {
            for (OrderableUnit factory : own) {
                if (factory.r() != UnitTypeEnum.airFactory || !idleFactory(factory)) continue;
                if (queue(context, interceptor, factory)) return true;
                // Do not spend the same income on a cheaper ground-only craft.
                if (context.credits() < interceptor.c()) return true;
            }
        }
        if (!homeThreat && (air >= 5 || hostileAir && guards >= 2) && tick > 7200) {
            UnitType basic = AiUnits.extractorT1();
            UnitType upgraded = AiUnits.extractorT2();
            for (OrderableUnit extractor : own) {
                if (extractor.r() != basic || !idleFactory(extractor) || upgraded == null) continue;
                if (context.orders().tryUpgrade(extractor, upgraded)) {
                    economyOrders++;
                    return true;
                }
                if (context.credits() < 1200 && guards >= needed) return true;
            }
        }
        return false;
    }

    private boolean remembersAirThreat(int tick) {
        return lastEnemyAir > 0 && tick - lastEnemyAir < 14400;
    }

    private boolean hasScoutedStructure() {
        return contacts.values().stream().anyMatch(Contact::structure);
    }

    private boolean specialistEconomy(AiContext context, List<OrderableUnit> own, List<BaseUnit> visible,
                                       int army) {
        int tick = context.tick();
        int earliest = profile.mode == Mode.LAND_SPECIALIST_SURGE ? 12600 : 16800;
        if (tick < earliest || !earlyEngagement(tick)) return false;
        boolean airPressure = visible.stream().filter(enemy -> enemy.getMovementType() == UnitMovementType.AIR
                && enemy.canAttack()).limit(2).count() == 2;
        boolean activeFort = firstFortifiedTick > 0 && tick - firstFortifiedTick >= 2400
                && tick - lastFortifiedTick < 4800;
        if (!airPressure && !activeFort) return false;
        UnitType specialist = airPressure ? AiUnits.resolve("missileTank") : heavyArtillery();
        if (specialist == null || count(own, specialist) >= (airPressure || boundedSpecialists() ? 1 : 2)) {
            return false;
        }
        if (boundedSpecialists()) {
            List<OrderableUnit> line = own.stream().filter(TrainingStrategy::combat)
                    .filter(u -> u.getMovementType() == UnitMovementType.LAND
                            && u.currentHealth >= 0.45f * u.maxHealth).toList();
            if (line.size() < 7 || underStrongOpeningPressure(own, line, visible)) {
                specialistReserveUntil = 0;
                specialistRetryAt = tick + 1800;
                return false;
            }
            if (!airPressure && tick >= 57600) return false;
        }
        List<OrderableUnit> factories = own.stream().filter(unit -> unit.r() == UnitTypeEnum.landFactory
                && idleFactory(unit)).toList();
        for (OrderableUnit factory : factories) {
            if (factory.getUnitAction(specialist) == null || factory.getUpgradeLevel() <= 1) continue;
            if (queue(context, specialist, factory)) {
                specialistReserveUntil = 0;
                System.out.printf("RWAI_SPECIALIST team=%d tick=%d unit=%s%n",
                        context.team().teamId, tick, specialist.v());
                return true;
            }
            if (reserveSpecialistFunds(context, specialist.c(), army)) return true;
        }
        if (army < 8 || own.stream().anyMatch(factory ->
                factory.r() == UnitTypeEnum.landFactory && factory.getUpgradeLevel() > 1)) return false;
        for (OrderableUnit factory : factories) {
            if (boundedSpecialists() && (tick >= 39600 || army < 9)) continue;
            if (context.orders().tryUpgrade(factory, null)) {
                specialistReserveUntil = 0;
                economyOrders++;
                System.out.printf("RWAI_SPECIALIST_UPGRADE team=%d tick=%d%n", context.team().teamId, tick);
                return true;
            }
            int cost = boundedSpecialists() ? UnitTypeEnum.landFactory.getUpgradeCost(2) : 2000;
            if (reserveSpecialistFunds(context, cost, army)) return true;
        }
        return false;
    }

    private boolean reserveSpecialistFunds(AiContext context, int price, int army) {
        double credits = context.credits();
        if (army < 9 || credits >= price) return false;
        if (!boundedSpecialists()) return true;
        int tick = context.tick();
        if (tick < specialistRetryAt || credits < price * 0.46) return false;
        if (specialistReserveUntil == 0) specialistReserveUntil = tick + 2100;
        if (tick < specialistReserveUntil) return true;
        specialistReserveUntil = 0;
        specialistRetryAt = tick + 2100;
        return false;
    }

    private boolean outpostEconomy(AiContext context, List<OrderableUnit> own, List<BaseUnit> visible) {
        int tick = context.tick();
        if (!earlyEngagement(tick) || tick < 21600 || firstFortifiedTick == 0
                || tick - firstFortifiedTick < 2400 || tick < outpostRetryAt) return false;
        UnitType turret = AiUnits.turretT1();
        UnitType cannon = AiUnits.resolve("c_turret_t1_artillery", "turret_artillery");
        if (turret == null || cannon == null || outpostUpgraded) return false;
        if (outpost != null) {
            OrderableUnit base = own.stream().filter(u -> u.r() == turret
                    && distance(u.posX, u.posY, outpost.x, outpost.y) < 55f).findFirst().orElse(null);
            if (base != null) {
                if (!idleFactory(base)) return false;
                if (context.orders().tryUpgrade(base, cannon)) {
                    outpostUpgraded = true;
                    economyOrders++;
                    System.out.printf("RWAI_OUTPOST_UPGRADE team=%d tick=%d%n", context.team().teamId, tick);
                    return true;
                }
                if (outpostUpgradeFrom == 0) outpostUpgradeFrom = tick;
                return tick - outpostUpgradeFrom < 3000 && context.credits() < Math.max(0, cannon.c() - turret.c());
            }
            if (tick - outpostOrderedAt < 2200) return false;
            outpost = null;
            outpostRetryAt = tick + 1800;
            return false;
        }
        if (tick - lastFortifiedTick > 3600 || context.credits() < turret.c()) return false;
        List<OrderableUnit> defenders = visible.stream().filter(OrderableUnit.class::isInstance)
                .map(OrderableUnit.class::cast).filter(OrderableUnit::canAttack)
                .filter(OrderableUnit::canAttackSurfaceUnits).toList();
        List<OrderableUnit> builders = own.stream().filter(builder -> builder.r().l()
                && builder.canExecuteMovementCommands() && builder.getCurrentWaypoint() == null).toList();
        List<OrderableUnit> escorts = own.stream().filter(TrainingStrategy::combat)
                .filter(u -> u.getMovementType() == UnitMovementType.LAND).toList();
        if (builders.isEmpty() || escorts.size() < 5) return false;

        for (OrderableUnit fort : defenders) {
            if (!isLandDefense(fort)) continue;
            double direction = Math.atan2(home.y - fort.posY, home.x - fort.posX);
            for (int slot = 0; slot < 9; slot++) {
                double angle = direction + (slot / 2 + 1) * Math.PI / 12 * (slot % 2 == 0 ? 1 : -1);
                PointF point = new PointF(fort.posX + 321f * (float) Math.cos(angle),
                        fort.posY + 321f * (float) Math.sin(angle));
                if (distance(point.x, point.y, home.x, home.y) < 440f
                        || escorts.stream().filter(u -> distance(u.posX, u.posY, point.x, point.y) < 315f
                        && context.canReach(u, point.x, point.y)).limit(3).count() < 3) continue;
                if (defenders.stream().anyMatch(enemy -> distance(enemy.posX, enemy.posY, point.x, point.y)
                        < enemy.m() + (enemy.r().isBuildingUnit() ? 24f : 90f))) continue;
                for (OrderableUnit builder : builders) {
                    if (distance(builder.posX, builder.posY, point.x, point.y) > 980f
                            || !context.canReach(builder, point.x, point.y)) continue;
                    if (context.orders().tryBuildBuilding(turret, point.x, point.y, builder)) {
                        outpost = point;
                        outpostOrderedAt = tick;
                        outpostUpgradeFrom = 0;
                        economyOrders++;
                        System.out.printf("RWAI_OUTPOST team=%d tick=%d x=%.0f y=%.0f%n",
                                context.team().teamId, tick, point.x, point.y);
                        return true;
                    }
                }
            }
        }
        return false;
    }

    private boolean armouredProduction(AiContext context, List<OrderableUnit> own, int mines, int army) {
        if (mines < 2 || army < 7 || context.tick() < 7200 || firstMobileContact == 0 || firstMobileContact > 21600) {
            return false;
        }
        UnitType heavy = UnitTypeEnum.heavyTank;
        int heavies = count(own, heavy);
        for (OrderableUnit factory : own) {
            if (factory.r() != UnitTypeEnum.landFactory || !idleFactory(factory)) continue;
            if (!armorInvestment && factory.getUpgradeLevel() == 1) {
                if (context.orders().tryUpgrade(factory, null)) {
                    armorInvestment = true;
                    economyOrders++;
                    return true;
                }
                if (context.credits() < 2100 && context.tick() < 25200) return true;
            }
            if (factory.getUpgradeLevel() > 1 && heavies < Math.min(6, 2 + army / 4)
                    && factory.getUnitAction(heavy) != null && queue(context, heavy, factory)) return true;
        }
        return false;
    }

    private boolean airReliefEconomy(AiContext context, List<OrderableUnit> own, int extractors,
                                    int landFactories, int army, int airFactories, boolean rivalAir) {
        UnitType airFactory = UnitTypeEnum.airFactory;
        if (airFactories == 0) {
            if (extractors < 2 || landFactories == 0 || army < 5 || knownAirDefense(context.tick())) return false;
            for (OrderableUnit builder : own) {
                if (!builder.r().l() || !builder.canExecuteMovementCommands()
                        || distance(builder.posX, builder.posY, home.x, home.y) > 610f) continue;
                var order = builder.getCurrentWaypoint();
                if (order != null) {
                    if (order.getCommandType() == UnitCommandType.build && order.getBuildUnitType() == airFactory
                            && context.credits() < airFactory.c() + profile.reserve) return true;
                    continue;
                }
                if (context.credits() < airFactory.c()) return true;
                if (buildNear(context, builder, airFactory, 112f)) {
                    airReliefOrdered = true;
                    System.out.printf("RWAI_RELIEF team=%d tick=%d%n", context.team().teamId, context.tick());
                    return true;
                }
            }
            return false;
        }
        var wing = own.stream().filter(TrainingStrategy::combat)
                .filter(unit -> unit.getMovementType() == UnitMovementType.AIR).toList();
        int aircraft = wing.size();
        if (army - aircraft < 4) return false;
        boolean screenedAir = knownAirDefense(context.tick());
        for (OrderableUnit factory : own) {
            if (factory.r() != airFactory || !idleFactory(factory)) continue;
            if (rivalAir && wing.stream().filter(OrderableUnit::canAttackFlyingUnits).count() < 2
                    && queue(context, AiUnits.resolve("c_interceptor", "interceptor"), factory)) return true;
            if (aircraft >= (screenedAir ? 3 : 9)) continue;
            if (aircraft >= 4 && queue(context, UnitTypeEnum.gunShip, factory)) return true;
            if (queue(context, AiUnits.resolve(AiUnits.LIGHT_GUNSHIP), factory)) return true;
        }
        return false;
    }

    private boolean landExpansion(AiContext context, List<OrderableUnit> own, List<BaseUnit> visible,
                                  int extractors, int army) {
        UnitType extractor = AiUnits.extractorT1();
        if (extractor == null) return false;
        // Build commands spend their credits when the builder reaches the site.
        // Leave enough in the bank for the foundation while the builder travels.
        boolean pending = own.stream().anyMatch(unit -> {
            var waypoint = unit.getCurrentWaypoint();
            return waypoint != null && waypoint.getCommandType() == UnitCommandType.build
                    && waypoint.getBuildUnitType() == extractor;
        });
        if (pending) return extractors < 2 || context.credits() < extractor.c() + profile.reserve;

        float expansionRadius = army >= 7 ? 1160f : army >= 3 ? 835f : 440f;
        int desiredMines = Math.min(profile.expansion, army >= 7 ? 4 : army >= 3 ? 3 : 1);
        // Keep the first income source, then field its screen before adding more mines.
        if (guardedLand() && context.tick() < OPENING_DEFENSE_TICKS
                && army < profile.attackSize + 2) {
            desiredMines = Math.min(desiredMines, 1);
        }
        if (extractors < desiredMines) {
            List<PointF> sites = pools.stream()
                    .filter(pool -> distance(pool.x, pool.y, home.x, home.y) <= expansionRadius)
                    .filter(pool -> own.stream().noneMatch(unit -> isExtractor(unit) && atPool(unit, pool)))
                    .filter(pool -> visible.stream().noneMatch(enemy ->
                            distance(pool.x, pool.y, enemy.posX, enemy.posY) < (enemy.canAttack() ? 315f : 100f)))
                    .filter(pool -> context.canPlaceBuilding(extractor, pool.x, pool.y))
                    .sorted(Comparator.comparingDouble(pool -> distance(pool.x, pool.y, home.x, home.y)))
                    .toList();
            for (OrderableUnit builder : own) {
                if (!builder.r().l() || !builder.canExecuteMovementCommands() || builder.getCurrentWaypoint() != null
                        || builder.findActionForUnitType(extractor, true) == null) continue;
                for (PointF site : sites) {
                    float reach = Math.min(54f, builder.f(extractor) * 0.8f);
                    if (!LandNavigation.reachesNear(context, builder, site, reach)) continue;
                    if (context.credits() < extractor.c()) return extractors == 0 || army >= 5;
                    if (context.orders().tryBuildBuilding(extractor, site.x, site.y, builder)) {
                        economyOrders++;
                        return true;
                    }
                }
            }
        }

        if (army >= 5 && context.tick() >= 5400) {
            UnitType upgraded = AiUnits.extractorT2();
            for (OrderableUnit mine : own) {
                if (mine.r() == extractor && upgraded != null && idleFactory(mine)
                        && distance(mine.posX, mine.posY, home.x, home.y) < 840f
                        && context.orders().tryUpgrade(mine, upgraded)) {
                    economyOrders++;
                    return true;
                }
            }
        }
        return false;
    }

    private boolean supplyLandArtillery(AiContext context, List<OrderableUnit> own, int army, boolean homeThreat) {
        if (context.tick() < 7200 || army < 5 || homeThreat && army < 10) return false;
        if (context.tick() < 13200 && context.tick() >= peaceTicks && !hasScoutedStructure()) return false;
        UnitType artillery = AiUnits.resolve("c_artillery", "artillery");
        if (artillery == null) return false;
        int heavyGuns = usesSpecialists() ? count(own, heavyArtillery()) : 0;
        int guns = count(own, artillery) + 2 * heavyGuns;
        int escorts = army - guns + heavyGuns;
        boolean sustain = !homeThreat && ((profile.mode == Mode.LAND_PRESSURE || profile.mode == Mode.LAND_SUPPLY)
                && earlyEngagement(context.tick()) || usesMatchups() && needsAirRelief(context.tick()));
        boolean barrage = !homeThreat && barrageStage(context.tick());
        int minimumEscort = sustain || barrage ? 4 : 5;
        int needed = sustain ? Math.min(5, 2 + (escorts - 4) / 4) : Math.min(5, 1 + (escorts - 5) / 4);
        if (barrage) needed = Math.min(6, 3 + escorts / 3);
        if (escorts < minimumEscort || guns >= needed) return false;
        for (OrderableUnit factory : own) {
            if (factory.r() != UnitTypeEnum.landFactory || !idleFactory(factory)
                    || factory.getUnitAction(artillery) == null) continue;
            if (queue(context, artillery, factory)) return true;
            if (context.credits() < artillery.c()) return true;
        }
        return false;
    }

    private boolean siegeSupply(AiContext context, List<OrderableUnit> own, List<BaseUnit> visible,
                                int army, boolean fortified) {
        boolean threatened = visible.stream().anyMatch(enemy ->
                enemy.canAttack() && distance(enemy.posX, enemy.posY, home.x, home.y) < 290);
        if (threatened && army < 3) return false;
        UnitType artillery = AiUnits.resolve("c_artillery", "artillery");
        int shells = count(own, artillery);
        boolean ready = army >= 3 || context.tick() >= peaceTicks && context.tick() > 12000;
        for (OrderableUnit factory : own) {
            if (factory.r() != UnitTypeEnum.landFactory || !idleFactory(factory) || artillery == null || !ready) {
                continue;
            }
            int required = (fortified ? 3 : 1) + army / 7;
            if (shells < Math.min(7, required) && (!threatened || army >= 5)) {
                if (queue(context, artillery, factory)) return true;
                if (context.credits() < Math.max(profile.siege, artillery.c())) return true;
            }
        }
        if (army >= 4 && !threatened && context.tick() > 10000) {
            UnitType fabricator = AiUnits.fabricatorT1();
            if (fabricator != null && count(own, fabricator) < 1) {
                for (OrderableUnit builder : own) {
                    if (!builder.r().l() || !builder.canExecuteMovementCommands()
                            || builder.getCurrentWaypoint() != null) continue;
                    if (buildNear(context, builder, fabricator, 106f)) return true;
                    if (context.credits() < fabricator.c() && army >= 6) return true;
                }
            }
        }
        if (!fortified) return false;
        for (OrderableUnit factory : own) {
            if (factory.r() == UnitTypeEnum.airFactory && idleFactory(factory)
                    && queue(context, AiUnits.resolve(AiUnits.LIGHT_GUNSHIP), factory)) return true;
        }
        return false;
    }

    private static boolean idleFactory(OrderableUnit unit) {
        return unit instanceof FactoryQueueInterface queue && queue.dy() && unit.buildProgress >= 1f;
    }

    @Override
    public void onTactics(AiContext context, float elapsedFrames) {
        if (crimson != null) return;
        List<OrderableUnit> own = context.ownUnits();
        List<OrderableUnit> army = own.stream().filter(TrainingStrategy::combat).toList();
        List<BaseUnit> visible = context.visibleEnemies();
        if (mechPlaybook != null && context.tick() >= peaceTicks) {
            mechPlaybook.tactics(context, own, army, visible);
            return;
        }
        if (landSurvey != null) landSurvey.observe(context, visible);
        int tick = context.tick();
        if (observesAirFactory() && visible.stream().anyMatch(enemy ->
                enemy.r() == UnitTypeEnum.airFactory && enemy.buildProgress > 0.5f)) {
            if (lastEnemyAirFactory == 0) {
                System.out.printf("RWAI_AIR_FACTORY_SEEN team=%d tick=%d%n", context.team().teamId, tick);
            }
            lastEnemyAirFactory = tick;
        }
        if ((navigation != null || usesAirRelief() || usesContactFire() || usesOutpost()
                || profile.mode == Mode.LAND_SUPPLY)
                && (firstMobileContact == 0 || adaptsReserve())
                && visible.stream().anyMatch(enemy -> enemy.canAttack() && !enemy.r().isBuildingUnit())) {
            if (firstMobileContact == 0) firstMobileContact = tick;
            lastMobileThreat = tick;
        }
        if (adaptsReserve() && reserveSupplied && tick < 28800
                && !launchedLandAttack && !openingAborted) {
            monitorReserve(context, own, army, visible, tick);
        }
        if (!visible.isEmpty()) {
            sightings++;
            lastEnemySight = tick;
            if (profile.mode == Mode.SCREENED
                    && visible.stream().anyMatch(unit -> unit.getMovementType() == UnitMovementType.AIR
                            && unit instanceof OrderableUnit aircraft && aircraft.canAttackFlyingUnits())) {
                lastEnemyAir = tick;
            }
        }
        if (usesSelectiveLandSiege() && !islandOpening
                && visible.stream().filter(TrainingStrategy::isLandDefense).limit(2).count() == 2) {
            if (firstFortifiedTick == 0) firstFortifiedTick = tick;
            lastFortifiedTick = tick;
        }
        if (usesAirRelief() && visible.stream().anyMatch(TrainingStrategy::isAirCounter)) lastAirDefenseTick = tick;
        if (tick >= reportAt) {
            reportAt += 3600;
            System.out.printf("RWAI_TEAM tick=%d team=%d units=%d fighters=%d mines=%d visible=%d observed=%d orders=%d%n",
                    tick, context.team().teamId, own.size(), army.size(), countExtractors(own),
                    visible.size(), sightings, combatOrders);
            if (navigation != null && loggedRouting) {
                System.out.printf("RWAI_ROUTE tick=%d team=%d detours=%d%n", tick, context.team().teamId, navigation.detours());
            }
            if (contactInterceptions > 0) {
                System.out.printf("RWAI_CONTACT_FIRE tick=%d team=%d retargets=%d%n",
                        tick, context.team().teamId, contactInterceptions);
            }
            if (reconCoverOrders > 0 || contactFollowOrders > 0) {
                System.out.printf("RWAI_RECON tick=%d team=%d cover=%d follow=%d%n", tick,
                        context.team().teamId, reconCoverOrders, contactFollowOrders);
            }
        }
        if (army.isEmpty()) return;
        for (BaseUnit enemy : visible) {
            contacts.put(enemy.objectId, new Contact(enemy.posX, enemy.posY, tick, enemy.r().isBuildingUnit()));
        }
        contacts.values().removeIf(contact -> tick - contact.tick() > (contact.structure() ? 3600 : 720));
        for (int index = 0; index < landmarks.size(); index++) {
            PointF pool = landmarks.get(index);
            if (army.stream().anyMatch(unit -> distance(unit.posX, unit.posY, pool.x, pool.y) < EXPLORED_RADIUS)) {
                explored.put(index, tick);
            }
        }
        if (raidAirPhase(tick) && tick >= peaceTicks) {
            directSiege(context, army, visible, tick);
            return;
        }
        if (usesSiege() && tick >= peaceTicks
                && (islandOpening || profile.mode == Mode.SIEGE && tick >= 6000)) {
            directSiege(context, army, visible, tick);
            return;
        }
        if (preparesLand() && !openingAborted && (!needsLocalSupply() || reserveSupplied)
                && tick >= peaceTicks && tick < 28800 && !launchedLandAttack
                && prepareLandForce(context, own, army, visible, tick)) return;
        if (airReliefOrdered && tick >= peaceTicks) {
            List<OrderableUnit> wing = army.stream()
                    .filter(unit -> unit.getMovementType() == UnitMovementType.AIR).toList();
            if (!wing.isEmpty()) {
                reliefAirOrders(context, wing, visible, tick);
                army = army.stream().filter(unit -> unit.getMovementType() != UnitMovementType.AIR).toList();
                if (army.isEmpty()) return;
            }
        }
        if (combinedTactics != null && tick >= peaceTicks) {
            army = combinedTactics.manage(context, home, own, army, visible);
            if (army.isEmpty()) return;
        }
        if (usesFlank() && tick >= peaceTicks && tick >= 21600 && earlyEngagement(tick)
                && hasLandSiegeTarget(tick)) {
            army = employFlank(context, army, visible, tick);
        }
        if (fieldService != null && tick >= peaceTicks && earlyEngagement(tick)) {
            army = fieldService.rotate(context, own, army, visible, home, navigation);
            if (army.isEmpty()) return;
        }
        if (forwardClaim != null && tick >= peaceTicks) {
            army = forwardClaim.cover(context, army, visible, home, navigation);
        }
        if (profile.mode == Mode.LAND_HOVER_SCREEN && tick >= peaceTicks) {
            var screen = airCover.screen(context, own, army, visible);
            if (screen != null) {
                if (screen.guard().isWithinEngagementRange(screen.raider())
                        && screen.guard().canEngageTargetNow(screen.raider())) {
                    attack(context, screen.guard(), screen.raider());
                } else {
                    march(context, screen.guard(), screen.point());
                }
                army = army.stream().filter(unit -> unit != screen.guard()).toList();
            }
        }
        if (usesHoverScout() && tick >= peaceTicks && tick < 21600 && army.size() >= 4) {
            UnitType scoutType = AiUnits.resolve("scout");
            OrderableUnit probe = army.stream().filter(unit -> unit.r() == scoutType).findFirst().orElse(null);
            if (probe != null && commandHoverScout(context, visible, probe)) {
                army = army.stream().filter(unit -> unit != probe).toList();
            }
        }
        boolean routedOpening = routesOpening() && (earlyEngagement(tick)
                || firstMobileContact == 0 && tick >= 14400 && tick <= 21600);
        boolean barrage = barrageStage(tick);
        boolean specialistFire = usesSpecialists() && earlyEngagement(tick)
                && army.stream().anyMatch(unit -> unit.r() == heavyArtillery());
        boolean routed = navigation != null && tick >= peaceTicks
                && (routedOpening || barrage || specialistFire || usesContactRoutes() && contactFireActive(tick)
                || (usesMatchups() || profile.mode == Mode.LAND_RELIEF_ROUTES) && needsAirRelief(tick));
        boolean defend = routed && visible.stream().anyMatch(enemy -> enemy.canAttack()
                && distance(home.x, home.y, enemy.posX, enemy.posY) < 440f);
        if (routed && !loggedRouting) {
            loggedRouting = true;
            System.out.printf("RWAI_LAND_ROUTE team=%d tick=%d contact=%d%n", context.team().teamId, tick, firstMobileContact);
        }
        if (routed) navigation.observe(context, landmarks);
        if (routed && barrage && !defend && holdForBarrage(context, army, visible, tick)) return;
        if (combinedTactics == null && improvesLandSiege() && tick >= peaceTicks && !defend && hasLandSiegeTarget(tick)
                && directLandSiege(context, army, visible, tick, routed)) return;
        if (routed && routedOpening && !defend && army.size() >= profile.attackSize
                && directRoutedSquad(context, army, visible, tick)) return;
        if (usesSquads() && tick >= peaceTicks) {
            directSquad(context, army, visible, tick);
            return;
        }
        boolean boomDefense = profile.mode == Mode.BOOM && tick < 18000 && army.size() < profile.attackSize;
        for (OrderableUnit unit : army) {
            BaseUnit defense = target(context, unit, visible, true);
            if (defense != null) {
                attack(context, unit, defense);
            } else if (tick >= peaceTicks && !boomDefense
                    && (army.size() >= profile.attackSize || army.getFirst() == unit)) {
                directAttack(context, unit, visible, tick);
            } else if (unit.getCurrentWaypoint() == null
                    && distance(unit.posX, unit.posY, home.x, home.y) > 210f) {
                context.orders().attackMove(home.x, home.y, unit);
                combatOrders++;
            }
        }
    }

    private boolean commandHoverScout(AiContext context, List<BaseUnit> visible, OrderableUnit probe) {
        if (visible.stream().anyMatch(enemy -> enemy.canAttack()
                && distance(enemy.posX, enemy.posY, home.x, home.y) < 440f)) return false;
        if (probe.currentHealth < 0.64f * probe.maxHealth || visible.stream()
                .anyMatch(enemy -> enemy instanceof OrderableUnit armed && CombatMatchup.canFight(armed, probe)
                        && distance(probe.posX, probe.posY, enemy.posX, enemy.posY) < armed.getEngagementRange(probe) + 55f)) {
            combatOrders += navigation.march(context, List.of(probe), home, false);
            return true;
        }
        List<PointF> marks = hoverReconMarks.isEmpty() ? landmarks : hoverReconMarks;
        navigation.observe(context, marks);
        if (navigation.scout(context, List.of(probe), marks, null) == null) return false;
        combatOrders += navigation.march(context, List.of(probe), navigation.scoutGoal(), false);
        return true;
    }

    private List<OrderableUnit> employFlank(AiContext context, List<OrderableUnit> army,
                                           List<BaseUnit> visible, int tick) {
        long ground = army.stream().filter(unit -> unit.getMovementType() == UnitMovementType.LAND
                && unit.canAttackSurfaceUnits()).count();
        if (ground < 9 || visible.stream().anyMatch(enemy ->
                enemy.canAttack() && distance(enemy.posX, enemy.posY, home.x, home.y) < 480f)) {
            flankers = List.of();
            return army;
        }
        List<OrderableUnit> detached = army.stream().filter(unit -> flankers.contains(unit.objectId)
                && unit.currentHealth >= unit.maxHealth * 0.48f).toList();
        BaseUnit target = visible.stream().filter(enemy -> enemy.objectId == flankObjectiveId).findFirst().orElse(null);
        if (target != null) {
            flankLastPosition = new PointF(target.posX, target.posY);
            flankObjectiveSeenAt = tick;
        }
        OrderableUnit riskProbe = detached.isEmpty() ? null : detached.getFirst();
        if (flankLastPosition != null && riskProbe != null && visible.stream()
                .filter(OrderableUnit.class::isInstance).map(OrderableUnit.class::cast)
                .filter(enemy -> enemy.canAttack() && enemy.canAttackSurfaceUnits())
                .filter(enemy -> distance(flankLastPosition.x, flankLastPosition.y, enemy.posX, enemy.posY)
                        <= enemy.getEngagementRange(riskProbe) + 85f).limit(2).count() == 2) {
            flankers = List.of();
            flankCheckAt = tick + 700;
            return army;
        }
        if (detached.size() < 2 || flankLastPosition == null || tick - flankObjectiveSeenAt > 1000
                || target == null && navigation.visible(context, flankLastPosition)) {
            flankers = List.of();
            if (tick < flankCheckAt) return army;
            flankCheckAt = tick + 480;
            FlankCandidate plan = chooseFlankObjective(context, army, visible, tick);
            if (plan == null) return army;
            target = plan.target();
            flankLastPosition = new PointF(target.posX, target.posY);
            flankObjectiveId = target.objectId;
            flankObjectiveSeenAt = tick;
            OrderableUnit lead = plan.lead();
            detached = army.stream().filter(unit -> flankCapable(unit)
                            && distance(unit.posX, unit.posY, lead.posX, lead.posY) < 440f
                            && context.canReach(unit, flankLastPosition.x, flankLastPosition.y))
                    .sorted(Comparator.comparingDouble(unit ->
                            distance(unit.posX, unit.posY, flankLastPosition.x, flankLastPosition.y)))
                    .limit(ground >= 14 ? 3 : 2).toList();
            if (detached.size() < 2) return army;
            flankers = detached.stream().map(unit -> unit.objectId).toList();
            System.out.printf("RWAI_FLANK team=%d tick=%d units=%d objective=%s%n",
                    context.team().teamId, tick, detached.size(), target.r().v());
        }
        flankers = detached.stream().map(unit -> unit.objectId).toList();
        ArrayList<OrderableUnit> marching = new ArrayList<>();
        for (OrderableUnit unit : detached) {
            if (target != null && CombatMatchup.canFight(unit, target)
                    && distance(unit.posX, unit.posY, target.posX, target.posY) <= unit.getEngagementRange(target)) {
                attack(context, unit, target);
            } else {
                marching.add(unit);
            }
        }
        combatOrders += navigation.march(context, marching, flankLastPosition, true);
        return army.stream().filter(unit -> !flankers.contains(unit.objectId)).toList();
    }

    private FlankCandidate chooseFlankObjective(AiContext context, List<OrderableUnit> army,
                                                List<BaseUnit> visible, int tick) {
        List<OrderableUnit> defenders = visible.stream().filter(OrderableUnit.class::isInstance)
                .map(OrderableUnit.class::cast).filter(unit -> unit.canAttack() && unit.canAttackSurfaceUnits()).toList();
        FlankCandidate best = null;
        double bestScore = Double.POSITIVE_INFINITY;
        for (BaseUnit enemy : visible) {
            if (!isExtractor(enemy) && enemy.r() != UnitTypeEnum.landFactory) continue;
            OrderableUnit lead = army.stream().filter(TrainingStrategy::flankCapable)
                    .filter(unit -> context.canReach(unit, enemy.posX, enemy.posY))
                    .min(Comparator.comparingDouble(unit -> distance(unit.posX, unit.posY, enemy.posX, enemy.posY)))
                    .orElse(null);
            if (lead == null || distance(lead.posX, lead.posY, enemy.posX, enemy.posY) > 1060f) continue;
            PointF target = new PointF(enemy.posX, enemy.posY);
            List<PointF> path = navigation.sampledRoute(lead, target, tick);
            if (path.isEmpty()) continue;
            long exposed = path.stream().filter(point -> defenders.stream().anyMatch(defender ->
                    distance(point.x, point.y, defender.posX, defender.posY)
                            <= defender.getEngagementRange(lead) + (defender.r().isBuildingUnit() ? 22f : 55f))).count();
            if (exposed > 1) continue;
            double score = path.size() * 40.0 + exposed * 120.0 - (isExtractor(enemy) ? 80.0 : 0.0);
            if (score < bestScore) {
                best = new FlankCandidate(enemy, lead);
                bestScore = score;
            }
        }
        return best;
    }

    private static boolean flankCapable(OrderableUnit unit) {
        return unit.getMovementType() == UnitMovementType.LAND && unit.canAttackSurfaceUnits()
                && unit.getMoveSpeed() >= 0.85f && unit.m() <= 230f && unit.currentHealth >= unit.maxHealth * 0.66f;
    }

    private void monitorReserve(AiContext context, List<OrderableUnit> own, List<OrderableUnit> army,
                                List<BaseUnit> visible, int tick) {
        List<OrderableUnit> defenders = army.stream().filter(unit -> unit.getMovementType() == UnitMovementType.LAND
                && unit.currentHealth >= unit.maxHealth * 0.45f).toList();
        int ready = defenders.size();
        if (ready >= reservePeak || tick - reservePeakAt > 3000) {
            reservePeak = ready;
            reservePeakAt = tick;
        }
        boolean losses = reservePeak >= 7 && ready * 2 <= reservePeak
                && lastMobileThreat > 0 && tick - lastMobileThreat <= 1200;
        if (tick >= 6000 && (losses || underStrongOpeningPressure(own, defenders, visible))) {
            openingAborted = true;
            System.out.printf("RWAI_RESERVE_ABORT team=%d tick=%d ready=%d recent_peak=%d%n",
                    context.team().teamId, tick, ready, reservePeak);
        }
    }

    private boolean underStrongOpeningPressure(List<OrderableUnit> own, List<OrderableUnit> defenders,
                                               List<BaseUnit> visible) {
        if (defenders.isEmpty()) return false;
        OrderableUnit guard = defenders.getFirst();
        List<OrderableUnit> attackers = visible.stream().filter(OrderableUnit.class::isInstance)
                .map(OrderableUnit.class::cast).filter(enemy -> !enemy.r().isBuildingUnit() && enemy.canAttack())
                .filter(enemy -> distance(home.x, home.y, enemy.posX, enemy.posY) < 735f
                        || own.stream().anyMatch(site -> isExtractor(site)
                        && distance(site.posX, site.posY, enemy.posX, enemy.posY)
                        < enemy.getEngagementRange(site) + 285f)).toList();
        if (attackers.size() < 3) return false;
        OrderableUnit spearhead = attackers.stream()
                .max(Comparator.comparingDouble(enemy -> CombatMatchup.pressure(enemy, guard))).orElseThrow();
        double enemyPower = attackers.stream().mapToDouble(enemy -> CombatMatchup.pressure(enemy, guard)).sum();
        double defencePower = defenders.stream()
                .filter(unit -> distance(unit.posX, unit.posY, spearhead.posX, spearhead.posY) < 680f)
                .mapToDouble(unit -> CombatMatchup.pressure(unit, spearhead)).sum();
        if (profile.mode == Mode.LAND_ROLE_RESPONSE && enemyPower > 45.0) {
            double typicalReach = defenders.stream().mapToDouble(unit -> unit.getEngagementRange(spearhead))
                    .sorted().skip(defenders.size() / 2).findFirst().orElse(130.0);
            boolean supportedArtillery = attackers.stream().anyMatch(enemy ->
                    enemy.getEngagementRange(guard) >= Math.max(230.0, typicalReach + 65.0)
                    && attackers.stream().filter(escort -> escort != enemy
                    && distance(escort.posX, escort.posY, enemy.posX, enemy.posY) < 265f
                    && CombatMatchup.canFight(escort, guard)).limit(2).count() >= 2);
            if (supportedArtillery) return true;
        }
        return enemyPower > Math.max(85.0, defencePower * 1.25 + 20.0);
    }

    private boolean holdForBarrage(AiContext context, List<OrderableUnit> army, List<BaseUnit> visible, int tick) {
        UnitType artillery = AiUnits.resolve("c_artillery", "artillery");
        List<OrderableUnit> land = army.stream()
                .filter(unit -> unit.getMovementType() == UnitMovementType.LAND).toList();
        long guns = land.stream().filter(unit -> unit.r() == artillery && unit.currentHealth > unit.maxHealth * 0.5f)
                .count();
        if (guns >= 3 && !barrageReady) {
            barrageReady = true;
            System.out.printf("RWAI_BATTERY team=%d tick=%d guns=%d%n", context.team().teamId, tick, guns);
        }
        if (guns < 2) barrageReady = false;
        if (barrageReady || land.size() < 5) return false;
        OrderableUnit front = land.stream().max(Comparator.comparingDouble(unit ->
                distance(unit.posX, unit.posY, home.x, home.y))).orElseThrow();
        BaseUnit fort = visible.stream().filter(TrainingStrategy::isLandDefense)
                .min(Comparator.comparingDouble(unit -> distance(unit.posX, unit.posY, front.posX, front.posY)))
                .orElse(null);
        PointF objective = fort == null ? siegeTargetPosition : new PointF(fort.posX, fort.posY);
        if (objective == null || fort == null && navigation.visible(context, objective)) return false;
        PointF rally = navigation.approach(front, objective, 21, tick);
        if (rally == null) return false;
        List<OrderableUnit> moving = new ArrayList<>();
        for (OrderableUnit unit : land) {
            BaseUnit target = visible.stream().filter(enemy -> !enemy.r().isBuildingUnit()
                    && CombatMatchup.canFight(unit, enemy) && distance(unit.posX, unit.posY, enemy.posX, enemy.posY)
                    <= unit.getEngagementRange(enemy))
                    .max(Comparator.comparingDouble(enemy -> CombatMatchup.targetPriority(unit, enemy, front)))
                    .orElse(null);
            if (target != null) attack(context, unit, target);
            else moving.add(unit);
        }
        if (fort == null) {
            OrderableUnit scout = navigation.scout(context, moving.stream().filter(unit -> unit.r() != artillery)
                    .toList(), landmarks, objective);
            if (scout != null) {
                combatOrders += navigation.march(context, List.of(scout), navigation.scoutGoal(), false);
                moving.remove(scout);
            }
        }
        combatOrders += navigation.march(context, moving, rally, true);
        return true;
    }

    private boolean prepareLandForce(AiContext context, List<OrderableUnit> own, List<OrderableUnit> army,
                                     List<BaseUnit> visible, int tick) {
        List<BaseUnit> intruders = visible.stream().filter(enemy ->
                distance(enemy.posX, enemy.posY, home.x, home.y) < 440f).toList();
        if (!intruders.isEmpty()) {
            directSquad(context, army, intruders, tick);
            return true;
        }
        List<OrderableUnit> group = army.stream()
                .filter(unit -> unit.getMovementType() == UnitMovementType.LAND).toList();
        if (group.isEmpty()) return false;
        if ((profile.mode == Mode.LAND_COVER || needsLocalSupply())
                && coverExposedMine(context, own, group, visible)) return true;
        if (reservePoint == null) reservePoint = reservePoint(context, own, group.getFirst());
        if (reservePoint == null) return false;
        List<OrderableUnit> ready = group.stream()
                .filter(unit -> unit.currentHealth > unit.maxHealth * 0.55f
                        && distance(unit.posX, unit.posY, reservePoint.x, reservePoint.y) < 360f).toList();
        BaseUnit observedOpponent = visible.stream().filter(enemy -> enemy.canAttack()
                && enemy.getMovementType() != UnitMovementType.AIR && !enemy.r().isBuildingUnit())
                .min(Comparator.comparingDouble(enemy -> distance(enemy.posX, enemy.posY, reservePoint.x, reservePoint.y)))
                .orElse(null);
        double ourPower = ready.stream().mapToDouble(unit -> CombatMatchup.pressure(unit, observedOpponent)).sum();
        OrderableUnit guard = group.getFirst();
        double enemyPower = visible.stream().filter(OrderableUnit.class::isInstance).map(OrderableUnit.class::cast)
                .filter(enemy -> observedOpponent != null && distance(enemy.posX, enemy.posY,
                        observedOpponent.posX, observedOpponent.posY) < 380f)
                .mapToDouble(enemy -> CombatMatchup.pressure(enemy, guard)).sum();
        int earliest = switch (profile.mode) {
            case LAND_PREPARED -> 14200;
            case LAND_BUILDUP, LAND_ARMOR, LAND_COUNTERGUARD, LAND_ROLE_RESPONSE -> 25000;
            default -> 19800;
        };
        boolean localAdvantage = profile.mode == Mode.LAND_ROLE_RESPONSE && tick >= 17400
                && observedOpponent != null && ready.size() >= 11 && ourPower >= Math.max(240.0, enemyPower * 2.0);
        if ((tick >= earliest || localAdvantage) && ready.size() >= Math.max(9, profile.attackSize + 3)
                && ourPower >= Math.max(180.0, enemyPower * 1.35)) {
            launchedLandAttack = true;
            System.out.printf("RWAI_MUSTER team=%d tick=%d ready=%d power=%.1f enemy=%.1f%n",
                    context.team().teamId, tick, ready.size(), ourPower, enemyPower);
            return false;
        }
        navigation.observe(context, landmarks);
        OrderableUnit scout = navigation.scout(context, group, landmarks, null);
        if (scout != null) {
            boolean exposed = visible.stream().anyMatch(enemy -> enemy instanceof OrderableUnit threat
                    && CombatMatchup.canFight(threat, scout)
                    && distance(threat.posX, threat.posY, scout.posX, scout.posY)
                    < threat.getEngagementRange(scout) + 65f);
            if (!exposed) combatOrders += navigation.march(context, List.of(scout), navigation.scoutGoal(), false);
            else combatOrders += navigation.march(context, List.of(scout), reservePoint, false);
        }
        combatOrders += navigation.march(context, group.stream().filter(unit -> unit != scout).toList(),
                reservePoint, true);
        return true;
    }

    private boolean coverExposedMine(AiContext context, List<OrderableUnit> own, List<OrderableUnit> group,
                                     List<BaseUnit> visible) {
        List<OrderableUnit> attackers = visible.stream().filter(OrderableUnit.class::isInstance)
                .map(OrderableUnit.class::cast).filter(enemy -> !enemy.r().isBuildingUnit() && enemy.canAttack())
                .toList();
        if (attackers.isEmpty()) return false;
        OrderableUnit mine = null;
        List<OrderableUnit> incoming = List.of();
        double danger = 0.0;
        for (OrderableUnit site : own) {
            if (!isExtractor(site) || distance(site.posX, site.posY, home.x, home.y) > 1130f) continue;
            List<OrderableUnit> threats = attackers.stream().filter(enemy ->
                    distance(enemy.posX, enemy.posY, site.posX, site.posY) <= enemy.getEngagementRange(site) + 175f
                    && CombatMatchup.canFight(enemy, site)).toList();
            double pressure = threats.stream().mapToDouble(enemy -> CombatMatchup.pressure(enemy, site)).sum();
            if (pressure > danger) {
                mine = site;
                incoming = threats;
                danger = pressure;
            }
        }
        if (mine == null) return false;
        List<OrderableUnit> threats = incoming;
        List<OrderableUnit> guards = group.stream().filter(unit -> threats.stream().anyMatch(enemy ->
                CombatMatchup.canFight(unit, enemy) && (context.canReach(unit, enemy.posX, enemy.posY)
                        || distance(unit.posX, unit.posY, enemy.posX, enemy.posY) <= unit.getEngagementRange(enemy))))
                .toList();
        if (guards.isEmpty()) return false;
        List<OrderableUnit> approaching = new ArrayList<>();
        for (OrderableUnit guard : guards) {
            BaseUnit unit = threats.stream().filter(enemy -> CombatMatchup.canFight(guard, enemy)
                    && distance(guard.posX, guard.posY, enemy.posX, enemy.posY) <= guard.getEngagementRange(enemy))
                    .max(Comparator.comparingDouble(enemy -> CombatMatchup.targetPriority(guard, enemy, guard)))
                    .orElse(null);
            if (unit != null) attack(context, guard, unit);
            else approaching.add(guard);
        }
        OrderableUnit lead = guards.getFirst();
        PointF location = new PointF(mine.posX, mine.posY);
        PointF cover = navigation.approach(lead, location, 4, context.tick());
        if (cover == null) cover = firingPosition(context, lead, location, 100f, List.of());
        if (cover != null) combatOrders += navigation.march(context, approaching, cover, true);
        return cover != null || approaching.size() < guards.size();
    }

    private PointF reservePoint(AiContext context, List<OrderableUnit> own, OrderableUnit guard) {
        UnitType turretType = AiUnits.turretT1();
        OrderableUnit turret = own.stream().filter(unit -> unit.r() == turretType).findFirst().orElse(null);
        float originX = turret == null ? home.x : turret.posX;
        float originY = turret == null ? home.y : turret.posY;
        PointF point = null;
        float best = Float.POSITIVE_INFINITY;
        for (int slot = 0; slot < 12; slot++) {
            double angle = slot * Math.PI / 6.0;
            float x = originX + 116f * (float) Math.cos(angle);
            float y = originY + 116f * (float) Math.sin(angle);
            if (!context.canReach(guard, x, y) || own.stream().anyMatch(unit -> unit.r().isBuildingUnit()
                    && distance(unit.posX, unit.posY, x, y) < 64f)) continue;
            float score = distance(guard.posX, guard.posY, x, y) + 0.4f * distance(home.x, home.y, x, y);
            if (score < best) {
                best = score;
                point = new PointF(x, y);
            }
        }
        return point;
    }

    private void reliefAirOrders(AiContext context, List<OrderableUnit> wing, List<BaseUnit> visible, int tick) {
        if (usesMatchups()) {
            long ready = wing.stream().filter(OrderableUnit::canAttackSurfaceUnits)
                    .filter(aircraft -> aircraft.currentHealth >= aircraft.maxHealth * 0.5f).count();
            if (ready >= 6) reliefWingCommitted = true;
            if (ready < 3) reliefWingCommitted = false;
            if (!reliefWingCommitted) {
                for (OrderableUnit aircraft : wing) march(context, aircraft, home);
                return;
            }
        }
        if (!knownAirDefense(tick)) {
            directAir(context, wing, visible, tick);
            return;
        }
        List<BaseUnit> defenses = visible.stream().filter(TrainingStrategy::canHitAir).toList();
        List<BaseUnit> safeTargets = defenses.isEmpty() ? List.of() : visible.stream().filter(enemy -> defenses.stream().noneMatch(defense ->
                distance(enemy.posX, enemy.posY, defense.posX, defense.posY) < 330f)).toList();
        if (!safeTargets.isEmpty()) directAir(context, wing, safeTargets, tick);
        else for (OrderableUnit aircraft : wing) march(context, aircraft, home);
    }

    private void directSiege(AiContext context, List<OrderableUnit> army, List<BaseUnit> visible, int tick) {
        List<OrderableUnit> air = army.stream().filter(unit -> unit.getMovementType() == UnitMovementType.AIR).toList();
        List<OrderableUnit> land = army.stream().filter(unit -> unit.getMovementType() != UnitMovementType.AIR).toList();
        if (!air.isEmpty()) directAir(context, air, visible, tick);
        if (land.isEmpty()) return;
        if (islandOpening) {
            List<BaseUnit> intruders = visible.stream().filter(enemy ->
                    distance(enemy.posX, enemy.posY, home.x, home.y) < 380f).toList();
            for (OrderableUnit unit : land) {
                BaseUnit intruder = target(context, unit, intruders, false);
                if (intruder != null) attack(context, unit, intruder);
            }
            return;
        }
        UnitType artillery = AiUnits.resolve("c_artillery", "artillery");
        List<OrderableUnit> battery = land.stream().filter(unit -> unit.r() == artillery).toList();
        List<BaseUnit> staticDefense = visible.stream()
                .filter(enemy -> enemy.r().isBuildingUnit() && enemy.canAttack()).toList();
        if (battery.isEmpty() || staticDefense.isEmpty()) {
            directSquad(context, land, visible, tick);
            return;
        }
        OrderableUnit lead = battery.getFirst();
        BaseUnit objective = staticDefense.stream().filter(lead::canAttackUnitType)
                .filter(unit -> context.canReach(lead, unit.posX, unit.posY)
                        || distance(lead.posX, lead.posY, unit.posX, unit.posY) <= lead.m())
                .min(Comparator.comparingDouble(unit -> distance(lead.posX, lead.posY, unit.posX, unit.posY)))
                .orElse(null);
        if (objective == null) {
            directSquad(context, land, visible, tick);
            return;
        }
        for (OrderableUnit gun : battery) {
            if (context.canReach(gun, objective.posX, objective.posY)
                    || distance(gun.posX, gun.posY, objective.posX, objective.posY) <= gun.m()) {
                attack(context, gun, objective);
            }
        }
        List<BaseUnit> threats = visible.stream().filter(enemy -> !enemy.r().isBuildingUnit() &&
                distance(enemy.posX, enemy.posY, lead.posX, lead.posY) < 215f).toList();
        for (OrderableUnit escort : land) {
            if (escort.r() == artillery) continue;
            BaseUnit threat = target(context, escort, threats, false);
            if (threat != null) {
                attack(context, escort, threat);
            } else if (distance(escort.posX, escort.posY, lead.posX, lead.posY) > 100f) {
                march(context, escort, new PointF(lead.posX, lead.posY));
            }
        }
    }

    private boolean directLandSiege(AiContext context, List<OrderableUnit> army, List<BaseUnit> visible, int tick,
                                   boolean routed) {
        UnitType artillery = AiUnits.resolve("c_artillery", "artillery");
        List<OrderableUnit> battery = army.stream().filter(unit -> isBatteryUnit(unit, artillery)).toList();
        if (battery.isEmpty() || army.size() - battery.size() < 2) return false;
        boolean matchup = routed && (usesMatchups() || usesBarrage() || usesSpecialists());
        List<OrderableUnit> armedBuildings = visible.stream().filter(OrderableUnit.class::isInstance)
                .map(OrderableUnit.class::cast).filter(enemy -> enemy.r().isBuildingUnit() && enemy.canAttack()).toList();
        List<OrderableUnit> attackable = armedBuildings.stream().filter(enemy -> !usesSelectiveLandSiege()
                || isLandDefense(enemy) || matchup && (enemy.r() == UnitTypeEnum.commandCenter
                || airReliefOrdered && isAirCounter(enemy))).toList();
        List<OrderableUnit> targets = new ArrayList<>(attackable);
        if (routed && profile.mode == Mode.LAND_BREACH) {
            for (BaseUnit enemy : visible) {
                if (enemy instanceof OrderableUnit target && (enemy.r() == UnitTypeEnum.landFactory || isExtractor(enemy))) {
                    targets.add(target);
                }
            }
        }
        List<OrderableUnit> defenses = targets;
        OrderableUnit lead = usesSpecialists()
                ? battery.stream().max(Comparator.comparingDouble(OrderableUnit::m)).orElseThrow()
                : battery.getFirst();
        boolean focused = focusesSiege();
        boolean screened = screensSiege();
        boolean followingBreach = profile.mode == Mode.LAND_SIEGE_FOLLOW_THROUGH;
        List<OrderableUnit> firingHazards = screened ? armedBuildings : defenses;
        if (followingBreach && siegeTargetPosition != null && damagedSiegeTargetId == siegeTargetId
                && tick - siegeTargetTick <= 960 && defenses.stream().noneMatch(site -> site.objectId == siegeTargetId)
                && GameEngine.getInstance().tileMap.isWorldPointVisibleForTeam(
                        siegeTargetPosition.x, siegeTargetPosition.y, context.team())) {
            openBreach = siegeTargetPosition;
            openBreachUntil = tick + 1800;
            damagedSiegeTargetId = -1;
            breachObjectiveId = -1;
            System.out.printf("RWAI_SIEGE_BREACH team=%d tick=%d cannon=%d%n", context.team().teamId, tick, siegeTargetId);
        }
        boolean keepUnseen = focused && siegeTargetPosition != null && tick - siegeTargetTick <= 900
                && defenses.stream().noneMatch(site -> site.objectId == siegeTargetId)
                && !GameEngine.getInstance().tileMap.isWorldPointVisibleForTeam(
                        siegeTargetPosition.x, siegeTargetPosition.y, context.team());
        OrderableUnit target = focused ? (keepUnseen ? null : focusedCannon(context, battery, defenses, firingHazards))
                : defenses.stream().filter(lead::canAttackUnitType)
                .filter(enemy -> distance(lead.posX, lead.posY, enemy.posX, enemy.posY) <= lead.m()
                        || firingPosition(context, lead, new PointF(enemy.posX, enemy.posY), lead.m() * 0.88f,
                        defenses) != null)
                .min(Comparator.comparingDouble(enemy -> {
                    if (!matchup && enemy.objectId == siegeTargetId) return 0.0;
                    double score = 1.0 + distance(lead.posX, lead.posY, enemy.posX, enemy.posY);
                    if (matchup) {
                        if (!CombatMatchup.canFight(lead, enemy)) return Double.POSITIVE_INFINITY;
                        if (enemy.objectId == siegeTargetId) score -= 180;
                        if (airReliefOrdered && isAirCounter(enemy)) score -= 430;
                        if (profile.mode == Mode.LAND_BREACH && enemy.r() == UnitTypeEnum.landFactory) score -= 130;
                        score -= 16 * CombatMatchup.targetPriority(lead, enemy, lead);
                    }
                    return score;
                }))
                .orElse(null);
        if (matchup && target != null && !CombatMatchup.canFight(lead, target)) return false;
        if (target != null) {
            siegeTargetId = target.objectId;
            siegeTargetPosition = new PointF(target.posX, target.posY);
            siegeTargetTick = tick;
            if (followingBreach && target.currentHealth <= 0.82f * target.maxHealth
                    && battery.stream().anyMatch(gun -> gun.isWithinEngagementRange(target))) {
                damagedSiegeTargetId = target.objectId;
            }
        } else if (siegeTargetPosition == null || tick - siegeTargetTick > (routed ? 1500 : 900)
                || routed && navigation.visible(context, siegeTargetPosition)) {
            return false;
        }

        PointF objective = siegeTargetPosition;
        PointF leadPosition = matchup ? standoffPosition(context, lead, objective, armedBuildings) :
                firingPosition(context, lead, objective, lead.m() * 0.88f, firingHazards);
        if (leadPosition == null) return false;
        for (OrderableUnit gun : battery) {
            PointF position = gun == lead ? leadPosition : matchup ? standoffPosition(context, gun, objective, armedBuildings) :
                    firingPosition(context, gun, objective, gun.m() * 0.88f, firingHazards);
            boolean needsCover = (matchup || screened) && position != null
                    && fireExposure(armedBuildings, gun, gun.posX, gun.posY)
                    > fireExposure(armedBuildings, gun, position.x, position.y) + 10.0
                    && distance(gun.posX, gun.posY, position.x, position.y) >= 45f;
            boolean withinReach = target != null && (focused ? gun.canAttackUnitType(target)
                    && gun.isWithinEngagementRange(target) : distance(gun.posX, gun.posY, objective.x, objective.y)
                    <= (matchup ? gun.getEngagementRange(target) - 1f : gun.m() - 8f));
            if (profile.mode == Mode.LAND_SIEGE_ESCORT
                    && SiegeEscort.holdOrWithdraw(context, gun, position, withinReach, army, battery, visible)) continue;
            if (withinReach && !needsCover) {
                attack(context, gun, target);
            } else if (position != null && (!keepUnseen || needsCover
                    || distance(gun.posX, gun.posY, objective.x, objective.y) >= gun.m() - 4f)) {
                if (routed) combatOrders += navigation.march(context, List.of(gun), position, !needsCover);
                else march(context, gun, position);
            }
        }

        List<BaseUnit> threats = visible.stream().filter(enemy -> !enemy.r().isBuildingUnit() && enemy.canAttack())
                .filter(enemy -> distance(enemy.posX, enemy.posY, lead.posX, lead.posY) < 245f
                        || distance(enemy.posX, enemy.posY, home.x, home.y) < 320f).toList();
        List<OrderableUnit> screenUnits = new ArrayList<>();
        List<OrderableUnit> throughBreach = followingBreach
                ? followSiegeBreach(context, army, battery, lead, visible, firingHazards) : List.of();
        for (OrderableUnit escort : army) {
            if (isBatteryUnit(escort, artillery) || throughBreach.contains(escort)) continue;
            if (interceptInRange(context, escort, threats, lead, null, tick, false)) continue;
            BaseUnit threat = matchup || screened ? threats.stream().filter(enemy -> CombatMatchup.canFight(escort, enemy))
                    .filter(enemy -> distance(escort.posX, escort.posY, enemy.posX, enemy.posY)
                            <= escort.getEngagementRange(enemy) + 75f)
                    .max(Comparator.comparingDouble(enemy -> CombatMatchup.targetPriority(escort, enemy, lead)))
                    .orElse(null) : target(context, escort, threats, false);
            if (threat != null && (distance(escort.posX, escort.posY, threat.posX, threat.posY) <= escort.m()
                    || defenseExposure(threat.posX, threat.posY, firingHazards) == 0
                    && (!screened || distance(threat.posX, threat.posY, lead.posX, lead.posY) < 185f))) {
                attack(context, escort, threat);
            } else if (escort.getMovementType() == UnitMovementType.AIR && target != null
                    && escort.canAttackUnitType(target)) {
                attack(context, escort, target);
            } else if (routed) {
                screenUnits.add(escort);
            } else {
                PointF screen = firingPosition(context, escort, objective, lead.m() * 0.76f, firingHazards);
                march(context, escort, screen != null ? screen : leadPosition);
            }
        }
        if (!screenUnits.isEmpty()) {
            OrderableUnit spotter = screenUnits.stream()
                    .min(Comparator.comparingDouble(escort -> distance(escort.posX, escort.posY,
                            objective.x, objective.y))).orElseThrow();
            PointF screen = firingPosition(context, spotter, objective, lead.m() * 0.75f, defenses);
            if (screen != null) combatOrders += navigation.march(context, screenUnits, screen, true);
        }
        return true;
    }

    private List<OrderableUnit> followSiegeBreach(AiContext context, List<OrderableUnit> army,
                                                 List<OrderableUnit> battery, OrderableUnit lead,
                                                 List<BaseUnit> visible, List<OrderableUnit> hazards) {
        if (openBreach == null || context.tick() >= openBreachUntil
                || distance(lead.posX, lead.posY, openBreach.x, openBreach.y) > 510f) return List.of();
        long attackers = visible.stream().filter(enemy -> !enemy.r().isBuildingUnit()
                && enemy instanceof OrderableUnit mobile && CombatMatchup.canFight(mobile, lead)
                && distance(enemy.posX, enemy.posY, lead.posX, lead.posY) < mobile.getEngagementRange(lead) + 100f)
                .limit(3).count();
        if (attackers >= 2) return List.of();
        List<OrderableUnit> guards = army.stream().filter(unit -> !battery.contains(unit)
                && unit.getMovementType() != UnitMovementType.AIR && unit.canAttackSurfaceUnits()
                && unit.currentHealth >= unit.maxHealth * 0.65f
                && distance(unit.posX, unit.posY, lead.posX, lead.posY) <= 350f)
                .sorted(Comparator.comparingDouble(unit -> distance(unit.posX, unit.posY, lead.posX, lead.posY))).toList();
        if (guards.size() < 4 || distance(guards.get(1).posX, guards.get(1).posY, lead.posX, lead.posY) > 205f) return List.of();
        List<BaseUnit> objectives = visible.stream().filter(enemy -> (isExtractor(enemy) || enemy.r() == UnitTypeEnum.landFactory
                || enemy.r().l() && !enemy.r().isBuildingUnit() && !enemy.canAttack())
                && distance(enemy.posX, enemy.posY, openBreach.x, openBreach.y) < 470f)
                .sorted(Comparator.comparingDouble(enemy -> enemy.objectId == breachObjectiveId ? -1 :
                        distance(enemy.posX, enemy.posY, openBreach.x, openBreach.y))).toList();
        for (BaseUnit objective : objectives) {
            PointF point = new PointF(objective.posX, objective.posY);
            List<OrderableUnit> advance = new ArrayList<>();
            for (OrderableUnit unit : guards.subList(2, guards.size())) {
                if (!unit.canAttackUnitType(objective)) continue;
                PointF slot = firingPosition(context, unit, point, unit.m() * 0.86f, hazards);
                if (slot == null || defenseExposure(slot.x, slot.y, hazards) > 0) continue;
                if (unit.isWithinEngagementRange(objective)) attack(context, unit, objective);
                else march(context, unit, slot);
                advance.add(unit);
                if (advance.size() == 3) break;
            }
            if (advance.isEmpty()) continue;
            if (breachObjectiveId != objective.objectId) {
                breachObjectiveId = objective.objectId;
                System.out.printf("RWAI_SIEGE_ADVANCE team=%d tick=%d target=%d type=%s unit_count=%d%n",
                        context.team().teamId, context.tick(), objective.objectId, objective.r().v(), advance.size());
            }
            return advance;
        }
        return List.of();
    }

    private OrderableUnit focusedCannon(AiContext context, List<OrderableUnit> guns,
                                       List<OrderableUnit> cannons, List<OrderableUnit> hazards) {
        OrderableUnit best = null;
        double bestScore = Double.POSITIVE_INFINITY;
        for (OrderableUnit target : cannons) {
            PointF point = new PointF(target.posX, target.posY);
            int inRange = 0;
            int withinApproach = 0;
            double closest = Double.POSITIVE_INFINITY;
            for (OrderableUnit gun : guns) {
                if (!gun.canAttackUnitType(target)) continue;
                if (gun.isWithinEngagementRange(target)) {
                    inRange++;
                    closest = 0.0;
                    continue;
                }
                float gap = distance(gun.posX, gun.posY, point.x, point.y) - gun.m();
                if (closest < Double.POSITIVE_INFINITY && gap > 390f) continue;
                PointF approach = firingPosition(context, gun, point, gun.m() * 0.88f, hazards);
                if (approach == null) continue;
                closest = Math.min(closest, distance(gun.posX, gun.posY, approach.x, approach.y));
                if (gap <= 390f) withinApproach++;
            }
            if (closest == Double.POSITIVE_INFINITY) continue;
            if (target.objectId == siegeTargetId) return target;
            double score = closest + 0.25 * target.currentHealth - 340 * inRange - 100 * withinApproach;
            if (score < bestScore) {
                best = target;
                bestScore = score;
            }
        }
        return best;
    }

    private PointF standoffPosition(AiContext context, OrderableUnit gun, PointF objective,
                                    List<OrderableUnit> defenses) {
        double towardHome = Math.atan2(home.y - objective.y, home.x - objective.x);
        PointF selected = null;
        double best = Double.POSITIVE_INFINITY;
        float radius = Math.max(34f, gun.m() - 7f);
        for (int slot = 0; slot < 16; slot++) {
            double angle = towardHome + slot * Math.PI / 8.0;
            float x = objective.x + radius * (float) Math.cos(angle);
            float y = objective.y + radius * (float) Math.sin(angle);
            if (!context.canReach(gun, x, y)) continue;
            double score = 34.0 * fireExposure(defenses, gun, x, y)
                    + distance(gun.posX, gun.posY, x, y) + 0.5 * distance(home.x, home.y, x, y);
            if (score < best) {
                best = score;
                selected = new PointF(x, y);
            }
        }
        return selected;
    }

    private static double fireExposure(List<OrderableUnit> defenders, OrderableUnit protectedUnit, float x, float y) {
        double exposure = 0.0;
        for (OrderableUnit defender : defenders) {
            if (distance(x, y, defender.posX, defender.posY) <= defender.getEngagementRange(protectedUnit) + 6f) {
                exposure += CombatMatchup.pressure(defender, protectedUnit);
            }
        }
        return exposure;
    }

    private PointF firingPosition(AiContext context, OrderableUnit unit, PointF objective, float range,
                                  List<OrderableUnit> defenses) {
        double towardHome = Math.atan2(home.y - objective.y, home.x - objective.x);
        PointF best = null;
        double bestScore = Double.POSITIVE_INFINITY;
        for (int slot = 0; slot < 12; slot++) {
            double angle = towardHome + slot * Math.PI / 6.0;
            float x = objective.x + range * (float) Math.cos(angle);
            float y = objective.y + range * (float) Math.sin(angle);
            if (!context.canReach(unit, x, y)) continue;
            double score = 1400.0 * defenseExposure(x, y, defenses)
                    + distance(unit.posX, unit.posY, x, y) + 0.6 * distance(home.x, home.y, x, y);
            if (score < bestScore) {
                best = new PointF(x, y);
                bestScore = score;
            }
        }
        return best;
    }

    private static int defenseExposure(float x, float y, List<OrderableUnit> defenses) {
        int exposure = 0;
        for (OrderableUnit defense : defenses) {
            if (defense.canAttackSurfaceUnits() && distance(x, y, defense.posX, defense.posY) <= defense.m() + 25f) {
                exposure++;
            }
        }
        return exposure;
    }

    private void directAir(AiContext context, List<OrderableUnit> wing, List<BaseUnit> visible, int tick) {
        if (profile.mode == Mode.SCREENED) {
            List<BaseUnit> airThreats = visible.stream().filter(enemy -> enemy.getMovementType() == UnitMovementType.AIR)
                    .filter(enemy -> distance(enemy.posX, enemy.posY, home.x, home.y) <= 850f).toList();
            int guards = 0;
            for (OrderableUnit unit : wing) {
                if (unit.canAttackFlyingUnits()) guards++;
                if (unit.canAttackSurfaceUnits()) continue;
                BaseUnit threat = target(context, unit, airThreats, false);
                if (threat != null) attack(context, unit, threat);
                else if (distance(unit.posX, unit.posY, home.x, home.y) > 165f) march(context, unit, home);
            }
            wing = wing.stream().filter(OrderableUnit::canAttackSurfaceUnits).toList();
            if (wing.isEmpty()) return;
            List<BaseUnit> intruders = visible.stream().filter(enemy ->
                    enemy.canAttack() && distance(enemy.posX, enemy.posY, home.x, home.y) < 540f).toList();
            if (!intruders.isEmpty()) {
                for (OrderableUnit unit : wing) {
                    BaseUnit enemy = target(context, unit, intruders, false);
                    if (enemy != null) attack(context, unit, enemy);
                }
                return;
            }
            if (islandOpening && remembersAirThreat(tick) && (guards < 5 || !airThreats.isEmpty())) {
                airRally = null;
                for (OrderableUnit unit : wing) {
                    var waypoint = unit.getCurrentWaypoint();
                    boolean returning = waypoint != null && waypoint.getCommandType() == UnitCommandType.move
                            && distance(waypoint.getTargetX(), waypoint.getTargetY(), home.x, home.y) < 32f;
                    if (!returning && distance(unit.posX, unit.posY, home.x, home.y) > 190f) {
                        context.orders().move(home.x, home.y, unit);
                        combatOrders++;
                    }
                }
                return;
            }
        }
        OrderableUnit scout = wing.stream()
                .max(Comparator.comparingDouble(unit -> distance(unit.posX, unit.posY, home.x, home.y)))
                .orElseThrow();
        int attackSize = profile.mode == Mode.SCREENED && islandOpening ? 3 : profile.attackSize;
        if (wing.size() < attackSize && tick < 14400 && visible.stream().noneMatch(TrainingStrategy::canHitAir)) {
            if (scout.getCurrentWaypoint() == null) {
                PointF goal = airDestination(context, scout, tick);
                if (goal != null) {
                    context.orders().move(goal.x, goal.y, scout);
                    combatOrders++;
                }
            }
            return;
        }

        List<OrderableUnit> raiders = wing;
        BaseUnit aim = visible.stream().filter(enemy -> raiders.stream().anyMatch(unit -> unit.canAttackUnitType(enemy)))
                .min(Comparator.comparingDouble(enemy -> {
                    double score = distance(scout.posX, scout.posY, enemy.posX, enemy.posY) * 0.32;
                    if (canHitAir(enemy)) score -= 450;
                    if (enemy.r().isBuildingUnit()) score -= 380;
                    if (isExtractor(enemy)) score -= 140;
                    if (enemy.r() == UnitTypeEnum.commandCenter) score -= 300;
                    return score;
                })).orElse(null);
        if (aim != null) {
            airRally = null;
            for (OrderableUnit unit : wing) {
                if (unit.canAttackUnitType(aim)) attack(context, unit, aim);
                else {
                    BaseUnit other = target(context, unit, visible, false);
                    if (other != null) attack(context, unit, other);
                }
            }
            return;
        }
        if (airRally == null || tick >= airRallyExpires
                || distance(scout.posX, scout.posY, airRally.x, airRally.y) < 140) {
            Contact known = contacts.values().stream().filter(Contact::structure)
                    .max(Comparator.comparingInt(Contact::tick)).orElse(null);
            airRally = known != null && distance(scout.posX, scout.posY, known.x(), known.y()) > 160
                    ? new PointF(known.x(), known.y()) : airDestination(context, scout, tick);
            if (airRally != null) {
                float length = distance(scout.posX, scout.posY, airRally.x, airRally.y);
                airRallyExpires = tick + Math.max(1800, (int) (length / 0.7f) + 600);
            }
        }
        if (airRally != null) for (OrderableUnit unit : wing) march(context, unit, airRally);
    }

    private PointF airDestination(AiContext context, OrderableUnit scout, int tick) {
        // After contact is lost, include open water in the sweep. A surviving
        // transport can stay outside the vision circles of the islands.
        if (!islandOpening || lastEnemySight > 0 && tick - lastEnemySight >= 2000) {
            return scoutGoal(context, scout, tick);
        }
        PointF chosen = null;
        float best = Float.POSITIVE_INFINITY;
        for (int index = 0; index < landmarks.size(); index++) {
            PointF point = landmarks.get(index);
            short group = GameViewUtils.b(point.x, point.y, UnitMovementType.LAND);
            if (group <= 0 || group == homeLandGroup || tick - explored.getOrDefault(index, -99999) < 2700) {
                continue;
            }
            float range = distance(scout.posX, scout.posY, point.x, point.y);
            if (range < 200) continue;
            float weight = explored.containsKey(index) ? 500 : 0;
            if (range + weight < best) {
                best = range + weight;
                chosen = point;
            }
        }
        return chosen == null ? scoutGoal(context, scout, tick) : chosen;
    }

    private static boolean canHitAir(BaseUnit unit) {
        return unit instanceof OrderableUnit weapon && weapon.canAttack() && weapon.canAttackFlyingUnits();
    }

    private static boolean isAirCounter(BaseUnit unit) {
        return unit.r() != UnitTypeEnum.commandCenter && canHitAir(unit);
    }

    private boolean directRoutedSquad(AiContext context, List<OrderableUnit> army, List<BaseUnit> visible, int tick) {
        List<OrderableUnit> land = army.stream()
                .filter(unit -> unit.getMovementType() == UnitMovementType.LAND).toList();
        if (land.size() < profile.attackSize) return false;
        OrderableUnit forward = land.stream().min(Comparator.comparingDouble(unit -> lastFront == null
                ? -distance(unit.posX, unit.posY, home.x, home.y)
                : distance(unit.posX, unit.posY, lastFront.x, lastFront.y))).orElseThrow();
        BaseUnit front = visible.stream().filter(forward::canAttackUnitType)
                .filter(enemy -> context.canReach(forward, enemy.posX, enemy.posY)
                        || distance(forward.posX, forward.posY, enemy.posX, enemy.posY)
                        <= forward.getEngagementRange(enemy))
                .min(Comparator.comparingDouble(enemy -> {
                    double score = distance(forward.posX, forward.posY, enemy.posX, enemy.posY);
                    if (enemy.objectId == frontId) score -= 130;
                    if (isExtractor(enemy) || enemy.r() == UnitTypeEnum.landFactory) score -= 110;
                    if (isLandDefense(enemy)) score += 95;
                    return score;
                })).orElse(null);
        if (front == null) {
            if (lastFront != null && (tick - lastFrontTick > 2400 || navigation.visible(context, lastFront))) {
                lastFront = null;
            }
            OrderableUnit scout = navigation.scout(context, land, landmarks, lastFront);
            if (scout == null) return false;
            PointF goal = navigation.scoutGoal();
            combatOrders += navigation.march(context, List.of(scout), goal, false);
            PointF cover = navigation.approach(forward, goal, 11, tick);
            if (cover != null) combatOrders += navigation.march(context,
                    land.stream().filter(unit -> unit != scout).toList(), cover, true);
            return true;
        }
        PointF objective = new PointF(front.posX, front.posY);
        if (frontId != front.objectId && (lastFront == null
                || distance(lastFront.x, lastFront.y, objective.x, objective.y) > 210f)) committedFront = false;
        frontId = front.objectId;
        lastFront = objective;
        lastFrontTick = tick;
        PointF rally = navigation.approach(forward, objective, isLandDefense(front) ? 13 : 9, tick);
        if (rally == null) return false;
        long support = land.stream().filter(unit -> unit.currentHealth > unit.maxHealth * 0.42f)
                .filter(unit -> distance(unit.posX, unit.posY, rally.x, rally.y) < 230f).count();
        long enemies = visible.stream().filter(BaseUnit::canAttack)
                .filter(enemy -> distance(enemy.posX, enemy.posY, objective.x, objective.y) < 330f).count();
        if (support >= Math.min(land.size(), Math.max(4, Math.min(8, enemies + 1)))) committedFront = true;
        if (support <= 2 && enemies >= 3) committedFront = false;

        List<OrderableUnit> advancing = new ArrayList<>();
        for (OrderableUnit unit : land) {
            BaseUnit local = visible.stream().filter(unit::canAttackUnitType)
                    .filter(enemy -> distance(unit.posX, unit.posY, enemy.posX, enemy.posY)
                            <= unit.getEngagementRange(enemy))
                    .min(Comparator.comparingDouble(enemy -> enemy == front ? -1f
                            : distance(unit.posX, unit.posY, enemy.posX, enemy.posY))).orElse(null);
            if (local != null) attack(context, unit, local);
            else advancing.add(unit);
        }
        PointF ingress = committedFront ? navigation.approach(forward, objective, 3, tick) : rally;
        if (ingress != null) combatOrders += navigation.march(context, advancing, ingress, true);
        for (OrderableUnit unit : army) {
            if (unit.getMovementType() != UnitMovementType.LAND) directAttack(context, unit, visible, tick);
        }
        return true;
    }

    private void directSquad(AiContext context, List<OrderableUnit> army, List<BaseUnit> visible, int tick) {
        List<BaseUnit> intruders = visible.stream()
                .filter(enemy -> distance(enemy.posX, enemy.posY, home.x, home.y) < 440f).toList();
        if (!intruders.isEmpty()) {
            for (OrderableUnit unit : army) {
                BaseUnit defense = target(context, unit, intruders, false);
                if (interceptInRange(context, unit, intruders, unit, defense, tick, true)) continue;
                if (defense != null) attack(context, unit, defense);
            }
            return;
        }

        OrderableUnit scout = army.stream().min(Comparator.comparingDouble(
                unit -> distance(unit.posX, unit.posY, home.x, home.y) * -1.0)).orElseThrow();
        if (usesLocalRally() && firstMobileContact > 0 && firstMobileContact <= 21600
                && tick >= 6000 && scout.getMovementType() == UnitMovementType.LAND
                && regroupInContact(context, army, visible, scout, tick)) return;
        int attackSize = profile.attackSize;
        if (mustersLandForce() && !islandOpening && tick < 18000 && !launchedLandAttack) {
            attackSize += 5;
            launchedLandAttack = army.size() >= attackSize;
        }
        if (army.size() < attackSize) {
            if (usesRecon() && tick < 21600 && army.size() >= 4) {
                OrderableUnit probe = army.stream().filter(unit -> unit.objectId == reconScoutId)
                        .findFirst().orElse(scout);
                if (probe.getMovementType() == UnitMovementType.LAND && coveredProbe(context, army, probe, visible, tick)) {
                    reconScoutId = probe.objectId;
                    return;
                }
                reconScoutId = -1;
            }
            if (!visible.isEmpty() && scout.currentHealth < scout.maxHealth * 0.72f) {
                march(context, scout, home);
            } else if (scout.getCurrentWaypoint() == null && visible.isEmpty()) {
                PointF next = scoutGoal(context, scout, tick);
                if (next != null) {
                    context.orders().move(next.x, next.y, scout);
                    combatOrders++;
                }
            }
            for (OrderableUnit unit : army) {
                if (unit != scout && distance(unit.posX, unit.posY, home.x, home.y) > 215f) {
                    march(context, unit, home);
                }
            }
            return;
        }

        if (laserStandoff != null) {
            OrderableUnit laser = army.stream().filter(LaserStandoff::isLaser).findFirst().orElse(null);
            if (laser != null) {
                int orders = laserStandoff.cover(context, army, visible, laser);
                if (orders >= 0) {
                    combatOrders += orders;
                    army = army.stream().filter(unit -> unit != laser).toList();
                    if (army.isEmpty()) return;
                }
            }
        }
        if (landBreach != null) {
            var orders = landBreach.coordinate(context, home, army, visible);
            combatOrders += orders.count();
            army = orders.remaining();
            if (army.isEmpty()) return;
        }
        BaseUnit front = target(context, scout, visible, false);
        if (front == null && landSurvey != null) {
            int orders = landSurvey.search(context, home, landmarks, army, attackSize);
            if (orders >= 0) {
                combatOrders += orders;
                for (OrderableUnit unit : army) {
                    if (unit.getMovementType() == UnitMovementType.AIR) directAttack(context, unit, visible, tick);
                }
                return;
            }
        }
        if (front == null && profile.mode == Mode.LAND_RECON_FOLLOW && earlyEngagement(tick)
                && followRecentContact(context, army, scout, tick)) return;
        if (front == null && (assembly == null || tick >= assemblyExpires
                || distance(scout.posX, scout.posY, assembly.x, assembly.y) < 145f)) {
            assembly = scoutGoal(context, scout, tick);
            assemblyExpires = tick + 950;
        }
        if (front == null) {
            if (assembly != null) for (OrderableUnit unit : army) march(context, unit, assembly);
            return;
        }

        PointF objective = new PointF(front.posX, front.posY);
        double defenders = visible.stream().filter(BaseUnit::canAttack)
                .filter(enemy -> distance(enemy.posX, enemy.posY, objective.x, objective.y) < 370f)
                .mapToDouble(enemy -> enemy.r().isBuildingUnit() ? 2.4 : 1.0).sum();
        double ready = army.stream().filter(unit -> unit.currentHealth > unit.maxHealth * 0.42f)
                .mapToDouble(unit -> unit.r().c() >= 750 ? 1.65 :
                        usesMechs() && unit.r() == AiUnits.mechGun() ? 1.5 : 1.0).sum();
        boolean engage = ready > defenders * 1.2 || (tick > 27000 && ready > defenders * 0.9);
        double frontDistance = Math.max(1.0, distance(home.x, home.y, objective.x, objective.y));
        float margin = (float) Math.min(0.55, 360.0 / frontDistance);
        PointF staging = new PointF(objective.x + (home.x - objective.x) * margin,
                objective.y + (home.y - objective.y) * margin);

        for (OrderableUnit unit : army) {
            boolean air = unit.r().o() == UnitMovementType.AIR;
            boolean artillery = AiUnits.isAnyOf(unit.r(), AiUnits.resolve("c_artillery", "artillery"));
            if (interceptInRange(context, unit, visible, unit, front, tick, false)) continue;
            if ((engage || air || artillery) && unit.canAttackUnitType(front)) {
                attack(context, unit, front);
            } else {
                PointF destination = staging;
                if (usesContactRoutes() && contactFireActive(tick)
                        && !context.canReach(unit, staging.x, staging.y)) {
                    PointF alternate = navigation.approach(unit, objective, 16, tick);
                    if (alternate != null) destination = alternate;
                }
                march(context, unit, destination);
            }
        }
    }

    private boolean regroupInContact(AiContext context, List<OrderableUnit> army, List<BaseUnit> visible,
                                     OrderableUnit scout, int tick) {
        List<OrderableUnit> ground = army.stream()
                .filter(unit -> unit.getMovementType() == UnitMovementType.LAND).toList();
        if (ground.size() < 4) return false;
        boolean covered = profile.mode != Mode.LAND_LOCAL_RALLY;
        if (localRally != null && tick < localRallyUntil) {
            List<OrderableUnit> rallying = ground.stream().filter(unit -> localRallyUnits.contains(unit.objectId)).toList();
            if (rallying.isEmpty()) return false;
            if (covered && fireCover(context, ground, visible) < 2) {
                localRallyUntil = tick;
                return false;
            }
            combatOrders += navigation.march(context, rallying, localRally, false);
            for (OrderableUnit unit : army) {
                if (unit.getMovementType() != UnitMovementType.LAND) directAttack(context, unit, visible, tick);
            }
            return true;
        }
        if (profile.mode == Mode.LAND_COVERED_REJOIN && localRally != null && tick < localRallyUntil + 720
                && rejoinAfterRally(context, ground, visible)) return true;
        if (tick < localRallyAgain || distance(scout.posX, scout.posY, home.x, home.y) < 520f) return false;
        localRallyAgain = tick + 180;
        List<OrderableUnit> threats = visible.stream().filter(OrderableUnit.class::isInstance)
                .map(OrderableUnit.class::cast)
                .filter(unit -> CombatMatchup.canFight(unit, scout)
                        && distance(scout.posX, scout.posY, unit.posX, unit.posY) <= unit.getEngagementRange(scout) + 110f)
                .toList();
        if (threats.size() < 3) return false;
        OrderableUnit danger = threats.stream().max(Comparator.comparingDouble(unit ->
                CombatMatchup.pressure(unit, scout))).orElseThrow();
        double localPower = ground.stream()
                .filter(unit -> distance(unit.posX, unit.posY, scout.posX, scout.posY) < 295f)
                .mapToDouble(unit -> CombatMatchup.pressure(unit, danger)).sum();
        double enemyPower = threats.stream().mapToDouble(unit -> CombatMatchup.pressure(unit, scout)).sum();
        if (enemyPower < Math.max(78.0, localPower * 1.48)) return false;

        double centerX = threats.stream().mapToDouble(unit -> unit.posX).average().orElseThrow();
        double centerY = threats.stream().mapToDouble(unit -> unit.posY).average().orElseThrow();
        double away = Math.atan2(scout.posY - centerY, scout.posX - centerX);
        PointF position = null;
        double best = Double.POSITIVE_INFINITY;
        float retreat = covered ? 145f : 285f;
        for (int slot = 0; slot < 9; slot++) {
            double angle = away + slot * Math.PI / 4.5;
            float x = scout.posX + retreat * (float) Math.cos(angle);
            float y = scout.posY + retreat * (float) Math.sin(angle);
            if (!context.canReach(scout, x, y) || distance(x, y, home.x, home.y)
                    > distance(scout.posX, scout.posY, home.x, home.y) + 30f) continue;
            double score = 34.0 * fireExposure(threats, scout, x, y) + distance(x, y, home.x, home.y) * 0.25;
            if (score < best) {
                best = score;
                position = new PointF(x, y);
            }
        }
        if (position == null || fireExposure(threats, scout, position.x, position.y)
                >= fireExposure(threats, scout, scout.posX, scout.posY)) return false;
        PointF rally = position;
        List<OrderableUnit> cover = covered ? ground.stream().filter(unit -> unit.currentHealth >= unit.maxHealth * 0.60f
                && distance(unit.posX, unit.posY, scout.posX, scout.posY) <= 300f
                && immediateThreat(unit, visible) != null).toList() : List.of();
        if (covered && cover.size() < 2) return false;
        List<OrderableUnit> rallying = ground.stream().filter(unit ->
                (distance(unit.posX, unit.posY, scout.posX, scout.posY) <= 420f
                || distance(unit.posX, unit.posY, rally.x, rally.y) <= 240f)
                && context.canReach(unit, rally.x, rally.y)
                && (!covered || !cover.contains(unit)
                    && (unit.currentHealth < unit.maxHealth * 0.60f || immediateThreat(unit, visible) == null))).toList();
        if (rallying.size() < (covered ? 1 : 2)) return false;
        localRally = position;
        localRallyUnits = rallying.stream().map(unit -> unit.objectId).toList();
        localCoverUnits = cover.stream().map(unit -> unit.objectId).toList();
        localRallyUntil = tick + (covered ? 480 : 600);
        localRallyAgain = tick + 1500;
        combatOrders += navigation.march(context, rallying, localRally, false);
        if (covered) fireCover(context, ground, visible);
        System.out.printf("RWAI_LOCAL_RALLY team=%d tick=%d own=%.1f enemy=%.1f%n",
                context.team().teamId, tick, localPower, enemyPower);
        return true;
    }

    private boolean rejoinAfterRally(AiContext context, List<OrderableUnit> ground, List<BaseUnit> visible) {
        List<OrderableUnit> returning = ground.stream().filter(unit -> localRallyUnits.contains(unit.objectId)
                && distance(unit.posX, unit.posY, localRally.x, localRally.y) <= 270f).toList();
        if (returning.isEmpty()) return false;

        OrderableUnit anchor = null;
        BaseUnit target = null;
        float closest = 315f;
        for (OrderableUnit unit : ground) {
            float separation = distance(unit.posX, unit.posY, localRally.x, localRally.y);
            if (separation > closest || localRallyUnits.contains(unit.objectId)
                    || unit.currentHealth < unit.maxHealth * 0.56f) continue;
            BaseUnit threat = immediateThreat(unit, visible);
            if (threat == null) continue;
            anchor = unit;
            target = threat;
            closest = separation;
        }
        if (anchor == null) return false;
        List<OrderableUnit> threats = visible.stream().filter(OrderableUnit.class::isInstance)
                .map(OrderableUnit.class::cast).filter(BaseUnit::canAttack).toList();
        double inward = Math.atan2(home.y - anchor.posY, home.x - anchor.posX);
        OrderableUnit lead = returning.getFirst();
        double step = Math.PI / 5;
        for (double offset : new double[] {0, step, -step, 2 * step, -2 * step}) {
            double angle = inward + offset;
            PointF point = new PointF(anchor.posX + 90f * (float) Math.cos(angle),
                    anchor.posY + 90f * (float) Math.sin(angle));
            if (distance(point.x, point.y, localRally.x, localRally.y) > 200f
                    || fireExposure(threats, lead, point.x, point.y) > 0) continue;
            List<OrderableUnit> joining = returning.stream().filter(unit -> context.canReach(unit, point.x, point.y)
                    && distance(unit.posX, unit.posY, point.x, point.y) >= 43f).toList();
            if (joining.isEmpty()) continue;
            int orders = navigation.march(context, joining, point, true);
            combatOrders += orders;
            attack(context, anchor, target);
            if (orders > 0) {
                System.out.printf("RWAI_LOCAL_REJOIN team=%d tick=%d anchor=%d count=%d%n",
                        context.team().teamId, context.tick(), anchor.objectId, joining.size());
            }
            return true;
        }
        return false;
    }

    private int fireCover(AiContext context, List<OrderableUnit> ground, List<BaseUnit> visible) {
        List<OrderableUnit> shooters = new ArrayList<>();
        List<BaseUnit> targets = new ArrayList<>();
        for (OrderableUnit unit : ground) {
            if (!localCoverUnits.contains(unit.objectId) || unit.currentHealth < unit.maxHealth * 0.43f) continue;
            BaseUnit target = immediateThreat(unit, visible);
            if (target != null) {
                shooters.add(unit);
                targets.add(target);
            }
        }
        if (shooters.size() >= 2) {
            for (int i = 0; i < shooters.size(); i++) attack(context, shooters.get(i), targets.get(i));
        }
        return shooters.size();
    }

    private static BaseUnit immediateThreat(OrderableUnit unit, List<BaseUnit> visible) {
        return visible.stream().filter(enemy -> enemy.canAttack() && CombatMatchup.canFight(unit, enemy)
                && distance(unit.posX, unit.posY, enemy.posX, enemy.posY) <= unit.getEngagementRange(enemy))
                .max(Comparator.comparingDouble(enemy -> CombatMatchup.targetPriority(unit, enemy, unit)))
                .orElse(null);
    }

    private boolean coveredProbe(AiContext context, List<OrderableUnit> army, OrderableUnit scout,
                                 List<BaseUnit> visible, int tick) {
        OrderableUnit cover = army.stream().filter(unit -> unit != scout
                        && unit.getMovementType() == scout.getMovementType() && unit.getMoveSpeed() > 0.75f
                        && unit.currentHealth >= unit.maxHealth * 0.70f
                        && distance(scout.posX, scout.posY, unit.posX, unit.posY) <= 410f)
                .min(Comparator.comparingDouble(unit -> distance(scout.posX, scout.posY, unit.posX, unit.posY)))
                .orElse(null);
        if (cover == null) return false;
        List<BaseUnit> nearby = visible.stream().filter(BaseUnit::canAttack)
                .filter(enemy -> distance(scout.posX, scout.posY, enemy.posX, enemy.posY) <= 310f)
                .toList();
        if (!nearby.isEmpty()) {
            BaseUnit target = nearby.stream().filter(enemy -> !enemy.r().isBuildingUnit()
                            && CombatMatchup.canFight(scout, enemy)
                            && distance(scout.posX, scout.posY, enemy.posX, enemy.posY) <= scout.getEngagementRange(enemy))
                    .max(Comparator.comparingDouble(enemy -> CombatMatchup.targetPriority(scout, enemy, scout)))
                    .orElse(null);
            if (target == null || nearby.size() >= 3 || scout.currentHealth < scout.maxHealth * 0.60f) {
                march(context, scout, home);
                march(context, cover, home);
                return true;
            }
            attack(context, scout, target);
            if (CombatMatchup.canFight(cover, target)
                    && distance(cover.posX, cover.posY, target.posX, target.posY) <= cover.getEngagementRange(target)) {
                attack(context, cover, target);
            } else {
                march(context, cover, new PointF(scout.posX, scout.posY));
            }
        } else {
            if (scout.currentHealth < scout.maxHealth * 0.68f) return false;
            if (scout.getCurrentWaypoint() == null && visible.isEmpty()) {
                PointF next = scoutGoal(context, scout, tick);
                if (next != null) {
                    context.orders().move(next.x, next.y, scout);
                    combatOrders++;
                }
            }
            if (distance(scout.posX, scout.posY, cover.posX, cover.posY) > 145f) {
                PointF spot = new PointF(scout.posX, scout.posY);
                PointF trailing = navigation.approach(cover, spot, 4, tick);
                if (trailing != null) {
                    int orders = navigation.march(context, List.of(cover), trailing, true);
                    combatOrders += orders;
                    reconCoverOrders += orders;
                }
            }
        }
        for (OrderableUnit unit : army) {
            if (unit != scout && unit != cover && distance(unit.posX, unit.posY, home.x, home.y) > 215f) {
                march(context, unit, home);
            }
        }
        return true;
    }

    private boolean followRecentContact(AiContext context, List<OrderableUnit> army, OrderableUnit scout, int tick) {
        if (scout.getMovementType() != UnitMovementType.LAND) return false;
        Contact known = contacts.values().stream().filter(Contact::structure)
                .filter(contact -> tick - contact.tick() <= 1400)
                .filter(contact -> !navigation.visible(context, new PointF(contact.x(), contact.y()))
                        && context.canReach(scout, contact.x(), contact.y())
                        && distance(scout.posX, scout.posY, contact.x(), contact.y()) <= 690f)
                .min(Comparator.comparingDouble(contact ->
                        distance(scout.posX, scout.posY, contact.x(), contact.y()))).orElse(null);
        if (known == null) return false;
        PointF objective = new PointF(known.x(), known.y());
        PointF approach = navigation.approach(scout, objective, 9, tick);
        if (approach == null) return false;
        boolean near = distance(scout.posX, scout.posY, approach.x, approach.y) < 70f;
        int orders = navigation.march(context, near ? army.stream().filter(unit -> unit != scout).toList() : army,
                approach, true);
        PointF observation = near ? navigation.approach(scout, objective, 4, tick) : null;
        if (observation != null) {
            orders += navigation.march(context, List.of(scout), observation, true);
        }
        combatOrders += orders;
        contactFollowOrders += orders;
        return true;
    }

    private boolean interceptInRange(AiContext context, OrderableUnit unit, List<BaseUnit> visible,
                                     OrderableUnit protect, BaseUnit original, int tick, boolean defending) {
        if (!contactFireActive(tick) || unit.getMovementType() == UnitMovementType.AIR) return false;
        // Artillery keeps its assigned siege target unless a mobile threat is
        // inside its own firing envelope and can actually hit the protected unit.
        if (!defending && original != null && isLandDefense(original) && unit.m() > 240f) return false;
        var waypoint = unit.getCurrentWaypoint();
        BaseUnit currentTarget = waypoint != null && waypoint.getCommandType() == UnitCommandType.attack
                ? waypoint.getTargetUnit() : null;
        BaseUnit choice = null;
        double best = Double.NEGATIVE_INFINITY;
        for (BaseUnit candidate : visible) {
            if (!(candidate instanceof OrderableUnit threat) || candidate.r().isBuildingUnit()
                    || !CombatMatchup.canFight(threat, protect) || !CombatMatchup.canFight(unit, threat)
                    || distance(unit.posX, unit.posY, candidate.posX, candidate.posY) > unit.getEngagementRange(candidate)
                    || distance(protect.posX, protect.posY, candidate.posX, candidate.posY)
                    > threat.getEngagementRange(protect) + 85f) continue;
            double score = CombatMatchup.targetPriority(unit, candidate, protect)
                    * (candidate == currentTarget ? 1.14 : 1.0);
            if (score > best) {
                best = score;
                choice = candidate;
            }
        }
        if (choice == null || choice == original) return false;
        if (choice != currentTarget) contactInterceptions++;
        attack(context, unit, choice);
        return true;
    }

    private void march(AiContext context, OrderableUnit unit, PointF destination) {
        var waypoint = unit.getCurrentWaypoint();
        if (waypoint != null && waypoint.getCommandType() == UnitCommandType.attackMove
                && distance(waypoint.getTargetX(), waypoint.getTargetY(), destination.x, destination.y) < 35f) return;
        if (!context.canReach(unit, destination.x, destination.y)) return;
        context.orders().attackMove(destination.x, destination.y, unit);
        combatOrders++;
    }

    private boolean hasLandAccess(AiContext context, OrderableUnit builder) {
        int reachable = 0;
        for (PointF pool : pools) if (context.canReach(builder, pool.x, pool.y)) reachable++;
        return reachable * 3 >= pools.size() * 2;
    }

    private void directAttack(AiContext context, OrderableUnit unit, List<BaseUnit> visible, int tick) {
        BaseUnit target = target(context, unit, visible, false);
        if (target != null) {
            attack(context, unit, target);
        } else if (unit.getCurrentWaypoint() == null || tick % EXPLORE_INTERVAL < 82) {
            Contact known = contacts.values().stream()
                    .filter(contact -> context.canReach(unit, contact.x(), contact.y()))
                    .min(Comparator.comparingDouble(contact -> distance(unit.posX, unit.posY, contact.x(), contact.y())))
                    .orElse(null);
            if (known != null && distance(unit.posX, unit.posY, known.x(), known.y()) > 180f) {
                context.orders().attackMove(known.x(), known.y(), unit);
                combatOrders++;
                return;
            }
            PointF goal = scoutGoal(context, unit, tick);
            if (goal != null) {
                context.orders().attackMove(goal.x, goal.y, unit);
                combatOrders++;
            }
        }
    }

    private void attack(AiContext context, OrderableUnit unit, BaseUnit target) {
        var waypoint = unit.getCurrentWaypoint();
        if (waypoint != null && waypoint.getCommandType() == UnitCommandType.attack
                && waypoint.getTargetUnit() == target) return;
        context.orders().attack(target, unit);
        combatOrders++;
    }

    private BaseUnit target(AiContext context, OrderableUnit unit, List<BaseUnit> visible, boolean defend) {
        boolean flying = unit.r().o() == UnitMovementType.AIR;
        return visible.stream().filter(unit::canAttackUnitType)
                .filter(enemy -> !defend || distance(enemy.posX, enemy.posY, home.x, home.y) < 250f)
                .filter(enemy -> distance(unit.posX, unit.posY, enemy.posX, enemy.posY) < 360f
                        || context.canReach(unit, enemy.posX, enemy.posY))
                .min(Comparator.comparingDouble(enemy -> {
                    float d = distance(unit.posX, unit.posY, enemy.posX, enemy.posY);
                    if (defend || rushes()) return d;
                    if (isExtractor(enemy)) return d - 220;
                    if (enemy.r().isBuildingUnit() && enemy.canAttack()) return d + (flying ? 320 : 160);
                    return d;
                })).orElse(null);
    }

    private PointF scoutGoal(AiContext context, OrderableUnit unit, int tick) {
        PointF selected = null;
        double best = Double.POSITIVE_INFINITY;
        boolean useFlank = unit.r().o() == UnitMovementType.AIR && (nextAirGroup++ & 1) == 0;
        for (int index = 0; index < landmarks.size(); index++) {
            PointF pool = landmarks.get(index);
            int last = explored.getOrDefault(index, -99999);
            if (tick - last < EXPLORE_INTERVAL || !context.canReach(unit, pool.x, pool.y)) continue;
            float range = distance(unit.posX, unit.posY, pool.x, pool.y);
            if (range < EXPLORED_RADIUS) continue;
            float fromHome = distance(pool.x, pool.y, home.x, home.y);
            double prior = fromHome > 630 ? -220 : 140;
            double score = (useFlank ? -0.28 : 0.43) * range + prior + random.nextDouble(47f);
            if (score < best) {
                best = score;
                selected = pool;
            }
        }
        return selected;
    }

    private boolean capturePool(AiContext context, OrderableUnit builder,
                                List<OrderableUnit> own, List<BaseUnit> enemy, boolean canExpand) {
        UnitType extractor = AiUnits.extractorT1();
        if (extractor == null || context.credits() < extractor.c()) return false;
        List<PointF> targets = new ArrayList<>(pools);
        targets.sort(Comparator.comparingDouble(pool -> distance(pool.x, pool.y, builder.posX, builder.posY)));
        for (PointF pool : targets) {
            if (own.stream().anyMatch(unit -> isExtractor(unit) && atPool(unit, pool))
                    || enemy.stream().anyMatch(unit -> distance(unit.posX, unit.posY, pool.x, pool.y) < 125f)) continue;
            float range = distance(builder.posX, builder.posY, pool.x, pool.y);
            if (range < 290f
                    && context.orders().tryBuildBuilding(extractor, pool.x, pool.y, builder)) {
                economyOrders++;
                return true;
            }
            if (canExpand && range >= 290f && range < 670f && context.canReach(builder, pool.x, pool.y)) {
                context.orders().move(pool.x, pool.y, builder);
                economyOrders++;
                return true;
            }
        }
        return false;
    }

    private boolean placeMechFactory(AiContext context, List<OrderableUnit> own, UnitType factory,
                                     MechOpeningAudit audit) {
        for (OrderableUnit builder : own) {
            if (builder.r().l() && builder.canExecuteMovementCommands() && builder.getCurrentWaypoint() == null
                    && distance(builder.posX, builder.posY, home.x, home.y) <= 510f
                    && buildNear(context, builder, factory, 116f, audit)) return true;
        }
        return false;
    }

    private boolean buildNear(AiContext context, OrderableUnit builder, UnitType type, float radius) {
        return buildNear(context, builder, type, radius, null);
    }

    private boolean buildNear(AiContext context, OrderableUnit builder, UnitType type, float radius,
                              MechOpeningAudit audit) {
        if (type == null || context.credits() < type.c()) return false;
        float direction = (float) random.nextDouble(2.0 * Math.PI);
        boolean align = profile.mode == Mode.LAND_MECH_GRID_ORDER && type == AiUnits.mechFactory();
        for (int index = 0; index < 12; index++) {
            double angle = direction + index * Math.PI / 6.0;
            float x = builder.posX + radius * (float) Math.cos(angle);
            float y = builder.posY + radius * (float) Math.sin(angle);
            if (align) {
                PointF center = MechFactoryAssignment.constructionPoint(type, x, y);
                x = center.x;
                y = center.y;
            }
            if (!context.canReach(builder, x, y)) continue;
            boolean ordered = context.orders().tryBuildBuilding(type, x, y, builder);
            if (audit != null) audit.slot(ordered || context.canPlaceBuilding(type, x, y));
            if (ordered) {
                if (audit != null) audit.order(context, builder, type, x, y);
                economyOrders++;
                return true;
            }
        }
        return false;
    }

    private boolean queue(AiContext context, UnitType type, OrderableUnit factory) {
        if (type == null || !context.orders().tryProduceUnit(type, factory)) return false;
        economyOrders++;
        return true;
    }

    private static boolean combat(OrderableUnit unit) {
        return unit.canExecuteMovementCommands() && AiUnits.isCombatUnit(unit);
    }

    private static boolean atPool(BaseUnit unit, PointF pool) {
        return distance(unit.posX, unit.posY, pool.x, pool.y) < POOL_RADIUS;
    }

    private static boolean isExtractor(BaseUnit unit) {
        return unit.r() == UnitTypeEnum.extractor || unit.r().p();
    }

    private static int countExtractors(List<OrderableUnit> units) {
        return (int) units.stream().filter(TrainingStrategy::isExtractor).count();
    }

    private static int count(List<OrderableUnit> units, UnitType type) {
        return (int) units.stream().filter(unit -> unit.r() == type).count();
    }

    private static float distance(float x, float y, float a, float b) {
        return (float) Math.hypot(x - a, y - b);
    }

    @Override
    public void onStop(AiContext context) {
        if (navigation != null) {
            System.out.printf("RWAI_ROUTE_STOP team=%d detours=%d%n", context.team().teamId, navigation.detours());
        }
        System.out.printf("RWAI_POLICY team=%d economy_orders=%d combat_orders=%d peak_army=%d%n",
                context.team().teamId, economyOrders, combatOrders, peakArmy);
    }
}
