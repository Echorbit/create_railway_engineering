package com.echorbit.railwayengineering.blockentity;

import com.echorbit.railwayengineering.block.DispatchDeskBlock;
import com.echorbit.railwayengineering.logic.DeviceKind;
import com.echorbit.railwayengineering.logic.DispatchDeskReadout;
import com.echorbit.railwayengineering.logic.GogglePanel;
import com.echorbit.railwayengineering.logic.RetarderDrive;
import com.echorbit.railwayengineering.logic.SpeedUnit;
import com.echorbit.railwayengineering.registry.ModBlockEntities;
import com.simibubi.create.AllSoundEvents;
import com.simibubi.create.api.equipment.goggles.IHaveGoggleInformation;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import net.minecraft.ChatFormatting;
import net.minecraft.core.BlockPos;
import net.minecraft.core.HolderLookup;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;
import net.minecraft.network.protocol.Packet;
import net.minecraft.network.protocol.game.ClientGamePacketListener;
import net.minecraft.network.protocol.game.ClientboundBlockEntityDataPacket;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;

/**
 * Dispatch desk: holds one device position, polls it, and shows the result on its own worktop.
 *
 * <p>The readout is mirrored to the client as plain numbers plus a label, not as a finished string:
 * the desk face draws text from a font, so the line has to be assembled where the font lives, and a
 * server-formatted string would freeze the server's locale into the desk. The client formats
 * {@link DispatchDeskReadout} through translation keys instead.
 *
 * <p>Polling is throttled to every fifth tick. Everything a desk shows moves at train speed, not at
 * tick speed, and a section that is standing still would otherwise push a packet every tick for no
 * visible change — the hash comparison is what actually stops that, the throttle only bounds the
 * work.
 */
public class DispatchDeskBlockEntity extends BlockEntity implements IHaveGoggleInformation {

    /** How far the desk looks for a device, in blocks. A desk controls the yard it stands in. */
    public static final int SCAN_RADIUS = 16;

    /** Vertical reach: devices are on the track, the desk is beside it, but a yard can be terraced. */
    private static final int SCAN_HEIGHT = 6;

    private static final int POLL_INTERVAL = 5;

    private static final String TAG_TARGET = "target";
    private static final String TAG_KIND = "kind";
    private static final String TAG_LABEL = "label";
    private static final String TAG_VALUES = "values";
    private static final String TAG_OCCUPIED = "occupied";
    private static final String TAG_DIR = "dir";

    /** Bound device position, or null when the desk is empty. */
    private BlockPos target;
    private DeviceKind kind = DeviceKind.NONE;
    private String label = "";
    private double va;
    private double vb;
    private double vc;
    private boolean occupied;
    private int dir;
    private int lastHash;

    public DispatchDeskBlockEntity(BlockPos pos, BlockState state) {
        super(ModBlockEntities.DISPATCH_DESK.get(), pos, state);
    }

    // ------------------------------------------------------------ Polling

    public void tick() {
        Level level = getLevel();
        if (level == null || level.isClientSide) {
            return;
        }
        if (level.getGameTime() % POLL_INTERVAL != 0) {
            return;
        }
        if (target == null) {
            if (kind != DeviceKind.NONE) {
                apply(DeviceKind.NONE, "", 0, 0, 0, false, 0);
                pushUpdate();
            }
            return;
        }
        DeviceKind found = read(target);
        if (found == DeviceKind.NONE) {
            // The device is gone (broken, or replaced by plain track). Keep the position so the desk
            // says "missing" rather than silently forgetting which workstation this was.
            apply(DeviceKind.NONE, "", 0, 0, 0, false, 0);
            if (kind == DeviceKind.NONE) {
                pushUpdate();
            }
            return;
        }
        pushUpdateIfChanged();
    }

    /** Read the device into the cached fields. Returns what was found. */
    private DeviceKind read(BlockPos pos) {
        Level level = getLevel();
        if (level == null) {
            return DeviceKind.NONE;
        }
        BlockEntity be = level.getBlockEntity(pos);
        DeviceKind found = DeviceKind.of(be);
        switch (found) {
            case SECTION -> {
                SectionSensorBlockEntity section = (SectionSensorBlockEntity) be;
                // -1 / 0 / 1 from the section, mapped to 2 / 0 / 1 for the face, so "no movement"
                // is the default rather than the value a missing field would leave behind.
                int code = section.directionCode();
                apply(found, section.name(), section.length(), section.cars(), section.axles(),
                        section.occupied(), code > 0 ? 1 : code < 0 ? 2 : 0);
            }
            case SPEED -> {
                SensorTrackBlockEntity sensor = (SensorTrackBlockEntity) be;
                apply(found, "", sensor.speedMps(), sensor.peakMps(), 0, false, 0);
            }
            case WEIGH -> {
                SensorTrackBlockEntity sensor = (SensorTrackBlockEntity) be;
                apply(found, "", sensor.carMass(), sensor.trainMass(), sensor.axleLoad(), false, 0);
            }
            case RETARDER -> {
                RetarderTrackBlockEntity retarder = (RetarderTrackBlockEntity) be;
                apply(found, "", retarder.criticalSpeed(), 0, 0, false, 0);
            }
            default -> apply(DeviceKind.NONE, "", 0, 0, 0, false, 0);
        }
        return found;
    }

    private void apply(DeviceKind newKind, String newLabel, double a, double b, double c,
                       boolean newOccupied, int newDir) {
        kind = newKind;
        label = newLabel;
        va = a;
        vb = b;
        vc = c;
        occupied = newOccupied;
        dir = newDir;
    }

    private void pushUpdateIfChanged() {
        int hash = Objects.hash(kind, label, va, vb, vc, occupied, dir);
        if (hash != lastHash) {
            lastHash = hash;
            pushUpdate();
        }
    }

    private void pushUpdate() {
        setChanged();
        Level level = getLevel();
        if (level != null) {
            level.sendBlockUpdated(worldPosition, getBlockState(), getBlockState(), Block.UPDATE_CLIENTS);
        }
    }

    // ------------------------------------------------------------ Binding

    /**
     * Step to the next device around the desk.
     *
     * <p>Ordered by distance, then by position so the order does not shuffle between clicks when two
     * devices are equidistant. Starting from the current binding means repeated clicks walk the yard
     * in a stable ring instead of jumping about.
     */
    public void cycleTarget(Player player) {
        Level level = getLevel();
        if (level == null || level.isClientSide) {
            return;
        }
        List<BlockPos> devices = devicesNear(level);
        if (devices.isEmpty()) {
            target = null;
            apply(DeviceKind.NONE, "", 0, 0, 0, false, 0);
            pushUpdate();
            announce(player, Component.translatable("message.create_railway_engineering.desk_none"));
            return;
        }
        int index = target == null ? -1 : devices.indexOf(target);
        target = devices.get((index + 1) % devices.size());
        setChanged();
        read(target);
        lastHash = Objects.hash(kind, label, va, vb, vc, occupied, dir);
        pushUpdate();
        announce(player, Component.translatable("message.create_railway_engineering.desk_bound",
                Component.translatable(kind.translationKey()), label));
    }

    /** Drop the binding. The desk goes back to asking for a device. */
    public void clearBinding(Player player) {
        target = null;
        apply(DeviceKind.NONE, "", 0, 0, 0, false, 0);
        pushUpdate();
        announce(player, Component.translatable("message.create_railway_engineering.desk_unbound"));
    }

    private List<BlockPos> devicesNear(Level level) {
        List<BlockPos> found = new ArrayList<>();
        BlockPos min = worldPosition.offset(-SCAN_RADIUS, -SCAN_HEIGHT, -SCAN_RADIUS);
        BlockPos max = worldPosition.offset(SCAN_RADIUS, SCAN_HEIGHT, SCAN_RADIUS);
        for (BlockPos pos : BlockPos.betweenClosed(min, max)) {
            if (DeviceKind.of(level.getBlockEntity(pos)) == DeviceKind.NONE) {
                continue;
            }
            found.add(pos.immutable());
        }
        found.sort(Comparator
                .comparingDouble((BlockPos pos) -> pos.distSqr(worldPosition))
                .thenComparingLong(BlockPos::asLong));
        return found;
    }

    // ------------------------------------------------------------ Operating

    /**
     * Run the bound device's own wrench action from the desk.
     *
     * <p>Same action, same announcement, same sound as using the wrench on the device — the desk is a
     * remote hand, not a second set of semantics. A weighing section has no wrench action, so it says
     * so instead of pretending to do something.
     */
    public void operate(Player player) {
        Level level = getLevel();
        if (level == null || level.isClientSide) {
            return;
        }
        if (target == null) {
            announce(player, Component.translatable("message.create_railway_engineering.desk_none"));
            return;
        }
        BlockEntity be = level.getBlockEntity(target);
        DeviceKind found = DeviceKind.of(be);
        switch (found) {
            case RETARDER -> {
                if (be instanceof RetarderTrackBlockEntity retarder) {
                    double step = retarder.cycleCritical();
                    AllSoundEvents.WRENCH_ROTATE.playOnServer(level, worldPosition, 0.6f, 1.0f);
                    announce(player, Component.translatable(
                            "message.create_railway_engineering.pot_critical",
                            String.format(Locale.ROOT, "%.1f", RetarderDrive.blocksPerTickToMps(step))));
                }
            }
            case SPEED -> {
                if (be instanceof SensorTrackBlockEntity sensor) {
                    SpeedUnit unit = sensor.cycleUnit();
                    AllSoundEvents.WRENCH_ROTATE.playOnServer(level, worldPosition, 0.6f, 1.0f);
                    announce(player, Component.translatable(
                            "message.create_railway_engineering.speed_unit", unit.label()));
                }
            }
            case SECTION -> {
                if (be instanceof SectionSensorBlockEntity section) {
                    int nameIndex = section.cycleName();
                    AllSoundEvents.WRENCH_ROTATE.playOnServer(level, worldPosition, 0.6f, 1.0f);
                    announce(player, Component.translatable(
                            "message.create_railway_engineering.section_name", nameIndex + "G"));
                }
            }
            default -> announce(player, Component.translatable(
                    "message.create_railway_engineering.desk_no_action",
                    Component.translatable(found.translationKey())));
        }
        // The device changed its own state; pick the new value up immediately rather than on the
        // next poll, so the desk face never shows the old step next to the message about the new one.
        read(target);
        pushUpdateIfChanged();
    }

    private static void announce(Player player, Component message) {
        if (player != null) {
            player.displayClientMessage(message, true);
        }
    }

    // ------------------------------------------------------------ Readout for the renderer

    public DispatchDeskReadout readout() {
        return new DispatchDeskReadout(kind, label, va, vb, vc, occupied, dir, target != null);
    }

    // ------------------------------------------------------------ Goggles

    @Override
    public boolean addToGoggleTooltip(List<Component> tooltip, boolean isPlayerSneaking) {
        tooltip.add(GogglePanel.row(Component.translatable("create_railway_engineering.goggles.desk.title")
                .withStyle(ChatFormatting.WHITE)));
        if (target == null) {
            tooltip.add(GogglePanel.row(Component.translatable("create_railway_engineering.goggles.desk.empty")));
            return true;
        }
        Component device = Component.translatable(kind.translationKey());
        tooltip.add(GogglePanel.row(label.isEmpty()
                ? device
                : device.copy().append(" ").append(label)));
        switch (kind) {
            case SECTION -> {
                tooltip.add(GogglePanel.row(Component.translatable(
                        "create_railway_engineering.goggles.section.length",
                        String.format(Locale.ROOT, "%.1f", va), (int) vb)));
                tooltip.add(GogglePanel.row(occupied
                        ? Component.translatable("create_railway_engineering.goggles.section.occupied", (int) vb)
                        : Component.translatable("create_railway_engineering.goggles.section.free")));
                tooltip.add(GogglePanel.row(Component.translatable(
                        "create_railway_engineering.goggles.section.axles", (int) vc)));
            }
            case SPEED -> {
                tooltip.add(GogglePanel.row(Component.literal(
                        String.format(Locale.ROOT, "%.2f m/s", va))));
                tooltip.add(GogglePanel.row(Component.literal(
                        String.format(Locale.ROOT, "peak %.2f m/s", vb))));
            }
            case WEIGH -> {
                tooltip.add(GogglePanel.row(Component.literal(
                        String.format(Locale.ROOT, "car %.2f t", va))));
                tooltip.add(GogglePanel.row(Component.literal(
                        String.format(Locale.ROOT, "train %.2f t", vb))));
            }
            case RETARDER -> tooltip.add(GogglePanel.row(Component.literal(
                    String.format(Locale.ROOT, "%.1f m/s", RetarderDrive.blocksPerTickToMps(va)))));
            default -> tooltip.add(GogglePanel.row(
                    Component.translatable("create_railway_engineering.goggles.desk.missing")));
        }
        return true;
    }

    // ------------------------------------------------------------ Persistence and sync

    @Override
    protected void saveAdditional(CompoundTag tag, HolderLookup.Provider registries) {
        super.saveAdditional(tag, registries);
        if (target != null) {
            tag.putLong(TAG_TARGET, target.asLong());
        }
        tag.putByte(TAG_KIND, (byte) kind.ordinal());
        tag.putString(TAG_LABEL, label);
        tag.putDouble(TAG_VALUES + "0", va);
        tag.putDouble(TAG_VALUES + "1", vb);
        tag.putDouble(TAG_VALUES + "2", vc);
        tag.putBoolean(TAG_OCCUPIED, occupied);
        tag.putInt(TAG_DIR, dir);
    }

    @Override
    protected void loadAdditional(CompoundTag tag, HolderLookup.Provider registries) {
        super.loadAdditional(tag, registries);
        target = tag.contains(TAG_TARGET) ? BlockPos.of(tag.getLong(TAG_TARGET)) : null;
        DeviceKind[] kinds = DeviceKind.values();
        int ordinal = tag.getByte(TAG_KIND);
        kind = ordinal >= 0 && ordinal < kinds.length ? kinds[ordinal] : DeviceKind.NONE;
        label = tag.getString(TAG_LABEL);
        va = tag.getDouble(TAG_VALUES + "0");
        vb = tag.getDouble(TAG_VALUES + "1");
        vc = tag.getDouble(TAG_VALUES + "2");
        occupied = tag.getBoolean(TAG_OCCUPIED);
        dir = tag.getInt(TAG_DIR);
        lastHash = Objects.hash(kind, label, va, vb, vc, occupied, dir);
    }

    /**
     * Full tag on chunk load, so a desk that was already bound shows its reading before the first
     * poll. Without this the desk face is blank for a fraction of a second after every reload, and a
     * desk can be the only readout a player has.
     */
    @Override
    public CompoundTag getUpdateTag(HolderLookup.Provider registries) {
        return saveWithoutMetadata(registries);
    }

    @Override
    public Packet<ClientGamePacketListener> getUpdatePacket() {
        return ClientboundBlockEntityDataPacket.create(this);
    }

    /** Kept next to the block so the shape class and the block entity agree on one enum. */
    public DispatchDeskBlock.Shape shape() {
        return getBlockState().getValue(DispatchDeskBlock.SHAPE);
    }
}
