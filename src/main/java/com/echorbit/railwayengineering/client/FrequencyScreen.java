package com.echorbit.railwayengineering.client;

import com.echorbit.railwayengineering.logic.FrequencySlots;
import com.echorbit.railwayengineering.menu.FrequencyMenu;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen;
import net.minecraft.network.chat.Component;
import net.minecraft.world.entity.player.Inventory;

import java.util.List;

/**
 * The frequency editor's screen: two address slots, one setting row on the devices that have a
 * setting, and the player's inventory.
 *
 * <p><b>The panel is drawn here, in vanilla's colours.</b> The first version filled a flat near-black
 * plate, which on a screen full of vanilla interfaces read as a hole. The second version went the
 * other way and nine-sliced {@code textures/gui/container/inventory.png} -- and that texture's face
 * is not a flat grey: between the armour column and the crafting grid it carries the black plate the
 * player model is drawn over, plus eight slot frames and an arrow. Stretching that face to this
 * panel's size stretched all of it, so the editor came up with a black rectangle across the channel
 * labels and a set of half-size slots floating on the grey.
 *
 * <p>So the frame is four fills and a face, in the exact greys the container texture uses: a one
 * pixel black outline, two pixels of white along the top and left, two of {@code #555555} along the
 * bottom and right, {@code #C6C6C6} between them. Nothing is sampled, so nothing foreign can come
 * along with it, and the panel is still the grey every other interface in the game is.
 *
 * <p><b>Slots are drawn the same way</b> -- {@code #373737} frame, {@code #8B8B8B} well, one pixel of
 * white on the right and bottom -- which is the pixel pattern of a vanilla slot, so a slot here and a
 * slot under the player's own items are indistinguishable.
 *
 * <p><b>Text is vanilla's colour too.</b> {@code #404040} on {@code #C6C6C6}; the channel names are
 * the only colour on the screen, deep red and deep blue, so they still carry the redstone-link
 * mapping without the pale tints that were legible on black and wash out on grey.
 *
 * <p><b>No paragraph of instructions.</b> An earlier version carried three wrapped lines under the
 * slots; at the same 8 px font as everything else they still filled a third of the panel and ran
 * into the "Inventory" title. What they said is now on the empty slot's tooltip, where it costs
 * nothing until a player is actually about to set an address.
 *
 * <p>Everything is relative to {@code leftPos}/{@code topPos} in {@link #renderBg} and to the panel
 * origin in {@link #renderLabels}; that split is vanilla's, not a choice.
 */
public class FrequencyScreen extends AbstractContainerScreen<FrequencyMenu> {

    /** The container palette: outline, highlight, shadow, face, and a slot's frame and well. */
    private static final int OUTLINE = 0xFF000000;
    private static final int HIGHLIGHT = 0xFFFFFFFF;
    private static final int SHADOW = 0xFF555555;
    private static final int FACE = 0xFFC6C6C6;
    private static final int SLOT_EDGE = 0xFF373737;
    private static final int SLOT_WELL = 0xFF8B8B8B;

    /** Vanilla's label colour, the one every container title uses. */
    private static final int TEXT = 0xFF404040;

    /** Create's brass ramp and its ink, for the value plate. */
    private static final int BRASS_OUTLINE = 0xFF2A1408;
    private static final int BRASS_LIGHT = 0xFFE9D7BC;
    private static final int BRASS = 0xFFCEA05A;
    private static final int INK = 0xFF5A3620;
    private static final int FIRST = 0xFF9B2020;
    private static final int SECOND = 0xFF22409B;

    private RangeSlider slider;

    public FrequencyScreen(FrequencyMenu menu, Inventory inventory, Component title) {
        super(menu, inventory, title);
        this.imageWidth = FrequencyMenu.WIDTH;
        // Height depends on whether the device has a full-scale row; the menu decides, because it
        // is the one that knows what it was opened on.
        this.imageHeight = menu.height;
        // The inventory title sits one line above the first inventory row, which the menu has
        // already pushed down when a full-scale row is present.
        this.inventoryLabelY = menu.inventoryY - 12;
    }

    /**
     * The panel's origin and size, for outside callers.
     *
     * <p>{@code leftPos} and {@code imageWidth} are protected on {@code AbstractContainerScreen}, and
     * JEI -- which lays its ingredient list out around an open GUI -- needs them from another package.
     * Reading them here rather than moving the panel geometry into a constant keeps the one source of
     * truth: vanilla centres the panel itself, so the origin is only known after {@code init}.
     */
    public int panelLeft() {
        return leftPos;
    }

    public int panelTop() {
        return topPos;
    }

    public int panelWidth() {
        return imageWidth;
    }

    public int panelHeight() {
        return imageHeight;
    }

    @Override
    protected void init() {
        super.init();
        this.slider = null;
        if (!this.menu.hasRow()) {
            return;
        }
        this.slider = addRenderableWidget(new RangeSlider(
                this.leftPos + FrequencyMenu.ROW_X,
                this.topPos + FrequencyMenu.ROW_SLIDER_Y,
                FrequencyMenu.ROW_W, FrequencyMenu.ROW_SLIDER_H, this.menu));
    }

    @Override
    protected void renderBg(GuiGraphics graphics, float partialTick, int mouseX, int mouseY) {
        panel(graphics, leftPos, topPos, FrequencyMenu.WIDTH, this.imageHeight);

        slot(graphics, leftPos + FrequencyMenu.SLOT_X_FIRST, topPos + FrequencyMenu.SLOT_Y);
        slot(graphics, leftPos + FrequencyMenu.SLOT_X_SECOND, topPos + FrequencyMenu.SLOT_Y);

        for (int row = 0; row < 3; row++) {
            for (int column = 0; column < 9; column++) {
                slot(graphics, leftPos + FrequencyMenu.INV_X + column * 18,
                        topPos + this.menu.inventoryY + row * 18);
            }
        }
        for (int column = 0; column < 9; column++) {
            slot(graphics, leftPos + FrequencyMenu.INV_X + column * 18,
                    topPos + this.menu.hotbarY);
        }
    }

    /**
     * The panel frame, four strips and a face.
     *
     * <p>Vanilla's container border, measured off the texture rather than eyeballed: black at the
     * very edge, two pixels of white inside it on the top and left, two of {@code #555555} on the
     * bottom and right, and {@code #C6C6C6} filling the rest. Reproducing the pattern with fills
     * rather than sampling it is what keeps the panel's middle empty -- see the class note.
     */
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

    /**
     * One slot frame: a vanilla slot's four strips, at the slot's own size.
     *
     * <p>The item sits at {@code x, y}; the frame starts one pixel up and left of it, which is the
     * convention vanilla uses and the reason the frame cannot be drawn at the slot position itself.
     */
    private static void slot(GuiGraphics graphics, int x, int y) {
        int left = x - 1;
        int top = y - 1;
        graphics.fill(left, top, left + 18, top + 18, SLOT_EDGE);
        graphics.fill(left + 1, top + 1, left + 17, top + 17, SLOT_WELL);
        graphics.fill(left + 17, top + 1, left + 18, top + 18, HIGHLIGHT);
        graphics.fill(left + 1, top + 17, left + 17, top + 18, HIGHLIGHT);
    }

    @Override
    protected void renderLabels(GuiGraphics graphics, int mouseX, int mouseY) {
        graphics.drawString(this.font, this.title, 8, 6, TEXT, false);
        graphics.drawString(this.font, this.playerInventoryTitle, 8, this.inventoryLabelY, TEXT, false);

        // The two channel names are centred on their slots rather than left-aligned a fixed 14 px
        // from them: "Frequency 1" and "频率 1" are 60 and 28 px wide, and a fixed offset put one of
        // them off centre -- and, at the old spacing, the English pair on top of each other.
        label(graphics, "create_railway_engineering.frequency.first",
                FrequencyMenu.SLOT_X_FIRST, FIRST);
        label(graphics, "create_railway_engineering.frequency.second",
                FrequencyMenu.SLOT_X_SECOND, SECOND);

        if (this.slider != null) {
            setting(graphics);
        }
    }

    /**
     * The setting row's caption line: what the row is, on the left, and the value on the right.
     *
     * <p>The value sits at the far end rather than beside the caption so it does not shift width as
     * the number gains and loses a digit -- on a scale that runs 1 to 300 the readout would otherwise
     * jitter left and right under the player's eye while they drag.
     *
     * <p>It reads off a brass plate rather than off the grey, which is how Create reports a value on
     * its own machines: the plate is sized to the text, so it is a label and not a box with a number
     * lost inside it.
     *
     * <p>The caption names the setting, because the same plate carries two different numbers: an
     * instrument's full scale and a retarder's critical speed. Only the plate's own value would
     * leave a driver guessing which one they are about to change.
     */
    private void setting(GuiGraphics graphics) {
        Component caption = Component.translatable("create_railway_engineering.frequency."
                + (this.menu.hasStep() ? "critical" : "range"));
        Component value = this.menu.formatRow(this.slider.displayValue());

        graphics.drawString(this.font, caption, FrequencyMenu.ROW_X,
                FrequencyMenu.ROW_LABEL_Y, TEXT, false);

        int width = this.font.width(value) + 6;
        int x = FrequencyMenu.ROW_X + FrequencyMenu.ROW_W - width;
        int y = FrequencyMenu.ROW_LABEL_Y - 2;
        plate(graphics, x, y, width, FrequencyMenu.ROW_PLATE_H);
        graphics.drawString(this.font, value, x + 3, y + 2, INK, false);
    }

    /** A brass plate: a dark outline, the cream face, one pixel of copper along the bottom. */
    private static void plate(GuiGraphics graphics, int x, int y, int width, int height) {
        graphics.fill(x, y, x + width, y + height, BRASS_OUTLINE);
        graphics.fill(x + 1, y + 1, x + width - 1, y + height - 1, BRASS_LIGHT);
        graphics.fill(x + 1, y + height - 2, x + width - 1, y + height - 1, BRASS);
    }

    private void label(GuiGraphics graphics, String key, int slotX, int colour) {
        Component text = Component.translatable(key);
        // A slot is 18 wide; its item is drawn at +8, so +9 is the slot's centre.
        graphics.drawString(this.font, text, slotX + 9 - this.font.width(text) / 2,
                FrequencyMenu.SLOT_Y - 13, colour, false);
    }

    // ------------------------------------------------------------------ slider input

    /**
     * The slider takes clicks itself.
     *
     * <p>Not left to the widget's own dispatch: this screen is also where the drag and the release
     * are routed, and routing them all in one place means a drag that ends outside the widget --
     * over a slot, off the panel -- still finishes and still sends its value. The checks are by
     * hit test rather than ownership, so nothing else on the screen changes behaviour.
     */
    @Override
    public boolean mouseClicked(double mouseX, double mouseY, int button) {
        if (button == 0 && this.slider != null && this.slider.isMouseOver(mouseX, mouseY)) {
            this.slider.beginDrag(mouseX);
            return true;
        }
        return super.mouseClicked(mouseX, mouseY, button);
    }

    @Override
    public boolean mouseDragged(double mouseX, double mouseY, int button, double dragX, double dragY) {
        if (this.slider != null && this.slider.isDragging()) {
            this.slider.dragTo(mouseX);
            return true;
        }
        return super.mouseDragged(mouseX, mouseY, button, dragX, dragY);
    }

    @Override
    public boolean mouseReleased(double mouseX, double mouseY, int button) {
        if (this.slider != null && this.slider.isDragging()) {
            this.slider.endDrag();
            return true;
        }
        return super.mouseReleased(mouseX, mouseY, button);
    }

    /**
     * Explains an empty address slot at the moment the player hovers it.
     *
     * <p>This is where the instructions went. The header of every device's description says the
     * same thing, but a player who has already opened this screen is past the tooltip on the item
     * and about to click -- which is precisely when "the item is not taken" is the question.
     *
     * <p>Only on an empty slot: a filled one already gets the item's own tooltip from
     * {@code super.render}, and two tooltips stacked on top of each other would hide both.
     */
    @Override
    public void render(GuiGraphics graphics, int mouseX, int mouseY, float partialTick) {
        // Before the widgets are drawn: the caption reads the slider's value, and during a drag the
        // slider is the only thing that knows it.
        if (this.slider != null) {
            this.slider.syncFromModel();
        }
        super.render(graphics, mouseX, mouseY, partialTick);
        if (this.hoveredSlot != null && this.hoveredSlot.index < FrequencySlots.SIZE
                && this.hoveredSlot.getItem().isEmpty()) {
            graphics.renderComponentTooltip(this.font, List.of(
                    Component.translatable("create_railway_engineering.frequency.address"),
                    Component.translatable("create_railway_engineering.frequency.address.detail"),
                    Component.translatable("create_railway_engineering.frequency.address.channel")),
                    mouseX, mouseY);
        }
    }
}
