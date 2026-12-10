package com.echorbit.railwayengineering.block;

import com.echorbit.railwayengineering.blockentity.DriverCabBlockEntity;
import com.echorbit.railwayengineering.logic.CabPanel;
import com.simibubi.create.foundation.block.IBE;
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
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.HorizontalDirectionalBlock;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.entity.BlockEntityTicker;
import net.minecraft.world.level.block.entity.BlockEntityType;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.shapes.CollisionContext;
import net.minecraft.world.phys.shapes.Shapes;
import net.minecraft.world.phys.shapes.VoxelShape;

/**
 * The <b>train operating console</b>: a desk whose handles tell a train how fast to run.
 *
 * <p><b>A controller, not an engine.</b> The rotation a physicalised train runs on comes from a power
 * source the player builds and reaches the bogeys through a {@link TrainGearboxBlock}. Putting that
 * rotation in the console would mean the train has two sources, one of which is furniture.
 *
 * <p><b>Two kinds of click, and the block tells them apart by where the ray landed.</b> The handles,
 * the switches, the key and the red button are worked directly - that is the whole point of building
 * a console rather than a GUI. The settings panel is behind the <b>black base</b> and nothing else:
 * a driver leans over this block for minutes at a time, so the desk surface and the instrument panel
 * must swallow a stray click rather than open a menu over the handle he was about to move. The base
 * is the one part of the block nobody touches while driving.
 *
 * <p><b>Which is why the click has to be measured in model space.</b> The model is authored facing
 * north and every other facing is a rotation of it, so a hit point is rotated back before it is
 * compared with a control's box. Skew that by a quarter turn and the throttle's slot would be under
 * the brake lever on three of the four facings.
 */
public class DriverCabBlock extends FacingBlock implements IBE<DriverCabBlockEntity> {

    /** Serializer. Required since 1.21: every Block has to expose one. */
    public static final com.mojang.serialization.MapCodec<DriverCabBlock> CODEC =
            simpleCodec(DriverCabBlock::new);

    @Override
    protected com.mojang.serialization.MapCodec<? extends HorizontalDirectionalBlock> codec() {
        return CODEC;
    }

    /**
     * The collision volume, authored facing north: a plinth, the desk, and the panel behind it.
     *
     * <p>Five boxes rather than one, because the console is not a cube: the plinth is inset, the
     * desk overhangs it, and the panel stands at the back under its own hood. One box would collide
     * with the driver's knees and with the air above the desk.
     *
     * <p><b>And this has to be turned with the block.</b> The model is authored facing north and the
     * blockstate rotates it, so on the other three facings a north-shaped box traces a volume that
     * the console is not standing in - the outline floats off to one side and the player collides
     * with air. The boxes are therefore stated once, in model units, and turned here.
     */
    /**
     * The block's volume, authored facing north: a plinth, the desk, the panel behind it, and every
     * control the player can reach.
     *
     * <p>Six boxes for the furniture, because the console is not a cube: the plinth is inset, the
     * desk overhangs it, and the panel stands at the back under its own hood. One box would collide
     * with the driver's knees and with the air above the desk.
     *
     * <p><b>And the controls are in here too.</b> That is not for collision - a lever above a desk
     * does not need to stop anyone walking - it is for the click. A control left out of the shape
     * is a control the ray passes through, so aiming at a handle lets the ray carry on to the desk
     * behind it, and the hit point lands a variable distance from the thing the player pointed at.
     * Put the handle in the shape and the ray stops on the handle; see {@link CabPanel#VOLUMES},
     * which is the same list the click test uses.
     *
     * <p><b>And this has to be turned with the block.</b> The model is authored facing north and the
     * blockstate rotates it, so on the other three facings a north-shaped box traces a volume that
     * the console is not standing in - the outline floats off to one side and the player collides
     * with air. The boxes are therefore stated once, in model units, and turned here.
     */
    private static final double[][] BOXES = {
            {0.0, 0, 1.5, 16.0, 2, 15.2},       // plinth, under the desk overhang at the front
            {0.0, 2, 1.9, 16.0, 7.4, 14.6},     // cabinet
            {0.0, 7.4, 1.05, 16.0, 8.2, 14.8},  // desk top, its front lip, and the flanks
            {0.0, 8.2, 12.35, 16.0, 14.4, 14.6}, // instrument panel, including its proud fittings
            {0.0, 14.4, 12.45, 16.0, 15.3, 15.5}, // the hood over the dials
            {13.0, 8.35, 11.8, 14.4, 9.0, 12.35}}; // the emergency button, stood out from the panel

    private static final VoxelShape[] SHAPES = shapesFor(true);
    /** The same volume without the engine key rank: the plain console's desk is flat there. */
    private static final VoxelShape[] SHAPES_NO_KEYS = shapesFor(false);

    private static VoxelShape[] shapesFor(boolean engineKeys) {
        return new VoxelShape[]{
                turnedShape(Direction.NORTH, engineKeys),
                turnedShape(Direction.EAST, engineKeys),
                turnedShape(Direction.SOUTH, engineKeys),
                turnedShape(Direction.WEST, engineKeys)};
    }

    /**
     * The boxes turned about the block centre by the same quarter turns the blockstate applies.
     *
     * <p>A quarter turn is {@code (x, z) -> (16 - z, x)}, which is what the renderer's
     * {@code Axis.YP.rotationDegrees(-angle)} does for the same facing; the two have to agree, or
     * the outline and the model drift apart again. Axis-aligned boxes stay axis-aligned, so a
     * rotated box is still just a box.
     */
    private static VoxelShape turnedShape(Direction facing, boolean engineKeys) {
        int turns = switch (facing) {
            case EAST -> 1;
            case SOUTH -> 2;
            case WEST -> 3;
            default -> 0;
        };
        VoxelShape shape = Shapes.empty();
        for (double[] box : allBoxes(engineKeys)) {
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

    /**
     * The furniture, plus every control the click test knows about.
     *
     * <p>Read off the same list the click test uses, so a control can never be clickable in one
     * place and absent from the shape in the other - which is exactly the bug this block shipped
     * with: the ray was measured against the desk because the handles were not solid.
     */
    private static double[][] allBoxes(boolean engineKeys) {
        java.util.List<CabPanel.Volume> volumes = CabPanel.volumes(engineKeys);
        double[][] out = new double[BOXES.length + volumes.size()][];
        System.arraycopy(BOXES, 0, out, 0, BOXES.length);
        int i = BOXES.length;
        for (CabPanel.Volume v : volumes) {
            out[i++] = new double[]{v.x0(), v.y0(), v.z0(), v.x1(), v.y1(), v.z1()};
        }
        return out;
    }

    /**
     * Whether this console carries the diesel's three keys.
     *
     * <p>The diesel console does; the plain one answers false, and that one answer decides the
     * model's key rank, the click volumes, the collision shape and the settings panel's last row.
     * Keeping it on the block rather than on the block entity means a client that has never spoken
     * to the server still draws and hit-tests the right desk.
     */
    public boolean hasEngineKeys() {
        return true;
    }

    /** {@link #hasEngineKeys()} read off a state, for the callers that hold the block, not the block. */
    public static boolean engineKeysOf(BlockState state) {
        return state.getBlock() instanceof DriverCabBlock cab && cab.hasEngineKeys();
    }

    public DriverCabBlock(Properties properties) {
        super(properties);
    }

    @Override
    public VoxelShape getShape(BlockState state, BlockGetter level, BlockPos pos, CollisionContext context) {
        // Indexed by the four facings this block has, not by Direction's own 2D order.
        VoxelShape[] shapes = hasEngineKeys() ? SHAPES : SHAPES_NO_KEYS;
        return switch (state.getValue(FACING)) {
            case EAST -> shapes[1];
            case SOUTH -> shapes[2];
            case WEST -> shapes[3];
            default -> shapes[0];
        };
    }

    /**
     * The same volume for walking into, so the outline the player sees is the volume the player
     * feels. They are returned from one table on purpose: two separately written copies of a shape
     * is how a block ends up looking solid where it is walk-through.
     */
    @Override
    public VoxelShape getCollisionShape(BlockState state, BlockGetter level, BlockPos pos,
                                        CollisionContext context) {
        return getShape(state, level, pos, context);
    }

    /**
     * Server-side only.
     *
     * <p>The console ticks to keep the consist straight, to write its handles into the gearbox and to
     * feed the brake to the bogeys. On the client there is nothing to keep straight, and what the
     * renderer needs arrives as block entity data.
     */
    @Override
    public <T extends BlockEntity> BlockEntityTicker<T> getTicker(Level level, BlockState state,
                                                                 BlockEntityType<T> type) {
        if (level.isClientSide) {
            return null;
        }
        return (lvl, pos, st, be) -> {
            if (be instanceof DriverCabBlockEntity cab) {
                cab.tick();
            }
        };
    }

    /**
     * Work a control, or open the console's panel.
     *
     * <p>The controls are handled here rather than through a menu because they have no menu identity:
     * a throttle slot is a box in a model, and the value it is asking for comes from where the ray
     * landed inside it. That is also why a click in the slot sets the handle outright instead of
     * stepping it - the slot is the scale.
     */
    @Override
    protected InteractionResult useWithoutItem(BlockState state, Level level, BlockPos pos,
                                               Player player, BlockHitResult hit) {
        if (level.isClientSide) {
            return InteractionResult.SUCCESS;
        }
        DriverCabBlockEntity cab = at(level, pos);
        if (cab == null) {
            return InteractionResult.PASS;
        }
        CabPanel.Hit part = partAt(state, pos, hit);
        if (part.part() == CabPanel.Part.BASE) {
            openPanel(player, pos, cab);
            return InteractionResult.SUCCESS;
        }
        if (part.part() == CabPanel.Part.MASS) {
            // Not a control, and not the settings entry either. Say where the entry is instead of
            // doing nothing: a click that does nothing at all reads as a broken block.
            player.displayClientMessage(Component.translatable(
                            "create_railway_engineering.cab.hint.settings")
                    .withStyle(net.minecraft.ChatFormatting.GRAY), true);
            return InteractionResult.SUCCESS;
        }
        if (!(player instanceof ServerPlayer)) {
            return InteractionResult.PASS;
        }
        String refusal = work(cab, part, state, pos, hit, player);
        if (refusal != null) {
            player.displayClientMessage(Component.translatable(refusal)
                    .withStyle(net.minecraft.ChatFormatting.RED), true);
        }
        return InteractionResult.SUCCESS;
    }

    /**
     * Do what the clicked control does.
     *
     * <p>Shift is the "towards zero" modifier for both continuous handles, because a lever has no
     * position to click at: the only two things a click on a lever can mean are "more" and "less".
     */
    private String work(DriverCabBlockEntity cab, CabPanel.Hit part, BlockState state,
                        BlockPos pos, BlockHitResult hit, Player player) {
        Direction facing = state.getValue(FACING);
        double blockX = hit.getLocation().x - pos.getX();
        double blockY = hit.getLocation().y - pos.getY();
        double blockZ = hit.getLocation().z - pos.getZ();
        float modelY = (float) (blockY * 16.0);
        float modelZ = CabPanel.toModelZ(facing, blockX, blockZ);
        boolean shift = player.isShiftKeyDown();
        return switch (part.part()) {
            case REVERSER -> cab.cycleReverser(player);
            // Both handles read their position, as an aviation throttle does: a click ahead of the
            // grip pulls it forward, one behind it pushes it back, and neither needs a modifier.
            // Sneak is the one thing a click elsewhere cannot express - a release in one movement -
            // so it stays as the shortcut to zero.
            case THROTTLE -> shift
                    ? cab.setPower(0.0, player)
                    : cab.setPower(CabPanel.powerAt(modelY, modelZ), player);
            // The brake reads the handle's position, as an aviation throttle does: a click ahead of
            // the grip applies, one behind it releases, and neither needs a modifier. Sneak is the
            // one thing a click elsewhere cannot express - releasing in a single movement - so it
            // stays as the shortcut to a full release.
            case BRAKE -> shift
                    ? cab.setBrake(0.0, player)
                    : cab.setBrake(CabPanel.brakeAt(modelY, modelZ), player);
            case KEY -> cab.takeKey(player);
            case ESTOP -> cab.emergencyZero(player);
            case SWITCH -> cab.toggleSwitch(part.index(), player);
            case BUTTON -> cab.pressEngineKey(part.index(), player);
            case BASE, MASS -> null;
        };
    }

    /**
     * Which control the ray landed on.
     *
     * <p>A hit point that is not inside this block at all is treated as the body: the sub-level a
     * console lives in and the world it is rendered in are two coordinate spaces, and if a client
     * ever hands back a world point here the honest answer is "no control", which opens the panel
     * rather than working a handle nobody aimed at.
     */
    public static CabPanel.Hit partAt(BlockState state, BlockPos pos, BlockHitResult hit) {
        double blockX = hit.getLocation().x - pos.getX();
        double blockZ = hit.getLocation().z - pos.getZ();
        double blockY = hit.getLocation().y - pos.getY();
        if (blockX < -0.5 || blockX > 1.5 || blockY < -0.5 || blockY > 1.5
                || blockZ < -0.5 || blockZ > 1.5) {
            return CabPanel.Hit.NONE;
        }
        Direction facing = state.getValue(FACING);
        float x = CabPanel.toModelX(facing, blockX, blockZ);
        float y = (float) (blockY * 16.0);
        float z = CabPanel.toModelZ(facing, blockX, blockZ);
        return CabPanel.hit(x, y, z, engineKeysOf(state));
    }

    /** Open the console's own panel, carrying the state the client cannot look up for itself. */
    private static void openPanel(Player player, BlockPos pos, DriverCabBlockEntity cab) {
        if (!(player instanceof ServerPlayer server)) {
            return;
        }
        server.openMenu(cab, buffer -> {
            buffer.writeBlockPos(pos);
            // Keep this list in step with DriverCabMenu.fromNetwork: the buffer is not
            // length-prefixed per field, so one missing write makes every later read consume the
            // wrong bytes and the panel opens with nonsense in it.
            buffer.writeFloat((float) cab.power());
            buffer.writeFloat((float) cab.brake());
            buffer.writeVarInt(cab.reverser());
            buffer.writeBoolean(cab.stepped());
            buffer.writeFloat((float) cab.maxMps());
            buffer.writeBoolean(cab.maxAuto());
            buffer.writeFloat((float) cab.ratedMaxMps());
            for (int i = 0; i < CabPanel.SWITCHES; i++) {
                buffer.writeBoolean(cab.switchOn(i));
            }
            buffer.writeBoolean(cab.authEnabled());
            buffer.writeUtf(cab.keyOwnerName());
            buffer.writeBoolean(cab.permitted(player));
            buffer.writeBoolean(cab.isHeld());
            buffer.writeFloat((float) cab.actualMps());
            buffer.writeUtf(cab.displayName());
            buffer.writeUtf(cab.displayTrainName());
            buffer.writeBoolean(cab.shownLead());
            buffer.writeUtf(cab.shownLeadNumber());
            buffer.writeVarInt(cab.shownConsistSize());
            buffer.writeVarInt(cab.endIndex());
            buffer.writeVarInt(cab.endCount());
            buffer.writeBoolean(cab.isActiveEnd());
            // The engine group: which key is down, and what the player calls it. The address itself
            // arrives with the page (see CabSwitchKeyPayload), the same way a cap's does.
            buffer.writeVarInt(cab.engineKey());
            buffer.writeUtf(cab.engineName());
            // Which of the two consoles this is. The panel has six caps on the plain desk and seven
            // on the diesel one, and the client cannot look that up for itself: the block it stands
            // at may be one whose model it has never been told about, and a page drawn for a group
            // that is not on the desk would be a control the player cannot reach.
            buffer.writeBoolean(cab.hasEngineKeys());
        });
    }

    /**
     * A named name tag writes the train number.
     *
     * <p>No screen for one text field: a dispatcher naming a train is holding the tag anyway. The tag
     * is not consumed - it is a label, not an ingredient. Only the lead accepts it.
     */
    @Override
    protected ItemInteractionResult useItemOn(ItemStack stack, BlockState state, Level level,
                                              BlockPos pos, Player player, InteractionHand hand,
                                              BlockHitResult hit) {
        if (level.isClientSide || !stack.is(Items.NAME_TAG)) {
            return ItemInteractionResult.PASS_TO_DEFAULT_BLOCK_INTERACTION;
        }
        var name = stack.get(DataComponents.CUSTOM_NAME);
        DriverCabBlockEntity cab = at(level, pos);
        if (name == null || cab == null) {
            return ItemInteractionResult.PASS_TO_DEFAULT_BLOCK_INTERACTION;
        }
        if (cab.setTrainNumber(name.getString())) {
            player.displayClientMessage(Component.translatable(
                    "create_railway_engineering.cab.train.set", cab.displayTrainName()), true);
        } else {
            player.displayClientMessage(Component.translatable(
                            "create_railway_engineering.cab.refused.helper")
                    .withStyle(net.minecraft.ChatFormatting.RED), true);
        }
        return ItemInteractionResult.SUCCESS;
    }

    /**
     * The console at a position, looking through both coordinate spaces.
     *
     * <p>A sub-level's blocks sit in a plot, and whether the position handed to an interaction is the
     * plot-local one or the global one is not something this mod can assume. Asking the level first
     * covers the world case and a plot that happens to be mapped at its own coordinates; falling back
     * to the sub-level's block map covers the local case.
     */
    public static DriverCabBlockEntity at(Level level, BlockPos pos) {
        if (level.getBlockEntity(pos) instanceof DriverCabBlockEntity cab) {
            return cab;
        }
        for (java.util.Map<BlockPos, BlockEntity> blocks
                : com.echorbit.railwayengineering.logic.SableBogeys.blocksBySubLevel(level).values()) {
            if (blocks.get(pos) instanceof DriverCabBlockEntity cab) {
                return cab;
            }
        }
        return null;
    }

    @Override
    public Class<DriverCabBlockEntity> getBlockEntityClass() {
        return DriverCabBlockEntity.class;
    }

    @Override
    public BlockEntityType<? extends DriverCabBlockEntity> getBlockEntityType() {
        return com.echorbit.railwayengineering.registry.ModBlockEntities.DRIVER_CAB.get();
    }
}
