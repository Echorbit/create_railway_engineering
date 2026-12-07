package com.echorbit.railwayengineering.block;

import com.echorbit.railwayengineering.blockentity.PointMachineBlockEntity;
import com.echorbit.railwayengineering.registry.ModBlockEntities;
import com.echorbit.railwayengineering.registry.ModDataComponents;
import com.mojang.serialization.MapCodec;
import com.simibubi.create.foundation.block.IBE;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.InteractionResult;
import net.minecraft.network.chat.Component;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.context.BlockPlaceContext;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.HorizontalDirectionalBlock;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.entity.BlockEntityTicker;
import net.minecraft.world.level.block.entity.BlockEntityType;
import net.minecraft.world.level.block.state.BlockBehaviour;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.StateDefinition;
import net.minecraft.world.level.block.state.properties.IntegerProperty;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.shapes.CollisionContext;
import net.minecraft.world.phys.shapes.Shapes;
import net.minecraft.world.phys.shapes.VoxelShape;

/**
 * A point machine: the trackside box that holds a switch in the position a route asked for, and
 * says whether it is there.
 *
 * <p><b>Why the switch cannot be trusted to stay put.</b> A SimuRail switch is a block: a player can
 * walk up and throw it, redstone can throw it, and neither is prevented while a train is
 * approaching. There is no way to lock one in this game - a switch is not a signal with an aspect,
 * it is a lever with a state - so a route that assumed the points were set is a route that is one
 * right-click from being wrong. This block is the answer to that: it is told which road is required,
 * it drives the switch there, and every few ticks it reads the position back and drives it again if
 * somebody has moved it. A soft lock, which is the only kind this game allows.
 *
 * <p><b>An actuator and an indicator, not a decision.</b> Which road a route needs is decided
 * elsewhere; this block only holds what it is told and reports whether the rails agree. That split
 * is deliberate: the machine can be used today - set a road by hand and it will keep the points
 * there - and the day a route authority exists it can be handed the same numbers without changing
 * anything here.
 *
 * <p><b>Nothing here is a redstone component.</b> SimuRail's own redstone input is edge-triggered:
 * a signal throws the switch once and then lets go, so a held signal is not a held switch. Pulsing a
 * line to keep points set would be a hack, and this mod's vocabulary for a control that is held is a
 * block that holds it.
 */
public class PointMachineBlock extends HorizontalDirectionalBlock implements IBE<PointMachineBlockEntity> {

    public static final MapCodec<PointMachineBlock> CODEC = simpleCodec(PointMachineBlock::new);

    /**
     * What the machine has to report, in the blockstate so the model can show it.
     *
     * <p>Three values and no fourth: dark when the machine has not been given a road, green when the
     * switch is where it was told to be, red when it is not - which covers both "the points are
     * somewhere else" and "there is no such road to set". A driver reads a signal, not a tooltip, and
     * a lamp that needs the goggles to explain it is a lamp nobody watches.
     *
     * <p>It lives in the blockstate rather than in the block entity because the model changes with
     * it: an indication only the server knows about is an indication nobody sees. Written by the
     * block entity, which is the only thing that reads the switch.
     */
    public static final IntegerProperty LAMP = IntegerProperty.create("lamp", 0, 2);

    /** Dark: no road asked for, or no switch found to ask. */
    public static final int LAMP_OFF = 0;
    /** Green: the switch is in the position that was asked for. */
    public static final int LAMP_CLEAR = 1;
    /** Red: the switch is not where it was told to be, or the road does not exist. */
    public static final int LAMP_FAULT = 2;

    /**
     * The machine's own boxes, authored facing north: a plinth, a long low housing with a bolted
     * lid, the action rod reaching out of the facing side towards the points, and the indication
     * lens on the lid.
     *
     * <p><b>A turnout motor, not a cabinet.</b> The first model was a box the size of a fridge with a
     * lever stuck to it - readable as "a machine" and as nothing more specific. A real point machine
     * is low, long and bolted to the sleepers: it sits under the eye rather than in it, and what
     * identifies it from ten blocks away is the rod that goes to the points and the little dial that
     * says which way they lie. Those two are the parts this shape is built around.
     *
     * <p>The rod leaves on the face the machine points at, which is the face a player is told to turn
     * towards the switch when they place it - so the model answers "which way is this thing aiming"
     * without a tooltip, and the collision follows the same shape.
     */
    private static final double[][] BOXES = {
            {0.5, 0.0, 4.0, 15.5, 1.0, 15.2},     // concrete plinth
            {2.0, 1.0, 5.6, 14.0, 1.9, 13.6},     // cast feet, clear of the ballast
            {2.4, 1.9, 6.0, 13.6, 7.0, 13.2},     // housing
            {2.1, 7.0, 5.7, 13.9, 7.9, 13.5},     // lid, overhanging
            {3.6, 7.9, 7.2, 12.4, 8.4, 12.0},     // crown of the lid
            {5.8, 2.2, 5.2, 10.2, 5.4, 6.1},      // rod gland
            {7.0, 3.8, 0.0, 9.0, 4.8, 5.4},       // action rod
            {6.4, 3.4, 0.0, 9.6, 5.2, 1.4},       // rod head, pinned to the points
            {7.2, 2.4, 0.4, 8.8, 3.0, 5.4},       // indication rod
            {7.0, 2.2, 0.4, 9.0, 3.2, 1.0},       // indication rod head
            {10.6, 7.9, 9.8, 13.0, 9.3, 12.4},    // indication housing
            {11.0, 9.3, 10.2, 12.6, 9.45, 11.8},  // indication lens
            {2.4, 3.0, 13.2, 5.6, 5.4, 13.36},    // number plate
            {13.6, 2.4, 8.4, 14.6, 5.0, 11.0}};   // cable box

    private static final VoxelShape[] SHAPES = {
            turnedShape(Direction.NORTH),
            turnedShape(Direction.EAST),
            turnedShape(Direction.SOUTH),
            turnedShape(Direction.WEST)};

    /** The boxes turned about the block centre by the quarter turns the blockstate applies. */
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

    public PointMachineBlock(BlockBehaviour.Properties properties) {
        super(properties);
        registerDefaultState(defaultBlockState().setValue(LAMP, LAMP_OFF));
    }

    @Override
    protected MapCodec<? extends HorizontalDirectionalBlock> codec() {
        return CODEC;
    }

    @Override
    protected void createBlockStateDefinition(StateDefinition.Builder<Block, BlockState> builder) {
        builder.add(FACING, LAMP);
    }

    /**
     * Face the way the player is looking, not away from them.
     *
     * <p>Every other machine here is furniture and faces its user. This one aims at a switch: the
     * player stands beside the points and places the box looking at them, so the facing that matters
     * is the direction of the player's gaze. Getting it wrong is recoverable - the machine finds a
     * switch within a few blocks regardless of which way the model points - but the rod is drawn on
     * the facing side, and a rod pointing at the ballast is the kind of detail that makes a working
     * block look broken.
     */
    @Override
    public BlockState getStateForPlacement(BlockPlaceContext ctx) {
        return defaultBlockState()
                .setValue(FACING, ctx.getHorizontalDirection())
                .setValue(LAMP, LAMP_OFF);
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

    @Override
    public <T extends BlockEntity> BlockEntityTicker<T> getTicker(Level level, BlockState state,
                                                                 BlockEntityType<T> type) {
        if (level.isClientSide) {
            return null;
        }
        return (lvl, pos, st, be) -> {
            if (be instanceof PointMachineBlockEntity machine) {
                machine.tick();
            }
        };
    }

    /**
     * Press to walk the machine through its roads: nothing, straight, left, right, and back.
     *
     * <p><b>A cycle rather than a window.</b> There are four answers and one of them is "leave me
     * alone", and a player setting points by hand wants to do it while standing at the points, not
     * after opening a panel. The same press with a shift clears the machine, which is the gesture
     * every other block here uses for "take the setting off".
     */
    @Override
    protected InteractionResult useWithoutItem(BlockState state, Level level, BlockPos pos,
                                               Player player, BlockHitResult hit) {
        return press(level, pos, player);
    }

    /**
     * The one gesture for walking the machine's road, from an empty hand or from the item.
     *
     * <p><b>Why the item needs it too.</b> The point machine is placed with the machine's own item,
     * so that item is what a builder still has in hand when the box is down and they want to set a
     * road. The item's right-click runs before the block's, and it answered "place another machine",
     * which on an occupied block does nothing at all: the press vanished and the box looked dead.
     * Both paths now end here, so the gesture does not depend on what is being carried.
     */
    public static InteractionResult press(Level level, BlockPos pos, Player player) {
        if (level.isClientSide) {
            return InteractionResult.SUCCESS;
        }
        if (!(level.getBlockEntity(pos) instanceof PointMachineBlockEntity machine)) {
            return InteractionResult.PASS;
        }
        if (player == null) {
            return InteractionResult.PASS;
        }
        int target = player.isShiftKeyDown() ? machine.clearTarget() : machine.cycleTarget();
        player.displayClientMessage(machine.targetLine(target), true);
        return InteractionResult.CONSUME;
    }

    /**
     * Bind the machine to the switch the player chose with the item, if they chose one.
     *
     * <p><b>The choice is spent once placed, and that is on purpose.</b> A stack carrying a switch
     * is a stack that has not been used yet; leaving the component in place would make the next
     * machine built from the same stack bind to the same turnout silently. The report is the part a
     * player needs: either the box took the switch, or the switch they picked is gone and the box is
     * back to looking for one by itself - which is a different fault, and worth saying out loud
     * rather than leaving to a lamp four times a second later.
     */
    @Override
    public void setPlacedBy(Level level, BlockPos pos, BlockState state, LivingEntity placer,
                            ItemStack stack) {
        super.setPlacedBy(level, pos, state, placer, stack);
        if (level.isClientSide) {
            return;
        }
        BlockPos chosen = stack.get(ModDataComponents.SWITCH_TARGET.get());
        if (chosen == null) {
            return;
        }
        if (!(level.getBlockEntity(pos) instanceof PointMachineBlockEntity machine)) {
            return;
        }
        machine.adopt(chosen);
        if (placer instanceof Player player) {
            player.displayClientMessage(machine.bound()
                            ? Component.translatable("create_railway_engineering.point_machine.bound",
                                    chosen.getX(), chosen.getY(), chosen.getZ())
                            : Component.translatable("create_railway_engineering.point_machine.missing"),
                    true);
        }
    }

    @Override
    public Class<PointMachineBlockEntity> getBlockEntityClass() {
        return PointMachineBlockEntity.class;
    }

    @Override
    public BlockEntityType<? extends PointMachineBlockEntity> getBlockEntityType() {
        return ModBlockEntities.POINT_MACHINE.get();
    }
}
