package com.echorbit.railwayengineering.command;

import com.echorbit.railwayengineering.CreateRailwayEngineering;
import com.echorbit.railwayengineering.block.ControlledRetarderTrackBlock;
import com.echorbit.railwayengineering.block.DriverCabBlock;
import com.echorbit.railwayengineering.block.RetarderPotBlock;
import com.echorbit.railwayengineering.block.RetarderTrackBlock;
import com.echorbit.railwayengineering.block.TrainGearboxBlock;
import com.echorbit.railwayengineering.blockentity.ControlledRetarderTrackBlockEntity;
import com.echorbit.railwayengineering.blockentity.DriverCabBlockEntity;
import com.echorbit.railwayengineering.blockentity.RetarderPotBlockEntity;
import com.echorbit.railwayengineering.blockentity.RetarderTrackBlockEntity;
import com.echorbit.railwayengineering.blockentity.TrainGearboxBlockEntity;
import com.echorbit.railwayengineering.logic.DriveControls;
import com.echorbit.railwayengineering.logic.ProbeReport;
import com.echorbit.railwayengineering.logic.SableBogeys;
import java.util.Map;
import java.util.UUID;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.entity.BlockEntity;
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
                                .then(Commands.literal("swap")
                                        .requires(source -> source.hasPermission(2))
                                        .executes(ctx -> cabSwap(ctx.getSource())))));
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
