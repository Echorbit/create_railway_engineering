package com.echorbit.railwayengineering.logic;

import com.echorbit.railwayengineering.blockentity.DriverCabBlockEntity;
import com.echorbit.railwayengineering.blockentity.TrainGearboxBlockEntity;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BooleanProperty;
import net.minecraft.world.level.block.state.properties.Property;

/**
 * Drives the locomotive's own exhaust: the smokestacks smoke and the radiator fan turns, in
 * proportion to how hard the engine is working.
 *
 * <p><b>What the other mod gives us is a switch, not a throttle.</b> Railways' stacks carry an
 * {@code enabled} boolean that is the inverse of a redstone signal
 * ({@code powered = hasNeighborSignal}, {@code enabled = !powered}), and nothing else about them is
 * adjustable: {@code SmokeStackBlockEntity.animateTick} returns immediately when the stack is
 * disabled and otherwise emits a fixed number of particles whose count is fixed per block type, and
 * {@code DieselSmokeStackBlockEntity.getRpm} is {@code 32 * (enabled ? 1 : 0)} on a block that is
 * genuinely in the world - the {@code notifySpeed} channel that would give a real speed is only read
 * when the level is a contraption's virtual world, which a Sable sub-level is not. So a "thick smoke
 * under load" cannot be asked for directly.
 *
 * <p><b>The answer is to switch it, quickly.</b> Twenty ticks is one second; enabling a stack for
 * twelve of those twenty ticks and cutting it for eight produces 60% of the smoke of leaving it on,
 * because the particles are emitted by a per-tick random draw rather than in a batch. The fan comes
 * out even better: its rpm limiter is an exponential chaser with a time constant near twenty ticks,
 * so a duty cycle averages into a genuine intermediate speed with no flicker to hide. Both are
 * helped by a property that was checked before choosing this approach: {@code enabled} appears in
 * none of the blockstate variants (every {@code enabled=true} entry in
 * {@code blockstates/smokestack_*.json} points at the same model as its {@code enabled=false} twin),
 * so the block never changes shape - only the smoke does.
 *
 * <p><b>Nothing here names a Railways class.</b> A block is a stack if its state carries a boolean
 * property called {@code enabled}, which is the whole contract; a block whose id mentions
 * {@code diesel} is the fan rather than a stack, because that is the one whose exhaust is air. With
 * the mod absent no state matches and this class does nothing.
 *
 * <p><b>The locomotive does not need to be told what kind of engine it has.</b> The fittings say it:
 * a boiler car carries a coalburner, a diesel carries the radiator fan, and an electric locomotive
 * carries neither - so an electric locomotive is silent because there is nothing on it to drive, not
 * because a type check said so. A player who puts a stack on an electric locomotive has declared
 * that it smokes, and it will.
 *
 * <p><b>A redstone signal stays the player's lever.</b> A stack that has one is left alone entirely:
 * cutting the power to a stack is a manual override the governor must not fight, and it is also the
 * only way to silence one for good without breaking it.
 */
public final class ExhaustGovernor {
    /**
     * The switching window, in ticks.
     *
     * <p>One second, which is also the duty resolution: twenty steps of 5% is finer than the eye can
     * tell apart, and the longest a stack can be off inside a window is one second, so even a stack
     * at 5% duty is seen to smoke rather than going quiet.
     */
    public static final int WINDOW = 20;

    /** How often the demand is recomputed and the duty cycles are set, in ticks. */
    private static final int SAMPLE = 4;

    /**
     * How often the car's block list is re-read, in ticks.
     *
     * <p>Not every tick, because the answer only changes when a stack is placed or broken, and not
     * once ever, because that is exactly when it changes.
     */
    private static final int RESCAN = 40;

    /** Ticks the fan keeps turning after the shaft stops, so an engine shuts down rather than stops dead. */
    private static final int FAN_TAIL = 100;

    /**
     * Below this the regulator is shut and nothing comes out of the stack.
     *
     * <p>A throttle position, not a load: a train coasting with the throttle shut has steam in the
     * boiler but no exhaust beat, and making smoke on a downgrade is the one thing a steam driver never
     * does. See {@link #sample} for why the load cannot stand in for it.
     */
    private static final double IDLE_THROTTLE = 0.05;

    /** How fast the emitted smoke follows the demand per sample: opening is quicker than closing. */
    private static final double FOLLOW_UP = 0.35;

    /** See {@link #FOLLOW_UP}. */
    private static final double FOLLOW_DOWN = 0.20;

    /** The speed at which a stack is at its busiest, metres per second. */
    private static final double CHUFF_MPS = 20.0;

    /** The acceleration that counts as a hard start, m/s². */
    private static final double HARD_ACCEL = 0.5;

    /**
     * What a running diesel smokes at with the throttle shut, 0..1.
     *
     * <p>The machine is still turning and still burning: an engine at the notch it was left in has
     * exhaust even when the train is coasting, and that is the whole visible difference between a
     * diesel that is running and one that is not. A steam engine has no such floor - no regulator,
     * no exhaust beat - which is why this is added only where an engine address says there is a
     * diesel.
     */
    private static final double RUN_SMOKE_FLOOR = 0.30;

    /** Smoke and fan at idle: the engine is running, so both are present, and both are slight. */
    private static final double IDLE_SMOKE = 0.16;

    /** See {@link #IDLE_SMOKE}. */
    private static final double IDLE_FAN = 0.25;

    /** What a fan is doing while it coasts down after the engine is cut. */
    private static final double FAN_COAST = 0.35;

    /** The property every controllable stack shares. */
    private static final String ENABLED = "enabled";

    /** Marks the radiator fan: the one stack whose exhaust is air. */
    private static final String FAN_ID = "diesel";

    /**
     * What a block has to be called to be driven at all.
     *
     * <p><b>{@code enabled} is not a smokestack property; it is a boolean someone happened to
     * name the same way.</b> Create's fluid valve carries one, and so does the fluid-logistics
     * valve, so a test that only asked "does this state have an {@code enabled} boolean" would
     * drive every valve on the locomotive at the exhaust's duty cycle - opening and closing it
     * several times a second. That is not a cosmetic mistake: it is the valve the driver is
     * watching.
     */
    private static final String ID_STACK = "smokestack";

    /** See {@link #ID_STACK}. The plain name is what a non-Railways chimney would use. */
    private static final String ID_CHIMNEY = "chimney";

    /** The one word that turns a smokestack into the radiator fan rather than a chimney. */
    private static final String ID_FAN = "radiator";

    /**
     * One block on this car that the governor drives, and what it turned out to be.
     *
     * <p>The block entity is kept, not just its position: a stack being driven may stand on a car
     * other than the desk's - a booster with no desk of its own - and the position alone cannot tell
     * which sub-level's plot it belongs to. Two cars can use the same plot coordinates, so a write
     * through the wrong level lands on the wrong machine.
     */
    private record Port(BlockEntity block, BlockPos pos, BooleanProperty enabled, boolean fan,
            int phase, String id, boolean wired) {
    }

    private final List<Port> ports = new ArrayList<>();

    /** Ticks since the last block scan; starts past {@link #RESCAN} so the first tick scans. */
    private int sinceScan = RESCAN;

    /** Ticks until the fan may stop. */
    private int tail;

    /** Last speed seen, for the acceleration part; {@code NaN} until there is one. */
    private double lastMps = Double.NaN;

    /** Smoothed demand, 0..1; the duty cycles are rounded from these. */
    private double smoke;

    /** See {@link #smoke}. */
    private double fan;

    /** On-ticks out of {@link #WINDOW}, as last written. */
    private int smokeOn;

    /** See {@link #smokeOn}. */
    private int fanOn;

    /** Last reading, for the probe command; empty when the cab is not on a car. */
    private String note = "not on a car";

    /** Throttle at the last sample, 0..1; the probe prints it because it is what the smoke curve is given. */
    private double sampledThrottle;

    /** Measured speed at the last sample, m/s. */
    private double sampledMps;

    /** Measured acceleration at the last sample, m/s². */
    private double sampledAccel;

    /** Load the gearbox reported at the last sample, per cent. */
    private int sampledLoad;

    /** Which engine key the last sample saw: {@code run}, {@code idle}, {@code stop} or {@code none}. */
    private String sampledEngine = "none";

    /** Whether the engine group carried an address at the last sample. */
    private boolean engineWired;

    /**
     * One tick: at most thirty boolean comparisons, and a block write only when a stack actually
     * changes state.
     *
     * <p>Called from the desk's own tick, which is server-side only - the client learns the result the
     * same way it learns any other block: from the block update the write sends.
     */
    public void tick(Level level, DriverCabBlockEntity cab) {
        if (level.isClientSide) {
            return;
        }
        if (++sinceScan >= RESCAN) {
            sinceScan = 0;
            scan(level, cab);
        }
        if (level.getGameTime() % SAMPLE == 0) {
            sample(cab);
        }
        pulse(level);
    }

    /**
     * Re-read the car's contents and keep the blocks that answer to {@code enabled}.
     *
     * <p>The list comes from {@link SableBogeys#blocksOf}, which asks Sable which sub-level holds this
     * desk and returns that sub-level's block entities. Two consequences worth stating: a stack is
     * found because it has a block entity, which every smokestack type does (the plain
     * {@code SmokeStackBlock}, the styled and variable ones used for the burner styles, and the diesel
     * fan all register one) while the purely decorative extender segments do not and would not be
     * drivable anyway; and a desk standing in the ordinary world rather than on a car finds nothing,
     * which is why a test bench has to be wired by hand.
     */
    private void scan(Level level, DriverCabBlockEntity cab) {
        ports.clear();
        Map<BlockPos, BlockEntity> blocks = SableBogeys.blocksOf(level, cab);
        if (blocks.isEmpty()) {
            note = "not on a car";
            return;
        }
        // A car may carry two desks - the two ends of a double-headed engine - and both of them
        // tick, both of them own a governor, and both of them would drive the whole car's stacks
        // with a phase of their own. Two governors on one set of blocks is not redundancy: one
        // writes on, the other writes off, and the stack ends up at whichever desk ticked last.
        // One desk per car drives it, chosen by position so the answer does not depend on tick
        // order, and the other end's governor stands down with a note that says where to look.
        DriverCabBlockEntity driver = driverOf(blocks);
        if (driver != null && driver != cab) {
            note = "this car's exhaust is driven by the desk at " + driver.getBlockPos().toShortString();
            return;
        }
        collect(blocks);
        // Cars with no desk of their own - the diesel of a booster that is nothing but an engine -
        // have nobody to drive their fan and their stack. The lead's engine group is what turns
        // them, so the lead's governor drives them too, on the lead's curve.
        if (cab.isLead()) {
            java.util.Set<java.util.UUID> staffed = new java.util.HashSet<>(cab.consistInfo().cars().values());
            Map<java.util.UUID, Map<BlockPos, BlockEntity>> byCar = SableBogeys.blocksBySubLevel(level);
            for (java.util.UUID car : cab.consistInfo().subLevels()) {
                if (staffed.contains(car)) {
                    continue;
                }
                Map<BlockPos, BlockEntity> other = byCar.get(car);
                if (other != null) {
                    collect(other);
                }
            }
        }
        note = ports.isEmpty() ? "no stack on this car" : "";
    }

    /**
     * Add every drivable stack in one car's block map.
     *
     * <p>The redstone query is made here rather than on every write: it is the expensive one, the
     * answer only changes when a player moves a wire or a lever, and two seconds of lag is the
     * right order of magnitude for a manual override.
     */
    private void collect(Map<BlockPos, BlockEntity> blocks) {
        for (Map.Entry<BlockPos, BlockEntity> entry : blocks.entrySet()) {
            BlockEntity block = entry.getValue();
            Level where = block.getLevel();
            if (where == null) {
                continue;
            }
            BlockState state = block.getBlockState();
            BooleanProperty enabled = enabledProperty(state);
            if (enabled == null) {
                continue;
            }
            String id = BuiltInRegistries.BLOCK.getKey(state.getBlock()).getPath();
            boolean fan = isFan(id);
            if (!fan && !isStack(id)) {
                continue;
            }
            BlockPos pos = block.getBlockPos().immutable();
            ports.add(new Port(block, pos, enabled, fan,
                    pos.hashCode() & 0x7FFFFFFF, id,
                    where.hasNeighborSignal(pos)));
        }
    }

    /** Whether that block id is a chimney the governor may drive. */
    private static boolean isStack(String id) {
        return id.contains(ID_STACK) || id.contains(ID_CHIMNEY);
    }

    /**
     * Whether that block id is a radiator fan - a smokestack whose exhaust is air.
     *
     * <p>Railways names the fan's block {@code smokestack_diesel}, which is why the test is the
     * pair rather than the diesel word alone: {@code createdieselgenerators:diesel_engine} is the
     * engine, and would otherwise be mistaken for its own cooling.
     */
    private static boolean isFan(String id) {
        return (id.contains(ID_STACK) && id.contains(FAN_ID)) || id.contains(ID_FAN);
    }

    /** The desk that drives this car's exhaust, or null when the map holds none. */
    private static DriverCabBlockEntity driverOf(Map<BlockPos, BlockEntity> blocks) {
        DriverCabBlockEntity first = null;
        for (BlockEntity be : blocks.values()) {
            if (!(be instanceof DriverCabBlockEntity cab) || cab.isRemoved()) {
                continue;
            }
            if (first == null || cab.getBlockPos().asLong() < first.getBlockPos().asLong()) {
                first = cab;
            }
        }
        return first;
    }

    /** Whether this car carries the radiator fan, which is the proof that it is a diesel. */
    private boolean hasFan() {
        for (Port port : ports) {
            if (port.fan()) {
                return true;
            }
        }
        return false;
    }

    /** The {@code enabled} boolean of a state, or null when the block is not a controllable stack. */
    private static BooleanProperty enabledProperty(BlockState state) {
        for (Property<?> property : state.getProperties()) {
            if (property instanceof BooleanProperty flag && ENABLED.equals(flag.getName())) {
                return flag;
            }
        }
        return null;
    }

    /**
     * Turn the engine's state into two duty cycles.
     *
     * <p><b>The smoke curve is a steam driver's day, not a physics model.</b> Four terms: a floor for
     * "the engine is working at all", the throttle, the speed (a stack that is passing more steam per
     * second beats faster and looks denser), and the acceleration - the last one is what makes a
     * departure black and a cruise grey, because opening the regulator wide from a standstill is
     * exactly when a steam locomotive throws unburnt coal out of the chimney.
     *
     * <p><b>The gate is the throttle, never the output load.</b> A train coasting down a grade
     * back-drives its own bogeys, so the drive line reports real stress with the regulator shut - and
     * that is precisely the case where a steam locomotive emits nothing at all, because the exhaust
     * beat is the regulator's steam being let out, not the wheels turning. Using the load as the gate
     * would make every coasting locomotive smoke gently for its whole descent.
     *
     * <p><b>The fan curve is a lorry's cooling system.</b> A shaft that is turning with load on it
     * needs air; the harder it pulls, the faster the fan. Once the shaft stops the fan keeps running
     * for five seconds and then stops, because a radiator that is still hot when the engine is cut does
     * not stop cooling in the same tick. The load is the right signal here for the same reason it is
     * the wrong one above: it is the shaft that is being cooled.
     */
    private void sample(DriverCabBlockEntity cab) {
        TrainGearboxBlockEntity gearbox = cab.gearbox();
        int load = cab.driveLoad();
        double mps = gearbox == null ? 0 : gearbox.actualMps();
        // First sample has no history, so it reads as no acceleration rather than as a spike from
        // zero - which would otherwise make every newly loaded locomotive throw smoke once.
        double accel = Double.isNaN(lastMps) ? 0 : (mps - lastMps) * 20.0;
        lastMps = mps;

        double throttle = cab.power();
        sampledThrottle = throttle;
        sampledMps = mps;
        sampledAccel = accel;
        sampledLoad = load;

        double smokeTarget = 0;
        // The engine keys outrank the handles. A diesel shut down from the desk neither smokes nor
        // turns its fan, whatever the throttle says, and an idling one does both slightly: that is
        // the only way the three keys are visible from outside the cab. Steam and electric machines
        // keep the curves below.
        //
        // A diesel is recognised by the radiator fan on the car, not by the engine group having an
        // address. The address only says where the keys are transmitted; a booster whose receiver
        // sits on the lead's frequency has a running engine and no address of its own, and judging
        // it by the address alone left the one machine an observer is most likely to be watching
        // with no fan and no smoke at all.
        boolean diesel = cab.engineWired() || hasFan();
        engineWired = cab.engineWired();
        int engine = cab.engineKey();
        if (diesel && engine == CabPanel.ENGINE_STOP) {
            smokeTarget = 0;
        } else if (diesel && engine == CabPanel.ENGINE_IDLE) {
            smokeTarget = IDLE_SMOKE;
        } else if (diesel || throttle >= IDLE_THROTTLE) {
            double fast = Math.min(Math.abs(mps) / CHUFF_MPS, 1.0);
            double hard = Math.min(Math.abs(accel) / HARD_ACCEL, 1.0);
            double floor = diesel ? RUN_SMOKE_FLOOR : 0.25;
            smokeTarget = clamp(floor + 0.35 * throttle + 0.25 * fast + 0.35 * hard * throttle);
        }

        double fanTarget;
        if (diesel && engine == CabPanel.ENGINE_STOP) {
            // The fan is on the engine, not on the axle: cut the engine and it coasts down.
            if (tail > 0) {
                tail = Math.max(0, tail - SAMPLE);
                fanTarget = FAN_COAST;
            } else {
                fanTarget = 0;
            }
        } else if (diesel && engine == CabPanel.ENGINE_IDLE) {
            tail = FAN_TAIL;
            fanTarget = IDLE_FAN;
        } else if (diesel && engine == CabPanel.ENGINE_RUN) {
            // A running diesel turns its fan whether or not the train is pulling: the radiator is
            // cooling the engine, not the drawbar. Load only makes it turn faster.
            tail = FAN_TAIL;
            fanTarget = Math.max(FAN_COAST, FAN_COAST + 0.65 * (load / 100.0));
        } else if (load > 0) {
            tail = FAN_TAIL;
            fanTarget = FAN_COAST + 0.65 * (load / 100.0);
        } else if (tail > 0) {
            tail = Math.max(0, tail - SAMPLE);
            fanTarget = FAN_COAST;
        } else {
            fanTarget = 0;
        }

        sampledEngine = diesel ? switch (engine) {
            case CabPanel.ENGINE_RUN -> "run";
            case CabPanel.ENGINE_IDLE -> "idle";
            default -> "stop";
        } : "none";

        smoke = follow(smoke, smokeTarget, FOLLOW_UP, FOLLOW_DOWN);
        fan = follow(fan, fanTarget, FOLLOW_UP, FOLLOW_DOWN);
        smokeOn = (int) Math.round(smoke * WINDOW);
        fanOn = (int) Math.round(fan * WINDOW);
    }

    /**
     * Switch each port on or off for this tick of the window.
     *
     * <p>The phase is taken from the block position so that two stacks on one locomotive are not
     * switched at the same instant: in step, they read as the whole engine brightening and dimming
     * together, which is the one visible artefact of driving a switch this way. Offset, they read as
     * two stacks passing steam at different rates, which is what a locomotive looks like.
     */
    private void pulse(Level level) {
        if (ports.isEmpty()) {
            return;
        }
        long now = level.getGameTime();
        for (Port port : ports) {
            int on = port.fan() ? fanOn : smokeOn;
            boolean wanted = on >= WINDOW || (on > 0 && (now + port.phase()) % WINDOW < on);
            write(port, wanted);
        }
    }

    /**
     * Set one block's {@code enabled}, and nothing else.
     *
     * <p>{@code powered} is deliberately left alone. Writing it would mean claiming a redstone signal
     * exists where none does, and the next neighbour update would put it back anyway - the mod's own
     * {@code neighborChanged} recomputes both from the real signal. Leaving the stack in the
     * "powered false, enabled false" state that the mod considers impossible is harmless: every
     * reader of {@code enabled} reads the field, and no reader reads both.
     *
     * <p>A stack that has gained a redstone signal, or been replaced by a different block, is skipped:
     * the first is the player's override, the second is not ours to drive any more.
     */
    private void write(Port port, boolean on) {
        if (port.wired()) {
            return;
        }
        BlockEntity block = port.block();
        if (block.isRemoved()) {
            return;
        }
        Level where = block.getLevel();
        if (where == null) {
            return;
        }
        BlockState state = where.getBlockState(port.pos());
        if (!state.hasProperty(port.enabled())) {
            return;
        }
        if (state.getValue(port.enabled()) == on) {
            return;
        }
        where.setBlock(port.pos(), state.setValue(port.enabled(), on), Block.UPDATE_CLIENTS);
    }

    private static double follow(double value, double target, double up, double down) {
        double step = target > value ? up : down;
        double next = value + (target - value) * step;
        return Math.abs(target - next) < 0.01 ? target : next;
    }

    private static double clamp(double value) {
        return Math.max(0, Math.min(1, value));
    }

    /** Ports currently being driven; used by the probe and by the tests. */
    public int portCount() {
        return ports.size();
    }

    /**
     * One machine-readable line for a bug report.
     *
     * <p>Plain text on purpose, like the gearbox dump: these are columns to compare between two logs,
     * not sentences to translate. The fractions are on-ticks out of {@link #WINDOW} because that is
     * what is actually written to the blocks, and a demand that says 60% while the duty says 20% is the
     * difference between a curve that is wrong and a stack that is not being found.
     */
    public String describe() {
        long fans = fanCount();
        return String.format(Locale.ROOT,
                "exhaust stacks=%d fans=%d engine=%s wired=%s smoke=%d/%d fanDuty=%d/%d throttle=%.2f "
                        + "load=%d%% v=%.1f a=%+.2f tail=%d %s",
                ports.size() - fans, fans, sampledEngine, engineWired ? "yes" : "no",
                smokeOn, WINDOW, fanOn, WINDOW, sampledThrottle, sampledLoad, sampledMps, sampledAccel,
                tail, note.isEmpty() ? "" : "(" + note + ")");
    }

    /**
     * Per-port detail, one line each: what was found, at which plot position, and which curve drives
     * it.
     *
     * <p>Separate from {@link #describe} because the summary can read perfectly while nothing moves:
     * a stack whose id does not mention diesel is on the smoke curve, and a diesel fan mistakenly
     * listed as a stack would sit at the smoke curve's duty and turn at the wrong rate. Printing the
     * id is how that mistake becomes obvious instead of looking like a weak fan.
     */
    public String ports() {
        StringBuilder text = new StringBuilder();
        for (Port port : ports) {
            text.append(String.format(Locale.ROOT, "\n  %s %s %s phase=%d%s",
                    port.pos().toShortString(), port.id(), port.fan() ? "fan" : "stack",
                    port.phase() % WINDOW, port.wired() ? " wired=yes(manual)" : ""));
        }
        return text.length() == 0 ? "\n  none" : text.toString();
    }

    private long fanCount() {
        return ports.stream().filter(Port::fan).count();
    }
}
