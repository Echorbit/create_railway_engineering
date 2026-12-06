package com.echorbit.railwayengineering.block;

import com.echorbit.railwayengineering.blockentity.TrainGearboxBlockEntity;
import com.simibubi.create.content.kinetics.base.DirectionalKineticBlock;
import com.simibubi.create.foundation.block.IBE;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.context.BlockPlaceContext;
import net.minecraft.world.item.context.UseOnContext;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.LevelReader;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.entity.BlockEntityType;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.shapes.CollisionContext;
import net.minecraft.world.phys.shapes.Shapes;
import net.minecraft.world.phys.shapes.VoxelShape;

/**
 * The <b>train gearbox</b>: the block between a power source and the bogeys.
 *
 * <p><b>Two faces, and they are not symmetric.</b> The face the block points at is the <b>output</b>
 * - that is the shaft that reaches the bogeys. The opposite face is the <b>input</b>, and it is the
 * one that reaches the kinetic source. Both carry a shaft, so both look connected, but only the
 * output side joins a kinetic network (see {@link TrainGearboxBlockEntity#propagateRotationTo}).
 * The input side is read, not joined: the gearbox asks the input shaft how fast it is turning and
 * generates its own rotation on the output side from that answer. That asymmetry is the whole
 * device - without it there would be one network and one speed, and nothing to control.
 *
 * <p><b>Why it is not a gearbox in Create's sense.</b> Create's gearbox carries one speed through
 * unchanged (or reverses it); the speed only changes at a source or at a ratio. A ratio is a
 * fixed multiplier, and a fixed multiplier cannot hold a train at a speed on a gradient. So this
 * block is a source whose output speed is decided by measurement, not a multiplier.
 *
 * <p><b>Stress is shown, unlike on the cab.</b> The cab is a creative-motor-like source and has no
 * meaningful stress figure. A gearbox sits in the middle of a real drivetrain: if the train is too
 * heavy or the source too weak, this is the block that should say so, and hiding the number would
 * hide exactly the failure a player needs to see.
 */
public class TrainGearboxBlock extends DirectionalKineticBlock
        implements IBE<TrainGearboxBlockEntity> {

    /**
     * A housing with the shafts emerging fore and aft.
     *
     * <p>Rotation-independent: the body is centred on the axis, so one shape is correct for all six
     * facings and there is no reason to carry six copies of it.
     */
    private static final VoxelShape SHAPE = Shapes.or(
            Block.box(0.5, 2.5, 0.0, 15.5, 13.5, 16.0),
            Block.box(0.5, 2.5, 2.0, 15.5, 13.5, 14.0));

    public TrainGearboxBlock(Properties properties) {
        super(properties);
    }

    @Override
    public VoxelShape getShape(BlockState state, BlockGetter level, BlockPos pos, CollisionContext context) {
        return SHAPE;
    }

    /**
     * Only the output face carries a shaft.
     *
     * <p><b>The input end is read, not joined, and this method is where that is actually enforced.</b>
     * Create decides whether two kinetic blocks are connected by asking <em>both</em> of them whether
     * they have a shaft towards the other ({@code RotationPropagator.getRotationSpeedModifier}, the
     * {@code connectedByAxis} flag). Answering yes at both ends - which this block used to do, on the
     * reading that both ends have a shaft in the model and so both should say so - makes the block
     * look like an ordinary shaft from either side. A gearbox fitted backwards then works: the source
     * reaches it through the face that was meant to be the output, the block joins the source's
     * network and takes its speed, and the bogeys are turned by the source rather than by the
     * governor. Reported by a player as "swapping the input and output still works".
     *
     * <p>Answering yes only at the output leaves the input face with no kinetic connection at all,
     * which is the same thing as saying that the input cannot be driven - correct, because it is
     * there to be measured. Measurement does not need a connection: a source turns by itself and
     * reports its speed whether or not anything is attached, so {@code readInputRpm} and
     * {@code probeInput} still see it.
     *
     * <p>The model is unchanged: both ends still have a shaft to look at. That is deliberate - the
     * input end of a real gearbox has a shaft too, and the thing that distinguishes the two ends is
     * the coloured ring, not the presence of metal.
     */
    @Override
    public boolean hasShaftTowards(LevelReader level, BlockPos pos, BlockState state, Direction face) {
        // The facing is the output: that is the end the block points at, and the only one that drives.
        //
        // Every other face - the input, and the four sides - answers no, and that answer is what
        // defines the machine. Create joins two blocks only when each reports a shaft towards the
        // other, so a no here means there is no edge in the kinetic graph: nothing can be driven
        // through a side, nothing can feed this block through a side, and the input face cannot join
        // the network at all (its rotation is read from the neighbour directly, never transmitted).
        // The block therefore has exactly one connection at each end of one axis, which is what makes
        // it a device that splits a kinetic network in two rather than a shaft that happens to have a
        // texture on it.
        return face == state.getValue(FACING);
    }

    /**
     * The output faces where the player is looking.
     *
     * <p><b>Not Create's usual "away from the player".</b> Create's directional blocks are shafts,
     * cogwheels and gearboxes: their two ends are identical, so which way they point cannot be
     * wrong and the convention only has to be consistent. This block's two ends do different things,
     * and a wrong end is not cosmetic - the output drives the bogeys, the input only reads a source.
     *
     * <p>The player building a drive line looks at the bogeys and then places the gearbox, so the
     * end they were looking at is the end they meant to drive. Facing the player's own line of sight
     * makes that default correct, and it is the only reading that works when placing downwards onto
     * a bogey from above: the vanilla convention would point the output at the sky.
     *
     * <p>Sneaking reverses it, which is the escape hatch for the other half of the cases - hanging
     * the gearbox on a wall with the bogeys behind the player. A wrench also rotates the block after
     * it is placed, so nothing here is final.
     */
    @Override
    public BlockState getStateForPlacement(BlockPlaceContext context) {
        Direction facing = context.getNearestLookingDirection();
        if (context.getPlayer() != null && context.getPlayer().isShiftKeyDown()) {
            facing = facing.getOpposite();
        }
        return defaultBlockState().setValue(FACING, facing);
    }

    @Override
    public Direction.Axis getRotationAxis(BlockState state) {
        return state.getValue(FACING).getAxis();
    }

    /**
     * The facing alone decides which end drives, and the two ends are not interchangeable, so a
     * wrench turn that keeps the same axis still rewires the machine.
     *
     * <p>Create's default is that kinetic states with the same axis are equivalent and the network is
     * left alone across a turn. That holds for a shaft, whose ends are identical; it does not hold
     * here. Swapping the facings moves the output from one end of the axis to the other, so without
     * this the old output network would stay attached to the face that is now the input, and the
     * gearbox would keep feeding a drive line it no longer points at.
     */
    @Override
    protected boolean areStatesKineticallyEquivalent(BlockState oldState, BlockState newState) {
        return super.areStatesKineticallyEquivalent(oldState, newState)
                && oldState.getValue(FACING) == newState.getValue(FACING);
    }

    /**
     * What a wrench does at a given face.
     *
     * <p><b>At an end: swap the ends.</b> Create's default turns a directional kinetic block until
     * its axis no longer matches the face that was hit, so hitting an end does nothing at all - the
     * axis already matches. On a block whose ends are identical that is correct, and on this one it
     * leaves the one repair a fitter actually needs out of reach: a gearbox fitted the wrong way
     * round, blue end towards the bogeys, could only be turned by mining and replacing it. Hitting an
     * end now flips the facing, which is the same edit expressed the way the block is laid out.
     *
     * <p><b>At a side: Create's quarter turn, unchanged.</b> The axis is turned ninety degrees per
     * hit, which is how a gearbox is moved from a horizontal drive line to a vertical one without
     * being broken. The loop is Create's own: keep turning until the axis no longer matches the face
     * that was hit. That is what keeps the block from ending up lying along the face the player is
     * about to hit again.
     */
    @Override
    public BlockState getRotatedBlockState(BlockState state, Direction targetedFace) {
        Direction facing = state.getValue(FACING);
        if (targetedFace.getAxis() == facing.getAxis()) {
            return state.setValue(FACING, facing.getOpposite());
        }
        BlockState turned = state;
        do {
            turned = turned.setValue(FACING,
                    turned.getValue(FACING).getClockWise(targetedFace.getAxis()));
        } while (turned.getValue(FACING).getAxis().equals(targetedFace.getAxis()));
        return turned;
    }

    /**
     * Sneak-wrench opens the settings; a bare wrench right-click turns the block.
     *
     * <p>The settings used to open on a bare right-click, which meant every attempt to nudge the
     * gearbox's facing - or to place a block against it, since a gearbox is a full cube - landed the
     * player in a menu instead. Sneak plus wrench is the combination Create already uses to mean
     * "do the less common thing to this block", so it is the combination a player will try; and it
     * is a deliberate two-key gesture, which is what keeps a menu from opening by accident.
     *
     * <p>The default sneak-wrench would break the block and hand it back. That is not what this is
     * for: the gesture opens the panel, and the block can still be mined normally when it really
     * needs to move.
     */
    @Override
    public InteractionResult onSneakWrenched(BlockState state, UseOnContext context) {
        Level level = context.getLevel();
        Player player = context.getPlayer();
        if (!level.isClientSide && player instanceof ServerPlayer server
                && level.getBlockEntity(context.getClickedPos()) instanceof TrainGearboxBlockEntity gearbox) {
            // Same reason as the cab: a gearbox can be fitted to a car, and a car's coordinates mean
            // nothing on the client. The state travels in the open packet, not in a position lookup.
            server.openMenu(gearbox, buffer -> {
                buffer.writeBlockPos(context.getClickedPos());
                buffer.writeDouble(gearbox.targetSpeed());
            });
        }
        return InteractionResult.sidedSuccess(level.isClientSide);
    }

    @Override
    public Class<TrainGearboxBlockEntity> getBlockEntityClass() {
        return TrainGearboxBlockEntity.class;
    }

    @Override
    public BlockEntityType<? extends TrainGearboxBlockEntity> getBlockEntityType() {
        return com.echorbit.railwayengineering.registry.ModBlockEntities.TRAIN_GEARBOX.get();
    }
}
