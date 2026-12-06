package com.echorbit.railwayengineering.menu;

import com.echorbit.railwayengineering.blockentity.ControlledRetarderTrackBlockEntity;
import com.echorbit.railwayengineering.blockentity.SensorTrackBlockEntity;
import com.echorbit.railwayengineering.logic.FrequencySlots;
import com.echorbit.railwayengineering.logic.LinkOutput;
import com.echorbit.railwayengineering.logic.RetarderDrive;
import com.echorbit.railwayengineering.logic.SensorKind;
import com.echorbit.railwayengineering.network.SetRangePayload;
import com.echorbit.railwayengineering.registry.ModMenus;
import com.simibubi.create.content.redstone.link.LinkBehaviour;
import com.simibubi.create.foundation.blockEntity.behaviour.BlockEntityBehaviour;
import net.minecraft.core.BlockPos;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.chat.Component;
import net.minecraft.world.Container;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.inventory.ClickType;
import net.minecraft.world.inventory.Slot;
import net.minecraft.world.item.ItemStack;

import java.util.Locale;

/**
 * The frequency editor: two address slots, and -- on the devices that have one -- a single setting
 * row: the full scale of an instrument, or the critical speed of a controlled retarder.
 *
 * <p><b>Why a menu at all.</b> The frequencies used to be set by clicking two pads modelled
 * between the rails. That failed for a geometric reason that could not be fixed from this side: a
 * track's selection shape is a flat plate topping out at 4/16, so a view ray from anywhere a player
 * actually stands reaches the <i>side</i> of that plate first and lands below the pads, and the
 * click misses. The dial that set the full scale failed the same way, for the same reason. Moving
 * both into a menu removes the geometry from the problem entirely -- a menu slot is a rectangle on a
 * screen and cannot be missed.
 *
 * <p><b>Nothing else is in here on purpose.</b> No link block, no module item, no naming step, no
 * cable. Two slots that read and write {@code LinkBehaviour} directly (see {@link FrequencySlots}),
 * so whatever the player drops in is the frequency from that moment on, and emptying a slot removes
 * that frequency.
 *
 * <p>The menu holds no state of its own, which is what keeps it correct when the same block is
 * edited from somewhere else -- a blueprint, a clipboard paste, AFN's own board. Every read goes
 * through the behaviour.
 */
public class FrequencyMenu extends AbstractContainerMenu {

    /** Panel width, shared with the screen. */
    public static final int WIDTH = 176;

    /**
     * Panel heights. The setting row only exists on the devices that have one -- the two instruments
     * that measure something, and the controlled retarder -- and a panel with a hole where a row
     * would be looks broken rather than plain.
     *
     * <p>The taller panel is sized from the row: the brass plate the value sits on, the slider below
     * it, and four pixels between the slider's foot and the inventory title -- a panel that ends
     * flush against the last row of slots reads as cropped.
     */
    public static final int HEIGHT_ROW = 188;
    public static final int HEIGHT_PLAIN = 160;

    /**
     * Slot geometry, shared with the screen.
     *
     * <p>These are the item positions; the frame the screen draws around a slot is one pixel up and
     * left of them, which is the same convention vanilla uses. Kept here rather than duplicated in
     * the screen so the frame cannot drift off the slot it belongs to.
     *
     * <p><b>The 72 px spacing is set by the English label, not the Chinese one.</b> "Frequency 1"
     * is about 60 px wide and "频率 1" about 28; at the previous 56 px spacing the Chinese pair sat
     * comfortably and the English pair overlapped by a few pixels. The slots are centred on the
     * panel at 52 and 124 rather than pushed out to the edges, so the two labels clear each other
     * by about 10 px in either language.
     */
    public static final int SLOT_X_FIRST = 43;
    public static final int SLOT_X_SECOND = 115;
    public static final int SLOT_Y = 34;

    /**
     * The setting row: a caption line and the slider under it.
     *
     * <p>The readout lives on the caption line rather than on the slider for a practical reason:
     * vanilla draws a slider's caption centred on the track, and the handle then covers the middle
     * of it exactly when the value is mid-range -- which is where a player watching a number change
     * is looking. Above the track the handle never touches it.
     *
     * <p>The slider spans the panel's inner width, which is what makes the two ends of the range
     * read as the two ends of a scale rather than as a value that happens to be short.
     */
    public static final int ROW_LABEL_Y = 58;
    public static final int ROW_SLIDER_Y = 72;
    public static final int ROW_SLIDER_H = 20;
    public static final int ROW_X = 8;
    public static final int ROW_W = WIDTH - 16;
    /** The brass plate the value is read off: one pixel of padding around a twelve pixel plate. */
    public static final int ROW_PLATE_H = 12;

    /** The player's own inventory column, shared with the screen. */
    public static final int INV_X = 8;

    private final BlockPos pos;
    private final FrequencySlots frequencies;
    /** The instrument, when this editor belongs to one; {@code null} for the controlled retarder. */
    private final SensorTrackBlockEntity sensor;
    /**
     * The controlled retarder, when this editor belongs to one; {@code null} for an instrument.
     *
     * <p>One of the two is always null: the row under the addresses is either a full scale or a
     * critical speed, never both, so there is no ambiguity about which is shown.
     */
    private final ControlledRetarderTrackBlockEntity retarder;

    /** First inventory row. Moves down by the setting row when the device has one. */
    public final int inventoryY;
    /** The hotbar row: four pixels below three inventory rows. */
    public final int hotbarY;
    /** Panel height, shared with the screen. */
    public final int height;

    public FrequencyMenu(int id, Inventory inventory, BlockPos pos, LinkBehaviour link,
                         SensorTrackBlockEntity sensor, ControlledRetarderTrackBlockEntity retarder) {
        super(ModMenus.FREQUENCY.get(), id);
        this.pos = pos;
        this.frequencies = new FrequencySlots(link);
        this.sensor = sensor;
        this.retarder = retarder;

        boolean withRow = hasRow();
        this.inventoryY = withRow ? 108 : 76;
        this.hotbarY = this.inventoryY + 54 + 4;
        this.height = withRow ? HEIGHT_ROW : HEIGHT_PLAIN;

        addSlot(new FrequencySlot(frequencies, 0, SLOT_X_FIRST, SLOT_Y));
        addSlot(new FrequencySlot(frequencies, 1, SLOT_X_SECOND, SLOT_Y));

        for (int row = 0; row < 3; row++) {
            for (int column = 0; column < 9; column++) {
                addSlot(new Slot(inventory, column + row * 9 + 9,
                        INV_X + column * 18, inventoryY + row * 18));
            }
        }
        for (int column = 0; column < 9; column++) {
            addSlot(new Slot(inventory, column, INV_X + column * 18, hotbarY));
        }
    }

    /**
     * The block this editor belongs to.
     *
     * <p>Exposed so a drop that did not come from a click -- JEI's ghost ingredient -- can say which
     * block it meant, and so the server can check that the packet is talking about the same menu the
     * player has open.
     */
    public BlockPos pos() {
        return pos;
    }

    /**
     * Rebuild the menu on the client from the packet.
     *
     * <p>The position is read exactly once: a second {@code readBlockPos} would consume the bytes
     * after it and rebuild the menu against a block that does not exist.
     *
     * <p>The device is resolved from the position for the same reason as the behaviour: the
     * client has nothing else, and the block entity is certain to be loaded -- the player is standing
     * next to the thing they just clicked. Whatever it turns out to be decides whether the panel has
     * a setting row and which number that row sets: an instrument's full scale, or a controlled
     * retarder's critical speed.
     */
    public static FrequencyMenu fromNetwork(int id, Inventory inventory, RegistryFriendlyByteBuf buf) {
        BlockPos pos = buf.readBlockPos();
        Player player = inventory.player;
        LinkBehaviour link = linkAt(player, pos);
        SensorTrackBlockEntity sensor = player != null
                && player.level().getBlockEntity(pos) instanceof SensorTrackBlockEntity instrument
                ? instrument
                : null;
        ControlledRetarderTrackBlockEntity retarder = player != null
                && player.level().getBlockEntity(pos) instanceof ControlledRetarderTrackBlockEntity device
                ? device
                : null;
        return new FrequencyMenu(id, inventory, pos, link, sensor, retarder);
    }

    /**
     * The behaviour that owns the frequencies, or {@code null} when the block entity is not loaded.
     *
     * <p>Looked up rather than handed in, because the client rebuilds this menu from a packet and
     * has nothing but the position. A missing block entity is not an error -- the menu simply reads
     * empty -- and it resolves itself as soon as the chunk arrives.
     */
    private static LinkBehaviour linkAt(Player player, BlockPos pos) {
        if (player == null) {
            return null;
        }
        return BlockEntityBehaviour.get(player.level(), pos, LinkBehaviour.TYPE);
    }

    @Override
    public boolean stillValid(Player player) {
        if (player.level().getBlockEntity(pos) == null) {
            return false;
        }
        return player.distanceToSqr(pos.getX() + 0.5, pos.getY() + 0.5, pos.getZ() + 0.5) <= 64.0;
    }

    // --------------------------------------------------------------- the setting row

    /**
     * Whether the panel shows the setting row under the two addresses.
     *
     * <p>Two devices have one, and they are different kinds of number: an instrument's full scale,
     * and a controlled retarder's critical speed. Both are a single integer per device, both are
     * what the device acts on, and both are dragged on the same slider -- so the row is shared and
     * only the caption, the box and the readout change. Everything else gets the short panel.
     */
    public boolean hasRow() {
        return hasRange() || hasStep();
    }

    /** Whether the row sets an instrument's full scale. */
    public boolean hasRange() {
        return sensor != null;
    }

    /**
     * Whether the row sets a controlled retarder's critical speed.
     *
     * <p>This is the same control the trackside pot and the plain retarder track answer to a wrench
     * for: four steps, in m/s. It is a slider here rather than a wrench gesture because the
     * retarder track's own interface is this screen, and the section's setting is a number a driver
     * tunes once against the hump, not a knob to nudge in passing.
     */
    public boolean hasStep() {
        return retarder != null;
    }

    /**
     * The value the device currently uses.
     *
     * <p>A box value in both cases: m/s for a speed sensor, hundreds of kpg for a scale, and the
     * index of a critical-speed step for the retarder. The slider deals in box values only; the
     * multiplication into a unit happens in {@link #formatRow}.
     */
    public int rowIndex() {
        if (retarder != null) {
            return retarder.step();
        }
        if (sensor != null) {
            return sensor.rangeIndex();
        }
        return LinkOutput.DEFAULT_SPEED_SCALE;
    }

    /** Lowest box value the slider may span: step 0, or the instrument's own minimum. */
    public int rowMin() {
        return retarder != null ? 0 : LinkOutput.MIN_SCALE;
    }

    public int rowMax() {
        if (retarder != null) {
            return RetarderDrive.POT_CRITICAL_STEPS.length - 1;
        }
        return sensor != null ? sensor.rangeMaxIndex() : LinkOutput.MAX_SPEED_SCALE;
    }

    /**
     * The value as it is read on the device: m/s as-is, mass multiplied out to kpg, a retarder's step
     * multiplied out to the critical speed it stands for.
     *
     * <p>Takes the box value as an argument rather than reading the block entity, because the
     * slider draws a number that leads the device by one drag: while the handle is moving, the
     * readout has to show where the handle <i>is</i>, not where the setting still is.
     *
     * <p>The retarder's readout is in m/s, not "step 3 of 4": the four steps are a convenience for
     * the hand, and the number that decides whether a wagon is held is the speed. The notches on the
     * slider are what says how many steps there are.
     */
    public Component formatRow(int index) {
        if (retarder != null) {
            int step = Math.max(0, Math.min(rowMax(), index));
            double speed = RetarderDrive.blocksPerTickToMps(RetarderDrive.POT_CRITICAL_STEPS[step]);
            return Component.literal(String.format(Locale.ROOT, "%.1f m/s", speed));
        }
        boolean mass = sensor != null && sensor.kind() == SensorKind.WEIGH;
        int value = mass ? index * LinkOutput.MASS_SCALE_STEP : index;
        // Grouped for mass only: a box value of 1000000 is 100,000,000 kpg, and eight digits with no
        // separators is a number nobody reads at a glance. m/s never exceeds three digits.
        return Component.literal((mass ? String.format(Locale.ROOT, "%,d", value)
                : Integer.toString(value)) + (mass ? " kpg" : " m/s"));
    }

    /**
     * Client side: send the value the player dragged the slider to.
     *
     * <p>The client cannot write it directly: it lives on the server's block entity and is what the
     * device acts on, so a local write would be overwritten by the next block entity update after
     * briefly showing a number the device never used.
     */
    public void setRow(int value) {
        if (!hasRow()) {
            return;
        }
        int next = Math.max(rowMin(), Math.min(rowMax(), value));
        if (next != rowIndex()) {
            SetRangePayload.sendToServer(pos, next);
        }
    }

    /**
     * Server side: apply a value that arrived in a packet.
     *
     * <p>Clamped again here rather than trusted: the packet is the client's word, and the two bounds
     * are what keeps a hostile value from turning the instrument's output into a constant 15 or a
     * constant 0 -- or from indexing a critical-speed step that does not exist. The retarder takes
     * the step for its whole section, since the section shares one enable and therefore one setting.
     */
    public void applyRow(int value) {
        if (retarder != null) {
            retarder.setSectionStep(value);
            return;
        }
        if (sensor != null) {
            sensor.setRangeIndex(value);
        }
    }

    /**
     * The two frequency slots are read-only, and clicking one copies what is in the player's hand.
     *
     * <p><b>A frequency is an address, not a container.</b> Whatever sits in the slot is the
     * address a device listens on; it is not a thing the player gave up. Vanilla's click handler
     * does not know that -- it moves the carried stack into the slot and leaves the player one
     * stack poorer -- so the whole click is taken over here and the carried stack is only read.
     * Nothing is inserted, nothing is removed, and the hand is exactly as full afterwards as it
     * was before.
     *
     * <p><b>Empty hand clears.</b> That is the only way to take an address back now that the slot
     * cannot be emptied with a click, and it is also the gesture a player reaches for: point at the
     * address, with nothing in hand, to wipe it.
     *
     * <p>Every other click type on these two slots is swallowed. Shift-click, number-key swap,
     * drag, double-click gather and drop all end in the same place -- moving an item -- and none of
     * them can mean anything when the slot is a label. Swallowing them also keeps the carried stack
     * untouched, which is the point.
     *
     * <p>Server side only. The client runs this too, as a prediction, and writing there would mean
     * running {@code LinkBehaviour.setFrequency} on the wrong side (see {@link FrequencySlots});
     * the address arrives back through the block entity update a moment later.
     */
    @Override
    public void clicked(int slotId, int button, ClickType clickType, Player player) {
        if (slotId >= 0 && slotId < FrequencySlots.SIZE) {
            if (clickType == ClickType.PICKUP && !player.level().isClientSide) {
                ItemStack held = getCarried();
                frequencies.setItem(slotId, held.isEmpty() ? ItemStack.EMPTY : held.copyWithCount(1));
                frequencies.setChanged();
            }
            return;
        }
        super.clicked(slotId, button, clickType, player);
    }

    /**
     * Shift-click does nothing here.
     *
     * <p>Two slots are the whole point of the menu and both are single-item, so "move this stack
     * into the other slot" is never what the player meant; leaving the stack where it is says that
     * better than shuffling it about.
     */
    @Override
    public ItemStack quickMoveStack(Player player, int index) {
        return ItemStack.EMPTY;
    }

    /**
     * A slot that displays one address and cannot be filled or emptied by hand.
     *
     * <p>{@code mayPlace} and {@code mayPickup} are both false so the vanilla paths that never reach
     * {@link #clicked} -- a drag that ends on the slot, a number key swap, a hopper-like transfer --
     * find nothing they are allowed to do. The slot is a label with an item drawn in it, not a place
     * things go. {@code getMaxStackSize} stays at one because the address is the item, and a count
     * never takes part in it.
     */
    private static final class FrequencySlot extends Slot {
        private FrequencySlot(Container container, int index, int x, int y) {
            super(container, index, x, y);
        }

        @Override
        public boolean mayPlace(ItemStack stack) {
            return false;
        }

        @Override
        public boolean mayPickup(Player player) {
            return false;
        }

        @Override
        public int getMaxStackSize() {
            return 1;
        }
    }
}
