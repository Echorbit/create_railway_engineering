package com.echorbit.railwayengineering.blockentity;

import com.echorbit.railwayengineering.block.RetarderTrackBlock;
import com.echorbit.railwayengineering.block.SectionSensorBlock;
import com.echorbit.railwayengineering.logic.BogeyIndex;
import com.echorbit.railwayengineering.logic.GogglePanel;
import com.echorbit.railwayengineering.logic.TrackSection;
import com.echorbit.railwayengineering.registry.ModBlockEntities;
import com.simibubi.create.api.equipment.goggles.IHaveGoggleInformation;
import com.simibubi.create.content.trains.track.TrackBlock;
import com.simibubi.create.content.trains.track.TrackBlockEntity;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.UUID;
import net.minecraft.ChatFormatting;
import net.minecraft.core.BlockPos;
import net.minecraft.core.HolderLookup;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockState;

/**
 * Block entity of a track circuit: resolves its section once, then reports who is standing on it.
 *
 * <p>It extends {@link TrackBlockEntity} for the reason every track block entity in this mod does:
 * after a curve is laid, Create writes the {@code BezierConnection} into the block entity at that
 * position behind an {@code instanceof TrackBlockEntity} check, so a track block without the
 * inheritance "lays but does not connect".
 *
 * <p><b>Occupancy comes from the wheels, not from a signal.</b> A block signal's colour is a
 * <i>summary</i> of four different situations -- occupied, forced red by redstone, no open exit, and
 * an invalid placement -- so reading it back cannot tell "a train is here" from "someone cut the
 * redstone". {@link BogeyIndex} answers the actual question by reading the physical bogeys' own
 * positions, which is also the only source that keeps working for a train Create has not registered
 * (manually driven, no schedule).
 *
 * <p><b>Release is held for {@link #RELEASE_HOLD} ticks.</b> Bogey positions are updated during
 * SimuRail's physics step, and the order between that and this block entity's tick is not something
 * this mod controls, so a naive sample can miss a vehicle that passed between two reads. Occupancy is
 * therefore the <b>union</b> of "was here" and "is here": acquiring is immediate, releasing requires
 * two consecutive empty reads. That is the same asymmetry a track circuit has with its relay drop-away
 * time, and the same rule the interlocking's three-point release check encodes.
 *
 * <p>Without SimuRail there are no bogeys to read, so this reports clear forever -- the same
 * dependency the braking has, and it is stated in the item description rather than faked.
 */
public class SectionSensorBlockEntity extends TrackBlockEntity implements IHaveGoggleInformation {
    /** Key prefix of the goggles panel rows; the wording lives in the language files. */
    private static final String GOGGLE = "create_railway_engineering.goggles.";

    private static final String TAG_NAME = "section_index";
    private static final String TAG_LENGTH = "section_length";
    private static final String TAG_OCCUPIED = "occupied";
    private static final String TAG_AXLES = "axles";
    private static final String TAG_CARS = "cars";
    private static final String TAG_ALONG = "along";

    /** How often the section run is re-walked (ticks). It only changes when the track does. */
    private static final int SECTION_TTL = 20;
    /** Ticks of empty readings required before the section is reported clear. */
    private static final int RELEASE_HOLD = 2;
    /** Lateral tolerance (blocks): anything beyond this is a neighbouring track. */
    private static final double LATERAL_TOL = 1.5;
    /** Vertical tolerance (blocks): a bogey rides a little above the block it stands on. */
    private static final double VERTICAL_TOL = 2.5;
    /** Along-track slack at both ends of the run (blocks). */
    private static final double ALONG_SLACK = 0.5;
    /** Smoothing factor for the direction reading. */
    private static final double ALPHA = 0.35;
    /** Below this the train is treated as standing still (blocks per tick; 0.02 is about 1.4 km/h). */
    private static final double MOVE_EPS = 0.02;
    /** Highest section number a wrench can cycle to. */
    private static final int MAX_NAME = 99;

    /** Section number, shown as "3G" -- the yard's own way of naming a track. */
    private int nameIndex = 1;

    private List<BlockPos> blocks = List.of();
    private double length;
    private double ax = 0;
    private double az = 1;
    private double alongMin;
    private double alongMax;
    private long sectionTick = Long.MIN_VALUE;

    private boolean occupied;
    private int axles;
    private int cars;
    /** Smoothed signed speed along the section heading, blocks per tick. */
    private double along;
    /** Last value handed to the client: 1 with the section, -1 against, 0 standing. */
    private int lastDirection;

    /** Tick at which the current "occupied" reading may be dropped. */
    private long releaseAt = Long.MIN_VALUE;

    public SectionSensorBlockEntity(BlockPos pos, BlockState state) {
        super(ModBlockEntities.SECTION_SENSOR.get(), pos, state);
    }

    /** Whether a vehicle is standing on this section. Read by the block for its redstone output. */
    public boolean occupied() {
        return occupied;
    }

    /** Advance the section name: 1G, 2G ... 99G, then back to 1G. Driven by Create's wrench. */
    public int cycleName() {
        nameIndex = nameIndex >= MAX_NAME ? 1 : nameIndex + 1;
        sendData();
        return nameIndex;
    }

    /** How the section is written out on the panel and in the wrench message. */
    public String name() {
        return nameIndex + "G";
    }

    /** Length of the run this section owns, in blocks. Read by the dispatch desk. */
    public double length() {
        return length;
    }

    /** How many cars fit on the run, in converted lengths. */
    public int cars() {
        return cars;
    }

    /** Axle count of whatever is standing on the run, two per bogey. */
    public int axles() {
        return axles;
    }

    /**
     * Which way the vehicle on the run is moving: 1 with the section, -1 against, 0 standing.
     *
     * <p>Exposed as a code rather than a string so the desk can localize it on the client; the
     * section's own panel keeps its translation keys.
     */
    public int directionCode() {
        return direction();
    }

    @Override
    public void tick() {
        // Create's own logic first (connection validation, tilt smoothing)
        super.tick();
        Level level = getLevel();
        if (level == null || level.isClientSide) {
            return;
        }
        BlockState state = getBlockState();
        // External tools editing the chunk directly bypass onRemove, leaving a stray block entity
        if (!(state.getBlock() instanceof SectionSensorBlock)) {
            level.removeBlockEntity(worldPosition);
            return;
        }
        // A curve laid over the section is plain create:track anyway, and has no section to report
        if (!RetarderTrackBlock.isStraightShape(state.getValue(TrackBlock.SHAPE))) {
            return;
        }

        long now = level.getGameTime();
        if (now - sectionTick >= SECTION_TTL) {
            resolveSection(level);
        }
        measure(level, now);
    }

    /** Re-walk the run and remember its geometry. */
    private void resolveSection(Level level) {
        TrackSection.Span span = TrackSection.span(level, worldPosition);
        boolean changed = span.length() != length || span.blocks().size() != blocks.size();
        blocks = span.blocks();
        length = span.length();
        ax = span.ax();
        az = span.az();
        alongMin = span.alongMin();
        alongMax = span.alongMax();
        sectionTick = level.getGameTime();
        // Only when the run really changed: the length is drawn on the client panel, but re-walking
        // the section is a periodic sanity check, not a reason to send a packet every second.
        if (changed) {
            sendData();
        }
    }

    /**
     * Count the bogeys standing on the run and work out which way they are going.
     *
     * <p>The projection is what makes this exact on all four straight shapes: {@code along} is the
     * distance from the sensor along its own heading, so a diagonal run needs no stair-step
     * approximation. A vehicle counts once, however many bogeys it has -- they are distinct bogeys in
     * distinct columns, so no de-duplication is needed for the axle count, only for the car count.
     */
    private void measure(Level level, long now) {
        double ox = worldPosition.getX() + 0.5;
        double oz = worldPosition.getZ() + 0.5;
        double oy = worldPosition.getY();

        int bogeyCount = 0;
        Set<UUID> carSet = new HashSet<>();
        double sum = 0;
        for (BogeyIndex.Hit hit : BogeyIndex.hits(level)) {
            if (Math.abs(hit.y() - oy) > VERTICAL_TOL) {
                continue;
            }
            double dx = hit.x() - ox;
            double dz = hit.z() - oz;
            if (Math.abs(dx * az - dz * ax) > LATERAL_TOL) {
                continue;
            }
            double alongHit = dx * ax + dz * az;
            if (alongHit < alongMin - ALONG_SLACK || alongHit > alongMax + ALONG_SLACK) {
                continue;
            }
            bogeyCount++;
            if (hit.car() != null) {
                carSet.add(hit.car());
            }
            sum += hit.dx() * ax + hit.dz() * az;
        }

        boolean wasOccupied = occupied;
        if (bogeyCount > 0) {
            occupied = true;
            releaseAt = now + RELEASE_HOLD;
        } else if (now >= releaseAt) {
            occupied = false;
        }

        int newAxles = occupied ? bogeyCount * 2 : 0;
        int newCars = occupied ? carSet.size() : 0;

        if (bogeyCount > 0) {
            // Average per bogey, then smooth: one bogey's transform jitter must not flip the sign
            double sample = sum / bogeyCount;
            along = along + ALPHA * (sample - along);
        } else {
            along *= 0.8;
            if (Math.abs(along) < MOVE_EPS) {
                along = 0;
            }
        }

        if (wasOccupied != occupied || axles != newAxles || cars != newCars
                || direction() != lastDirection) {
            axles = newAxles;
            cars = newCars;
            lastDirection = direction();
            syncPowered();
            sendData();
        }
    }

    /**
     * The direction as a tick-stable number, so a change can be detected without comparing doubles.
     *
     * <p>{@code along} is a smoothed value and jitters by definition; the panel only ever shows one of
     * three words, so the comparison is done on the word.
     */
    private int direction() {
        if (along > MOVE_EPS) {
            return 1;
        }
        return along < -MOVE_EPS ? -1 : 0;
    }

    /** Keep the blockstate in step with the reading; it is what lights the indicator on the model. */
    private void syncPowered() {
        Level level = getLevel();
        if (level == null || level.isClientSide) {
            return;
        }
        BlockState state = getBlockState();
        if (!state.hasProperty(SectionSensorBlock.POWERED)
                || state.getValue(SectionSensorBlock.POWERED) == occupied) {
            return;
        }
        level.setBlock(worldPosition, state.setValue(SectionSensorBlock.POWERED, occupied), Block.UPDATE_ALL);
    }

    /**
     * Engineer's Goggles panel.
     *
     * <p>Rows are laid out by {@link GogglePanel} so the 16-pixel icon of Create's overlay does not
     * cover the first line. A section that has not resolved yet (no block entity data, wrong block)
     * reports nothing rather than an empty box.
     */
    @Override
    public boolean addToGoggleTooltip(List<Component> tooltip, boolean isPlayerSneaking) {
        BlockState state = getBlockState();
        if (!(state.getBlock() instanceof SectionSensorBlock)) {
            return false;
        }
        if (!RetarderTrackBlock.isStraightShape(state.getValue(TrackBlock.SHAPE))) {
            return false;
        }
        tooltip.add(GogglePanel.row(Component.translatable(GOGGLE + "section.name", name())));
        tooltip.add(GogglePanel.row(Component.translatable(GOGGLE + "section.length",
                fixed1(length), TrackSection.capacity(length, TrackSection.CAR_LENGTH))));
        tooltip.add(occupied
                ? GogglePanel.row(Component.translatable(GOGGLE + "section.occupied", cars))
                : GogglePanel.row(Component.translatable(GOGGLE + "section.free")));
        if (occupied) {
            tooltip.add(GogglePanel.row(Component.translatable(GOGGLE + "section.axles", axles)));
            tooltip.add(GogglePanel.row(Component.literal(" ")
                    .append(Component.translatable(directionKey())).withStyle(ChatFormatting.GRAY)));
        }
        return true;
    }

    /**
     * Which way the vehicle on the section is moving, relative to the section's own heading.
     *
     * <p>Expressed as with / against the section rather than as a compass direction: the sensor's
     * heading is what its own blocks define, and a yard reads movement as "顺着这条股道" or "倒着",
     * not as north or south. A train that is standing still gets its own row instead of a guess.
     */
    private String directionKey() {
        int sign = direction();
        if (sign > 0) {
            return GOGGLE + "section.dir.forward";
        }
        return sign < 0 ? GOGGLE + "section.dir.reverse" : GOGGLE + "section.dir.stopped";
    }

    /** A dash rather than "NaN": the panel is read by people, not by a parser. */
    private static String fixed1(double value) {
        return Double.isNaN(value) ? "—" : String.format(Locale.ROOT, "%.1f", value);
    }

    /**
     * State written to the save and to the client packet.
     *
     * <p>{@code SmartBlockEntity.write} is called for both, so the panel fields are written
     * unconditionally: the panel is drawn on the client from them, and the last reading has to survive
     * a reload rather than reset to "clear".
     */
    @Override
    protected void write(CompoundTag tag, HolderLookup.Provider registries, boolean clientPacket) {
        super.write(tag, registries, clientPacket);
        tag.putInt(TAG_NAME, nameIndex);
        tag.putDouble(TAG_LENGTH, length);
        tag.putBoolean(TAG_OCCUPIED, occupied);
        tag.putInt(TAG_AXLES, axles);
        tag.putInt(TAG_CARS, cars);
        tag.putDouble(TAG_ALONG, along);
    }

    @Override
    protected void read(CompoundTag tag, HolderLookup.Provider registries, boolean clientPacket) {
        super.read(tag, registries, clientPacket);
        nameIndex = tag.contains(TAG_NAME) ? Math.max(1, Math.min(MAX_NAME, tag.getInt(TAG_NAME))) : 1;
        length = tag.getDouble(TAG_LENGTH);
        occupied = tag.getBoolean(TAG_OCCUPIED);
        axles = tag.getInt(TAG_AXLES);
        cars = tag.getInt(TAG_CARS);
        along = tag.getDouble(TAG_ALONG);
    }
}
