package com.echorbit.railwayengineering.client;

import com.echorbit.railwayengineering.block.DispatchDeskBlock;
import com.echorbit.railwayengineering.blockentity.DispatchDeskBlockEntity;
import com.echorbit.railwayengineering.logic.DispatchDeskReadout;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.math.Axis;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.renderer.LightTexture;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.blockentity.BlockEntityRenderer;
import net.minecraft.core.Direction;
import org.joml.Matrix4f;

/**
 * Draws the desk face: three short lines of text lying flat on the worktop.
 *
 * <p>Flat rather than upright on purpose. The riser at the back is only a few pixels tall, and text
 * on a vertical face would be either clipped or need the whole block rebuilt as a cabinet. Lying it
 * on the worktop is also what a real desk looks like from above, which is the angle a player stands
 * at.
 *
 * <p>The transform chain is translate → rotate about Y to the operator's side → rotate 90 about X to
 * lay the glyph plane flat → scale. After that chain the font's own "down" direction points at the
 * operator, so line one is the far line and line three is nearest, which is the order they are read
 * in.
 *
 * <p>Everything is a constant here and constants of this kind never survive first contact with a
 * texture: {@link #TEXT_SCALE} and {@link #TOP_Y} are the two to touch if the face sits high, low or
 * runs past the edges.
 */
public class DispatchDeskRenderer implements BlockEntityRenderer<DispatchDeskBlockEntity> {

    /** Glyph scale. One pixel of font becomes this many blocks; 0.012 keeps 14 characters inside a block. */
    private static final float TEXT_SCALE = 0.012f;

    /** Top of the inset screen plate (12.2 / 16), lifted a hair to stop z-fighting with it. */
    private static final double TOP_Y = 12.25 / 16.0;

    /** Line spacing in font pixels (9 px glyph height plus one). */
    private static final int LINE_PITCH = 10;

    /** Text colour: light grey, because the screen plate underneath is a dark rust. */
    private static final int TEXT_COLOR = 0xFFE6E6E6;

    public DispatchDeskRenderer() {
    }

    @Override
    public void render(DispatchDeskBlockEntity be, float partialTick, PoseStack pose,
                       MultiBufferSource buffer, int packedLight, int packedOverlay) {
        DispatchDeskReadout readout = be.readout();
        Direction facing = be.getBlockState().getValue(DispatchDeskBlock.FACING);
        Font font = Minecraft.getInstance().font;

        pose.pushPose();
        pose.translate(0.5, TOP_Y, 0.5);
        pose.mulPose(Axis.YP.rotationDegrees(-facing.toYRot()));
        pose.mulPose(Axis.XP.rotationDegrees(90));
        pose.scale(TEXT_SCALE, TEXT_SCALE, TEXT_SCALE);

        Matrix4f matrix = pose.last().pose();
        float middle = LINE_PITCH * (DispatchDeskReadout.LINES - 1) / 2.0f;

        for (int i = 0; i < DispatchDeskReadout.LINES; i++) {
            String line = readout.line(i);
            if (line.isEmpty()) {
                continue;
            }
            float width = font.width(line);
            // Centred on the desk: the glyph run starts half its width to the left of the centre line
            float x = -width / 2.0f;
            float y = i * LINE_PITCH - middle;
            font.drawInBatch(line, x, y, TEXT_COLOR, false, matrix, buffer,
                    Font.DisplayMode.POLYGON_OFFSET, 0, LightTexture.FULL_BRIGHT);
        }
        pose.popPose();
    }
}
