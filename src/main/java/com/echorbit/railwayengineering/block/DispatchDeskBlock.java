package com.echorbit.railwayengineering.block;

import com.echorbit.railwayengineering.blockentity.DispatchDeskBlockEntity;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.util.StringRepresentable;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.context.BlockPlaceContext;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.LevelAccessor;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.EntityBlock;
import net.minecraft.world.level.block.HorizontalDirectionalBlock;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.entity.BlockEntityTicker;
import net.minecraft.world.level.block.entity.BlockEntityType;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.StateDefinition;
import net.minecraft.world.level.block.state.properties.EnumProperty;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.shapes.Shapes;
import net.minecraft.world.phys.shapes.VoxelShape;

/**
 * Dispatch desk: one block that both reads a device and operates it, standing in for a separate
 * console plus a separate link block.
 *
 * <p>Adjacent desks of the same facing join into one continuous counter. The join is a blockstate
 * ({@link #SHAPE}) computed from the neighbours, not a multi-block entity: every cell keeps its own
 * block entity and therefore its own device, which is what a row of workstations is. Only the end
 * caps are drawn on sides that have no neighbour, so a run reads as a single piece of furniture.
 *
 * <p>Setup takes two clicks, both on the desk, because a wrench on a device is already spoken for
 * (critical speed, display unit, section name):
 * <ul>
 *   <li>empty hand — pick the next device within {@link DispatchDeskBlockEntity#SCAN_RADIUS};</li>
 *   <li>wrench — run that device's own wrench action from here;</li>
 *   <li>sneak + wrench — drop the binding.</li>
 * </ul>
 */
public class DispatchDeskBlock extends HorizontalDirectionalBlock implements EntityBlock {

    /** Serializer. Required since 1.21: every Block has to expose one, abstract on this parent. */
    public static final com.mojang.serialization.MapCodec<DispatchDeskBlock> CODEC =
            simpleCodec(DispatchDeskBlock::new);

    @Override
    protected com.mojang.serialization.MapCodec<? extends HorizontalDirectionalBlock> codec() {
        return CODEC;
    }

    /** Which sides of this cell continue into a neighbour. */
    public enum Shape implements StringRepresentable {
        SINGLE("single"),
        LEFT("left"),
        RIGHT("right"),
        MIDDLE("middle");

        private final String name;

        Shape(String name) {
            this.name = name;
        }

        @Override
        public String getSerializedName() {
            return name;
        }

        public boolean joinedLeft() {
            return this == LEFT || this == MIDDLE;
        }

        public boolean joinedRight() {
            return this == RIGHT || this == MIDDLE;
        }
    }

    public static final EnumProperty<Shape> SHAPE = EnumProperty.create("shape", Shape.class);

    /** Body up to the worktop, plus the riser at the back. Collision only; the model is a resource file. */
    private static final VoxelShape COLLISION = Shapes.or(
            Block.box(0, 0, 0, 16, 12, 16),
            Block.box(0, 12, 13, 16, 16, 16));

    public DispatchDeskBlock(Properties properties) {
        super(properties);
        registerDefaultState(stateDefinition.any()
                .setValue(FACING, Direction.NORTH)
                .setValue(SHAPE, Shape.SINGLE));
    }

    @Override
    protected void createBlockStateDefinition(StateDefinition.Builder<Block, BlockState> builder) {
        builder.add(FACING, SHAPE);
    }

    @Override
    public BlockState getStateForPlacement(BlockPlaceContext context) {
        return defaultBlockState().setValue(FACING, context.getHorizontalDirection().getOpposite());
    }

    @Override
    protected VoxelShape getShape(BlockState state, BlockGetter level, BlockPos pos,
                                  net.minecraft.world.phys.shapes.CollisionContext context) {
        return COLLISION;
    }

    @Override
    protected VoxelShape getCollisionShape(BlockState state, BlockGetter level, BlockPos pos,
                                           net.minecraft.world.phys.shapes.CollisionContext context) {
        return COLLISION;
    }

    // ------------------------------------------------------------ Joining

    /**
     * Recompute the join when a neighbour along the desk axis changes.
     *
     * <p>Only the axis matters: a desk faces the operator, so its two ends are the two directions
     * perpendicular to {@code FACING}. A change on any other side (in front, behind) cannot affect
     * the run, and recomputing there would make a desk next to an unrelated block look connected.
     */
    @Override
    protected BlockState updateShape(BlockState state, Direction direction, BlockState neighborState,
                                     LevelAccessor level, BlockPos pos, BlockPos neighborPos) {
        if (direction.getAxis() != state.getValue(FACING).getAxis()) {
            return state;
        }
        return state.setValue(SHAPE, shapeAt(level, pos, state));
    }

    @Override
    protected void onPlace(BlockState state, Level level, BlockPos pos, BlockState oldState, boolean movedByPiston) {
        super.onPlace(state, level, pos, oldState, movedByPiston);
        if (!level.isClientSide) {
            // UPDATE_CLIENTS only: updating neighbours here would re-enter this method for them and
            // they recompute themselves through updateShape anyway.
            level.setBlock(pos, state.setValue(SHAPE, shapeAt(level, pos, state)), Block.UPDATE_CLIENTS);
        }
    }

    /** Left is the counter-clockwise side of the facing, matching the model's left cap. */
    private static Shape shapeAt(BlockGetter level, BlockPos pos, BlockState state) {
        Direction facing = state.getValue(FACING);
        boolean left = joins(level.getBlockState(pos.relative(facing.getCounterClockWise())), facing);
        boolean right = joins(level.getBlockState(pos.relative(facing.getClockWise())), facing);
        if (left && right) {
            return Shape.MIDDLE;
        }
        if (left) {
            return Shape.LEFT;
        }
        return right ? Shape.RIGHT : Shape.SINGLE;
    }

    /** Same block and same facing. Opposite-facing desks would need mirrored caps and read badly. */
    private static boolean joins(BlockState state, Direction facing) {
        return state.getBlock() instanceof DispatchDeskBlock && state.getValue(FACING) == facing;
    }

    // ------------------------------------------------------------ Block entity

    @Override
    public BlockEntity newBlockEntity(BlockPos pos, BlockState state) {
        return new DispatchDeskBlockEntity(pos, state);
    }

    @Override
    public <T extends BlockEntity> BlockEntityTicker<T> getTicker(Level level, BlockState state,
                                                                 BlockEntityType<T> type) {
        if (level.isClientSide) {
            return null;
        }
        return (lvl, pos, st, be) -> {
            if (be instanceof DispatchDeskBlockEntity desk) {
                desk.tick();
            }
        };
    }

    // ------------------------------------------------------------ Interaction

    /**
     * Empty hand picks the next device.
     *
     * <p>Deliberately on the desk rather than on the device: a wrench on a device already changes its
     * step or its unit, and an empty-hand click on a track block has to stay free for Create's own
     * handling. Picking from the desk also means the operator never has to walk to the yard to
     * change what a workstation is looking at.
     */
    @Override
    protected InteractionResult useWithoutItem(BlockState state, Level level, BlockPos pos,
                                               Player player, BlockHitResult hit) {
        if (!level.isClientSide && level.getBlockEntity(pos) instanceof DispatchDeskBlockEntity desk) {
            desk.cycleTarget(player);
        }
        return InteractionResult.SUCCESS;
    }
}
