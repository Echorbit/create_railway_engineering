package com.echorbit.railwayengineering.client;

import com.echorbit.railwayengineering.CreateRailwayEngineering;
import java.util.Iterator;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import net.minecraft.ChatFormatting;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.MutableComponent;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.RenderGuiEvent;

/**
 * The line across the top of the screen that says which stop the train is coming up to.
 *
 * <p><b>A sign, not a brake.</b> A stop marker used to stop every train that came within two hundred
 * blocks of it, which made passing a platform an argument with the marker. Now it marks a place, and
 * the only thing that has to happen on approach is that the driver is told where the train is about
 * to be - the decision to stop is the timetable's, or the driver's, and neither is this class.
 *
 * <p><b>Distance is carried along the direction of travel, not as a crow-flight radius.</b> Ten
 * metres ahead and ten metres behind are the same circle, and a notice that says "30 m ahead" while
 * the platform recedes behind the train is worse than no notice. The console measures the projection
 * onto the train's own heading; a negative number is "past", and it is printed as such for a moment
 * before the notice clears.
 *
 * <p><b>Shown only near the console that sent it.</b> Several trains can be running at once, each
 * pushing its own notice, and the map holds all of them keyed by console position. Drawing every one
 * would put three platform names on a driver's screen; the one drawn is the console this player is
 * actually standing at.
 */
@EventBusSubscriber(modid = CreateRailwayEngineering.MODID, value = Dist.CLIENT)
public final class ApproachNotice {

    /** How long a notice stays up without being refreshed, in milliseconds. */
    private static final long STALE_MS = 700;

    /** How far the player may be from the console and still be shown its notice, in blocks. */
    private static final double SHOW_WITHIN = 64.0;

    /** Distance at which the notice stops saying plain white, in blocks. */
    private static final double WARN = 120.0;
    private static final double CLOSE = 40.0;
    private static final double ARRIVING = 10.0;

    private static final int PAD_X = 6;
    private static final int PAD_Y = 4;
    private static final int TOP = 34;

    private static final int PLATE = 0x90000000;
    private static final int EDGE = 0x40FFFFFF;
    private static final int PLAIN = 0xFFE8EFF7;
    private static final int NEAR = 0xFFFFD24A;
    private static final int AT = 0xFFFF7A5C;
    private static final int PAST = 0xFF8FA6BC;

    /** Console position to the last thing it said. Written from the network thread. */
    private static final Map<BlockPos, Notice> NOTICES = new ConcurrentHashMap<>();

    private record Notice(String name, int lane, int lanes, float along, long at) {
    }

    private ApproachNotice() {
    }

    /** Entry point for {@code StationApproachPayload}; an empty name takes the notice down. */
    public static void put(BlockPos pos, String name, int lane, int lanes, float along) {
        if (name == null || name.isEmpty()) {
            NOTICES.remove(pos);
            return;
        }
        NOTICES.put(pos, new Notice(name, lane, lanes, along, System.currentTimeMillis()));
    }

    /** Forget everything, for leaving a world. */
    public static void clear() {
        NOTICES.clear();
    }

    @SubscribeEvent
    public static void onRenderGui(RenderGuiEvent.Post event) {
        Minecraft minecraft = Minecraft.getInstance();
        if (minecraft.player == null || minecraft.level == null || minecraft.screen != null
                || minecraft.options.hideGui) {
            return;
        }
        long now = System.currentTimeMillis();
        Notice shown = null;
        double best = Double.MAX_VALUE;
        for (Iterator<Map.Entry<BlockPos, Notice>> it = NOTICES.entrySet().iterator();
                it.hasNext(); ) {
            Map.Entry<BlockPos, Notice> entry = it.next();
            if (now - entry.getValue().at() > STALE_MS) {
                it.remove();
                continue;
            }
            double away = entry.getKey().distSqr(minecraft.player.blockPosition());
            if (away < best && away <= SHOW_WITHIN * SHOW_WITHIN) {
                best = away;
                shown = entry.getValue();
            }
        }
        if (shown == null) {
            return;
        }
        draw(event.getGuiGraphics(), minecraft.font, shown, minecraft.getWindow()
                .getGuiScaledWidth());
    }

    private static void draw(GuiGraphics graphics, Font font, Notice notice, int screenWidth) {
        boolean past = notice.along() < 0;
        // <b>Which lane of how many.</b> A station with four roads can be approached on any of them,
        // and "lane 2" alone does not say whether that is the second road of two or the second of
        // four - which is the whole question a driver has when the platforms are side by side. The
        // index counts them once, for the station, across the tracks rather than along them.
        boolean several = notice.lanes() > 1;
        MutableComponent line = Component.translatable(past
                ? several ? "create_railway_engineering.approach.passed.of"
                        : "create_railway_engineering.approach.passed"
                : several ? "create_railway_engineering.approach.ahead.of"
                        : "create_railway_engineering.approach.ahead",
                several ? new Object[]{notice.name(), notice.lane(), notice.lanes()}
                        : new Object[]{notice.name(), notice.lane()});

        String metres = past ? "" : Math.round(notice.along()) + " m";
        int lineWidth = font.width(line);
        int metresWidth = metres.isEmpty() ? 0 : font.width(metres);
        int gap = metres.isEmpty() ? 0 : 10;
        int inner = lineWidth + gap + metresWidth;

        int width = inner + PAD_X * 2;
        int height = 8 + PAD_Y * 2;
        int x = (screenWidth - width) / 2;
        int y = TOP;

        graphics.fill(x, y, x + width, y + height, PLATE);
        graphics.fill(x, y, x + width, y + 1, EDGE);
        graphics.fill(x, y + height - 1, x + width, y + height, EDGE);
        graphics.fill(x, y, x + 1, y + height, EDGE);
        graphics.fill(x + width - 1, y, x + width, y + height, EDGE);

        int colour = colourOf(notice);
        graphics.drawString(font, line, x + PAD_X, y + PAD_Y, colour, true);
        if (!metres.isEmpty()) {
            graphics.drawString(font, metres, x + PAD_X + lineWidth + gap, y + PAD_Y, colour, true);
        }
    }

    /**
     * What colour the notice paints: white on a distant approach, then yellow as the platform comes
     * up, then red at the point where the brakes have to be on already. Past stops are grey - it is
     * information, not a fault.
     */
    private static int colourOf(Notice notice) {
        if (notice.along() < 0) {
            return PAST;
        }
        if (notice.along() <= ARRIVING) {
            return AT;
        }
        if (notice.along() <= CLOSE) {
            return NEAR;
        }
        return notice.along() <= WARN ? 0xFFFFD24A : PLAIN;
    }
}
