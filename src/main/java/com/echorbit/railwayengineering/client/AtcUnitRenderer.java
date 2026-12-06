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

    /**
     * The display element in {@code atc_unit.json}, in model units.
     *
     * <p>Read the names as "the edge of the glass at the larger model coordinate" and "at the
     * smaller one", not as left and right: on a face that looks north, larger X is the reader's
     * left. The plane set up below starts at {@link #GLASS_RIGHT} and runs towards
     * {@link #GLASS_LEFT}, so its own x grows to the reader's right.
     */
    private static final float GLASS_LEFT = 1.15f;
    private static final float GLASS_RIGHT = 14.85f;
    private static final float GLASS_TOP = 13.5f;
    private static final float GLASS_BOTTOM = 9.2f;
    private static final float GLASS_Z = 12.42f;

    /** The desk top, where the map panel lies: the top of the dark plate, not of the desk wood. */
    private static final float DESK_TOP = 8.24f;

    /**
     * The map's rectangle on the desk, in model units: exactly the plate from {@code atc_unit.json}.
     *
     * <p><b>The picture is the plate, not something laid on top of it.</b> These four numbers were
     * once inset by two tenths on every side, to leave a bare ring of desk around the picture - and
     * that ring is what a reader saw a railway run across, because the insets were the bounds of the
     * drawing, not of the plate. They now match the plate's own {@code from}/{@code to}, so the
     * picture covers it edge to edge and anything clipped to these bounds is clipped where the metal
     * ends.
     */
    private static final float MAP_X_LOW = 1.35f;
    private static final float MAP_X_HIGH = 14.65f;
    private static final float MAP_Z_LOW = 1.4f;
    private static final float MAP_Z_HIGH = 12.2f;

    /**
     * How far from the train, in blocks, the desk's thumbnail reaches along the plate's shorter side.
     *
     * <p>There used to be a sideways stretch to go with this, so the picture filled a plate that is
     * wider than it is tall. Once the plate can turn with the train, a stretch is no longer possible:
     * scaling one axis more than the other turns every curve on the picture into an oval, and the
     * scale the reader uses to judge distance would depend on which way the train happens to point.
     * A square picture on a wide plate shows more railway to either side, which is what the width is
     * for anyway.
     */
    private static final float MAP_REACH = 48f;

    /** One font pixel, in model units. The strip is a little over two model units tall. */
    private static final float GLYPH = 0.26f;

    /** Cap height of the built-in font: how far a glyph stands above its baseline, in pixels. */
    private static final float CAP_HEIGHT = 8f;

    /**
     * How far below the top of the glass the row starts, in font pixels, to centre it.
     *
     * <p><b>{@code drawInBatch}'s y is the top of the row, not its baseline.</b> That is the whole
     * of the bug this replaces: a baseline written into that argument puts the row one cap height
     * lower than intended, which is exactly a row of characters hanging off the bottom of the glass
     * and lying on the desk. The font grows downwards from there, so centring is the leftover window
     * split in two - computed rather than written down, because a number written down drifts out of
     * the glass the moment the screen is resized.
     */
    private static float rowTop() {
        float window = (GLASS_TOP - GLASS_BOTTOM) / GLYPH;
        return Math.max(0f, (window - CAP_HEIGHT) / 2f);
    }

    /**
     * Map colours: the line the train stands on, then every other line, then the unit's own
     * stations, Create's stations, and the train itself.
     *
     * <p><b>Two weights, not one.</b> A yard has more than one road in it, and at a hundred blocks
     * across they all look like the same flat bar: the reader cannot tell which of them the engine is
     * actually on. Drawing the road under the engine bright and wide, and everything else dim and
     * thin, answers that in one glance - and a neighbouring road then reads as a neighbour rather
     * than as a mark that has no business being there.
     *
     * <p><b>No frame colour.</b> The picture used to be outlined in a thin slate blue, and that line
     * was the same family as the track inside it: on a panel read from any angle the two were one
     * drawing and the reader could not tell track from border. The plate's own brass surround is the
     * frame; the picture needs no second one.
     */
    private static final float[] TRACK_OWN = {0.64f, 0.86f, 1.0f, 1.0f};
    private static final float[] TRACK_OTHER = {0.28f, 0.41f, 0.52f, 0.9f};
    private static final float[] STATION_OWN = {0.56f, 0.82f, 0.91f, 1.0f};
    private static final float[] STATION_CREATE = {1.0f, 0.82f, 0.29f, 1.0f};
    /** The train is red: the map has no other red in it, so the marker never has to be looked for. */
    private static final float[] TRAIN_COLOR = {1.0f, 0.23f, 0.19f, 1.0f};

    /**
     * How far each layer floats off the plate, in model units.
     *
     * <p>Negative, because in the desk's plane the normal points along the world's down: a positive
     * offset sinks the drawing into the desk and the surface swallows it. The order matters as much
     * as the sign - these are quads with depth testing, so a layer drawn closer to the plate is
     * hidden by one drawn further out regardless of which was submitted first. The marker used to
     * sit at the same depth as the track and a little nearer than it, so passing trains drew over
     * the one thing on the plate that must never be covered.
     */
    private static final float LIFT_TRACK = -0.05f;
    private static final float LIFT_CAR = -0.065f;
    private static final float LIFT_STATION = -0.08f;
    private static final float LIFT_MARKER = -0.11f;

    /** How wide the two weights of line are drawn, in model units. */
    private static final float OWN_WIDTH = 0.14f;
    private static final float OTHER_WIDTH = 0.07f;

    /** The band each car occupies, and how wide it is drawn: a car is a body, not a hairline. */
    private static final float[] OCCUPIED = {0.86f, 0.94f, 1.0f, 0.42f};
    private static final float CAR_WIDTH = 0.30f;

    /** How near the train a piece has to pass to count as the line it is standing on, in blocks. */
    private static final float OWN_REACH = 2.5f;

    public AtcUnitRenderer() {
    }

    @Override
    public void render(AtcUnitBlockEntity be, float partialTick, PoseStack pose,
                       MultiBufferSource buffer, int packedLight, int packedOverlay) {
        BlockState state = be.getBlockState();
        if (!(state.getBlock() instanceof AtcUnitBlock)) {
            return;
        }
        // Deliberately not gated on the unit's status. Whether it may command the train is a fact for
        // the readout and the lamp; whether the desk can draw the railway it stands on is not, and
        // hiding the picture whenever the console lookup came back empty made the panel blink off.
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
     * <p>The plane is set up once: the model coordinate at the far side of the glass, the top edge,
     * then turned to face whoever stands in front of the cabinet and flipped so that the font's
     * downward Y is the screen's downward Y. Everything after that is in font pixels.
     *
     * <p>Drawn with a polygon offset rather than see-through depth: the strip is on a surface, and
     * ignoring depth made it readable from behind the cabinet. The plane already stands a little
     * proud of the glass, which is what keeps the offset from being resolved to the glass itself.
     */
    private void strip(PoseStack pose, MultiBufferSource buffer, AtcUnitBlockEntity be, int light) {
        // What the glass shows, and how: three settings the player owns, with the consist's strip as
        // the default. An empty override is "follow the consist", which is why a unit nobody has
        // configured still reads the right thing the moment its train is coupled up.
        String text = be.screenText().isEmpty() ? be.screenLabel() : be.screenText();
        if (text.isEmpty()) {
            return;
        }
        int colour = be.screenColor();
        Font font = Minecraft.getInstance().font;
        float span = (GLASS_RIGHT - GLASS_LEFT) / GLYPH;
        float total = font.width(text);

        pose.pushPose();
        pose.translate(GLASS_RIGHT / 16f, GLASS_TOP / 16f, GLASS_Z / 16f);
        pose.mulPose(Axis.YP.rotationDegrees(180f));
        pose.scale(GLYPH / 16f, -GLYPH / 16f, GLYPH / 16f);

        // Travel is the width of the glass plus the width of the text: the strip starts just off the
        // right edge, crosses, and is gone by the time the next pass starts. A pass time of zero is
        // the "hold it still" setting - the text then simply sits at the start of the window, which
        // is what a short name on a departure board does.
        float travel = span + total;
        int period = be.screenScroll();
        float offset = 0f;
        if (period > 0) {
            long phase = System.currentTimeMillis() % period;
            long moving = Math.max(1L, (long) (period * 0.8));
            offset = phase >= moving ? 0f : (float) phase / moving * travel;
        }
        float start = span - offset;
        float y = rowTop();

        Matrix4f matrix = pose.last().pose();
        float x = start;
        for (int i = 0; i < text.length(); i++) {
            String glyph = String.valueOf(text.charAt(i));
            float width = font.width(glyph);
            // Whole glyphs only. Testing the starting position alone lets the last glyph hang
            // half over the bezel, which is the one thing the cutting exists to prevent.
            if (!glyph.isBlank() && x >= 0 && x + width <= span) {
                font.drawInBatch(glyph, x, y, colour, false, matrix, buffer,
                        Font.DisplayMode.POLYGON_OFFSET, 0, light);
            }
            x += width;
        }
        pose.popPose();
    }

    /**
     * The track around the train, laid flat on the desk.
     *
     * <p><b>Why the desk and not the glass.</b> The glass is a strip two units tall, and a picture
     * squeezed into it is a postage stamp. The desk is the largest surface on the machine and the
     * one a driver already looks down at, so the picture goes there and the glass keeps only the
     * train number.
     *
     * <p><b>The plane is turned onto its back.</b> The transform is the glass's, with a quarter turn
     * about X ahead of it: that maps the plane's own y - the direction the font and the picture grow
     * downwards - onto the world's +Z, so "down" on the picture is towards the driver, and its normal
     * onto +Y. Its x runs west, so the picture is written from its east edge inwards, the same way
     * the glass is written from its far edge.
     *
     * <p><b>Scaled to a fixed reach, not to the data.</b> The picture is a window cut around the
     * train, so its contents change as the train runs; fitting the drawing to whatever track happened
     * to be in the window would make the thumbnail breathe and jump while the train moved. A fixed
     * reach of about fifty blocks each way is steady, and it is the range a driver can read at a
     * glance anyway.
     *
     * <p><b>The train is always in the middle here, pointing up.</b> The desk is a thumbnail, not a
     * map to be panned: what it is for is "where am I, and what is next". So the picture is shifted
     * by however far the train has moved since the capture, the heading is turned to the top of the
     * plate, and the marker stays put. North-up was the alternative, and it costs the reader a mental
     * turn at every curve - on a picture whose whole job is to be read in half a second.
     */
    private void route(PoseStack pose, MultiBufferSource buffer, AtcUnitBlockEntity be) {
        float halfW = (MAP_X_HIGH - MAP_X_LOW) / 2f;
        float halfH = (MAP_Z_HIGH - MAP_Z_LOW) / 2f;
        if (halfW <= 0.4f || halfH <= 0.4f) {
            return;
        }
        float centreX = (MAP_X_LOW + MAP_X_HIGH) / 2f;
        float centreZ = (MAP_Z_LOW + MAP_Z_HIGH) / 2f;
        // The plane's origin is the north-east corner of the rectangle: its x runs west and its y
        // runs south, so both the middle and the edges are measured from there.
        float cx = MAP_X_HIGH - centreX;
        float cy = centreZ - MAP_Z_LOW;
        float left = cx - halfW;
        float right = cx + halfW;
        float top = cy - halfH;
        float bottom = cy + halfH;

        byte[] picture = be.mapBytes();
        int count = RouteMap.segments(picture);

        pose.pushPose();
        pose.translate(MAP_X_HIGH / 16f, DESK_TOP / 16f, MAP_Z_LOW / 16f);
        pose.mulPose(Axis.XP.rotationDegrees(-90f));
        pose.mulPose(Axis.YP.rotationDegrees(180f));
        pose.scale(1 / 16f, -1 / 16f, 1 / 16f);

        // Live position and heading: the motion packet's copy when one has arrived, the update tag's
        // otherwise. Both describe the same train; the packet's is a fifth of a second fresher and is
        // not quantised to a block, which is the difference between a marker that creeps and one that
        // jumps every thirty-two blocks.
        AtcMotionCache.State motion = AtcMotionCache.get(be.getBlockPos());
        float trainX = motion == null ? be.trainX() : motion.x();
        float trainZ = motion == null ? be.trainZ() : motion.z();
        float headX = motion == null ? be.headingX() : motion.headX();
        float headZ = motion == null ? be.headingZ() : motion.headZ();

        // <b>Heading up, not north up.</b> A thumbnail that keeps north at the top makes the reader
        // do the turn in their head every time the railway curves, and at this size the turn is the
        // one thing they cannot check at a glance. So the picture turns instead: the heading always
        // runs up the plate, and the marker stays a fixed arrow pointing that way. What the plate
        // shows is still the whole neighbourhood - it is the neighbourhood that has been rotated.
        //
        // Before the train has ever moved there is no heading, and north up is what a paper chart on
        // a desk does; the first metre of travel turns it.
        float length = (float) Math.sqrt(headX * headX + headZ * headZ);
        float fe;
        float fs;
        if (length < 0.1f) {
            fe = 0f;
            fs = -1f;
        } else {
            fe = headX / length;
            fs = headZ / length;
        }

        // One scale for both axes. The picture used to be stretched sideways to fill a plate that is
        // wider than it is tall; a stretched picture cannot be rotated without skewing every curve on
        // it, so the stretch is gone. The extra width now simply shows more railway sideways, which
        // is what a wide plate is for.
        float scale = (halfH - 0.15f) / MAP_REACH;
        float shiftX = trainX - be.mapOrigin().getX();
        float shiftZ = trainZ - be.mapOrigin().getZ();

        if (count > 0) {
            for (int i = 0; i < count; i++) {
                float[] seg = RouteMap.segment(picture, i);
                // Offsets are from the capture's origin; the drawing is from the train. Subtract the
                // shift once, here, so the same numbers decide both where the piece goes and whether
                // it is the piece the engine is standing on.
                float aE = seg[0] - shiftX;
                float aS = seg[1] - shiftZ;
                float bE = seg[2] - shiftX;
                float bS = seg[3] - shiftZ;
                boolean own = nearOrigin(aE, aS, bE, bS);
                // <b>Cut at the plate, not tested against it.</b> Skipping a piece only when both of
                // its ends are outside leaves every piece that straddles the edge running out onto
                // the desk and up over the brass surround - which is what a railway wandering off
                // the panel looks like. A block entity renderer has no scissor of its own, so the
                // piece itself is shortened to the rectangle before it is drawn.
                if (!clip(plateX(aE, aS, fe, fs, cx, scale), plateY(aE, aS, fe, fs, cy, scale),
                        plateX(bE, bS, fe, fs, cx, scale), plateY(bE, bS, fe, fs, cy, scale),
                        left, top, right, bottom)) {
                    continue;
                }
                line(pose, buffer, CLIP[0], CLIP[1], CLIP[2], CLIP[3],
                        own ? OWN_WIDTH : OTHER_WIDTH, LIFT_TRACK,
                        own ? TRACK_OWN : TRACK_OTHER);
            }

            for (RouteMap.Station station : be.stationList()) {
                float e = station.dx() - shiftX;
                float s = station.dz() - shiftZ;
                float x = plateX(e, s, fe, fs, cx, scale);
                float y = plateY(e, s, fe, fs, cy, scale);
                float s0 = Math.max(left, x - 0.3f);
                float s1 = Math.min(right, x + 0.3f);
                float t0 = Math.max(top, y - 0.3f);
                float t1 = Math.min(bottom, y + 0.3f);
                if (s0 >= s1 || t0 >= t1) {
                    continue;
                }
                float[] colour = station.own() ? STATION_OWN : STATION_CREATE;
                rect(pose, buffer, s0, t0, s1, t1, LIFT_STATION,
                        colour[0], colour[1], colour[2], colour[3]);
            }
        }

        // The train's own footprint: one band per car, under the marker. A car is rigid, so the
        // band between its two outer bogeys is where it really is, curve and all.
        for (RouteMap.Car car : be.carList()) {
            if (!clip(plateX(car.dx0(), car.dz0(), fe, fs, cx, scale),
                    plateY(car.dx0(), car.dz0(), fe, fs, cy, scale),
                    plateX(car.dx1(), car.dz1(), fe, fs, cx, scale),
                    plateY(car.dx1(), car.dz1(), fe, fs, cy, scale),
                    left, top, right, bottom)) {
                continue;
            }
            line(pose, buffer, CLIP[0], CLIP[1], CLIP[2], CLIP[3], CAR_WIDTH, LIFT_CAR, OCCUPIED);
        }

        // The marker no longer turns with the heading: the plate does, so the arrow always points up
        // it. A marker that rotated on a fixed picture was saying the same thing twice, and the plate
        // turning is what makes the two agree at a glance.
        trainArrow(pose, buffer, cx, cy, length >= 0.1f);
        pose.popPose();
    }

    /**
     * The train's marker: an arrow up the plate, or a square while the heading is unknown.
     *
     * <p>Up the plate, always, because the plate is what turns rather than the marker. Its size is a
     * fraction of the panel rather than a number of blocks: a marker that scaled with the map would
     * vanish at a glance, and this one never does.
     */
    private static void trainArrow(PoseStack pose, MultiBufferSource buffer, float cx, float cy,
                                   boolean known) {
        if (!known) {
            rect(pose, buffer, cx - 0.22f, cy - 0.22f, cx + 0.22f, cy + 0.22f, LIFT_MARKER,
                    TRAIN_COLOR[0], TRAIN_COLOR[1], TRAIN_COLOR[2], TRAIN_COLOR[3]);
            return;
        }
        // Local y grows towards the far end of the plate, which is forward, so the point is at +y and
        // the shoulders are behind it.
        float tip = 0.78f;
        float back = 0.34f;
        float half = 0.38f;
        tri(pose, buffer, cx, cy + tip, cx - half, cy - back, cx + half, cy - back, LIFT_MARKER,
                TRAIN_COLOR);
    }

    /**
     * A block offset on the plate, with the heading turned up.
     *
     * <p>Two dot products and no trigonometry: the offset is projected onto the heading (how far
     * ahead of the train it lies) and onto the heading's right (how far to the side), and the picture
     * is drawn in that frame. Every segment, station and car goes through the same pair, so the whole
     * map turns as one drawing instead of each piece being spun on its own.
     *
     * <p>The signs come from the plate's own axes: its x grows towards the west and its y towards
     * the far end of the desk, while the {@code across} component runs to the reader's right.
     *
     * <p><b>{@code y} adds, it does not subtract.</b> The far end of the plate is where the train is
     * going - the number screen stands there - so "ahead of the train" has to move the drawing that
     * way. With the sign the other way round the whole picture came out turned half a circle: the
     * track the train had just run along went off the far edge and the line it was heading for was
     * behind the marker, which is why the arrow appeared to point at the driver instead of up the
     * plate.
     */
    private static float plateX(float east, float south, float fe, float fs, float cx, float scale) {
        return cx + (east * fs - south * fe) * scale;
    }

    private static float plateY(float east, float south, float fe, float fs, float cy, float scale) {
        return cy + (east * fe + south * fs) * scale;
    }

    /**
     * Scratch for {@link #clip}: a block entity renderer runs on the render thread, one call at a
     * time, and a fresh four-float array per segment per frame is garbage nobody needs.
     */
    private static final float[] CLIP = new float[4];

    /** Slop for a segment that is parallel to an edge of the rectangle. */
    private static final float PARALLEL = 1e-9f;

    /**
     * Shorten a segment to the rectangle, or return false when none of it is inside.
     *
     * <p>Liang-Barsky: the segment is parametrised from 0 to 1 and each of the four edges trims the
     * surviving range. The result is left in {@link #CLIP}, ordered as {@code {x0, y0, x1, y1}}.
     *
     * <p>Written out four times rather than looped over arrays, because the alternative is two
     * small arrays per segment per frame to express four lines of arithmetic.
     */
    private static boolean clip(float ax, float ay, float bx, float by,
                                float left, float top, float right, float bottom) {
        float dx = bx - ax;
        float dy = by - ay;
        float t0 = 0f;
        float t1 = 1f;

        // x >= left
        float p = -dx;
        float q = ax - left;
        if (Math.abs(p) < PARALLEL) {
            if (q < 0f) {
                return false;
            }
        } else {
            float r = q / p;
            if (p < 0f) {
                if (r > t1) {
                    return false;
                }
                if (r > t0) {
                    t0 = r;
                }
            } else {
                if (r < t0) {
                    return false;
                }
                if (r < t1) {
                    t1 = r;
                }
            }
        }
        // x <= right
        p = dx;
        q = right - ax;
        if (Math.abs(p) < PARALLEL) {
            if (q < 0f) {
                return false;
            }
        } else {
            float r = q / p;
            if (p < 0f) {
                if (r > t1) {
                    return false;
                }
                if (r > t0) {
                    t0 = r;
                }
            } else {
                if (r < t0) {
                    return false;
                }
                if (r < t1) {
                    t1 = r;
                }
            }
        }
        // y >= top
        p = -dy;
        q = ay - top;
        if (Math.abs(p) < PARALLEL) {
            if (q < 0f) {
                return false;
            }
        } else {
            float r = q / p;
            if (p < 0f) {
                if (r > t1) {
                    return false;
                }
                if (r > t0) {
                    t0 = r;
                }
            } else {
                if (r < t0) {
                    return false;
                }
                if (r < t1) {
                    t1 = r;
                }
            }
        }
        // y <= bottom
        p = dy;
        q = bottom - ay;
        if (Math.abs(p) < PARALLEL) {
            if (q < 0f) {
                return false;
            }
        } else {
            float r = q / p;
            if (p < 0f) {
                if (r > t1) {
                    return false;
                }
                if (r > t0) {
                    t0 = r;
                }
            } else {
                if (r < t0) {
                    return false;
                }
                if (r < t1) {
                    t1 = r;
                }
            }
        }

        CLIP[0] = ax + t0 * dx;
        CLIP[1] = ay + t0 * dy;
        CLIP[2] = ax + t1 * dx;
        CLIP[3] = ay + t1 * dy;
        return true;
    }

    /**
     * Whether a piece passes close enough to the train to be the line it stands on.
     *
     * <p>Distance to the piece, not to its ends: the engine sits somewhere along a piece, so the
     * nearest point is usually in its middle. The reach is deliberately small - a neighbouring road
     * in a yard can be one or two blocks beside it, and that road is exactly what must stay in the
     * other, dimmer weight.
     */
    private static boolean nearOrigin(float ax, float az, float bx, float bz) {
        float dx = bx - ax;
        float dz = bz - az;
        float length2 = dx * dx + dz * dz;
        float t = length2 < 1e-6f ? 0f : -(ax * dx + az * dz) / length2;
        t = Math.max(0f, Math.min(1f, t));
        float px = ax + dx * t;
        float pz = az + dz * t;
        return px * px + pz * pz <= OWN_REACH * OWN_REACH;
    }

    /**
     * One thin quad between two points, in the plane the caller has already set up.
     *
     * <p>Lifted by a negative z, because in the desk's plane the normal points along the world's
     * down: a positive offset would sink the drawing into the desk and the surface would swallow it.
     */
    private static void line(PoseStack pose, MultiBufferSource buffer,
                             float x0, float y0, float x1, float y1, float width, float lift,
                             float[] colour) {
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
        vc.addVertex(matrix, x0 + nx, y0 + ny, lift).setColor(colour[0], colour[1], colour[2], colour[3]);
        vc.addVertex(matrix, x1 + nx, y1 + ny, lift).setColor(colour[0], colour[1], colour[2], colour[3]);
        vc.addVertex(matrix, x1 - nx, y1 - ny, lift).setColor(colour[0], colour[1], colour[2], colour[3]);
        vc.addVertex(matrix, x0 - nx, y0 - ny, lift).setColor(colour[0], colour[1], colour[2], colour[3]);
    }

    /** One flat coloured triangle in the plane the caller has already set up, in model units. */
    private static void tri(PoseStack pose, MultiBufferSource buffer,
                            float x0, float y0, float x1, float y1, float x2, float y2,
                            float lift, float[] colour) {
        VertexConsumer vc = buffer.getBuffer(RenderType.debugQuads());
        Matrix4f matrix = pose.last().pose();
        vc.addVertex(matrix, x0, y0, lift).setColor(colour[0], colour[1], colour[2], colour[3]);
        vc.addVertex(matrix, x1, y1, lift).setColor(colour[0], colour[1], colour[2], colour[3]);
        vc.addVertex(matrix, x2, y2, lift).setColor(colour[0], colour[1], colour[2], colour[3]);
        vc.addVertex(matrix, x2, y2, lift).setColor(colour[0], colour[1], colour[2], colour[3]);
    }

    /** One flat coloured rectangle in the plane the caller has already set up, in model units. */
    private static void rect(PoseStack pose, MultiBufferSource buffer,
                             float x0, float y0, float x1, float y1, float lift,
                             float r, float g, float b, float a) {
        VertexConsumer vc = buffer.getBuffer(RenderType.debugQuads());
        Matrix4f matrix = pose.last().pose();
        vc.addVertex(matrix, x0, y1, lift).setColor(r, g, b, a);
        vc.addVertex(matrix, x1, y1, lift).setColor(r, g, b, a);
        vc.addVertex(matrix, x1, y0, lift).setColor(r, g, b, a);
        vc.addVertex(matrix, x0, y0, lift).setColor(r, g, b, a);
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
