package com.corrodinggames.rts.game.ai.custom.training;

import com.corrodinggames.rts.game.ai.custom.util.AiUnits;
import com.corrodinggames.rts.game.ai.strategy.AiContext;
import com.corrodinggames.rts.game.units.BaseUnit;
import com.corrodinggames.rts.game.units.OrderableUnit;
import com.corrodinggames.rts.game.units.UnitCommandType;
import com.corrodinggames.rts.game.units.UnitMovementType;
import com.corrodinggames.rts.game.units.UnitType;
import com.corrodinggames.rts.game.units.UnitTypeEnum;
import com.corrodinggames.rts.game.units.buildings.FactoryQueueInterface;

import java.util.List;

/** Uses visible targets and available native production to select an army mix. */
final class CombinedArmsProduction {
    enum Plan { GROUND, AIR, DROP, REACTIVE }

    record Threats(int lightGround, boolean groupedGround, int air, int airDefenses, boolean fortified,
                   boolean shortRangeTowers) {
        static Threats observe(List<BaseUnit> visible) {
            List<BaseUnit> light = visible.stream().filter(unit -> unit.canAttack() && !unit.r().isBuildingUnit()
                    && unit.getMovementType() != UnitMovementType.AIR && unit.maxHealth < 360f).toList();
            boolean grouped = light.size() >= 5 && light.stream().anyMatch(unit -> light.stream()
                    .filter(other -> Math.hypot(unit.posX - other.posX, unit.posY - other.posY) <= 135f)
                    .limit(5).count() == 5);
            int air = (int) visible.stream().filter(unit -> unit.getMovementType() == UnitMovementType.AIR
                    && unit.canAttack() && !unit.r().isBuildingUnit()).count();
            int defense = (int) visible.stream().filter(unit -> unit instanceof OrderableUnit armed
                    && unit.r().isBuildingUnit() && unit.r() != UnitTypeEnum.commandCenter
                    && unit.canAttack() && armed.canAttackFlyingUnits()).count();
            boolean fortified = visible.stream().filter(unit -> unit instanceof OrderableUnit armed
                    && unit.r().isBuildingUnit() && unit.r() != UnitTypeEnum.commandCenter
                    && unit.canAttack() && armed.canAttackSurfaceUnits()).limit(2).count() == 2;
            boolean shortRangeTowers = fortified && visible.stream().anyMatch(LaserStandoff::isShortTower);
            return new Threats(light.size(), grouped, air, defense, fortified, shortRangeTowers);
        }
    }

    private final Plan plan;
    private final boolean reserveAgainstForts;
    private final boolean laserAgainstForts;
    private int saveLandUntil;
    private boolean landSavingUsed;
    private int saveLaserUntil;
    private boolean laserSavingUsed;

    CombinedArmsProduction(Plan plan, boolean reserveAgainstForts, boolean laserAgainstForts) {
        this.plan = plan;
        this.reserveAgainstForts = reserveAgainstForts;
        this.laserAgainstForts = laserAgainstForts;
    }

    UnitType additionalFactory(AiContext context, List<OrderableUnit> own, Threats threat,
                               int mines, int army, boolean homeThreat) {
        if (plan == Plan.REACTIVE && mines >= 1 && army >= 5 && count(own, UnitTypeEnum.landFactory) > 0) {
            if (threat.air >= 2 && threat.lightGround < 3 && affordableFactory(context, own, UnitTypeEnum.airFactory)) {
                return UnitTypeEnum.airFactory;
            }
            UnitType mech = AiUnits.mechFactory();
            if (!homeThreat && threat.lightGround >= 4 && count(own, AiUnits.mechFactoryT2()) == 0
                    && affordableFactory(context, own, mech)) return mech;
        }
        if (homeThreat || mines < 2 || army < 5 || count(own, UnitTypeEnum.landFactory) < 1) return null;
        long heavies = count(own, UnitTypeEnum.heavyTank);
        UnitType airFactory = UnitTypeEnum.airFactory;
        if ((threat.air > 0 || airWing() && threat.fortified && threat.airDefenses <= 1 && heavies >= 2)
                && affordableFactory(context, own, airFactory)) return airFactory;
        UnitType mech = AiUnits.mechFactory();
        if (plan == Plan.GROUND && threat.lightGround >= 4 && heavies >= 2 && count(own, AiUnits.mechFactoryT2()) == 0
                && affordableFactory(context, own, mech)) return mech;
        UnitType experimental = UnitTypeEnum.experimentalLandFactory;
        if (plan == Plan.DROP && army >= 10 && mines >= 3 && heavies >= 3 && threat.airDefenses <= 1
                && context.credits() >= experimental.c() + 4200 && affordableFactory(context, own, experimental)) {
            return experimental;
        }
        return null;
    }

    boolean produce(AiContext context, List<OrderableUnit> own, Threats threat,
                    int mines, int army, boolean homeThreat) {
        int tick = context.tick();
        long heavies = count(own, UnitTypeEnum.heavyTank);
        for (OrderableUnit factory : own) {
            if (!idle(factory)) continue;
            if (factory.r() == UnitTypeEnum.landFactory) {
                boolean t2 = factory.getUpgradeLevel() >= 2;
                if (t2 && laserAgainstForts && threat.shortRangeTowers && threat.air == 0
                        && mines >= 2 && army >= 6 && heavies >= 1 && !homeThreat
                        && produceLaser(context, own, factory)) return true;
                if (t2 && heavies < Math.max(4, Math.min(10, army / 2))
                        && produce(context, UnitTypeEnum.heavyTank, factory)) return true;
                int price = UnitTypeEnum.landFactory.getUpgradeCost(2);
                if (!t2 && !homeThreat && mines >= 2 && army >= 6
                        && own.stream().noneMatch(unit -> unit.r() == UnitTypeEnum.landFactory && unit.getUpgradeLevel() >= 2)) {
                    if (context.credits() >= price && context.orders().tryUpgrade(factory, null)) {
                        event(context, "LAND_T2", UnitTypeEnum.landFactory);
                        landSavingUsed = true;
                        return true;
                    }
                    boolean reserve = reserveAgainstForts ? threat.fortified && threat.air == 0 && mines >= 3 && army >= 8
                            : army >= 7 && context.credits() >= price * 0.62;
                    if (reserve && !landSavingUsed) {
                        saveLandUntil = tick + (reserveAgainstForts ? 3000 : 1440);
                        landSavingUsed = true;
                        if (reserveAgainstForts) event(context, "LAND_RESERVE", UnitTypeEnum.landFactory);
                    }
                    if (tick < saveLandUntil && (!reserveAgainstForts || threat.air == 0)) return true;
                }
            }
            if (factory.r() == UnitTypeEnum.airFactory && airProduction(context, own, threat, factory, homeThreat)) return true;
            if (factory.r() == AiUnits.mechFactory() && threat.lightGround >= 4) {
                if (!homeThreat && heavies >= 3 && context.credits() >= 4400
                        && context.orders().tryUpgrade(factory, AiUnits.mechFactoryT2())) {
                    event(context, "MECH_T2", AiUnits.mechFactoryT2());
                    return true;
                }
                if (count(own, AiUnits.mechGun()) < 3 && produce(context, AiUnits.mechGun(), factory)) return true;
            }
            if (factory.r() == AiUnits.mechFactoryT2() && threat.lightGround >= 4) {
                if (threat.groupedGround && count(own, AiUnits.mechFlame()) == 0
                        && produce(context, AiUnits.mechFlame(), factory)) return true;
                if (count(own, AiUnits.mechMinigun()) < 2 && produce(context, AiUnits.mechMinigun(), factory)) return true;
                if (count(own, AiUnits.mechGun()) < 3 && produce(context, AiUnits.mechGun(), factory)) return true;
            }
            if (plan == Plan.DROP && factory.r() == UnitTypeEnum.experimentalLandFactory && !homeThreat) {
                UnitType fortress = AiUnits.resolve("experimentalDropship");
                if (count(own, fortress) == 0 && produce(context, fortress, factory)) return true;
            }
        }
        return false;
    }

    private boolean produceLaser(AiContext context, List<OrderableUnit> own, OrderableUnit factory) {
        UnitType laser = AiUnits.resolve("c_laserTank", "laserTank");
        if (laser == null || count(own, laser) > 0
                || own.stream().anyMatch(unit -> unit != factory && unit.r() == UnitTypeEnum.landFactory
                        && unit.getUpgradeLevel() >= 2 && !idle(unit))) return false;
        if (produce(context, laser, factory)) {
            laserSavingUsed = true;
            return true;
        }
        if (!laserSavingUsed && context.credits() >= laser.c() * 0.55) {
            saveLaserUntil = context.tick() + 1620;
            laserSavingUsed = true;
            event(context, "LASER_RESERVE", laser);
        }
        return context.tick() < saveLaserUntil;
    }

    private boolean airProduction(AiContext context, List<OrderableUnit> own, Threats threat,
                                  OrderableUnit factory, boolean homeThreat) {
        UnitType heavy = AiUnits.heavyInterceptor();
        UnitType light = AiUnits.resolve("c_interceptor", "interceptor");
        UnitType airship = AiUnits.resolve("missileAirship");
        if (factory.getUpgradeLevel() >= 2) {
            if (threat.air > 0 && count(own, heavy) < Math.min(6, threat.air + 1) && produce(context, heavy, factory)) return true;
            return airWing() && !homeThreat && count(own, airship) < 5
                    && threat.airDefenses < 3 && produce(context, airship, factory);
        }
        if ((threat.air > 0 || airWing()) && !homeThreat
                && context.orders().tryUpgrade(factory, null)) {
            event(context, "AIR_T2", UnitTypeEnum.airFactory);
            return true;
        }
        return threat.air > 0 && count(own, light) < 3 && produce(context, light, factory);
    }

    private static boolean affordableFactory(AiContext context, List<OrderableUnit> own, UnitType factory) {
        return factory != null && context.credits() >= factory.c() + 420 && count(own, factory) == 0
                && own.stream().noneMatch(unit -> {
                    var order = unit.getCurrentWaypoint();
                    return order != null && order.getCommandType() == UnitCommandType.build && order.getBuildUnitType() == factory;
                });
    }

    private boolean airWing() {
        return plan == Plan.AIR || plan == Plan.REACTIVE;
    }

    private static boolean produce(AiContext context, UnitType type, OrderableUnit factory) {
        if (type == null || !context.orders().tryProduceUnit(type, factory)) return false;
        event(context, "UNIT", type);
        return true;
    }

    private static boolean idle(OrderableUnit factory) {
        return factory instanceof FactoryQueueInterface queue && queue.dy() && factory.buildProgress >= 1f;
    }

    private static long count(List<OrderableUnit> units, UnitType type) {
        return units.stream().filter(unit -> unit.r() == type).count();
    }

    private static void event(AiContext context, String event, UnitType type) {
        System.out.printf("RWAI_COMBINED_%s team=%d tick=%d type=%s%n", event, context.team().teamId, context.tick(), type.v());
    }
}
