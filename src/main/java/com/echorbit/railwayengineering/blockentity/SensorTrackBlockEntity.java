package com.echorbit.railwayengineering.blockentity;

import com.echorbit.railwayengineering.block.RetarderTrackBlock;
import com.echorbit.railwayengineering.block.SensorTrackBlock;
import com.echorbit.railwayengineering.logic.GogglePanel;
import com.echorbit.railwayengineering.logic.LinkOutput;
import com.echorbit.railwayengineering.logic.RetarderDrive;
import com.echorbit.railwayengineering.logic.SensorKind;
import com.echorbit.railwayengineering.logic.SpeedUnit;
import com.echorbit.railwayengineering.logic.TrackLinkSlots;
import com.echorbit.railwayengineering.logic.TrainLoad;
import com.echorbit.railwayengineering.logic.YardScanner;
import com.echorbit.railwayengineering.logic.channel.ChannelPort;
import com.echorbit.railwayengineering.logic.channel.ChannelPorts;
import com.simibubi.create.api.equipment.goggles.IHaveGoggleInformation;
import com.simibubi.create.content.redstone.link.LinkBehaviour;
import com.simibubi.create.content.trains.track.TrackBlock;
import com.simibubi.create.content.trains.track.TrackBlockEntity;
import com.simibubi.create.foundation.blockEntity.SmartBlockEntity;
import com.simibubi.create.foundation.blockEntity.behaviour.BlockEntityBehaviour;
import com.simibubi.create.foundation.blockEntity.behaviour.ValueBoxTransform;
import com.simibubi.create.foundation.blockEntity.behaviour.ValueSettingsBoard;
import com.simibubi.create.foundation.blockEntity.behaviour.ValueSettingsFormatter;
import com.simibubi.create.foundation.blockEntity.behaviour.scrollValue.ScrollValueBehaviour;
import com.google.common.collect.ImmutableList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.UUID;
import java.util.function.Function;
import java.util.function.Supplier;
import net.minecraft.core.BlockPos;
import net.minecraft.core.HolderLookup;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;
import com.echorbit.railwayengineering.menu.FrequencyMenu;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.MenuProvider;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.entity.BlockEntityType;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.BlockHitResult;

/**
 * Block entity of a measuring section: takes the reading and keeps it.
 *
 * <p>It extends {@link TrackBlockEntity} for one reason only, and it is not optional: after a curve
 * is laid, {@code TrackPlacement} writes the {@code BezierConnection} into the block entity at that
 * position behind an {@code instanceof TrackBlockEntity} check. Without the inheritance a
 * measuring section laid at the end of a run would "lay but not connect", breaking the track graph.
 *
 * <p><b>Two sets of values, on purpose.</b> A section has a <i>live</i> reading while a train is on
 * it and a <i>last passage</i> reading afterwards. The panel shows both, because they answer
 * different questions: "how fast is this one going" and "what came through here". When no contact
 * has been seen for {@link #HOLD} ticks the live values are frozen into the last-passage ones and
 * cleared, so the panel never shows a speed for a train that has already left.
 *
 * <p>Measurement itself is not reimplemented here. Speed comes from
 * {@link RetarderDrive#speedOf}, which prefers SimuRail's own linear speed and falls back to
 * position sampling; the load comes from {@link TrainLoad}, which distributes the car's mass over
 * its bogeys. Both are the same code paths the retarder uses, so a section and a retarder on the
 * same line cannot disagree about how fast a train is going.
 *
 * <p>Without SimuRail there are no physical bogeys to read, so both kinds report dashes. That is the
 * same dependency the braking has, and it is stated in the item description rather than silently
 * faked.
 *
 * <p><b>Units follow Create: Aeronautics</b>, since these readings sit next to its instruments: speed
 * in metres per second (the same ×20 the velocity sensor applies) and mass in {@code kpg}, the number
 * Simulated prints for a contraption's mass. Storing them in any other unit would make this panel
 * disagree with the mod the player just used to weigh the same car.
 */
public class SensorTrackBlockEntity extends TrackBlockEntity implements IHaveGoggleInformation, MenuProvider {
    private static final String TAG_SPEED = "speed_mps";
    private static final String TAG_PEAK = "peak_mps";
    private static final String TAG_AXLE_LOAD = "axle_load";
    private static final String TAG_BOGEY_LOAD = "bogey_load";
    private static final String TAG_AXLE_AVG = "axle_average";
    private static final String TAG_AXLE_SPREAD = "axle_spread";
    private static final String TAG_CAR_MASS = "car_mass";
    private static final String TAG_TRAIN_MASS = "train_mass";
    private static final String TAG_AXLES = "axles";
    private static final String TAG_BOGEY_AXLES = "bogey_axles";
    private static final String TAG_CAR_BOGEYS = "car_bogeys";
    private static final String TAG_CARS = "cars";
    private static final String TAG_LAST_SPEED = "last_speed_mps";
    private static final String TAG_LAST_PEAK = "last_peak_mps";
    private static final String TAG_LAST_AXLE = "last_axle_load";
    private static final String TAG_LAST_CAR = "last_car_mass";
    private static final String TAG_LAST_TRAIN = "last_train_mass";
    private static final String TAG_LAST_AXLES = "last_axles";
    private static final String TAG_LAST_CARS = "last_cars";
    private static final String TAG_UNIT = "speed_unit";
    /** Channel identity: a device UUID that has to survive reloads, or AFN sees a new device each time. */
    private static final String TAG_DEVICE = "channel_device";

    /** Key prefix of the goggles panel rows; the wording lives in the language files. */
    private static final String GOGGLE = "create_railway_engineering.goggles.";

    /** Scan range along the track (blocks): tight, so the section reads the wheels that are on it. */
    private static final int SCAN_ALONG = 1;
    /** Lateral tolerance (blocks); anything beyond is a neighbouring track. */
    private static final double SCAN_LATERAL = 1.3;
    /** Scan period on an empty line (ticks), the same throttle the retarder uses. */
    private static final int IDLE_PERIOD = 4;
    /** Ticks without contact before the live reading is frozen into the last-passage one. */
    private static final int HOLD = 20;
    /** Live values are resent to the client every N ticks, not every tick. */
    private static final int SYNC_INTERVAL = 5;

    private final SensorKind kind;

    // Live reading: non-NaN only while a train is over the section
    private double speedMps = Double.NaN;
    private double peakMps = Double.NaN;
    private double axleLoad = Double.NaN;
    private double bogeyLoad = Double.NaN;
    private double axleAverage = Double.NaN;
    private double axleSpread = Double.NaN;
    private double carMass = Double.NaN;
    private double trainMass = Double.NaN;
    private int axles;
    private int bogeyAxles;
    private int carBogeys;
    private int cars;

    // Last passage
    private double lastSpeedMps = Double.NaN;
    private double lastPeakMps = Double.NaN;
    private double lastAxleLoad = Double.NaN;
    private double lastCarMass = Double.NaN;
    private double lastTrainMass = Double.NaN;
    private int lastAxles;
    private int lastCars;

    /**
     * How the stored speeds are written out. A property of the instrument, not of the reading, so it
     * is saved with the block entity and travels to the client with the panel data.
     */
    private SpeedUnit unit = SpeedUnit.MPS;

    /** Game time of the last tick that saw a wheel; {@code Long.MIN_VALUE} before the first train. */
    private long lastSeen = Long.MIN_VALUE;
    /** Once a train has been seen, scan every tick instead of every {@link #IDLE_PERIOD}. */
    private boolean warm;
    private int syncCooldown;

    /**
     * Wireless transmitter, shared with Create's redstone link network — which is also how an AFN
     * frequency board works, since that mod is a substitute for the same two item stacks.
     */
    private LinkBehaviour link;
    /**
     * Full scale of the wireless output. For a speed section the value is m/s; for a track scale it
     * is hundreds of kpg (see {@link LinkOutput}). One box for both kinds: two behaviours would share
     * the same {@code BehaviourType} and the second would replace the first in the block entity map.
     */
    private ScrollValueBehaviour scale;
    /** Last strength handed to the network, so a steady reading does not re-flood the section. */
    private int lastTransmitted = -1;
    /** Last typed values handed to the channel, for the same reason. */
    private double[] lastValues = new double[0];

    /**
     * The AFN side of the same two slots: an optional channel that carries the reading as a number.
     *
     * <p>It is a second consumer of the frequency slots, not a replacement for the link. A plain item
     * in the slots drives Create's network exactly as before; an AFN board additionally wakes the
     * channel, and the section then sends both the 0-15 strength and the value itself.
     *
     * <p>Created lazily and only on the server: a client block entity has no business holding an
     * endpoint, and the reflection behind {@link ChannelPorts} is worth doing once per device, not
     * once per packet.
     */
    private ChannelPort channel;
    /** Persisted identity of this device on the AFN side. */
    private UUID deviceId;
    /** Slot contents last handed to the channel; AFN reads its boards out of these stacks. */
    private ItemStack lastFirst = ItemStack.EMPTY;
    private ItemStack lastSecond = ItemStack.EMPTY;

    public SensorTrackBlockEntity(BlockEntityType<?> type, BlockPos pos, BlockState state, SensorKind kind) {
        super(type, pos, state);
        this.kind = kind;
    }

    /**
     * Two behaviours, both borrowed from Create rather than reimplemented:
     * <ul>
     *   <li>{@link ScrollValueBehaviour} on the middle slot — the output full scale, the same gesture
     *       a velocity sensor uses for its own scale;</li>
     *   <li>{@link LinkBehaviour} as a <b>transmitter</b> on the two inboard slots — this is what
     *       makes the section addressable from a wireless redstone terminal or an AFN frequency
     *       board, because both resolve frequencies through this same network.</li>
     * </ul>
     * Using Create's classes is not a shortcut, it is the compatibility mechanism: a hand-written
     * "channel" would be invisible to every other mod in the pack.
     */
    @Override
    public void addBehaviours(List<BlockEntityBehaviour> behaviours) {
        super.addBehaviours(behaviours);

        scale = new UnitScroll(
                Component.translatable(GOGGLE + "range"), this, TrackLinkSlots.range(),
                // The board's column header. Plain ScrollValueBehaviour passes a hard-coded
                // "Value" here -- the literal string in its createBoard -- which tells a player
                // nothing about what the number means. Naming the unit instead does the job the
                // copper valve handle's own hint does, and keeps the number itself 1-2 characters
                // wide so it always fits the slider's label box.
                //
                // A supplier, not a component: this method runs inside super(...), before the
                // constructor assigns the sensor kind, so anything read here would come out as
                // "not a weigh track". The board is built on the right click, long after that.
                () -> kind == SensorKind.WEIGH
                        ? Component.literal("×100 kpg")
                        : Component.literal("m/s"),
                String::valueOf)
                .between(LinkOutput.MIN_SCALE, LinkOutput.MAX_MASS_SCALE)
                .withCallback(value -> publishSignal());
        scale.value = kind == SensorKind.SPEED
                ? LinkOutput.DEFAULT_SPEED_SCALE
                : LinkOutput.DEFAULT_MASS_SCALE;
        behaviours.add(scale);

        // The transform is inert now -- the full scale is set from the frequency editor, not from a
        // dial on the track -- but the behaviour still needs one for its goggles readout and its
        // settings board. No surface argument: the transform reads the block to find the surface it
        // is laid on, because the sensor kind is not assigned yet while this method runs.
        // Transmitter only, and that is the whole interface: a section has no input side. Redstone
        // dust next to it does nothing (the block reads no neighbour signal), and a wireless
        // signal on a matching frequency does nothing either -- LinkBehaviour.isListening is true
        // only in RECEIVE mode, so this link never enters a network's listener list, and
        // transmittedStrength is the only value it can ever send. The reading comes from the
        // train, nothing else.
        link = LinkBehaviour.transmitter(this, TrackLinkSlots.frequencySlots(), this::transmittedStrength);
        behaviours.add(link);
    }

    /**
     * A scroll behaviour that names its own unit in the settings board.
     *
     * <p>{@code ScrollValueBehaviour.createBoard} hard-codes both the column header
     * ({@code Component.literal("Value")}) and the formatter, so neither can be reached from the
     * outside: {@code withFormatter} only affects the goggles readout. Overriding the board is the
     * only way to put "m/s" or "×100 kpg" where Create puts "Value", which is what Create's own
     * valve handle does.
     *
     * <p>The board no longer opens: it was attached to a value box on the track, and the full scale
     * is now set from the frequency editor. The override stays with the behaviour it belongs to, so
     * the units are still named correctly if a world-editing tool or a future in-world control ever
     * reaches it.
     */
    private static final class UnitScroll extends ScrollValueBehaviour {
        private final Supplier<Component> column;
        private final Function<Integer, String> text;

        UnitScroll(Component label, SmartBlockEntity be, ValueBoxTransform slot,
                   Supplier<Component> column, Function<Integer, String> text) {
            super(label, be, slot);
            this.column = column;
            this.text = text;
        }

        @Override
        public ValueSettingsBoard createBoard(Player player, BlockHitResult hit) {
            return new ValueSettingsBoard(label, max, 10, ImmutableList.of(column.get()),
                    new ValueSettingsFormatter(v -> Component.literal(text.apply(v.value()))));
        }
    }

    /** Full scale currently set, in the reading's own unit. */
    public double fullScale() {
        int setting = rangeIndex();
        return kind == SensorKind.SPEED
                ? setting
                : setting * (double) LinkOutput.MASS_SCALE_STEP;
    }

    /**
     * The full-scale box value: m/s for a speed sensor, hundreds of kpg for a scale.
     *
     * <p>The box, not the unit. The boxes differ (1..300 m/s, and 1..1000000 steps of 100 kpg, so
     * 100..100000000 kpg) but the setting is one number, in steps of 100 kpg - which is what lets the
     * frequency editor carry one row and one pair of buttons for both. {@link #fullScale()} is where
     * the multiplication happens.
     */
    public int rangeIndex() {
        if (scale != null) {
            // Clamped on the way out as well as in: the behaviour is built before the kind is known
            // (it runs inside super(...)), so its own bounds are the wider mass ones.
            return Math.max(LinkOutput.MIN_SCALE,
                    Math.min(rangeMaxIndex(), scale.value));
        }
        return kind == SensorKind.SPEED
                ? LinkOutput.DEFAULT_SPEED_SCALE
                : LinkOutput.DEFAULT_MASS_SCALE;
    }

    /** Highest box value this instrument accepts: 300 m/s, or 50000 steps of 100 kpg. */
    public int rangeMaxIndex() {
        return kind == SensorKind.WEIGH ? LinkOutput.MAX_MASS_SCALE : LinkOutput.MAX_SPEED_SCALE;
    }

    /**
     * Writes the full scale from the frequency editor.
     *
     * <p>This replaces the copper dial that used to stand between the rails: same box, same bounds,
     * same effect on the transmitted strength. It now arrives in a packet instead of from Create's
     * value box, so the bounds are re-applied here rather than assumed, and {@code notifyUpdate}
     * carries the number to the client so the open panel shows the value the device is using.
     */
    public void setRangeIndex(int value) {
        if (scale == null) {
            return;
        }
        int clamped = Math.max(LinkOutput.MIN_SCALE, Math.min(rangeMaxIndex(), value));
        if (clamped == scale.value) {
            return;
        }
        scale.value = clamped;
        // Same pair every other setting on this block entity sends: mark dirty, then push the data
        // so a client with the editor open redraws the number the device is actually using.
        setChanged();
        sendData();
        publishSignal();
    }

    // ------------------------------------------------------------ Readings, for the dispatch desk

    /** Which measurement this section makes. */
    public SensorKind kind() {
        return kind;
    }

    /** Live speed in blocks per tick, NaN when nothing is passing. */
    public double speedMps() {
        return speedMps;
    }

    /** Peak speed of the last passage, NaN before the first one. */
    public double peakMps() {
        return peakMps;
    }

    /** Mass of the car currently on the scale, in tonnes. */
    public double carMass() {
        return carMass;
    }

    /** Mass of the whole train, in tonnes. */
    public double trainMass() {
        return trainMass;
    }

    /**
     * Axle load of the bogey standing on the section: that bogey's share of the car divided by its
     * own axle count.
     *
     * <p>Not the car mass divided by the car's axle count. The two bogeys carry unequal shares
     * whenever the centre of mass is off the midpoint between them, which is the normal case; the
     * average would be a number no axle actually carries.
     */
    public double axleLoad() {
        return axleLoad;
    }

    /** Share of the car's mass carried by the bogey on the section. */
    public double bogeyLoad() {
        return bogeyLoad;
    }

    /** Mean axle load of the car: its mass divided by its axle count. */
    public double axleAverage() {
        return axleAverage;
    }

    /** Worst axle's deviation from {@link #axleAverage()}, as a fraction of it. */
    public double axleSpread() {
        return axleSpread;
    }

    /**
     * What the section transmits as a redstone strength.
     *
     * <p>Speed sections transmit the live speed, not the peak: a peak would sit on the line long
     * after the train left and turn a signal that should have dropped. Track scales transmit the
     * mass of the car currently on them, for the same reason. With no train both are NaN and the
     * output falls to 0, which is what "no reading" has to look like to a redstone circuit.
     */
    public int transmittedStrength() {
        double reading = kind == SensorKind.SPEED ? speedMps : carMass;
        return LinkOutput.strength(reading, fullScale());
    }

    /**
     * Push the current reading out, but only the parts that actually changed.
     *
     * <p>{@code notifySignalChange} walks the section and re-evaluates every listener; calling it
     * every tick would keep the whole network busy for a train standing still. The channel is
     * deduplicated the same way and for the same reason, but it is keyed on the strength <i>and</i>
     * the values: a constant strength with a changing number is exactly what a measuring section
     * produces while a car rolls over it, and that is the case the channel exists for.
     */
    private void publishSignal() {
        int strength = transmittedStrength();
        // The blockstate carries it for everything that renders: the strips on the plate are only
        // lit while the section is transmitting. Kept in step here rather than in tick(), because
        // every path that changes a reading ends up in this method.
        syncPowered(strength);
        double[] values = channelValues();
        boolean strengthChanged = strength != lastTransmitted;
        boolean valuesChanged = !Arrays.equals(values, lastValues);
        if (!strengthChanged && !valuesChanged) {
            return;
        }
        lastTransmitted = strength;
        lastValues = values;
        if (strengthChanged && link != null && getLevel() != null) {
            link.notifySignalChange();
        }
        if (channel != null) {
            channel.send(strength, values);
        }
    }

    /**
     * The reading as typed values, in the instrument's own units: m/s for a speed section, kpg for a
     * track scale. {@code NaN} entries are dropped by the channel, so "no train" goes out as an empty
     * value rather than as a zero that a receiver would read as a measurement.
     *
     * <p>Speed sends the live speed and the peak of this passage; the scale sends car mass, axle load
     * and train mass. Both are the numbers the goggles panel shows, so a display fed from the channel
     * and a player looking at the block read the same figures.
     */
    private double[] channelValues() {
        return kind == SensorKind.SPEED
                ? new double[]{speedMps, peakMps}
                : new double[]{carMass, axleLoad, trainMass};
    }

    /**
     * Set {@code POWERED} to match a transmission strength, and nothing else.
     *
     * <p>Same shape as the tick method in Create's {@code RedstoneLinkBlockEntity}: read the state,
     * compare with the signal, write only on a change. Writing unconditionally would push a block
     * update to every client every tick for as long as a train stands on the section.
     *
     * <p>Curves, slopes and switches have no plate, and are handed back to {@code create:track}
     * anyway; the property check keeps this from touching them if a state ever arrives that has no
     * strips.
     */
    private void syncPowered(int strength) {
        Level level = getLevel();
        if (level == null || level.isClientSide) {
            return;
        }
        BlockState state = getBlockState();
        if (!state.hasProperty(SensorTrackBlock.POWERED)) {
            return;
        }
        boolean powered = strength > 0;
        if (state.getValue(SensorTrackBlock.POWERED) == powered) {
            return;
        }
        level.setBlock(worldPosition, state.setValue(SensorTrackBlock.POWERED, powered), Block.UPDATE_ALL);
    }

    /**
     * Keep the AFN endpoint in step with the block: attached once, then fed the slots every tick.
     *
     * <p>The slots are read from {@link LinkBehaviour} rather than duplicated here, because that is
     * the only copy a player can edit: whether the item arrives from a right click, from AFN's own
     * board screen or from a blueprint, it lands in that behaviour. Two {@code ItemStack.matches}
     * calls per tick is the whole cost of not having a second source of truth.
     */
    private void syncChannel(Level level) {
        if (!(level instanceof ServerLevel server)) {
            return;
        }
        ChannelPort port = channel();
        port.attach(server, worldPosition, deviceId());
        ItemStack first = slotStack(true);
        ItemStack second = slotStack(false);
        if (ItemStack.matches(first, lastFirst) && ItemStack.matches(second, lastSecond)) {
            return;
        }
        lastFirst = first;
        lastSecond = second;
        port.setFrequencies(first, second);
    }

    private ChannelPort channel() {
        if (channel == null) {
            channel = ChannelPorts.sender("measure");
        }
        return channel;
    }

    /** Contents of one frequency slot, as the link behaviour holds them. */
    private ItemStack slotStack(boolean first) {
        if (link == null) {
            return ItemStack.EMPTY;
        }
        var key = link.getNetworkKey();
        if (key == null) {
            return ItemStack.EMPTY;
        }
        var frequency = key.get(first);
        return frequency == null ? ItemStack.EMPTY : frequency.getStack();
    }

    private UUID deviceId() {
        if (deviceId == null) {
            deviceId = UUID.randomUUID();
        }
        return deviceId;
    }

    /**
     * Close the channel with the block entity.
     *
     * <p>{@code invalidate} is the hook Create leaves open: {@code setRemoved} on
     * {@code SmartBlockEntity} is final and calls {@code remove()} only when the block is actually
     * gone, then {@code invalidate()} in both cases. Closing here therefore covers a broken track
     * and an unloaded chunk alike, which is what we want — an endpoint kept open for a chunk nobody
     * is ticking is a registration nothing collects, while reopening on reload is cheap and uses the
     * same persisted UUID, so AFN sees the same device coming back rather than a stranger.
     */
    @Override
    public void invalidate() {
        if (channel != null) {
            channel.shutdown();
        }
        super.invalidate();
    }

    /**
     * Engineer's Goggles panel.
     *
     * <p>Rows are laid out by {@link GogglePanel} so the 16-pixel icon of Create's overlay does not
     * cover the first line. Only straight runs report anything: a curve or slope has no section on
     * it, and returning false keeps an empty box from popping up over ordinary track.
     */
    @Override
    public boolean addToGoggleTooltip(List<Component> tooltip, boolean isPlayerSneaking) {
        BlockState state = getBlockState();
        if (!(state.getBlock() instanceof SensorTrackBlock)) {
            return false;
        }
        if (!RetarderTrackBlock.isStraightShape(state.getValue(TrackBlock.SHAPE))) {
            return false;
        }
        if (kind == SensorKind.SPEED) {
            tooltip.add(GogglePanel.row(Component.translatable(GOGGLE + "speed.current", unit.format(speedMps))));
            tooltip.add(GogglePanel.row(Component.translatable(GOGGLE + "speed.peak", unit.format(peakMps))));
            tooltip.add(GogglePanel.row(Component.translatable(GOGGLE + "speed.last", unit.format(lastPeakMps))));
        } else {
            tooltip.add(GogglePanel.row(Component.translatable(GOGGLE + "weigh.axle",
                    fixed1(axleLoad), fixed1(bogeyLoad), bogeyAxles)));
            tooltip.add(GogglePanel.row(Component.translatable(GOGGLE + "weigh.axle.avg",
                    fixed1(axleAverage))));
            tooltip.add(GogglePanel.row(Component.translatable(GOGGLE + "weigh.axle.spread",
                    percent(axleSpread))));
            tooltip.add(GogglePanel.row(Component.translatable(GOGGLE + "weigh.car",
                    fixed1(carMass), carBogeys, axles)));
            tooltip.add(GogglePanel.row(Component.translatable(GOGGLE + "weigh.train", fixed1(trainMass), cars)));
        }
        // The panel stops at the measurements. Full scale and the transmitted strength are settings,
        // not readings: both answer "how is this wired", the question a player asks once while
        // configuring the block, and both are now read and set in the frequency editor instead.
        // Putting them in the readout pushed the numbers that do change (and that a driver actually
        // looks at) up out of the panel whenever a train was on the section.
        return true;
    }

    /** A dash rather than "NaN": the panel is read by people, not by a parser. */
    private static String fixed1(double value) {
        return Double.isNaN(value) ? "—" : String.format(Locale.ROOT, "%.1f", value);
    }

    /** The same dash rule for a fraction shown as a percentage. */
    private static String percent(double fraction) {
        return Double.isNaN(fraction) ? "—" : String.format(Locale.ROOT, "%.1f%%", fraction * 100.0);
    }

    /** The unit this instrument displays in. */
    public SpeedUnit unit() {
        return unit;
    }

    /**
     * Switch the display unit and tell the client, so the open panel redraws with the new one.
     *
     * <p>Called from {@code WrenchInteraction}; the reading itself is untouched, which is the point
     * of storing one canonical unit.
     */
    public SpeedUnit cycleUnit() {
        unit = unit.next();
        sendData();
        return unit;
    }

    @Override
    public void tick() {
        // Create's own logic first (connection validation, tilt smoothing), then the reading
        super.tick();
        Level level = getLevel();
        if (level == null || level.isClientSide) {
            return;
        }
        BlockPos pos = worldPosition;
        BlockState state = getBlockState();
        // External tools editing the chunk directly bypass onRemove, leaving a stray block entity
        if (!(level.getBlockState(pos).getBlock() instanceof SensorTrackBlock)) {
            level.removeBlockEntity(pos);
            return;
        }
        // Only straight runs measure; a curve laid over the section is plain create:track anyway
        if (!RetarderTrackBlock.isStraightShape(state.getValue(TrackBlock.SHAPE))) {
            return;
        }
        // Before the scan throttle, on purpose: a section cooling down after a train keeps
        // transmitting its last reading, so the strips have to keep matching it even on ticks that
        // do not scan.
        syncPowered(transmittedStrength());
        // Also before the throttle, and for a different reason: the channel has to follow the slots
        // even while the section is idle, otherwise a frequency set on a quiet section would only
        // take effect once a train happened to pass.
        syncChannel(level);

        long now = level.getGameTime();
        if (!warm && now % IDLE_PERIOD != 0L) {
            return;
        }

        double[] dir = RetarderTrackBlock.trackDirection(state);
        List<YardScanner.Contact> contacts =
                YardScanner.contacts(level, pos, dir[0], dir[1], SCAN_ALONG, SCAN_LATERAL);
        if (contacts.isEmpty()) {
            warm = false;
            if (!Double.isNaN(speedMps) && now - lastSeen > HOLD) {
                freeze();
            }
            return;
        }

        YardScanner.Contact nearest = contacts.get(0);
        for (YardScanner.Contact c : contacts) {
            if (Math.abs(c.along()) < Math.abs(nearest.along())) {
                nearest = c;
            }
        }

        double mps = RetarderDrive.blocksPerTickToMps(RetarderDrive.speedOf(level, nearest));
        speedMps = mps;
        peakMps = Double.isNaN(peakMps) ? mps : Math.max(peakMps, mps);
        lastSeen = now;
        warm = true;

        if (kind == SensorKind.WEIGH) {
            TrainLoad.Report report = TrainLoad.of(level, nearest.entity(), dir[0], dir[1]);
            if (report.known()) {
                carMass = report.carMass();
                trainMass = report.fleetMass();
                cars = report.fleetCars();
                axles = report.carAxles();
                carBogeys = report.carBogeys();
                axleLoad = report.axleLoad();
                axleAverage = report.axleAverage();
                axleSpread = report.axleSpread();
                // The bogey this section reads is the one on it, and its own share of the car is what
                // the axle figure divides. Both are kept so the panel can show the division instead
                // of leaving "4 axles" next to a number that is 4 times nothing.
                bogeyLoad = report.bogey() == null ? Double.NaN : report.bogey().load();
                bogeyAxles = report.bogey() == null ? 0 : Math.max(1, report.bogey().info().axles());
            }
        }

        if (++syncCooldown >= SYNC_INTERVAL) {
            syncCooldown = 0;
            sendData();
        }
        publishSignal();
    }

    /** Move the live reading into the last-passage one and clear it. */
    private void freeze() {
        lastSpeedMps = speedMps;
        lastPeakMps = peakMps;
        lastAxleLoad = axleLoad;
        lastCarMass = carMass;
        lastTrainMass = trainMass;
        lastAxles = axles;
        lastCars = cars;

        speedMps = Double.NaN;
        peakMps = Double.NaN;
        axleLoad = Double.NaN;
        bogeyLoad = Double.NaN;
        axleAverage = Double.NaN;
        axleSpread = Double.NaN;
        carMass = Double.NaN;
        trainMass = Double.NaN;
        axles = 0;
        bogeyAxles = 0;
        carBogeys = 0;
        cars = 0;
        sendData();
        publishSignal();
    }

    /**
     * State written to the save and to the client packet.
     *
     * <p>{@code SmartBlockEntity.write} is called for both, so everything is written unconditionally:
     * the panel is drawn on the client from these fields, and the reading has to survive a reload as
     * the last train that passed, not reset to dashes.
     */
    @Override
    protected void write(CompoundTag tag, HolderLookup.Provider registries, boolean clientPacket) {
        super.write(tag, registries, clientPacket);
        tag.putDouble(TAG_SPEED, speedMps);
        tag.putDouble(TAG_PEAK, peakMps);
        tag.putDouble(TAG_AXLE_LOAD, axleLoad);
        tag.putDouble(TAG_BOGEY_LOAD, bogeyLoad);
        tag.putDouble(TAG_AXLE_AVG, axleAverage);
        tag.putDouble(TAG_AXLE_SPREAD, axleSpread);
        tag.putDouble(TAG_CAR_MASS, carMass);
        tag.putDouble(TAG_TRAIN_MASS, trainMass);
        tag.putInt(TAG_AXLES, axles);
        tag.putInt(TAG_BOGEY_AXLES, bogeyAxles);
        tag.putInt(TAG_CAR_BOGEYS, carBogeys);
        tag.putInt(TAG_CARS, cars);
        tag.putDouble(TAG_LAST_SPEED, lastSpeedMps);
        tag.putDouble(TAG_LAST_PEAK, lastPeakMps);
        tag.putDouble(TAG_LAST_AXLE, lastAxleLoad);
        tag.putDouble(TAG_LAST_CAR, lastCarMass);
        tag.putDouble(TAG_LAST_TRAIN, lastTrainMass);
        tag.putInt(TAG_LAST_AXLES, lastAxles);
        tag.putInt(TAG_LAST_CARS, lastCars);
        tag.putString(TAG_UNIT, unit.name());
        // Server only: the client never holds an endpoint, and writing a random UUID into a packet
        // would suggest otherwise on every sync.
        if (!clientPacket) {
            tag.putUUID(TAG_DEVICE, deviceId());
        }
    }

    @Override
    protected void read(CompoundTag tag, HolderLookup.Provider registries, boolean clientPacket) {
        super.read(tag, registries, clientPacket);
        // Missing means "never measured", which is a dash, not 0.0 m/s — so every double is guarded
        // by contains() and defaults to NaN. (NaN itself round-trips through NBT; the guard is for
        // saves written before a field existed.)
        speedMps = readDouble(tag, TAG_SPEED);
        peakMps = readDouble(tag, TAG_PEAK);
        axleLoad = readDouble(tag, TAG_AXLE_LOAD);
        bogeyLoad = readDouble(tag, TAG_BOGEY_LOAD);
        axleAverage = readDouble(tag, TAG_AXLE_AVG);
        axleSpread = readDouble(tag, TAG_AXLE_SPREAD);
        carMass = readDouble(tag, TAG_CAR_MASS);
        trainMass = readDouble(tag, TAG_TRAIN_MASS);
        axles = tag.getInt(TAG_AXLES);
        bogeyAxles = tag.getInt(TAG_BOGEY_AXLES);
        carBogeys = tag.getInt(TAG_CAR_BOGEYS);
        cars = tag.getInt(TAG_CARS);
        lastSpeedMps = readDouble(tag, TAG_LAST_SPEED);
        lastPeakMps = readDouble(tag, TAG_LAST_PEAK);
        lastAxleLoad = readDouble(tag, TAG_LAST_AXLE);
        lastCarMass = readDouble(tag, TAG_LAST_CAR);
        lastTrainMass = readDouble(tag, TAG_LAST_TRAIN);
        lastAxles = tag.getInt(TAG_LAST_AXLES);
        lastCars = tag.getInt(TAG_LAST_CARS);
        unit = SpeedUnit.byName(tag.getString(TAG_UNIT));
        if (!clientPacket && tag.hasUUID(TAG_DEVICE)) {
            deviceId = tag.getUUID(TAG_DEVICE);
        }
    }

    private static double readDouble(CompoundTag tag, String key) {
        return tag.contains(key) ? tag.getDouble(key) : Double.NaN;
    }


    // ------------------------------------------------------------ Frequency editor

    /**
     * Right-clicking the block opens the frequency editor.
     *
     * <p>The menu takes the {@code LinkBehaviour} rather than a copy of the frequencies: whoever
     * writes a slot writes the behaviour, so a frequency set here and a frequency delivered by a
     * blueprint, a clipboard paste or AFN's own board are the same state (see
     * {@code FrequencySlots}).
     */
    @Override
    public AbstractContainerMenu createMenu(int id, Inventory inventory, Player player) {
        // `this` is what gives the editor its full-scale row; the controlled retarder passes itself
        // in the other slot instead and gets a critical-speed row on the same slider.
        return new FrequencyMenu(id, inventory, worldPosition, link, this, null);
    }

    @Override
    public Component getDisplayName() {
        return Component.translatable(getBlockState().getBlock().getDescriptionId());
    }
}
