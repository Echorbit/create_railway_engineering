package com.echorbit.railwayengineering.block;

import com.echorbit.railwayengineering.blockentity.StopMarkerBlockEntity;
import com.echorbit.railwayengineering.logic.TrackLamps;
import com.echorbit.railwayengineering.registry.ModBlocks;
import com.echorbit.railwayengineering.registry.ModTrackMaterial;
import com.mojang.serialization.MapCodec;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.component.DataComponents;
import net.minecraft.network.chat.Component;
import net.minecraft.util.RandomSource;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.ItemInteractionResult;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.context.BlockPlaceContext;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.EntityBlock;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.entity.BlockEntityTicker;
import net.minecraft.world.level.block.entity.BlockEntityType;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.StateDefinition;
import net.minecraft.world.level.block.state.properties.BooleanProperty;
import net.minecraft.world.phys.BlockHitResult;
import com.simibubi.create.content.trains.track.TrackBlock;
import com.simibubi.create.content.trains.track.TrackShape;

/**
 * A <b>stop marker</b>: one point on a track where a train has to come to a stand.
 *
 * <p>This is the platform stop board, not a signal. It carries no aspect and grants no authority; it
 * says "the head of the train stops here", and while a train approaches it, the block entity brakes
 * the train along a deceleration curve. It exists because braking was already the one thing this mod
 * could do to a physicalised train, and a fixed-distance brake (what a retarder is) cannot stop a
 * train <i>on a mark</i>: at 5 m/s and at 20 m/s the same retarder needs very different distances,
 * and it has no idea where the platform edge is.
 *
 * <p><b>Straight runs only, like every other machine here.</b> A curve or a gradient hands the block
 * back to {@code create:track} in {@link #onPlace}, so a marker can never end up on a shape whose
 * geometry the model does not draw. The distance-to-run is a projection onto the block's own
 * heading, which is only honest on a straight run; on a curve the projection would shorten the
 * apparent distance and the profile would start braking too late.
 *
 * <p><b>The only interaction is letting the train go.</b> Empty hand releases the hold, and the marker
 * then stays out of the way until the train has left the track it watches. There is no menu: the one
 * setting, the deceleration step, is a wrench click, because it is the value a driver tunes against
 * the ground rather than something to type in.
 */
public class StopMarkerBlock extends TrackBlock implements EntityBlock {
    /**
     * Whether a train is being braked by this marker.
     *
     * <p>Drives the lit model and the dust, and lives in the blockstate rather than in the block
     * entity because the model has to change: an indicator only the server knows about is an
     * indicator nobody sees. Written by the block entity, which is the only thing that knows the
     * state machine, so the two can never disagree.
     */
    public static final BooleanProperty ACTIVE = BooleanProperty.create("active");

    public StopMarkerBlock(Properties props) {
        // Own material: Create resolves the block to lay from the material, never from the item
        super(props, ModTrackMaterial.STOP);
        registerDefaultState(defaultBlockState().setValue(ACTIVE, Boolean.FALSE));
    }

    @Override
    protected MapCodec<? extends Block> codec() {
        return MapCodec.unit(this);
    }

    @Override
    protected void createBlockStateDefinition(StateDefinition.Builder<Block, BlockState> builder) {
        super.createBlockStateDefinition(builder);
        builder.add(ACTIVE);
    }

    @Override
    public BlockState getStateForPlacement(BlockPlaceContext ctx) {
        BlockState base = super.getStateForPlacement(ctx);
        if (base == null) {
            return null;
        }
        // SHAPE=none renders as air; fall back to the facing, as every other machine here does
        if (base.getValue(TrackBlock.SHAPE) == TrackShape.NONE) {
            Direction.Axis axis = ctx.getHorizontalDirection().getAxis();
            base = base.setValue(TrackBlock.SHAPE,
                    axis == Direction.Axis.X ? TrackShape.XO : TrackShape.ZO);
        }
        return base.setValue(ACTIVE, Boolean.FALSE)
                .setValue(TrackBlock.HAS_BE, Boolean.TRUE);
    }

    @Override
    public void onPlace(BlockState state, Level level, BlockPos pos, BlockState oldState, boolean movedByPiston) {
        super.onPlace(state, level, pos, oldState, movedByPiston);
        if (level.isClientSide) {
            return;
        }
        // Curves, slopes and switches carry no marker: give the block back to create:track. The
        // whole block is swapped, so the connection Create writes right after setBlock lands in a
        // plain track block entity and the track graph survives.
        if (!RetarderTrackBlock.isStraightShape(state.getValue(TrackBlock.SHAPE))) {
            RetarderTrackBlock.demoteToVanilla(level, pos, state);
            return;
        }
        // Raising HAS_BE re-enters this method with the same block; the flag is already set the
        // second time, so this converges rather than looping.
        if (!state.getValue(TrackBlock.HAS_BE)) {
            level.setBlock(pos, state.setValue(TrackBlock.HAS_BE, Boolean.TRUE), Block.UPDATE_ALL);
        }
    }

    @Override
    public BlockEntity newBlockEntity(BlockPos pos, BlockState state) {
        // HAS_BE and "is there a block entity" must agree, or chunk loading builds one against air
        if (!state.getValue(TrackBlock.HAS_BE)) {
            return null;
        }
        return new StopMarkerBlockEntity(pos, state);
    }

    @Override
    public <T extends BlockEntity> BlockEntityTicker<T> getTicker(Level level, BlockState state, BlockEntityType<T> type) {
        if (level.isClientSide) {
            return null;
        }
        return (lvl, pos, st, be) -> {
            if (be instanceof StopMarkerBlockEntity marker) {
                marker.tick();
            }
        };
    }

    /**
     * Red dust off the marker's lamp while a train is being brought in or held.
     *
     * <p>Same vocabulary as the other machines' signal plates: a live lamp shows itself from a
     * distance. The lamp is on the board, which is the face a driver looks at.
     */
    @Override
    public void animateTick(BlockState state, Level level, BlockPos pos, RandomSource random) {
        if (!state.getValue(ACTIVE)) {
            return;
        }
        TrackLamps.stop(level, pos, state);
    }

    /**
     * Empty hand releases the hold.
     *
     * <p>Deliberately no menu and no wrench gesture: a marker with a train held on it has exactly
     * one thing a player wants to do to it, which is to let the train go. Sneak is left alone because
     * it is Create's "pick the block up" gesture.
     */
    @Override
    protected InteractionResult useWithoutItem(BlockState state, Level level, BlockPos pos,
                                               Player player, BlockHitResult hit) {
        if (!level.isClientSide && level.getBlockEntity(pos) instanceof StopMarkerBlockEntity marker) {
            marker.release();
        }
        return InteractionResult.sidedSuccess(level.isClientSide);
    }

    /**
     * A name tag names the station.
     *
     * <p>The marker has carried a stopping curve since it was built and never had a name, which made
     * it a place rather than a station: a timetable could not refer to it. The tag is the cheapest
     * way to give it one without a screen, and it is the same gesture the console uses for a train
     * number. The tag is not consumed - it is a label, not an ingredient.
     */
    @Override
    protected ItemInteractionResult useItemOn(ItemStack stack, BlockState state, Level level,
                                              BlockPos pos, Player player, InteractionHand hand,
                                              BlockHitResult hit) {
        if (level.isClientSide || !stack.is(Items.NAME_TAG)) {
            // TrackBlock has its own item interaction - laying and casing - so this must not swallow
            // every item just because it wants one of them.
            return super.useItemOn(stack, state, level, pos, player, hand, hit);
        }
        var name = stack.get(DataComponents.CUSTOM_NAME);
        if (name == null || !(level.getBlockEntity(pos) instanceof StopMarkerBlockEntity marker)) {
            return super.useItemOn(stack, state, level, pos, player, hand, hit);
        }
        String kept = marker.setStationName(name.getString());
        player.displayClientMessage(Component.translatable(
                "create_railway_engineering.stop.station.set", kept), true);
        return ItemInteractionResult.SUCCESS;
    }

    @Override
    public void onRemove(BlockState state, Level level, BlockPos pos, BlockState newState, boolean movedByPiston) {
        if (!state.is(newState.getBlock()) && !level.isClientSide
                && level.getBlockEntity(pos) instanceof StopMarkerBlockEntity marker) {
            marker.clear();
        }
        super.onRemove(state, level, pos, newState, movedByPiston);
    }

    @Override
    public BlockState playerWillDestroy(Level level, BlockPos pos, BlockState state,
                                        net.minecraft.world.entity.player.Player player) {
        if (!level.isClientSide && level.getBlockEntity(pos) instanceof StopMarkerBlockEntity marker) {
            marker.clear();
        }
        return super.playerWillDestroy(level, pos, state, player);
    }

    /** The block this class is registered for, used by tooling that only has a state. */
    public static Block block() {
        return ModBlocks.STOP_MARKER.get();
    }
}
