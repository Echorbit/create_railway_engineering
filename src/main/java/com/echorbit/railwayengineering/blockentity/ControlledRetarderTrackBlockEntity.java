package com.echorbit.railwayengineering.blockentity;

import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.entity.player.Player;

import com.echorbit.railwayengineering.block.ControlledRetarderTrackBlock;
import com.echorbit.railwayengineering.block.RetarderTrackBlock;
import com.echorbit.railwayengineering.logic.ControlledSection;
import com.echorbit.railwayengineering.logic.GogglePanel;
import com.echorbit.railwayengineering.logic.ProbeReport;
import com.echorbit.railwayengineering.logic.RetarderDrive;
import com.echorbit.railwayengineering.logic.TrackLinkSlots;
import com.echorbit.railwayengineering.logic.channel.ChannelPort;
import com.echorbit.railwayengineering.logic.channel.ChannelPorts;
import com.echorbit.railwayengineering.registry.ModBlockEntities;
import com.simibubi.create.api.equipment.goggles.IHaveGoggleInformation;
import com.simibubi.create.content.redstone.link.LinkBehaviour;
import com.simibubi.create.content.trains.track.TrackBlock;
import com.simibubi.create.content.trains.track.TrackBlockEntity;
import com.simibubi.create.foundation.blockEntity.behaviour.BlockEntityBehaviour;
import java.util.List;
import java.util.Locale;
import java.util.UUID;
import net.minecraft.ChatFormatting;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.HolderLookup;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;
import com.echorbit.railwayengineering.menu.FrequencyMenu;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.MenuProvider;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;

/**
 * Block entity of a controlled retarder section.
 *
 * <p>It holds a {@link RetarderDrive} like every other retarder here, and the only thing it adds is
 * the gate: the drive runs with {@code enabled = POWERED}, so without a redstone signal no brake
 * override is created and any override left from before is released immediately. "No signal" is
 * therefore not a state the machine stores — {@code POWERED} is a property of the whole connected
 * section (see {@link ControlledSection}), maintained by the block, so flipping one lever switches
 * every block joined to it and nothing needs resetting.
 *
 * <p>The cap follows the same gate: {@code PRESSED} is only ever true while the section is powered,
 * and the blockstate maps "not powered" to the sunk model, so an unwired section shows its caps
 * down. That is a display choice, not a second mechanism: there is no locking state to configure.
 */
public class ControlledRetarderTrackBlockEntity extends TrackBlockEntity implements IHaveGoggleInformation, MenuProvider {
    private static final String TAG_STEP = "critical_step";
    private static final String TAG_PRESS = "press_ticks";
    private static final String TAG_BRAKE = "braking";
    /** Channel identity: a device UUID that has to survive reloads, or AFN sees a new device each time. */
    private static final String TAG_DEVICE = "channel_device";

    private static final String GOGGLE = "create_railway_engineering.goggles.";

    private final RetarderDrive drive = new RetarderDrive();
    private boolean braking;
    /** Whether this block has already looked at its neighbours for the run's critical step. */
    private boolean stepAligned;

    /**
     * Wireless <b>receiver</b> on the two inboard slots. The strength it receives is treated exactly
     * like a redstone signal on the section — not as a second, parallel gate — so a run can be
     * switched by a lever, a wireless terminal or an AFN frequency board without the drive knowing
     * which one it was.
     */
    private LinkBehaviour link;
    /** Last strength Create's link network handed over; 0 when nothing is transmitting. */
    private int linkSignal;

    /**
     * The same gate over AFN, for transmitters that are not on Create's link network.
     *
     * <p>A wireless redstone terminal and an AFN device do not reach the section the same way: the
     * terminal writes into the link network, an AFN device (a pager, a dash panel, another addon's
     * block) publishes on a channel that Create's network knows nothing about. Without this port the
     * only inputs would be a lever and a terminal.
     *
     * <p>Both sources are kept apart and combined by {@link #wirelessSignal}, so neither can switch
     * the other's signal off: whichever is stronger switches the section.
     */
    private ChannelPort channel;
    private int channelSignal;
    private UUID deviceId;
    private ItemStack lastFirst = ItemStack.EMPTY;
    private ItemStack lastSecond = ItemStack.EMPTY;

    public ControlledRetarderTrackBlockEntity(BlockPos pos, BlockState state) {
        super(ModBlockEntities.CONTROLLED_RETARDER_TRACK.get(), pos, state);
    }

    @Override
    public void addBehaviours(List<BlockEntityBehaviour> behaviours) {
        super.addBehaviours(behaviours);
        link = LinkBehaviour.receiver(this, TrackLinkSlots.frequencySlots(), this::onLinkSignal);
        behaviours.add(link);
    }

    /**
     * A strength arrived from the link network.
     *
     * <p>The section is recomputed here rather than each block deciding for itself, because a
     * section shares one enable: a receiver on any one block has to switch the whole run, including
     * the blocks that have no frequency in them.
     */
    private void onLinkSignal(int power) {
        if (linkSignal == power) {
            return;
        }
        linkSignal = power;
        refreshSection();
    }

    /** A strength arrived from the channel; same treatment as the link's, they are OR-ed. */
    private void onChannelSignal(int power) {
        if (channelSignal == power) {
            return;
        }
        channelSignal = power;
        refreshSection();
    }

    private void refreshSection() {
        Level level = getLevel();
        if (level == null || level.isClientSide) {
            return;
        }
        ControlledSection.refresh(level, worldPosition);
        sendData();
    }

    /**
     * Received strength, from either input.
     *
     * <p>The section takes the strongest of what its blocks report, and a block reports the strongest
     * of its two inputs: a lever and a channel board can be used on the same run without one of them
     * holding the other's signal down.
     */
    public int wirelessSignal() {
        return Math.max(linkSignal, channelSignal);
    }

    public double criticalSpeed() {
        return drive.criticalSpeed();
    }

    /** The critical-speed step this block is set to, 0-based, as stored. */
    public int step() {
        return drive.criticalStep();
    }

    public double cycleCritical() {
        double speed = drive.cycleCritical();
        notifyUpdate();
        return speed;
    }

    /**
     * Set the critical step for the <b>whole section</b>, and return the speed it brakes at.
     *
     * <p>A section shares one enable, so it has to share one setting: a run where every block brakes
     * at a different speed is a run nobody can reason about, and the goggles would report a different
     * critical speed depending on which block the player happened to look at. Writing the section is
     * also what makes the setting worth one control surface -- the slider in the frequency editor --
     * instead of one per sleeper.
     *
     * <p>{@link ControlledSection#collect} is the geometric definition of "the same run", the same
     * one that decides which blocks a signal switches. The blocks are written one by one rather than
     * through a blockstate because the step lives in each block entity; each write is a
     * {@code notifyUpdate} so a client with the editor open redraws at once.
     */
    public void setSectionStep(int step) {
        // Clamped by the drive itself; read it back rather than trusting the argument, so the value
        // written to the rest of the section is the one this block will actually brake at.
        drive.setCriticalStep(step);
        int actual = drive.criticalStep();
        Level level = getLevel();
        if (level != null && !level.isClientSide) {
            for (BlockPos other : ControlledSection.collect(level, worldPosition)) {
                if (other.equals(worldPosition)) {
                    continue;
                }
                if (level.getBlockEntity(other) instanceof ControlledRetarderTrackBlockEntity neighbour
                        && neighbour.drive.criticalStep() != actual) {
                    neighbour.drive.setCriticalStep(actual);
                    neighbour.notifyUpdate();
                }
            }
        }
        notifyUpdate();
    }

    /**
     * Engineer's Goggles panel: step, critical speed, whether the section is switched in, and
     * whether it is braking right now.
     *
     * <p>The signal row is the one that matters here: it separates "wired up but no train" from
     * "nothing is powering this section", which are the same picture otherwise.
     */
    @Override
    public boolean addToGoggleTooltip(List<Component> tooltip, boolean isPlayerSneaking) {
        BlockState state = getBlockState();
        if (!(state.getBlock() instanceof ControlledRetarderTrackBlock)) {
            return false;
        }
        if (!RetarderTrackBlock.isStraightShape(state.getValue(TrackBlock.SHAPE))) {
            return false;
        }
        boolean powered = state.getValue(ControlledRetarderTrackBlock.POWERED);
        Level level = getLevel();
        int sectionSize = level == null ? 1 : ControlledSection.collect(level, worldPosition).size();

        tooltip.add(GogglePanel.row(Component.translatable(GOGGLE + "section", sectionSize)));
        tooltip.add(GogglePanel.row(Component.translatable(GOGGLE + "step",
                drive.criticalStep() + 1, RetarderDrive.POT_CRITICAL_STEPS.length)));
        tooltip.add(GogglePanel.row(Component.translatable(GOGGLE + "critical", mps())));
        tooltip.add(GogglePanel.row(Component.translatable(GOGGLE + (powered ? "signal.on" : "signal.off"))));
        if (wirelessSignal() > 0) {
            tooltip.add(GogglePanel.row(Component.translatable(GOGGLE + "link.input", wirelessSignal())));
        }
        if (!powered) {
            // "Idle" would be misleading: without a signal nothing is being measured at all
            tooltip.add(GogglePanel.row(Component.translatable(GOGGLE + "working.disabled")
                    .withStyle(ChatFormatting.DARK_GRAY)));
        } else {
            tooltip.add(GogglePanel.row(Component.translatable(GOGGLE + (braking ? "working.on" : "working.off"))));
        }
        return true;
    }

    private String mps() {
        return String.format(Locale.ROOT, "%.1f", RetarderDrive.blocksPerTickToMps(drive.criticalSpeed()));
    }

    @Override
    public void tick() {
        super.tick();
        Level level = getLevel();
        if (level == null || level.isClientSide) {
            return;
        }
        BlockPos pos = worldPosition;
        BlockState state = getBlockState();
        // External tools editing the chunk directly bypass onRemove, leaving a stray block entity
        if (!(level.getBlockState(pos).getBlock() instanceof ControlledRetarderTrackBlock)) {
            level.removeBlockEntity(pos);
            return;
        }
        if (!RetarderTrackBlock.isStraightShape(state.getValue(TrackBlock.SHAPE))) {
            return;
        }
        // Once per load, take the run's critical step. Placement already does this (see
        // ControlledRetarderTrackBlock#onPlace), but a block laid before its neighbour's block entity
        // existed -- or one restored from a save written while the run was being built -- would
        // otherwise keep a default and brake at a different speed from the rest of its own section.
        if (!stepAligned) {
            stepAligned = true;
            joinRunStep(level, pos);
        }
        // The channel is read every tick, not only when something else happens: whether a section is
        // switched in can depend on it, and a receiver with no traffic costs one version comparison.
        syncChannel(level);
        int received = channel == null ? 0 : channel.receivedStrength();
        if (received != channelSignal) {
            onChannelSignal(received);
            // The section was just rewritten from the world, so the cached state is stale; reading it
            // again applies the change in this tick instead of the next one.
            state = level.getBlockState(pos);
        }
        // Fallback for the one signal change that never reaches neighborChanged: a chunk loaded with
        // the lever already on. Only the "own signal, flag still clear" direction is healed here; a
        // block that is powered by another block of its section must not read its own empty
        // surroundings and switch the section off, which is also why this is not a per-tick
        // recompute — that would flood fill the section once per block per tick.
        if (!state.getValue(ControlledRetarderTrackBlock.POWERED) && level.hasNeighborSignal(pos)) {
            state = ControlledRetarderTrackBlock.refreshPowered(level, pos, state);
        }
        boolean powered = state.getValue(ControlledRetarderTrackBlock.POWERED);

        double[] dir = RetarderTrackBlock.trackDirection(state);
        RetarderDrive.State st = drive.tick(level, pos, dir[0], dir[1], powered);

        if (braking != st.braking()) {
            braking = st.braking();
            sendData();
        }
        // Without a signal the caps stay sunk; the blockstate handles that, so only press while on
        if (state.getValue(ControlledRetarderTrackBlock.PRESSED) != st.pressed()) {
            level.setBlock(pos, state.setValue(ControlledRetarderTrackBlock.PRESSED, st.pressed()), Block.UPDATE_ALL);
            if (st.pressed()) {
                level.playSound(null, pos, SoundEvents.METAL_PRESSURE_PLATE_CLICK_ON,
                        SoundSource.BLOCKS, 0.22f, 1.6f);
            }
        }
    }

    /** Release every brake override when the block is broken or replaced. */
    public void releaseAll(BlockPos controller) {
        drive.releaseAll(controller);
    }

    /**
     * Make a newly placed block take the critical step of the run it joined.
     *
     * <p>The other direction would be worse: a block laid with its default step against a run set to
     * the shunting limit would put the whole run back to default, silently undoing a setting the
     * player made from the editor. So a new block is the one that changes, and only itself -- the
     * rest of the run keeps what it had, which is also what makes laying a long run block by block
     * end with one setting rather than fifty.
     *
     * <p>Only the eight horizontal neighbours are checked, not the whole section: a block with a
     * neighbour on the same heading is joining that neighbour's run by definition (see
     * {@link ControlledSection}), so one hop is enough, and one hop on a placement is cheap where a
     * flood fill is not.
     *
     * <p>Where a block joins two runs that disagree, the first neighbour found wins. That case is a
     * build that was going to be re-set from the editor anyway, and picking one run's setting is
     * better than leaving the block on a default neither run uses.
     */
    public static void joinRunStep(Level level, BlockPos pos) {
        if (level.isClientSide
                || !(level.getBlockEntity(pos) instanceof ControlledRetarderTrackBlockEntity self)) {
            return;
        }
        for (int stepX = -1; stepX <= 1; stepX++) {
            for (int stepZ = -1; stepZ <= 1; stepZ++) {
                if (stepX == 0 && stepZ == 0) {
                    continue;
                }
                BlockPos next = pos.offset(stepX, 0, stepZ);
                if (!(level.getBlockEntity(next) instanceof ControlledRetarderTrackBlockEntity neighbour)) {
                    continue;
                }
                if (neighbour.drive.criticalStep() != self.drive.criticalStep()) {
                    self.drive.setCriticalStep(neighbour.drive.criticalStep());
                    self.notifyUpdate();
                }
                return;
            }
        }
    }

    /** Body of {@code /create_railway_engineering pot probe} for a controlled section. */
    public static List<Component> probe(Level level, BlockPos pos, BlockState state) {
        if (!(level.getBlockEntity(pos) instanceof ControlledRetarderTrackBlockEntity be)) {
            return List.of(Component.translatable(ProbeReport.KEY + "not.pot"));
        }
        Direction axis = RetarderTrackBlock.axisOf(state);
        Component stateLine = Component.translatable(ProbeReport.KEY + "state.control",
                state.getValue(ControlledRetarderTrackBlock.POWERED),
                state.getValue(ControlledRetarderTrackBlock.PRESSED),
                ControlledSection.collect(level, pos).size());
        return ProbeReport.build(level, pos, axis, be.drive.criticalStep(),
                be.criticalSpeed(), state.getBlock().getDescriptionId(), stateLine);
    }

    /**
     * Keep the AFN endpoint in step with the block: attached once, then fed the slots every tick.
     *
     * <p>The slots are read from {@link LinkBehaviour} rather than duplicated here, because that is
     * the only copy a player can edit — by right click, through AFN's own board screen, or from a
     * blueprint. Two {@code ItemStack.matches} calls per tick is the cost of not having a second
     * source of truth.
     */
    private void syncChannel(Level level) {
        if (!(level instanceof ServerLevel server)) {
            return;
        }
        if (channel == null) {
            channel = ChannelPorts.receiver("control");
        }
        channel.attach(server, worldPosition, deviceId());
        ItemStack first = slotStack(true);
        ItemStack second = slotStack(false);
        if (ItemStack.matches(first, lastFirst) && ItemStack.matches(second, lastSecond)) {
            return;
        }
        lastFirst = first;
        lastSecond = second;
        channel.setFrequencies(first, second);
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
     * Close the channel when the block entity goes away or its chunk unloads.
     *
     * <p>{@code setRemoved} on {@code SmartBlockEntity} is final — it calls {@code remove()} only for
     * a real removal and then {@code invalidate()} either way — so this is the hook that catches
     * both cases. A detached endpoint for an unloaded chunk would be a registration nothing collects;
     * the persisted UUID means reopening on reload is seen by AFN as the same device coming back.
     */
    @Override
    public void invalidate() {
        if (channel != null) {
            channel.shutdown();
        }
        super.invalidate();
    }

    @Override
    protected void write(CompoundTag tag, HolderLookup.Provider registries, boolean clientPacket) {
        super.write(tag, registries, clientPacket);
        tag.putInt(TAG_STEP, drive.criticalStep());
        tag.putInt(TAG_PRESS, drive.pressTicks());
        tag.putBoolean(TAG_BRAKE, braking);
        if (!clientPacket) {
            tag.putUUID(TAG_DEVICE, deviceId());
        }
    }

    @Override
    protected void read(CompoundTag tag, HolderLookup.Provider registries, boolean clientPacket) {
        super.read(tag, registries, clientPacket);
        drive.setCriticalStep(tag.getInt(TAG_STEP));
        drive.setPressTicks(tag.getInt(TAG_PRESS));
        braking = tag.getBoolean(TAG_BRAKE);
        if (!clientPacket && tag.hasUUID(TAG_DEVICE)) {
            deviceId = tag.getUUID(TAG_DEVICE);
        }
    }

    @Override
    public void remove() {
        if (level != null && !level.isClientSide) {
            drive.releaseAll(worldPosition);
        }
        if (channel != null) {
            channel.shutdown();
        }
        super.remove();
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
        // No instrument, but a setting: the critical speed of this section. That is the row the
        // panel carries instead of a full scale, and it writes through to every block of the run.
        return new FrequencyMenu(id, inventory, worldPosition, link, null, this);
    }

    @Override
    public Component getDisplayName() {
        return Component.translatable(getBlockState().getBlock().getDescriptionId());
    }
}
