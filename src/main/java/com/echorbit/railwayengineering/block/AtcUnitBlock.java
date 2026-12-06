package com.echorbit.railwayengineering.block;

import com.echorbit.railwayengineering.blockentity.AtcUnitBlockEntity;
import com.echorbit.railwayengineering.registry.ModBlockEntities;
import com.simibubi.create.foundation.block.IBE;
import net.minecraft.ChatFormatting;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.network.chat.Component;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.HorizontalDirectionalBlock;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.entity.BlockEntityTicker;
import net.minecraft.world.level.block.entity.BlockEntityType;
import net.minecraft.world.level.block.state.BlockBehaviour;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.shapes.CollisionContext;
import net.minecraft.world.phys.shapes.Shapes;
import net.minecraft.world.phys.shapes.VoxelShape;

/**
 * The on-board automatic train control unit.
 *
 * <p><b>What it is for.</b> A locomotive driven by a person needs nothing more than a console. A
 * locomotive that runs itself needs somewhere for the decision to live, and this is that box: it
 * stands next to the console, it will hold the order and the route, and it is the block a dispatcher
 * addresses instead of a driver. Nothing about it moves the train yet - see
 * {@link AtcUnitBlockEntity} for the two rules it does enforce and why they are states rather than
 * placement failures.
 *
 * <p><b>The console's cabinet, two parts swapped.</b> The unit is built from the console's own
 * model - the same plinth, cabinet, desk with its brass lip, instrument panel and hood - and differs
 * only where the console carries the things a driver works: the dials and the train-number screen
 * become one train-number screen, and the handles on the desk become the map panel. Same furniture,
 * different fascia; the shape is turned with the block for the same reason the console's is.
 */
public class AtcUnitBlock extends FacingBlock implements IBE<AtcUnitBlockEntity> {

    /** Serializer. Required since 1.21: every Block has to expose one. */
    public static final com.mojang.serialization.MapCodec<AtcUnitBlock> CODEC =
            simpleCodec(AtcUnitBlock::new);

    @Override
    protected com.mojang.serialization.MapCodec<? extends HorizontalDirectionalBlock> codec() {
        return CODEC;
    }

    /**
     * The cabinet's volume, authored facing north and turned with the block, exactly as the console's
     * is: plinth, cabinet, the desk with the map in it, the instrument panel, and the hood over it.
     *
     * <p><b>Not a cube.</b> The unit is the console's cabinet with two things swapped - the dials and
     * the handles are gone, a train-number screen and a map panel are in their place - so it stands in
     * the same silhouette. A full cell would have put a wall of air in front of the cabinet, where the
     * player has to lean over the map, and a blocker above the desk, where they have to reach.
     */
    private static final double[][] BOXES = {
            {0.0, 0, 1.5, 16.0, 2, 15.2},        // plinth
            {0.0, 2, 1.9, 16.0, 7.4, 14.6},      // cabinet
            {0.0, 7.4, 1.05, 16.0, 8.28, 14.8},  // desk, its brass lip and the map panel
            {0.0, 8.2, 12.45, 16.0, 14.4, 14.6}, // panel, screen bezel and train-number glass
            {0.0, 14.4, 12.45, 16.0, 15.3, 15.5}}; // the hood over the panel

    private static final VoxelShape[] SHAPES = {
            turnedShape(Direction.NORTH),
            turnedShape(Direction.EAST),
            turnedShape(Direction.SOUTH),
            turnedShape(Direction.WEST)};

    /**
     * The boxes turned about the block centre by the same quarter turns the blockstate applies:
     * {@code (x, z) -> (16 - z, x)}, which is what the renderer's {@code Axis.YP.rotationDegrees}
     * does for the same facing. The console turns its outline the same way, for the same reason - a
     * shape left facing north under a model turned east is an outline that floats off to one side.
     */
    private static VoxelShape turnedShape(Direction facing) {
        int turns = switch (facing) {
            case EAST -> 1;
            case SOUTH -> 2;
            case WEST -> 3;
            default -> 0;
        };
        VoxelShape shape = Shapes.empty();
        for (double[] box : BOXES) {
            double[] r = box.clone();
            for (int t = 0; t < turns; t++) {
                double x0 = 16.0 - r[5];
                double x1 = 16.0 - r[2];
                double z0 = r[0];
                double z1 = r[3];
                r[0] = x0;
                r[3] = x1;
                r[2] = z0;
                r[5] = z1;
            }
            shape = Shapes.or(shape, Block.box(r[0], r[1], r[2], r[3], r[4], r[5]));
        }
        return shape;
    }

    public AtcUnitBlock(BlockBehaviour.Properties properties) {
        super(properties);
    }

    @Override
    public VoxelShape getShape(BlockState state, BlockGetter level, BlockPos pos,
                               CollisionContext context) {
        return switch (state.getValue(FACING)) {
            case EAST -> SHAPES[1];
            case SOUTH -> SHAPES[2];
            case WEST -> SHAPES[3];
            default -> SHAPES[0];
        };
    }

    @Override
    public VoxelShape getCollisionShape(BlockState state, BlockGetter level, BlockPos pos,
                                        CollisionContext context) {
        return getShape(state, level, pos, context);
    }

    /**
     * Server-side only: the unit's whole job is checking the car it stands on, which only the server
     * can see. What the client needs - the state, for the lamp and the readout - arrives as block
     * entity data.
     */
    @Override
    public <T extends BlockEntity> BlockEntityTicker<T> getTicker(Level level, BlockState state,
                                                                 BlockEntityType<T> type) {
        if (level.isClientSide) {
            return null;
        }
        return (lvl, pos, st, be) -> {
            if (be instanceof AtcUnitBlockEntity unit) {
                unit.tick();
            }
        };
    }

    /**
     * Press the unit: read its window, or put this locomotive in charge.
     *
     * <p><b>Two answers on one face.</b> The screen is the window: pressing it opens the picture of
     * the track, because that is what a screen is for and what a player aims at when they want to
     * look at the railway. The rest of the cabinet is the takeover: pressing it is the same act as
     * the key on the console, routed through the console's checked path, so the unit never holds a
     * claim of its own. Aiming at the glass separates the two without a shift-click, a mode or a
     * second block.
     */
    @Override
    protected InteractionResult useWithoutItem(BlockState state, Level level, BlockPos pos,
                                               Player player, BlockHitResult hit) {
        if (level.isClientSide) {
            return InteractionResult.SUCCESS;
        }
        AtcUnitBlockEntity unit = at(level, pos);
        if (unit == null) {
            return InteractionResult.PASS;
        }
        if (onScreen(state, pos, hit) && player instanceof net.minecraft.server.level.ServerPlayer
                server) {
            openWindow(server, unit, pos);
            return InteractionResult.SUCCESS;
        }
        String refusal = unit.requestLead(player);
        player.displayClientMessage(unit.readout().copy().withStyle(ChatFormatting.GRAY), true);
        if (refusal != null) {
            player.displayClientMessage(Component.translatable(refusal)
                    .withStyle(ChatFormatting.GRAY), false);
        }
        return InteractionResult.SUCCESS;
    }

    /**
     * Whether the ray landed on something that shows the railway rather than on the cabinet.
     *
     * <p>There are two such places now: the train-number glass standing in the cabinet's face, and
     * the map lying on the desk. Both open the same window - the glass because the window is the
     * bigger version of what it shows, the desk because the map on it is only a thumbnail and a
     * player who presses it is asking to see more. Everything else is the takeover.
     *
     * <p>The hit is turned back into model space with the console's own transform, then compared
     * against where those two surfaces are. A hit that is not inside this block at all counts as
     * the cabinet: a sub-level and the world it is drawn in are two coordinate spaces, and if a
     * client hands back a point from the other one, "take the train" is the answer that does not
     * depend on knowing which space it was.
     */
    private static boolean onScreen(BlockState state, BlockPos pos, BlockHitResult hit) {
        double x = hit.getLocation().x - pos.getX();
        double y = hit.getLocation().y - pos.getY();
        double z = hit.getLocation().z - pos.getZ();
        if (x < -0.5 || x > 1.5 || y < -0.5 || y > 1.5 || z < -0.5 || z > 1.5) {
            return false;
        }
        net.minecraft.core.Direction facing = state.getValue(FACING);
        float modelZ = com.echorbit.railwayengineering.logic.CabPanel.toModelZ(facing, x, z);
        float modelY = (float) (y * 16.0);
        // The glass: it starts at the desk top and the whole panel is set back behind the bezel.
        if (modelY >= 8.2f && modelZ >= 11.4f) {
            return true;
        }
        // The map: the desk's own top face, and only the part of it the picture is drawn on. The
        // face test is what keeps the desk's edges - which are the same height - out of this.
        return hit.getDirection() == net.minecraft.core.Direction.UP
                && modelY >= 7.0f && modelY <= 9.0f
                && modelZ >= 1.4f && modelZ <= 12.4f;
    }

    /**
     * Send the window: the picture once, and any later ones as it is re-cut around the moving train.
     *
     * <p>Only the first picture travels here. The unit re-captures the map as the train runs, and a
     * copy in the opening packet would be stale before the player had finished reading the title -
     * those go out as {@code AtcMapPayload} while the window is open.
     */
    private static void openWindow(net.minecraft.server.level.ServerPlayer server,
                                   AtcUnitBlockEntity unit, BlockPos pos) {
        server.openMenu(unit, buffer -> {
            // Keep this order in step with AtcMenu.fromNetwork.
            buffer.writeBlockPos(pos);
            buffer.writeByteArray(unit.mapBytes());
            buffer.writeByteArray(
                    com.echorbit.railwayengineering.logic.rail.RouteMap.encodeStations(
                            unit.stationList()));
            buffer.writeByteArray(
                    com.echorbit.railwayengineering.logic.rail.RouteMap.encodeCars(unit.carList()));
            // The marks the picture can state: point machines and block sections. Their states
            // follow on their own clock, as {@code AtcMarksPayload}.
            buffer.writeByteArray(
                    com.echorbit.railwayengineering.logic.rail.RouteMap.encodeMarks(
                            unit.markList()));
            buffer.writeVarInt(unit.mapOrigin().getX());
            buffer.writeVarInt(unit.mapOrigin().getZ());
            buffer.writeUtf(unit.screenLabel());
            // The train's own name, separate from the strip: the title row edits this one, and the
            // strip would be the wrong thing to put in an edit box.
            buffer.writeUtf(unit.trainName());
            // The glass, as configured: the window shows the current three settings so the panel
            // opens on what the screen is doing rather than on the defaults.
            buffer.writeUtf(unit.screenText());
            buffer.writeVarInt(unit.screenScroll());
            buffer.writeVarInt(unit.screenColor());
            buffer.writeVarInt(unit.screenCar());
            buffer.writeVarInt(unit.screenCars());
            buffer.writeByteArray(unit.routeBytes());
            // The plan's alternatives, in the same order the server holds them: a window that opens
            // on a plan should open on the whole set of ways to it, or a reopened window would look
            // like a plan with no choice behind it.
            java.util.List<byte[]> ways = unit.wayBytes();
            buffer.writeVarInt(ways.size());
            for (byte[] way : ways) {
                buffer.writeByteArray(way);
            }
            com.echorbit.railwayengineering.logic.rail.RouteFinder.writePlaces(buffer,
                    unit.placeList(com.echorbit.railwayengineering.menu.AtcMenu.PLACE_LIMIT),
                    unit.mapOrigin().getX(), unit.mapOrigin().getZ());
        });
    }

    /**
     * The unit at a position, looking through both coordinate spaces.
     *
     * <p>A sub-level's blocks sit in a plot, and whether the position handed to an interaction is the
     * plot-local one or the global one is not something this mod can assume - the same problem the
     * console has, answered the same way: ask the level first, then the sub-levels' block maps.
     */
    public static AtcUnitBlockEntity at(Level level, BlockPos pos) {
        if (level.getBlockEntity(pos) instanceof AtcUnitBlockEntity unit) {
            return unit;
        }
        for (java.util.Map<BlockPos, BlockEntity> blocks
                : com.echorbit.railwayengineering.logic.SableBogeys.blocksBySubLevel(level).values()) {
            if (blocks.get(pos) instanceof AtcUnitBlockEntity unit) {
                return unit;
            }
        }
        return null;
    }

    /**
     * Hand back what the unit was holding for its run.
     *
     * <p>Only on a real removal: the ticket that keeps the train loaded makes breaking this block
     * the one event that has to release it, and a chunk unloading is not that event - Sable unloads
     * and reloads cars as a matter of course, and a unit that let go on every unload would be a unit
     * that could never keep anything loaded in the first place.
     */
    @Override
    protected void onRemove(BlockState state, Level level, BlockPos pos, BlockState newState,
                            boolean movedByPiston) {
        if (!state.is(newState.getBlock()) && !level.isClientSide) {
            AtcUnitBlockEntity unit = at(level, pos);
            if (unit != null) {
                unit.keepRelease();
            }
        }
        super.onRemove(state, level, pos, newState, movedByPiston);
    }

    @Override
    public Class<AtcUnitBlockEntity> getBlockEntityClass() {
        return AtcUnitBlockEntity.class;
    }

    @Override
    public BlockEntityType<? extends AtcUnitBlockEntity> getBlockEntityType() {
        return ModBlockEntities.ATC_UNIT.get();
    }
}
