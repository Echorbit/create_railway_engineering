package com.echorbit.railwayengineering.client;

import com.echorbit.railwayengineering.blockentity.VehiclePlateBlockEntity;
import com.echorbit.railwayengineering.logic.PlateStyle;
import com.echorbit.railwayengineering.menu.VehiclePlateMenu;
import com.echorbit.railwayengineering.network.VehiclePlateSettingsPayload;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.network.chat.Style;
import net.minecraft.world.entity.player.Inventory;
import org.lwjgl.glfw.GLFW;

/**
 * The carriage plate's settings window: serial header, name, live preview and a tidy grid of
 * finish controls.
 *
 * <p>The layout follows the stop marker's palette and commit rules - nothing is sent until the
 * save button or Enter, and Escape closes without changing anything. The serial is not editable:
 * it is the save's identity for this car, while the name and the finish (lettering colour, size,
 * bold/italic, plate face and rim colours) are what players and the ATC roster read.
 *
 * <p>The window is divided into three bands: the name field, the preview, and the finish editor.
 * Inside the finish editor the label column sits at the left margin, hex fields line up in one
 * column, and each colour row reads left to right as label, hex value, current swatch, palette.
 * Every control's rectangle comes from the same constants used by painting and hit-testing, so
 * the rows cannot drift apart or overlap.
 */
public class VehiclePlateScreen extends AbstractContainerScreen<VehiclePlateMenu> {

    private static final int OUTLINE = 0xFF04090D;
    private static final int FACE = 0xFF16232E;
    private static final int FACE_LIGHT = 0xFF1E3040;
    private static final int FACE_DEEP = 0xFF101A23;
    private static final int EDGE = 0xFF2C4257;
    private static final int TEXT = 0xFFD9E6F2;
    private static final int QUIET = 0xFF8FA6BC;
    private static final int ACCENT = 0xFF6FA8FF;
    private static final int BRASS = 0xFFD8B25A;

    private static final int MARGIN_X = 12;
    private static final int TOP_BAR = 16;
    private static final int FOOT_BAR = 26;
    private static final int BTN_HEIGHT = 16;

    /** Vertical bands, in window coordinates. */
    private static final int NAME_LABEL_Y = 20;
    private static final int NAME_FIELD_Y = 31;
    private static final int PREVIEW_Y = 55;
    private static final int PREVIEW_H = 38;
    private static final int DIVIDER_TOP_Y = 99;
    private static final int STYLE_Y = 106;
    private static final int DIVIDER_MID_Y = 128;
    private static final int COLOR_Y = 136;
    private static final int COLOR_STEP = 25;
    private static final int HINT_Y = 211;

    /** Colour row columns: label, hex field, current swatch, preset palette. */
    private static final int HEX_X = 82;
    private static final int HEX_W = 60;
    private static final int SWATCH_X = 150;
    private static final int PALETTE_X = 176;
    private static final int PALETTE_STEP = 14;
    private static final int PALETTE_SIZE = 12;
    private static final int SWATCH_SIZE = 16;

    /** Style row controls, aligned to the same grid as the rows below. */
    private static final int STYLE_B_X = 82;
    private static final int STYLE_I_X = 106;
    private static final int STYLE_SIZE_LABEL_X = 136;
    private static final int STYLE_MINUS_X = 160;
    private static final int STYLE_VALUE_X = 179;
    private static final int STYLE_VALUE_W = 32;
    private static final int STYLE_PLUS_X = 214;
    private static final int STYLE_RESET_X = 240;
    private static final int STYLE_RESET_W = 48;
    private static final int TOGGLE_W = 20;
    private static final int STEP_BTN_W = 16;

    /** Suggested finishes; any RGB value can still be typed into the hex field. */
    private static final int[] PALETTE = {
            0xF2E7CE, 0xFFFFFF, 0xF2C14E, 0xE04F4F,
            0x5BD08A, 0x4FA8E0, 0x8B6FE0, 0x1B2026,
    };

    private EditBox field;
    private EditBox textHex;
    private EditBox plateHex;
    private EditBox borderHex;

    /** Values currently shown by the preview; sent only when the player saves. */
    private int textColor;
    private int plateColor;
    private int borderColor;
    private int size;
    private boolean bold;
    private boolean italic;

    public VehiclePlateScreen(VehiclePlateMenu menu, Inventory inventory, Component title) {
        super(menu, inventory, title);
        this.imageWidth = VehiclePlateMenu.WIDTH;
        this.imageHeight = VehiclePlateMenu.HEIGHT;
        PlateStyle style = menu.style();
        this.textColor = style.textColor();
        this.plateColor = style.plateColor();
        this.borderColor = style.borderColor();
        this.size = style.size();
        this.bold = style.bold();
        this.italic = style.italic();
    }

    @Override
    protected void init() {
        super.init();
        field = new EditBox(font, leftPos + MARGIN_X, topPos + NAME_FIELD_Y, imageWidth - MARGIN_X * 2,
                BTN_HEIGHT, Component.translatable("create_railway_engineering.plate.window.name"));
        field.setMaxLength(VehiclePlateBlockEntity.NAME_LIMIT);
        field.setValue(menu.name());
        field.setFocused(true);
        addRenderableWidget(field);
        setInitialFocus(field);

        textHex = hexField(0, textColor, value -> textColor = value);
        plateHex = hexField(1, plateColor, value -> plateColor = value);
        borderHex = hexField(2, borderColor, value -> borderColor = value);
    }

    private EditBox hexField(int row, int initial, java.util.function.IntConsumer setter) {
        EditBox box = new EditBox(font, leftPos + HEX_X, topPos + colorRowY(row),
                HEX_W, BTN_HEIGHT, Component.translatable(colorKey(row)));
        box.setMaxLength(7);
        box.setValue(String.format("%06X", initial & 0xFFFFFF));
        box.setResponder(text -> {
            Integer parsed = parseHex(text);
            if (parsed != null) {
                setter.accept(parsed);
            }
        });
        addRenderableWidget(box);
        return box;
    }

    private static String colorKey(int row) {
        return switch (row) {
            case 0 -> "create_railway_engineering.plate.window.color.text";
            case 1 -> "create_railway_engineering.plate.window.color.plate";
            default -> "create_railway_engineering.plate.window.color.border";
        };
    }

    /** Top of colour row {@code row} (0 text, 1 face, 2 border), relative to the window. */
    private static int colorRowY(int row) {
        return COLOR_Y + row * COLOR_STEP;
    }

    private static Integer parseHex(String raw) {
        if (raw == null) {
            return null;
        }
        String s = raw.strip();
        if (s.startsWith("#")) {
            s = s.substring(1);
        }
        if (s.length() != 6) {
            return null;
        }
        try {
            return Integer.parseInt(s, 16) & 0xFFFFFF;
        } catch (NumberFormatException invalid) {
            return null;
        }
    }

    private static int shade(int rgb, float factor) {
        int r = Math.max(0, Math.min(255, Math.round(((rgb >> 16) & 0xFF) * factor)));
        int g = Math.max(0, Math.min(255, Math.round(((rgb >> 8) & 0xFF) * factor)));
        int b = Math.max(0, Math.min(255, Math.round((rgb & 0xFF) * factor)));
        return 0xFF000000 | (r << 16) | (g << 8) | b;
    }

    @Override
    protected void renderBg(GuiGraphics graphics, float partialTick, int mouseX, int mouseY) {
        int x0 = leftPos;
        int y0 = topPos;
        int x1 = x0 + imageWidth;
        int y1 = y0 + imageHeight;
        int contentL = x0 + MARGIN_X;
        int contentR = x1 - MARGIN_X;

        graphics.fill(x0 - 1, y0 - 1, x1 + 1, y1 + 1, OUTLINE);
        graphics.fill(x0, y0, x1, y1, FACE);
        graphics.fill(x0, y0, x1, y0 + TOP_BAR, FACE_LIGHT);
        graphics.fill(x0, y0 + TOP_BAR, x1, y0 + TOP_BAR + 1, EDGE);
        graphics.fill(x0, y1 - FOOT_BAR, x1, y1, FACE_LIGHT);
        graphics.fill(x0, y1 - FOOT_BAR - 1, x1, y1 - FOOT_BAR, EDGE);
        graphics.fill(contentL, y0 + DIVIDER_TOP_Y, contentR, y0 + DIVIDER_TOP_Y + 1, EDGE);
        graphics.fill(contentL, y0 + DIVIDER_MID_Y, contentR, y0 + DIVIDER_MID_Y + 1, EDGE);

        drawPreview(graphics, x0, y0);

        // Style row: label column, then bold, italic, size stepper and reset.
        int row0 = y0 + STYLE_Y;
        graphics.drawString(font, Component.translatable(
                "create_railway_engineering.plate.window.style.label").getString(),
                contentL, row0 + 4, QUIET, false);
        toggle(graphics, x0 + STYLE_B_X, row0, TOGGLE_W, "B", bold, mouseX, mouseY, true);
        toggle(graphics, x0 + STYLE_I_X, row0, TOGGLE_W, "I", italic, mouseX, mouseY, false);
        graphics.drawString(font, Component.translatable(
                "create_railway_engineering.plate.window.size.label").getString(),
                x0 + STYLE_SIZE_LABEL_X, row0 + 4, QUIET, false);
        button(graphics, x0 + STYLE_MINUS_X, row0, STEP_BTN_W, "-", mouseX, mouseY);
        int valueX = x0 + STYLE_VALUE_X;
        graphics.fill(valueX, row0, valueX + STYLE_VALUE_W, row0 + BTN_HEIGHT, FACE_DEEP);
        graphics.fill(valueX, row0, valueX + STYLE_VALUE_W, row0 + 1, EDGE);
        graphics.fill(valueX, row0 + BTN_HEIGHT - 1, valueX + STYLE_VALUE_W, row0 + BTN_HEIGHT, EDGE);
        graphics.fill(valueX, row0, valueX + 1, row0 + BTN_HEIGHT, EDGE);
        graphics.fill(valueX + STYLE_VALUE_W - 1, row0, valueX + STYLE_VALUE_W, row0 + BTN_HEIGHT, EDGE);
        String sizeText = size + "%";
        graphics.drawString(font, sizeText,
                valueX + (STYLE_VALUE_W - font.width(sizeText)) / 2, row0 + 4, TEXT, false);
        button(graphics, x0 + STYLE_PLUS_X, row0, STEP_BTN_W, "+", mouseX, mouseY);
        button(graphics, x0 + STYLE_RESET_X, row0, STYLE_RESET_W,
                Component.translatable("create_railway_engineering.plate.window.reset").getString(),
                mouseX, mouseY);

        // Colour rows: label, hex field, current swatch, then the preset palette.
        for (int row = 0; row < 3; row++) {
            int ry = y0 + colorRowY(row);
            int current = switch (row) {
                case 0 -> textColor;
                case 1 -> plateColor;
                default -> borderColor;
            };
            graphics.drawString(font, Component.translatable(colorKey(row)).getString(),
                    contentL, ry + 4, QUIET, false);

            int swx = x0 + SWATCH_X;
            graphics.fill(swx - 1, ry - 1, swx + SWATCH_SIZE + 1, ry + SWATCH_SIZE + 1, OUTLINE);
            graphics.fill(swx, ry, swx + SWATCH_SIZE, ry + SWATCH_SIZE, current | 0xFF000000);
            graphics.fill(swx, ry, swx + SWATCH_SIZE, ry + 1, shade(current, 1.4f));
            graphics.fill(swx, ry + SWATCH_SIZE - 1, swx + SWATCH_SIZE, ry + SWATCH_SIZE,
                    shade(current, 0.6f));

            for (int i = 0; i < PALETTE.length; i++) {
                int sx = x0 + PALETTE_X + i * PALETTE_STEP;
                int sy = ry + (BTN_HEIGHT - PALETTE_SIZE) / 2;
                boolean hover = over(mouseX, mouseY, sx, sy, PALETTE_SIZE, PALETTE_SIZE);
                boolean selected = (current & 0xFFFFFF) == (PALETTE[i] & 0xFFFFFF);
                int frame = selected ? ACCENT : hover ? TEXT : OUTLINE;
                graphics.fill(sx - 1, sy - 1, sx + PALETTE_SIZE + 1, sy + PALETTE_SIZE + 1, frame);
                graphics.fill(sx, sy, sx + PALETTE_SIZE, sy + PALETTE_SIZE, PALETTE[i] | 0xFF000000);
            }
        }

        int half = imageWidth / 2;
        button(graphics, x0 + 6, y1 - BTN_HEIGHT - 5, half - 10,
                Component.translatable(
                        "create_railway_engineering.plate.window.save").getString(),
                mouseX, mouseY);
        button(graphics, x0 + half + 4, y1 - BTN_HEIGHT - 5, half - 10,
                Component.translatable(
                        "create_railway_engineering.plate.window.cancel").getString(),
                mouseX, mouseY);
    }

    /** A miniature plate drawn from the pending colours and lettering style. */
    private void drawPreview(GuiGraphics graphics, int x0, int y0) {
        int px0 = x0 + MARGIN_X;
        int py0 = y0 + PREVIEW_Y;
        int pw = imageWidth - MARGIN_X * 2;
        int px1 = px0 + pw;
        int py1 = py0 + PREVIEW_H;
        graphics.fill(px0, py0, px1, py1, borderColor | 0xFF000000);
        int ix0 = px0 + 3;
        int iy0 = py0 + 3;
        int ix1 = px1 - 3;
        int iy1 = py1 - 3;
        int bands = 5;
        int innerH = iy1 - iy0;
        for (int i = 0; i < bands; i++) {
            int by0 = iy0 + innerH * i / bands;
            int by1 = iy0 + innerH * (i + 1) / bands;
            float factor = 1.06f - i * 0.055f;
            graphics.fill(ix0, by0, ix1, by1, shade(plateColor, factor));
        }
        for (int rx : new int[]{px0 + 4, px1 - 7}) {
            for (int ry : new int[]{py0 + 4, py1 - 7}) {
                graphics.fill(rx, ry, rx + 3, ry + 3, shade(borderColor, 1.35f));
                graphics.fill(rx, ry + 2, rx + 3, ry + 3, shade(borderColor, 0.45f));
            }
        }
        drawPreviewText(graphics);
    }

    private void drawPreviewText(GuiGraphics graphics) {
        String number = menu.number().isEmpty() ? "C000000" : menu.number();
        String shown = field != null && !field.getValue().isEmpty() ? field.getValue() : number;
        MutableComponent styled = Component.literal(shown).withStyle(
                Style.EMPTY.withBold(bold).withItalic(italic));
        int textWidth = font.width(styled);
        int innerW = imageWidth - MARGIN_X * 2 - 16;
        int innerH = PREVIEW_H - 12;
        float desired = Math.max(PlateStyle.SIZE_MIN, Math.min(PlateStyle.SIZE_MAX, size)) / 100f;
        float scale = Math.min(desired, Math.min(innerW / Math.max(1f, textWidth),
                innerH / (float) Math.max(1, font.lineHeight)));
        float cx = leftPos + imageWidth / 2f;
        float cy = topPos + PREVIEW_Y + PREVIEW_H / 2f;
        float drawX = cx - textWidth * scale / 2f;
        float drawY = cy - font.lineHeight * scale / 2f;
        graphics.pose().pushPose();
        graphics.pose().translate(drawX, drawY, 0f);
        graphics.pose().scale(scale, scale, 1f);
        graphics.drawString(font, styled, 0, 0, textColor | 0xFF000000, false);
        graphics.pose().popPose();
    }

    private void toggle(GuiGraphics graphics, int x, int y, int width, String label,
                        boolean active, int mouseX, int mouseY, boolean drawBold) {
        boolean hover = over(mouseX, mouseY, x, y, width, BTN_HEIGHT);
        graphics.fill(x, y, x + width, y + BTN_HEIGHT,
                active ? EDGE : hover ? FACE_LIGHT : FACE);
        graphics.fill(x, y, x + width, y + 1, active ? ACCENT : hover ? ACCENT : EDGE);
        graphics.fill(x, y + BTN_HEIGHT - 1, x + width, y + BTN_HEIGHT,
                active ? ACCENT : EDGE);
        Component text = Component.literal(label).withStyle(
                Style.EMPTY.withBold(drawBold).withItalic(!drawBold));
        graphics.drawString(font, text,
                x + (width - font.width(text)) / 2, y + 4, active ? ACCENT : TEXT, false);
    }

    private void button(GuiGraphics graphics, int x, int y, int width, String label,
                        int mouseX, int mouseY) {
        boolean hover = over(mouseX, mouseY, x, y, width, BTN_HEIGHT);
        graphics.fill(x, y, x + width, y + BTN_HEIGHT, hover ? FACE_LIGHT : FACE_DEEP);
        graphics.fill(x, y, x + width, y + 1, hover ? ACCENT : EDGE);
        graphics.fill(x, y + BTN_HEIGHT - 1, x + width, y + BTN_HEIGHT,
                hover ? ACCENT : EDGE);
        graphics.fill(x, y, x + 1, y + BTN_HEIGHT, hover ? ACCENT : EDGE);
        graphics.fill(x + width - 1, y, x + width, y + BTN_HEIGHT, hover ? ACCENT : EDGE);
        graphics.drawString(font, label, x + (width - font.width(label)) / 2, y + 4,
                hover ? TEXT : QUIET, false);
    }

    private static boolean over(double mouseX, double mouseY, int x, int y, int width, int height) {
        return mouseX >= x && mouseX < x + width && mouseY >= y && mouseY < y + height;
    }

    @Override
    public void render(GuiGraphics graphics, int mouseX, int mouseY, float partialTick) {
        super.render(graphics, mouseX, mouseY, partialTick);
        graphics.drawString(font, Component.translatable(
                "create_railway_engineering.plate.window.title"), leftPos + MARGIN_X, topPos + 4, TEXT,
                false);
        String number = menu.number().isEmpty()
                ? Component.translatable("create_railway_engineering.plate.window.number.none")
                        .getString()
                : menu.number();
        graphics.drawString(font, number,
                leftPos + imageWidth - MARGIN_X - font.width(number), topPos + 4, BRASS, false);
        graphics.drawString(font, Component.translatable(
                        "create_railway_engineering.plate.window.name").getString(),
                leftPos + MARGIN_X, topPos + NAME_LABEL_Y, QUIET, false);
        graphics.drawString(font, Component.translatable(
                        "create_railway_engineering.plate.window.hint").getString(),
                leftPos + MARGIN_X, topPos + HINT_Y, QUIET, false);
    }

    @Override
    protected void renderLabels(GuiGraphics graphics, int mouseX, int mouseY) {
    }

    private void setColor(int row, int rgb) {
        int value = rgb & 0xFFFFFF;
        switch (row) {
            case 0 -> {
                textColor = value;
                if (textHex != null) {
                    textHex.setValue(String.format("%06X", value));
                }
            }
            case 1 -> {
                plateColor = value;
                if (plateHex != null) {
                    plateHex.setValue(String.format("%06X", value));
                }
            }
            default -> {
                borderColor = value;
                if (borderHex != null) {
                    borderHex.setValue(String.format("%06X", value));
                }
            }
        }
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
        if (button == 0) {
            int x0 = leftPos;
            int y0 = topPos;
            int half = imageWidth / 2;
            int by = topPos + imageHeight - BTN_HEIGHT - 5;
            if (mouseX >= x0 + 6 && mouseX < x0 + 6 + half - 10
                    && mouseY >= by && mouseY < by + BTN_HEIGHT) {
                save();
                return true;
            }
            if (mouseX >= x0 + half + 4 && mouseX < x0 + half + 4 + half - 10
                    && mouseY >= by && mouseY < by + BTN_HEIGHT) {
                onClose();
                return true;
            }
            int row0 = y0 + STYLE_Y;
            if (over(mouseX, mouseY, x0 + STYLE_B_X, row0, TOGGLE_W, BTN_HEIGHT)) {
                bold = !bold;
                return true;
            }
            if (over(mouseX, mouseY, x0 + STYLE_I_X, row0, TOGGLE_W, BTN_HEIGHT)) {
                italic = !italic;
                return true;
            }
            if (over(mouseX, mouseY, x0 + STYLE_MINUS_X, row0, STEP_BTN_W, BTN_HEIGHT)) {
                size = Math.max(PlateStyle.SIZE_MIN, size - PlateStyle.SIZE_STEP);
                return true;
            }
            if (over(mouseX, mouseY, x0 + STYLE_PLUS_X, row0, STEP_BTN_W, BTN_HEIGHT)) {
                size = Math.min(PlateStyle.SIZE_MAX, size + PlateStyle.SIZE_STEP);
                return true;
            }
            if (over(mouseX, mouseY, x0 + STYLE_RESET_X, row0, STYLE_RESET_W, BTN_HEIGHT)) {
                PlateStyle defaults = PlateStyle.DEFAULT;
                setColor(0, defaults.textColor());
                setColor(1, defaults.plateColor());
                setColor(2, defaults.borderColor());
                size = defaults.size();
                bold = defaults.bold();
                italic = defaults.italic();
                return true;
            }
            for (int row = 0; row < 3; row++) {
                int ry = y0 + colorRowY(row);
                int sy = ry + (BTN_HEIGHT - PALETTE_SIZE) / 2;
                for (int i = 0; i < PALETTE.length; i++) {
                    int sx = x0 + PALETTE_X + i * PALETTE_STEP;
                    if (over(mouseX, mouseY, sx, sy, PALETTE_SIZE, PALETTE_SIZE)) {
                        setColor(row, PALETTE[i]);
                        return true;
                    }
                }
            }
        }
        return super.mouseClicked(mouseX, mouseY, button);
    }

    /** Send the pending name and finish, then close: the window has done its job. */
    private void save() {
        PlateStyle style = new PlateStyle(textColor, plateColor, borderColor, size, bold, italic)
                .sanitized();
        VehiclePlateSettingsPayload.sendToServer(menu.pos(),
                field == null ? "" : field.getValue(), style);
        onClose();
    }
}
