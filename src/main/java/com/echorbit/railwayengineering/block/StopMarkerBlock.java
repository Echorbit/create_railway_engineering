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
 * A <b>stop marker</b>: a named place on a track, so that a timetable has somewhere to aim.
 *
 * <p><b>A sign, not a brake.</b> The marker used to stop every train that came within two hundred
 * blocks of it, on a deceleration curve, with the train's traction cut. That gave the mark the
 * timetable's job: passing a platform meant walking back and releasing it, and a second train on the
 * same approach was stopped whether or not anybody wanted it stopped. A stop board in the world does
 * not do that either - it says "the platform ends here", and whether a train stops is a decision
 * taken elsewhere. This block is now exactly that: <b>a name and a place</b>. Stopping is the route's
 * business (the automatic side brakes to the mark it is routed to) or the driver's (the cab shows
 * which stop is coming up and how far away it is).
 *
 * <p><b>Straight runs only, like every other machine here.</b> A curve or a gradient hands the block
 * back to {@code create:track} in {@link #onPlace}, so a marker can never end up on a shape whose
 * geometry the model does not draw. A marker's position is read as a point on its edge, which on a
 * curve would put the stop somewhere other than where the sign stands.
 *
 * <p><b>An empty hand opens its settings.</b> The marker's one typed-in value is the name of the
 * station it stands for, and that lives in a window with a field. A name tag still works as a
 * shortcut, and is not consumed: it is a label, not an ingredient.
 */
public class StopMarkerBlock extends TrackBlock implements EntityBlock {
    /**
     * Whether this marker is a station at all - lit while it has a name.
     *
     * <p>Drives the lit model and the dust, and lives in the blockstate rather than in the block
     * entity because the model has to change: an indicator only the server knows about is an
     * indicator nobody sees. Written by the block entity, which is the only thing that knows whether
     * a name was kept, so the two can never disagree. A lamp on means "a route can end here"; an
     * unlit board is an unlabelled sign.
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
     * Red dust off the marker's lamp while the board is a named station.
     *
     * <p>Same vocabulary as the other machines' signal plates: a live lamp shows itself from a
     * distance. The lamp is on the board, which is the face a driver looks at, and it answers the one
     * question a driver has at speed - is this a station at all, or an unlabelled post?
     */
    @Override
    public void animateTick(BlockState state, Level level, BlockPos pos, RandomSource random) {
        if (!state.getValue(ACTIVE)) {
            return;
        }
        TrackLamps.stop(level, pos, state);
    }

    /**
     * Empty hand: open the settings window.
     *
     * <p>The marker has nothing else to do with a click. It used to hide a release gesture on sneak,
     * which existed because the marker held trains; with the braking gone, an empty sneaking hand
     * here means nothing, so the plain click is the whole interaction.
     */
    @Override
    protected InteractionResult useWithoutItem(BlockState state, Level level, BlockPos pos,
                                               Player player, BlockHitResult hit) {
        if (level.isClientSide) {
            return InteractionResult.SUCCESS;
        }
        if (player instanceof net.minecraft.server.level.ServerPlayer server
                && level.getBlockEntity(pos) instanceof StopMarkerBlockEntity marker) {
            server.openMenu(marker, buffer -> {
                // Keep this order in step with StopMarkerMenu.fromNetwork.
                buffer.writeBlockPos(pos);
                buffer.writeUtf(marker.stationName());
                buffer.writeVarInt(marker.lane());
            });
        }
        return InteractionResult.CONSUME;
    }

    /**
     * A name tag still names the station, as a shortcut.
     *
     * <p>The window is the way to name a station now - it has a field, a length limit and a way to
     * clear - but a player holding a tag they already named should not have to open a window to use
     * it. The tag is not consumed: it is a label, not an ingredient.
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
