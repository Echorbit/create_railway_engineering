package com.echorbit.railwayengineering.block;

import com.echorbit.railwayengineering.blockentity.VehiclePlateBlockEntity;
import com.echorbit.railwayengineering.registry.ModBlocks;
import com.mojang.serialization.MapCodec;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.component.DataComponents;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.ItemInteractionResult;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.context.BlockPlaceContext;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.LevelAccessor;
import net.minecraft.world.level.LevelReader;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.EntityBlock;
import net.minecraft.world.level.block.HorizontalDirectionalBlock;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.entity.BlockEntityTicker;
import net.minecraft.world.level.block.entity.BlockEntityType;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.StateDefinition;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.shapes.CollisionContext;
import net.minecraft.world.phys.shapes.Shapes;
import net.minecraft.world.phys.shapes.VoxelShape;

/**
 * A carriage nameplate: a small tablet fitted to the car's physical structure.
 *
 * <p>The plate belongs to the car, not to the consist, so a carriage keeps its serial and name
 * when it is uncoupled and coupled again. Empty hand opens its settings window; a named name tag
 * writes the name directly and is not consumed, the same shortcut a stop marker offers.
 */
public class VehiclePlateBlock extends HorizontalDirectionalBlock implements EntityBlock {

    /** Serializer. Required since 1.21: every Block has to expose one. */
    public static final MapCodec<VehiclePlateBlock> CODEC = simpleCodec(VehiclePlateBlock::new);

    /** The plate itself, in model units turned by the blockstate's quarter turn: 8 x 4.5 x 0.5.
     *  Default facing is north: the plate sits flush on the cell's south face, its back against
     *  the support block to the south, the same way a wall sign is fitted. */
    private static final double[] PLATE = {4.0, 6.0, 15.5, 12.0, 10.5, 16.0};

    private static final VoxelShape[] SHAPES = {
            Shapes.box(PLATE[0] / 16, PLATE[1] / 16, PLATE[2] / 16,
                    PLATE[3] / 16, PLATE[4] / 16, PLATE[5] / 16),
            turned(1), turned(2), turned(3)};

    private static VoxelShape turned(int turns) {
        double x0 = PLATE[0], y0 = PLATE[1], z0 = PLATE[2];
        double x1 = PLATE[3], y1 = PLATE[4], z1 = PLATE[5];
        for (int t = 0; t < turns; t++) {
            double nx0 = 16.0 - z1;
            double nx1 = 16.0 - z0;
            double nz0 = x0;
            double nz1 = x1;
            x0 = nx0;
            x1 = nx1;
            z0 = nz0;
            z1 = nz1;
        }
        return Shapes.box(x0 / 16.0, y0 / 16.0, z0 / 16.0,
                x1 / 16.0, y1 / 16.0, z1 / 16.0);
    }

    public VehiclePlateBlock(Properties properties) {
        super(properties);
        registerDefaultState(defaultBlockState().setValue(FACING, Direction.NORTH));
    }

    @Override
    protected MapCodec<? extends HorizontalDirectionalBlock> codec() {
        return CODEC;
    }

    @Override
    protected void createBlockStateDefinition(StateDefinition.Builder<Block, BlockState> builder) {
        builder.add(FACING);
    }

    @Override
    public BlockState getStateForPlacement(BlockPlaceContext ctx) {
        Direction clicked = ctx.getClickedFace();
        Direction facing;
        if (clicked.getAxis().isHorizontal() && !ctx.replacingClickedOnBlock()) {
            // Mounted on the clicked wall face, facing out of it like a wall sign.
            facing = clicked;
        } else {
            // Placed against the top or bottom of a block (or replacing one): fall back to the
            // direction the player faces, so the plate still needs a wall behind it.
            facing = ctx.getHorizontalDirection().getOpposite();
        }
        BlockState state = defaultBlockState().setValue(FACING, facing);
        return state.canSurvive(ctx.getLevel(), ctx.getClickedPos()) ? state : null;
    }

    @Override
    protected boolean canSurvive(BlockState state, LevelReader level, BlockPos pos) {
        Direction facing = state.getValue(FACING);
        BlockPos support = pos.relative(facing.getOpposite());
        return level.getBlockState(support).isFaceSturdy(level, support, facing);
    }

    @Override
    protected BlockState updateShape(BlockState state, Direction direction, BlockState neighborState,
                                     LevelAccessor level, BlockPos pos, BlockPos neighborPos) {
        if (direction == state.getValue(FACING).getOpposite() && !state.canSurvive(level, pos)) {
            return net.minecraft.world.level.block.Blocks.AIR.defaultBlockState();
        }
        return super.updateShape(state, direction, neighborState, level, pos, neighborPos);
    }

    @Override
    protected VoxelShape getShape(BlockState state, net.minecraft.world.level.BlockGetter level,
                                  BlockPos pos, CollisionContext context) {
        return SHAPES[switch (state.getValue(FACING)) {
            case EAST -> 1;
            case SOUTH -> 2;
            case WEST -> 3;
            default -> 0;
        }];
    }

    @Override
    public BlockEntity newBlockEntity(BlockPos pos, BlockState state) {
        return new VehiclePlateBlockEntity(pos, state);
    }

    @Override
    public <T extends BlockEntity> BlockEntityTicker<T> getTicker(Level level, BlockState state,
                                                                  BlockEntityType<T> type) {
        if (level.isClientSide) {
            return null;
        }
        return (lvl, pos, st, be) -> {
            if (be instanceof VehiclePlateBlockEntity plate) {
                plate.tick();
            }
        };
    }

    @Override
    protected InteractionResult useWithoutItem(BlockState state, Level level, BlockPos pos,
                                               Player player, BlockHitResult hit) {
        if (level.isClientSide) {
            return InteractionResult.SUCCESS;
        }
        if (player instanceof ServerPlayer server
                && level.getBlockEntity(pos) instanceof VehiclePlateBlockEntity plate) {
            server.openMenu(plate, buffer -> {
                // Keep this order in step with VehiclePlateMenu.fromNetwork.
                var style = plate.style();
                buffer.writeBlockPos(pos);
                buffer.writeUtf(plate.plateNumber());
                buffer.writeUtf(plate.carName());
                buffer.writeInt(style.textColor());
                buffer.writeInt(style.plateColor());
                buffer.writeInt(style.borderColor());
                buffer.writeInt(style.size());
                buffer.writeBoolean(style.bold());
                buffer.writeBoolean(style.italic());
            });
        }
        return InteractionResult.CONSUME;
    }

    @Override
    protected ItemInteractionResult useItemOn(ItemStack stack, BlockState state, Level level,
                                              BlockPos pos, Player player, InteractionHand hand,
                                              BlockHitResult hit) {
        if (level.isClientSide || !stack.is(Items.NAME_TAG)) {
            return ItemInteractionResult.PASS_TO_DEFAULT_BLOCK_INTERACTION;
        }
        var name = stack.get(DataComponents.CUSTOM_NAME);
        if (name == null || !(level.getBlockEntity(pos) instanceof VehiclePlateBlockEntity plate)) {
            return ItemInteractionResult.PASS_TO_DEFAULT_BLOCK_INTERACTION;
        }
        String kept = plate.setCarName(name.getString());
        player.displayClientMessage(Component.translatable(
                "create_railway_engineering.plate.name.set",
                kept.isEmpty() ? plate.plateNumber() : kept), true);
        return ItemInteractionResult.SUCCESS;
    }

    /** The block this class is registered for, used by tooling that only has a state. */
    public static Block block() {
        return ModBlocks.VEHICLE_PLATE.get();
    }
}
