package com.echorbit.railwayengineering.block;

import com.echorbit.railwayengineering.blockentity.SectionSensorBlockEntity;
import com.echorbit.railwayengineering.registry.ModBlockEntities;
import com.echorbit.railwayengineering.registry.ModTrackMaterial;
import com.mojang.serialization.MapCodec;
import com.simibubi.create.content.trains.track.TrackBlock;
import com.simibubi.create.content.trains.track.TrackShape;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.item.context.BlockPlaceContext;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.EntityBlock;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.entity.BlockEntityTicker;
import net.minecraft.world.level.block.entity.BlockEntityType;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.StateDefinition;
import net.minecraft.world.level.block.state.properties.BooleanProperty;

/**
 * A <b>track circuit</b>: a stretch of track that reports whether a vehicle is standing on it.
 *
 * <p><b>Why this is not a signal.</b> Create already has block signals, and they work: a
 * {@code SignalBoundary} splits the graph into groups, a train claims a route, groups are exclusive.
 * What Create does <i>not</i> have is the thing a signal is a <i>display</i> of -- a section that is
 * just a section. Its sections are anonymous (a {@code UUID} and a colour), they have no name, no
 * length and no capacity, and they exist only where a signal has been placed. That last part is the
 * one that matters in a yard: a marshalling yard's tracks carry no signals at all, only track circuits
 * buried in the ballast, so "subdivide this track into three sections" is not something you can
 * express by placing anything.
 *
 * <p>So this block is the missing half, split out the way a real railway splits it:
 * <ul>
 *   <li>occupancy comes from the vehicles themselves -- see {@code BogeyIndex}, which reads the
 *       physical bogeys' own track positions, not a signal colour;</li>
 *   <li>the section is a named run with a length and a capacity, not an anonymous group;</li>
 *   <li>it reports through plain redstone, so any consumer works, and it never needs a signal mast
 *       to exist.</li>
 * </ul>
 *
 * <p><b>Two sensors delimit a section.</b> Each sensor owns the run from itself to the next sensor
 * (or to the end of the straight track). That is the same relationship an insulated joint has to a
 * track circuit, and it is why the block is a piece of track rather than a box beside it: the boundary
 * has to be at a known block, not floating next to one.
 *
 * <p>Laid and connected exactly like ordinary track, straight level runs only; curves, slopes and
 * switches are handed back to {@code create:track} in {@link #onPlace}, the same path the retarder and
 * the measuring sections use. {@code HAS_BE} is forced true on placement, because a section with no
 * block entity would be a dead piece of track.
 */
public class SectionSensorBlock extends TrackBlock implements EntityBlock {
    /**
     * Whether the section is currently occupied.
     *
     * <p>Stored as a blockstate, not only in the block entity, for the same reason the measuring
     * sections do it: the model's indicator is painted dark when clear and lit when occupied, and a
     * blockstate is the only channel that reaches every client for free. The authoritative value is
     * the block entity's; this property follows it.
     */
    public static final BooleanProperty POWERED = BooleanProperty.create("powered");

    /** Redstone strength reported while occupied. A track circuit is a two-state device. */
    public static final int OCCUPIED_STRENGTH = 15;

    public SectionSensorBlock(Properties props) {
        super(props, ModTrackMaterial.SECTION);
        registerDefaultState(defaultBlockState().setValue(POWERED, Boolean.FALSE));
    }

    @Override
    protected void createBlockStateDefinition(StateDefinition.Builder<Block, BlockState> builder) {
        super.createBlockStateDefinition(builder);
        builder.add(POWERED);
    }

    @Override
    protected MapCodec<? extends Block> codec() {
        return MapCodec.unit(this);
    }

    // ------------------------------------------------------------ Placement

    /**
     * Placement: keep Create's shape resolution, then force {@code HAS_BE}.
     *
     * <p>{@code SHAPE=none} is replaced by an axis-aligned run: that state renders as air, i.e. an
     * invisible block, and it is what a placement against something unexpected resolves to.
     */
    @Override
    public BlockState getStateForPlacement(BlockPlaceContext ctx) {
        BlockState base = super.getStateForPlacement(ctx);
        if (base == null) {
            return null;
        }
        if (base.getValue(TrackBlock.SHAPE) == TrackShape.NONE) {
            Direction.Axis axis = ctx.getHorizontalDirection().getAxis();
            base = base.setValue(TrackBlock.SHAPE,
                    axis == Direction.Axis.X ? TrackShape.XO : TrackShape.ZO);
        }
        return base.setValue(TrackBlock.HAS_BE, Boolean.TRUE).setValue(POWERED, Boolean.FALSE);
    }

    /**
     * Heal the block after any write path: two-point laying, a single item, a structure, a command.
     *
     * <p>Curves, slopes and switches are handed back to {@code create:track} here rather than in the
     * item, because this hook covers every write path while {@code TrackBlockItem.useOn} covers only
     * one and breaks if it is touched.
     */
    @Override
    public void onPlace(BlockState state, Level level, BlockPos pos, BlockState oldState, boolean movedByPiston) {
        super.onPlace(state, level, pos, oldState, movedByPiston);
        if (level.isClientSide) {
            return;
        }
        if (!RetarderTrackBlock.isStraightShape(state.getValue(TrackBlock.SHAPE))) {
            RetarderTrackBlock.demoteToVanilla(level, pos, state);
            return;
        }
        if (!state.getValue(TrackBlock.HAS_BE)) {
            level.setBlock(pos, state.setValue(TrackBlock.HAS_BE, Boolean.TRUE), Block.UPDATE_ALL);
        }
    }

    @Override
    public BlockEntity newBlockEntity(BlockPos pos, BlockState state) {
        // HAS_BE and "is there a block entity" must agree, otherwise chunk loading builds one against
        // air and the block entity is dropped.
        if (!state.getValue(TrackBlock.HAS_BE)) {
            return null;
        }
        return new SectionSensorBlockEntity(pos, state);
    }

    @Override
    public <T extends BlockEntity> BlockEntityTicker<T> getTicker(Level level, BlockState state, BlockEntityType<T> type) {
        if (level.isClientSide) {
            return null;
        }
        return (lvl, pos, st, be) -> {
            if (be instanceof SectionSensorBlockEntity sensor) {
                sensor.tick();
            }
        };
    }

    // ------------------------------------------------------------ Redstone

    /** A section is a signal source: that is the whole interface to the rest of the world. */
    @Override
    public boolean isSignalSource(BlockState state) {
        return true;
    }

    /**
     * Strength on every side, read from the block entity.
     *
     * <p>Both states answer on all six faces on purpose. A track circuit has one output -- the relay
     * -- and which way a redstone line is run from it is the player's business, not the device's.
     * Returning 0 when the block entity is missing keeps a half-loaded chunk from reporting
     * "occupied" by default.
     */
    @Override
    public int getSignal(BlockState state, BlockGetter level, BlockPos pos, Direction direction) {
        if (!(level.getBlockEntity(pos) instanceof SectionSensorBlockEntity sensor)) {
            return 0;
        }
        return sensor.occupied() ? OCCUPIED_STRENGTH : 0;
    }

    /** Neighbours such as a comparator should see the section as a source, not as a wire. */
    @Override
    public boolean shouldCheckWeakPower(BlockState state, net.minecraft.world.level.SignalGetter level,
                                        BlockPos pos, Direction side) {
        return false;
    }
}
