package com.echorbit.railwayengineering.block;

import com.echorbit.railwayengineering.blockentity.AtcUnitBlockEntity;
import com.echorbit.railwayengineering.registry.ModBlockEntities;
import com.simibubi.create.foundation.block.IBE;
import net.minecraft.ChatFormatting;
import net.minecraft.core.BlockPos;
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
 * <p><b>A cabinet, so a full cube.</b> The model is a cabinet with its face on the block's facing,
 * and the shape is the whole cell: a machine that shares a cell with the air around it would let the
 * player stand inside the box while the model is drawn where they are standing. The facing is used
 * by the model only, which is why the shape does not have to be turned with it - a cube turned by a
 * quarter is the same cube, unlike the console's five-box outline.
 */
public class AtcUnitBlock extends FacingBlock implements IBE<AtcUnitBlockEntity> {

    /** Serializer. Required since 1.21: every Block has to expose one. */
    public static final com.mojang.serialization.MapCodec<AtcUnitBlock> CODEC =
            simpleCodec(AtcUnitBlock::new);

    @Override
    protected com.mojang.serialization.MapCodec<? extends HorizontalDirectionalBlock> codec() {
        return CODEC;
    }

    private static final VoxelShape SHAPE = Block.box(0, 0, 0, 16, 16, 16);

    public AtcUnitBlock(BlockBehaviour.Properties properties) {
        super(properties);
    }

    @Override
    public VoxelShape getShape(BlockState state, BlockGetter level, BlockPos pos,
                               CollisionContext context) {
        return SHAPE;
    }

    @Override
    public VoxelShape getCollisionShape(BlockState state, BlockGetter level, BlockPos pos,
                                        CollisionContext context) {
        return SHAPE;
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
        String refusal = unit.requestLead();
        player.displayClientMessage(unit.readout().copy().withStyle(ChatFormatting.GRAY), true);
        if (refusal != null) {
            player.displayClientMessage(Component.translatable(refusal)
                    .withStyle(ChatFormatting.GRAY), false);
        }
        return InteractionResult.SUCCESS;
    }

    /**
     * Whether the ray landed on the glass rather than the cabinet.
     *
     * <p>The hit is turned back into model space with the console's own transform, then compared
     * against the display's place on the model. A hit that is not inside this block at all counts as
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
        // The bezel starts at the desk top and the whole glass is set back behind it.
        return modelY >= 8.2f && modelZ >= 11.4f;
    }

    /** Send the window: the picture once, because it changes only when track is laid. */
    private static void openWindow(net.minecraft.server.level.ServerPlayer server,
                                   AtcUnitBlockEntity unit, BlockPos pos) {
        server.openMenu(unit, buffer -> {
            // Keep this order in step with AtcMenu.fromNetwork.
            buffer.writeBlockPos(pos);
            buffer.writeByteArray(unit.mapBytes());
            buffer.writeByteArray(
                    com.echorbit.railwayengineering.logic.rail.RouteMap.encodeStations(
                            unit.stationList()));
            buffer.writeUtf(unit.screenLabel());
            buffer.writeVarInt(unit.screenCar());
            buffer.writeVarInt(unit.screenCars());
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

    @Override
    public Class<AtcUnitBlockEntity> getBlockEntityClass() {
        return AtcUnitBlockEntity.class;
    }

    @Override
    public BlockEntityType<? extends AtcUnitBlockEntity> getBlockEntityType() {
        return ModBlockEntities.ATC_UNIT.get();
    }
}
