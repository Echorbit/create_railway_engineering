package com.echorbit.railwayengineering.block;

import com.echorbit.railwayengineering.blockentity.RetarderTrackBlockEntity;
import com.echorbit.railwayengineering.item.TrackDeviceItem;
import com.echorbit.railwayengineering.registry.ModBlocks;
import com.echorbit.railwayengineering.registry.ModTrackMaterial;
import com.mojang.serialization.MapCodec;
import com.simibubi.create.content.trains.track.TrackBlock;
import com.simibubi.create.content.trains.track.TrackBlockEntity;
import com.simibubi.create.content.trains.track.TrackShape;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.player.Player;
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
import net.minecraft.world.level.block.state.properties.Property;
import net.minecraft.world.phys.BlockHitResult;

/**
 * Train track with retarders: <b>a track that is laid like any other track</b>, carrying a pair of
 * retarders on straight runs.
 *
 * <p>It extends {@code TrackBlock}, so the track graph, connections, signals, stations and
 * interlocking all recognise it as usual and trains pass over it normally. Shape and collision are
 * left entirely to {@code TrackBlock} (this class does not override {@code getShape}).
 *
 * <p>Laying goes through Create's {@code TrackBlockItem} / {@code TrackPlacement}: two-point
 * selection and automatic joining are done by Create untouched, and this class intercepts nothing.
 * Afterwards only level straight runs (including 45-degree diagonals) keep the retarders; curves,
 * slopes and switches are returned to {@code create:track} whole in {@link #onPlace}, so a line can
 * be laid from a straight run into a curve without getting stuck halfway.
 * {@link #convertRun} is the self-healing path for straight runs laid by older saves or other tools.
 *
 * <p>Only two things are added:
 * <ul>
 *   <li>the pair of retarders on top and the pressed animation (pure blockstate model swap, like a
 *       vanilla button);</li>
 *   <li>detection and braking in the block entity, see {@link RetarderTrackBlockEntity}.</li>
 * </ul>
 */
public class RetarderTrackBlock extends TrackBlock implements EntityBlock {
    /** Whether the caps are pushed down by a wheel. Toggled by the block entity from bogey positions. */
    public static final BooleanProperty PRESSED = BooleanProperty.create("pressed");

    /**
     * Whether this pair of retarders was "fitted afterwards" or "comes with the track".
     *
     * <p>true: the player used the Retarder Pot item on an existing straight track — a wrench can
     * take the pots off and leave the track behind;
     * <br>false: laid with the Retarder Track item, so pots and track are one piece — a wrench cannot
     * take them off, the whole block has to be broken and laid again.
     *
     * <p>Both states use the same block, distinguished by this property, to avoid maintaining two
     * blocks and two sets of models.
     */
    public static final BooleanProperty MOUNTED = BooleanProperty.create("mounted");

    public RetarderTrackBlock(Properties props) {
        // Must be attached to our own TrackMaterial: Create picks the block to lay by material, and
        // attaching to ANDESITE would always lay create:track instead.
        super(props, ModTrackMaterial.RETARDER);
        registerDefaultState(defaultBlockState()
                .setValue(PRESSED, Boolean.FALSE)
                .setValue(MOUNTED, Boolean.FALSE));
    }

    @Override
    protected MapCodec<? extends Block> codec() {
        return MapCodec.unit(this);
    }

    @Override
    protected void createBlockStateDefinition(StateDefinition.Builder<Block, BlockState> builder) {
        super.createBlockStateDefinition(builder);
        builder.add(PRESSED);
        builder.add(MOUNTED);
    }

    // ------------------------------------------------------------ Placement

    /** A replaceable track: any straight run of a class extending Create's {@code TrackBlock}. */
    public static boolean isPlainTrack(BlockState state) {
        return state.getBlock() instanceof TrackBlock;
    }

    /**
     * Level straight run: ZO (along z), XO (along x), PD / ND (level 45-degree diagonals).
     * Curves (AN/AS/AE/AW and friends), slopes, crossings and switches are not accepted.
     */
    public static boolean isStraightShape(TrackShape shape) {
        return shape == TrackShape.ZO || shape == TrackShape.XO
                || shape == TrackShape.PD || shape == TrackShape.ND;
    }

    /**
     * Switch-like tracks: other mods' switch blocks also extend {@code TrackBlock}, and replacing
     * one whole would tear the point blades and frog apart. Screening by class name is steadier than
     * hardcoding a class — a different switch implementation needs no change here.
     */
    static boolean isSwitchLike(BlockState state) {
        return state.getBlock().getClass().getSimpleName().contains("Switch");
    }

    /**
     * While holding a retarder pot, use the clicked track block itself as the placement target.
     * Vanilla {@link BlockPlaceContext} moves the target one block above the track, see the
     * same-named method in {@code SwitchTrackBlock}.
     */
    @Override
    protected boolean canBeReplaced(BlockState state, BlockPlaceContext ctx) {
        if (ctx.getItemInHand().getItem() instanceof TrackDeviceItem) {
            return true;
        }
        return super.canBeReplaced(state, ctx);
    }

    @Override
    public BlockState getStateForPlacement(BlockPlaceContext ctx) {
        // Using the retarder item on an existing straight track: swap the whole block for one with
        // pots, keeping that block's shape/waterlogged.
        BlockState swapped = fromTrack(ctx.getLevel().getBlockState(ctx.getClickedPos()),
                ctx.getLevel(), ctx.getClickedPos());
        if (swapped != null) {
            return swapped;
        }
        // Placing on its own: use TrackBlock's own resolution, and fall back to the facing when no
        // straight shape is found, lest SHAPE=none be left behind (that state renders as air, i.e. an
        // invisible block).
        BlockState base = super.getStateForPlacement(ctx);
        if (base == null) {
            return null;
        }
        if (base.getValue(TrackBlock.SHAPE) == TrackShape.NONE) {
            Direction.Axis axis = ctx.getHorizontalDirection().getAxis();
            base = base.setValue(TrackBlock.SHAPE, axis == Direction.Axis.X ? TrackShape.XO : TrackShape.ZO);
        }
        // A track laid by ourselves: pots and track are one piece, a wrench cannot take them off.
        // HAS_BE is set to true: this mod's track always carries a block entity (the retarders tick).
        return base.setValue(PRESSED, Boolean.FALSE)
                .setValue(MOUNTED, Boolean.FALSE)
                .setValue(TrackBlock.HAS_BE, Boolean.TRUE);
    }

    /**
     * Whether this block <b>really</b> carries a bezier connection (a curve / slope endpoint).
     *
     * <p>{@code HAS_BE} alone is not enough: fitting pots forces it to true (the retarders tick and
     * need a save slot), and if removing the pots does not restore it to false, the block keeps a
     * "fake joint" and a later pot placement is rejected as a curve/slope endpoint — in other words
     * "once removed it cannot be put back".
     *
     * <p>The block entity's connections are authoritative; a block with no block entity but with
     * HAS_BE set is likewise not a joint. Returns true when the context is unavailable (conservative:
     * rather refuse the swap than tear a real connection apart).
     */
    public static boolean hasRealConnection(Level level, BlockPos pos) {
        if (level == null || pos == null) {
            return true;
        }
        return level.getBlockEntity(pos) instanceof TrackBlockEntity be
                && !be.getConnections().isEmpty();
    }

    /**
     * Derive the retarder-track state from the track state being replaced; null when it is not a
     * straight run.
     *
     * <p>The item path does not go through {@link BlockPlaceContext} (track blocks cannot be
     * replaced, the target gets moved away), so the item calls this with the clicked block state and
     * then {@code setBlock}s.
     */
    public BlockState fromTrack(BlockState old) {
        return fromTrack(old, null, null);
    }

    /**
     * Same as above, but with position information, to detect "fake joints" (see
     * {@link #hasRealConnection}).
     */
    public BlockState fromTrack(BlockState old, Level level, BlockPos pos) {
        if (!isPlainTrack(old) || old.getBlock() instanceof RetarderTrackBlock
                || isSwitchLike(old)) {
            return null;
        }
        TrackShape shape = old.getValue(TrackBlock.SHAPE);
        if (!isStraightShape(shape)) {
            return null;
        }
        // Blocks with a real bezier connection (curve endpoints, slopes, existing switch blades)
        // must not be taken apart. HAS_BE alone would also count the fake flag this mod sets, so
        // query the block entity instead.
        if (hasRealConnection(level, pos)) {
            return null;
        }
        // Fitted by the Retarder Pot item, so mark it removable (mounted=true) and a wrench can take
        // the pots off.
        return defaultBlockState()
                .setValue(TrackBlock.SHAPE, shape)
                .setValue(TrackBlock.HAS_BE, true)
                .setValue(TrackBlock.WATERLOGGED, old.getValue(TrackBlock.WATERLOGGED))
                .setValue(PRESSED, Boolean.FALSE)
                .setValue(MOUNTED, Boolean.TRUE);
    }

    // ------------------------------------------------------------ Fallback swap after laying

    /**
     * Fallback: replace the straight tracks in a freshly laid run that are <b>not this mod's</b> with
     * retarder track.
     *
     * <p>Normally unnecessary — {@link ModTrackMaterial} already makes Create lay this mod's block
     * (it resolves the block via {@code TrackMaterial.getBlock()}, not via the held item). Only when
     * laying is taken over by something else, or the material did not take effect, is the run made of
     * {@code create:track}; in that case this method finds nothing to replace on the first block and
     * <b>touches nothing</b>.
     *
     * @param from start block (the one Create stores on the item)
     * @param to   end block
     */
    public static void convertRun(Level level, BlockPos from, BlockPos to) {
        if (level.isClientSide) {
            return;
        }
        int stepX = Integer.signum(to.getX() - from.getX());
        int stepZ = Integer.signum(to.getZ() - from.getZ());
        // On a diagonal both axes move one block at a time, so the run length is the larger of the
        // two displacements (not their sum).
        int length = Math.max(Math.abs(to.getX() - from.getX()), Math.abs(to.getZ() - from.getZ()));
        if (length <= 0) {
            return;
        }
        List<BlockPos> run = new ArrayList<>(length + 1);
        BlockPos.MutableBlockPos cursor = from.mutable();
        for (int i = 0; i <= length; i++) {
            run.add(cursor.immutable());
            cursor.move(stepX, 0, stepZ);
        }

        // Two separate jobs:
        // 1) If the run still contains "someone else's" straight track, replace the whole run with
        //    our block (normally unnecessary, ModTrackMaterial already makes Create lay our block);
        // 2) Whether or not anything was replaced, the straight runs this mod laid need HAS_BE raised
        //    — Create writes HAS_BE=false in placeTracks for "a straight line without bezier
        //    connections", while our retarders tick and need a save slot, so a block entity is
        //    mandatory. This step is functional; skipping it means "the track is laid but the
        //    retarders are dead".
        if (needsConvert(level, run)) {
            // TrackBlock.onRemove also drops the connection pointing at this block from the block on
            // the other side, so carrying our own copy is not enough: save the block entity data of
            // the whole run plus both endpoints of every connection, then pour it all back afterwards.
            Map<BlockPos, CompoundTag> saved = new LinkedHashMap<>();
            for (BlockPos pos : run) {
                remember(level, saved, pos);
                if (level.getBlockEntity(pos) instanceof TrackBlockEntity be) {
                    for (BlockPos far : be.getConnections().keySet()) {
                        remember(level, saved, far);
                    }
                }
            }
            for (BlockPos pos : run) {
                swapToRetarder(level, pos);
            }
            for (Map.Entry<BlockPos, CompoundTag> entry : saved.entrySet()) {
                if (level.getBlockEntity(entry.getKey()) instanceof TrackBlockEntity be) {
                    be.loadWithComponents(entry.getValue(), level.registryAccess());
                    be.setChanged();
                    BlockState state = level.getBlockState(entry.getKey());
                    level.sendBlockUpdated(entry.getKey(), state, state, Block.UPDATE_ALL);
                }
            }
        }

        for (BlockPos pos : run) {
            ensureBlockEntity(level, pos);
            // Also sweep the neighbours: Create rounds diagonal endpoints to the adjacent block, so
            // watching only this line can miss the first or last block or two. Harmless for other
            // mods' tracks and for curves (see the method comment).
            for (Direction dir : Direction.Plane.HORIZONTAL) {
                ensureBlockEntity(level, pos.relative(dir));
            }
        }
    }

    /**
     * Give the straight runs this mod laid a block entity (raise HAS_BE from false to true).
     *
     * <p>Create's {@code TrackPlacement.placeTracks} only writes HAS_BE=true for blocks with bezier
     * connections; level straight lines and 45-degree diagonals build no connections, so they end up
     * with HAS_BE=false — and then {@link #newBlockEntity} returns null, the retarders never tick and
     * the step is not saved. Curves / slopes / crossings are left alone: their connections are real
     * and touching HAS_BE would tear the track graph apart.
     */
    public static void ensureBlockEntity(Level level, BlockPos pos) {
        BlockState state = level.getBlockState(pos);
        if (!(state.getBlock() instanceof RetarderTrackBlock)) {
            return;
        }
        if (state.getValue(TrackBlock.HAS_BE)) {
            return;
        }
        if (!isStraightShape(state.getValue(TrackBlock.SHAPE))) {
            return;
        }
        level.setBlock(pos, state.setValue(TrackBlock.HAS_BE, Boolean.TRUE), Block.UPDATE_ALL);
    }

    /** Whether this run contains anything that needs replacing. */
    private static boolean needsConvert(Level level, List<BlockPos> run) {
        for (BlockPos pos : run) {
            BlockState state = level.getBlockState(pos);
            if (state.getBlock() instanceof TrackBlock
                    && !(state.getBlock() instanceof RetarderTrackBlock)
                    && isStraightShape(state.getValue(TrackBlock.SHAPE))) {
                return true;
            }
        }
        return false;
    }

    private static void remember(Level level, Map<BlockPos, CompoundTag> saved, BlockPos pos) {
        BlockPos key = pos.immutable();
        if (saved.containsKey(key)) {
            return;
        }
        if (level.getBlockEntity(key) instanceof TrackBlockEntity be) {
            saved.put(key, be.saveWithoutMetadata(level.registryAccess()));
        }
    }

    /** Replace one block; curves, switches and crossings are left alone so connections survive. */
    private static void swapToRetarder(Level level, BlockPos pos) {
        BlockState old = level.getBlockState(pos);
        if (!(old.getBlock() instanceof TrackBlock) || old.getBlock() instanceof RetarderTrackBlock) {
            return;
        }
        TrackShape shape = old.getValue(TrackBlock.SHAPE);
        if (!isStraightShape(shape)) {
            return;
        }
        level.setBlock(pos, ((RetarderTrackBlock) ModBlocks.RETARDER_TRACK.get()).defaultBlockState()
                .setValue(TrackBlock.SHAPE, shape)
                .setValue(TrackBlock.HAS_BE, true)
                .setValue(TrackBlock.WATERLOGGED, old.getValue(TrackBlock.WATERLOGGED))
                .setValue(PRESSED, Boolean.FALSE)
                .setValue(MOUNTED, Boolean.FALSE), Block.UPDATE_ALL);
    }

    // ------------------------------------------------------------ Block entity

    @Override
    public BlockEntity newBlockEntity(BlockPos pos, BlockState state) {
        // HAS_BE must agree with "is there a block entity", otherwise chunk loading builds a BE
        // against air, reports Invalid block entity ... got Block{minecraft:air} and drops the BE.
        // Vanilla straight track has HAS_BE=false (straight lines build no bezier connection, see
        // TrackPlacement), but the retarders need to detect bogeys every tick and need somewhere to
        // store the critical-speed step, so this mod's track **always** carries a block entity and
        // sets HAS_BE to true on placement.
        if (!state.getValue(TrackBlock.HAS_BE)) {
            return null;
        }
        return new RetarderTrackBlockEntity(pos, state);
    }

    @Override
    public <T extends BlockEntity> BlockEntityTicker<T> getTicker(Level level, BlockState state, BlockEntityType<T> type) {
        if (level.isClientSide) {
            return null;
        }
        return (lvl, pos, st, be) -> {
            if (be instanceof RetarderTrackBlockEntity track) {
                RetarderTrackBlockEntity.tick(lvl, pos, st, track);
            }
        };
    }

    // ------------------------------------------------------------ Interaction

    /**
     * Empty-hand right click <b>shows no data</b>: the step and critical speed are read through the
     * Engineer's Goggles ({@code RetarderTrackBlockEntity#addToGoggleTooltip}), and the step is
     * changed with Create's wrench.
     *
     * <p>All that remains here is a one-off block entity repair: blocks laid by older versions or by
     * other tools may have {@code HAS_BE=false} and no block entity at all, and a right click heals
     * that, so "laid but dead" does not happen without an obvious cause. Afterwards the interaction
     * goes back to {@code TrackBlock}: nothing is cancelled or intercepted.
     */
    @Override
    protected InteractionResult useWithoutItem(BlockState state, Level level, BlockPos pos, Player player, BlockHitResult hit) {
        if (!level.isClientSide && state.getValue(TrackBlock.HAS_BE)) {
            return super.useWithoutItem(state, level, pos, player, hit);
        }
        if (!level.isClientSide) {
            ensureBlockEntity(level, pos);
        }
        return super.useWithoutItem(level.getBlockState(pos), level, pos, player, hit);
    }

    // ------------------------------------------------------------ After placing

    /**
     * Add the block entity as each block is placed.
     *
     * <p>Create's {@code TrackPlacement.placeTracks} writes {@code HAS_BE=false} for "a straight line /
     * level diagonal without bezier connections" (only connections need a BE in those blocks), while
     * the retarders must detect bogeys every tick and need a save slot, so it has to be raised to
     * true. Curves and slopes are <b>left alone</b>: their BE holds real connections and Create sets
     * true itself.
     *
     * <p>Why the block layer instead of the track item: there is more than one placement path
     * (Create's two-point laying, a single item placement, structures / commands / other mods writing
     * blocks), and hooking {@code onPlace} heals all of them, without stuffing anything into
     * {@code TrackBlockItem.useOn} — that link breaks as soon as it is touched.
     */
    @Override
    public void onPlace(BlockState state, Level level, BlockPos pos, BlockState oldState, boolean movedByPiston) {
        super.onPlace(state, level, pos, oldState, movedByPiston);
        if (level.isClientSide) {
            return;
        }
        // No retarders on curves, switches or slopes: return the whole block to Create's plain track
        // (create:track). This is the only hook covering all four write paths (two-point laying /
        // single item / structures / commands); Create's placeTracks calls setBlock first and writes
        // connections afterwards, so swapping the block here still hands it a plain track block
        // entity, the connections are written as usual and the track graph stays intact.
        if (!isStraightShape(state.getValue(TrackBlock.SHAPE))) {
            demoteToVanilla(level, pos, state);
            return;
        }
        if (state.getValue(TrackBlock.HAS_BE)) {
            return;
        }
        ensureBlockEntity(level, pos);
    }

    // ------------------------------------------------------------ Fall back to plain track

    /** Cached {@code create:track}, to avoid a registry lookup on every placement. */
    private static Block vanillaTrack;

    /**
     * Replace this block with Create's plain track when a non-straight shape (curve / switch / slope)
     * is laid.
     *
     * <p>Properties are copied one by one, so shape / turn / waterlogged / HAS_BE match exactly what
     * the placement computed, only without retarders. The block entity is not carried over by hand:
     * Create's {@code placeTracks} fetches the block entity and writes the
     * {@code BezierConnection} after setBlock, so it gets the freshly created plain track block
     * entity and the connection is not lost.
     */
    public static void demoteToVanilla(Level level, BlockPos pos, BlockState state) {
        Block plain = vanillaTrack();
        if (plain == null || plain == state.getBlock()) {
            return;
        }
        level.setBlock(pos, copySharedProperties(state, plain.defaultBlockState()), Block.UPDATE_ALL);
    }

    /**
     * Fetch {@code create:track} from the registry.
     *
     * <p>{@code AllBlocks.TRACK} is not used: it drags in registrate's {@code BlockEntry}, which is
     * absent from the offline compile classpath, and all that is needed here is the plain track.
     */
    private static Block vanillaTrack() {
        if (vanillaTrack == null) {
            vanillaTrack = BuiltInRegistries.BLOCK.get(
                    ResourceLocation.fromNamespaceAndPath("create", "track"));
        }
        return vanillaTrack;
    }

    /** Copy identically named properties across (both property sets come from create:track's blockstate). */
    @SuppressWarnings({"unchecked", "rawtypes"})
    private static BlockState copySharedProperties(BlockState from, BlockState to) {
        for (Property<?> property : from.getProperties()) {
            if (!to.hasProperty(property)) {
                continue;
            }
            to = to.setValue((Property) property, (Comparable) from.getValue(property));
        }
        return to;
    }

    // ------------------------------------------------------------ Removal

    @Override
    public BlockState playerWillDestroy(Level level, BlockPos pos, BlockState state, Player player) {
        if (!level.isClientSide && level.getBlockEntity(pos) instanceof RetarderTrackBlockEntity track) {
            track.releaseAll(pos);
        }
        return super.playerWillDestroy(level, pos, state, player);
    }

    @Override
    public void onRemove(BlockState state, Level level, BlockPos pos, BlockState newState, boolean movedByPiston) {
        if (!state.is(newState.getBlock()) && !level.isClientSide
                && level.getBlockEntity(pos) instanceof RetarderTrackBlockEntity track) {
            track.releaseAll(pos);
        }
        super.onRemove(state, level, pos, newState, movedByPiston);
    }

    /**
     * Track heading: the shape decides the axis, used when scanning for bogeys.
     *
     * <p>Accurate only for single-axis shapes (ZO / XO); for diagonals use
     * {@link #trackDirection(BlockState)}, as a diagonal heading cannot be expressed as a
     * {@link Direction}. Kept for diagnostic display.
     */
    public static Direction axisOf(BlockState state) {
        return state.getValue(TrackBlock.SHAPE) == TrackShape.XO
                ? Direction.EAST : Direction.NORTH;
    }

    /**
     * Unit vector of the track heading (x, z).
     *
     * <p>ZO along z, XO along x, PD along +x+z, ND along +x-z.
     * The scanner normalises it itself, so only integer components are given here.
     */
    public static double[] trackDirection(BlockState state) {
        return switch (state.getValue(TrackBlock.SHAPE)) {
            case XO -> new double[]{1, 0};
            case PD -> new double[]{1, 1};
            case ND -> new double[]{1, -1};
            default -> new double[]{0, 1};
        };
    }
}
