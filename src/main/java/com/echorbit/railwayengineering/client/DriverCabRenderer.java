package com.echorbit.railwayengineering.client;

import com.echorbit.railwayengineering.CreateRailwayEngineering;
import com.echorbit.railwayengineering.block.DriverCabBlock;
import com.echorbit.railwayengineering.blockentity.DriverCabBlockEntity;
import com.echorbit.railwayengineering.logic.CabPanel;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import java.util.Map;
import java.util.WeakHashMap;
import net.minecraft.client.renderer.LightTexture;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.renderer.blockentity.BlockEntityRenderer;
import net.minecraft.core.Direction;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.util.Mth;
import net.minecraft.world.level.block.state.BlockState;

/**
 * Draws the console's moving parts: the throttle knob in its slot, the two levers, the switch lamps
 * and the two front lamps.
 *
 * <p><b>Why these are not in the model.</b> A block model cannot say "this knob is a third of the way
 * along that slot" without a blockstate variant per position, and the throttle is continuous - there
 * would be forty variants, times four facings, and moving it would mean {@code setBlock}, which in a
 * Sable sub-level reaches the parent world rather than the car. So the parts that move are drawn here
 * from the block entity's own numbers, and the model carries only what does not move: the cabinets,
 * the desk, the slot, the brackets and the switch caps.
 *
 * <p><b>Interpolation.</b> A handle moved by a click changes in one tick, and a lever that teleports
 * reads as a texture swap rather than as a mechanism. Each part eases towards its target over a few
 * frames, in a map keyed by the block entity and collected with it - so a hundred consoles cost a
 * hundred small arrays, and none of them outlive the block.
 *
 * <p><b>The whole thing is drawn in model space and rotated once.</b> Model units divided by sixteen,
 * rotated by the block's facing exactly as the blockstate rotates the model, so a drawn lever sits on
 * a modelled bracket on all four facings. Doing the arithmetic per part instead is how a lever ends
 * up standing beside its base on one facing and not the others.
 */
public class DriverCabRenderer implements BlockEntityRenderer<DriverCabBlockEntity> {

    private static final ResourceLocation BRASS = ResourceLocation.fromNamespaceAndPath(
            CreateRailwayEngineering.MODID, "textures/block/cab_brass_light.png");
    private static final ResourceLocation KNOB = ResourceLocation.fromNamespaceAndPath(
            CreateRailwayEngineering.MODID, "textures/block/cab_knob.png");
    private static final ResourceLocation BLACK = ResourceLocation.fromNamespaceAndPath(
            CreateRailwayEngineering.MODID, "textures/block/cab_knob_black.png");
    private static final ResourceLocation STEEL = ResourceLocation.fromNamespaceAndPath(
            CreateRailwayEngineering.MODID, "textures/block/retarder_cap_steel.png");
    private static final ResourceLocation LAMP = ResourceLocation.fromNamespaceAndPath(
            CreateRailwayEngineering.MODID, "textures/block/cab_lamp.png");

    /** Eased handle positions, per console: [knob z, reverser angle, brake angle]. */
    private static final Map<DriverCabBlockEntity, float[]> EASE = new WeakHashMap<>();

    /** How much of the remaining distance is closed per frame. */
    private static final float EASE_RATE = 0.35f;

    /** Lever cross-section, model units. */
    private static final float STEM = 0.34f;
    private static final float STEM_TOP = 2.05f;
    private static final float KNOB_HALF = 0.72f;

    public DriverCabRenderer() {
    }

    @Override
    public void render(DriverCabBlockEntity be, float partialTick, PoseStack pose,
                       MultiBufferSource buffer, int packedLight, int packedOverlay) {
        BlockState state = be.getBlockState();
        if (!(state.getBlock() instanceof DriverCabBlock)) {
            return;
        }
        float[] eased = EASE.computeIfAbsent(be, key -> new float[]{
                CabPanel.throttleAngle(be.power()),
                CabPanel.reverserAngle(be.reverser()),
                CabPanel.brakeAngle(be.brake()),
                speedFraction(be),
                (float) be.brake()});
        eased[0] = Mth.lerp(EASE_RATE, eased[0], CabPanel.throttleAngle(be.power()));
        eased[1] = Mth.lerp(EASE_RATE, eased[1], CabPanel.reverserAngle(be.reverser()));
        eased[2] = Mth.lerp(EASE_RATE, eased[2], CabPanel.brakeAngle(be.brake()));
        eased[3] = Mth.lerp(EASE_RATE, eased[3], speedFraction(be));
        eased[4] = Mth.lerp(EASE_RATE, eased[4], (float) be.brake());

        pose.pushPose();
        // Block space to model space: the blockstate's own y rotation, about the block centre.
        pose.translate(0.5, 0, 0.5);
        pose.mulPose(com.mojang.math.Axis.YP.rotationDegrees(-facingAngle(state)));
        pose.translate(-0.5, 0, -0.5);

        // **One live consumer at a time.** BufferSource.getBuffer ends the batch it handed out
        // before it starts the next one, so a consumer kept across a second getBuffer is dead and
        // writing to it throws "Not building!" on the first vertex. The parts are therefore drawn
        // texture by texture: each pass takes its own buffer, finishes with it, and only then asks
        // for the next. Grouping by texture costs nothing here - these are a few dozen quads.
        VertexConsumer steel = buffer.getBuffer(RenderType.entityCutoutNoCull(STEEL));

        // -- steel: all three lever arms ---------------------------------------------------------
        leverStem(pose, steel, CabPanel.THROTTLE_X, CabPanel.THROTTLE_Y, CabPanel.THROTTLE_Z,
                eased[0], packedLight);
        leverStem(pose, steel, CabPanel.REVERSER_X, CabPanel.REVERSER_Y, CabPanel.REVERSER_Z,
                eased[1], packedLight);
        leverStem(pose, steel, CabPanel.BRAKE_X, CabPanel.BRAKE_Y, CabPanel.BRAKE_Z,
                eased[2], packedLight);

        // -- brass: the throttle grip. Machined brass, because this is the handle the driver's hand
        // rests on and it is the one control on the desk that is not black.
        VertexConsumer brass = buffer.getBuffer(RenderType.entityCutoutNoCull(BRASS));
        leverGrip(pose, brass, CabPanel.THROTTLE_X, CabPanel.THROTTLE_Y, CabPanel.THROTTLE_Z,
                eased[0], packedLight);

        // -- grips: the reverser's plain black, the brake's red-banded ---------------------------------
        VertexConsumer black = buffer.getBuffer(RenderType.entityCutoutNoCull(BLACK));
        leverGrip(pose, black, CabPanel.REVERSER_X, CabPanel.REVERSER_Y, CabPanel.REVERSER_Z,
                eased[1], packedLight);
        VertexConsumer knob = buffer.getBuffer(RenderType.entityCutoutNoCull(KNOB));
        leverGrip(pose, knob, CabPanel.BRAKE_X, CabPanel.BRAKE_Y, CabPanel.BRAKE_Z,
                eased[2], packedLight);

        // -- switch lamps: one pilot per cap ------------------------------------------------
        VertexConsumer glow = buffer.getBuffer(RenderType.entityCutoutNoCull(LAMP));
        for (int i = 0; i < CabPanel.SWITCHES; i++) {
            boolean on = be.switchOn(i);
            float x0 = CabPanel.SWITCH_X[i] + 0.25f;
            float x1 = CabPanel.SWITCH_X[i] + 0.75f;
            float z0 = CabPanel.SWITCH_Z[i] + 0.78f;
            float z1 = CabPanel.SWITCH_Z[i] + 0.98f;
            int light = on ? LightTexture.FULL_BRIGHT : packedLight;
            if (on) {
                quad(pose, glow, Face.UP, x0, CabPanel.SWITCH_Y1 + 0.02f, z0, x1,
                        CabPanel.SWITCH_Y1 + 0.02f, z1, 0.55f, 0.95f, 0.45f, light);
            } else {
                quad(pose, glow, Face.UP, x0, CabPanel.SWITCH_Y1 + 0.02f, z0, x1,
                        CabPanel.SWITCH_Y1 + 0.02f, z1, 0.16f, 0.18f, 0.16f, light);
            }
        }

        // -- engine lamps: one pilot per key, and the colour is what it does ------------------
        // Green run, amber idle, red stop, because the three keys are read at a glance from the
        // driver's seat and a single white lamp on the latched key would not say which one it was.
        for (int i = 0; i < CabPanel.ENGINE_KEYS && be.hasEngineKeys(); i++) {
            boolean lit = be.engineKey() == i;
            float x0 = CabPanel.ENGINE_X[i] + 0.28f;
            float x1 = CabPanel.ENGINE_X[i] + 0.72f;
            float z0 = CabPanel.ENGINE_Z + 0.78f;
            float z1 = CabPanel.ENGINE_Z + 0.98f;
            float r = i == CabPanel.ENGINE_RUN ? 0.45f : i == CabPanel.ENGINE_IDLE ? 0.95f : 0.80f;
            float g = i == CabPanel.ENGINE_RUN ? 0.92f : i == CabPanel.ENGINE_IDLE ? 0.78f : 0.20f;
            float b = i == CabPanel.ENGINE_RUN ? 0.45f : i == CabPanel.ENGINE_IDLE ? 0.28f : 0.16f;
            int light = lit ? LightTexture.FULL_BRIGHT : packedLight;
            if (lit) {
                quad(pose, glow, Face.UP, x0, CabPanel.ENGINE_Y1 + 0.02f, z0, x1,
                        CabPanel.ENGINE_Y1 + 0.02f, z1, r, g, b, light);
            } else {
                quad(pose, glow, Face.UP, x0, CabPanel.ENGINE_Y1 + 0.02f, z0, x1,
                        CabPanel.ENGINE_Y1 + 0.02f, z1, 0.16f, 0.18f, 0.16f, light);
            }
        }

        // -- instruments: two needles, the digital repeater, the load bar, the telltales --------
        instruments(pose, glow, be, eased, packedLight);
        pose.popPose();
    }

    // ---------------------------------------------------------------- instruments

    /** Speed as a fraction of the dial's printed full scale; zero when there is no reading. */
    private static float speedFraction(DriverCabBlockEntity be) {
        double mps = be.actualMps();
        if (Double.isNaN(mps)) {
            return 0f;
        }
        return (float) Mth.clamp(Math.abs(mps) / CabPanel.SPEED_FULL_MPS, 0.0, 1.0);
    }

    /**
     * The instrument cluster.
     *
     * <p>Everything here is drawn on the lamp mask and tinted per vertex, the same way the telltales
     * of a real desk are one lamp behind a coloured window: one texture, any colour, no texture per
     * reading.
     */
    private void instruments(PoseStack pose, VertexConsumer vc, DriverCabBlockEntity be,
                             float[] eased, int packedLight) {
        // Speedometer, red; brake gauge, white. The needles are eased like the handles, because a
        // needle that jumps reads as a glitch rather than as a measurement.
        needle(pose, vc, CabPanel.DIAL_L_X, eased[3], 0.88f, 0.22f, 0.16f);
        needle(pose, vc, CabPanel.DIAL_R_X, eased[4], 0.94f, 0.93f, 0.86f);

        digits(pose, vc, be.actualMps(), packedLight);
        loadBar(pose, vc, (float) be.power(), packedLight);

        // Telltales: lead engine, brake holding, traction asked for.
        telltale(pose, vc, 0, be.shownLead(), 0.38f, 0.62f, 0.96f, packedLight);
        telltale(pose, vc, 1, be.brake() > 0.005, 0.96f, 0.62f, 0.16f, packedLight);
        telltale(pose, vc, 2, be.power() > 0.005 && be.reverser() != 0, 0.42f, 0.92f, 0.46f,
                packedLight);
    }

    /**
     * One needle, swung about the dial's hub.
     *
     * <p>The rotation is about the hub rather than about the block, so the pivot is moved to first -
     * the same three lines the levers use, on the other axis: a lever swings about {@code x}, a
     * needle about {@code z}, because the dial faces the driver.
     */
    private void needle(PoseStack pose, VertexConsumer vc, float cx, float fraction,
                        float r, float g, float b) {
        float angle = CabPanel.needleAngle(fraction);
        pose.pushPose();
        pose.translate(cx / 16f, CabPanel.DIAL_Y / 16f, 0f);
        pose.mulPose(com.mojang.math.Axis.ZP.rotationDegrees(angle));
        pose.translate(-cx / 16f, -CabPanel.DIAL_Y / 16f, 0f);
        // Tinted, because the two needles are told apart by colour and by nothing else: at dial
        // size the shapes are identical, and an untinted needle is whatever colour the lamp mask
        // happens to be - which made the speedometer's red and the brake gauge's white one grey.
        cube(pose, vc, cx - 0.08f, CabPanel.DIAL_Y - 0.5f, CabPanel.DIAL_Z - 0.05f,
                cx + 0.08f, CabPanel.DIAL_Y + CabPanel.NEEDLE_R, CabPanel.DIAL_Z,
                r, g, b, LightTexture.FULL_BRIGHT);
        pose.popPose();
        // The hub, over the needle's tail: without it the needle reads as a floating stick.
        cube(pose, vc, cx - 0.2f, CabPanel.DIAL_Y - 0.2f, CabPanel.DIAL_Z - 0.07f,
                cx + 0.2f, CabPanel.DIAL_Y + 0.2f, CabPanel.DIAL_Z, LightTexture.FULL_BRIGHT);
    }

    /** Segment bit for each stroke of a seven-segment digit. */
    private static final int SEG_A = 1;
    private static final int SEG_B = 1 << 1;
    private static final int SEG_C = 1 << 2;
    private static final int SEG_D = 1 << 3;
    private static final int SEG_E = 1 << 4;
    private static final int SEG_F = 1 << 5;
    private static final int SEG_G = 1 << 6;

    /** Which strokes each digit lights. */
    private static final int[] DIGITS = {
            SEG_A | SEG_B | SEG_C | SEG_D | SEG_E | SEG_F,                   // 0
            SEG_B | SEG_C,                                                   // 1
            SEG_A | SEG_B | SEG_G | SEG_E | SEG_D,                           // 2
            SEG_A | SEG_B | SEG_G | SEG_C | SEG_D,                           // 3
            SEG_F | SEG_G | SEG_B | SEG_C,                                   // 4
            SEG_A | SEG_F | SEG_G | SEG_C | SEG_D,                           // 5
            SEG_A | SEG_F | SEG_G | SEG_E | SEG_C | SEG_D,                   // 6
            SEG_A | SEG_B | SEG_C,                                           // 7
            SEG_A | SEG_B | SEG_C | SEG_D | SEG_E | SEG_F | SEG_G,            // 8
            SEG_A | SEG_B | SEG_C | SEG_D | SEG_F | SEG_G};                  // 9

    /**
     * Three-digit speed repeater, in kilometres per hour.
     *
     * <p>Ghost segments are drawn unlit underneath, which is what makes a seven-segment display
     * readable at a glance from an angle: the eye finds the digit's frame even when the lit strokes
     * are foreshortened. With no reading at all - a console with no gearbox - it shows a dash
     * rather than a zero, because a zero is a speed and "we do not know" is not.
     *
     * <p><b>The panel is on the north face</b>, so the driver looks at it from -Z, and on that face
     * +X runs to his <i>left</i>. Laying the digits out along increasing X puts the hundreds in his
     * rightmost column and mirrors every stroke: 13 came out as "Ɛ1". The layout therefore starts at
     * the high-X end and walks down, and {@link #segments} mirrors the glyph inside its own box.
     */
    private void digits(PoseStack pose, VertexConsumer vc, double mps, int packedLight) {
        boolean known = !Double.isNaN(mps);
        // Blocks per second to km/h: a block is a metre, so this is the only conversion there is.
        // The dial beside it is still blocks per second, but a repeater in front of a driver is read
        // the way a speedometer is, and a driver reads km/h.
        int value = known ? Math.max(0, Math.min(999, (int) Math.round(Math.abs(mps) * 3.6))) : 0;
        // Screen-left edge of the leftmost digit, in model units.
        float x = CabPanel.DIGIT_X0 + CabPanel.DIGIT_PITCH * 2f + CabPanel.DIGIT_W;
        for (int i = 0; i < 3; i++) {
            int place = i == 0 ? 100 : (i == 1 ? 10 : 1);
            int digit = (value / place) % 10;
            int lit;
            if (!known) {
                lit = SEG_G;                       // a dash: no reading
            } else if (i < 2 && value / place == 0) {
                lit = 0;                           // blank a leading zero
            } else {
                lit = DIGITS[digit];
            }
            segments(pose, vc, x, lit, packedLight);
            x -= CabPanel.DIGIT_PITCH;
        }
    }

    /**
     * One digit, given the model X of its <b>screen-left</b> edge.
     *
     * <p>Strokes are authored in screen coordinates {@code u}, measured rightwards from that edge;
     * model X runs the other way, so every stroke is emitted at {@code leftX - u}.
     */
    private void segments(PoseStack pose, VertexConsumer vc, float leftX, int lit, int packedLight) {
        float y0 = CabPanel.DIGIT_Y0;
        float w = CabPanel.DIGIT_W;
        float h = CabPanel.DIGIT_H;
        float t = CabPanel.DIGIT_T;
        float y1 = y0 + h;
        float mid = y0 + h / 2f;
        float half = t / 2f;
        float left = leftX;
        float right = leftX - w;
        // a top, b top-right, c bottom-right, d bottom, e bottom-left, f top-left, g middle
        stroke(pose, vc, SEG_A, lit, right + t, y1 - t, left - t, y1, packedLight);
        stroke(pose, vc, SEG_B, lit, right, mid + half, right + t, y1 - t, packedLight);
        stroke(pose, vc, SEG_C, lit, right, y0 + t, right + t, mid - half, packedLight);
        stroke(pose, vc, SEG_D, lit, right + t, y0, left - t, y0 + t, packedLight);
        stroke(pose, vc, SEG_E, lit, left - t, y0 + t, left, mid - half, packedLight);
        stroke(pose, vc, SEG_F, lit, left - t, mid + half, left, y1 - t, packedLight);
        stroke(pose, vc, SEG_G, lit, right + t, mid - half, left - t, mid + half, packedLight);
    }

    private void stroke(PoseStack pose, VertexConsumer vc, int segment, int lit,
                        float x0, float y0, float x1, float y1, int packedLight) {
        boolean on = (lit & segment) != 0;
        float g = on ? 0.95f : 0.12f;
        float r = on ? 0.36f : 0.07f;
        float b = on ? 0.52f : 0.09f;
        quad(pose, vc, Face.NORTH, Math.min(x0, x1), Math.min(y0, y1), CabPanel.SCREEN_Z,
                Math.max(x0, x1), Math.max(y0, y1), CabPanel.SCREEN_Z,
                r, g, b, on ? LightTexture.FULL_BRIGHT : packedLight);
    }

    /**
     * The load bar: how much of the throttle's travel is being asked for.
     *
     * <p>Ten segments because the throttle's coarse mode has nine notches - the bar and the handle
     * then agree, and a driver on the notched setting can read his notch off the bar. The top two
     * go red, which is the only warning a load meter gives before something is over its rating.
     */
    private void loadBar(PoseStack pose, VertexConsumer vc, float power, int packedLight) {
        int lit = Math.round(Mth.clamp(power, 0f, 1f) * CabPanel.BAR_SEGMENTS);
        float gap = 0.04f;
        float segW = (CabPanel.BAR_W - gap * (CabPanel.BAR_SEGMENTS - 1)) / CabPanel.BAR_SEGMENTS;
        float y0 = CabPanel.BAR_Y0;
        float y1 = y0 + CabPanel.BAR_H;
        for (int i = 0; i < CabPanel.BAR_SEGMENTS; i++) {
            // i = 0 is the screen-left segment, and on this face model X runs the other way, so the
            // bar is walked from the high-X end down: it fills left to right as the driver sees it.
            float x1 = CabPanel.BAR_X0 + CabPanel.BAR_W - i * (segW + gap);
            float x0 = x1 - segW;
            boolean on = i < lit;
            float r;
            float g;
            float b;
            if (!on) {
                r = 0.07f; g = 0.10f; b = 0.09f;
            } else if (i >= CabPanel.BAR_SEGMENTS - 2) {
                r = 0.92f; g = 0.26f; b = 0.18f;
            } else {
                r = 0.35f; g = 0.90f; b = 0.48f;
            }
            quad(pose, vc, Face.NORTH, x0, y0, CabPanel.SCREEN_Z, x0 + segW, y1,
                    CabPanel.SCREEN_Z, r, g, b, on ? LightTexture.FULL_BRIGHT : packedLight);
        }
    }

    /** One telltale: lit bright in its colour, or a dark window when it is out. */
    private void telltale(PoseStack pose, VertexConsumer vc, int index, boolean on,
                          float r, float g, float b, int packedLight) {
        float x0 = CabPanel.TELL_X[index];
        float x1 = x0 + CabPanel.TELL_W;
        quad(pose, vc, Face.NORTH, x0, CabPanel.TELL_Y0, CabPanel.TELL_Z,
                x1, CabPanel.TELL_Y1, CabPanel.TELL_Z,
                on ? r : r * 0.22f, on ? g : g * 0.22f, on ? b : b * 0.22f,
                on ? LightTexture.FULL_BRIGHT : packedLight);
    }

    /**
     * The stem of a lever, from its bracket up to the grip.
     *
     * <p>Stem and grip are drawn separately because they are different textures, and the buffer for
     * one cannot be held while the other is taken. Each does its own push and pop around the same
     * pivot, so the two halves still swing together.
     */
    private void leverStem(PoseStack pose, VertexConsumer vc,
                           float px, float py, float pz, float angle, int light) {
        pose.pushPose();
        pivot(pose, px, py, pz, angle);
        cube(pose, vc, px - STEM, py, pz - STEM, px + STEM, py + STEM_TOP, pz + STEM, light);
        pose.popPose();
    }

    /** The grip on top of a lever. */
    private void leverGrip(PoseStack pose, VertexConsumer vc,
                           float px, float py, float pz, float angle, int light) {
        pose.pushPose();
        pivot(pose, px, py, pz, angle);
        cube(pose, vc, px - KNOB_HALF, py + STEM_TOP, pz - KNOB_HALF,
                px + KNOB_HALF, py + STEM_TOP + 1.05f, pz + KNOB_HALF, light);
        pose.popPose();
    }

    /** Rotate about the lever's bracket, in model units. */
    private static void pivot(PoseStack pose, float px, float py, float pz, float angle) {
        pose.translate(px / 16f, py / 16f, pz / 16f);
        pose.mulPose(com.mojang.math.Axis.XP.rotationDegrees(angle));
        pose.translate(-px / 16f, -py / 16f, -pz / 16f);
    }

    /** One lamp plate on the panel face, drawn a hair proud of it. */
    private void lamp(PoseStack pose, VertexConsumer vc, float x0, float y0, float x1, float y1,
                      float r, float g, float b) {
        // The housings are modelled at z 12.70..12.88, so the glass sits just in front of the
        // housing's own north face - not on the panel's, which the housing stands proud of.
        quad(pose, vc, Face.NORTH, x0, y0, 12.68f, x1, y1, 12.68f, r, g, b,
                LightTexture.FULL_BRIGHT);
    }

    /** Model yaw for a facing, matching the blockstate's own rotation. */
    private static float facingAngle(BlockState state) {
        Direction facing = state.getValue(DriverCabBlock.FACING);
        return switch (facing) {
            case EAST -> 90f;
            case SOUTH -> 180f;
            case WEST -> 270f;
            default -> 0f;
        };
    }

    // ---------------------------------------------------------------- geometry

    private enum Face { NORTH, SOUTH, EAST, WEST, UP, DOWN }

    /**
     * One axis-aligned box, textured with a window the size of each of its faces.
     *
     * <p>Six faces, each with UVs scaled to its own extents, which is the same rule the model files
     * follow and the reason a lever does not come out with its steel smeared. Coordinates are model
     * units; nothing here divides by sixteen until the vertex is emitted.
     */
    private static void cube(PoseStack pose, VertexConsumer vc,
                             float x0, float y0, float z0, float x1, float y1, float z1, int light) {
        float dx = x1 - x0;
        float dy = y1 - y0;
        float dz = z1 - z0;
        quadUv(pose, vc, Face.NORTH, x0, y0, z0, x1, y1, z0, dx, dy, light);
        quadUv(pose, vc, Face.SOUTH, x0, y0, z1, x1, y1, z1, dx, dy, light);
        quadUv(pose, vc, Face.WEST, x0, y0, z0, x0, y1, z1, dz, dy, light);
        quadUv(pose, vc, Face.EAST, x1, y0, z0, x1, y1, z1, dz, dy, light);
        quadUv(pose, vc, Face.UP, x0, y1, z0, x1, y1, z1, dx, dz, light);
        quadUv(pose, vc, Face.DOWN, x0, y0, z0, x1, y0, z1, dx, dz, light);
    }

    /** The same box, tinted: a lamp behind a coloured window rather than a white one. */
    private static void cube(PoseStack pose, VertexConsumer vc,
                             float x0, float y0, float z0, float x1, float y1, float z1,
                             float r, float g, float b, int light) {
        float dx = x1 - x0;
        float dy = y1 - y0;
        float dz = z1 - z0;
        quadUv(pose, vc, Face.NORTH, x0, y0, z0, x1, y1, z0, dx, dy, r, g, b, light);
        quadUv(pose, vc, Face.SOUTH, x0, y0, z1, x1, y1, z1, dx, dy, r, g, b, light);
        quadUv(pose, vc, Face.WEST, x0, y0, z0, x0, y1, z1, dz, dy, r, g, b, light);
        quadUv(pose, vc, Face.EAST, x1, y0, z0, x1, y1, z1, dz, dy, r, g, b, light);
        quadUv(pose, vc, Face.UP, x0, y1, z0, x1, y1, z1, dx, dz, r, g, b, light);
        quadUv(pose, vc, Face.DOWN, x0, y0, z0, x1, y0, z1, dx, dz, r, g, b, light);
    }

    /** A face spanning {@code (a0,b0)} to {@code (a1,b1)} on the plane of {@code face}. */
    private static void quadUv(PoseStack pose, VertexConsumer vc, Face face,
                               float x0, float y0, float z0, float x1, float y1, float z1,
                               float u, float v, int light) {
        quadUv(pose, vc, face, x0, y0, z0, x1, y1, z1, u, v, 1f, 1f, 1f, light);
    }

    private static void quadUv(PoseStack pose, VertexConsumer vc, Face face,
                               float x0, float y0, float z0, float x1, float y1, float z1,
                               float u, float v, float r, float g, float b, int light) {
        quad(pose, vc, face, x0, y0, z0, x1, y1, z1, r, g, b, light, u / 16f, v / 16f);
    }

    private static void quad(PoseStack pose, VertexConsumer vc, Face face,
                             float x0, float y0, float z0, float x1, float y1, float z1,
                             float r, float g, float b, int light) {
        quad(pose, vc, face, x0, y0, z0, x1, y1, z1, r, g, b, light, 1f, 1f);
    }

    /**
     * One quad, with the winding and the normal of its face.
     *
     * <p>Built from the face rather than from four corners in a fixed order: a cube whose north and
     * south faces disagree about which way is up is the classic way to get a black face on a lit
     * machine, and the normal is the whole reason the face is visible at all.
     */
    private static void quad(PoseStack pose, VertexConsumer vc, Face face,
                             float x0, float y0, float z0, float x1, float y1, float z1,
                             float r, float g, float b, int light,
                             float uMax, float vMax) {
        float ax;
        float ay;
        float az;
        float bx;
        float by;
        float bz;
        switch (face) {
            case NORTH -> {
                ax = x0; ay = y0; az = z0;
                bx = x1; by = y1; bz = z0;
            }
            case SOUTH -> {
                ax = x0; ay = y0; az = z1;
                bx = x1; by = y1; bz = z1;
            }
            case WEST -> {
                ax = x0; ay = y0; az = z0;
                bx = x0; by = y1; bz = z1;
            }
            case EAST -> {
                ax = x1; ay = y0; az = z0;
                bx = x1; by = y1; bz = z1;
            }
            case UP -> {
                ax = x0; ay = y1; az = z0;
                bx = x1; by = y1; bz = z1;
            }
            default -> {
                ax = x0; ay = y0; az = z0;
                bx = x1; by = y0; bz = z1;
            }
        }
        // Corners in the order the UVs run: top-left, top-right, bottom-right, bottom-left, as the
        // face is seen from outside. Derived from the face so every face winds the same way.
        float[] p = corners(face, ax, ay, az, bx, by, bz);
        float nx = switch (face) {
            case NORTH -> 0; case SOUTH -> 0; case EAST -> 1; case WEST -> -1; default -> 0;
        };
        float ny = face == Face.UP ? 1 : (face == Face.DOWN ? -1 : 0);
        float nz = face == Face.NORTH ? -1 : (face == Face.SOUTH ? 1 : 0);

        for (int i = 0; i < 4; i++) {
            float vx = p[i * 3];
            float vy = p[i * 3 + 1];
            float vz = p[i * 3 + 2];
            float u = (i == 1 || i == 2) ? uMax : 0f;
            float v = (i >= 2) ? vMax : 0f;
            vc.addVertex(pose.last(), vx / 16f, vy / 16f, vz / 16f)
                    .setColor(r, g, b, 1f)
                    .setUv(u, v)
                    .setOverlay(net.minecraft.client.renderer.texture.OverlayTexture.NO_OVERLAY)
                    .setLight(light)
                    .setNormal(pose.last(), nx, ny, nz);
        }
    }

    /**
     * The four corners of a face, in the order the UVs run: top-left, top-right, bottom-right,
     * bottom-left as the face is seen from outside.
     */
    private static float[] corners(Face face, float ax, float ay, float az,
                                   float bx, float by, float bz) {
        // a = (min a, min y), b = (max a, max y) in the face's own plane.
        return switch (face) {
            case NORTH -> new float[]{ax, by, az, bx, by, az, bx, ay, az, ax, ay, az};
            case SOUTH -> new float[]{bx, by, bz, ax, by, bz, ax, ay, bz, bx, ay, bz};
            case WEST -> new float[]{ax, by, bz, ax, by, az, ax, ay, az, ax, ay, bz};
            case EAST -> new float[]{bx, by, az, bx, by, bz, bx, ay, bz, bx, ay, az};
            case UP -> new float[]{ax, by, az, bx, by, az, bx, by, bz, ax, by, bz};
            default -> new float[]{ax, ay, az, ax, ay, bz, bx, ay, bz, bx, ay, az};
        };
    }
}
