package com.echorbit.railwayengineering.client;

import com.echorbit.railwayengineering.CreateRailwayEngineering;
import com.echorbit.railwayengineering.block.TrainGearboxBlock;
import com.echorbit.railwayengineering.blockentity.TrainGearboxBlockEntity;
import com.echorbit.railwayengineering.logic.GearboxLamp;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import net.minecraft.client.renderer.LightTexture;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.renderer.blockentity.BlockEntityRenderer;
import net.minecraft.client.renderer.texture.OverlayTexture;
import net.minecraft.core.Direction;
import net.minecraft.resources.ResourceLocation;

/**
 * Draws the gearbox's redstone strip: a lit band running along the four sides of the housing, in
 * one of five rhythms.
 *
 * <p><b>Why a renderer and not a block state.</b> A block state would be the obvious home for "which
 * rhythm is this", and it is the wrong one here twice over. A gearbox spends its life inside a Sable
 * sub-level, where {@code level.setBlock} on the block entity's own coordinates does not reach the
 * plot the block actually lives in - it reaches the parent world at the same coordinates, which is
 * somewhere else entirely. And even where it would work, four rhythms evaluated server side would
 * mean a packet every few ticks per gearbox to move two pixels of light. The renderer reads one
 * integer that only changes when the machine's wiring changes, and computes the animation locally,
 * per frame, from the world clock - so the strip is smooth at any frame rate and costs nothing to
 * run.
 *
 * <p><b>Why the geometry ignores the block's rotation.</b> The band is four strips, one per side
 * face, each running between the two end plates - not the full length of the block, see
 * {@link #BAND_START} - and sitting a hair outside the housing. Which four faces those are depends
 * only on the axis, and the strip's position within a face is symmetrical about the centre of that
 * face - so rotating the whole thing to match the blockstate would produce exactly the same picture.
 * Building it from the axis directly is both shorter and immune to the sign convention of model
 * rotations, which is the kind of detail that silently ends up a quarter turn out.
 *
 * <p><b>Position.</b> The strips sit at 7 to 9 sixteenths, which is where the housing texture's band
 * lands once its uv has been turned a quarter turn (see the model generator): the band is two pixels
 * wide and runs the full height of the side, so it reads as the line the force travels along rather
 * than as a collar around the axis.
 */
public class TrainGearboxRenderer implements BlockEntityRenderer<TrainGearboxBlockEntity> {

    private static final ResourceLocation LAMP = ResourceLocation.fromNamespaceAndPath(
            CreateRailwayEngineering.MODID, "textures/block/train_gearbox_lamp.png");

    /** Band edges across the face, in sixteenths. Symmetrical, so a mirrored face is unchanged. */
    private static final float BAND_MIN = 7f / 16f;
    private static final float BAND_MAX = 9f / 16f;

    /**
     * Where the strip starts and stops along the axis, in sixteenths.
     *
     * <p><b>The strip belongs to the housing, not to the end plates.</b> The block is a housing with
     * a plate at each axial end - a one-unit rim standing proud of the side faces (see the model
     * generator: both plates are 0.05..1 and 15..16.05, lifted past the housing so the two do not
     * share a plane). A strip drawn from 0 to 16 therefore runs over both rims and reads as a band
     * that turns the corner onto the plates, which is not what it is: it is the indicator line
     * between them.
     *
     * <p>Stopping at 1 and 15 put the ends exactly where the rims end, and the strip then touched
     * them - the last lit pixel sat on the rim's own edge, so the band still looked welded to the
     * plates rather than set between them. Two sixteenths in leaves a clear dark gap at each end and
     * the lit part reads as a line on the housing face, with the plates unambiguously dark whatever
     * the rhythm.
     *
     * <p>Reported by a player as the strip reaching past the face it belongs to; the geometry was
     * the cause, not the texture - the whole band used to be drawn 0..1 in the axial coordinate.
     */
    private static final float BAND_START = 2f / 16f;
    private static final float BAND_END = 14f / 16f;

    /**
     * How far the band stands off the housing.
     *
     * <p>Small enough not to be visible as a gap, large enough not to z-fight with the face it lies
     * on. Coplanar quads shimmer, and a shimmering lamp is worse than a dark one.
     */
    private static final float SKIN = 0.004f;

    /** Below this the strip is not drawn at all; the housing's own dark band shows instead. */
    private static final float DARK = 0.02f;

    /**
     * The colour of a lit strip: dark red.
     *
     * <p><b>Not the orange-white of a redstone lamp at full power.</b> A gearbox is fitted in a
     * machine room, often in a row of them, and a strip that glares reads as an alarm rather than as
     * an indicator - and the five rhythms stop being readable at that brightness, because everything
     * near white looks the same in a dark room. Holding the peak at 0.62 keeps the band clearly lit
     * while leaving the wall beside it unlit, which is what an indicator should do.
     *
     * <p>The green and blue channels are deliberately low. The lamp texture is a white brightness
     * mask (see the generator), so this tint is the whole colour: a 0.55 green channel - the previous
     * value - turns the band orange, and anything above that turns it yellow.
     */
    private static final float PEAK = 0.62f;
    private static final float GREEN = 0.14f;
    private static final float BLUE = 0.10f;

    public TrainGearboxRenderer() {
    }

    @Override
    public void render(TrainGearboxBlockEntity be, float partialTick, PoseStack pose,
                       MultiBufferSource buffer, int packedLight, int packedOverlay) {
        float brightness = GearboxLamp.brightness(be.lampMode(),
                be.getLevel() == null ? 0L : be.getLevel().getGameTime(), partialTick);
        if (brightness <= DARK) {
            return;
        }

        Direction.Axis axis = be.getBlockState().getValue(TrainGearboxBlock.FACING).getAxis();
        VertexConsumer vc = buffer.getBuffer(RenderType.entityCutoutNoCull(LAMP));

        // A dim red, applied per vertex: the texture is a white brightness mask, so this tint is the
        // whole colour of the strip and the green and blue channels are what keep it red rather than
        // orange.
        float level = PEAK * brightness;
        float r = level;
        float g = GREEN * level;
        float b = BLUE * level;

        for (Direction face : Direction.values()) {
            if (face.getAxis() == axis) {
                // The two axial faces carry the end plates; the band runs between them, not across.
                continue;
            }
            band(vc, pose, face, axis, r, g, b);
        }
    }

    /**
     * One side's strip: the four corners of a rectangle that runs the length of the axis and spans
     * the band, wound in the order the uv window expects.
     */
    private static void band(VertexConsumer vc, PoseStack pose, Direction face, Direction.Axis axis,
                             float r, float g, float b) {
        int n = face.getAxis().ordinal();
        int a = axis.ordinal();
        // The third axis, the one the band's width runs along. Axis ordinals are X, Y, Z, so the
        // three add up to 0 + 1 + 2.
        int o = 3 - n - a;

        float fixed = face.getAxisDirection() == Direction.AxisDirection.POSITIVE ? 1f + SKIN : -SKIN;
        float low = BAND_START;
        float high = BAND_END;

        // u runs along the axis, so the texture's own lengthwise shading follows the strip; v runs
        // across it, where the texture is uniform.
        vertex(vc, pose, face, n, fixed, a, low, o, BAND_MIN, 0f, 0f, r, g, b);
        vertex(vc, pose, face, n, fixed, a, high, o, BAND_MIN, 1f, 0f, r, g, b);
        vertex(vc, pose, face, n, fixed, a, high, o, BAND_MAX, 1f, 1f, r, g, b);
        vertex(vc, pose, face, n, fixed, a, low, o, BAND_MAX, 0f, 1f, r, g, b);
    }

    /**
     * One vertex, complete.
     *
     * <p><b>Every element the format asks for.</b> {@code entityCutoutNoCull} declares
     * position, colour, uv, overlay, light and normal, and {@code BufferBuilder} does not fill in
     * the ones a caller forgets: at {@code endLastVertex} it checks the accumulated flags and dies
     * with {@code Missing elements in vertex: Normal}, which crashes the client the first time the
     * strip lights up rather than the first time it is written. The normal is the face's own, so
     * the band shades as a surface of the housing rather than as an unlit sprite standing in front
     * of it.
     */
    private static void vertex(VertexConsumer vc, PoseStack pose, Direction face,
                               int n, float nValue,
                               int a, float aValue, int o, float oValue,
                               float u, float v, float r, float g, float b) {
        float[] p = new float[3];
        p[n] = nValue;
        p[a] = aValue;
        p[o] = oValue;
        PoseStack.Pose last = pose.last();
        vc.addVertex(last, p[0], p[1], p[2])
                .setColor(r, g, b, 1f)
                .setUv(u, v)
                .setOverlay(OverlayTexture.NO_OVERLAY)
                // Fully lit regardless of the room: the strip is a light, and a light that dims in
                // the dark has stopped being one. This is also how Create draws its own lamp bands.
                .setLight(LightTexture.FULL_BRIGHT)
                .setNormal(last, face.getStepX(), face.getStepY(), face.getStepZ());
    }
}
