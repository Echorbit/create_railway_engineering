package com.echorbit.railwayengineering.client;

import com.echorbit.railwayengineering.logic.rail.RouteMap;
import com.echorbit.railwayengineering.menu.AtcMenu;
import com.mojang.blaze3d.vertex.VertexConsumer;
import java.util.List;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.network.chat.Component;
import net.minecraft.world.entity.player.Inventory;
import org.joml.Matrix4f;

/**
 * The ATC window: the track around the train, the places on it, and where the train is now.
 *
 * <p><b>The picture arrives with the window.</b> The client has no track graph, so everything drawn
 * here comes from the packet that opened the window: flat segments in blocks relative to a known
 * origin, and a short list of stations in the same coordinates. Nothing here walks a graph or asks a
 * block entity for anything - the window is a reader, and the server is the only writer.
 *
 * <p><b>The dot moves, the picture does not.</b> The picture was taken where the unit stood when the
 * window opened; the train keeps going. The origin and the train's current block travel in data
 * slots, so the marker slides across a picture that stays put until the map itself is rebuilt. That
 * is the difference between a map and a camera, and it is the one a driver wants: the line ahead is
 * in the same place from frame to frame.
 *
 * <p><b>Square, because the ground is.</b> The map is drawn one pixel per block over a square of
 * ground, with east to the right and south down. Stretching it to fill a wider panel would put a
 * curve where there is a corner.
 */
public class AtcScreen extends AbstractContainerScreen<AtcMenu> {

    private static final int OUTLINE = 0xFF04090D;
    private static final int FACE = 0xFF16232E;
    private static final int FACE_LIGHT = 0xFF1E3040;
    private static final int EDGE = 0xFF2C4257;
    private static final int TEXT = 0xFFD9E6F2;
    private static final int QUIET = 0xFF8FA6BC;
    private static final int ACCENT = 0xFF6FA8FF;
    private static final int TRACK = 0xFF5B93B8;
    private static final int GRID = 0xFF1B2C3A;
    private static final int STATION = 0xFFFFD24A;
    private static final int STATION_OWN = 0xFF8FD2E8;
    private static final int TRAIN = 0xFFDCEBFF;
    private static final int MAP_BACK = 0xFF0B1620;

    /** Which station row the pointer picked, or -1. */
    private int picked = -1;

    public AtcScreen(AtcMenu menu, Inventory inventory, Component title) {
        super(menu, inventory, title);
        this.imageWidth = AtcMenu.WIDTH;
        this.imageHeight = AtcMenu.HEIGHT;
    }

    @Override
    protected void renderBg(GuiGraphics graphics, float partialTick, int mouseX, int mouseY) {
        int x0 = leftPos;
        int y0 = topPos;
        graphics.fill(x0 - 1, y0 - 1, x0 + imageWidth + 1, y0 + imageHeight + 1, OUTLINE);
        graphics.fill(x0, y0, x0 + imageWidth, y0 + imageHeight, FACE);
        graphics.fill(x0, y0, x0 + imageWidth, y0 + 22, FACE_LIGHT);
        graphics.fill(x0, y0 + 22, x0 + imageWidth, y0 + 23, EDGE);

        // The picture's own frame, sunk into the panel.
        graphics.fill(ax(AtcMenu.MAP_X) - 1, ay(AtcMenu.MAP_Y) - 1,
                ax(AtcMenu.MAP_X) + AtcMenu.MAP_SIZE + 1,
                ay(AtcMenu.MAP_Y) + AtcMenu.MAP_SIZE + 1, EDGE);
        graphics.fill(ax(AtcMenu.MAP_X), ay(AtcMenu.MAP_Y),
                ax(AtcMenu.MAP_X) + AtcMenu.MAP_SIZE,
                ay(AtcMenu.MAP_Y) + AtcMenu.MAP_SIZE, MAP_BACK);
        grid(graphics);
        track(graphics);
        stations(graphics);
        train(graphics);

        graphics.fill(ax(AtcMenu.MAP_X), ay(AtcMenu.FOOT_Y) - 6,
                ax(AtcMenu.WIDTH - AtcMenu.MAP_X), ay(AtcMenu.FOOT_Y) - 5, EDGE);
    }

    /** One faint line every 32 blocks, so the scale is readable without a ruler. */
    private void grid(GuiGraphics graphics) {
        for (int blocks = -96; blocks <= 96; blocks += 32) {
            int x = Math.round(px(blocks));
            int y = Math.round(py(blocks));
            if (x > ax(AtcMenu.MAP_X) && x < ax(AtcMenu.MAP_X) + AtcMenu.MAP_SIZE) {
                graphics.fill(x, ay(AtcMenu.MAP_Y), x + 1,
                        ay(AtcMenu.MAP_Y) + AtcMenu.MAP_SIZE, GRID);
            }
            if (y > ay(AtcMenu.MAP_Y) && y < ay(AtcMenu.MAP_Y) + AtcMenu.MAP_SIZE) {
                graphics.fill(ax(AtcMenu.MAP_X), y,
                        ax(AtcMenu.MAP_X) + AtcMenu.MAP_SIZE, y + 1, GRID);
            }
        }
    }

    /**
     * The track, one short quad per segment.
     *
     * <p>Batched into the GUI's own render type rather than drawn with a fill per pixel: a picture
     * of a hundred and sixty segments redrawn twenty times a second is thousands of vertices either
     * way, and this way it is one pass instead of one draw call per square.
     */
    private void track(GuiGraphics graphics) {
        byte[] picture = menu.map();
        int count = RouteMap.segments(picture);
        if (count == 0) {
            return;
        }
        Matrix4f matrix = graphics.pose().last().pose();
        VertexConsumer vertices = graphics.bufferSource().getBuffer(RenderType.gui());
        for (int i = 0; i < count; i++) {
            float[] seg = RouteMap.segment(picture, 1 + i * 4);
            float x0 = px(seg[0]);
            float y0 = py(seg[1]);
            float x1 = px(seg[2]);
            float y1 = py(seg[3]);
            strip(vertices, matrix, x0, y0, x1, y1, TRACK);
        }
        graphics.flush();
    }

    /** A one-pixel wide quad between two points, already in screen pixels. */
    private static void strip(VertexConsumer vertices, Matrix4f matrix, float x0, float y0,
                              float x1, float y1, int argb) {
        float dx = x1 - x0;
        float dy = y1 - y0;
        float length = (float) Math.sqrt(dx * dx + dy * dy);
        if (length < 0.01f) {
            return;
        }
        float nx = -dy / length * 0.5f;
        float ny = dx / length * 0.5f;
        int r = argb >> 16 & 0xFF;
        int g = argb >> 8 & 0xFF;
        int b = argb & 0xFF;
        int a = argb >>> 24;
        vertices.addVertex(matrix, x0 + nx, y0 + ny, 0).setColor(r, g, b, a);
        vertices.addVertex(matrix, x1 + nx, y1 + ny, 0).setColor(r, g, b, a);
        vertices.addVertex(matrix, x1 - nx, y1 - ny, 0).setColor(r, g, b, a);
        vertices.addVertex(matrix, x0 - nx, y0 - ny, 0).setColor(r, g, b, a);
    }

    /** Station markers: a small square, filled for this mod's stops and hollow for Create's. */
    private void stations(GuiGraphics graphics) {
        List<RouteMap.Station> list = menu.stations();
        for (int i = 0; i < list.size(); i++) {
            RouteMap.Station station = list.get(i);
            int x = Math.round(px(station.dx()));
            int y = Math.round(py(station.dz()));
            int colour = station.own() ? STATION_OWN : STATION;
            if (i == picked) {
                graphics.fill(x - 4, y - 4, x + 4, y + 4, 0x44000000 | (colour & 0xFFFFFF));
                graphics.fill(x - 3, y - 3, x + 3, y + 3, colour);
            } else if (station.own()) {
                graphics.fill(x - 2, y - 2, x + 2, y + 2, colour);
            } else {
                graphics.fill(x - 2, y - 2, x + 2, y + 2, colour);
                graphics.fill(x - 1, y - 1, x + 1, y + 1, MAP_BACK);
            }
        }
    }

    /** The train: a cross, because a square at this scale is where the lines already are. */
    private void train(GuiGraphics graphics) {
        int x = Math.round(px(menu.trainX() - menu.originX()));
        int y = Math.round(py(menu.trainZ() - menu.originZ()));
        int inside = ax(AtcMenu.MAP_X) + AtcMenu.MAP_SIZE;
        int bottom = ay(AtcMenu.MAP_Y) + AtcMenu.MAP_SIZE;
        if (x < ax(AtcMenu.MAP_X) - 3 || x > inside + 3 || y < ay(AtcMenu.MAP_Y) - 3
                || y > bottom + 3) {
            return;
        }
        graphics.fill(x - 4, y, x + 5, y + 1, TRAIN);
        graphics.fill(x, y - 4, x + 1, y + 5, TRAIN);
    }

    @Override
    public void render(GuiGraphics graphics, int mouseX, int mouseY, float partialTick) {
        super.render(graphics, mouseX, mouseY, partialTick);
        title(graphics);
        heading(graphics);
        list(graphics, mouseX, mouseY);
        foot(graphics);
    }

    private void title(GuiGraphics graphics) {
        graphics.drawString(font, Component.translatable(
                "create_railway_engineering.atc.window.title"), ax(8), ay(6), TEXT, false);
        String role = switch (menu.role()) {
            case 1 -> Component.translatable("create_railway_engineering.atc.window.role.lead")
                    .getString();
            case 2 -> Component.translatable("create_railway_engineering.atc.window.role.leadFar")
                    .getString();
            case 3 -> Component.translatable("create_railway_engineering.atc.window.role.helper")
                    .getString();
            default -> Component.translatable("create_railway_engineering.atc.window.role.none")
                    .getString();
        };
        int width = font.width(role);
        graphics.drawString(font, role, ax(imageWidth) - 8 - width, ay(6), ACCENT, false);
    }

    /** The train number, under the title: the same string the glass scrolls. */
    private void heading(GuiGraphics graphics) {
        String label = menu.label();
        if (label.isEmpty()) {
            return;
        }
        int room = imageWidth - 16;
        if (font.width(label) > room) {
            label = font.plainSubstrByWidth(label, room - font.width("...")) + "...";
        }
        graphics.drawString(font, label, ax(8), ay(12), QUIET, false);
    }

    private void list(GuiGraphics graphics, int mouseX, int mouseY) {
        List<RouteMap.Station> list = menu.stations();
        if (list.isEmpty()) {
            graphics.drawString(font, Component.translatable(
                            "create_railway_engineering.atc.window.noStations"),
                    ax(AtcMenu.LIST_X), ay(AtcMenu.LIST_Y), QUIET, false);
            return;
        }
        int room = imageWidth - AtcMenu.LIST_X - 8;
        for (int i = 0; i < list.size() && i < AtcMenu.LIST_ROWS; i++) {
            RouteMap.Station station = list.get(i);
            int y = ay(AtcMenu.LIST_Y + i * AtcMenu.LIST_STEP);
            boolean over = isOver(ax(AtcMenu.LIST_X) - 2, y - 1, room + 4,
                    AtcMenu.LIST_STEP, mouseX, mouseY);
            if (over) {
                graphics.fill(ax(AtcMenu.LIST_X) - 2, y - 1,
                        ax(AtcMenu.LIST_X) + room + 2, y + AtcMenu.LIST_STEP - 1, FACE_LIGHT);
            }
            int dotX = ax(AtcMenu.LIST_X);
            int colour = station.own() ? STATION_OWN : STATION;
            graphics.fill(dotX, y + 3, dotX + 4, y + 7, colour);
            String name = font.plainSubstrByWidth(station.name(), room - 8);
            graphics.drawString(font, name, ax(AtcMenu.LIST_X + 7), y, over ? TEXT : QUIET, false);
        }
    }

    private void foot(GuiGraphics graphics) {
        double speed = menu.speedMps();
        String where = Component.translatable("create_railway_engineering.atc.window.position",
                menu.trainX(), menu.trainZ()).getString();
        String moving = Double.isNaN(speed)
                ? Component.translatable("create_railway_engineering.atc.window.stopped").getString()
                : Component.translatable("create_railway_engineering.atc.window.speed",
                        String.format(java.util.Locale.ROOT, "%.1f", Math.abs(speed) * 3.6))
                .getString();
        graphics.drawString(font, where, ax(8), ay(AtcMenu.FOOT_Y), QUIET, false);
        graphics.drawString(font, moving, ax(8) + 96, ay(AtcMenu.FOOT_Y), QUIET, false);

        if (picked >= 0 && picked < menu.stations().size()) {
            RouteMap.Station station = menu.stations().get(picked);
            graphics.drawString(font, Component.translatable(
                            "create_railway_engineering.atc.window.picked",
                            station.name(),
                            Math.round(station.distance())).getString(),
                    ax(8), ay(AtcMenu.FOOT_Y + 11), TEXT, false);
        } else {
            graphics.drawString(font, Component.translatable(
                            "create_railway_engineering.atc.window.hint").getString(),
                    ax(8), ay(AtcMenu.FOOT_Y + 11), QUIET, false);
        }
    }

    @Override
    public boolean mouseClicked(double mouseX, double mouseY, int button) {
        if (button == 0) {
            // The list first: it is the precise way to pick a place. Then the picture, where a click
            // near a marker means that marker - the station is the only thing on it worth clicking.
            List<RouteMap.Station> list = menu.stations();
            for (int i = 0; i < list.size() && i < AtcMenu.LIST_ROWS; i++) {
                int y = ay(AtcMenu.LIST_Y + i * AtcMenu.LIST_STEP);
                if (isOver(ax(AtcMenu.LIST_X) - 2, y - 1, imageWidth - AtcMenu.LIST_X - 4,
                        AtcMenu.LIST_STEP, mouseX, mouseY)) {
                    picked = picked == i ? -1 : i;
                    return true;
                }
            }
            if (isOver(ax(AtcMenu.MAP_X), ay(AtcMenu.MAP_Y), AtcMenu.MAP_SIZE, AtcMenu.MAP_SIZE,
                    mouseX, mouseY)) {
                picked = nearestOnMap(mouseX, mouseY);
                // A click on the picture is a click on the picture even when it misses a marker:
                // letting it fall through would press whatever is behind the window.
                return true;
            }
        }
        return super.mouseClicked(mouseX, mouseY, button);
    }

    /** The station whose marker the click landed closest to, within six pixels, or -1. */
    private int nearestOnMap(double mouseX, double mouseY) {
        List<RouteMap.Station> list = menu.stations();
        int best = -1;
        double bestDistance = 6.0 * 6.0;
        for (int i = 0; i < list.size(); i++) {
            double dx = px(list.get(i).dx()) - mouseX;
            double dy = py(list.get(i).dz()) - mouseY;
            double distance = dx * dx + dy * dy;
            if (distance < bestDistance) {
                bestDistance = distance;
                best = i;
            }
        }
        return best;
    }

    /**
     * Track picture coordinates to screen pixels.
     *
     * <p>East is right and south is down, one pixel per block at the picture's scale: the map is
     * {@link #imageWidth} wide for {@code 2 * RADIUS} blocks, so the ratio is applied and nothing is
     * stretched to the frame.
     */
    private float px(double blocks) {
        return ax(AtcMenu.MAP_X) + AtcMenu.MAP_SIZE / 2f
                + (float) (blocks / RouteMap.RADIUS) * (AtcMenu.MAP_SIZE / 2f);
    }

    private float py(double blocks) {
        return ay(AtcMenu.MAP_Y) + AtcMenu.MAP_SIZE / 2f
                + (float) (blocks / RouteMap.RADIUS) * (AtcMenu.MAP_SIZE / 2f);
    }

    private int ax(int x) {
        return leftPos + x;
    }

    private int ay(int y) {
        return topPos + y;
    }

    private static boolean isOver(int x, int y, int width, int height, double mouseX,
                                  double mouseY) {
        return mouseX >= x && mouseX < x + width && mouseY >= y && mouseY < y + height;
    }

    /**
     * Nothing is drawn in the label pass: the window's own title, role and readouts are drawn in
     * {@link #render} because they are not labels on a container, they are the instrument.
     */
    @Override
    protected void renderLabels(GuiGraphics graphics, int mouseX, int mouseY) {
    }

    @Override
    public boolean isPauseScreen() {
        // The train keeps running while the dispatcher looks at the map; pausing would freeze a
        // picture that is meant to show it moving.
        return false;
    }
}
