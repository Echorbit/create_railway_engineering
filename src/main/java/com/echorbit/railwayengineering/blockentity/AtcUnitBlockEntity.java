package com.echorbit.railwayengineering.blockentity;

import com.echorbit.railwayengineering.logic.GogglePanel;
import com.echorbit.railwayengineering.logic.SableBogeys;
import com.echorbit.railwayengineering.registry.ModBlockEntities;
import com.simibubi.create.api.equipment.goggles.IHaveGoggleInformation;
import com.simibubi.create.foundation.blockEntity.SmartBlockEntity;
import com.simibubi.create.foundation.blockEntity.behaviour.BlockEntityBehaviour;
import java.util.List;
import java.util.Map;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.HolderLookup;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;

/**
 * The on-board automatic train control unit: the box on the locomotive that will one day drive it.
 *
 * <p><b>A unit, not a console.</b> The console is where a person works handles. This is where the
 * machine works them - eventually. It has no throttle of its own, no reverser and no brake; it reads
 * the consist and, when the automatic side is built, writes into the same gearbox the driver's
 * console writes into. One of the two is in charge at any moment, and a unit that owned a second set
 * of handles would be a second driver arguing with the first.
 *
 * <p><b>Two rules, checked rather than assumed.</b> A unit belongs on a locomotive with a console
 * beside it, because a train nobody can drive by hand is a train that cannot be recovered; and a
 * locomotive carries exactly one, because two computers agreeing about a train is a story with no
 * answer when they disagree. Both are stated as states of this block rather than as placement
 * failures, so a player who gets it wrong sees a unit saying what is wrong with it instead of a
 * block that silently does nothing. The placement hook says it once in chat as well.
 *
 * <p><b>Why every ten ticks.</b> The car changes underneath: a console is broken off, a second unit
 * is pasted in, the sub-level map is rebuilt after a reload. Re-answering costs one walk of the
 * car's block map, which is a hash lookup per block, and a unit is not something a player stares at
 * for its reaction time - ten ticks is fast enough to see and slow enough to be free.
 */
public class AtcUnitBlockEntity extends SmartBlockEntity implements IHaveGoggleInformation {

    /** How often the unit re-checks its place in the car, in ticks. */
    private static final int CHECK_PERIOD = 10;

    private static final String TAG_STATUS = "atcStatus";
    private static final String TAG_ROLE = "atcRole";
    private static final String TAG_LEAD = "atcLead";

    /** No answer yet, or no console to answer for. */
    private static final int ROLE_NONE = 0;
    /** This unit is on the driving locomotive and its own end holds the authority. */
    private static final int ROLE_LEAD_HERE = 1;
    /** This unit is on the driving locomotive but the authority is at the other end. */
    private static final int ROLE_LEAD_FAR = 2;
    /** This unit is on a helper; the train belongs to somebody else. */
    private static final int ROLE_HELPER = 3;

    /** What the unit makes of its own situation. */
    public enum Status {
        /** Beside a console and the only unit on this locomotive. */
        OK("ok"),
        /** No console in any of the six neighbouring cells. */
        NO_CAB("noCab"),
        /** Another unit on this locomotive comes first by position and owns it. */
        DUPLICATE("duplicate");

        private final String key;

        Status(String key) {
            this.key = key;
        }

        /** Translation key suffix; see {@code atc.state.*}. */
        public String key() {
            return key;
        }
    }

    private Status status = Status.NO_CAB;

    /**
     * What this unit's locomotive is doing in the consist, mirrored to the client.
     *
     * <p>Carried rather than computed there: the answer needs the consist, the sub-level map and the
     * far end's key state, none of which the client has. It is the same reason the console mirrors
     * its role instead of working it out in the renderer.
     */
    private int role = ROLE_NONE;

    /** The driving locomotive's name when this unit is on a helper; empty otherwise. */
    private String roleLead = "";

    /** Last state pushed to watching clients; null until the first push. */
    private Status sent;

    /** Last role and lead name pushed, so a change also pushes. */
    private int sentRole = ROLE_NONE;
    private String sentLead = "";

    private int checkTimer;

    public AtcUnitBlockEntity(BlockPos pos, BlockState state) {
        super(ModBlockEntities.ATC_UNIT.get(), pos, state);
    }

    /** What the unit makes of itself, as the client was last told; usable on either side. */
    public Status status() {
        return status;
    }

    /** Whether this unit is in a state where it could command a train. */
    public boolean operational() {
        return status == Status.OK;
    }

    @Override
    public void addBehaviours(List<BlockEntityBehaviour> behaviours) {
        // None. The unit has nothing to delegate yet; the automatic side will hang off this entity.
    }

    @Override
    public void initialize() {
        super.initialize();
        Level level = getLevel();
        if (level != null && !level.isClientSide) {
            check(level);
        }
    }

    @Override
    public void tick() {
        super.tick();
        Level level = getLevel();
        if (level == null || level.isClientSide) {
            return;
        }
        if (++checkTimer >= CHECK_PERIOD) {
            checkTimer = 0;
            check(level);
        }
    }

    /**
     * Work out whether this unit may run, and tell the client when the answer changes.
     *
     * <p>Uniqueness is decided by position, not by "whoever asked first": two units on one car have
     * to agree about which of them is the spare, and the only ordering both can compute identically
     * is a coordinate. The same rule the consist uses for its tie-breaks, for the same reason.
     */
    private void check(Level level) {
        DriverCabBlockEntity cab = adjacentCab(level);
        Status next;
        if (!ownsLocomotive(level)) {
            next = Status.DUPLICATE;
        } else if (cab == null) {
            next = Status.NO_CAB;
        } else {
            next = Status.OK;
        }
        status = next;
        refreshRole(next, cab);
        if (next != sent || role != sentRole || !roleLead.equals(sentLead)) {
            sent = next;
            sentRole = role;
            sentLead = roleLead;
            sendData();
        }
    }

    /**
     * Work out what this unit's locomotive is doing in the consist, and remember it for the client.
     *
     * <p>A duplicate unit answers nothing. It is not the box the locomotive listens to, and if it
     * also reported the train's role the player would see two units on one engine both claiming to
     * be in charge - the exact confusion the uniqueness rule exists to prevent.
     */
    private void refreshRole(Status state, DriverCabBlockEntity cab) {
        int next = ROLE_NONE;
        String lead = "";
        if (state == Status.OK && cab != null) {
            if (cab.onLeadLocomotive()) {
                next = cab.isActiveEnd() ? ROLE_LEAD_HERE : ROLE_LEAD_FAR;
            } else {
                next = ROLE_HELPER;
                lead = cab.leadNumber();
            }
        }
        role = next;
        roleLead = lead;
    }

    /** Whether no other unit on this locomotive comes before this one by position. */
    private boolean ownsLocomotive(Level level) {
        BlockPos mine = getBlockPos();
        for (BlockEntity be : SableBogeys.blocksOf(level, this).values()) {
            if (be instanceof AtcUnitBlockEntity other && other != this && !other.isRemoved()
                    && earlier(other.getBlockPos(), mine)) {
                return false;
            }
        }
        return true;
    }

    /**
     * The console in one of the six neighbouring cells, or null.
     *
     * <p>Looked up through the car's own block map first, because a console on a locomotive is not at
     * the world coordinate it appears to be: a sub-level keeps its blocks in a plot. The level lookup
     * after it covers a unit standing in the world, and also covers Sable handing back an incomplete
     * map on the first tick after a paste.
     */
    private DriverCabBlockEntity adjacentCab(Level level) {
        Map<BlockPos, BlockEntity> blocks = SableBogeys.blocksOf(level, this);
        for (Direction direction : Direction.values()) {
            BlockPos next = worldPosition.relative(direction);
            BlockEntity be = blocks.isEmpty() ? null : blocks.get(next);
            if (be == null) {
                be = level.getBlockEntity(next);
            }
            if (be instanceof DriverCabBlockEntity cab && !cab.isRemoved()) {
                return cab;
            }
        }
        return null;
    }

    /**
     * The one line a player or the goggles reads: what this box is, and what its locomotive is doing.
     *
     * <p>Read from the mirrored fields, so the client draws the same answer the server computed. The
     * status comes first because a unit that is not wired to a console has no role to report.
     */
    public Component readout() {
        if (status != Status.OK) {
            return Component.translatable("create_railway_engineering.atc.state." + status.key());
        }
        return switch (role) {
            case ROLE_LEAD_HERE -> Component.translatable(
                    "create_railway_engineering.atc.role.lead");
            case ROLE_LEAD_FAR -> Component.translatable(
                    "create_railway_engineering.atc.role.leadFar");
            case ROLE_HELPER -> Component.translatable(
                    "create_railway_engineering.atc.role.helper", roleLead);
            default -> Component.translatable(
                    "create_railway_engineering.atc.state." + status.key());
        };
    }

    /**
     * Give this locomotive the train, which is what pressing the unit does.
     *
     * <p><b>A helper's unit refuses.</b> The rule is that a helper's unit is worked <i>by</i> the
     * lead, not that it can promote itself: a box on the second engine that could decide on its own
     * to take the train is a second driver, and two drivers disagreeing about whose orders are
     * current is exactly the failure the one-lead rule exists to prevent. Its crew walks up to the
     * lead, or the dispatcher addresses the lead's unit.
     *
     * <p><b>This unit never stores a claim of its own.</b> The claim lives on the locomotive's
     * desks, where the drive interlocks already read it; a second copy here could disagree with the
     * first, and then the panel and the box would report different trains. Pressing the unit is the
     * same act as pressing the key on the console, routed through the same checked path.
     *
     * @return a refusal key, or null when the authority moved
     */
    public String requestLead() {
        if (status != Status.OK) {
            return "create_railway_engineering.atc.refused.state";
        }
        DriverCabBlockEntity cab = cab();
        if (cab == null) {
            return "create_railway_engineering.atc.refused.noCab";
        }
        if (!cab.onLeadLocomotive() && cab.consistSize() > 1) {
            return "create_railway_engineering.atc.refused.helper";
        }
        String result = cab.takeLeadChecked();
        // Refresh before the player reads it. The periodic check is up to ten ticks away, and an
        // answer that still said "the authority is at the far end" a moment after the authority
        // moved would read as a refusal.
        Level level = getLevel();
        if (level != null && !level.isClientSide) {
            check(level);
        }
        return result;
    }

    /** The console this unit works with, or null when it has none. Server side only. */
    public DriverCabBlockEntity cab() {
        Level level = getLevel();
        if (level == null || level.isClientSide) {
            return null;
        }
        return adjacentCab(level);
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

    @Override
    public boolean addToGoggleTooltip(List<Component> tooltip, boolean isPlayerSneaking) {
        tooltip.add(GogglePanel.row(readout()));
        return true;
    }

    @Override
    protected void write(CompoundTag tag, HolderLookup.Provider registries, boolean clientPacket) {
        super.write(tag, registries, clientPacket);
        // Carried to the client because the readout and the model's lamp are drawn there, and the
        // client has neither the sub-level map nor the consist to work the answer out from.
        tag.putString(TAG_STATUS, status.key());
        tag.putInt(TAG_ROLE, role);
        tag.putString(TAG_LEAD, roleLead);
    }

    @Override
    protected void read(CompoundTag tag, HolderLookup.Provider registries, boolean clientPacket) {
        super.read(tag, registries, clientPacket);
        status = parseStatus(tag.getString(TAG_STATUS));
        role = tag.getInt(TAG_ROLE);
        roleLead = tag.getString(TAG_LEAD);
        sent = status;
        sentRole = role;
        sentLead = roleLead;
    }

    private static Status parseStatus(String key) {
        for (Status value : Status.values()) {
            if (value.key.equals(key)) {
                return value;
            }
        }
        return Status.NO_CAB;
    }

    /** Diagnostic string for the probe command. */
    public String describe() {
        Level level = getLevel();
        Map<BlockPos, BlockEntity> blocks = level == null ? Map.of() : SableBogeys.blocksOf(level, this);
        DriverCabBlockEntity cab = cab();
        return "atc state=" + stateName()
                + " cab=" + (cab == null ? "none" : cab.cabNumber())
                + " units=" + unitsOn(blocks)
                + " car=" + (blocks.isEmpty() ? "world" : blocks.size() + " blocks");
    }

    private String stateName() {
        return status.key();
    }

    private static int unitsOn(Map<BlockPos, BlockEntity> blocks) {
        int count = 0;
        for (BlockEntity be : blocks.values()) {
            if (be instanceof AtcUnitBlockEntity && !be.isRemoved()) {
                count++;
            }
        }
        return count;
    }
}
