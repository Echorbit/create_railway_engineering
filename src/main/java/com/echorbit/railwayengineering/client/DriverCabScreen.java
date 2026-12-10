package com.echorbit.railwayengineering.client;

import com.echorbit.railwayengineering.logic.CabPanel;
import com.echorbit.railwayengineering.logic.NameRules;
import com.echorbit.railwayengineering.logic.DriveControls;
import com.echorbit.railwayengineering.logic.channel.ChannelPorts;
import com.echorbit.railwayengineering.menu.DriverCabMenu;
import net.minecraft.ChatFormatting;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen;
import net.minecraft.network.chat.Component;
import org.lwjgl.glfw.GLFW;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.item.ItemStack;

/**
 * The console's settings panel.
 *
 * <p><b>Settings here, handles on the model.</b> What this screen changes is the console's
 * configuration: the throttle's mode and rating, what each of the six switches is wired to, and who
 * the key answers to. What it does not do is drive - the throttle slot, the levers, the caps, the key
 * and the red button are all on the block, and they are worked by clicking them. One panel that
 * configures the machine, and a machine that is worked by hand, is the split Dashpanels chose too;
 * what differs is that this console is one machine rather than six independent widgets, so its
 * settings live in one place instead of a screen per cap.
 *
 * <p><b>Two coordinate spaces, and they are not interchangeable.</b> {@code renderBg} is called with
 * the pose still at the screen origin, so everything it draws is in screen pixels; {@code renderLabels}
 * is called with the pose already translated to {@link #leftPos}/{@link #topPos}, so everything it
 * draws is relative to the panel. Hit tests take screen pixels. Mixing the two is invisible in code
 * and very visible on screen: a label drawn at {@code leftPos + x} inside {@code renderLabels} lands
 * at twice the offset, i.e. outside the panel, over the inventory. Hence the {@link #ax}/{@link #ay}
 * helpers and the {@code rel*} methods: relative numbers are stated once, converted once.
 *
 * <p><b>Wide enough for the words.</b> Vanilla's 176 is measured for English; a CJK glyph is nine
 * pixels, so the switch caps and the readout captions on this panel need the extra room. The panel is
 * therefore 208 wide, and each row is placed from a table of baselines rather than packed in where it
 * fits.
 *
 * <p><b>Drawn in vanilla's container palette.</b> Same decision as the frequency editor: this screen
 * opens over a world the player is standing in, next to other panels that are all {@code #C6C6C6},
 * and a dark plate reads as a hole rather than as a machine.
 */
public class DriverCabScreen extends AbstractContainerScreen<DriverCabMenu> {

    private static final int OUTLINE = 0xFF000000;
    private static final int HIGHLIGHT = 0xFFFFFFFF;
    private static final int SHADOW = 0xFF555555;
    private static final int FACE = 0xFFC6C6C6;
    private static final int TEXT = 0xFF404040;
    private static final int QUIET = 0xFF6E6E6E;

    private static final int KEY_FACE = 0xFFA8A8A8;
    private static final int KEY_LIGHT = 0xFFE0E0E0;
    private static final int KEY_DARK = 0xFF6E6E6E;
    private static final int KEY_SUNK = 0xFF9A9A9A;

    private static final int BRASS_OUTLINE = 0xFF2A1408;
    private static final int BRASS_LIGHT = 0xFFE9D7BC;
    private static final int BRASS = 0xFFCEA05A;
    private static final int BRASS_SHADE = 0xFF8A5A33;
    private static final int INK = 0xFF5A3620;

    private static final int RUNNING = 0xFF2E5E2E;
    private static final int HELD = 0xFF9B2020;
    private static final int WARNING = 0xFF8A6A12;

    private static final int ACTION = 0xFF1F5FA8;
    private static final int ACTION_HOVER = 0xFF0B3E7A;
    private static final int NO_ACTION = 0xFFA0A0A0;

    private static final int LIT = 0xFF3E7D3E;

    /** The slider's value under the hand, which leads the device until the hand lets go. */
    private double dragMax;
    private boolean draggingMax;

    /**
     * Which field is being typed into, or -1.
     *
     * <p>0 is the locomotive, 1 the train, 2..7 the six caps. One editor is moved between the seven
     * fields rather than seven boxes being kept alive: only one can be focused at a time, and a
     * screen full of hidden widgets is a screen whose click order has to be reasoned about.
     */
    private int editingKind = -1;
    private EditBox nameEditor;


    // ---- the switch page, panel-relative. Kept here rather than in the menu because it is a
    // drawing, and the menu is the same size whatever is on it.
    //
    // A cap has three things and no fourth: a name, two addresses, and how far the signal carries.
    // The page is laid out in that order, top to bottom, because that is the order a player sets
    // them in - name first, then the pair he holds up, then the reach.
    private static final int PAGE_CAP_Y = 58;
    private static final int PAGE_NAME_Y = 74;
    private static final int PAGE_NAME_X = 46;
    private static final int PAGE_RULE_Y = 90;
    private static final int PAGE_FREQ_Y = 96;
    /** The two address wells, right under the frequency caption (one source: the menu's slots). */
    private static final int PAGE_WELL_Y = DriverCabMenu.SWITCH_WELL_Y;
    private static final int PAGE_WELL = 18;
    private static final int PAGE_RANGE_Y = 132;
    private static final int PAGE_RANGE_KEY_Y = 142;
    private static final int PAGE_RANGE_KEY_W = 86;
    private static final int PAGE_RANGE_KEY_H = 13;
    private static final int[] PAGE_RANGE_KEY_X = {12, 102};
    private static final int PAGE_NOTE_Y = 174;
    private static final int PAGE_NOTE_ROW = 11;

    /**
     * The engine group's three key rows on its page.
     *
     * <p>Below the reach keys, because the page is read top to bottom in the order the settings are
     * made: what it is called, what it is wired to, how far that reaches, and then what it is asked
     * to do. The rows are full width and carry the strength each key transmits, so the panel says
     * out loud that run is 0 and stop is 15 - the numbers a player would otherwise have to work out
     * from the engine's behaviour.
     */
    private static final int PAGE_ENGINE_Y = 160;
    private static final int PAGE_ENGINE_ROW = 13;
    private static final int PAGE_ENGINE_H = 12;
    private static int pageEngineW() {
        return DriverCabMenu.WIDTH - 2 * DriverCabMenu.MARGIN;
    }

    public DriverCabScreen(DriverCabMenu menu, Inventory inventory, Component title) {
        super(menu, inventory, title);
        this.imageWidth = DriverCabMenu.WIDTH;
        this.imageHeight = DriverCabMenu.HEIGHT;
    }

    @Override
    protected void init() {
        super.init();
        this.nameEditor = new EditBox(this.font, 0, 0, 90, 11, Component.empty());
        this.nameEditor.setMaxLength(NameRules.MAX);
        // What may be typed is filtered as it is typed, not cleaned up afterwards: a character that
        // cannot appear simply does not appear, which tells the player the rule without a message.
        this.nameEditor.setFilter(text -> text.codePointCount(0, text.length()) <= NameRules.MAX
                && NameRules.clean(text).equals(text));
        this.nameEditor.setVisible(false);
        this.addRenderableWidget(this.nameEditor);
    }

    /** Open the editor over one field, seeded with what is in it now. */
    private void beginEdit(int kind, int x, int y, int width, String value) {
        this.editingKind = kind;
        this.nameEditor.setX(x);
        this.nameEditor.setY(y);
        this.nameEditor.setWidth(Math.max(60, width));
        this.nameEditor.setValue(value);
        this.nameEditor.setVisible(true);
        this.nameEditor.setFocused(true);
        this.setFocused(this.nameEditor);
        this.nameEditor.setCursorPosition(value.length());
        this.nameEditor.setHighlightPos(value.length());
    }

    /** Send whatever is in the editor and close it. */
    private void commitEdit() {
        if (this.editingKind < 0) {
            return;
        }
        String text = this.nameEditor.getValue();
        int kind = this.editingKind;
        closeEditor();
        if (kind == 0) {
            this.menu.requestCabName(text);
        } else {
            this.menu.requestSwitchName(kind - 2, text);
        }
    }

    private void closeEditor() {
        this.editingKind = -1;
        this.nameEditor.setVisible(false);
        this.nameEditor.setFocused(false);
        this.setFocused(null);
    }

    @Override
    public boolean keyPressed(int keyCode, int scanCode, int modifiers) {
        if (this.editingKind >= 0) {
            if (keyCode == GLFW.GLFW_KEY_ENTER || keyCode == GLFW.GLFW_KEY_KP_ENTER) {
                commitEdit();
                return true;
            }
            // Escape closes the editor, not the panel. The panel closing on a mis-key while a name
            // is being typed would lose the name and the place the player was reading.
            if (keyCode == GLFW.GLFW_KEY_ESCAPE) {
                closeEditor();
                return true;
            }
            if (this.nameEditor.keyPressed(keyCode, scanCode, modifiers)) {
                return true;
            }
        }
        // Escape on a settings page returns to the panel rather than closing it: the page is one
        // step deeper, and leaving two steps with one keystroke is how a player loses his place.
        if (keyCode == GLFW.GLFW_KEY_ESCAPE && pageOpen()) {
            this.menu.requestOpenSwitch(-1);
            return true;
        }
        return super.keyPressed(keyCode, scanCode, modifiers);
    }

    // ---------------------------------------------------------------- background

    @Override
    protected void renderBg(GuiGraphics graphics, float partialTick, int mouseX, int mouseY) {
        panel(graphics, leftPos, topPos, DriverCabMenu.WIDTH, DriverCabMenu.HEIGHT);
        if (pageOpen()) {
            // The page keeps the frame and the three identity rows, and drops the rest: the rules
            // are drawn where the sections are, and on a page with different sections they would
            // cut through the middle of a chip row.
            graphics.fill(ax(DriverCabMenu.MARGIN), ay(DriverCabMenu.RULES[0]),
                    ax(DriverCabMenu.WIDTH - DriverCabMenu.MARGIN), ay(DriverCabMenu.RULES[0]) + 1,
                    SHADOW);
            graphics.fill(ax(DriverCabMenu.MARGIN), ay(DriverCabMenu.RULES[0]) + 1,
                    ax(DriverCabMenu.WIDTH - DriverCabMenu.MARGIN), ay(DriverCabMenu.RULES[0]) + 2,
                    HIGHLIGHT);
            pageKeys(graphics, mouseX, mouseY);
            return;
        }
        for (int y : DriverCabMenu.RULES) {
            graphics.fill(ax(DriverCabMenu.MARGIN), ay(y),
                    ax(DriverCabMenu.WIDTH - DriverCabMenu.MARGIN), ay(y) + 1, SHADOW);
            graphics.fill(ax(DriverCabMenu.MARGIN), ay(y) + 1,
                    ax(DriverCabMenu.WIDTH - DriverCabMenu.MARGIN), ay(y) + 2, HIGHLIGHT);
        }
        slider(graphics, mouseX, mouseY);

        boolean permitted = this.menu.permitted();
        for (int i = 0; i < CabPanel.SWITCHES; i++) {
            int x = ax(cellRelX(i));
            int y = ay(cellRelY(i));
            boolean over = isOver(x, y, DriverCabMenu.SWITCH_CELL_W,
                    DriverCabMenu.SWITCH_CELL_H, mouseX, mouseY);
            if (!permitted) {
                sunkKey(graphics, x, y, DriverCabMenu.SWITCH_CELL_W,
                        DriverCabMenu.SWITCH_CELL_H);
            } else {
                greyKey(graphics, x, y, DriverCabMenu.SWITCH_CELL_W,
                        DriverCabMenu.SWITCH_CELL_H, over);
            }
        }
    }

    // ---------------------------------------------------------------- labels

    @Override
    protected void renderLabels(GuiGraphics graphics, int mouseX, int mouseY) {
        graphics.drawString(this.font, this.title, DriverCabMenu.MARGIN, 6, TEXT, false);
        identity(graphics);
        role(graphics, mouseX, mouseY);
        end(graphics, mouseX, mouseY);
        if (pageOpen()) {
            switchPage(graphics, mouseX, mouseY);
            return;
        }
        throttleSection(graphics, mouseX, mouseY);
        brakeSection(graphics);
        switchSection(graphics, mouseX, mouseY);
        keySection(graphics, mouseX, mouseY);
        readouts(graphics);
        state(graphics);
    }

    private void identity(GuiGraphics graphics) {
        int y = DriverCabMenu.ROW_IDENTITY_Y;
        String cab = this.menu.cabName();
        Component loco = cabLabel();
        if (this.editingKind != 0) {
            graphics.drawString(this.font, loco, DriverCabMenu.MARGIN, y, TEXT, false);
        }
        // Read-only: the train's name is set on the automatic unit. Shown here because a driver
        // still needs to know which train he is standing in, and it is one string on a row that has
        // room for it.
        Component service = trainLabel();
        graphics.drawString(this.font, service,
                DriverCabMenu.WIDTH - DriverCabMenu.MARGIN - this.font.width(service), y,
                TEXT, false);
    }

    private Component cabLabel() {
        String cab = this.menu.cabName();
        return Component.translatable("create_railway_engineering.cab.loco",
                cab.isEmpty() ? "-" : cab);
    }

    private Component trainLabel() {
        String train = this.menu.trainName();
        // A rake cut off the back of a train has no number until a desk takes it. A dash reads as a
        // panel that failed to look the answer up; saying the rake is waiting for one says what
        // actually happened, and it is the same fact the unit's window calls "unnamed".
        //
        // It also has to say *which* rake. Two unnamed rakes in one yard were indistinguishable on
        // this row, so a dispatcher reading the plates had nothing to tell them apart by. The
        // locomotive number does the job: it is unique in the save, never reissued, and it is what
        // the yard would write on the standing-wagon list. It is drawn dim, because it is a
        // locomotive's number standing in for a train's call sign, not a call sign.
        Component shown;
        if (!train.isEmpty()) {
            shown = Component.literal(train);
        } else {
            String number = this.menu.cabNumber();
            shown = number.isEmpty()
                    ? Component.translatable("create_railway_engineering.cab.train.pending")
                    : Component.translatable("create_railway_engineering.cab.train.pending.with",
                            Component.literal(number).withStyle(ChatFormatting.DARK_GRAY));
        }
        return Component.translatable("create_railway_engineering.cab.train", shown);
    }

    private void role(GuiGraphics graphics, int mouseX, int mouseY) {
        int y = DriverCabMenu.ROW_ROLE_Y;
        Component caption;
        if (this.menu.isLead()) {
            caption = this.menu.consistSize() > 1
                    ? Component.translatable("create_railway_engineering.cab.role.lead",
                            this.menu.consistSize())
                    : Component.translatable("create_railway_engineering.cab.role.single");
        } else {
            String lead = this.menu.leadNumber();
            caption = Component.translatable("create_railway_engineering.cab.role.helper",
                    lead.isEmpty() ? "-" : lead);
        }
        graphics.drawString(this.font, caption, DriverCabMenu.MARGIN, y,
                this.menu.isLead() ? TEXT : QUIET, false);
        if (!this.menu.isLead()) {
            action(graphics, "create_railway_engineering.cab.action.takelead", y,
                    mouseX, mouseY, this.menu.permitted());
        }
    }

    private void end(GuiGraphics graphics, int mouseX, int mouseY) {
        int y = DriverCabMenu.ROW_END_Y;
        String endName = DriveControls.endName(this.menu.endIndex());
        Component caption;
        if (this.menu.endCount() <= 1) {
            caption = Component.translatable("create_railway_engineering.cab.end.single");
        } else if (this.menu.isActiveEnd()) {
            caption = Component.translatable("create_railway_engineering.cab.end.active", endName);
        } else {
            caption = Component.translatable("create_railway_engineering.cab.end.locked", endName);
        }
        graphics.drawString(this.font, caption, DriverCabMenu.MARGIN, y,
                this.menu.isActiveEnd() ? TEXT : QUIET, false);
        if (this.menu.isLead() && this.menu.endCount() > 1) {
            action(graphics, "create_railway_engineering.cab.action.changeend", y,
                    mouseX, mouseY, this.menu.permitted());
        }
    }

    /**
     * The throttle section.
     *
     * <p>The heading carries the mode, because the mode is a property of the handle rather than a
     * number, and the word is the button. The rating below is a value on a scale, so it gets the
     * slider.
     */
    private void throttleSection(GuiGraphics graphics, int mouseX, int mouseY) {
        int y = DriverCabMenu.ROW_THROTTLE_Y;
        graphics.drawString(this.font, Component.translatable(
                "create_railway_engineering.cab.section.throttle"), DriverCabMenu.MARGIN, y,
                TEXT, false);

        Component mode = modeLabel();
        boolean live = this.menu.permitted();
        boolean over = live && isOver(ax(modeRelX()), ay(y - 1), this.font.width(mode), 11,
                mouseX, mouseY);
        graphics.drawString(this.font, mode, modeRelX(), y,
                live ? (over ? ACTION_HOVER : ACTION) : NO_ACTION, false);

        int ry = DriverCabMenu.ROW_MAX_Y;
        Component caption = Component.translatable("create_railway_engineering.cab.max");
        graphics.drawString(this.font, caption, DriverCabMenu.MARGIN, ry, TEXT, false);
        // The rating's mode, between the caption and the plate: a word that doubles as the button.
        // "Auto" is the driveline's own top speed; "Manual" means the number on the plate is the
        // driver's, which is what a hand on the slider makes it. Placed after the caption rather
        // than at a fixed x, because "构造速度" and "Rated speed" are two very different widths.
        boolean auto = this.menu.maxAuto();
        Component rate = Component.translatable(auto
                ? "create_railway_engineering.cab.max.auto"
                : "create_railway_engineering.cab.max.manual");
        int rateX = rateModeX();
        boolean hotRate = live && isOver(ax(rateX), ay(ry - 1), this.font.width(rate), 11,
                mouseX, mouseY);
        graphics.drawString(this.font, rate, rateX, ry,
                live ? (hotRate ? ACTION_HOVER : ACTION) : NO_ACTION, false);
        Component value = Component.translatable("create_railway_engineering.cab.max.kmh",
                String.format(java.util.Locale.ROOT, "%.0f", dragValue() * 3.6));
        plateValue(graphics, value, ry);
    }

    /** Where the rating's mode word starts, panel-relative: just past the caption. */
    private int rateModeX() {
        return DriverCabMenu.MARGIN
                + this.font.width(Component.translatable("create_railway_engineering.cab.max")) + 6;
    }

    /** The brake: one line, its percentage, and whether it is holding the throttle down. */
    private void brakeSection(GuiGraphics graphics) {
        int y = DriverCabMenu.ROW_BRAKE_Y;
        graphics.drawString(this.font, Component.translatable(
                "create_railway_engineering.cab.section.brake"), DriverCabMenu.MARGIN, y,
                TEXT, false);
        float brake = this.menu.brake();
        Component value = brake <= DriveControls.ZERO
                ? Component.translatable("create_railway_engineering.cab.brake.released")
                : Component.translatable("create_railway_engineering.cab.brake.percent",
                        Math.round(brake * 100));
        plateValue(graphics, value, y);
    }

    /**
     * The six caps, two columns of three.
     *
     * <p>A cap has one identity, and the cell shows that and its state. Unnamed, the identity is
     * "Switch 3", the only thing telling it apart from its neighbour; named, the identity is the
     * name and the number is gone, because after the cap is called something the slot number says
     * nothing about the lamp and everything about the block.
     *
     * <p>What the cap is <em>wired to</em> is not repeated here. It is a setting, it changes under
     * the player's hand while he is in this panel, and writing "Switch 3 - Headlight - On" into a
     * ninety-pixel cell leaves no room for a name: the three together overflow the cell in Chinese
     * and by half in English. The function is one hover away, on the cell and on the cap itself.
     *
     * <p>The state is written out rather than left to the coloured pip this row used to carry: a
     * pip has to be learned, "on" does not, and the words are the same ones the tooltip uses.
     */
    private void switchSection(GuiGraphics graphics, int mouseX, int mouseY) {
        int y = DriverCabMenu.ROW_SWITCH_Y;
        Component caption = Component.translatable(
                "create_railway_engineering.cab.section.switches");
        graphics.drawString(this.font, caption, DriverCabMenu.MARGIN, y, TEXT, false);

        boolean live = this.menu.permitted();
        for (int i = 0; i < CabPanel.SWITCHES; i++) {
            boolean on = this.menu.switchOn(i);
            boolean wired = this.menu.switchWired(i);
            String named = this.menu.switchName(i);
            Component label = named.isEmpty()
                    ? Component.translatable("create_railway_engineering.cab.switch.cell",
                            String.valueOf(i + 1))
                    : Component.literal(named);
            // A cap with no address has nothing to be open or closed onto, so it carries no state:
            // the cell reports the cap, and an unwired cap is simply a name.
            Component state = wired ? CabAimTooltip.state(on) : null;

            int x = cellRelX(i);
            int ty = cellRelY(i) + 2;
            if (this.editingKind == 2 + i) {
                continue;
            }
            int colour = !live ? QUIET : TEXT;
            int room = DriverCabMenu.SWITCH_CELL_W - 8;
            if (state != null) {
                room -= 3 + this.font.width(state);
            }
            label = Component.literal(fit(label.getString(), room));
            graphics.drawString(this.font, label, x + 4, ty, colour, false);
            if (state != null) {
                graphics.drawString(this.font, Component.literal(" \u00b7 ").append(state),
                        x + 4 + this.font.width(label), ty, live ? LIT : QUIET, false);
            }
        }

        // -- the engine group, as the caption row's own right-hand chip ----------------------
        // It is not a seventh switch, so it does not get a cell in the rank: a cell would make it
        // read as one more lamp, and a cell in that column is where index 2's key already lives.
        // It reads the way this panel's other actions do - caption on the left, action on the
        // right - and it is cut short of the caption instead of running over it.
        if (this.menu.engineKeys() && this.editingKind != 2 + CabPanel.ENGINE_CAP) {
            Component chip = engineChip();
            boolean over = this.menu.permitted()
                    && isOver(ax(engineChipX()), ay(y - 1), this.font.width(chip), 11,
                            mouseX, mouseY);
            graphics.drawString(this.font, chip, engineChipX(), y,
                    !live ? QUIET : over ? ACTION_HOVER : ACTION, false);
        }
    }

    /**
     * What the engine chip says: the group's name and the key it is latched on.
     *
     * <p>Only the name is cut to fit. The latched key is the reading a driver glances at, so it
     * keeps its room and the name loses its tail first.
     */
    private Component engineChip() {
        String named = this.menu.switchName(CabPanel.ENGINE_CAP);
        Component name = named.isEmpty()
                ? Component.translatable("create_railway_engineering.cab.engine.cell")
                : Component.literal(named);
        Component tail = Component.literal(" \u00b7 ").append(
                Component.translatable(engineKeyLabel(this.menu.engineKey())));
        int room = DriverCabMenu.WIDTH - 2 * DriverCabMenu.MARGIN
                - this.font.width(Component.translatable(
                        "create_railway_engineering.cab.section.switches"))
                - 6 - this.font.width(tail);
        return Component.literal(fit(name.getString(), room)).append(tail);
    }

    /** Right-aligned, so the chip ends where the caption row's other values end. */
    private int engineChipX() {
        return DriverCabMenu.WIDTH - DriverCabMenu.MARGIN - this.font.width(engineChip());
    }

    /** The name of one engine key's state, as the panel and the tooltips write it. */
    private static String engineKeyLabel(int key) {
        return switch (key) {
            case CabPanel.ENGINE_RUN -> "create_railway_engineering.cab.engine.run";
            case CabPanel.ENGINE_IDLE -> "create_railway_engineering.cab.engine.idle";
            default -> "create_railway_engineering.cab.engine.stop";
        };
    }

    /** Cuts a label down to a cell, marking the cut so a long name is not mistaken for a short one. */
    private String fit(String text, int width) {
        if (width <= 0 || this.font.width(text) <= width) {
            return text;
        }
        String ellipsis = "\u2026";
        return this.font.plainSubstrByWidth(text, Math.max(0, width - this.font.width(ellipsis)))
                + ellipsis;
    }

    private void keySection(GuiGraphics graphics, int mouseX, int mouseY) {
        int y = DriverCabMenu.ROW_KEY_Y;
        graphics.drawString(this.font, Component.translatable(
                "create_railway_engineering.cab.section.key"), DriverCabMenu.MARGIN, y,
                TEXT, false);
        Component auth = authLabel();
        boolean overAuth = isOver(ax(authRelX()), ay(y - 1), this.font.width(auth), 11,
                mouseX, mouseY);
        graphics.drawString(this.font, auth, authRelX(), y,
                overAuth ? ACTION_HOVER : ACTION, false);

        int ny = DriverCabMenu.ROW_KEY_NAME_Y;
        Component owner = this.menu.keyOwnerName().isEmpty()
                ? Component.translatable("create_railway_engineering.cab.auth.unbound")
                : Component.translatable("create_railway_engineering.cab.auth.owner",
                        this.menu.keyOwnerName());
        graphics.drawString(this.font, owner, DriverCabMenu.MARGIN, ny, TEXT, false);
        action(graphics, "create_railway_engineering.cab.action.bind", ny, mouseX, mouseY, true);
    }

    /** Speed, and what the handles are asking for. */
    private void readouts(GuiGraphics graphics) {
        int y = DriverCabMenu.ROW_SPEED_Y;
        Component caption = Component.translatable("create_railway_engineering.cab.actual");
        graphics.drawString(this.font, caption, DriverCabMenu.MARGIN, y, TEXT, false);
        int x = DriverCabMenu.MARGIN + this.font.width(caption) + 4;
        float actual = this.menu.actualMps();
        // A block is a metre, so km/h is the only conversion there is, and it is the one a driver
        // reads. The rating row was already converted; this one kept its m/s figure for a round
        // longer, which made the panel disagree with the screen above it.
        Component left = Float.isNaN(actual)
                ? Component.translatable("create_railway_engineering.cab.actual.none")
                : Component.translatable("create_railway_engineering.cab.actual.kmh",
                        String.format(java.util.Locale.ROOT, "%.0f", Math.abs(actual) * 3.6));
        graphics.drawString(this.font, left, x, y, TEXT, false);

        Component target = Component.translatable("create_railway_engineering.cab.target.kmh",
                String.format(java.util.Locale.ROOT, "%.0f",
                        Math.abs(this.menu.targetMps()) * 3.6));
        int width = this.font.width(target) + 8;
        int plateX = DriverCabMenu.WIDTH - DriverCabMenu.MARGIN - width;
        plate(graphics, plateX, y - 2, width, 12);
        graphics.drawString(this.font, target, plateX + 4, y, INK, false);
        Component targetCaption = Component.translatable(
                "create_railway_engineering.cab.target");
        graphics.drawString(this.font, targetCaption, plateX - 4 - this.font.width(targetCaption),
                y, QUIET, false);
    }

    /**
     * The state line: what the train is doing, and who decided it.
     *
     * <p>Interlock and the key take priority over the handles: whichever way they are set, they are
     * not what the train is doing, and saying so is the whole reason this line exists.
     */
    private void state(GuiGraphics graphics) {
        int y = DriverCabMenu.ROW_STATE_Y;
        graphics.drawString(this.font, Component.translatable(
                "create_railway_engineering.cab.state"), DriverCabMenu.MARGIN, y, TEXT, false);

        Component value;
        int colour;
        if (this.menu.held()) {
            value = Component.translatable("create_railway_engineering.cab.state.held");
            colour = HELD;
        } else if (!this.menu.permitted()) {
            value = Component.translatable("create_railway_engineering.cab.state.notdriver");
            colour = HELD;
        } else if (!this.menu.linked()) {
            value = Component.translatable("create_railway_engineering.cab.state.nogearbox");
            colour = WARNING;
        } else if (this.menu.brake() > DriveControls.ZERO) {
            value = Component.translatable("create_railway_engineering.cab.state.braked");
            colour = WARNING;
        } else if (this.menu.reverser() == 0) {
            value = Component.translatable("create_railway_engineering.cab.state.midposition");
            colour = QUIET;
        } else if (this.menu.power() <= DriveControls.ZERO) {
            value = Component.translatable("create_railway_engineering.cab.state.idle");
            colour = QUIET;
        } else {
            value = Component.translatable(this.menu.reverser() > 0
                    ? "create_railway_engineering.cab.state.forward"
                    : "create_railway_engineering.cab.state.reverse");
            colour = this.menu.reverser() > 0 ? RUNNING : HELD;
        }
        graphics.drawString(this.font, value,
                DriverCabMenu.WIDTH - DriverCabMenu.MARGIN - this.font.width(value), y, colour,
                false);
    }

    // ---------------------------------------------------------------- slider

    /** The rating under the hand while dragging, otherwise the console's own value. */
    private double dragValue() {
        return draggingMax ? dragMax : this.menu.maxMps();
    }

    private void slider(GuiGraphics graphics, int mouseX, int mouseY) {
        int x0 = ax(DriverCabMenu.SLIDER_X);
        int x1 = x0 + DriverCabMenu.SLIDER_W;
        int middle = ay(DriverCabMenu.SLIDER_Y + DriverCabMenu.SLIDER_H / 2);
        int barTop = middle - 4;
        int barBottom = middle + 4;
        boolean live = this.menu.permitted();

        graphics.fill(x0 - 3, barTop, x1 + 3, barBottom, BRASS_OUTLINE);
        graphics.fill(x0 - 2, barTop + 1, x1 + 2, barBottom - 1, BRASS_SHADE);

        double fraction = (dragValue() - DriveControls.MIN_MAX_MPS)
                / (DriveControls.MAX_MAX_MPS - DriveControls.MIN_MAX_MPS);
        int centre = x0 + (int) Math.round(Mth.clamp(fraction, 0.0, 1.0) * DriverCabMenu.SLIDER_W);
        graphics.fill(x0 - 2, barTop + 1, centre, barBottom - 1, live ? BRASS : BRASS_SHADE);
        graphics.fill(x0 - 2, barTop + 1, centre, barTop + 2, BRASS_LIGHT);

        // Decades of the scale, at the round numbers a driver would look for.
        for (int mark = 20; mark <= 120; mark += 20) {
            double f = (mark - DriveControls.MIN_MAX_MPS)
                    / (DriveControls.MAX_MAX_MPS - DriveControls.MIN_MAX_MPS);
            int mx = x0 + (int) Math.round(f * DriverCabMenu.SLIDER_W);
            graphics.fill(mx, barTop + 1, mx + 1, barBottom - 1, INK);
        }

        int top = middle - 8;
        int bottom = middle + 8;
        boolean hot = draggingMax || isOver(x0 - 3, top, DriverCabMenu.SLIDER_W + 6, 16,
                mouseX, mouseY);
        graphics.fill(centre - 4, top, centre + 4, bottom, BRASS_OUTLINE);
        graphics.fill(centre - 3, top + 1, centre + 3, bottom - 1, hot ? HIGHLIGHT : BRASS_LIGHT);
        graphics.fill(centre - 3, bottom - 2, centre + 3, bottom - 1, BRASS);
        graphics.fill(centre, top + 3, centre + 1, bottom - 3, BRASS_SHADE);
    }

    private void dragTo(double mouseX) {
        int x0 = ax(DriverCabMenu.SLIDER_X);
        double fraction = Mth.clamp((mouseX - x0) / (double) DriverCabMenu.SLIDER_W, 0.0, 1.0);
        double raw = DriveControls.MIN_MAX_MPS
                + fraction * (DriveControls.MAX_MAX_MPS - DriveControls.MIN_MAX_MPS);
        // Half a metre per second of resolution: finer than the train can hold, coarse enough that
        // the number on the plate stops changing while the hand is still.
        dragMax = Math.round(raw * 2.0) / 2.0;
    }

    // ---------------------------------------------------------------- clicks

    @Override
    public boolean mouseClicked(double mouseX, double mouseY, int button) {
        if (button != 0) {
            return super.mouseClicked(mouseX, mouseY, button);
        }
        int mx = (int) mouseX;
        int my = (int) mouseY;

        // A press anywhere else accepts the editor: a name is finished when the player moves on,
        // which is what every other text field in the game does.
        if (this.editingKind >= 0 && !this.nameEditor.isMouseOver(mouseX, mouseY)) {
            commitEdit();
        }

        if (pageOpen()) {
            if (pageClicked(mx, my)) {
                return true;
            }
            // Nothing else on the main page exists while a page is open - the frequency wells sit
            // where the cap cells were, and a press meant for a slot must not also open a page.
            return super.mouseClicked(mouseX, mouseY, button);
        }

        // The two names on the identity row: the locomotive's is a field a player changes here, the
        // train's is not - that one moved to the automatic unit, which is the block that owns the
        // consist. Its half of the row is now a read-out, so it takes no press.
        int iy = ay(DriverCabMenu.ROW_IDENTITY_Y - 1);
        int locoWidth = this.font.width(cabLabel());
        if (isOver(ax(DriverCabMenu.MARGIN), iy, locoWidth, 11, mx, my)) {
            beginEdit(0, ax(DriverCabMenu.MARGIN) - 2, iy - 1, Math.max(80, locoWidth + 4),
                    this.menu.cabName());
            return true;
        }

        // The slider takes the press and is followed by the drag. Its grab area reaches up over the
        // rating's row, so the mode button is tested first - otherwise the knob would swallow the
        // press and the button would look broken on its lower half.
        int sx = ax(DriverCabMenu.SLIDER_X);
        int sy = ay(DriverCabMenu.SLIDER_Y - 8);
        if (this.menu.permitted()
                && isOver(ax(rateModeX()), ay(DriverCabMenu.ROW_MAX_Y - 1), 48, 11, mx, my)) {
            this.menu.requestMaxAuto(!this.menu.maxAuto());
            return true;
        }
        if (this.menu.permitted() && isOver(sx - 3, sy, DriverCabMenu.SLIDER_W + 6, 24, mx, my)) {
            draggingMax = true;
            dragTo(mouseX);
            return true;
        }
        if (!this.menu.isLead() && actionHit("create_railway_engineering.cab.action.takelead",
                DriverCabMenu.ROW_ROLE_Y, mx, my)) {
            this.menu.requestKey();
            return true;
        }
        if (this.menu.isLead() && this.menu.endCount() > 1
                && actionHit("create_railway_engineering.cab.action.changeend",
                        DriverCabMenu.ROW_END_Y, mx, my)) {
            this.menu.requestEnd();
            return true;
        }
        if (this.menu.permitted() && isOver(ax(modeRelX()),
                ay(DriverCabMenu.ROW_THROTTLE_Y - 1), this.font.width(modeLabel()), 11, mx, my)) {
            this.menu.requestStepped(!this.menu.stepped());
            return true;
        }
        for (int i = 0; i < CabPanel.SWITCHES; i++) {
            if (!isOver(ax(cellRelX(i)), ay(cellRelY(i)), DriverCabMenu.SWITCH_CELL_W,
                    DriverCabMenu.SWITCH_CELL_H, mx, my)) {
                continue;
            }
            if (this.menu.permitted()) {
                // Shift names the cap, a plain click wires it. Naming is the rarer act - a player
                // names a switch once and flips it a hundred times - so it takes the modifier.
                if (hasShiftDown()) {
                    beginEdit(2 + i, ax(cellRelX(i)), ay(cellRelY(i)),
                            DriverCabMenu.SWITCH_CELL_W, this.menu.switchName(i));
                } else {
                    this.menu.requestOpenSwitch(i);
                }
            }
            return true;
        }
        if (this.menu.engineKeys() && isOver(ax(engineChipX()),
                ay(DriverCabMenu.ROW_SWITCH_Y - 1), this.font.width(engineChip()), 11, mx, my)) {
            if (this.menu.permitted()) {
                if (hasShiftDown()) {
                    beginEdit(2 + CabPanel.ENGINE_CAP,
                            ax(DriverCabMenu.WIDTH - DriverCabMenu.MARGIN
                                    - DriverCabMenu.SWITCH_CELL_W),
                            ay(DriverCabMenu.ROW_SWITCH_Y - 2), DriverCabMenu.SWITCH_CELL_W,
                            this.menu.switchName(CabPanel.ENGINE_CAP));
                } else {
                    this.menu.requestOpenSwitch(CabPanel.ENGINE_CAP);
                }
            }
            return true;
        }
        if (isOver(ax(authRelX()), ay(DriverCabMenu.ROW_KEY_Y - 1),
                this.font.width(authLabel()), 11, mx, my)) {
            this.menu.requestAuth(!this.menu.authEnabled());
            return true;
        }
        if (this.menu.permitted() && actionHit("create_railway_engineering.cab.action.bind",
                DriverCabMenu.ROW_KEY_NAME_Y, mx, my)) {
            if (this.menu.keyOwnerName().isEmpty() || !this.menu.authEnabled()) {
                this.menu.requestBindKey();
            } else {
                this.menu.requestClearKey();
            }
            return true;
        }
        return super.mouseClicked(mouseX, mouseY, button);
    }

    @Override
    public boolean mouseDragged(double mouseX, double mouseY, int button, double dragX, double dragY) {
        if (draggingMax) {
            dragTo(mouseX);
            return true;
        }
        return super.mouseDragged(mouseX, mouseY, button, dragX, dragY);
    }

    @Override
    public boolean mouseReleased(double mouseX, double mouseY, int button) {
        if (draggingMax) {
            draggingMax = false;
            this.menu.requestMax(dragMax);
            return true;
        }
        return super.mouseReleased(mouseX, mouseY, button);
    }

    @Override
    public void render(GuiGraphics graphics, int mouseX, int mouseY, float partialTick) {
        super.render(graphics, mouseX, mouseY, partialTick);
        int mx = (int) mouseX;
        int my = (int) mouseY;
        for (int i = 0; !pageOpen() && i < CabPanel.SWITCHES; i++) {
            if (!isOver(ax(cellRelX(i)), ay(cellRelY(i)), DriverCabMenu.SWITCH_CELL_W,
                    DriverCabMenu.SWITCH_CELL_H, mx, my)) {
                continue;
            }
            String named = this.menu.switchName(i);
            Component title = named.isEmpty()
                    ? Component.translatable("create_railway_engineering.cab.switch.cell",
                            String.valueOf(i + 1))
                    : Component.literal(named);
            graphics.renderComponentTooltip(this.font, java.util.List.of(
                    title,
                    Component.translatable("create_railway_engineering.cab.switch.hint")),
                    mx, my);
            return;
        }
        if (this.menu.engineKeys() && !pageOpen() && isOver(ax(engineChipX()),
                ay(DriverCabMenu.ROW_SWITCH_Y - 1), this.font.width(engineChip()), 11, mx, my)) {
            String named = this.menu.switchName(CabPanel.ENGINE_CAP);
            Component title = named.isEmpty()
                    ? Component.translatable("create_railway_engineering.cab.engine.cell")
                    : Component.literal(named);
            graphics.renderComponentTooltip(this.font, java.util.List.of(
                    title,
                    Component.translatable(engineKeyLabel(this.menu.engineKey())),
                    Component.translatable("create_railway_engineering.cab.engine.hint")),
                    mx, my);
            return;
        }
    }

    // ---------------------------------------------------------------- the switch page

    /** Whether one cap's settings page is showing. */
    private boolean pageOpen() {
        return this.menu.openCap() >= 0;
    }

    /** Where a value starts on a page row that begins with a caption. */
    private int pageValueX(Component caption) {
        return DriverCabMenu.MARGIN + this.font.width(caption) + 8;
    }

    /**
     * The page's furniture: the two address wells and the two reach keys.
     *
     * <p>Drawn in {@code renderBg} with screen coordinates; the words on them come after, in
     * {@code renderLabels}, in panel coordinates. Mixing the two is the one mistake this panel has
     * made and it is invisible in code review: the plate moves, the text does not.
     */
    private void pageKeys(GuiGraphics graphics, int mouseX, int mouseY) {
        int cap = this.menu.openCap();
        boolean permitted = this.menu.permitted();
        for (int i = 0; i < 2; i++) {
            int x = ax(DriverCabMenu.SWITCH_SLOT_X + i * DriverCabMenu.SWITCH_SLOT_STEP);
            int y = ay(PAGE_WELL_Y);
            boolean over = permitted && isOver(x, y, PAGE_WELL, PAGE_WELL, mouseX, mouseY);
            if (over) {
                greyKey(graphics, x, y, PAGE_WELL, PAGE_WELL, true);
            } else {
                sunkKey(graphics, x, y, PAGE_WELL, PAGE_WELL);
            }
        }
        // Both reach keys are always shown, even with no address stamped: a cap can be given its
        // reach before its items, and hiding the row would read as a missing feature.
        boolean far = this.menu.switchFar(cap);
        boolean wired = this.menu.switchWired(cap);
        for (int i = 0; i < 2; i++) {
            int x = ax(PAGE_RANGE_KEY_X[i]);
            int y = ay(PAGE_RANGE_KEY_Y);
            boolean over = permitted && wired
                    && isOver(x, y, PAGE_RANGE_KEY_W, PAGE_RANGE_KEY_H, mouseX, mouseY);
            if (!permitted || !wired || (i == 1) == far) {
                sunkKey(graphics, x, y, PAGE_RANGE_KEY_W, PAGE_RANGE_KEY_H);
            } else {
                greyKey(graphics, x, y, PAGE_RANGE_KEY_W, PAGE_RANGE_KEY_H, over);
            }
        }
        graphics.fill(ax(DriverCabMenu.MARGIN), ay(PAGE_RULE_Y),
                ax(DriverCabMenu.WIDTH - DriverCabMenu.MARGIN), ay(PAGE_RULE_Y) + 1, SHADOW);
        graphics.fill(ax(DriverCabMenu.MARGIN), ay(PAGE_RULE_Y) + 1,
                ax(DriverCabMenu.WIDTH - DriverCabMenu.MARGIN), ay(PAGE_RULE_Y) + 2, HIGHLIGHT);

        if (cap == CabPanel.ENGINE_CAP) {
            for (int i = 0; i < CabPanel.ENGINE_KEYS; i++) {
                int x = ax(DriverCabMenu.MARGIN);
                int y = ay(PAGE_ENGINE_Y + i * PAGE_ENGINE_ROW);
                boolean over = permitted && isOver(x, y, pageEngineW(), PAGE_ENGINE_H, mouseX, mouseY);
                if (over) {
                    greyKey(graphics, x, y, pageEngineW(), PAGE_ENGINE_H, true);
                } else {
                    sunkKey(graphics, x, y, pageEngineW(), PAGE_ENGINE_H);
                }
            }
        }
    }

    /**
     * The words on the switch page: a name, two addresses, a reach, a channel.
     *
     * <p><b>Every coordinate here is panel-relative.</b> This runs inside {@code renderLabels},
     * whose pose is already translated by the panel's corner, so {@code ax()} belongs to hit tests
     * and nowhere else.
     */
    private void switchPage(GuiGraphics graphics, int mouseX, int mouseY) {
        int cap = this.menu.openCap();
        String named = this.menu.switchName(cap);
        Component title;
        if (named.isEmpty()) {
            title = cap == CabPanel.ENGINE_CAP
                    ? Component.translatable("create_railway_engineering.cab.engine.cell")
                    : Component.translatable("create_railway_engineering.cab.switch.cell",
                            String.valueOf(cap + 1));
        } else {
            title = Component.literal(named);
        }
        graphics.drawString(this.font, title, DriverCabMenu.MARGIN, PAGE_CAP_Y, TEXT, false);
        action(graphics, "create_railway_engineering.cab.switch.back", PAGE_CAP_Y, mouseX,
                mouseY, true);

        // -- the name, over the line that separates the page's two halves --------------------
        Component nameCap = Component.translatable("create_railway_engineering.cab.switch.name");
        graphics.drawString(this.font, nameCap, DriverCabMenu.MARGIN, PAGE_NAME_Y, QUIET, false);
        if (this.editingKind != 2 + cap) {
            int x = pageValueX(nameCap);
            Component value = named.isEmpty()
                    ? Component.translatable("create_railway_engineering.cab.switch.name.none")
                    : Component.literal(named);
            graphics.drawString(this.font, value, x, PAGE_NAME_Y,
                    named.isEmpty() ? QUIET : ACTION, false);
            graphics.fill(x, PAGE_NAME_Y + 9, DriverCabMenu.WIDTH - DriverCabMenu.MARGIN,
                    PAGE_NAME_Y + 10, SHADOW);
        }

        // -- the two addresses ---------------------------------------------------------------
        // Just the caption. A right-aligned hint sat on this same line and, at nine pixels per
        // character, ran into the caption: the two strings were drawn on top of each other. The
        // rule it stated (a held item stamped as the address, not consumed) is what the wells
        // themselves are for, and the long description says it in words.
        graphics.drawString(this.font, Component.translatable(
                "create_railway_engineering.cab.switch.freq"),
                DriverCabMenu.MARGIN, PAGE_FREQ_Y, TEXT, false);
        // The icons themselves are drawn by the slots, which sit exactly on these two frames: that
        // is what lets AFN find a board under the mouse. Drawing them here as well painted each one
        // twice.

        // -- the reach -----------------------------------------------------------------------
        Component range = Component.translatable("create_railway_engineering.cab.switch.range");
        graphics.drawString(this.font, range, DriverCabMenu.MARGIN, PAGE_RANGE_Y, QUIET, false);
        boolean far = this.menu.switchFar(cap);
        for (int i = 0; i < 2; i++) {
            Component label = Component.translatable(i == 0
                    ? "create_railway_engineering.cab.switch.range.local"
                    : "create_railway_engineering.cab.switch.range.any");
            int x = PAGE_RANGE_KEY_X[i] + (PAGE_RANGE_KEY_W - this.font.width(label)) / 2;
            graphics.drawString(this.font, label, x, PAGE_RANGE_KEY_Y + 3,
                    (i == 1) == far || !this.menu.permitted() ? QUIET : TEXT, false);
        }

        // -- three lines of footnotes --------------------------------------------------------
        if (cap == CabPanel.ENGINE_CAP) {
            engineLevels(graphics);
            return;
        }
        Component note = Component.translatable(
                "create_railway_engineering.cab.switch.freq.strength");
        graphics.drawString(this.font, note, DriverCabMenu.MARGIN, PAGE_NOTE_Y, QUIET, false);
        Component reach = Component.translatable(far
                ? "create_railway_engineering.cab.switch.range.any.note"
                : "create_railway_engineering.cab.switch.range.local.note");
        graphics.drawString(this.font, reach, DriverCabMenu.MARGIN,
                PAGE_NOTE_Y + PAGE_NOTE_ROW, QUIET, false);
        Component afn = Component.translatable(ChannelPorts.available()
                ? "create_railway_engineering.cab.switch.afn.hint"
                : "create_railway_engineering.cab.switch.afn.absent");
        graphics.drawString(this.font, afn, DriverCabMenu.MARGIN,
                PAGE_NOTE_Y + PAGE_NOTE_ROW * 2, QUIET, false);
    }

    /**
     * The three key rows, and the two lines that explain the numbers on them.
     *
     * <p>The strengths are shown because they are the one thing about this control that cannot be
     * guessed: the engine's redstone is inverted against every other block on the desk, so "stop is
     * 15" has to be written down somewhere a player will read it.
     */
    private void engineLevels(GuiGraphics graphics) {
        boolean live = this.menu.permitted();
        int latched = this.menu.engineKey();
        for (int i = 0; i < CabPanel.ENGINE_KEYS; i++) {
            int y = PAGE_ENGINE_Y + i * PAGE_ENGINE_ROW + 2;
            boolean on = latched == i;
            Component label = Component.translatable(engineKeyLabel(i));
            graphics.drawString(this.font, label, DriverCabMenu.MARGIN + 5, y,
                    !live ? QUIET : on ? LIT : TEXT, false);
            Component strength = Component.translatable(
                    "create_railway_engineering.cab.engine.strength",
                    String.valueOf(CabPanel.ENGINE_LEVEL[i]));
            graphics.drawString(this.font, strength,
                    DriverCabMenu.WIDTH - DriverCabMenu.MARGIN - 5 - this.font.width(strength),
                    y, QUIET, false);
        }
        Component note = Component.translatable("create_railway_engineering.cab.engine.note");
        graphics.drawString(this.font, note, DriverCabMenu.MARGIN,
                PAGE_ENGINE_Y + CabPanel.ENGINE_KEYS * PAGE_ENGINE_ROW + 4, QUIET, false);
        Component hint = Component.translatable(ChannelPorts.available()
                ? "create_railway_engineering.cab.switch.afn.hint"
                : "create_railway_engineering.cab.switch.afn.absent");
        graphics.drawString(this.font, hint, DriverCabMenu.MARGIN,
                PAGE_ENGINE_Y + CabPanel.ENGINE_KEYS * PAGE_ENGINE_ROW + 4 + PAGE_NOTE_ROW,
                QUIET, false);
    }

    /**
     * Clicks on the switch page. Returns false when the press is not the page's.
     *
     * <p>The two wells come before everything else: they sit over the row the main page uses for
     * its switch cells, and a page that let a press through would open the cap underneath.
     */
    private boolean pageClicked(int mx, int my) {
        int cap = this.menu.openCap();
        if (actionHit("create_railway_engineering.cab.switch.back", PAGE_CAP_Y, mx, my)) {
            commitEdit();
            this.menu.requestOpenSwitch(-1);
            return true;
        }
        Component nameCap = Component.translatable("create_railway_engineering.cab.switch.name");
        if (isOver(ax(DriverCabMenu.MARGIN), ay(PAGE_NAME_Y - 1),
                pageValueX(nameCap) + 100 - DriverCabMenu.MARGIN, 11, mx, my)
                && this.menu.permitted()) {
            beginEdit(2 + cap, ax(pageValueX(nameCap)) - 2, ay(PAGE_NAME_Y) - 1, 110,
                    this.menu.switchName(cap));
            return true;
        }
        if (!this.menu.permitted()) {
            return false;
        }
        for (int i = 0; i < 2; i++) {
            int x = ax(DriverCabMenu.SWITCH_SLOT_X + i * DriverCabMenu.SWITCH_SLOT_STEP);
            if (isOver(x, ay(PAGE_WELL_Y), PAGE_WELL, PAGE_WELL, mx, my)) {
                this.menu.requestSwitchStamp(cap, i);
                return true;
            }
        }
        if (this.menu.switchWired(cap)) {
            for (int i = 0; i < 2; i++) {
                if (isOver(ax(PAGE_RANGE_KEY_X[i]), ay(PAGE_RANGE_KEY_Y), PAGE_RANGE_KEY_W,
                        PAGE_RANGE_KEY_H, mx, my)) {
                    this.menu.requestSwitchFar(cap, i == 1);
                    return true;
                }
            }
        }
        if (cap == CabPanel.ENGINE_CAP) {
            for (int i = 0; i < CabPanel.ENGINE_KEYS; i++) {
                if (isOver(ax(DriverCabMenu.MARGIN), ay(PAGE_ENGINE_Y + i * PAGE_ENGINE_ROW),
                        pageEngineW(), PAGE_ENGINE_H, mx, my)) {
                    this.menu.requestEngineKey(i);
                    return true;
                }
            }
        }
        return false;
    }

    // ---------------------------------------------------------------- helpers

    /** Panel-relative to screen pixels, x. */
    private int ax(int rel) {
        return leftPos + rel;
    }

    /** Panel-relative to screen pixels, y. */
    private int ay(int rel) {
        return topPos + rel;
    }

    private static int cellRelX(int index) {
        return DriverCabMenu.MARGIN + (index % 2) * (DriverCabMenu.SWITCH_CELL_W + 6);
    }

    private static int cellRelY(int index) {
        return DriverCabMenu.SWITCH_ROW_Y + (index / 2) * DriverCabMenu.SWITCH_ROW_PITCH;
    }

    private Component modeLabel() {
        return Component.translatable(this.menu.stepped()
                ? "create_railway_engineering.cab.mode.stepped"
                : "create_railway_engineering.cab.mode.continuous");
    }

    private int modeRelX() {
        return DriverCabMenu.WIDTH - DriverCabMenu.MARGIN - this.font.width(modeLabel());
    }

    private Component authLabel() {
        return Component.translatable(this.menu.authEnabled()
                ? "create_railway_engineering.cab.auth.on"
                : "create_railway_engineering.cab.auth.off");
    }

    private int authRelX() {
        return DriverCabMenu.WIDTH - DriverCabMenu.MARGIN - this.font.width(authLabel());
    }

    /** A value in a brass plate, flush right on its row. */
    private void plateValue(GuiGraphics graphics, Component value, int y) {
        int width = this.font.width(value) + 8;
        int x = DriverCabMenu.WIDTH - DriverCabMenu.MARGIN - width;
        plate(graphics, x, y - 2, width, 12);
        graphics.drawString(this.font, value, x + 4, y, INK, false);
    }

    /** A clickable word at the right of a row. */
    private void action(GuiGraphics graphics, String key, int y, int mouseX, int mouseY,
                        boolean enabled) {
        Component label = Component.translatable(key);
        int x = DriverCabMenu.WIDTH - DriverCabMenu.MARGIN - this.font.width(label);
        boolean over = enabled && isOver(ax(x), ay(y - 1), this.font.width(label), 11,
                mouseX, mouseY);
        graphics.drawString(this.font, label, x, y,
                enabled ? (over ? ACTION_HOVER : ACTION) : NO_ACTION, false);
    }

    private boolean actionHit(String key, int y, int mouseX, int mouseY) {
        Component label = Component.translatable(key);
        int x = ax(DriverCabMenu.WIDTH - DriverCabMenu.MARGIN - this.font.width(label));
        return isOver(x, ay(y - 1), this.font.width(label), 11, mouseX, mouseY);
    }

    private static boolean isOver(int x, int y, int width, int height, int mouseX, int mouseY) {
        return mouseX >= x && mouseX < x + width && mouseY >= y && mouseY < y + height;
    }

    private static void greyKey(GuiGraphics graphics, int x, int y, int width, int height,
                                boolean hovered) {
        graphics.fill(x, y, x + width, y + height, KEY_DARK);
        graphics.fill(x, y, x + width - 1, y + height - 1, hovered ? KEY_LIGHT : KEY_FACE);
        graphics.fill(x, y, x + width - 1, y + 1, HIGHLIGHT);
        graphics.fill(x, y, x + 1, y + height - 1, HIGHLIGHT);
    }

    private static void sunkKey(GuiGraphics graphics, int x, int y, int width, int height) {
        graphics.fill(x, y, x + width, y + height, KEY_LIGHT);
        graphics.fill(x, y, x + width - 1, y + height - 1, KEY_SUNK);
        graphics.fill(x, y, x + width - 1, y + 1, SHADOW);
        graphics.fill(x, y, x + 1, y + height - 1, SHADOW);
    }

    private static void plate(GuiGraphics graphics, int x, int y, int width, int height) {
        graphics.fill(x, y, x + width, y + height, BRASS_OUTLINE);
        graphics.fill(x + 1, y + 1, x + width - 1, y + height - 1, BRASS_LIGHT);
        graphics.fill(x + 1, y + height - 2, x + width - 1, y + height - 1, BRASS);
    }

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
