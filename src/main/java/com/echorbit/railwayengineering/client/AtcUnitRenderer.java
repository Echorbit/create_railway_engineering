package com.echorbit.railwayengineering.client;

import com.echorbit.railwayengineering.block.AtcUnitBlock;
import com.echorbit.railwayengineering.blockentity.AtcUnitBlockEntity;
import com.echorbit.railwayengineering.logic.rail.RouteMap;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import com.mojang.math.Axis;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.renderer.blockentity.BlockEntityRenderer;
import net.minecraft.core.Direction;
import net.minecraft.world.level.block.HorizontalDirectionalBlock;
import net.minecraft.world.level.block.state.BlockState;
import org.joml.Matrix4f;

/**
 * Draws what is on the unit's screen: the train-number strip, and a strip of cars underneath it.
 *
 * <p><b>Why the content is here and not in the model.</b> A model can hold a screen, not what is on
 * it. The number changes when a car is coupled, and which car drives changes when a driver takes the
 * train; both are block entity state the server already resolves, so the glass is drawn from the same
 * mirrored fields the goggles read. Nothing here computes a consist.
 *
 * <p><b>Why the strip is cut character by character.</b> A block entity renderer has no scissor
 * without taking over the whole frame, and text drawn past the edge of the glass would hang in the
 * air beside the cabinet. Each glyph is therefore placed on its own and skipped when it falls outside
 * the glass, which reads as a flap display rolling behind a bezel rather than as a word sliding over
 * the machine.
 *
 * <p><b>The lower half is the railway.</b> It used to be a strip of car blocks - the consist in
 * order. That was what the unit could honestly say before it knew the track graph; now the server
 * captures the graph around the unit and the glass shows it, with the train in the middle and the
 * stops marked. The bigger version of the same picture, with the train moving across it, is the
 * window that opens when the glass is pressed.
 */
public class AtcUnitRenderer implements BlockEntityRenderer<AtcUnitBlockEntity> {

    /** The display element in {@code atc_unit.json}, in model units. */
    private static final float GLASS_LEFT = 1.3f;
    private static final float GLASS_RIGHT = 14.7f;
    private static final float GLASS_TOP = 15.0f;
    private static final float GLASS_BOTTOM = 8.9f;
    private static final float GLASS_Z = 12.92f;

    /** The steel rule between the number strip and the map: the underside of the number strip. */
    private static final float STRIP_BOTTOM = 12.55f;

    /** One font pixel, in model units. The strip is a little over two model units tall. */
    private static final float GLYPH = 0.26f;

    /** Pause between passes of the strip, in milliseconds. */
    private static final long REST = 3000L;

    /** Length of one pass, movement plus rest, in milliseconds. */
    private static final long PERIOD = 14000L;

    private static final int STRIP_COLOR = 0xFF9FD4E8;

    /** Map colours: track, the unit's own stations, and Create's. */
    private static final float[] TRACK_COLOR = {0.45f, 0.68f, 0.82f, 0.9f};
    private static final float[] STATION_OWN = {0.56f, 0.82f, 0.91f, 1.0f};
    private static final float[] STATION_CREATE = {1.0f, 0.82f, 0.29f, 1.0f};
    private static final float[] TRAIN_COLOR = {0.93f, 0.97f, 1.0f, 1.0f};

    public AtcUnitRenderer() {
    }

    @Override
    public void render(AtcUnitBlockEntity be, float partialTick, PoseStack pose,
                       MultiBufferSource buffer, int packedLight, int packedOverlay) {
        BlockState state = be.getBlockState();
        if (!(state.getBlock() instanceof AtcUnitBlock)) {
            return;
        }
        if (!be.operational()) {
            return;
        }
        pose.pushPose();
        pose.translate(0.5, 0, 0.5);
        pose.mulPose(Axis.YP.rotationDegrees(-facingAngle(state)));
        pose.translate(-0.5, 0, -0.5);
        strip(pose, buffer, be, packedLight);
        route(pose, buffer, be);
        pose.popPose();
    }

    /**
     * The train-number strip, scrolling behind the bezel.
     *
     * <p>The plane is set up once: right edge of the glass, top edge, then turned to face whoever
     * stands in front of the cabinet and flipped so that the font's downward Y is the screen's
     * downward Y. Everything after that is in font pixels.
     */
    private void strip(PoseStack pose, MultiBufferSource buffer, AtcUnitBlockEntity be, int light) {
        String text = be.screenLabel();
        if (text.isEmpty()) {
            return;
        }
        Font font = Minecraft.getInstance().font;
        float span = (GLASS_RIGHT - GLASS_LEFT) / GLYPH;
        float total = font.width(text);

        pose.pushPose();
        pose.translate(GLASS_RIGHT / 16f, GLASS_TOP / 16f, GLASS_Z / 16f);
        pose.mulPose(Axis.YP.rotationDegrees(180f));
        pose.scale(GLYPH / 16f, -GLYPH / 16f, GLYPH / 16f);

        // Travel is the width of the glass plus the width of the text: the strip starts just off the
        // right edge, crosses, and is gone by the time the next pass starts.
        float travel = span + total;
        long phase = System.currentTimeMillis() % PERIOD;
        long moving = PERIOD - REST;
        float offset = phase >= moving ? 0f : (float) phase / moving * travel;
        float start = span - offset;
        float y = 1.0f;

        Matrix4f matrix = pose.last().pose();
        float x = start;
        for (int i = 0; i < text.length(); i++) {
            String glyph = String.valueOf(text.charAt(i));
            float width = font.width(glyph);
            if (!glyph.isBlank() && x + width > 0 && x < span) {
                font.drawInBatch(glyph, x, y, STRIP_COLOR, false, matrix, buffer,
                        Font.DisplayMode.SEE_THROUGH, 0, light);
            }
            x += width;
        }
        pose.popPose();
    }

    /**
     * The track around the train, as a small square picture on the lower half of the glass.
     *
     * <p><b>Scaled to what is actually there.</b> The picture is captured over a 128 block radius,
     * but the glass is three model units tall and a train's railway rarely fills that radius in
     * every direction. Drawing the whole radius would squeeze the yard the engine is standing in
     * into a few pixels. So the picture is fitted to the extent of the data itself: whatever track
     * was found becomes the whole square, and the shape of the line is what the reader sees.
     *
     * <p><b>Still not a camera.</b> The train is drawn at the middle of its own picture, because the
     * picture was taken from where the unit stood. Between captures the engine moves and the marker
     * would move with it if the offset were kept, but at this size a marker a few pixels off centre
     * reads as a drawing error rather than as travel; the window is where the moving dot belongs.
     */
    private void route(PoseStack pose, MultiBufferSource buffer, AtcUnitBlockEntity be) {
        byte[] picture = be.mapBytes();
        int count = RouteMap.segments(picture);
        if (count == 0) {
            return;
        }
        float top = STRIP_BOTTOM - 0.45f;
        float bottom = GLASS_BOTTOM + 0.5f;
        float size = Math.min(top - bottom, GLASS_RIGHT - GLASS_LEFT - 1.2f);
        if (size <= 0.5f) {
            return;
        }
        float centreX = (GLASS_LEFT + GLASS_RIGHT) / 2f;
        float centreY = (top + bottom) / 2f;

        float extent = 16f;
        for (int i = 0; i < count; i++) {
            float[] seg = RouteMap.segment(picture, 1 + i * 4);
            for (float value : seg) {
                extent = Math.max(extent, Math.abs(value));
            }
        }
        float scale = (size / 2f) / extent;

        pose.pushPose();
        pose.translate(GLASS_RIGHT / 16f, GLASS_TOP / 16f, GLASS_Z / 16f);
        pose.mulPose(Axis.YP.rotationDegrees(180f));
        pose.scale(1 / 16f, -1 / 16f, 1 / 16f);

        for (int i = 0; i < count; i++) {
            float[] seg = RouteMap.segment(picture, 1 + i * 4);
            // East to the right, south downwards: the picture hangs on a face that looks north.
            float x0 = GLASS_RIGHT - (centreX + seg[0] * scale);
            float y0 = GLASS_TOP - (centreY - seg[1] * scale);
            float x1 = GLASS_RIGHT - (centreX + seg[2] * scale);
            float y1 = GLASS_TOP - (centreY - seg[3] * scale);
            line(pose, buffer, x0, y0, x1, y1, 0.055f, TRACK_COLOR);
        }

        float trainX = GLASS_RIGHT - centreX;
        float trainY = GLASS_TOP - centreY;
        rect(pose, buffer, trainX - 0.16f, trainY - 0.16f, trainX + 0.16f, trainY + 0.16f,
                TRAIN_COLOR[0], TRAIN_COLOR[1], TRAIN_COLOR[2], TRAIN_COLOR[3]);

        for (RouteMap.Station station : be.stationList()) {
            float x = GLASS_RIGHT - (centreX + station.dx() * scale);
            float y = GLASS_TOP - (centreY - station.dz() * scale);
            float[] colour = station.own() ? STATION_OWN : STATION_CREATE;
            rect(pose, buffer, x - 0.27f, y - 0.27f, x + 0.27f, y + 0.27f,
                    colour[0], colour[1], colour[2], colour[3]);
        }
        pose.popPose();
    }

    /** One thin quad between two points, in the plane the caller has already set up. */
    private static void line(PoseStack pose, MultiBufferSource buffer,
                             float x0, float y0, float x1, float y1, float width, float[] colour) {
        float dx = x1 - x0;
        float dy = y1 - y0;
        float length = (float) Math.sqrt(dx * dx + dy * dy);
        if (length < 1e-4f) {
            return;
        }
        float nx = -dy / length * width * 0.5f;
        float ny = dx / length * width * 0.5f;
        VertexConsumer vc = buffer.getBuffer(RenderType.debugQuads());
        Matrix4f matrix = pose.last().pose();
        vc.addVertex(matrix, x0 + nx, y0 + ny, 0.03f).setColor(colour[0], colour[1], colour[2], colour[3]);
        vc.addVertex(matrix, x1 + nx, y1 + ny, 0.03f).setColor(colour[0], colour[1], colour[2], colour[3]);
        vc.addVertex(matrix, x1 - nx, y1 - ny, 0.03f).setColor(colour[0], colour[1], colour[2], colour[3]);
        vc.addVertex(matrix, x0 - nx, y0 - ny, 0.03f).setColor(colour[0], colour[1], colour[2], colour[3]);
    }

    /** One flat coloured rectangle in the plane the caller has already set up, in model units. */
    private static void rect(PoseStack pose, MultiBufferSource buffer,
                             float x0, float y0, float x1, float y1,
                             float r, float g, float b, float a) {
        VertexConsumer vc = buffer.getBuffer(RenderType.debugQuads());
        Matrix4f matrix = pose.last().pose();
        vc.addVertex(matrix, x0, y1, 0.02f).setColor(r, g, b, a);
        vc.addVertex(matrix, x1, y1, 0.02f).setColor(r, g, b, a);
        vc.addVertex(matrix, x1, y0, 0.02f).setColor(r, g, b, a);
        vc.addVertex(matrix, x0, y0, 0.02f).setColor(r, g, b, a);
    }

    private static float facingAngle(BlockState state) {
        Direction facing = state.getValue(HorizontalDirectionalBlock.FACING);
        return switch (facing) {
            case EAST -> 90f;
            case SOUTH -> 180f;
            case WEST -> 270f;
            default -> 0f;
        };
    }
}
