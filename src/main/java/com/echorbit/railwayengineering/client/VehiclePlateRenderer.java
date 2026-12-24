package com.echorbit.railwayengineering.client;

import com.echorbit.railwayengineering.block.VehiclePlateBlock;
import com.echorbit.railwayengineering.blockentity.VehiclePlateBlockEntity;
import com.echorbit.railwayengineering.logic.PlateStyle;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import com.mojang.math.Axis;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.renderer.blockentity.BlockEntityRenderer;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.network.chat.Style;
import org.joml.Matrix4f;

/**
 * Renders the plate's face, rim, rivets and stamp like a real carriage number plate.
 *
 * <p>The block model carries the body and back; the painted enamel field, rim, rivets and the
 * lettering are drawn here because their colours, size and weight belong to the carriage's shared
 * {@link PlateStyle} and change when the player repaints any plate on the car. The serial shows
 * by default and is hidden once the player sets a carriage name, which then becomes the single
 * line on the plate.
 */
public class VehiclePlateRenderer implements BlockEntityRenderer<VehiclePlateBlockEntity> {

    /** Font pixels to model units: 1 model unit = 1/16 block, so scale = glyph / 16 in block space. */
    private static final float GLYPH_NAME = 0.085f;

    /** Inner enamel width less a small margin, in model units (plate is 8 wide, rim 0.75 each side). */
    private static final float MAX_TEXT_WIDTH = 6.0f;

    /** Plate model bounds, in model units: x 4..12, y 6..10.5; front face at z=15.5 (facing north). */
    private static final float CENTER_X = 8.0f;
    private static final float CENTER_Y = 8.25f;
    private static final float FACE_X0 = 4.0f;
    private static final float FACE_X1 = 12.0f;
    private static final float FACE_Y0 = 6.0f;
    private static final float FACE_Y1 = 10.5f;
    private static final float RIM = 0.75f;
    private static final float FACE_Z = 15.48f;
    private static final float TEXT_Z = 15.44f;

    public VehiclePlateRenderer() {
    }

    @Override
    public void render(VehiclePlateBlockEntity be, float partialTick, PoseStack pose,
                       MultiBufferSource buffer, int packedLight, int packedOverlay) {
        if (!(be.getBlockState().getBlock() instanceof VehiclePlateBlock)) {
            return;
        }
        String number = be.plateNumber();
        String name = be.carName();
        PlateStyle style = be.style();
        float angle = switch (be.getBlockState().getValue(VehiclePlateBlock.FACING)) {
            case EAST -> 90f;
            case SOUTH -> 180f;
            case WEST -> 270f;
            default -> 0f;
        };
        pose.pushPose();
        // Same model-space rotation the blockstate applies to the model.
        pose.translate(0.5, 0.0, 0.5);
        pose.mulPose(Axis.YP.rotationDegrees(-angle));
        pose.translate(-0.5, 0.0, -0.5);

        drawFace(pose, buffer, packedLight, number, name, style);
        pose.popPose();
    }

    private static void drawFace(PoseStack pose, MultiBufferSource buffer, int light,
                                 String number, String name, PlateStyle style) {
        drawPlate(pose, buffer, style);
        // The serial stands in by default; once a custom name exists it replaces the serial.
        String stamp = name.isEmpty() ? number : name;
        if (!stamp.isEmpty()) {
            drawStamp(pose, buffer, light, stamp, style);
        }
    }

    /** Painted rim, enamel field with a top-to-bottom glaze and four corner rivets. */
    private static void drawPlate(PoseStack pose, MultiBufferSource buffer, PlateStyle style) {
        int rim = style.borderColor();
        int field = style.plateColor();

        // Rim base and its light top/left and shaded bottom/right bevels.
        fill(pose, buffer, FACE_X0, FACE_Y0, FACE_X1, FACE_Y1, FACE_Z, rim);
        fill(pose, buffer, FACE_X0, FACE_Y0, FACE_X1, FACE_Y0 + 0.24f, FACE_Z, shade(rim, 1.28f));
        fill(pose, buffer, FACE_X0, FACE_Y0, FACE_X0 + 0.20f, FACE_Y1, FACE_Z, shade(rim, 1.12f));
        fill(pose, buffer, FACE_X0, FACE_Y1 - 0.26f, FACE_X1, FACE_Y1, FACE_Z, shade(rim, 0.68f));
        fill(pose, buffer, FACE_X1 - 0.24f, FACE_Y0, FACE_X1, FACE_Y1, FACE_Z, shade(rim, 0.78f));

        // Enamel field, glazed lighter at the top and darker at the bottom.
        float fx0 = FACE_X0 + RIM;
        float fx1 = FACE_X1 - RIM;
        float fy0 = FACE_Y0 + RIM;
        float fy1 = FACE_Y1 - RIM;
        int bands = 6;
        float height = fy1 - fy0;
        for (int i = 0; i < bands; i++) {
            float by0 = fy0 + height * i / bands;
            float by1 = fy0 + height * (i + 1) / bands;
            fill(pose, buffer, fx0, by0, fx1, by1, FACE_Z,
                    shade(field, 1.05f - i * 0.045f));
        }
        // Recessed inner shadow along the top and left edges of the field.
        fill(pose, buffer, fx0, fy0, fx1, fy0 + 0.10f, FACE_Z, shade(field, 0.50f));
        fill(pose, buffer, fx0, fy0, fx0 + 0.10f, fy1, FACE_Z, shade(field, 0.62f));

        // Four rivets set into the rim corners: dark seat, face, and a small highlight.
        float[][] rivets = {
                {FACE_X0 + 0.45f, FACE_Y0 + 0.45f},
                {FACE_X1 - 0.45f, FACE_Y0 + 0.45f},
                {FACE_X0 + 0.45f, FACE_Y1 - 0.45f},
                {FACE_X1 - 0.45f, FACE_Y1 - 0.45f},
        };
        for (float[] r : rivets) {
            float rx = r[0];
            float ry = r[1];
            fill(pose, buffer, rx - 0.20f, ry - 0.20f, rx + 0.20f, ry + 0.20f, FACE_Z - 0.005f,
                    shade(rim, 0.48f));
            fill(pose, buffer, rx - 0.14f, ry - 0.14f, rx + 0.14f, ry + 0.14f, FACE_Z - 0.010f,
                    shade(rim, 1.30f));
            fill(pose, buffer, rx - 0.10f, ry - 0.10f, rx - 0.01f, ry - 0.01f, FACE_Z - 0.015f,
                    shade(rim, 1.65f));
        }
    }

    private static void drawStamp(PoseStack pose, MultiBufferSource buffer, int light,
                                  String text, PlateStyle style) {
        Font font = Minecraft.getInstance().font;
        MutableComponent styled = Component.literal(text).withStyle(
                Style.EMPTY.withBold(style.bold()).withItalic(style.italic()));
        float width = font.width(styled);
        float glyph = GLYPH_NAME * style.size() / 100.0f;
        // Keep wide names inside the plate: shrink the glyph scale uniformly until it fits.
        float fit = Math.min(1.0f, MAX_TEXT_WIDTH / Math.max(1.0f, width * glyph));
        float scale = glyph * fit;
        // Glyphs are drawn downward from the translate point in model space, so start half a
        // font line above the plate's vertical centre to centre the visible line on the face.
        float topY = CENTER_Y + font.lineHeight * scale / 2.0f;
        pose.pushPose();
        pose.translate(CENTER_X / 16.0f, topY / 16.0f, TEXT_Z / 16.0f);
        pose.mulPose(Axis.YP.rotationDegrees(180.0f));
        pose.scale(scale / 16.0f, -scale / 16.0f, scale / 16.0f);
        Matrix4f matrix = pose.last().pose();
        font.drawInBatch(styled, -width / 2.0f, 0.0f, style.textArgb(), false, matrix, buffer,
                Font.DisplayMode.POLYGON_OFFSET, 0, light);
        pose.popPose();
    }

    /** One opaque quad on the north face, in model units before the blockstate turn. */
    private static void fill(PoseStack pose, MultiBufferSource buffer,
                             float x0, float y0, float x1, float y1, float z, int argb) {
        Matrix4f matrix = pose.last().pose();
        float r = (argb >> 16 & 0xFF) / 255.0f;
        float g = (argb >> 8 & 0xFF) / 255.0f;
        float b = (argb & 0xFF) / 255.0f;
        float a = (argb >>> 24 & 0xFF) / 255.0f;
        VertexConsumer vertices = buffer.getBuffer(RenderType.debugQuads());
        vertices.addVertex(matrix, x0 / 16.0f, y0 / 16.0f, z / 16.0f).setColor(r, g, b, a);
        vertices.addVertex(matrix, x1 / 16.0f, y0 / 16.0f, z / 16.0f).setColor(r, g, b, a);
        vertices.addVertex(matrix, x1 / 16.0f, y1 / 16.0f, z / 16.0f).setColor(r, g, b, a);
        vertices.addVertex(matrix, x0 / 16.0f, y1 / 16.0f, z / 16.0f).setColor(r, g, b, a);
    }

    private static int shade(int rgb, float factor) {
        int r = Math.max(0, Math.min(255, Math.round(((rgb >> 16) & 0xFF) * factor)));
        int g = Math.max(0, Math.min(255, Math.round(((rgb >> 8) & 0xFF) * factor)));
        int b = Math.max(0, Math.min(255, Math.round((rgb & 0xFF) * factor)));
        return 0xFF000000 | (r << 16) | (g << 8) | b;
    }
}
