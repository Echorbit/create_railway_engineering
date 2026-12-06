package com.echorbit.railwayengineering.blockentity;

import com.echorbit.railwayengineering.block.DispatchScreenBlock;
import com.echorbit.railwayengineering.logic.GogglePanel;
import com.echorbit.railwayengineering.logic.SableBogeys;
import com.echorbit.railwayengineering.logic.dispatch.DispatchLayout;
import com.echorbit.railwayengineering.logic.dispatch.DispatchModel;
import com.echorbit.railwayengineering.logic.dispatch.DispatchWall;
import com.echorbit.railwayengineering.logic.rail.TrackRoute;
import com.echorbit.railwayengineering.network.DispatchGeometryPayload;
import com.echorbit.railwayengineering.network.DispatchStatePayload;
import com.echorbit.railwayengineering.registry.ModBlockEntities;
import com.simibubi.create.AllSoundEvents;
import com.simibubi.create.api.equipment.goggles.IHaveGoggleInformation;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import net.minecraft.ChatFormatting;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.HolderLookup;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;
import net.minecraft.network.protocol.Packet;
import net.minecraft.network.protocol.game.ClientGamePacketListener;
import net.minecraft.network.protocol.game.ClientboundBlockEntityDataPacket;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.ChunkAccess;
import net.neoforged.neoforge.network.PacketDistributor;

/**
 * The cell of a dispatch wall that owns the picture, and the cells that show their part of it.
 *
 * <p><b>One owner per wall.</b> The bottom-left cell - as the operator sees it - builds the picture
 * and sends it; the others draw their slice of what it sent. Which cell that is comes from the
 * rectangle in {@link DispatchWall}, not from a block state, so a wall that loses its corner simply
 * has a new owner a moment later. Clicks reaching any cell are forwarded to the owner, because the
 * owner is the only cell that can test a click against the picture.
 *
 * <p><b>Two payloads, two rates.</b> The picture is sent when its fingerprint changes; the trains,
 * block colours, switch positions and selection go four times a second. What a dispatcher watches
 * is the second one.
 *
 * <p><b>The panel is not a window.</b> There is no menu: a click is turned into a point on the
 * picture and answered on the spot, which is what "operating the board" means. The only thing that
 * travels is the panel's own content, in both directions.
 */
public class DispatchScreenBlockEntity extends BlockEntity implements IHaveGoggleInformation {

    /** How often the moving part is sent, in ticks. Four times a second is a crawl, not a jump. */
    private static final int PUSH_TICKS = 5;

    /** How often the wall's shape is checked against the world, in ticks. */
    private static final int CHECK_TICKS = 100;

    /** How far away a player still receives the picture, in blocks. */
    private static final double REACH = 64.0;

    private static final String TAG_ORIGIN = "wallOrigin";
    private static final String TAG_W = "wallW";
    private static final String TAG_H = "wallH";
    private static final String TAG_SELECTED = "wallSelected";

    /** Bottom-left cell of the wall this cell belongs to, or null before the wall is scanned. */
    private BlockPos origin;
    private int wallW = 1;
    private int wallH = 1;

    /** The train the dispatcher has selected, by car, or null. Shared by the whole wall. */
    private UUID selected;

    /** The last picture built here; the click test reads it. */
    private transient DispatchModel.Model model;
    private transient int geometryHash;
    private transient boolean geometrySent;

    public DispatchScreenBlockEntity(BlockPos pos, BlockState state) {
        super(ModBlockEntities.DISPATCH_SCREEN.get(), pos, state);
    }

    // ------------------------------------------------------------ ticking

    public void tick() {
        Level level = getLevel();
        if (level == null || level.isClientSide) {
            return;
        }
        if (origin == null) {
            DispatchWall.rebuild(level, worldPosition);
            return;
        }
        if (!isOwner()) {
            // Only the owner builds the picture; the others just make sure their corner still
            // exists, which is a block state lookup once every five seconds.
            if (level.getGameTime() % CHECK_TICKS == 0 && !cornerCredible(level)) {
                DispatchWall.rebuild(level, worldPosition);
            }
            return;
        }
        if (level.getGameTime() % CHECK_TICKS == 0) {
            DispatchWall.Wall wall = DispatchWall.scan(level, worldPosition);
            if (wall != null && (!wall.origin().equals(origin)
                    || wall.w() != wallW || wall.h() != wallH)) {
                DispatchWall.publish(level, wall);
                return;
            }
        }
        if (level.getGameTime() % PUSH_TICKS == 0) {
            push();
        }
    }

    /** Whether this cell is the wall's owner: the one at the origin. */
    private boolean isOwner() {
        return origin != null && origin.equals(worldPosition);
    }

    private boolean cornerCredible(Level level) {
        BlockState state = stateNow(level, origin);
        if (state == null || !(state.getBlock() instanceof DispatchScreenBlock)) {
            return false;
        }
        Direction right = DispatchWall.rightOf(level, origin);
        if (right == null) {
            return false;
        }
        int i = DispatchWall.along(worldPosition, origin, right);
        int j = worldPosition.getY() - origin.getY();
        return i >= 0 && i < wallW && j >= 0 && j < wallH;
    }

    /** Build the picture and send it. Called by the owner only. */
    private void push() {
        Level level = getLevel();
        if (!(level instanceof ServerLevel server) || origin == null) {
            return;
        }
        DispatchModel.Model fresh = DispatchModel.build(level, origin, wallW, wallH, selected);
        model = fresh;

        byte[] geometry = DispatchModel.encodeGeometry(fresh);
        int hash = Arrays.hashCode(geometry);
        // Every ten seconds as well as on change: a player who walked away and came back has no
        // picture any more, and there is no cheap way to ask the client what it still holds.
        boolean refresh = level.getGameTime() % 100 == 0;
        if (!geometrySent || hash != geometryHash || refresh) {
            geometrySent = true;
            geometryHash = hash;
            send(server, new DispatchGeometryPayload(origin.immutable(), geometry));
        }
        send(server, new DispatchStatePayload(origin.immutable(), DispatchModel.encodeState(fresh)));
    }

    private void send(ServerLevel server, net.minecraft.network.protocol.common.custom.CustomPacketPayload payload) {
        PacketDistributor.sendToPlayersNear(server, null,
                origin.getX() + 0.5, origin.getY() + 0.5, origin.getZ() + 0.5,
                REACH + Math.max(wallW, wallH), payload);
    }

    // ------------------------------------------------------------ clicking

    /**
     * A click on this cell, in fractions of the cell along its right and up its face.
     *
     * <p>Turned into panel units here because only the wall's shape knows where the cell sits in the
     * picture. A cell that is not the owner forwards the finished point; the coordinates do not
     * change on the way, which is why a wall feels like one screen rather than a grid of screens.
     */
    public void click(Player player, double along, double up) {
        Level level = getLevel();
        if (level == null || level.isClientSide || origin == null) {
            return;
        }
        Direction right = DispatchWall.rightOf(level, origin);
        int i = right == null ? 0
                : Math.max(0, Math.min(wallW - 1, DispatchWall.along(worldPosition, origin, right)));
        int j = Math.max(0, Math.min(wallH - 1, worldPosition.getY() - origin.getY()));
        double u = i * DispatchLayout.UNIT
                + Math.max(0, Math.min(1, along)) * DispatchLayout.UNIT;
        double v = (wallH - 1 - j) * DispatchLayout.UNIT
                + (1 - Math.max(0, Math.min(1, up))) * DispatchLayout.UNIT;

        DispatchScreenBlockEntity owner = owner();
        if (owner != this) {
            owner.handleClick(player, u, v);
            return;
        }
        handleClick(player, u, v);
    }

    private void handleClick(Player player, double u, double v) {
        Level level = getLevel();
        if (level == null || level.isClientSide) {
            return;
        }
        if (model == null) {
            model = DispatchModel.build(level, origin, wallW, wallH, selected);
        }
        DispatchModel.Hit hit = DispatchModel.hit(model, u, v);
        switch (hit.kind()) {
            case DispatchModel.Hit.TRAIN -> select(player, hit);
            case DispatchModel.Hit.SWITCH -> throwPoints(player, hit);
            case DispatchModel.Hit.STATION -> routeTo(player, hit.station());
            case DispatchModel.Hit.AUTO, DispatchModel.Hit.STOP -> toggle(player);
            default -> {
                return;
            }
        }
        // The selection, the switches and the running state all change what the picture says, so
        // one push after any of them keeps the wall and the click in step.
        push();
    }

    private void select(Player player, DispatchModel.Hit hit) {
        String name = "";
        for (DispatchModel.Train train : model.trains()) {
            if (train.car().equals(hit.car())) {
                name = train.name();
            }
        }
        if (hit.car().equals(selected)) {
            selected = null;
            announce(player, Component.translatable(
                    "message.create_railway_engineering.board.deselected"));
            return;
        }
        selected = hit.car();
        announce(player, Component.translatable(
                "message.create_railway_engineering.board.selected", name));
    }

    private void throwPoints(Player player, DispatchModel.Hit hit) {
        Level level = getLevel();
        if (level == null || hit.machine() == null) {
            return;
        }
        if (level.getBlockEntity(hit.machine()) instanceof PointMachineBlockEntity machine
                && !machine.isRemoved()) {
            int next = machine.cycleTarget();
            AllSoundEvents.WRENCH_ROTATE.playOnServer(level, hit.machine(), 0.6f, 1.2f);
            announce(player, Component.translatable(
                    "message.create_railway_engineering.board.points",
                    machine.targetLine(next).getString()));
        }
    }

    private void routeTo(Player player, String station) {
        AtcUnitBlockEntity atc = selectedAtc();
        if (atc == null) {
            announce(player, Component.translatable(
                    selected == null ? "message.create_railway_engineering.board.no_train"
                            : "message.create_railway_engineering.board.no_unit"));
            return;
        }
        TrackRoute route = atc.planRoute(station);
        if (route.refused()) {
            announce(player, Component.translatable(route.failure()));
            return;
        }
        String refusal = atc.toggleAuto();
        if (refusal != null) {
            announce(player, Component.translatable(refusal));
            return;
        }
        announce(player, Component.translatable(
                "message.create_railway_engineering.board.route", selectedName(), station));
    }

    private void toggle(Player player) {
        AtcUnitBlockEntity atc = selectedAtc();
        if (atc == null) {
            announce(player, Component.translatable(
                    selected == null ? "message.create_railway_engineering.board.no_train"
                            : "message.create_railway_engineering.board.no_unit"));
            return;
        }
        boolean running = atc.autoRunning();
        String refusal = atc.toggleAuto();
        if (refusal != null) {
            announce(player, Component.translatable(refusal));
            return;
        }
        announce(player, Component.translatable(running
                ? "message.create_railway_engineering.board.stopped"
                : "message.create_railway_engineering.board.running", selectedName()));
    }

    private String selectedName() {
        if (model != null) {
            for (DispatchModel.Train train : model.trains()) {
                if (train.car().equals(selected)) {
                    return train.name();
                }
            }
        }
        return "";
    }

    /** The ATC of the selected train, found on the selected car itself. */
    private AtcUnitBlockEntity selectedAtc() {
        Level level = getLevel();
        if (level == null || selected == null) {
            return null;
        }
        Map<UUID, Map<BlockPos, BlockEntity>> byCar = SableBogeys.blocksBySubLevel(level);
        Map<BlockPos, BlockEntity> blocks = byCar.get(selected);
        if (blocks == null) {
            return null;
        }
        AtcUnitBlockEntity here = atcIn(blocks);
        if (here != null) {
            return here;
        }
        // The unit is often on the locomotive rather than on the car the bar was clicked on, so the
        // rest of the consist is searched too - but only for a unit whose console is one of this
        // train's, never for a neighbour's.
        DriverCabBlockEntity cab = null;
        for (BlockEntity be : blocks.values()) {
            if (be instanceof DriverCabBlockEntity found) {
                cab = found;
                break;
            }
        }
        if (cab == null) {
            return null;
        }
        com.echorbit.railwayengineering.logic.Consist.Info info =
                com.echorbit.railwayengineering.logic.Consist.of(level, cab);
        for (UUID car : info.subLevels()) {
            Map<BlockPos, BlockEntity> carBlocks = byCar.get(car);
            if (carBlocks == null) {
                continue;
            }
            for (BlockEntity be : carBlocks.values()) {
                if (be instanceof AtcUnitBlockEntity atc && !atc.isRemoved()
                        && info.cabs().contains(atc.cab())) {
                    return atc;
                }
            }
        }
        return null;
    }

    private static AtcUnitBlockEntity atcIn(Map<BlockPos, BlockEntity> blocks) {
        for (BlockEntity be : blocks.values()) {
            if (be instanceof AtcUnitBlockEntity atc && !atc.isRemoved()) {
                return atc;
            }
        }
        return null;
    }

    private DispatchScreenBlockEntity owner() {
        Level level = getLevel();
        if (level == null || origin == null || origin.equals(worldPosition)) {
            return this;
        }
        BlockEntity be = level.getBlockEntity(origin);
        return be instanceof DispatchScreenBlockEntity screen ? screen : this;
    }

    private static void announce(Player player, Component message) {
        if (player != null) {
            player.displayClientMessage(message, true);
        }
    }

    // ------------------------------------------------------------ wall shape

    /** Called by {@link DispatchWall#publish} on every cell of the wall. */
    public void setWall(BlockPos newOrigin, int w, int h) {
        if (newOrigin.equals(origin) && w == wallW && h == wallH) {
            return;
        }
        origin = newOrigin.immutable();
        wallW = w;
        wallH = h;
        if (wallW == 1 && wallH == 1) {
            // A lone cell has nothing to show but its own corner; drop the old picture so a rebuilt
            // wall is never drawn from bytes measured for the old one.
            geometrySent = false;
            geometryHash = 0;
        }
        setChanged();
        Level level = getLevel();
        if (level != null) {
            level.sendBlockUpdated(worldPosition, getBlockState(), getBlockState(), Block.UPDATE_CLIENTS);
        }
    }

    public BlockPos origin() {
        return origin;
    }

    public int wallW() {
        return wallW;
    }

    public int wallH() {
        return wallH;
    }

    public UUID selected() {
        return selected;
    }

    // ------------------------------------------------------------ goggles

    @Override
    public boolean addToGoggleTooltip(List<Component> tooltip, boolean isPlayerSneaking) {
        tooltip.add(GogglePanel.row(Component.translatable(
                "create_railway_engineering.goggles.board.title").withStyle(ChatFormatting.WHITE)));
        int trains = model == null ? 0 : model.trains().size();
        tooltip.add(GogglePanel.row(Component.literal(String.format(Locale.ROOT,
                "%d x %d  ·  %d trains", wallW, wallH, trains))));
        String name = selectedName();
        tooltip.add(GogglePanel.row(name.isEmpty()
                ? Component.translatable("create_railway_engineering.goggles.board.none")
                : Component.translatable("create_railway_engineering.goggles.board.selected", name)));
        return true;
    }

    // ------------------------------------------------------------ lifecycle and sync

    @Override
    public void setRemoved() {
        super.setRemoved();
        Level level = getLevel();
        if (level == null || level.isClientSide) {
            return;
        }
        // The block is already gone; every neighbour that is still a cell rescans and elects the
        // corner of whatever is left.
        //
        // Read through the chunk source and never through Level.getBlockState: setRemoved runs from
        // LevelChunk.clearAllBlockEntities inside ServerLevel.unload, which is reached from
        // ChunkMap.processUnloads on the server thread. A block state read asks the chunk source for
        // the chunk, and when that chunk is not loaded the request parks the *server thread* until
        // the *server thread* loads it. That is the shutdown that never returns: the log stops at
        // "Saving worlds" and the world is never written. A chunk that is not loaded cannot hold a
        // cell of ours anyway, so the neighbours in it are skipped instead of loaded.
        for (Direction direction : Direction.Plane.HORIZONTAL) {
            BlockPos next = worldPosition.relative(direction);
            BlockState neighbour = stateNow(level, next);
            if (neighbour != null && neighbour.getBlock() instanceof DispatchScreenBlock) {
                DispatchWall.rebuild(level, next);
            }
        }
    }

    /**
     * A block state read that will not load a chunk, or null if the chunk is not loaded.
     *
     * <p>Every caller in this class runs inside or next to a chunk unload, where a blocking read
     * deadlocks the thread it is standing on.
     */
    private static BlockState stateNow(Level level, BlockPos pos) {
        ChunkAccess chunk = level.getChunkSource().getChunkNow(pos.getX() >> 4, pos.getZ() >> 4);
        return chunk == null ? null : chunk.getBlockState(pos);
    }

    @Override
    protected void saveAdditional(CompoundTag tag, HolderLookup.Provider registries) {
        super.saveAdditional(tag, registries);
        if (origin != null) {
            tag.putLong(TAG_ORIGIN, origin.asLong());
        }
        tag.putInt(TAG_W, wallW);
        tag.putInt(TAG_H, wallH);
        if (selected != null) {
            tag.putUUID(TAG_SELECTED, selected);
        }
    }

    @Override
    protected void loadAdditional(CompoundTag tag, HolderLookup.Provider registries) {
        super.loadAdditional(tag, registries);
        origin = tag.contains(TAG_ORIGIN) ? BlockPos.of(tag.getLong(TAG_ORIGIN)) : null;
        wallW = Math.max(1, tag.getInt(TAG_W));
        wallH = Math.max(1, tag.getInt(TAG_H));
        selected = tag.contains(TAG_SELECTED) ? tag.getUUID(TAG_SELECTED) : null;
    }

    @Override
    public CompoundTag getUpdateTag(HolderLookup.Provider registries) {
        return saveWithoutMetadata(registries);
    }

    @Override
    public Packet<ClientGamePacketListener> getUpdatePacket() {
        return ClientboundBlockEntityDataPacket.create(this);
    }
}
