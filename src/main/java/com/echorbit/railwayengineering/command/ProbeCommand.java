package com.echorbit.railwayengineering.command;

import com.echorbit.railwayengineering.CreateRailwayEngineering;
import com.echorbit.railwayengineering.block.ControlledRetarderTrackBlock;
import com.echorbit.railwayengineering.block.DriverCabBlock;
import com.echorbit.railwayengineering.block.RetarderPotBlock;
import com.echorbit.railwayengineering.block.RetarderTrackBlock;
import com.echorbit.railwayengineering.block.TrainGearboxBlock;
import com.echorbit.railwayengineering.blockentity.AtcUnitBlockEntity;
import com.echorbit.railwayengineering.blockentity.ControlledRetarderTrackBlockEntity;
import com.echorbit.railwayengineering.blockentity.DriverCabBlockEntity;
import com.echorbit.railwayengineering.blockentity.PointMachineBlockEntity;
import com.echorbit.railwayengineering.logic.SimuRailBridge;
import com.echorbit.railwayengineering.blockentity.RetarderPotBlockEntity;
import com.echorbit.railwayengineering.blockentity.RetarderTrackBlockEntity;
import com.echorbit.railwayengineering.blockentity.TrainGearboxBlockEntity;
import com.echorbit.railwayengineering.logic.Consist;
import com.echorbit.railwayengineering.logic.DriveControls;
import com.echorbit.railwayengineering.logic.ProbeReport;
import com.echorbit.railwayengineering.logic.SableBogeys;
import com.echorbit.railwayengineering.logic.rail.BlockNetwork;
import com.echorbit.railwayengineering.logic.rail.BlockSection;
import com.echorbit.railwayengineering.logic.rail.PointMachineIndex;
import com.echorbit.railwayengineering.logic.rail.RouteTable;
import com.echorbit.railwayengineering.logic.rail.RunFile;
import com.echorbit.railwayengineering.logic.rail.StationIndex;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.event.RegisterCommandsEvent;

/**
 * {@code /create_railway_engineering pot probe}: print what the nearest retarder "sees".
 *
 * <p>When a retarder applies no force there are only three reasons: no train nearby, the speed read wrong
 * (SimuRail's unit is not blocks per tick), or SimuRail's brake override not bound. This command lists all three
 * at once, so nothing has to be guessed.
 *
 * <p>{@code /create_railway_engineering gearbox probe} does the same for the gearbox, and answers a narrower
 * question with more precision: of the four things that have to be true - the input turning, the output reaching
 * a bogey, the source supplying capacity, and this gearbox standing inside the same Sable sub-level the bogey
 * lives in - which one is not. A train gearbox is buried inside a car, and its two ends look alike from outside;
 * a report is worth more there than any amount of staring at a light.
 */
public final class ProbeCommand {
    /** Probe radius (blocks), diagonals included: one device per block in a yard, so 8 is enough to reach the one at hand. */
    private static final int RADIUS = 8;

    /** Prefix of the gearbox probe's language keys, kept next to the device name it describes. */
    private static final String GEARBOX = "command.create_railway_engineering.gearbox.";

    /** Prefix of the cab probe's language keys. */
    private static final String CAB = "command.create_railway_engineering.cab.";

    private ProbeCommand() {
    }

    public static void register(RegisterCommandsEvent event) {
        event.getDispatcher().register(
                Commands.literal(CreateRailwayEngineering.MODID)
                        .then(Commands.literal("pot")
                                .then(Commands.literal("probe")
                                        .executes(ctx -> probe(ctx.getSource()))))
                        .then(Commands.literal("gearbox")
                                .then(Commands.literal("probe")
                                        .executes(ctx -> gearboxProbe(ctx.getSource()))))
                        .then(Commands.literal("cab")
                                .then(Commands.literal("probe")
                                        .executes(ctx -> cabProbe(ctx.getSource())))
                                .then(Commands.literal("exhaust")
                                        .executes(ctx -> cabExhaust(ctx.getSource())))
                                .then(Commands.literal("swap")
                                        .requires(source -> source.hasPermission(2))
                                        .executes(ctx -> cabSwap(ctx.getSource()))))
                        .then(Commands.literal("sections")
                                .executes(ctx -> sections(ctx.getSource())))
                        .then(Commands.literal("lead")
                                .executes(ctx -> lead(ctx.getSource())))
                        .then(Commands.literal("routes")
                                .executes(ctx -> routes(ctx.getSource())))
                        .then(Commands.literal("stations")
                                .executes(ctx -> stations(ctx.getSource())))
                        .then(Commands.literal("trace")
                                .executes(ctx -> trace(ctx.getSource()))
                                .then(Commands.literal("switches")
                                        .executes(ctx -> switches(ctx.getSource())))
                                .then(Commands.literal("machines")
                                        .executes(ctx -> machines(ctx.getSource())))
                                .then(Commands.literal("log")
                                        .executes(ctx -> runLog(ctx.getSource()))
                                        .then(Commands.literal("on")
                                                .executes(ctx -> runLogSwitch(ctx.getSource(), true)))
                                        .then(Commands.literal("off")
                                                .executes(ctx -> runLogSwitch(ctx.getSource(), false))))));
    }

    private static int probe(CommandSourceStack src) {
        BlockPos origin = BlockPos.containing(src.getPosition());
        ServerLevel level = src.getLevel();
        BlockPos best = null;
        double bestDist = Double.MAX_VALUE;
        for (BlockPos p : BlockPos.betweenClosed(
                origin.offset(-RADIUS, -4, -RADIUS), origin.offset(RADIUS, 4, RADIUS))) {
            var block = level.getBlockState(p).getBlock();
            if (block instanceof RetarderPotBlock || block instanceof RetarderTrackBlock
                    || block instanceof ControlledRetarderTrackBlock) {
                double d = p.distSqr(origin);
                if (d < bestDist) {
                    bestDist = d;
                    best = p.immutable();
                }
            }
        }
        if (best == null) {
            src.sendFailure(Component.translatable(ProbeReport.KEY + "none", RADIUS));
            return 0;
        }
        var state = level.getBlockState(best);
        var lines = state.getBlock() instanceof ControlledRetarderTrackBlock
                ? ControlledRetarderTrackBlockEntity.probe(level, best, state)
                : state.getBlock() instanceof RetarderTrackBlock
                        ? RetarderTrackBlockEntity.probe(level, best, state)
                        : RetarderPotBlockEntity.probe(level, best, state);
        for (Component line : lines) {
            src.sendSuccess(() -> line, false);
        }
        return 1;
    }

    private static int gearboxProbe(CommandSourceStack src) {
        ServerLevel level = src.getLevel();
        // A machine on a car is not at the world coordinate it appears to be. A sub-level keeps its
        // blocks in a plot and only moves the pose, so sweeping the yard around the caller's world
        // position cannot see the gearbox they are standing at - and on a car, that is every gearbox.
        // Sable's own answer about which car the caller is on is the only reliable way in; the world
        // sweep stays as the second chance, for a gearbox that is genuinely standing in the world.
        UUID car = carOf(src);
        TrainGearboxBlockEntity found = car != null
                ? firstInCar(level, car, TrainGearboxBlockEntity.class)
                : nearestAround(level, BlockPos.containing(src.getPosition()),
                        TrainGearboxBlock.class, TrainGearboxBlockEntity.class);
        if (found == null) {
            if (car != null) {
                src.sendFailure(Component.translatable(GEARBOX + "car.none", shortId(car)));
            } else {
                src.sendFailure(Component.translatable(GEARBOX + "none", RADIUS));
            }
            return 0;
        }
        TrainGearboxBlockEntity gearbox = found;
        BlockPos pos = gearbox.getBlockPos();
        src.sendSuccess(() -> Component.translatable(GEARBOX + "header", pos.toShortString()), false);
        // Which level the gearbox actually landed in, because that is the whole question on a car:
        // a gearbox bolted into the sub-level and a gearbox standing at the same world coordinates
        // look identical from outside and behave completely differently.
        src.sendSuccess(() -> gearbox.onCar()
                ? Component.translatable(GEARBOX + "mount.car", gearbox.carBogeys())
                : Component.translatable(GEARBOX + "mount.world"), false);
        // The car's own block list, printed because every "it cannot see the machine" report comes
        // down to this map being empty, partial, or keyed differently from what the caller expects.
        if (car != null) {
            Map<BlockPos, BlockEntity> blocks = SableBogeys.blocksBySubLevel(level).getOrDefault(car, Map.of());
            final int count = blocks.size();
            final int boxes = (int) blocks.values().stream()
                    .filter(be -> be instanceof TrainGearboxBlockEntity)
                    .count();
            src.sendSuccess(() -> Component.translatable(GEARBOX + "car", shortId(car), count, boxes), false);
        }
        // The dump itself is a literal on purpose: it is a machine-readable line of numbers for a bug
        // report, not text a player is meant to read, and translating field names would make two bug
        // reports disagree about what the columns are.
        src.sendSuccess(() -> Component.literal(gearbox.describe()), false);
        return 1;
    }

    /**
     * {@code /create_railway_engineering cab probe}: what the nearest desk sees, including its car.
     *
     * <p>Added because a desk is the one machine whose whole job is finding a gearbox, and the two
     * ways that can fail - the desk is not in the car the player thinks it is, or the car's block map
     * came back empty - are invisible from the goggle lines, which only say "no gearbox".
     */
    private static int cabProbe(CommandSourceStack src) {
        ServerLevel level = src.getLevel();
        UUID car = carOf(src);
        DriverCabBlockEntity found = car != null
                ? firstInCar(level, car, DriverCabBlockEntity.class)
                : nearestAround(level, BlockPos.containing(src.getPosition()),
                        DriverCabBlock.class, DriverCabBlockEntity.class);
        if (found == null) {
            if (car != null) {
                src.sendFailure(Component.translatable(CAB + "car.none", shortId(car)));
            } else {
                src.sendFailure(Component.translatable(CAB + "none", RADIUS));
            }
            return 0;
        }
        DriverCabBlockEntity cab = found;
        src.sendSuccess(() -> Component.translatable(CAB + "header", cab.getBlockPos().toShortString()), false);
        src.sendSuccess(() -> Component.literal(cab.describe()), false);
        if (car != null) {
            Map<BlockPos, BlockEntity> blocks = SableBogeys.blocksBySubLevel(level).getOrDefault(car, Map.of());
            final int count = blocks.size();
            final int boogies = (int) blocks.values().stream()
                    .filter(be -> be instanceof TrainGearboxBlockEntity)
                    .count();
            src.sendSuccess(() -> Component.translatable(CAB + "car", shortId(car), count, boogies), false);
        }
        return 1;
    }

    /**
     * {@code /create_railway_engineering cab swap}: make this end the Ⅰ end and the other the Ⅱ.
     *
     * <p>The end a number plate goes on is the player's call, not a fact about the blueprint, and
     * this command exists so that call can be made before the automatic train control block has a
     * panel to make it on. Refusals are reported rather than silent: an operator who has just been
     * told "no" needs to know which of the interlocks stopped him.
     */
    private static int cabSwap(CommandSourceStack src) {
        ServerLevel level = src.getLevel();
        UUID car = carOf(src);
        DriverCabBlockEntity found = car != null
                ? firstInCar(level, car, DriverCabBlockEntity.class)
                : nearestAround(level, BlockPos.containing(src.getPosition()),
                        DriverCabBlock.class, DriverCabBlockEntity.class);
        if (found == null) {
            if (car != null) {
                src.sendFailure(Component.translatable(CAB + "car.none", shortId(car)));
            } else {
                src.sendFailure(Component.translatable(CAB + "none", RADIUS));
            }
            return 0;
        }
        if (!found.swapEnds()) {
            src.sendFailure(Component.translatable(CAB + "swap.refused"));
            return 0;
        }
        // Both ends were renumbered, so report the one the caller is looking at rather than a guess
        // at "this end": the probe chooses the same desk the same way, and the two must agree.
        src.sendSuccess(() -> Component.translatable(CAB + "swap.done",
                found.displayName(), DriveControls.endName(found.endIndex())), true);
        return 1;
    }

    /**
     * {@code /create_railway_engineering cab exhaust}: what the desk is doing to the locomotive's
     * stacks and fan, and which blocks it found.
     *
     * <p>Added because the governor drives another mod's blocks, and every way that fails looks the
     * same from outside: a stack that is not on the car, a stack that is being read as a fan, a stack
     * the player has wired to a lever, and a curve that is simply producing a low duty all end in
     * "there is less smoke than I expected". The line says which.
     */
    private static int cabExhaust(CommandSourceStack src) {
        ServerLevel level = src.getLevel();
        UUID car = carOf(src);
        DriverCabBlockEntity found = car != null
                ? firstInCar(level, car, DriverCabBlockEntity.class)
                : nearestAround(level, BlockPos.containing(src.getPosition()),
                        DriverCabBlock.class, DriverCabBlockEntity.class);
        if (found == null) {
            if (car != null) {
                src.sendFailure(Component.translatable(CAB + "car.none", shortId(car)));
            } else {
                src.sendFailure(Component.translatable(CAB + "none", RADIUS));
            }
            return 0;
        }
        DriverCabBlockEntity cab = found;
        src.sendSuccess(() -> Component.literal(cab.exhaust().describe()), false);
        src.sendSuccess(() -> Component.literal(cab.exhaust().ports()), false);
        return 1;
    }

    /**
     * {@code /create_railway_engineering sections}: the block partition around the caller.
     *
     * <p>A partition is derived from the graph, so a wrong answer here is a wrong answer about the
     * railway rather than about a block somebody placed - and it is invisible: two trains that stop
     * for no reason look exactly like two trains with a bug. The dump is a literal on purpose, like
     * the gearbox's: numbers for a bug report, not prose for a player.
     */
    private static int sections(CommandSourceStack src) {
        ServerLevel level = src.getLevel();
        var at = src.getPosition();
        int count = BlockNetwork.count(level);
        src.sendSuccess(() -> Component.literal("blocks: " + count), false);
        BlockSection section = BlockNetwork.at(level, at.x, at.y, at.z);
        if (section == null) {
            src.sendSuccess(() -> Component.literal("here: none - not on a track this dimension knows"),
                    false);
            return 0;
        }
        src.sendSuccess(() -> Component.literal(String.format(Locale.ROOT,
                "here: %s len=%.1f edges=%d ends=%d/%d loop=%s", section.name(), section.length(),
                section.edges(), section.endA(), section.endB(), section.loop())), false);
        BlockNetwork.State state = BlockNetwork.state(level, section.id(), Set.of());
        src.sendSuccess(() -> Component.literal("occupants: " + state.cars()
                + " foreign=" + state.foreign()), false);
        return 1;
    }

    /**
     * {@code /create_railway_engineering lead}: who drives the train this desk stands on, and why.
     *
     * <p>The one question a double-headed train can get wrong in total silence. Three different
     * things decide it - which desk carries the claim, how the coupling graph groups the cars, and
     * which end the authority was left at - and from the cab all three look alike: a helper that
     * refuses to take the train. The dump prints each of them, so a report can name the one that is
     * wrong instead of the symptom. Literals on purpose, like the sections dump.
     */
    private static int lead(CommandSourceStack src) {
        ServerLevel level = src.getLevel();
        UUID car = carOf(src);
        DriverCabBlockEntity found = car != null
                ? firstInCar(level, car, DriverCabBlockEntity.class)
                : nearestAround(level, BlockPos.containing(src.getPosition()),
                        DriverCabBlock.class, DriverCabBlockEntity.class);
        if (found == null) {
            if (car != null) {
                src.sendFailure(Component.translatable(CAB + "car.none", shortId(car)));
            } else {
                src.sendFailure(Component.translatable(CAB + "none", RADIUS));
            }
            return 0;
        }
        Consist.Info info = Consist.of(level, found);
        src.sendSuccess(() -> Component.literal(String.format(Locale.ROOT,
                "consist: %d engine(s), %d desk(s), %d car(s)", info.size(),
                info.cabs().size(), info.subLevels().size())), false);
        DriverCabBlockEntity lead = info.lead();
        src.sendSuccess(() -> Component.literal("lead: " + (lead == null ? "none"
                : lead.displayName() + " " + lead.getBlockPos().toShortString()
                        + " end=" + lead.endIndex() + " active=" + lead.isActiveEnd())), false);
        for (DriverCabBlockEntity cab : info.cabs()) {
            UUID at = info.cars().get(cab);
            src.sendSuccess(() -> Component.literal(String.format(Locale.ROOT,
                    "  %s %s car=%s end=%d claim=%s active=%s drives=%s",
                    cab.displayName(), cab.getBlockPos().toShortString(),
                    at == null ? "none" : shortId(at), cab.endIndex(),
                    cab.claimsLead() ? "yes" : "no", cab.isActiveEnd() ? "yes" : "no",
                    info.isLead(cab) ? "yes" : "no")), false);
        }
        // What each engine's drive line is doing. The window prints one percentage per engine, and a
        // percentage alone cannot say whether two of them differ because the forces differ or
        // because the sources do.
        for (DriverCabBlockEntity engine : info.engines()) {
            src.sendSuccess(() -> Component.literal("  engine " + engine.displayName() + " "
                    + engine.driveReport()), false);
        }
        // The graph the grouping was read from. A car that is coupled in the world but absent here
        // is the case nothing else can report: the coupling itself is what the consist is.
        Map<UUID, Set<UUID>> links = SableBogeys.couplerLinks(level);
        for (UUID one : info.subLevels()) {
            StringBuilder text = new StringBuilder();
            for (UUID other : links.getOrDefault(one, Set.of())) {
                text.append(text.isEmpty() ? "" : ",").append(shortId(other));
            }
            src.sendSuccess(() -> Component.literal("  car " + shortId(one) + " coupled to "
                    + (text.isEmpty() ? "nothing" : text)), false);
        }
        return 1;
    }

    /**
     * {@code /create_railway_engineering stations}: every named stop near the caller, with the road
     * it stands on.
     *
     * <p>Written for the question "why is this station offering one way when it has four platforms".
     * A station is not a name in the world - it is the set of stop markers carrying that name, and
     * its roads are counted among the markers of one graph that stand within a station's width of
     * each other. A platform whose marker was never placed, never named, or placed half a station
     * away from the others is a road the route search cannot end at, and nothing in the window says
     * so: it simply offers fewer rows. This dump says so, one marker per line.
     */
    private static int stations(CommandSourceStack src) {
        ServerLevel level = src.getLevel();
        var origin = src.getPosition();
        List<StationIndex.Mark> marks = StationIndex.near(level, origin.x, origin.z, 256);
        if (marks.isEmpty()) {
            src.sendSuccess(() -> Component.literal("no named stop within 256 blocks"), false);
            return 0;
        }
        for (StationIndex.Mark mark : marks) {
            src.sendSuccess(() -> Component.literal(String.format(Locale.ROOT,
                    "%s  road %d/%d  spacing %.1f  mark %.1f,%.1f  %s",
                    mark.name(), mark.lane(), mark.lanes(), mark.spacing(), mark.x(), mark.z(),
                    mark.pos().toShortString())), false);
        }
        return marks.size();
    }

    /**
     * {@code /create_railway_engineering routes}: the route table, as it stands.
     *
     * <p>A route is the one thing on this railway whose owner is invisible: a held line and a closed
     * line look exactly alike from the cab, and the difference is "wait" versus "go and find out
     * who has it". The dump names the unit that holds each route and the blocks it was given, so a
     * train that will not start can be told apart from a train that cannot.
     */
    private static int routes(CommandSourceStack src) {
        ServerLevel level = src.getLevel();
        src.sendSuccess(() -> Component.literal(RouteTable.summary(level)), false);
        Map<BlockPos, List<Integer>> held = RouteTable.held(level);
        for (Map.Entry<BlockPos, List<Integer>> entry : held.entrySet()) {
            StringBuilder ids = new StringBuilder();
            for (int id : entry.getValue()) {
                if (!ids.isEmpty()) {
                    ids.append(',');
                }
                ids.append('S').append(id);
            }
            src.sendSuccess(() -> Component.literal(entry.getKey().toShortString() + " -> "
                    + (ids.isEmpty() ? "no blocks" : ids)), false);
        }
        // And the switches this route was resolved to hold, in plan order. A switch missing from
        // this list was never driven for the run at all - the failure behind a train taking a road
        // nobody chose - while a "road=?" entry is one the route crosses and could not name, which
        // stops the train at the points rather than letting it guess.
        Map<BlockPos, List<RouteTable.Setting>> points = RouteTable.points(level);
        for (Map.Entry<BlockPos, List<RouteTable.Setting>> entry : points.entrySet()) {
            List<RouteTable.Setting> settings = new java.util.ArrayList<>(entry.getValue());
            settings.sort(java.util.Comparator.comparingDouble(RouteTable.Setting::at));
            src.sendSuccess(() -> Component.literal(entry.getKey().toShortString()
                    + " switches: " + settings.size()), false);
            for (RouteTable.Setting setting : settings) {
                String line = String.format(Locale.ROOT, "  %s road=%s at=%6.1f",
                        setting.machine().toShortString(), roadText(setting.target()), setting.at());
                src.sendSuccess(() -> Component.literal(line), false);
            }
        }
        return held.isEmpty() ? 0 : 1;
    }

    /**
     * {@code /create_railway_engineering trace}: write out the last half minute of the nearest run.
     *
     * <p>A train that left its line has already stopped by the time anybody can look at it, and the
     * switch that took it off the plan is behind it. What is left is this: a file of what the unit
     * was doing tick by tick, with a note at every switch it passed. Written next to the game rather
     * than into the world, because it is a diagnostic for a bug report and not part of the save.
     */
    private static int trace(CommandSourceStack src) {
        ServerLevel level = src.getLevel();
        AtcUnitBlockEntity unit = nearestUnit(level, src.getPosition(), true);
        if (unit == null) {
            src.sendFailure(Component.translatable(TRACE + "none"));
            return 0;
        }
        src.sendSuccess(() -> Component.translatable(TRACE + "header",
                unit.getBlockPos().toShortString(), unit.trainX(), unit.trainZ(),
                unit.autoRunning() ? "running" : ("stopped: " + AUTO_MODES[Math.max(0,
                        Math.min(unit.autoStopModeIndex(), AUTO_MODES.length - 1))])), false);
        if (unit.runLog().size() == 0) {
            src.sendSuccess(() -> Component.translatable(TRACE + "empty"), false);
            return 0;
        }
        src.sendSuccess(() -> Component.literal(unit.runLog().tail()), false);
        List<String> notes = unit.runLog().notes();
        int from = Math.max(0, notes.size() - 16);
        src.sendSuccess(() -> Component.literal("notes: " + notes.size() + ", last "
                + (notes.size() - from) + ":"), false);
        for (int i = from; i < notes.size(); i++) {
            String line = notes.get(i);
            src.sendSuccess(() -> Component.literal("  " + line), false);
        }
        var file = unit.writeRecord(level, "trace");
        if (file == null) {
            src.sendFailure(Component.translatable(TRACE + "failed"));
            return 0;
        }
        src.sendSuccess(() -> Component.translatable(TRACE + "wrote", file.toString()), true);
        return 1;
    }

    /** A road number as a letter, and {@code ?} for "no road of this switch lies on the plan". */
    private static String roadText(int road) {
        return switch (road) {
            case 0 -> "S";
            case 1 -> "L";
            case 2 -> "R";
            default -> "?";
        };
    }

    /**
     * {@code /create_railway_engineering trace switches}: every point machine the plan passes, and
     * whether the rails agree with it.
     *
     * <p>Three failures look identical from a moving train: a machine that never found its points,
     * a machine whose points are not on the plan at all, and a machine that holds the wrong road.
     * The first is invisible to the controller - a machine it cannot read is skipped and the road is
     * called open - so it is the one worth a command of its own.
     */
    private static int switches(CommandSourceStack src) {
        ServerLevel level = src.getLevel();
        AtcUnitBlockEntity unit = nearestUnit(level, src.getPosition(), false);
        if (unit == null) {
            src.sendFailure(Component.translatable(TRACE + "unit.none", UNIT_REACH));
            return 0;
        }
        List<PointMachineIndex.Audit> found = unit.auditPlan(PointMachineIndex.HORIZON);
        src.sendSuccess(() -> Component.translatable(TRACE + "switch.header",
                unit.getBlockPos().toShortString(), found.size()), false);
        if (found.isEmpty()) {
            src.sendSuccess(() -> Component.translatable(TRACE + "switch.near.none"), false);
        }
        int written = 0;
        for (PointMachineIndex.Audit audit : found) {
            if (written++ >= SWITCH_LINES) {
                src.sendSuccess(() -> Component.literal("  ..."), false);
                break;
            }
            String line = String.format(Locale.ROOT,
                    "  %s -> point %s d=%5.1f chosen=%s ahead=%6.1f off=%5.1f bound=%s listed=%s"
                            + " target=%d actual=%d road=%s agrees=%s %s %s",
                    audit.machine().toShortString(),
                    audit.point() == null ? "none" : audit.point().toShortString(),
                    audit.point() == null ? -1.0 : Math.sqrt(
                            Math.pow(audit.point().getX() - audit.machine().getX(), 2)
                                    + Math.pow(audit.point().getZ() - audit.machine().getZ(), 2)),
                    Boolean.TRUE.equals(chosenAt(level, audit.machine())) ? "yes" : "no",
                    audit.ahead(), audit.off(), audit.bound() ? "yes" : "no",
                    audit.indexed() ? "yes" : "no", audit.target(), audit.actual(),
                    roadText(audit.road()), audit.verdict(),
                    sharing(level, audit),
                    audit.point() == null ? "" : SimuRailBridge.describeSwitch(level, audit.point()));
            src.sendSuccess(() -> Component.literal(line), false);
        }
        // And the turnouts, asked of the rails: a plan through a turnout with no machine on it
        // reports open from every other angle, and the train takes the road the points were left
        // in. This is the one line that names it.
        List<PointMachineIndex.Turnout> turnouts = unit.turnoutsOnPlan();
        int loose = 0;
        for (PointMachineIndex.Turnout turnout : turnouts) {
            if (!turnout.driven()) {
                loose++;
            }
        }
        final int unclaimed = loose;
        src.sendSuccess(() -> Component.translatable(TRACE + "switch.turnouts", turnouts.size(),
                unclaimed), false);
        written = 0;
        for (PointMachineIndex.Turnout turnout : turnouts) {
            if (written++ >= SWITCH_LINES) {
                break;
            }
            String line = String.format(Locale.ROOT, "  turnout %s along=%6.1f machine=%s%s",
                    turnout.point().toShortString(), turnout.along(),
                    turnout.driven() ? "yes" : "NO", nearestMachine(level, turnout.point()));
            src.sendSuccess(() -> Component.literal(line), false);
        }
        return 1;
    }

    /**
     * Whether the machine at this position drives a switch a player pointed at, or null when there
     * is no machine there.
     *
     * <p><b>The one field that explains an impossible binding.</b> A chosen switch is exempt from the
     * reach a sweep obeys, deliberately, so a machine can legitimately report a switch eleven blocks
     * away. Without this column that reads as a reach bug and sends the reader looking at the sweep,
     * which was never the part that bound it.
     */
    private static Boolean chosenAt(Level level, BlockPos pos) {
        BlockEntity be = level.getBlockEntity(pos);
        return be instanceof PointMachineBlockEntity machine ? machine.chosen() : null;
    }

    /**
     * How many boxes claim a switch, and whether this one is the box that drives it.
     *
     * <p><b>Two boxes on one switch is the shape of a broken rake.</b> Both hold a latched road and
     * both write it on their own timer, so the points are rewritten every few ticks; a train crossing
     * them sends its leading car down one road and its trailing car down the other, and the coupler
     * folds. Neither box reports anything wrong - each reads back what it wrote. This is the one
     * column that makes that arrangement visible before a train is run: {@code boxes=2 owner=NO}
     * against a box eleven blocks from its points is a box that should not be writing at all.
     */
    private static String sharing(Level level, PointMachineIndex.Audit audit) {
        BlockPos point = audit.point();
        if (point == null || level == null) {
            return "boxes=-";
        }
        int count = 0;
        for (PointMachineBlockEntity machine : PointMachineIndex.all(level).values()) {
            if (machine != null && point.equals(machine.switchPos())) {
                count++;
            }
        }
        BlockEntity be = level.getBlockEntity(audit.machine());
        boolean mine = be instanceof PointMachineBlockEntity self
                && PointMachineIndex.owner(level, point, self) == self;
        return "boxes=" + count + " owner=" + (mine ? "yes" : "NO");
    }

    /**
     * The machine nearest a turnout, as a suffix naming it and its distance, or empty when none.
     *
     * <p>A turnout reported as driven by nobody answers "is there a machine near it" - and the useful
     * next question is "how near, and what is that machine driving instead". Both are one line here.
     * Beyond the cutoff the machine is not a candidate at all and naming it would only be noise.
     */
    private static String nearestMachine(Level level, BlockPos point) {
        PointMachineBlockEntity best = null;
        BlockPos bestPos = null;
        double bestDistance = Double.MAX_VALUE;
        for (Map.Entry<BlockPos, PointMachineBlockEntity> entry
                : PointMachineIndex.all(level).entrySet()) {
            double dx = entry.getKey().getX() - point.getX();
            double dz = entry.getKey().getZ() - point.getZ();
            double distance = Math.sqrt(dx * dx + dz * dz);
            if (distance < bestDistance) {
                bestDistance = distance;
                best = entry.getValue();
                bestPos = entry.getKey();
            }
        }
        if (best == null || bestDistance > 24) {
            return "";
        }
        BlockPos drives = best.switchPos();
        return String.format(Locale.ROOT, "  near=%s@%4.1f drives=%s",
                bestPos.toShortString(), bestDistance,
                drives == null ? "none" : drives.toShortString());
    }

    /**
     * {@code /create_railway_engineering trace machines}: the raw register, with nothing filtered out.
     *
     * <p><b>Every other view of this has a filter that can hide the answer.</b> The audit hides a
     * machine whose chunk reads as unloaded; the plan walk hides one whose points are not within
     * three blocks of the line; the report hides one whose points never bound. A machine that is
     * present, bound, and still invisible to every train leaves no evidence at all through those
     * three, and the only way to find it is to print what the register holds, exactly as it holds
     * it, beside the level the question was asked in. A car is a sub-level with its own coordinate
     * space: the box says twenty million east while the train is at minus four hundred, and a plan
     * drawn in world coordinates passes none of it.
     */
    private static int machines(CommandSourceStack src) {
        ServerLevel level = src.getLevel();
        AtcUnitBlockEntity unit = nearestUnit(level, src.getPosition(), false);
        src.sendSuccess(() -> Component.literal("asked in " + level.dimension().location()), false);
        if (unit != null) {
            Level home = unit.getLevel();
            src.sendSuccess(() -> Component.literal(String.format(Locale.ROOT,
                    "unit %s home %s same-level=%s", unit.getBlockPos().toShortString(),
                    home == null ? "none" : home.dimension().location(),
                    home == level ? "yes" : "NO")), false);
            src.sendSuccess(() -> Component.literal("unit pos " + unit.getBlockPos().toShortString()
                    + "  train " + unit.trainX() + " " + unit.trainZ()), false);
        }
        Map<BlockPos, PointMachineBlockEntity> index = PointMachineIndex.all(level);
        src.sendSuccess(() -> Component.literal("register holds " + index.size()
                + " in " + level.dimension().location()), false);
        for (Map.Entry<BlockPos, PointMachineBlockEntity> entry : index.entrySet()) {
            PointMachineBlockEntity machine = entry.getValue();
            BlockPos pos = entry.getKey();
            String line = String.format(Locale.ROOT,
                    "  %s -> switch %s loaded=%s removed=%s target=%d",
                    pos.toShortString(),
                    machine.switchPos() == null ? "none" : machine.switchPos().toShortString(),
                    level.isLoaded(pos) ? "yes" : "NO",
                    machine.isRemoved() ? "yes" : "no", machine.target());
            src.sendSuccess(() -> Component.literal(line), false);
        }
        // And what the chunks under the plan hold, so a machine that never registered is visible
        // beside the ones that did.
        if (unit != null) {
            List<PointMachineIndex.Turnout> turnouts = unit.turnoutsOnPlan();
            src.sendSuccess(() -> Component.literal("turnouts on the plan " + turnouts.size()), false);
        }
        return 1;
    }

    /**
     * {@code /create_railway_engineering trace log}: the running train's own log, and where it is.
     *
     * <p><b>The path is half the answer.</b> A log nobody can find is a log nobody reads, and the
     * game directory of a modded instance is not somewhere a player browses. The last lines are
     * printed for the case where the person asking is standing beside the train and wants to know
     * <i>now</i>, without leaving the game.
     */
    private static int runLog(CommandSourceStack src) {
        ServerLevel level = src.getLevel();
        src.sendSuccess(() -> Component.literal("run log " + (RunFile.enabled() ? "on" : "off")
                + "  " + RunFile.DIR), false);
        AtcUnitBlockEntity unit = nearestUnit(level, src.getPosition(), false);
        if (unit == null) {
            src.sendFailure(Component.literal("no atc unit within " + UNIT_REACH + " blocks"));
            return 0;
        }
        AtcUnitBlockEntity found = unit;
        Path file = found.runFilePath();
        src.sendSuccess(() -> Component.literal("unit " + found.getBlockPos().toShortString()
                + "  running=" + (found.autoRunning() ? "yes" : "no")
                + "  file=" + (file == null ? "none yet" : file.getFileName())), false);
        if (file == null) {
            // Nothing has run yet, so what a reader needs is the other half: whether a start was
            // asked for and refused. That is the run with no file.
            src.sendSuccess(() -> Component.literal("  no run written by this unit yet;"
                    + " attempts are recorded as " + found.getBlockPos().getX() + "_"
                    + found.getBlockPos().getZ() + "-refused.log"), false);
        } else {
            for (String line : tail(file, LOG_LINES)) {
                src.sendSuccess(() -> Component.literal("  " + line), false);
            }
        }
        Path attempts = file == null
                ? null
                : file.getParent().resolve("atc-" + found.getBlockPos().getX() + "_"
                + found.getBlockPos().getZ() + "-refused.log");
        if (attempts != null && Files.isRegularFile(attempts)) {
            src.sendSuccess(() -> Component.literal("refused starts:"), false);
            for (String line : tail(attempts, REFUSED_LINES)) {
                src.sendSuccess(() -> Component.literal("  " + line), false);
            }
        }
        return 1;
    }

    private static int runLogSwitch(CommandSourceStack src, boolean on) {
        boolean now = RunFile.setEnabled(on);
        src.sendSuccess(() -> Component.literal("run log " + (now ? "on" : "off")
                + "  (" + RunFile.DIR + ")"), false);
        return 1;
    }

    /**
     * The last lines of a file, or a note that it could not be read.
     *
     * <p>Read whole rather than seeked: a run log is capped in size by the writer, and the cap is
     * small enough that the difference does not matter - while a seek that lands in the middle of a
     * multi-byte character would print a line of noise at the top of what is meant to be evidence.
     */
    private static List<String> tail(Path file, int lines) {
        try {
            List<String> all = Files.readAllLines(file, java.nio.charset.StandardCharsets.UTF_8);
            int from = Math.max(0, all.size() - lines);
            return all.subList(from, all.size());
        } catch (Exception failed) {
            return List.of("(could not read " + file.getFileName() + ": " + failed + ")");
        }
    }

    /**
     * <p>Nearest rather than the one being looked at: a command run from a chat box has no crosshair,
     * and the operator is standing beside the train he is asking about - at the platform it failed to
     * reach, usually.
     */
    private static AtcUnitBlockEntity nearestUnit(ServerLevel level, Vec3 at, boolean running) {
        AtcUnitBlockEntity best = null;
        double bestDistance = UNIT_REACH * UNIT_REACH;
        for (AtcUnitBlockEntity unit : AtcUnitBlockEntity.units(level)) {
            if (running && !unit.autoRunning()) {
                continue;
            }
            double dx = unit.trainX() + 0.5 - at.x;
            double dz = unit.trainZ() + 0.5 - at.z;
            double distance = dx * dx + dz * dz;
            if (distance < bestDistance) {
                bestDistance = distance;
                best = unit;
            }
        }
        return best;
    }

    /** Prefix of the trace command's language keys. */
    private static final String TRACE = "command.create_railway_engineering.trace.";

    /** How many of a diagnostic's lines a chat box is asked to carry. */
    private static final int SWITCH_LINES = 24;

    /** How far from the caller a unit counts as the subject of a command, in blocks. */
    private static final int UNIT_REACH = 320;

    /** How many lines of a run log a chat box is asked to carry. */
    private static final int LOG_LINES = 14;

    /** And of the refused-start file, where the interesting thing is the repetition. */
    private static final int REFUSED_LINES = 6;

    /** The controller's modes, in ordinal order, for naming why a run stopped. */
    private static final String[] AUTO_MODES = {"aligning", "running", "braking", "arrived",
            "stalled", "off-route", "lost", "held"};

    /** The sub-level the command source is standing on, or null in the world. */
    private static UUID carOf(CommandSourceStack src) {
        var entity = src.getEntity();
        return entity == null ? null : SableBogeys.subLevelOfEntity(src.getLevel(), entity);
    }

    private static String shortId(UUID id) {
        return id.toString().substring(0, 8);
    }

    /**
     * The first matching block entity in a car, in a fixed order.
     *
     * <p>Ordered by position rather than "whichever the map hands over first" so that two probes of
     * the same car report the same machine; a report that moves between runs is worse than a report
     * that names one of two gearboxes.
     */
    private static <T extends BlockEntity> T firstInCar(ServerLevel level, UUID car, Class<T> type) {
        T best = null;
        for (BlockEntity be : SableBogeys.blocksBySubLevel(level).getOrDefault(car, Map.of()).values()) {
            if (!type.isInstance(be) || be.isRemoved()) {
                continue;
            }
            if (best == null || earlier(be.getBlockPos(), best.getBlockPos())) {
                best = type.cast(be);
            }
        }
        return best;
    }

    private static boolean earlier(BlockPos a, BlockPos b) {
        if (a.getX() != b.getX()) {
            return a.getX() < b.getX();
        }
        if (a.getY() != b.getY()) {
            return a.getY() < b.getY();
        }
        return a.getZ() < b.getZ();
    }

    /**
     * The nearest matching block entity in the world around a position.
     *
     * <p>The block type is checked before the entity is looked up: this runs over a 17x9x17 box, and
     * asking for a block entity at every one of those positions would be a chunk lookup each time.
     */
    private static <T extends BlockEntity> T nearestAround(
            ServerLevel level, BlockPos origin, Class<? extends Block> blockType, Class<T> type) {
        T found = null;
        double bestDist = Double.MAX_VALUE;
        for (BlockPos p : BlockPos.betweenClosed(
                origin.offset(-RADIUS, -4, -RADIUS), origin.offset(RADIUS, 4, RADIUS))) {
            if (!blockType.isInstance(level.getBlockState(p).getBlock())) {
                continue;
            }
            double d = p.distSqr(origin);
            if (d >= bestDist) {
                continue;
            }
            BlockEntity be = level.getBlockEntity(p);
            if (type.isInstance(be) && !be.isRemoved()) {
                bestDist = d;
                found = type.cast(be);
            }
        }
        return found;
    }
}
