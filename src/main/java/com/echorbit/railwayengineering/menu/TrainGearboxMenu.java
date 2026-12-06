package com.echorbit.railwayengineering.menu;

import com.echorbit.railwayengineering.blockentity.TrainGearboxBlockEntity;
import com.echorbit.railwayengineering.network.GearboxStatePayload;
import com.echorbit.railwayengineering.network.SetCruisePayload;
import com.echorbit.railwayengineering.registry.ModMenus;
import net.minecraft.core.BlockPos;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.item.ItemStack;

/**
 * The gearbox panel: one speed dial, and the three numbers that explain what it is doing.
 *
 * <p><b>Why a speed dial and not a handle.</b> The block is a governor, so the thing a player sets is
 * a speed, and the dial spans both directions through a centre that means "hold still". The driver's
 * desk keeps its notches because a desk is a handle; here the request is a number, and a number is
 * what the dial writes.
 *
 * <p><b>No inventory, and no block entity on the client.</b> Same reasoning as the cab panel: a
 * gearbox fitted to a car lives in a Sable sub-level whose coordinates mean nothing in the world the
 * screen runs in, so the state arrives in the open packet and every change goes back through the
 * open menu rather than through a position lookup.
 */
public class TrainGearboxMenu extends AbstractContainerMenu {

    public static final int WIDTH = 176;
    public static final int HEIGHT = 160;

    /** The dial, in pixels. Spans the face with a 12 px margin on both sides. */
    public static final int SLIDER_X = 12;
    public static final int SLIDER_Y = 26;
    public static final int SLIDER_W = 152;
    public static final int SLIDER_H = 12;

    /** Readout rows. */
    public static final int ROW_TARGET_Y = 48;
    public static final int ROW_ACTUAL_Y = 62;
    public static final int ROW_OUTPUT_Y = 76;
    /** What the source is carrying on its own network, and what it can give. */
    public static final int ROW_SUPPLY_Y = 92;
    /** Torque times shaft speed, against the same rating. */
    public static final int ROW_POWER_Y = 106;
    /** The speed this drive line can actually reach, which is what the rating should say. */
    public static final int ROW_LIMIT_Y = 122;
    public static final int ROW_STATE_Y = 140;

    /** Dial limits, blocks per second, and the step a click moves it by. */
    public static final double MAX_MPS = TrainGearboxBlockEntity.MAX_CRUISE * 20.0;
    public static final double STEP_MPS = 1.0;

    private final BlockPos pos;
    /** Server side only; the client never has one. */
    private final TrainGearboxBlockEntity serverGearbox;
    /** Server side only: the one player whose panel is this menu. */
    private final net.minecraft.server.level.ServerPlayer owner;

    /** Client mirror, moved instantly so the dial does not lag the drag. */
    private double clientTargetMps;
    private double clientActualMps;
    private float clientRpm;
    private int clientBogeys;
    private boolean clientHeld;
    private boolean clientClutchOpen;
    private boolean clientOverloaded;
    private float clientSupplyStress;
    private float clientSupplyCapacity;
    private int clientPower;
    private float clientLimitMps;

    /** What the client was last told, so the panel is only pushed when something moved. */
    private double sentTarget;
    private double sentActual;
    private float sentRpm;
    private int sentBogeys;
    private boolean sentHeld;
    private boolean sentClutchOpen;
    private boolean sentOverloaded;
    private float sentSupplyStress;
    private float sentSupplyCapacity;
    private int sentPower;
    private float sentLimitMps;

    public TrainGearboxMenu(int id, Inventory inventory, BlockPos pos,
                            TrainGearboxBlockEntity gearbox, Player player) {
        super(ModMenus.TRAIN_GEARBOX.get(), id);
        this.pos = pos;
        this.serverGearbox = gearbox;
        this.owner = player instanceof net.minecraft.server.level.ServerPlayer server ? server : null;
        if (gearbox != null) {
            this.clientTargetMps = gearbox.targetMps();
            this.clientActualMps = gearbox.actualMps();
            this.clientRpm = gearbox.outputRpm();
            this.clientBogeys = gearbox.bogeyCount();
            this.clientHeld = gearbox.isHeld();
            this.clientClutchOpen = gearbox.clutchOpen();
            this.clientOverloaded = gearbox.isOverStressed();
            this.clientSupplyStress = gearbox.supplyStress();
            this.clientSupplyCapacity = gearbox.capacity();
            this.clientPower = gearbox.powerLoad();
            this.clientLimitMps = (float) gearbox.theoreticalMps();
        }
        this.sentTarget = this.clientTargetMps;
        this.sentActual = this.clientActualMps;
        this.sentRpm = this.clientRpm;
        this.sentBogeys = this.clientBogeys;
        this.sentHeld = this.clientHeld;
        this.sentClutchOpen = this.clientClutchOpen;
        this.sentOverloaded = this.clientOverloaded;
        this.sentSupplyStress = this.clientSupplyStress;
        this.sentSupplyCapacity = this.clientSupplyCapacity;
        this.sentPower = this.clientPower;
        this.sentLimitMps = this.clientLimitMps;
    }

    /** Rebuild on the client from the open packet: one position, then the requested speed. */
    public static TrainGearboxMenu fromNetwork(int id, Inventory inventory, RegistryFriendlyByteBuf buf) {
        BlockPos pos = buf.readBlockPos();
        double target = buf.readDouble();
        TrainGearboxMenu menu = new TrainGearboxMenu(id, inventory, pos, null, inventory.player);
        menu.clientTargetMps = clampMps(target);
        return menu;
    }

    public BlockPos pos() {
        return pos;
    }

    /** Which speed is shown on the dial, blocks per second, signed. */
    public double targetMps() {
        return serverGearbox != null ? serverGearbox.targetMps() : clientTargetMps;
    }

    public double actualMps() {
        return serverGearbox != null ? serverGearbox.actualMps() : clientActualMps;
    }

    public float rpm() {
        return serverGearbox != null ? serverGearbox.outputRpm() : clientRpm;
    }

    public int bogeys() {
        return serverGearbox != null ? serverGearbox.bogeyCount() : clientBogeys;
    }

    public boolean held() {
        return serverGearbox != null ? serverGearbox.isHeld() : clientHeld;
    }

    /** Whether the reverser is centred, which is also the clutch state. */
    public boolean clutchOpen() {
        return serverGearbox != null ? serverGearbox.clutchOpen() : clientClutchOpen;
    }

    public boolean overloaded() {
        return serverGearbox != null ? serverGearbox.isOverStressed() : clientOverloaded;
    }

    /** What the source's own network is already spending, stress units. */
    public float supplyStress() {
        return serverGearbox != null ? serverGearbox.supplyStress() : clientSupplyStress;
    }

    /** What the source can give the drive line in total, stress units. */
    public float supplyCapacity() {
        return serverGearbox != null ? serverGearbox.capacity() : clientSupplyCapacity;
    }

    /** Torque times shaft speed, as a percentage of the same rating. */
    public int powerLoad() {
        return serverGearbox != null ? serverGearbox.powerLoad() : clientPower;
    }

    /** The fastest this drive line can take a train, metres per second. */
    public double theoreticalMps() {
        return serverGearbox != null ? serverGearbox.theoreticalMps() : clientLimitMps;
    }

    /**
     * Client side: move the dial.
     *
     * <p>Moved locally first and sent second, so the dial follows the pointer. Only one packet per
     * drag is intended - the screen calls this on release, not on every pixel - because a packet per
     * frame would have the block entity rebuilding itself twenty times a second.
     */
    public void setTarget(double mps) {
        double next = clampMps(mps);
        if (Math.abs(next - targetMps()) < 1e-4) {
            return;
        }
        clientTargetMps = next;
        SetCruisePayload.sendToServer(pos, next);
    }

    /** Client side, during a drag: update the display without telling the server yet. */
    public void previewTarget(double mps) {
        clientTargetMps = clampMps(mps);
    }

    /** Server side: a packet arrived asking for this speed. */
    public void applyTarget(double mps) {
        if (serverGearbox != null) {
            // Through the same door the cab uses: the sign of the requested speed is a direction,
            // and a direction is the gearbox's to hold. Setting the target behind its back would
            // leave the two disagreeing about which way the shaft is meant to turn.
            double bpt = clampMps(mps) / 20.0;
            serverGearbox.requestDrive(bpt, (int) Math.signum(bpt));
        }
    }

    /** Client side: the server says the panel reads like this now. */
    public void handleState(double targetMps, double actualMps, float rpm, int bogeys,
                            boolean held, boolean clutchOpen, boolean overloaded,
                            float supplyStress, float supplyCapacity, int powerLoad,
                            float limitMps) {
        clientTargetMps = clampMps(targetMps);
        clientActualMps = actualMps;
        clientRpm = rpm;
        clientBogeys = bogeys;
        clientHeld = held;
        clientClutchOpen = clutchOpen;
        clientOverloaded = overloaded;
        clientSupplyStress = supplyStress;
        clientSupplyCapacity = supplyCapacity;
        clientPower = powerLoad;
        clientLimitMps = limitMps;
    }

    /**
     * Once a tick while the panel is open: push the block's state if it moved.
     *
     * <p>Without this the dial would not follow the driver's desk, an overload would go unmentioned
     * while the player was looking at the very panel that should report it, and the measured speed
     * would freeze at the value it had when the panel opened.
     */
    @Override
    public void broadcastChanges() {
        super.broadcastChanges();
        if (serverGearbox == null || owner == null) {
            return;
        }
        double target = serverGearbox.targetMps();
        double actual = serverGearbox.actualMps();
        float rpm = serverGearbox.outputRpm();
        int bogeys = serverGearbox.bogeyCount();
        boolean held = serverGearbox.isHeld();
        boolean clutch = serverGearbox.clutchOpen();
        boolean over = serverGearbox.isOverStressed();
        float stress = serverGearbox.supplyStress();
        float capacity = serverGearbox.capacity();
        int power = serverGearbox.powerLoad();
        float limit = (float) serverGearbox.theoreticalMps();
        if (Math.abs(target - sentTarget) < 1e-3 && Math.abs(actual - sentActual) < 0.05
                && Math.abs(rpm - sentRpm) < 0.5 && bogeys == sentBogeys
                && held == sentHeld && clutch == sentClutchOpen && over == sentOverloaded
                && Math.abs(stress - sentSupplyStress) < 1f
                && Math.abs(capacity - sentSupplyCapacity) < 1f
                && power == sentPower
                && Math.abs(limit - sentLimitMps) < 0.05f) {
            return;
        }
        sentTarget = target;
        sentActual = actual;
        sentRpm = rpm;
        sentBogeys = bogeys;
        sentHeld = held;
        sentClutchOpen = clutch;
        sentOverloaded = over;
        sentSupplyStress = stress;
        sentSupplyCapacity = capacity;
        sentPower = power;
        sentLimitMps = limit;
        net.neoforged.neoforge.network.PacketDistributor.sendToPlayer(owner,
                GearboxStatePayload.of(containerId, target, actual, rpm, bogeys, held, clutch, over,
                        stress, capacity, power, limit));
    }

    @Override
    public boolean stillValid(Player player) {
        return true;
    }

    @Override
    public ItemStack quickMoveStack(Player player, int index) {
        return ItemStack.EMPTY;
    }

    private static double clampMps(double value) {
        return Math.max(-MAX_MPS, Math.min(MAX_MPS, value));
    }
}
