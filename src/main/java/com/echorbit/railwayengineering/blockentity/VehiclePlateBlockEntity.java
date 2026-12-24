package com.echorbit.railwayengineering.blockentity;

import com.echorbit.railwayengineering.logic.GogglePanel;
import com.echorbit.railwayengineering.logic.PlateStyle;
import com.echorbit.railwayengineering.logic.SableBogeys;
import com.echorbit.railwayengineering.logic.VehicleNumbers;
import com.echorbit.railwayengineering.menu.VehiclePlateMenu;
import com.echorbit.railwayengineering.registry.ModBlockEntities;
import com.simibubi.create.api.equipment.goggles.IHaveGoggleInformation;
import com.simibubi.create.foundation.blockEntity.SmartBlockEntity;
import com.simibubi.create.foundation.blockEntity.behaviour.BlockEntityBehaviour;
import java.util.List;
import java.util.UUID;
import net.minecraft.ChatFormatting;
import net.minecraft.core.BlockPos;
import net.minecraft.core.HolderLookup;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.MenuProvider;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.state.BlockState;

/**
 * A carriage's nameplate: one save-unique serial and one player-chosen name and finish.
 *
 * <p><b>The number is the identity, the name and finish are the label.</b> The serial is allocated
 * once from {@link VehicleNumbers} and never reused; the name and {@link PlateStyle} are what the
 * player sets in the plate's window (a named name tag still sets the name as a shortcut, as on a
 * stop marker). Two carriages may share a name - names are for people, serials are for records -
 * but no two plates on one save may hold the same serial.
 *
 * <p><b>Where the identity belongs.</b> A plate is a block on the carriage itself, so its serial
 * travels with the physical car through coupling, uncoupling and blueprinting. A real carriage
 * carries several plates carrying the same running number and finish, so the identity lives in
 * {@link VehicleNumbers} keyed by the Sable sub-level, not in each plate. The first plate on a car
 * registers it; every other plate on the same car adopts the same record and refreshes its
 * displayed fields from it, and an edit from any one plate changes the record the rest read. A
 * copied plate finds its stored serial held by the original sub-level, so the copied car is issued
 * one fresh serial shared by all of its plates. That is the same owner-check the locomotive desk
 * uses, applied to a car that has no desk.
 */
public class VehiclePlateBlockEntity extends SmartBlockEntity
        implements MenuProvider, IHaveGoggleInformation {

    private static final String TAG_NUMBER = "plateNumber";
    private static final String TAG_NAME = "carName";
    private static final String TAG_TEXT_COLOR = "textColor";
    private static final String TAG_PLATE_COLOR = "plateColor";
    private static final String TAG_BORDER_COLOR = "borderColor";
    private static final String TAG_SIZE = "textSize";
    private static final String TAG_BOLD = "bold";
    private static final String TAG_ITALIC = "italic";

    /** Longest carriage name kept, counted in code points so a CJK glyph costs one. */
    public static final int NAME_LIMIT = 20;

    /** UTF-8 ceiling under the 64-byte string limit of the ATC consist payload. */
    private static final int NAME_BYTES = 60;

    /** Ticks between syncs with the car's shared identity. */
    private static final int CHECK_PERIOD = 5;

    /** This plate's save-unique serial, {@code C000001}, or empty until allocated. */
    private String plateNumber = "";

    /** The player's name for the carriage; empty means show the serial instead. */
    private String carName = "";

    /** The finish shared by every plate on this carriage. */
    private PlateStyle style = PlateStyle.DEFAULT;

    private int timer;

    public VehiclePlateBlockEntity(BlockPos pos, BlockState state) {
        super(ModBlockEntities.VEHICLE_PLATE.get(), pos, state);
    }

    @Override
    public void addBehaviours(List<BlockEntityBehaviour> behaviours) {
    }

    @Override
    public void tick() {
        super.tick();
        Level level = getLevel();
        if (level == null || level.isClientSide) {
            return;
        }
        if (++timer < CHECK_PERIOD) {
            return;
        }
        timer = 0;
        syncIdentity();
    }

    /**
     * Adopt this car's shared identity, allocating a serial for a plate not yet on a car.
     *
     * <p>Plates on the same sub-level all read one record in {@link VehicleNumbers}: the first
     * plate registers the serial, name and finish, later plates and periodic syncs copy them into
     * this plate's synced fields, which is what makes every plate on the carriage display the same
     * content and update together after an edit. A plate standing on ordinary world blocks has no
     * sub-level, so it keeps a unique serial of its own until the car is assembled.
     */
    private void syncIdentity() {
        Level level = getLevel();
        if (!(level instanceof ServerLevel server)) {
            return;
        }
        VehicleNumbers numbers = VehicleNumbers.get(server);
        UUID owner = SableBogeys.subLevelOf(level, this);
        if (owner == null) {
            if (plateNumber.isEmpty()) {
                plateNumber = numbers.allocate(null);
                changed();
            }
            return;
        }
        VehicleNumbers.Identity identity =
                numbers.register(owner, plateNumber, carName, style);
        if (!identity.number().equals(plateNumber) || !identity.name().equals(carName)
                || !identity.style().equals(style)) {
            plateNumber = identity.number();
            carName = identity.name();
            style = identity.style();
            changed();
        }
    }

    /** The save-unique serial; empty for the few ticks before allocation completes. */
    public String plateNumber() {
        return plateNumber;
    }

    /** The player's name for this carriage; empty when the serial stands in for it. */
    public String carName() {
        return carName;
    }

    /** The lettering and plate finish shown on this plate; shared with its car's other plates. */
    public PlateStyle style() {
        return style;
    }

    /** What a panel or the ATC roster prints: the chosen name, or the serial until one is given. */
    public String displayName() {
        return carName.isEmpty() ? plateNumber : carName;
    }

    /** Clean a typed carriage name: trim, drop control characters, cut to {@link #NAME_LIMIT}. */
    public static String cleanName(String raw) {
        if (raw == null) {
            return "";
        }
        String trimmed = raw.strip();
        StringBuilder out = new StringBuilder();
        int bytes = 0;
        for (int i = 0; i < trimmed.length(); ) {
            int cp = trimmed.codePointAt(i);
            i += Character.charCount(cp);
            if (Character.isISOControl(cp)) {
                continue;
            }
            if (out.codePointCount(0, out.length()) >= NAME_LIMIT) {
                break;
            }
            int size = new String(Character.toChars(cp))
                    .getBytes(java.nio.charset.StandardCharsets.UTF_8).length;
            if (bytes + size > NAME_BYTES) {
                break;
            }
            out.appendCodePoint(cp);
            bytes += size;
        }
        return out.toString();
    }

    /**
     * Set the carriage name, keeping the current finish.
     *
     * @return the name as stored, so the caller can echo back what was actually kept
     */
    public String setCarName(String raw) {
        return applySettings(raw, style);
    }

    /**
     * Apply a name and finish to the whole carriage.
     *
     * <p>Renaming or repainting one plate updates the car's shared record; the other plates on
     * this sub-level adopt it on their next sync. The serial is never changed here.
     *
     * @return the name as stored after cleaning and clamping, so the caller can echo it back
     */
    public String applySettings(String rawName, PlateStyle rawStyle) {
        String nextName = cleanName(rawName);
        PlateStyle nextStyle = (rawStyle == null ? style : rawStyle).sanitized();
        Level level = getLevel();
        UUID owner = level == null ? null : SableBogeys.subLevelOf(level, this);
        if (level instanceof ServerLevel server && owner != null) {
            // Register first in case the player edited before the first periodic tick.
            VehicleNumbers numbers = VehicleNumbers.get(server);
            numbers.register(owner, plateNumber, carName, style);
            VehicleNumbers.Identity updated = numbers.update(owner, nextName, nextStyle);
            if (updated != null) {
                boolean dirty = !updated.number().equals(plateNumber)
                        || !updated.name().equals(carName)
                        || !updated.style().equals(style);
                plateNumber = updated.number();
                carName = updated.name();
                style = updated.style();
                if (dirty) {
                    changed();
                }
                return carName;
            }
        }
        if (nextName.equals(carName) && nextStyle.equals(style)) {
            return carName;
        }
        carName = nextName;
        style = nextStyle;
        changed();
        return carName;
    }

    private void changed() {
        // On a Sable sub-level Create's own block-entity data packet is the channel that works,
        // which is why this entity is a SmartBlockEntity like the console and the gearbox.
        notifyUpdate();
        sendData();
    }

    @Override
    protected void write(CompoundTag tag, HolderLookup.Provider registries, boolean clientPacket) {
        super.write(tag, registries, clientPacket);
        tag.putString(TAG_NUMBER, plateNumber);
        tag.putString(TAG_NAME, carName);
        tag.putInt(TAG_TEXT_COLOR, style.textColor());
        tag.putInt(TAG_PLATE_COLOR, style.plateColor());
        tag.putInt(TAG_BORDER_COLOR, style.borderColor());
        tag.putInt(TAG_SIZE, style.size());
        tag.putBoolean(TAG_BOLD, style.bold());
        tag.putBoolean(TAG_ITALIC, style.italic());
    }

    @Override
    protected void read(CompoundTag tag, HolderLookup.Provider registries, boolean clientPacket) {
        super.read(tag, registries, clientPacket);
        plateNumber = tag.getString(TAG_NUMBER);
        carName = cleanName(tag.getString(TAG_NAME));
        style = new PlateStyle(
                tag.contains(TAG_TEXT_COLOR)
                        ? tag.getInt(TAG_TEXT_COLOR) : PlateStyle.DEFAULT_TEXT_COLOR,
                tag.contains(TAG_PLATE_COLOR)
                        ? tag.getInt(TAG_PLATE_COLOR) : PlateStyle.DEFAULT_PLATE_COLOR,
                tag.contains(TAG_BORDER_COLOR)
                        ? tag.getInt(TAG_BORDER_COLOR) : PlateStyle.DEFAULT_BORDER_COLOR,
                tag.contains(TAG_SIZE) ? tag.getInt(TAG_SIZE) : PlateStyle.SIZE_DEFAULT,
                tag.getBoolean(TAG_BOLD),
                tag.getBoolean(TAG_ITALIC)).sanitized();
        // A stored serial is a claim, not proof: the next periodic sync adopts the car's record.
    }

    // ------------------------------------------------------------------ settings window

    @Override
    public AbstractContainerMenu createMenu(int id, Inventory inventory, Player player) {
        return new VehiclePlateMenu(id, inventory, worldPosition, this,
                plateNumber, carName, style);
    }

    @Override
    public Component getDisplayName() {
        return Component.translatable("create_railway_engineering.plate.window.title");
    }

    // ------------------------------------------------------------------ goggles

    @Override
    public boolean addToGoggleTooltip(List<Component> tooltip, boolean isPlayerSneaking) {
        tooltip.add(GogglePanel.row(Component.translatable(
                "create_railway_engineering.goggles.plate.title")));
        tooltip.add(GogglePanel.row(Component.translatable(
                "create_railway_engineering.goggles.plate.number",
                plateNumber.isEmpty() ? "\u2014" : plateNumber)));
        tooltip.add(GogglePanel.row(carName.isEmpty()
                ? Component.translatable("create_railway_engineering.goggles.plate.name.none")
                        .withStyle(ChatFormatting.DARK_GRAY)
                : Component.translatable("create_railway_engineering.goggles.plate.name", carName)));
        tooltip.add(GogglePanel.row(Component.translatable(
                        "create_railway_engineering.goggles.plate.pos",
                        worldPosition.getX(), worldPosition.getZ())
                .withStyle(ChatFormatting.DARK_GRAY)));
        return true;
    }
}
