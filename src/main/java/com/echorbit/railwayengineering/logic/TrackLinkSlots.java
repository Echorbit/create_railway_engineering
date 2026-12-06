package com.echorbit.railwayengineering.logic;

import com.echorbit.railwayengineering.block.SensorTrackBlock;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.math.Axis;
import com.simibubi.create.content.trains.track.TrackBlock;
import com.simibubi.create.content.trains.track.TrackShape;
import com.simibubi.create.foundation.blockEntity.behaviour.ValueBoxTransform;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.LevelAccessor;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.Vec3;
import org.apache.commons.lang3.tuple.Pair;

/**
 * Where the frequency slots sit on a track block: <b>between the rails, over the ballast</b>, in the
 * gap between two sleepers.
 *
 * <p>A track block is 1 × 1, but the track itself is much wider than that (ballast 43.9/16 of a
 * block, gauge 1.93), so the only surface a player can reach without standing in the four-foot is
 * the strip between the rails. Putting the slots there also makes the installation readable from
 * above: a run of track with two small pads between the rails is obviously "wired".
 *
 * <p><b>Height.</b> The pads are laid <i>on</i> the sleeper plane, not on a pedestal: the plate is
 * 0.15 and the pads 0.45 model units tall, so the whole fitting stands 0.028 of a block proud of
 * the ties. Recessing them like Create's redstone link does is not an option here, because the
 * surface belongs to Create's track model — a solid ballast plate drawn at exactly that height —
 * and anything sunk below it would be hidden by that face.
 *
 * <p><b>The pads lie flat, and so does everything drawn in them.</b> A value box is drawn in its
 * own local XY plane, so a slot that does not rotate about x ends up standing on edge: the item
 * sits upright in the pad and the outline is a vertical square. Create's own top-face slots
 * ({@code ValueBoxTransform.Sided} with {@code fromSide(UP)}, and the redstone link's face-up
 * case) turn the plane down by 90 degrees after a half turn about y, and that is what is copied
 * here. It is not cosmetic: an upright item is a target a player aims at, while the click is
 * resolved against the block's flat selection shape at 4/16, so aiming at the part of the item
 * that sticks up puts the ray past the pad and the slot stops responding.
 *
 * <p><b>A hit counts on the plane the pads lie in, not on the block's surface.</b> A track's
 * selection shape is a flat plate topping out at 4/16 for every straight shape
 * ({@code TrackVoxelShapes}), so a click that comes down steeply samples y = 0.25 and lines up with
 * the pads. A click from further back does not: the ray reaches the <i>side</i> of that plate
 * first, and its hit point sits somewhere between 0 and 0.25, where no pad is. Because the pads are
 * drawn inside the plate, no point on the block's surface is ever on them, so a surface test alone
 * can only work from above — which is why the slot used to answer only when looked at almost
 * straight down. {@link TrackSlot#testHit} keeps that surface test (it is the one Create calls, and
 * it is exact whenever it applies). That angle problem is moot now: the pads are set from a
 * menu, so neither the drawing nor the click has to survive a flat view.
 *
 * <p>Coordinates are block space and are mirrored rather than rotated for the east-west shapes
 * (see {@link #runsAlongX}): the pads have to stay <b>across</b> the track, so on a track running
 * along x the pair lies along z. The model generator swaps its geometry with the same rule, which
 * is what keeps the drawing and the click box on top of each other.
 *
 * <p><b>The slots do not overlap.</b> Each carries a hit circle sized to the pad it draws, and the
 * two circles clear each other. Create resolves every value box from the same right-click event, so
 * two slots sharing a hit area would make one of them silently unreachable.
 */
public final class TrackLinkSlots {

    /**
     * The sleeper plane of the track models, in block units (2.14/16 in the generated models).
     *
     * <p>Kept in sync with {@code PANEL_FRAME} / {@code PAD_HEIGHT} in {@code gen_pot_from_track.py}
     * by hand: the number is a model coordinate, and the transform cannot read a model.
     */
    public static final double BALLAST = 2.14 / 16.0;
    /** Top of the track scale's weighing platform (3.39/16), the one surface higher than the ties. */
    public static final double PLATFORM = 3.39 / 16.0;

    /** Pad top, measured from the surface it is laid on: the plate 0.15 plus the pad 0.30. */
    private static final double PAD_TOP = 0.45 / 16.0;

    /** Top face of every straight and diagonal track shape, in block units. */
    private static final double TOP_FACE = 0.245;

    /**
     * How far each pad centre sits from the block centre line, and the radius a click is accepted
     * within.
     *
     * <p>The pads run 4.9..7.85 and 8.15..11.1 model units, so their centres are 1.625 either side
     * of 8 and 3.25 apart. The radius is held just under half of that 3.25, so the two circles
     * touch without overlapping — which is the whole reason one pad cannot steal the other's click.
     */
    private static final double PAD_OFFSET = 1.625 / 16.0;
    private static final double HIT_RADIUS = 0.10;

    /**
     * How far a drawn item is lifted along the slot's normal.
     *
     * <p>{@code ValueBoxRenderer.renderItemIntoValueBox} sinks a non-block item by 0.15 in its own
     * frame, which after this slot's scale (0.45) and its own (0.5) is 0.034 of a block. On a
     * vertical face that reads as a recessed relief; on a horizontal pad it would bury a flat item
     * under the pad's top face. Lifting by exactly that much puts the item's centre back on the pad.
     */
    private static final double ITEM_LIFT = 0.15 * 0.45 * 0.5;

    /** Items in a pad are drawn at half the transform's scale by Create's own item renderer. */
    private static final float PAD_SCALE = 0.45f;

    /**
     * How big a slot's readout is drawn.
     *
     * <p>{@link ValueBoxTransform#getFontScale()} defaults to 1/64, which is sized for a slot on the
     * face of a block. Neither slot draws a number any more -- one holds an item, the other is
     * inert -- so this is only the value the transform is constructed with.
     */
    private static final float PAD_FONT_SCALE = 1 / 64f;

    /** The two frequency slots. Both follow the surface of the block they are on. */
    /**
     * The two frequency slots.
     *
     * <p><b>They are no longer drawn or clicked.</b> The frequencies are set in a menu instead
     * (see {@code FrequencyMenu}), so the transforms exist only because {@code LinkBehaviour}
     * requires a pair of them to create its two {@code FrequencySlot}s: the behaviour keeps the
     * frequencies, the network registration and the AFN compatibility, and the transforms stay
     * dormant behind {@link TrackSlot#shouldRender} returning false. {@code ValueBox#render}
     * consults that method before it draws anything, so the outline, the item and the label all
     * disappear together -- no zero scaling, no matrix degeneration.
     *
     * <p>The click is switched off by the same flag. That is what lets an empty-hand right click
     * fall through to the block and open the menu: Create's {@code LinkHandler} asks
     * {@code LinkBehaviour#testHit} first and does nothing when it says no.
     */
    public static Pair<ValueBoxTransform, ValueBoxTransform> frequencySlots() {
        return Pair.of(
                new TrackSlot(-PAD_OFFSET, 0.0, PAD_TOP, PAD_SCALE, true, PAD_FONT_SCALE, false),
                new TrackSlot(PAD_OFFSET, 0.0, PAD_TOP, PAD_SCALE, true, PAD_FONT_SCALE, false));
    }

    /**
     * The full-scale slot: now inert, like the two frequency pads.
     *
     * <p>It used to be the copper dial standing in the four-foot behind the pads. The dial is gone --
     * a third fitting in the middle of the track, made of a different metal from anything beside it,
     * read as debris rather than as a control -- and the full scale is set by the slider in the
     * frequency editor.
     *
     * <p>The transform still has to exist because {@code ScrollValueBehaviour} takes one in its
     * constructor and uses it for the goggles readout and the settings board. It draws nothing and
     * refuses every click, which is what lets an empty-hand right click fall through to the block
     * and open the menu.
     */
    public static ValueBoxTransform range() {
        return new TrackSlot(0.0, 0.0, 0.0, PAD_SCALE, false, PAD_FONT_SCALE, false);
    }

    /**
     * The surface a slot is laid on, taken from the block rather than from the block entity.
     *
     * <p>It has to come from the state: {@code addBehaviours} runs inside the block entity's
     * {@code super(...)} call, before its own constructor body assigns the sensor kind, so a
     * transform built with the kind baked in would always see "not a weigh track" and lay the
     * pads at ballast height — a block and a quarter below the platform they are drawn on, which
     * buries both the pads and whatever is clicked into them.
     */
    private static double surfaceOf(BlockState state) {
        return state.getBlock() instanceof SensorTrackBlock sensor && sensor.kind() == SensorKind.WEIGH
                ? PLATFORM
                : BALLAST;
    }

    /**
     * True when the track runs along x, so the pads have to lie along z instead.
     *
     * <p>{@code ND} is included with {@code XO} because it is the x_ortho model turned 45 degrees:
     * its laterals still run along z, and the generator swaps that model's panel for the same
     * reason. {@code PD} comes from z_ortho and therefore keeps the unswapped layout.
     */
    static boolean runsAlongX(BlockState state) {
        if (!(state.getBlock() instanceof TrackBlock)) {
            return false;
        }
        TrackShape shape = state.getValue(TrackBlock.SHAPE);
        return shape == TrackShape.XO || shape == TrackShape.ND;
    }

    private TrackLinkSlots() {
    }

    /** One value box at a fixed point inside the block, with its own hit circle. */
    private static final class TrackSlot extends ValueBoxTransform {
        private final double dx;
        private final double dz;
        private final double rise;
        private final boolean followsPlatform;
        private final float fontScale;
        /**
         * Whether this slot is drawn and clicked in the world.
         *
         * <p>{@code false} leaves the transform in place but inert: {@link #shouldRender} keeps it
         * out of the render pass, {@link #testHit} refuses every click. The transform still has to
         * exist because {@code LinkBehaviour} builds its {@code FrequencySlot}s from it, and those
         * slots are where the frequencies actually live.
         */
        private final boolean interactive;

        /**
         * @param dx             offset from the block centre line, along x
         * @param dz             offset from the block centre line, along z
         * @param rise           height above the surface the slot is laid on
         * @param followsPlatform whether this slot sits on the track scale's raised platform
         * @param fontScale      size the in-world readout is drawn at; see {@link #PAD_FONT_SCALE}
         * @param interactive    whether it is drawn and clickable; see {@link #interactive}
         */
        private TrackSlot(double dx, double dz, double rise, float scale, boolean followsPlatform,
                          float fontScale, boolean interactive) {
            this.dx = dx;
            this.dz = dz;
            this.rise = rise;
            this.followsPlatform = followsPlatform;
            this.fontScale = fontScale;
            this.interactive = interactive;
            // Assign the inherited field, do not shadow it: ValueBoxTransform does its own
            // `protected float scale = getScale()` during construction, so an override reading a
            // subclass field would hand it 0 and every item drawn at this slot would be scaled to
            // nothing (which is exactly how the items "disappeared" once).
            this.scale = scale;
        }

        /**
         * The one switch that removes a slot entirely.
         *
         * <p>{@code ValueBox#render} asks this before it draws the outline, and then the item and
         * the label are drawn inside the same block, so returning false removes all three. Doing
         * it here rather than by scaling to zero keeps the pose matrix invertible -- a zero scale
         * would leave {@code ValueBoxRenderer} projecting items through a degenerate matrix.
         */
        @Override
        public boolean shouldRender(LevelAccessor level, BlockPos pos, BlockState state) {
            return interactive;
        }

        @Override
        public float getFontScale() {
            return fontScale;
        }

        /**
         * Where the slot is <b>reported to the hit test</b>: on the top face of the block's
         * selection shape, not on the fitting.
         *
         * <p>This is the one non-obvious thing in this class. A track's selection shape is
         * {@code TrackVoxelShapes.orthogonal()} — a plate from y 0 to 4/16 — so every click from
         * above samples y = 0.25 and nothing else: the fittings are drawn at 0.16 on the sleeper
         * plane, <i>inside</i> that plate, where the cursor can never land. Testing the click
         * against the drawn position therefore compares a point at 0.25 with one at 0.162, and the
         * horizontal error that introduces grows as the view flattens — 0.09 of a block at 45
         * degrees, 0.15 at 30, against a 0.10 hit radius. The slots worked only when looked at
         * from almost straight above; from anywhere a player actually stands they were dead.
         *
         * <p>Reporting the click plane instead makes the comparison exact at every angle, because
         * x and z are the same on both planes. {@link #transform} then draws the box back down on
         * the fitting. Create's own top-face slots never need this: they sit on a block whose face
         * the cursor does reach, which is why {@code RedstoneLinkFrequencySlot} can use a plain
         * three-dimensional test at 3.01/16.
         */
        @Override
        public Vec3 getLocalOffset(LevelAccessor level, BlockPos pos, BlockState state) {
            return point(state, TOP_FACE);
        }

        /**
         * Draw at the fitting, test at the click plane — this is the drawing half.
         *
         * <p>{@code ValueBoxTransform.transform} translates to {@link #getLocalOffset} and then
         * rotates; overriding it lets the two heights differ without a second transform. The
         * translate-rotate-scale order is the parent's, unchanged: the box, the item in it and its
         * label all end up on the pad.
         */
        @Override
        public void transform(LevelAccessor level, BlockPos pos, BlockState state, PoseStack ms) {
            double surface = followsPlatform ? surfaceOf(state) : BALLAST;
            Vec3 at = point(state, surface + rise + ITEM_LIFT);
            ms.translate(at.x, at.y, at.z);
            rotate(level, pos, state, ms);
            ms.scale(scale, scale, scale);
        }

        /** The slot's x/z inside the block, at a given height, mirrored for the east-west shapes. */
        private Vec3 point(BlockState state, double y) {
            double x = 0.5 + dx;
            double z = 0.5 + dz;
            return runsAlongX(state) ? new Vec3(z, y, x) : new Vec3(x, y, z);
        }

        @Override
        public void rotate(LevelAccessor level, BlockPos pos, BlockState state, PoseStack ms) {
            // Lay the box, the item in it and its label flat on the pad. A half turn about y puts
            // the local +z face against -z, and the quarter turn about x then tips it up to face
            // the sky -- the same order ValueBoxTransform.Sided uses for a side-facing transform,
            // and the redstone link's own face-up branch.
            ms.mulPose(Axis.YP.rotationDegrees(180));
            ms.mulPose(Axis.XP.rotationDegrees(90));
            if (runsAlongX(state)) {
                // Roll about the normal so the label still reads along the track: the pads are
                // along z here, and text advancing along x would run across them.
                ms.mulPose(Axis.ZP.rotationDegrees(90));
            }
        }

        /**
         * Hits on the top face of the block, inside this pad.
         *
         * <p>Because {@link #getLocalOffset} reports the click plane, this is now a plain planar
         * test: x and z are directly comparable, and the radius only has to separate the pads from
         * each other and from the ballast. The y term separates "aimed from above" from "aimed at
         * the side of the ballast", where the pads cannot be seen at all.
         *
         * <p>{@code hit} arrives already relative to the block origin (both callers subtract the
         * position first), so it is compared with the offset directly.
         */
        @Override
        public boolean testHit(LevelAccessor level, BlockPos pos, BlockState state, Vec3 hit) {
            if (!interactive || hit.y < TOP_FACE) {
                return false;
            }
            Vec3 off = getLocalOffset(level, pos, state);
            double ddx = hit.x - off.x;
            double ddz = hit.z - off.z;
            return ddx * ddx + ddz * ddz < HIT_RADIUS * HIT_RADIUS;
        }
    }
}
