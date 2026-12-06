package com.echorbit.railwayengineering.client;

import com.echorbit.railwayengineering.menu.StopMarkerMenu;
import com.echorbit.railwayengineering.network.StopMarkerNamePayload;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen;
import net.minecraft.network.chat.Component;
import net.minecraft.world.entity.player.Inventory;
import org.lwjgl.glfw.GLFW;

/**
 * The stop marker's settings window: type the station's name, press the button.
 *
 * <p><b>A field, not a gesture.</b> The station name used to come off a name tag, which meant having
 * one, naming it, and remembering that the marker takes the tag rather than the item. A field with
 * the current name already in it says what the window does without a line of instructions, and
 * clearing the field is how a station stops being one.
 *
 * <p><b>Nothing is applied until the button.</b> The name is sent once, when the player commits;
 * typing is client-side, so a keystroke does not become a packet. Escape closes without changing
 * anything, which is what every other text field in the game does.
 */
public class StopMarkerScreen extends AbstractContainerScreen<StopMarkerMenu> {

    private static final int OUTLINE = 0xFF04090D;
    private static final int FACE = 0xFF16232E;
    private static final int FACE_LIGHT = 0xFF1E3040;
    private static final int EDGE = 0xFF2C4257;
    private static final int TEXT = 0xFFD9E6F2;
    private static final int QUIET = 0xFF8FA6BC;
    private static final int ACCENT = 0xFF6FA8FF;

    private static final int TOP_BAR = 16;
    private static final int FOOT_BAR = 26;

    /** Buttons: two halves of the foot bar. */
    private static final int BTN_HEIGHT = 16;

    private EditBox field;

    public StopMarkerScreen(StopMarkerMenu menu, Inventory inventory, Component title) {
        super(menu, inventory, title);
        this.imageWidth = StopMarkerMenu.WIDTH;
        this.imageHeight = StopMarkerMenu.HEIGHT;
    }

    @Override
    protected void init() {
        super.init();
        field = new EditBox(font, leftPos + 10, topPos + TOP_BAR + 10, imageWidth - 20, 18,
                Component.translatable("create_railway_engineering.stop.window.name"));
        field.setMaxLength(48);
        field.setValue(menu.name());
        field.setFocused(true);
        addRenderableWidget(field);
        setInitialFocus(field);
    }

    @Override
    protected void renderBg(GuiGraphics graphics, float partialTick, int mouseX, int mouseY) {
        int x0 = leftPos;
        int y0 = topPos;
        int x1 = x0 + imageWidth;
        int y1 = y0 + imageHeight;
        graphics.fill(x0 - 1, y0 - 1, x1 + 1, y1 + 1, OUTLINE);
        graphics.fill(x0, y0, x1, y1, FACE);
        graphics.fill(x0, y0, x1, y0 + TOP_BAR, FACE_LIGHT);
        graphics.fill(x0, y0 + TOP_BAR, x1, y0 + TOP_BAR + 1, EDGE);
        graphics.fill(x0, y1 - FOOT_BAR, x1, y1, FACE_LIGHT);
        graphics.fill(x0, y1 - FOOT_BAR - 1, x1, y1 - FOOT_BAR, EDGE);

        int half = imageWidth / 2;
        button(graphics, x0 + 6, y1 - BTN_HEIGHT - 5, half - 10, BTN_HEIGHT,
                "create_railway_engineering.stop.window.save", mouseX, mouseY);
        button(graphics, x0 + half + 4, y1 - BTN_HEIGHT - 5, half - 10, BTN_HEIGHT,
                "create_railway_engineering.stop.window.cancel", mouseX, mouseY);
    }

    private void button(GuiGraphics graphics, int x, int y, int width, int height, String key,
                        int mouseX, int mouseY) {
        boolean hover = mouseX >= x && mouseX < x + width && mouseY >= y && mouseY < y + height;
        graphics.fill(x, y, x + width, y + height, hover ? FACE_LIGHT : FACE);
        graphics.fill(x, y, x + width, y + 1, hover ? ACCENT : EDGE);
        graphics.fill(x, y + height - 1, x + width, y + height, hover ? ACCENT : EDGE);
        graphics.fill(x, y, x + 1, y + height, hover ? ACCENT : EDGE);
        graphics.fill(x + width - 1, y, x + width, y + height, hover ? ACCENT : EDGE);
        String text = Component.translatable(key).getString();
        graphics.drawString(font, text, x + (width - font.width(text)) / 2, y + 4,
                hover ? TEXT : QUIET, false);
    }

    @Override
    public void render(GuiGraphics graphics, int mouseX, int mouseY, float partialTick) {
        super.render(graphics, mouseX, mouseY, partialTick);
        graphics.drawString(font, Component.translatable(
                "create_railway_engineering.stop.window.title"), leftPos + 8, topPos + 4, TEXT,
                false);
        // Which road this board is, on the far side of the header. It is not a setting: the number
        // is derived from where the markers of one station stand along the line, so showing it is
        // the whole point - a dispatcher naming a platform wants to know which one it turned out to
        // be without walking to the other end of the station and counting boards.
        String laneText = (menu.lane() > 0
                ? Component.translatable("create_railway_engineering.stop.window.lane", menu.lane())
                : Component.translatable("create_railway_engineering.stop.window.lane.none"))
                .getString();
        graphics.drawString(font, laneText,
                leftPos + imageWidth - 8 - font.width(laneText), topPos + 4, QUIET, false);
        graphics.drawString(font, Component.translatable(
                        "create_railway_engineering.stop.window.hint").getString(),
                leftPos + 10, topPos + imageHeight - FOOT_BAR - 12, QUIET, false);
    }

    @Override
    protected void renderLabels(GuiGraphics graphics, int mouseX, int mouseY) {
    }

    @Override
    public boolean keyPressed(int keyCode, int scanCode, int modifiers) {
        if (keyCode == GLFW.GLFW_KEY_ENTER || keyCode == GLFW.GLFW_KEY_KP_ENTER) {
            save();
            return true;
        }
        return super.keyPressed(keyCode, scanCode, modifiers);
    }

    @Override
    public boolean mouseClicked(double mouseX, double mouseY, int button) {
        int half = imageWidth / 2;
        int y = topPos + imageHeight - BTN_HEIGHT - 5;
        if (button == 0) {
            if (mouseX >= leftPos + 6 && mouseX < leftPos + 6 + half - 10
                    && mouseY >= y && mouseY < y + BTN_HEIGHT) {
                save();
                return true;
            }
            if (mouseX >= leftPos + half + 4 && mouseX < leftPos + half + 4 + half - 10
                    && mouseY >= y && mouseY < y + BTN_HEIGHT) {
                onClose();
                return true;
            }
        }
        return super.mouseClicked(mouseX, mouseY, button);
    }

    /** Send the name, then close: the window has done its one job. */
    private void save() {
        StopMarkerNamePayload.sendToServer(menu.pos(), field == null ? "" : field.getValue());
        onClose();
    }
}
