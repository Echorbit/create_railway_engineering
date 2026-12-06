package com.echorbit.railwayengineering.client;

import com.echorbit.railwayengineering.block.DispatchScreenBlock;
import com.echorbit.railwayengineering.blockentity.DispatchScreenBlockEntity;
import com.echorbit.railwayengineering.logic.dispatch.DispatchLayout;
import com.echorbit.railwayengineering.logic.dispatch.DispatchWall;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import com.mojang.math.Axis;
import java.util.List;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.renderer.LightTexture;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.renderer.blockentity.BlockEntityRenderer;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;
import org.joml.Matrix4f;

/**
 * Draws the part of a dispatch wall that one cell is responsible for.
 *
 * <p><b>Every cell draws its own slice.</b> The alternative - one cell drawing the whole panel - dies
 * the moment the wall is wider than a chunk section: the cell holding the picture is culled while
 * the cells beside it are still on screen, and half the panel disappears. A cell's own block is
 * always in the frustum when its slice is, so a slice per cell is the only version that survives a
 * wall the size these panels are meant to be.
 *
 * <p><b>A signal-box diagram, not a map.</b> Track is a crisp line on a dark plate: a casing
 * underneath keeps a road legible where another crosses it, occupancy is the colour of the line,
 * points are numbered beside their dot, block sections are numbered on their longest piece, and a
 * station is a nameplate rather than a floating string. Free track is pale, not green - on a panel
 * green is a signal aspect, and a section of line has not been through a signal.
 *
 * <p><b>Quads, not a menu.</b> A screen is drawn with flat coloured rectangles - track pieces,
 * bars, buttons - in world space. {@code debugQuads} is the one vanilla render type that takes
 * coloured vertices with no texture, no lightmap and translucency, which is exactly what a diagram
 * needs; each layer is lifted a thousandth of a block so a later layer is never rejected by the
 * depth test at the same depth as the one beneath it.
 *
 * <p><b>The vertex consumer is fetched per shape, never held.</b> Text and quads are different
 * render types, so the order they appear in - a station plate under a switch, a train number over
 * its bar - can only be kept by ending the quad batch before the text and starting a fresh one
 * after. A consumer captured once at the top of the method survives that ending as a dead handle:
 * its builder has been flushed, and the next {@code addVertex} on it throws
 * {@code IllegalStateException: Not building!} out of the block entity renderer, which takes the
 * whole frame down. Asking the buffer for the consumer at each shape costs a hash lookup and is
 * always the one currently building.
 */
public class DispatchScreenRenderer implements BlockEntityRenderer<DispatchScreenBlockEntity> {

    /** Distance from the cell's centre to the drawing plane, just in front of the screen plate. */
    private static final float FACE = 0.506f;

    /** Block units per font pixel. Nine-pixel glyphs come out at about a third of a block. */
    private static final float TEXT_SCALE = 0.043f;

    /** One font pixel in panel units, for measuring text. */
    private static final float PX = TEXT_SCALE * 16f;

    private static final float Z_BACK = 0.0f;
    private static final float Z_TRACK = 0.0012f;
    private static final float Z_MARK = 0.0024f;
    private static final float Z_TRAIN = 0.0036f;
    private static final float Z_FRAME = 0.0048f;
    private static final float Z_HOVER = 0.0060f;

    private static final RenderType PANEL = RenderType.debugQuads();

    private static final int WASH = 0xD8081220;
    private static final int HEADER_BAND = 0x55193A4E;
    private static final int FOOTER_BAND = 0x55102230;
    private static final int RULE = 0xFF2E5675;

    /** The dark edge under a rail, so two crossing roads stay two roads. */
    private static final int TRACK_CASE = 0xC0070E16;

    /** Occupancy, as a panel reads it: muted = clear, red = occupied, amber = held. */
    private static final int TRACK_FREE = 0xFF7E98AE;
    private static final int TRACK_USED = 0xFFE24A3C;
    private static final int TRACK_HELD = 0xFFE0A33A;
    private static final int TRACK_NONE = 0xFF6E93B0;

    private static final int SWITCH_BODY = 0xFF0C1A28;
    private static final int SWITCH_STRAIGHT = 0xFF7BC8FF;
    private static final int SWITCH_LEFT = 0xFFA98CF0;
    private static final int SWITCH_RIGHT = 0xFFE8B44A;
    private static final int SWITCH_OFF = 0xFF6A7A88;

    private static final int TRAIN_MANUAL = 0xFF9FB4C7;
    private static final int TRAIN_AUTO = 0xFF4FC98A;
    private static final int TRAIN_HELD = 0xFFE0A33A;
    private static final int SELECT = 0xFFFFFFFF;

    private static final int TEXT = 0xFFE6F0FA;
    private static final int TEXT_DIM = 0xFF8FA6BA;

    /** A station nameplate: the one yellow plate on the panel, the way a signal box paints it. */
    private static final int PLATE = 0xFFE8C64A;
    private static final int PLATE_EDGE = 0xFF7A6520;
    private static final int PLATE_TEXT = 0xFF14181C;

    private static final int BUTTON = 0xFF17324A;
    private static final int BUTTON_EDGE = 0xFF3C6C92;
    private static final int HOVER = 0x40FFFFFF;

    public DispatchScreenRenderer() {
    }

    @Override
    public void render(DispatchScreenBlockEntity be, float partialTick, PoseStack pose,
                       MultiBufferSource buffer, int packedLight, int packedOverlay) {
        BlockPos origin = be.origin();
        if (origin == null) {
            return;
        }
        DispatchPanelCache.Geometry geometry = DispatchPanelCache.geometry(origin);
        DispatchPanelCache.State state = DispatchPanelCache.state(origin);
        BlockState blockState = be.getBlockState();
        Direction facing = blockState.getValue(DispatchScreenBlock.FACING);
        Direction right = facing.getCounterClockWise();
        int i = Math.max(0, DispatchWall.along(be.getBlockPos(), origin, right));
        int j = Math.max(0, be.getBlockPos().getY() - origin.getY());

        pose.pushPose();
        pose.translate(0.5, 0.5, 0.5);
        pose.mulPose(Axis.YP.rotationDegrees(-facing.toYRot()));
        pose.translate(0, 0, FACE);
        Matrix4f matrix = pose.last().pose();

        // The cell's own wash, inset so the plate's metal border still reads as a bezel: a video
        // wall is a grid of screens, not one endless pane. Until both halves of the picture have
        // arrived there is nothing to place it against, so the whole cell is washed.
        if (geometry == null || state == null) {
            quad(buffer, matrix, 0, 0, 16, 16, Z_BACK, WASH);
        } else {
            int w = geometry.w();
            int h = geometry.h();
            int top = (h - 1 - j) * 16;
            int width = DispatchLayout.width(w);
            int height = DispatchLayout.height(h);

            rect(buffer, matrix, i, top, i * 16.0 + 0.8, top + 0.8, i * 16.0 + 15.2, top + 15.2,
                    Z_BACK, WASH);

            rect(buffer, matrix, i, top, 0, 0, width, DispatchLayout.HEADER,
                    Z_BACK + 0.0006f, HEADER_BAND);
            rect(buffer, matrix, i, top, 0, DispatchLayout.HEADER - 0.7, width, DispatchLayout.HEADER,
                    Z_FRAME, RULE);
            int footer = DispatchLayout.footerTop(h);
            rect(buffer, matrix, i, top, 0, footer, width, height, Z_BACK + 0.0006f, FOOTER_BAND);
            rect(buffer, matrix, i, top, 0, footer, width, footer + 0.7, Z_FRAME, RULE);

            // Track, coloured by what the block it belongs to is doing. Casing for the whole cell
            // first, then the colours: a casing drawn per rail would cut across a rail that crosses
            // it, and a crossing has to stay a crossing.
            List<DispatchPanelCache.Seg> segments = geometry.byCell().get(j * w + i);
            if (segments != null) {
                for (DispatchPanelCache.Seg seg : segments) {
                    line(buffer, matrix, i, top, seg.x0(), seg.y0(), seg.x1(), seg.y1(), 3.3,
                            Z_TRACK, TRACK_CASE);
                }
                for (DispatchPanelCache.Seg seg : segments) {
                    line(buffer, matrix, i, top, seg.x0(), seg.y0(), seg.x1(), seg.y1(), 1.9,
                            Z_TRACK + 0.0006f, sectionColour(state, seg.section()));
                }
            }

            // Block numbers, written above the piece of track that carries them.
            for (DispatchPanelCache.Tag tag : geometry.tags()) {
                if (!owns(i, top, tag.x(), tag.y())) {
                    continue;
                }
                text(pose, buffer, i, top, tag.name(), tag.x() - 2.5, tag.y() - 6.0, TEXT_DIM,
                        0.45f, false);
            }

            // Trains: a bar where the consist is, and its number beside it.
            for (int index = 0; index < state.trains().size(); index++) {
                DispatchPanelCache.Train train = state.trains().get(index);
                boolean selected = index == state.selected();
                int colour = trainColour(train.state());
                if (!owns(i, top, train.x(), train.y())) {
                    continue;
                }
                rect(buffer, matrix, i, top, train.x(), train.y(), train.x() + DispatchLayout.TRAIN_W,
                        train.y() + DispatchLayout.TRAIN_H, Z_TRAIN, colour);
                if (selected) {
                    outline(buffer, matrix, i, top, train.x() - 1, train.y() - 1,
                            train.x() + DispatchLayout.TRAIN_W + 1,
                            train.y() + DispatchLayout.TRAIN_H + 1, Z_TRAIN + 0.0006f, SELECT);
                }
            }
            for (int index = 0; index < state.trains().size(); index++) {
                DispatchPanelCache.Train train = state.trains().get(index);
                if (!owns(i, top, train.x() + DispatchLayout.TRAIN_W + 2, train.y() - 1)) {
                    continue;
                }
                text(pose, buffer, i, top, train.name(),
                        train.x() + DispatchLayout.TRAIN_W + 2, train.y() - 1,
                        index == state.selected() ? SELECT : TEXT_DIM, 0.66f, true);
            }

            // Points, numbered beside their dot the way a signal box numbers them.
            for (int index = 0; index < geometry.switches().size(); index++) {
                DispatchPanelCache.Switch mark = geometry.switches().get(index);
                if (!owns(i, top, mark.x(), mark.y())) {
                    continue;
                }
                int colour = switchColour(state, index);
                rect(buffer, matrix, i, top, mark.x() - 3, mark.y() - 3, mark.x() + 3, mark.y() + 3,
                        Z_MARK, SWITCH_BODY);
                rect(buffer, matrix, i, top, mark.x() - 2, mark.y() - 2, mark.x() + 2, mark.y() + 2,
                        Z_MARK + 0.0006f, colour);
                if (mark.number() > 0) {
                    text(pose, buffer, i, top, Integer.toString(mark.number()),
                            mark.x() + 4, mark.y() - 5, TEXT, 0.45f, true);
                }
            }

            // Stations last, so a nameplate is not cut by a switch standing beside the platform.
            for (DispatchPanelCache.Station station : geometry.stations()) {
                if (!owns(i, top, station.x(), station.y())) {
                    continue;
                }
                stationPlate(pose, buffer, matrix, i, top, station, h);
            }

            header(pose, buffer, matrix, i, top, geometry, state, width);
            footer(pose, buffer, matrix, i, top, state, geometry, width, h);
            buttons(pose, buffer, matrix, i, top, geometry);
            hover(be, matrix, buffer, i, top, origin, right, facing);
        }

        if (buffer instanceof MultiBufferSource.BufferSource source) {
            source.endBatch(PANEL);
        }
        pose.popPose();
    }

    // ------------------------------------------------------------ pieces

    /**
     * A station as a plate, not as a string above the track.
     *
     * <p>Signal-box panels paint station names on a plate because the plate is what says the track
     * beside it is a station rather than a junction: a bare word floats over three parallel roads
     * with no way to tell which one it belongs to.
     */
    private void stationPlate(PoseStack pose, MultiBufferSource buffer, Matrix4f matrix,
                              int i, int top, DispatchPanelCache.Station station, int cellsH) {
        Font font = Minecraft.getInstance().font;
        double nameWidth = font.width(station.name()) * PX * 0.58;
        double plateWidth = Math.max(9, nameWidth + 4);
        double plateHeight = 8;
        double left = station.x() - plateWidth / 2;
        double bottom = Math.min(station.y() - 2, DispatchLayout.diagramBottom(cellsH) - 1);
        double plateTop = Math.max(DispatchLayout.diagramTop(cellsH) + 1, bottom - plateHeight);
        rect(buffer, matrix, i, top, left, plateTop, left + plateWidth, plateTop + plateHeight,
                Z_MARK + 0.0012f, PLATE);
        outline(buffer, matrix, i, top, left, plateTop, left + plateWidth, plateTop + plateHeight,
                Z_MARK + 0.0018f, PLATE_EDGE);
        text(pose, buffer, i, top, station.name(), left + 2, plateTop + 1.4, PLATE_TEXT, 0.58f,
                false);
    }

    private void header(PoseStack pose, MultiBufferSource buffer, Matrix4f matrix, int i, int top,
                        DispatchPanelCache.Geometry geometry, DispatchPanelCache.State state,
                        int width) {
        Font font = Minecraft.getInstance().font;
        double unitWidth = font.width(state.clock()) * PX * 0.8f;
        double clockX = width - 5 - unitWidth;
        // A station name is cut to the room left of the clock rather than run underneath it.
        int budget = (int) ((clockX - 10) / (PX * 1.0f));
        String title = font.plainSubstrByWidth(geometry.title(), Math.max(3, budget));
        if (owns(i, top, 5, 1)) {
            text(pose, buffer, i, top, title, 5, 1, TEXT, 1.0f, false);
        }
        if (owns(i, top, clockX, 2)) {
            text(pose, buffer, i, top, state.clock(), clockX, 2, TEXT_DIM, 0.8f, false);
        }
    }

    private void footer(PoseStack pose, MultiBufferSource buffer, Matrix4f matrix, int i, int top,
                        DispatchPanelCache.State state, DispatchPanelCache.Geometry geometry,
                        int width, int h) {
        int footerTop = DispatchLayout.footerTop(h);
        int y = footerTop + 4;
        DispatchPanelCache.Train train = null;
        if (state.selected() >= 0 && state.selected() < state.trains().size()) {
            train = state.trains().get(state.selected());
        } else if (!state.trains().isEmpty()) {
            train = state.trains().get(0);
        }
        Font font = Minecraft.getInstance().font;
        double buttonLeft = DispatchLayout.autoButton(geometry.w(), geometry.h())[0];
        if (train == null) {
            if (owns(i, top, 4, y)) {
                text(pose, buffer, i, top, "NO TRAINS", 4, y, TEXT_DIM, 0.62f, false);
            }
            return;
        }
        boolean chosen = state.selected() >= 0 && state.selected() < state.trains().size();
        int colour = trainColour(train.state());
        if (owns(i, top, 4, y)) {
            text(pose, buffer, i, top, chosen ? ">" : " ", 4, y, colour, 0.62f, false);
        }
        int budget = (int) ((buttonLeft - 12) / (PX * 0.62f));
        String shown = font.plainSubstrByWidth(train.name(), Math.max(3, budget));
        double x = 10;
        if (owns(i, top, x, y)) {
            text(pose, buffer, i, top, shown, x, y, chosen ? SELECT : TEXT_DIM, 0.62f, false);
        }
        String word = stateWord(train.state());
        int wordWidth = font.width(word) + 4;
        double wordX = buttonLeft - 6 - wordWidth * PX * 0.55f;
        int room = (int) ((wordX - 10) / (PX * 0.62f));
        if (room > font.width(shown) + 2 && owns(i, top, wordX, y)) {
            text(pose, buffer, i, top, word, wordX, y, colour, 0.55f, false);
        }
    }

    private static String stateWord(int state) {
        return switch (state) {
            case 1 -> "AUTO";
            case 2 -> "LINE HELD";
            default -> "MANUAL";
        };
    }

    private void buttons(PoseStack pose, MultiBufferSource buffer, Matrix4f matrix,
                         int i, int top, DispatchPanelCache.Geometry geometry) {
        double[] auto = DispatchLayout.autoButton(geometry.w(), geometry.h());
        double[] stop = DispatchLayout.stopButton(geometry.w(), geometry.h());
        button(buffer, matrix, i, top, auto, BUTTON, BUTTON_EDGE);
        button(buffer, matrix, i, top, stop, 0xFF3A2020, 0xFF8A4040);
        Font font = Minecraft.getInstance().font;
        String autoText = "AUTO";
        String stopText = "STOP";
        double ax = auto[0] + (auto[2] - font.width(autoText) * PX * 0.68f) / 2;
        double sx = stop[0] + (stop[2] - font.width(stopText) * PX * 0.68f) / 2;
        if (owns(i, top, ax, auto[1] + 2)) {
            text(pose, buffer, i, top, autoText, ax, auto[1] + 2, TEXT, 0.68f, false);
        }
        if (owns(i, top, sx, stop[1] + 2)) {
            text(pose, buffer, i, top, stopText, sx, stop[1] + 2, 0xFFF0C0C0, 0.68f, false);
        }
    }

    private void button(MultiBufferSource buffer, Matrix4f matrix, int i, int top, double[] rect,
                        int fill, int edge) {
        rect(buffer, matrix, i, top, rect[0], rect[1], rect[0] + rect[2], rect[1] + rect[3],
                Z_FRAME, fill);
        outline(buffer, matrix, i, top, rect[0], rect[1], rect[0] + rect[2], rect[1] + rect[3],
                Z_FRAME + 0.0006f, edge);
    }

    private void hover(DispatchScreenBlockEntity be, Matrix4f matrix, MultiBufferSource buffer,
                       int i, int top, BlockPos origin, Direction right, Direction facing) {
        HitResult result = Minecraft.getInstance().hitResult;
        if (!(result instanceof BlockHitResult hit) || !hit.getBlockPos().equals(be.getBlockPos())) {
            return;
        }
        if (hit.getDirection() != facing) {
            return;
        }
        double along = (hit.getLocation().x - be.getBlockPos().getX()) * right.getStepX()
                + (hit.getLocation().z - be.getBlockPos().getZ()) * right.getStepZ();
        double up = hit.getLocation().y - be.getBlockPos().getY();
        double u = i * 16.0 + Math.max(0, Math.min(1, along)) * 16.0;
        double v = top + (1 - Math.max(0, Math.min(1, up))) * 16.0;
        double[] at = DispatchPanelCache.hover(origin, u, v);
        if (at == null) {
            return;
        }
        rect(buffer, matrix, i, top, at[0], at[1], at[0] + at[2], at[1] + at[3], Z_HOVER, HOVER);
    }

    private static int sectionColour(DispatchPanelCache.State state, int section) {
        if (state.states().length == 0 || section <= 0 || section >= state.states().length) {
            return TRACK_NONE;
        }
        return switch (state.states()[section]) {
            case 1 -> TRACK_USED;
            case 2 -> TRACK_HELD;
            default -> TRACK_FREE;
        };
    }

    private static int switchColour(DispatchPanelCache.State state, int index) {
        if (state.points().length == 0 || index >= state.points().length) {
            return SWITCH_OFF;
        }
        return switch (state.points()[index]) {
            case 0 -> SWITCH_STRAIGHT;
            case 1 -> SWITCH_LEFT;
            case 2 -> SWITCH_RIGHT;
            default -> SWITCH_OFF;
        };
    }

    private static int trainColour(int state) {
        return switch (state) {
            case 1 -> TRAIN_AUTO;
            case 2 -> TRAIN_HELD;
            default -> TRAIN_MANUAL;
        };
    }

    // ------------------------------------------------------------ geometry helpers

    private static boolean owns(int i, int top, double u, double v) {
        return u >= i * 16.0 && u < i * 16.0 + 16.0 && v >= top && v < top + 16.0;
    }

    private static float lx(int i, double u) {
        return (float) ((u - i * 16.0) / 16.0 - 0.5);
    }

    private static float ly(int top, double v) {
        return (float) (0.5 - (v - top) / 16.0);
    }

    /** A rectangle in panel units, clipped to this cell. */
    private static void rect(MultiBufferSource buffer, Matrix4f matrix, int i, int top,
                             double u0, double v0, double u1, double v1, float z, int colour) {
        double cu0 = Math.max(u0, i * 16.0);
        double cu1 = Math.min(u1, i * 16.0 + 16.0);
        double cv0 = Math.max(v0, top);
        double cv1 = Math.min(v1, top + 16.0);
        if (cu1 <= cu0 || cv1 <= cv0) {
            return;
        }
        quad(buffer, matrix, lx(i, cu0), ly(top, cv0), lx(i, cu1), ly(top, cv1), z, colour);
    }

    /** A rectangle's four edges, in panel units. */
    private static void outline(MultiBufferSource buffer, Matrix4f matrix, int i, int top,
                                double u0, double v0, double u1, double v1, float z, int colour) {
        rect(buffer, matrix, i, top, u0, v0, u1, v0 + 0.6, z, colour);
        rect(buffer, matrix, i, top, u0, v1 - 0.6, u1, v1, z, colour);
        rect(buffer, matrix, i, top, u0, v0, u0 + 0.6, v1, z, colour);
        rect(buffer, matrix, i, top, u1 - 0.6, v0, u1, v1, z, colour);
    }

    /** A straight piece of track, as a thin parallelogram. */
    private static void line(MultiBufferSource buffer, Matrix4f matrix, int i, int top,
                             double x0, double y0, double x1, double y1, double thickness,
                             float z, int colour) {
        double dx = x1 - x0;
        double dy = y1 - y0;
        double length = Math.sqrt(dx * dx + dy * dy);
        if (length < 0.001) {
            return;
        }
        double nx = -dy / length * thickness / 2;
        double ny = dx / length * thickness / 2;
        // The cell is not passed in: a piece assigned to this cell may spill a hair over its edge,
        // and a hair of spill is invisible where a clip would put a gap in the rails.
        quad4(buffer, matrix, i, top,
                x0 + nx, y0 + ny, x1 + nx, y1 + ny, x1 - nx, y1 - ny, x0 - nx, y0 - ny, z, colour);
    }

    private static void quad(MultiBufferSource buffer, Matrix4f matrix, double x0, double y0,
                             double x1, double y1, float z, int colour) {
        VertexConsumer quads = buffer.getBuffer(PANEL);
        quads.addVertex(matrix, (float) x0, (float) y0, z).setColor(colour);
        quads.addVertex(matrix, (float) x0, (float) y1, z).setColor(colour);
        quads.addVertex(matrix, (float) x1, (float) y1, z).setColor(colour);
        quads.addVertex(matrix, (float) x1, (float) y0, z).setColor(colour);
    }

    /** A quad from four panel-space corners, converted here so callers can stay in panel units. */
    private static void quad4(MultiBufferSource buffer, Matrix4f matrix, int i, int top,
                              double ax, double ay, double bx, double by,
                              double cx, double cy, double dx, double dy, float z, int colour) {
        VertexConsumer quads = buffer.getBuffer(PANEL);
        quads.addVertex(matrix, lx(i, ax), ly(top, ay), z).setColor(colour);
        quads.addVertex(matrix, lx(i, bx), ly(top, by), z).setColor(colour);
        quads.addVertex(matrix, lx(i, cx), ly(top, cy), z).setColor(colour);
        quads.addVertex(matrix, lx(i, dx), ly(top, dy), z).setColor(colour);
    }

    /**
     * Text at a panel position, drawn only by the cell that owns the anchor.
     *
     * <p>One owner per label, not one per intersecting cell: two cells drawing the same glyphs at
     * the same depth is a label that flickers as the camera moves.
     *
     * <p>The quad batch is ended here before the glyphs go in, so a label lands on top of the
     * shapes drawn so far instead of behind them. Whoever draws shapes afterwards asks the buffer
     * for the consumer again, which is what keeps this legal.
     */
    private static void text(PoseStack pose, MultiBufferSource buffer, int i, int top, String value,
                             double u, double v, int colour, float scale, boolean shadow) {
        if (value.isEmpty()) {
            return;
        }
        if (buffer instanceof MultiBufferSource.BufferSource source) {
            source.endBatch(PANEL);
        }
        Font font = Minecraft.getInstance().font;
        pose.pushPose();
        pose.translate(lx(i, u), ly(top, v), 0.012f);
        pose.scale(scale * TEXT_SCALE, -scale * TEXT_SCALE, scale * TEXT_SCALE);
        font.drawInBatch(value, 0, 0, colour, shadow, pose.last().pose(), buffer,
                Font.DisplayMode.POLYGON_OFFSET, 0, LightTexture.FULL_BRIGHT);
        pose.popPose();
    }
}
