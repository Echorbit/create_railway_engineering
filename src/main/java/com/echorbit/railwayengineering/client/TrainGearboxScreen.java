package com.echorbit.railwayengineering.client;

import com.echorbit.railwayengineering.menu.TrainGearboxMenu;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen;
import net.minecraft.network.chat.Component;
import net.minecraft.world.entity.player.Inventory;

/**
 * The gearbox panel: one speed dial spanning both directions, three readouts, one state line.
 *
 * <p><b>Drawn in vanilla's container palette</b> like the rest of this mod's screens: the panel opens
 * over a world the player is standing in, next to other panels that are all {@code #C6C6C6}.
 *
 * <p><b>The dial is a track with a brass cursor, not a vanilla slider.</b> Vanilla's slider sprite is
 * a near-black groove meant for the dark options background; on a grey face it reads as a hole. The
 * track here is a shallow notch in the panel with a centre tick, because the one thing a player must
 * be able to find on this control is the point that means "hold still".
 *
 * <p><b>The dial writes once, on release.</b> Dragging previews locally and the packet is sent when
 * the button comes up: the gearbox rebuilds kinetic state when its speed changes, and twenty writes a
 * second would have it rebuilding twenty times a second for no benefit.
 */
public class TrainGearboxScreen extends AbstractContainerScreen<TrainGearboxMenu> {

    private static final int OUTLINE = 0xFF000000;
    private static final int HIGHLIGHT = 0xFFFFFFFF;
    private static final int SHADOW = 0xFF555555;
    private static final int FACE = 0xFFC6C6C6;
    private static final int TEXT = 0xFF404040;

    private static final int TRACK_DARK = 0xFF6E6E6E;
    private static final int TRACK_LIGHT = 0xFF9A9A9A;

    private static final int BRASS_OUTLINE = 0xFF2A1408;
    private static final int BRASS_LIGHT = 0xFFE9D7BC;
    private static final int BRASS = 0xFFCEA05A;
    private static final int INK = 0xFF5A3620;

    /** State colours: running is blue (this is a machine, not a hint), trouble is red. */
    private static final int RUNNING = 0xFF22409B;
    private static final int TROUBLE = 0xFF9B2020;
    private static final int IDLE = 0xFF404040;

    /** True while the pointer is held on the dial. */
    private boolean dragging;

    public TrainGearboxScreen(TrainGearboxMenu menu, Inventory inventory, Component title) {
        super(menu, inventory, title);
        this.imageWidth = TrainGearboxMenu.WIDTH;
        this.imageHeight = TrainGearboxMenu.HEIGHT;
    }

    @Override
    protected void renderBg(GuiGraphics graphics, float partialTick, int mouseX, int mouseY) {
        panel(graphics, leftPos, topPos, TrainGearboxMenu.WIDTH, TrainGearboxMenu.HEIGHT);
        track(graphics);
        cursor(graphics);
    }

    @Override
    protected void renderLabels(GuiGraphics graphics, int mouseX, int mouseY) {
        graphics.drawString(this.font, this.title, 8, 6, TEXT, false);

        row(graphics, "create_railway_engineering.gearbox.target", mps(this.menu.targetMps()),
                TrainGearboxMenu.ROW_TARGET_Y);
        row(graphics, "create_railway_engineering.gearbox.actual", mps(this.menu.actualMps()),
                TrainGearboxMenu.ROW_ACTUAL_Y);
        row(graphics, "create_railway_engineering.gearbox.output",
                Component.translatable("create_railway_engineering.gearbox.rpm",
                        Math.round(Math.abs(this.menu.rpm()))),
                TrainGearboxMenu.ROW_OUTPUT_Y);
        row(graphics, "create_railway_engineering.gearbox.supply",
                Component.translatable("create_railway_engineering.gearbox.supply.value",
                        Math.round(this.menu.supplyStress()),
                        Math.round(this.menu.supplyCapacity())),
                TrainGearboxMenu.ROW_SUPPLY_Y);
        row(graphics, "create_railway_engineering.gearbox.power",
                Component.translatable("create_railway_engineering.gearbox.percent",
                        this.menu.powerLoad()),
                TrainGearboxMenu.ROW_POWER_Y);
        row(graphics, "create_railway_engineering.gearbox.limit", mps(this.menu.theoreticalMps()),
                TrainGearboxMenu.ROW_LIMIT_Y);
        state(graphics, TrainGearboxMenu.ROW_STATE_Y);
    }

    /**
     * The state line, most urgent first.
     *
     * <p>An overload outranks everything: it is the one condition where the train will not move no
     * matter what the dial says, and a player who changed the setting and saw nothing happen needs to
     * be told why on the panel rather than from the goggles overlay.
     */
    private void state(GuiGraphics graphics, int y) {
        Component caption = Component.translatable("create_railway_engineering.gearbox.state");
        graphics.drawString(this.font, caption, 12, y, TEXT, false);

        Component value;
        int colour;
        if (this.menu.overloaded()) {
            value = Component.translatable("create_railway_engineering.gearbox.state.overloaded");
            colour = TROUBLE;
        } else if (this.menu.held()) {
            value = Component.translatable("create_railway_engineering.gearbox.state.held");
            colour = TROUBLE;
        } else if (this.menu.bogeys() == 0) {
            value = Component.translatable("create_railway_engineering.gearbox.state.no_bogeys");
            colour = IDLE;
        } else if (this.menu.clutchOpen()) {
            // The handle is centred: the drive is off and so is the capacity chain. Saying so is
            // more useful than "standby", which would leave the driver wondering what to do next.
            value = Component.translatable("create_railway_engineering.gearbox.state.neutral");
            colour = IDLE;
        } else if (this.menu.targetMps() == 0) {
            value = Component.translatable("create_railway_engineering.gearbox.state.standby");
            colour = IDLE;
        } else {
            value = Component.translatable("create_railway_engineering.gearbox.state.cruising",
                    this.menu.bogeys());
            colour = RUNNING;
        }
        graphics.drawString(this.font, value,
                TrainGearboxMenu.WIDTH - 12 - this.font.width(value), y, colour, false);
    }

    /** A caption on the left and a brass plate on the right, sharing one line. */
    private void row(GuiGraphics graphics, String captionKey, Component value, int y) {
        Component caption = Component.translatable(captionKey);
        graphics.drawString(this.font, caption, 12, y, TEXT, false);

        int width = this.font.width(value) + 6;
        int x = TrainGearboxMenu.WIDTH - 12 - width;
        plate(graphics, x, y - 2, width, 12);
        graphics.drawString(this.font, value, x + 3, y, INK, false);
    }

    private static Component mps(double value) {
        return Component.translatable("create_railway_engineering.gearbox.mps",
                Component.literal(String.format(java.util.Locale.ROOT, "%.1f", value)));
    }

    /** The notch the cursor rides in, with a taller tick at the centre for "hold still". */
    private void track(GuiGraphics graphics) {
        int x = leftPos + TrainGearboxMenu.SLIDER_X;
        int y = topPos + TrainGearboxMenu.SLIDER_Y;
        int w = TrainGearboxMenu.SLIDER_W;
        int h = TrainGearboxMenu.SLIDER_H;

        graphics.fill(x, y, x + w, y + h, TRACK_DARK);
        graphics.fill(x, y, x + w, y + 1, SHADOW);
        graphics.fill(x + 1, y + h - 2, x + w - 1, y + h - 1, TRACK_LIGHT);

        int centre = x + w / 2;
        graphics.fill(centre, y - 2, centre + 1, y + h + 2, OUTLINE);
        graphics.fill(centre - 1, y - 2, centre, y + h + 2, HIGHLIGHT);
    }

    /** A brass cursor with a one pixel ink line for the pointer. */
    private void cursor(GuiGraphics graphics) {
        int x = cursorX();
        int y = topPos + TrainGearboxMenu.SLIDER_Y;
        int h = TrainGearboxMenu.SLIDER_H;

        graphics.fill(x - 4, y - 2, x + 5, y + h + 2, BRASS_OUTLINE);
        graphics.fill(x - 3, y - 1, x + 4, y + h + 1, BRASS);
        graphics.fill(x - 3, y - 1, x + 4, y, BRASS_LIGHT);
        graphics.fill(x, y, x + 1, y + h, INK);
    }

    private int cursorX() {
        double max = TrainGearboxMenu.MAX_MPS;
        double clamped = Math.max(-max, Math.min(max, this.menu.targetMps()));
        double fraction = (clamped + max) / (max * 2);
        return leftPos + TrainGearboxMenu.SLIDER_X
                + (int) Math.round(fraction * TrainGearboxMenu.SLIDER_W);
    }

    @Override
    public boolean mouseClicked(double mouseX, double mouseY, int button) {
        if (button == 0 && overTrack(mouseX, mouseY)) {
            dragging = true;
            this.menu.previewTarget(valueAt(mouseX));
            return true;
        }
        return super.mouseClicked(mouseX, mouseY, button);
    }

    @Override
    public boolean mouseDragged(double mouseX, double mouseY, int button, double dragX, double dragY) {
        if (dragging) {
            this.menu.previewTarget(valueAt(mouseX));
            return true;
        }
        return super.mouseDragged(mouseX, mouseY, button, dragX, dragY);
    }

    @Override
    public boolean mouseReleased(double mouseX, double mouseY, int button) {
        if (dragging) {
            dragging = false;
            // One packet per gesture, on release.
            this.menu.setTarget(valueAt(mouseX));
            return true;
        }
        return super.mouseReleased(mouseX, mouseY, button);
    }

    private boolean overTrack(double mouseX, double mouseY) {
        return mouseX >= leftPos + TrainGearboxMenu.SLIDER_X
                && mouseX < leftPos + TrainGearboxMenu.SLIDER_X + TrainGearboxMenu.SLIDER_W
                && mouseY >= topPos + TrainGearboxMenu.SLIDER_Y - 2
                && mouseY < topPos + TrainGearboxMenu.SLIDER_Y + TrainGearboxMenu.SLIDER_H + 2;
    }

    /** Pointer position on the track to a speed, rounded to the dial's step. */
    private double valueAt(double mouseX) {
        double fraction = (mouseX - (leftPos + TrainGearboxMenu.SLIDER_X))
                / TrainGearboxMenu.SLIDER_W;
        fraction = Math.max(0.0, Math.min(1.0, fraction));
        double raw = (fraction * 2 - 1) * TrainGearboxMenu.MAX_MPS;
        return Math.round(raw / TrainGearboxMenu.STEP_MPS) * TrainGearboxMenu.STEP_MPS;
    }

    /** A brass plate: dark outline, cream face, one pixel of copper along the bottom. */
    private static void plate(GuiGraphics graphics, int x, int y, int width, int height) {
        graphics.fill(x, y, x + width, y + height, BRASS_OUTLINE);
        graphics.fill(x + 1, y + 1, x + width - 1, y + height - 1, BRASS_LIGHT);
        graphics.fill(x + 1, y + height - 2, x + width - 1, y + height - 1, BRASS);
    }

    /** The panel frame, four strips and a face, exactly as the other panels draw it. */
    private static void panel(GuiGraphics graphics, int x, int y, int width, int height) {
        int right = x + width;
        int bottom = y + height;

        graphics.fill(x, y, right, bottom, OUTLINE);
        graphics.fill(x + 1, y + 1, right - 1, y + 3, HIGHLIGHT);
        graphics.fill(x + 1, y + 1, x + 3, bottom - 1, HIGHLIGHT);
        graphics.fill(x + 1, bottom - 3, right - 1, bottom - 1, SHADOW);
        graphics.fill(right - 3, y + 1, right - 1, bottom - 1, SHADOW);
        graphics.fill(x + 3, y + 3, right - 3, bottom - 3, FACE);
    }
}
