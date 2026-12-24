package com.echorbit.railwayengineering.client;

import com.echorbit.railwayengineering.blockentity.AtcUnitBlockEntity;
import com.echorbit.railwayengineering.logic.rail.AutoPilot;
import com.echorbit.railwayengineering.logic.rail.RouteFinder;
import com.echorbit.railwayengineering.logic.rail.RouteMap;
import com.echorbit.railwayengineering.logic.rail.TrackRoute;
import com.echorbit.railwayengineering.menu.AtcMenu;
import com.echorbit.railwayengineering.client.AtcConsistCache;
import com.echorbit.railwayengineering.network.AtcCommandPayload;
import com.echorbit.railwayengineering.network.AtcCruisePayload;
import com.echorbit.railwayengineering.network.AtcConsistCommandPayload;
import com.echorbit.railwayengineering.network.AtcUncouplePayload;
import com.echorbit.railwayengineering.network.AtcPlanPayload;
import com.echorbit.railwayengineering.network.AtcPickPayload;
import com.echorbit.railwayengineering.network.AtcScreenPayload;
import com.echorbit.railwayengineering.network.AtcTrainNamePayload;
import com.mojang.blaze3d.vertex.VertexConsumer;
import java.util.ArrayList;
import java.util.List;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.network.chat.Component;
import net.minecraft.world.entity.player.Inventory;
import org.joml.Matrix4f;
import org.lwjgl.glfw.GLFW;

/**
 * The ATC window: the map is the display, with the controls laid over its edges.
 *
 * <p><b>Full screen, the way a world map is.</b> There is no panel and no frame: the railway runs
 * off all four edges and the only furniture is the text and the buttons floating on top of it. A
 * dispatcher reads this window to answer one question - where does the track go - and a frame around
 * the picture would only take pixels away from the answer.
 *
 * <p><b>A camera on the railway, like a world map's.</b> The train is the anchor: with the camera
 * following, the cross sits in the middle and the railway slides underneath it. Dragging the picture
 * lets the camera off the leash and panning reaches track beyond the next curve; the recentre button
 * puts it back on the train. Zooming follows the cursor when the camera is loose and the train when
 * it is not, which is the behaviour of every map a player has already used and therefore the one that
 * needs no explaining.
 *
 * <p><b>The picture is a window onto a moving train.</b> The server re-cuts it as the train runs and
 * sends it while this window is open, so the map is cut from a series of origins. Everything here is
 * therefore held in <b>world coordinates</b>: a segment is the origin plus its offset, a station is
 * the origin plus its offset, the camera is a point on the same sheet, and the grid is drawn at
 * multiples of 32 in the world. When a new picture arrives from a new origin, nothing on screen moves
 * - which is the test that the accounting is right.
 *
 * <p><b>Railway only.</b> Line and station, no ground: this is a control panel, and the questions it
 * answers are "which track leads where" and "which stop is next", not "is that a hill".
 *
 * <p><b>One pixel is one measure in both directions.</b> East to the right, south down, the same
 * number of pixels per block each way, so a curve is a curve and a length read off the picture is a
 * length. A wide display therefore shows more track sideways rather than magnifying it: the short
 * side is what the zoom is measured against.
 *
 * <p><b>No JEI list.</b> The window has no slots and the picture needs the whole display, so the
 * ingredient list would be an overlay of unrelated items on top of the railway. The plugin reports
 * this screen as having no GUI at all, which is how JEI is told to stay away (see
 * {@code compat/jei/FrequencyGuiHandlers}).
 */
public class AtcScreen extends AbstractContainerScreen<AtcMenu> {

    private static final int OUTLINE = 0xFF04090D;
    private static final int FACE = 0xFF16232E;
    private static final int FACE_LIGHT = 0xFF1E3040;
    private static final int FACE_DEEP = 0xFF111D26;
    private static final int EDGE = 0xFF2C4257;
    private static final int TEXT = 0xFFD9E6F2;
    private static final int QUIET = 0xFF8FA6BC;
    private static final int ACCENT = 0xFF6FA8FF;
    private static final int TRACK = 0xFF3B5F78;
    private static final int TRACK_OWN = 0xFF9BD6F2;
    private static final int GRID = 0xFF1B2C3A;
    private static final int GRID_STRONG = 0xFF24384A;
    private static final int STATION = 0xFFFFD24A;
    private static final int STATION_OWN = 0xFF8FD2E8;
    /**
     * The train is red, and nothing else on the picture is.
     *
     * <p>A near-white marker was the wrong colour to lend a moving thing on this map: the line the
     * engine stands on is drawn pale blue, so the marker dissolved into it exactly where a reader
     * most needs it - at the head of the train. Red is the one hue the drawing has left over:
     * stations are amber (Create) or pale blue (the unit's own), the planned route is amber, and the
     * track is blue at two weights. It also carries the right meaning without a legend, which is
     * what a dispatcher's map wants.
     */
    private static final int TRAIN = 0xFFFF3B30;
    private static final int OCCUPIED = 0x66DCEBFF;
    private static final int ROUTE = 0xFFFFB347;
    private static final int ROUTE_CASE = 0x99101820;
    private static final int MAP_BACK = 0xFF0B1620;
    /**
     * The ground of the station page's map.
     *
     * <p>Darker than the page and darker than the world behind it. It used to be the same colour as
     * both, and the result was a reader looking at the map half of the page and reading it as the
     * big map showing through - the two are drawn from the same rails in the same colours, so the
     * only thing that can say which one he is looking at is the surface it is painted on.
     */
    private static final int PANE_BACK = 0xFF050C14;

    /**
     * The apparatus layer: what the points and the blocks are doing.
     *
     * <p><b>The switch takes the machine's own lamp colours.</b> A driver reads green on the box
     * beside the points and the same green on the window; a third meaning invented for the map
     * would be a second vocabulary for one fact. Dark is "nothing held", which is a state and not a
     * fault, so it is drawn quiet rather than as a warning.
     */
    private static final int SWITCH_CLEAR = 0xFF57C97A;
    private static final int SWITCH_FAULT = 0xFFE05252;
    private static final int SWITCH_DARK = 0xFF6C7A86;

    /** A section with this train on it is the colour of this train's own line. */
    private static final int SECTION_MINE = 0xFF9BD6F2;
    private static final int SECTION_OTHER = 0xFFE05252;
    private static final int SECTION_HELD = 0xFFFFB347;
    private static final int SECTION_CLEAR = 0xFF3A556B;

    /** The legend's plate, dark enough to read on any part of the picture. */
    private static final int LEGEND_BACK = 0xB2101C26;

    /**
     * The chrome is translucent, because it sits on the picture rather than beside it.
     *
     * <p>A button with an opaque face would read as a hole punched in the map. At four-fifths alpha
     * the face is dark enough to separate the glyph from the track underneath and light enough that
     * the track still shows through, which is what a map overlay looks like.
     */
    private static final int CHROME = 0xC8101C26;
    private static final int CHROME_HOVER = 0xE61E3040;
    private static final int SHADE_DARK = 0xD80A141C;
    private static final int SHADE_CLEAR = 0x000A141C;

    /**
     * Bands along the top and bottom, in pixels: the height the shading covers, and the text sits in.
     *
     * <p>Three rows at the foot: where the train is, what the plan is, and what the automatic side is
     * doing. The last of them is the one a dispatcher reads while a run is in progress, so it gets
     * its own line rather than being crammed beside the scale. The row that used to say which station
     * was picked has gone into the plan's own line, which is where the answer to "where is this
     * going" belongs anyway.
     */
    private static final int TOP_BAR = 22;
    private static final int BOTTOM_BAR = 50;
    private static final int SHADE_TOP = 36;
    private static final int SHADE_BOTTOM = 58;

    private static final int BTN = 16;
    private static final int BTN_STEP = 21;
    private static final int MARGIN = 8;

    /** Row height in the station list. */
    private static final int LIST_STEP = 11;

    private static final int ICON_LEAD = 0;
    private static final int ICON_STATIONS = 1;
    private static final int ICON_AUTO = 2;
    private static final int ICON_HELP = 3;
    private static final int ICON_CARS = 4;
    private static final int ICON_GLASS = 5;
    private static final int ICON_IN = 6;
    private static final int ICON_OUT = 7;
    private static final int ICON_FIT = 8;
    private static final int ICON_LOCO = 9;

    /** Planned, but only ever drawn inside the automatic menu - it has no column of its own. */
    private static final int ICON_ROUTE = 10;

    /**
     * The two columns, in the order they are drawn: what the railway does on the left, what the
     * window shows on the right.
     *
     * <p><b>Left is the railway, right is the view.</b> Every button that acts on the train or on the
     * line it runs over stands in one column, top to bottom, in the order a reader works through
     * them: take the train, choose where it goes, drive it, ask what the marks mean. Every button
     * that only changes what the window is showing stands in the other: the whole rake, the screen
     * beyond the cab, then the three framings. A reader who remembers "left acts, right looks" never
     * has to hunt, and a button that moves a train can no longer be mistaken at a glance for one that
     * moves the picture.
     *
     * <p><b>Four on the left and six on the right.</b> The plan and the run used
     * to be separate buttons, which put two of them in a column to be pressed in a fixed order with
     * no indication that one depended on the other. They are one button now - the automatic side -
     * and it opens a menu with the three things that belong to it: where to go, whether to go, and
     * how fast. That is a second level rather than a fifth column, and it is where the scale for the
     * ceiling lives.
     */
    private static final int[] LEFT = {ICON_LEAD, ICON_STATIONS, ICON_AUTO, ICON_HELP};
    private static final int[] RIGHT = {ICON_CARS, ICON_LOCO, ICON_GLASS, ICON_IN, ICON_OUT,
            ICON_FIT};

    /** A left button is drawn at this size, against {@link #BTN} for the right-hand column. */
    private static final int BTN_CMD = 18;
    private static final int CMD_STEP = 24;

    /** The border a left button carries while it is available: blue, not the neutral edge. */
    private static final int CMD_EDGE = 0xFF3E6EA8;

    /**
     * The tooltip of each column button, indexed by the constant above.
     *
     * <p>Ordered by that index rather than by column: a table in drawing order is a table that has to
     * be re-sorted the day a button moves, and the one thing a wrong row here costs is a tooltip that
     * names the button next to the one under the pointer.
     */
    private static final String[] ICON_KEYS = {
            "create_railway_engineering.atc.window.lead",
            "create_railway_engineering.atc.window.stations",
            "create_railway_engineering.atc.window.auto",
            "create_railway_engineering.atc.window.help",
            "create_railway_engineering.atc.window.consist",
            "create_railway_engineering.atc.window.glass",
            "create_railway_engineering.atc.window.zoom.in",
            "create_railway_engineering.atc.window.zoom.out",
            "create_railway_engineering.atc.window.recentre",
            "create_railway_engineering.atc.window.loco"};

    /**
     * The pass times the glass panel cycles through, in milliseconds; 0 holds the text still.
     *
     * <p>Steps rather than a typed number: this is a value a player tunes by looking at a screen two
     * units tall, and four named steps are quicker to walk through than a field that has to be read
     * while the text runs away.
     */
    private static final int[] SCROLL_STEPS = {0, 30000, 14000, 8000, 4000};

    /** The colours the panel offers, in the order they are painted. */
    private static final int[] GLASS_COLORS = {
            0xFF9FD4E8, 0xFFFFD24A, 0xFFE8EFF7, 0xFFFF7A5C, 0xFF6FA8FF};

    /** The glass settings panel: its size, and how tall one row of it is. */
    private static final int GLASS_W = 232;
    private static final int GLASS_H = 140;

    /** One row of the car list, in pixels: tight enough for a long train, tall enough to click. */
    private static final int CARS_STEP = 11;

    /**
     * Column edges inside the car list, from its left edge.
     *
     * <p><b>State and action are separate columns, not one.</b> The list used to put either a
     * switch or a word in the same slot at the right, so "cut" - the label of the button that cuts -
     * sat where "is cut" would sit, and an engine that was pulling read as an engine already
     * switched out. A driver asked which of two engines had the lower figure and got the answer that
     * one of them was cut. The state column says what the car is doing and never changes meaning on
     * a click; the switch to its right says what a click would do and nothing else.
     */
    private static final int CARS_NAME_RIGHT = 72;
    private static final int CARS_TYPE_RIGHT = 112;
    private static final int CARS_STATE_RIGHT = 154;
    private static final int CARS_SWITCH_LEFT = 156;
    private static final int CARS_SWITCH_W = 40;

    /** The second switch on the same row: the train pipe, not the engine. */
    private static final int CARS_BRAKE_LEFT = 198;
    private static final int CARS_BRAKE_W = 38;

    /** An engine that is switched out: amber, the same warning colour a held run uses. */
    private static final int ISOLATED = 0xFFE0A33A;

    /** Opening a coupling: the one control in this window that cannot be undone by a second click. */
    private static final int SEVER = 0xFFE25B4B;
    private static final int GLASS_ROW = 18;
    private static final int SWATCH = 14;

    /** The controller's modes, in ordinal order: the data slot carries the index. */
    private static final AutoPilot.Mode[] AUTO_MODES = AutoPilot.Mode.values();

    /**
     * Why a held train is held, in ordinal order of {@link AutoPilot.Hold}: the data slot carries the
     * index, so the index into this table and the constant it names are the same number.
     *
     * <p>Index 0 is "not held" and never reaches the automatic line - that line is only drawn for a
     * hold - but it stays in the table for exactly that reason: a hold added to the controller must
     * not shift the others onto their neighbour's sentence.
     */
    private static final AutoPilot.Hold[] HOLDS = AutoPilot.Hold.values();

    /**
     * Zoom range, in multiples of "the short side shows the whole captured radius".
     *
     * <p><b>The lower end is set by the picture, and the picture now follows the window.</b> It used
     * to stop at 1.0 because the bytes stopped there: zooming out past the whole picture framed an
     * empty ring around a full disc, which reads as a broken map rather than as a wider view. The
     * window now asks the server for a picture as wide as it can show, so the floor is a genuine
     * limit - a thousand-block reach is the widest picture the format carries, and half a zoom step
     * inside that is where the frame stops being worth cutting. The upper end is a few pixels per
     * block, which is as close as a byte-quantised picture is worth looking at.
     */
    private static final float ZOOM_MIN = 0.5f;
    private static final float ZOOM_MAX = 6.0f;

    /**
     * How much wider than the window's diagonal the picture is cut.
     *
     * <p>Spare picture behind the frame is what makes a track that continues look like a track that
     * continues, rather than one that ends at the edge of the glass.
     */
    private static final double RADIUS_MARGIN = 1.15;

    /**
     * The zoom the window opens at: tighter than the whole picture, so the next minute of track is
     * readable rather than the whole radius being legible at once.
     */
    private static final float ZOOM_START = 1.6f;

    /** How far a press may travel before it is a drag rather than a click, in pixels. */
    private static final double DRAG_SLOP = 3.0;

    /** Pixels per block at 1.0; zoom multiplies it. */
    private float zoom = ZOOM_START;

    /** The reach last asked of the server, so a zoom step does not repeat a request it already made. */
    private int requestedRadius = -1;

    /** The camera's centre, in world blocks. Only read while {@link #follow} is off. */
    private double camX;
    private double camZ;

    /** Whether the camera is pinned to the train, which is the state the window opens in. */
    private boolean follow = true;

    /** Set once the camera has been placed, so a resize does not throw away where the reader was. */
    private boolean placed;

    private boolean dragging;
    private boolean dragMoved;
    private double dragStartX;
    private double dragStartY;
    private double dragCamX;
    private double dragCamZ;

    /**
     * Which second-level menu is open, if any.
     *
     * <p><b>One at a time, on purpose.</b> Three panels hanging off one column, each anchored to its
     * own button, would all open together and cover the picture the window exists to show; and two of
     * them - the station list and the automatic menu - are used in sequence, pick a place and then
     * drive there. A menu closes the one before it, and the button that opened a menu closes it
     * again.
     */
    private static final int MENU_NONE = 0;
    private static final int MENU_STATIONS = 1;
    private static final int MENU_AUTO = 2;
    private static final int MENU_HELP = 3;
    private static final int MENU_LOCO = 4;

    private int openMenu = MENU_NONE;

    /** Whether the station list is showing, asked often enough to be worth a name. */
    private boolean stationsOpen() {
        return openMenu == MENU_STATIONS;
    }

    /**
     * What the station search field holds, and the field itself.
     *
     * <p><b>A filter, not a filter-and-apply.</b> Typing narrows the list as it is typed; there is
     * nothing to commit, so Enter is not needed and the field never has to be "applied". The value
     * lives here rather than in the menu because it is a way of looking at the list, not a setting of
     * the unit - the same railway read through a narrower window.
     */
    private String stationQuery = "";
    private EditBox stationField;

    /** The automatic menu's speed scale, and the value it is holding while the hand is on it. */
    private AtcSlider cruiseSlider;

    /**
     * The station the reader last selected, by name.
     *
     * <p>By name rather than by row number: the list is rebuilt whenever the picture is re-cut or the
     * train moves, and an index into it points at whatever slide of the network now holds that place.
     * A name is the one thing that does not move when the list underneath it does.
     */
    private String pickedName = "";

    /** The plan whose extent the camera was last fitted to; compared by identity. */
    private TrackRoute shownRoute = TrackRoute.NONE;

    /**
     * The train's name as the title row shows it, and the field that edits it.
     *
     * <p>Kept here rather than read back from the menu: the menu's copy is the value the window
     * opened with, and a rename has to show up immediately rather than at the next open. The number
     * panel writes it, applies the same rule the server does, and so the two agree unless the write
     * was refused - and a refusal is announced in chat.
     */
    private String trainShown = "";

    /** The glass panel: open or not, its two fields, and the two settings they do not carry. */
    private boolean glassOpen;

    /** Whether the train's car list is open over the picture. */
    private boolean carsOpen;
    private EditBox glassField;
    private EditBox numberField;
    private int glassScroll;
    private int glassColor;

    public AtcScreen(AtcMenu menu, Inventory inventory, Component title) {
        super(menu, inventory, title);
        // Placeholders until init(), which is where the display size is known: the screen is not
        // sized yet while a screen is being constructed.
        this.imageWidth = AtcMenu.WIDTH;
        this.imageHeight = AtcMenu.HEIGHT;
    }

    /**
     * The window is the display.
     *
     * <p>Written before {@code super.init()} because that is what centres the window from these two
     * fields, and a window exactly as large as the screen is centred at the origin - so every
     * coordinate in this class is a screen coordinate and no offset has to be added to the mouse.
     */
    @Override
    protected void init() {
        imageWidth = this.width;
        imageHeight = this.height;
        super.init();
        if (!placed) {
            camX = menu.trainX();
            camZ = menu.trainZ();
            placed = true;
        }

        trainShown = menu.trainName();

        glassScroll = menu.screenScroll();
        glassColor = menu.screenColor();
        // The panel's two fields: the train's own number, and what the screen says instead of it.
        numberField = new EditBox(font, MARGIN + 44, 0, GLASS_W - 52, 12, Component.empty());
        numberField.setMaxLength(48);
        numberField.setValue(menu.trainName());
        numberField.setHint(Component.translatable(
                "create_railway_engineering.atc.window.glass.default"));
        numberField.setVisible(false);
        addRenderableWidget(numberField);

        glassField = new EditBox(font, MARGIN + 44, 0, GLASS_W - 52, 12, Component.empty());
        glassField.setMaxLength(120);
        glassField.setValue(menu.screenText());
        glassField.setHint(Component.translatable(
                "create_railway_engineering.atc.window.glass.text.hint"));
        glassField.setVisible(false);
        addRenderableWidget(glassField);

        // The station search. Beside its own list rather than in it: a field drawn over rows would
        // put the rows under the cursor, and the point of searching is to read the rows.
        stationField = new EditBox(font, 0, 0, 120, 12, Component.empty());
        stationField.setMaxLength(48);
        stationField.setValue(stationQuery);
        // A hint, because the field is the first thing on the page and an empty box says nothing
        // about what it is for.
        stationField.setHint(Component.translatable(
                "create_railway_engineering.atc.window.stations.search"));
        stationField.setVisible(false);
        // Live, not on Enter: the list narrows as the word is typed, which is what a search field is
        // for. There is nothing to commit, so there is nothing Enter has to do.
        stationField.setResponder(text -> stationQuery = text);
        addRenderableWidget(stationField);

        // The speed scale. Placed for real every frame, because its panel hangs off a button whose
        // height depends on the display; created here only so the widget exists before it is shown.
        cruiseSlider = new AtcSlider(0, 0, 120, 12, AtcUnitBlockEntity.CRUISE_MAX,
                menu.cruiseKmh(), kmh -> AtcCruisePayload.sendToServer(menu.pos(), kmh));
        cruiseSlider.visible = false;
        addRenderableWidget(cruiseSlider);
        // Ask for a picture as wide as this window can show, before the first frame is drawn. A
        // window that opened on the unit's default reach showed the railway ending a third of the
        // way across until the reader touched the zoom.
        syncRadius();
    }

    /**
     * A flat ground rather than the world behind a blur.
     *
     * <p>The picture covers the display, so a blurred backdrop would be computed every frame and then
     * painted over. It would also flash at the edges while the window is being resized.
     */
    @Override
    public void renderBackground(GuiGraphics graphics, int mouseX, int mouseY, float partialTick) {
        graphics.fill(0, 0, this.width, this.height, MAP_BACK);
        // <b>The picture hangs off this method, not off render().</b> In 1.21 the container screen
        // draws its background by calling renderBackground, and renderBackground is what calls
        // renderBg - after renderTransparentBackground, which is the blur. Overriding
        // renderBackground to fill the screen and returning therefore removed the only call site of
        // renderBg: the window opened on a flat field with the chrome around it and nothing in the
        // middle, and no amount of asking the server for a fresh picture could change that. Calling
        // it here directly keeps the intent - one flat colour instead of a blur nobody would see -
        // and puts the railway back on the display.
        renderBg(graphics, partialTick, mouseX, mouseY);
        // The bands go on here, not in render(): render() runs the widget pass first and this used
        // to be painted over it, which dimmed the name field as it was being typed into. Behind the
        // widgets and over the map is the only order that is right for both.
        shade(graphics);
        // The left menus go on here too, and for exactly that reason twice over: they are over the
        // picture, and they frame a text field and a scale. A widget draws itself in the pass after
        // this one, so a panel painted from render() would paint over the control it exists to hold.
        layoutMenus();
        menus(graphics, mouseX, mouseY);
    }

    @Override
    protected void renderBg(GuiGraphics graphics, float partialTick, int mouseX, int mouseY) {
        followCamera();

        // A new plan is a new question: "where does this go". Fitting the camera to it answers that
        // before the reader has touched anything, and it is what every map does after a search.
        if (menu.route() != shownRoute) {
            boolean had = !shownRoute.empty();
            boolean fresh = shownRoute.empty();
            shownRoute = menu.route();
            // Only a plan that arrives from nothing is fitted to the view. Choosing between ways to
            // the same place is choosing a line, not a new destination, and moving the camera under
            // the reader's hand at that moment loses the part of the map they were comparing.
            if (fresh && !shownRoute.empty()) {
                fitRoute();
            } else if (had && shownRoute.empty()) {
                // The route that justified zooming out is gone; the picture is all there is again,
                // and at the zoom it was framed at there would be nothing but an empty ring around a
                // small disc of railway.
                zoom = Math.max(ZOOM_MIN, zoom);
            }
        }

        // The picture is not drawn at all while a page is open. The page is opaque and covers the
        // whole window, so every line and every station name under it was work nobody could see -
        // and, worse, some of it could be seen: the map's labels are batched into a text layer and
        // the page's fills into another, and the layer order is not the call order. Train numbers
        // ended up printed on top of the automatic page. Skipping the layers is both cheaper and
        // the only order that cannot lose.
        if (openMenu == MENU_NONE) {
            grid(graphics);
            track(graphics);
            route(graphics);
            marks(graphics);
            stations(graphics);
            train(graphics);
            // Send the picture out now. Fills and text travel in different batches, and a batch
            // drains in the order it was opened rather than the order things were called in: text
            // buffered here would otherwise be printed over whatever is painted afterwards, which is
            // how a station name ended up on the automatic page.
            graphics.flush();
        }
    }

    /** Pin the camera to the train, or hold it still where the reader dragged it. */
    private void followCamera() {
        if (follow) {
            camX = menu.trainX();
            camZ = menu.trainZ();
            return;
        }
        // A new picture comes from a new origin, and the picture's coverage moves with it: a camera
        // left outside the railway that is now captured would stare at an empty display.
        clampCamera();
    }

    /**
     * Keep the camera inside the captured picture, so panning always lands on railway.
     *
     * <p>Measured from the picture's origin, not from the train: the origin is what the bytes cover.
     * The radius is the rim rather than the centre, so the far edge of the picture can be reached -
     * a map that refuses to show its own boundary is a map with a lie in it. The frame is no longer
     * square, so what has to stay inside the disc is its <i>diagonal</i>: at the corner the picture
     * still has to be full, otherwise panning into a corner shows three empty quadrants.
     */
    private void clampCamera() {
        double dx = camX - menu.originX();
        double dz = camZ - menu.originZ();
        double reachX = imageWidth / 2.0 / pxPerBlock();
        double reachZ = imageHeight / 2.0 / pxPerBlock();
        double limit = Math.max(0.0, RouteMap.RADIUS * 0.95 - Math.hypot(reachX, reachZ));
        double distance = Math.sqrt(dx * dx + dz * dz);
        if (distance <= limit) {
            return;
        }
        // A planned route can leave the captured picture - a station fifty blocks away is the whole
        // point of planning - so while one exists the camera may also roam the route's own extent.
        // The picture is missing out there and the route is not: the line is the answer, the track
        // under it is detail.
        TrackRoute plan = menu.route();
        if (plan != null && !plan.empty()) {
            double minX = plan.minX() - reachX;
            double maxX = plan.maxX() + reachX;
            double minZ = plan.minZ() - reachZ;
            double maxZ = plan.maxZ() + reachZ;
            if (camX >= minX && camX <= maxX && camZ >= minZ && camZ <= maxZ) {
                return;
            }
            camX = Math.max(minX, Math.min(maxX, camX));
            camZ = Math.max(minZ, Math.min(maxZ, camZ));
            return;
        }
        if (distance > 1.0E-4) {
            camX = menu.originX() + dx / distance * limit;
            camZ = menu.originZ() + dz / distance * limit;
        }
    }

    /**
     * Frame the whole route, the way a map frames a search result.
     *
     * <p>The camera comes off the train, because a route that is not the train's own neighbourhood is
     * not something a following camera can show. The zoom is what fits the route's box with a margin,
     * and the floor is the whole picture - unless there is a route, in which case the floor has to
     * drop below it, since a route longer than the captured radius cannot otherwise be framed at all.
     */
    private void fitRoute() {
        TrackRoute plan = menu.route();
        if (plan == null || plan.empty()) {
            return;
        }
        double base = (double) Math.min(imageWidth, imageHeight) / (2.0 * RouteMap.RADIUS);
        double pad = 56.0;
        // <b>The frame is the journey, not the line.</b> A route's own box leaves the stations it
        // calls at and the train that will run it outside the window, where they turn into edge marks:
        // the overview was showing a thread through an empty map. The stations along the plan and the
        // train both belong to "where does this go", so the camera must hold them and the zoom must
        // give way - that is what an overview is for.
        double minX = plan.minX();
        double maxX = plan.maxX();
        double minZ = plan.minZ();
        double maxZ = plan.maxZ();
        for (RouteMap.Station station : routeStations()) {
            double sx = menu.originX() + station.dx();
            double sz = menu.originZ() + station.dz();
            minX = Math.min(minX, sx);
            maxX = Math.max(maxX, sx);
            minZ = Math.min(minZ, sz);
            maxZ = Math.max(maxZ, sz);
        }
        minX = Math.min(minX, menu.trainX());
        maxX = Math.max(maxX, menu.trainX());
        minZ = Math.min(minZ, menu.trainZ());
        maxZ = Math.max(maxZ, menu.trainZ());
        double spanX = Math.max(16.0, maxX - minX);
        double spanZ = Math.max(16.0, maxZ - minZ);
        double fitX = (imageWidth - 2 * pad) / spanX;
        double fitZ = (imageHeight - 2 * pad - TOP_BAR - BOTTOM_BAR) / spanZ;
        float target = (float) (Math.min(fitX, fitZ) / base);
        zoom = Math.max(zoomMin(), Math.min(ZOOM_MAX, target));
        camX = (minX + maxX) / 2.0;
        camZ = (minZ + maxZ) / 2.0;
        follow = false;
        clampCamera();
        syncRadius();
    }

    /**
     * The stations the plan runs past, in the picture's own offsets.
     *
     * <p><b>Read off the line, not off the plan's stop list.</b> A route carries the place it was
     * asked to reach and nothing else - the stations between are on the railway, not on the answer -
     * so "does this call at the yard" is answered by measuring the map's stations against the line.
     * The reach is generous because the line is sampled every few blocks and a platform sits a few
     * blocks off the running line: a marker that misses its own station by being exact would be an
     * exact answer to the wrong question.
     */
    private List<RouteMap.Station> routeStations() {
        TrackRoute plan = menu.route();
        if (plan == null || plan.empty()) {
            return List.of();
        }
        // Measured once per plan and per station list rather than per frame: the walk is a few
        // hundred segments against a station or two dozen, which is nothing twice and wasteful sixty
        // times a second over a picture that has not changed.
        List<RouteMap.Station> stations = menu.stations();
        if (plan == stopCacheRoute && stations == stopCacheStations
                && menu.originX() == stopCacheOriginX && menu.originZ() == stopCacheOriginZ) {
            return stopCacheStops;
        }
        List<RouteMap.Station> found = new ArrayList<>();
        List<TrackRoute.Point> line = plan.line();
        for (RouteMap.Station station : stations) {
            double sx = menu.originX() + station.dx();
            double sz = menu.originZ() + station.dz();
            if (onLine(line, sx, sz)) {
                found.add(station);
            }
        }
        stopCacheRoute = plan;
        stopCacheStations = stations;
        stopCacheOriginX = menu.originX();
        stopCacheOriginZ = menu.originZ();
        stopCacheStops = List.copyOf(found);
        return stopCacheStops;
    }

    private TrackRoute stopCacheRoute = TrackRoute.NONE;
    private List<RouteMap.Station> stopCacheStations = List.of();
    private List<RouteMap.Station> stopCacheStops = List.of();
    private int stopCacheOriginX;
    private int stopCacheOriginZ;

    /** How far off the line a station may sit and still count as one the plan calls at. */
    private static final double ON_LINE_REACH = 24.0;

    private static boolean onLine(List<TrackRoute.Point> line, double x, double z) {
        double reach = ON_LINE_REACH * ON_LINE_REACH;
        for (int i = 0; i + 1 < line.size(); i++) {
            TrackRoute.Point from = line.get(i);
            TrackRoute.Point to = line.get(i + 1);
            if (distanceToSegment(x, z, from.x(), from.z(), to.x(), to.z()) <= reach) {
                return true;
            }
        }
        return false;
    }

    /** Squared distance from a point to a segment, in blocks. */
    private static double distanceToSegment(double x, double z, double ax, double az,
                                            double bx, double bz) {
        double dx = bx - ax;
        double dz = bz - az;
        double length2 = dx * dx + dz * dz;
        double t = length2 < 1.0E-6 ? 0.0 : ((x - ax) * dx + (z - az) * dz) / length2;
        t = Math.max(0.0, Math.min(1.0, t));
        double px = ax + dx * t - x;
        double pz = az + dz * t - z;
        return px * px + pz * pz;
    }

    /** The narrowest zoom allowed: the whole picture, or less when a route has to be framed. */
    /**
     * How far out the reader may zoom.
     *
     * <p><b>One, and no further.</b> The bytes only cover the radius they were cut from; zooming out
     * past the whole picture frames an empty ring around a full disc, which reads as a broken map
     * rather than as a wider view. A plan that runs past the edge of the disc therefore cannot be
     * framed edge to edge - the honest answer is to show as much of it as the picture holds, which is
     * what clamping to one does.
     *
     * <p>There used to be a second, smaller floor for the case "a plan is loaded": it framed the
     * whole plan by zooming out to a twelfth, which at the old radius meant a picture covering a
     * fraction of what was on screen. That was the visible half of the "track stops in the middle of
     * the window" complaint; the other half was the segment budget, and both are gone.
     */
    private float zoomMin() {
        return ZOOM_MIN;
    }

    /**
     * A line every 32 blocks, doubling to 64 when zoomed out far enough that 32 would be noise.
     *
     * <p>Drawn at world multiples rather than at offsets from the origin: the lines are what the
     * reader measures distance against, so they must stay put on the ground while the picture and
     * the camera both move.
     */
    private void grid(GuiGraphics graphics) {
        double scale = pxPerBlock();
        int step = 32 * scale >= 8.0 ? 32 : 64;
        double halfX = imageWidth / 2.0 / scale;
        double halfZ = imageHeight / 2.0 / scale;

        long firstX = (long) Math.floor((camX - halfX) / step) * step;
        for (long world = firstX; world <= camX + halfX; world += step) {
            int x = Math.round(pxWorld(world));
            if (x > 0 && x < imageWidth) {
                graphics.fill(x, 0, x + 1, imageHeight, world == 0 ? GRID_STRONG : GRID);
            }
        }
        long firstZ = (long) Math.floor((camZ - halfZ) / step) * step;
        for (long world = firstZ; world <= camZ + halfZ; world += step) {
            int y = Math.round(pyWorld(world));
            if (y > 0 && y < imageHeight) {
                graphics.fill(0, y, imageWidth, y + 1, world == 0 ? GRID_STRONG : GRID);
            }
        }
    }

    /**
     * The track, one short quad per segment.
     *
     * <p>Batched into the GUI's own render type rather than drawn with a fill per pixel: a picture
     * of a hundred and sixty segments redrawn twenty times a second is thousands of vertices either
     * way, and this way it is one pass instead of one draw call per square.
     *
     * <p>No scissor. The picture is the display, so a line that runs past an edge is off the screen
     * by definition; the buttons are drawn afterwards and carry their own face.
     */
    private void track(GuiGraphics graphics) {
        byte[] picture = menu.map();
        int count = RouteMap.segments(picture);
        if (count == 0) {
            return;
        }
        Matrix4f matrix = graphics.pose().last().pose();
        VertexConsumer vertices = graphics.bufferSource().getBuffer(RenderType.gui());
        float half = Math.max(0.5f, zoom * 0.75f);
        // The train's own line is the question this screen exists to answer, so it is drawn bright
        // and the rest of the yard dim: a station's four roads at one weight read as a hatch.
        float trainX = menu.trainX() - menu.originX();
        float trainZ = menu.trainZ() - menu.originZ();
        for (int i = 0; i < count; i++) {
            float[] seg = RouteMap.segment(picture, i);
            boolean own = near(seg[0] - trainX, seg[1] - trainZ, seg[2] - trainX, seg[3] - trainZ);
            strip(vertices, matrix, pxData(seg[0]), pyData(seg[1]), pxData(seg[2]), pyData(seg[3]),
                    own ? TRACK_OWN : TRACK, own ? half * 1.7f : half);
        }
        graphics.flush();
    }

    /** How near the train, in blocks, a piece must pass to count as the line it stands on. */
    private static final float OWN_REACH = 2.5f;

    /**
     * The planned route: a dark casing, then the line itself, then a ring on each stop.
     *
     * <p><b>Amber on a blue map.</b> The track is slate and the reader's own line is pale cyan, so a
     * route has to be neither of those to be read at a glance; amber is the one colour on this panel
     * that is not already a meaning. The casing underneath is what keeps it legible where it runs
     * along a bright line - a route that merges into the track it follows would be a route the reader
     * cannot see the point of.
     *
     * <p><b>The stops are hollow.</b> A filled square would be indistinguishable from the map's own
     * station marks; a ring says "the route calls here", which is a different fact from "there is a
     * station here".
     */
    private void route(GuiGraphics graphics) {
        TrackRoute plan = menu.route();
        if (plan == null || plan.empty()) {
            return;
        }
        List<TrackRoute.Point> line = plan.line();
        Matrix4f matrix = graphics.pose().last().pose();
        VertexConsumer vertices = graphics.bufferSource().getBuffer(RenderType.gui());
        float core = Math.max(1.1f, 1.0f * zoom);
        for (int pass = 0; pass < 2; pass++) {
            for (int i = 0; i + 1 < line.size(); i++) {
                TrackRoute.Point from = line.get(i);
                TrackRoute.Point to = line.get(i + 1);
                strip(vertices, matrix, pxWorld(from.x()), pyWorld(from.z()),
                        pxWorld(to.x()), pyWorld(to.z()),
                        pass == 0 ? ROUTE_CASE : ROUTE, pass == 0 ? core * 2.6f : core);
            }
        }
        graphics.flush();

        int radius = Math.max(3, Math.round(3f * zoom));
        for (TrackRoute.Stop stop : plan.stops()) {
            int x = Math.round(pxWorld(stop.x()));
            int y = Math.round(pyWorld(stop.z()));
            if (x < -radius || x > imageWidth + radius || y < -radius || y > imageHeight + radius) {
                continue;
            }
            graphics.fill(x - radius, y - radius, x + radius, y + radius, ROUTE);
            graphics.fill(x - radius + 1, y - radius + 1, x + radius - 1, y + radius - 1,
                    MAP_BACK);
        }
    }

    private static boolean near(float ax, float az, float bx, float bz) {
        float dx = bx - ax;
        float dz = bz - az;
        float length2 = dx * dx + dz * dz;
        float t = length2 < 1e-6f ? 0f : -(ax * dx + az * dz) / length2;
        t = Math.max(0f, Math.min(1f, t));
        float px = ax + dx * t;
        float pz = az + dz * t;
        return px * px + pz * pz <= OWN_REACH * OWN_REACH;
    }

    /** A quad of the given half-width between two points, already in screen pixels. */
    private static void strip(VertexConsumer vertices, Matrix4f matrix, float x0, float y0,
                              float x1, float y1, int argb, float half) {
        float dx = x1 - x0;
        float dy = y1 - y0;
        float length = (float) Math.sqrt(dx * dx + dy * dy);
        if (length < 0.01f) {
            return;
        }
        float nx = -dy / length * half;
        float ny = dx / length * half;
        int r = argb >> 16 & 0xFF;
        int g = argb >> 8 & 0xFF;
        int b = argb & 0xFF;
        int a = argb >>> 24;
        vertices.addVertex(matrix, x0 + nx, y0 + ny, 0).setColor(r, g, b, a);
        vertices.addVertex(matrix, x1 + nx, y1 + ny, 0).setColor(r, g, b, a);
        vertices.addVertex(matrix, x1 - nx, y1 - ny, 0).setColor(r, g, b, a);
        vertices.addVertex(matrix, x0 - nx, y0 - ny, 0).setColor(r, g, b, a);
    }

    /**
     * The apparatus: a cross for a point machine, a chip and a number for a block section.
     *
     * <p><b>Drawn after the route, before the stations.</b> A route is a plan and the points are the
     * railway: a reader asking "will this go through" has to see both, and the route drawn last was
     * an opaque amber line through every switch it crosses.
     *
     * <p><b>Sections disappear before they would turn into a field.</b> A yard has more blocks than
     * a picture can chip at a zoomed-out scale, and a wall of marks is less informative than none -
     * so the chips are only drawn when a block is wider than they are. Switches stay at every zoom:
     * there are few of them, and they are what the map is for.
     */
    private void marks(GuiGraphics graphics) {
        List<RouteMap.TrackMark> list = menu.marks();
        if (list.isEmpty()) {
            return;
        }
        boolean chips = zoom >= SECTION_CHIP_ZOOM;
        for (int i = 0; i < list.size(); i++) {
            RouteMap.TrackMark mark = list.get(i);
            int x = Math.round(pxData(mark.dx()));
            int y = Math.round(pyData(mark.dz()));
            if (x < -10 || x > imageWidth + 10 || y < -10 || y > imageHeight + 10) {
                continue;
            }
            if (mark.kind() == RouteMap.MARK_SWITCH) {
                int colour = switch (menu.aspect(i)) {
                    case RouteMap.SWITCH_CLEAR -> SWITCH_CLEAR;
                    case RouteMap.SWITCH_FAULT -> SWITCH_FAULT;
                    default -> SWITCH_DARK;
                };
                if (zoom < SWITCH_POINT_ZOOM) {
                    // At a glance across a yard, a cross per machine is a field of crosses. A square
                    // the size of the track is enough to say "there is a machine here"; its state is
                    // read by zooming in, which is what a reader does when the state matters.
                    graphics.fill(x - 1, y - 1, x + 2, y + 2, colour);
                    continue;
                }
                // A cross, with a dark backing: a switch sits on a line, and a mark that shares the
                // line's colour would read as a piece of track rather than as the thing that sets it.
                graphics.fill(x - 3, y - 3, x + 4, y + 4, MAP_BACK);
                graphics.fill(x - 3, y, x + 4, y + 1, colour);
                graphics.fill(x, y - 3, x + 1, y + 4, colour);
                continue;
            }
            if (!chips) {
                continue;
            }
            int colour = switch (menu.aspect(i)) {
                case RouteMap.SECTION_MINE -> SECTION_MINE;
                case RouteMap.SECTION_OTHER -> SECTION_OTHER;
                case RouteMap.SECTION_HELD -> SECTION_HELD;
                default -> -1;
            };
            // An empty block is not drawn at all.
            //
            // <p>The four states were once four colours, and a block that nobody held got a chip of
            // its own in the quiet grey - which is correct and unreadable: a network of forty blocks
            // laid forty squares along every line, and the line disappeared underneath its own
            // bookkeeping. An empty block is the absence of a fact, and the map draws no mark for
            // what is not happening; what remains on the picture is the three states somebody can
            // act on.
            if (colour < 0) {
                continue;
            }
            graphics.fill(x - 2, y - 2, x + 3, y + 3, colour);
            if (zoom >= SECTION_LABEL_ZOOM) {
                graphics.drawString(font, "S" + mark.number(), x + 5, y - 4, colour, false);
            }
        }
    }

    /** Below this the machines are drawn as points: a cross per switch is a field of crosses. */
    private static final float SWITCH_POINT_ZOOM = 0.45f;

    /** Below this the block chips would overlap; only the switches are drawn. */
    private static final float SECTION_CHIP_ZOOM = 0.62f;

    /** And above this each chip is wide enough to carry its number. */
    private static final float SECTION_LABEL_ZOOM = 1.05f;

    /**
     * The page a second-level menu opens: the display, without exception.
     *
     * <p><b>A page replaces the window rather than covering part of it.</b> The first cut of these
     * menus were cards hung beside their buttons; the second was a sheet between the top bar and the
     * status bar with the two button columns still drawn over it. Both had the same defect - a
     * control from one layer sitting on top of a control from another - and both were too small for
     * what the pages hold: a station list wants a search box and a map, and a speed scale wants a
     * travel long enough that a kilometre an hour is more than a pixel.
     *
     * <p><b>So while a page is open it is the window.</b> The map, the title row, both button columns
     * and the status bar are not drawn at all, which is what makes the page full screen in the plain
     * sense of the words, and what makes the one control it needs - a way back - unambiguous. Nothing
     * is lost by hiding the map: a dispatcher choosing a destination does not need the picture behind
     * the page, and the page's own panes carry the railway.
     */
    private int[] pageRect() {
        return new int[]{0, 0, Math.max(200, imageWidth), Math.max(120, imageHeight)};
    }

    /** Height of a page's title bar, and the inset of its content. */
    private static final int PAGE_HEAD = 26;
    private static final int PAGE_PAD = 14;

    /** The page's body: below the title bar, inside the padding. */
    private int[] pageBody(int[] rect) {
        return new int[]{rect[0] + PAGE_PAD, rect[1] + PAGE_HEAD + 10,
                rect[2] - 2 * PAGE_PAD, rect[3] - PAGE_HEAD - 18};
    }

    /** The page's ground: opaque, because the map is not drawn behind it at all any more. */
    private static final int PAGE_BACK = 0xFF0A141C;

    /**
     * The sheet itself: ground, title bar, the way back, and the title.
     *
     * <p><b>A back button rather than a close box.</b> With the page covering the window there is no
     * button column left to press again, so the gesture that opened the page cannot also close it -
     * and the corner "x" every window has was the wrong word for what this does. It is a back arrow
     * at the left end of the title bar, in the same place every navigation screen puts it, and
     * Escape does the same thing for a reader whose hand is on the keyboard.
     *
     * <p>The arrow is drawn from pixels rather than written as a character: the font has no glyph a
     * chevron can trust to be there, and two strokes of five pixels are the whole drawing.
     */
    private void page(GuiGraphics graphics, int[] rect, String titleKey, int mouseX, int mouseY) {
        int x = rect[0];
        int y = rect[1];
        graphics.fill(x, y, x + rect[2], y + rect[3], PAGE_BACK);
        graphics.fill(x, y, x + rect[2], y + PAGE_HEAD, FACE_LIGHT);
        graphics.fill(x, y + PAGE_HEAD, x + rect[2], y + PAGE_HEAD + 1, EDGE);

        int[] back = backRect(rect);
        boolean hot = isOver(back[0], back[1], back[2], back[3], mouseX, mouseY);
        if (hot) {
            graphics.fill(back[0], back[1], back[0] + back[2], back[1] + back[3], FACE_DEEP);
            graphics.fill(back[0], back[1], back[0] + 1, back[1] + back[3], ACCENT);
        }
        int arrowX = back[0] + 8;
        int arrowY = back[1] + back[3] / 2;
        // Two one-pixel diagonals from a tip on the left, four pixels either side of the middle: a
        // chevron nine pixels tall, which is the height of the label beside it.
        for (int i = 0; i < 4; i++) {
            graphics.fill(arrowX - 4 + i, arrowY - i, arrowX - 3 + i, arrowY - i + 1,
                    hot ? TEXT : QUIET);
            graphics.fill(arrowX - 4 + i, arrowY + i, arrowX - 3 + i, arrowY + i + 1,
                    hot ? TEXT : QUIET);
        }
        graphics.fill(arrowX - 4, arrowY, arrowX - 3, arrowY + 1, hot ? TEXT : QUIET);
        String label = Component.translatable(
                "create_railway_engineering.atc.window.back").getString();
        graphics.drawString(font, label, back[0] + 18, back[1] + back[3] / 2 - 4,
                hot ? TEXT : QUIET, false);

        graphics.drawString(font, Component.translatable(titleKey).getString(),
                back[0] + back[2] + 12, y + PAGE_HEAD / 2 - 4, TEXT, false);
    }

    /** The way back, at the left end of a page's title bar. */
    private int[] backRect(int[] rect) {
        int width = 18 + font.width(Component.translatable(
                "create_railway_engineering.atc.window.back").getString()) + 6;
        return new int[]{rect[0] + PAGE_PAD - 4, rect[1] + 4, width, PAGE_HEAD - 8};
    }

    /** Whether a press landed on the way back. */
    private boolean overBack(int[] rect, double mouseX, double mouseY) {
        int[] at = backRect(rect);
        return isOver(at[0], at[1], at[2], at[3], mouseX, mouseY);
    }

    /** The right end of a page's title bar, where a page may hang its own field. */
    private int headerRight(int[] rect) {
        return rect[0] + rect[2] - PAGE_PAD;
    }

    /**
     * What the marks mean, on request rather than on the picture.
     *
     * <p><b>A legend is read once.</b> It used to sit permanently in the lower left corner, taking a
     * fifth of the picture for two rows of words that a driver learns in the first minute and never
     * looks at again - and every reader paid that cost on every frame so that a newcomer would not
     * have to. It is behind a button now: the same words, the same chips, and the picture belongs to
     * the railway until somebody asks what a colour means.
     *
     * <p><b>Two columns of explanation, because a page has the room.</b> The legend proper is one
     * column of chips; beside it is the part that was never on the map at all - what the two button
     * columns are for, and the four reasons a held train can be held. Those are the questions the
     * window cannot answer by being looked at.
     */
    private void helpPage(GuiGraphics graphics, int mouseX, int mouseY) {
        int[] rect = pageRect();
        page(graphics, rect, "create_railway_engineering.atc.window.help", mouseX, mouseY);
        int[] body = pageBody(rect);
        int x = body[0] + 4;
        int width = body[2] - 8;

        int row = body[1] + 6;
        graphics.drawString(font, Component.translatable("create_railway_engineering.atc.legend.switch"),
                x, row, QUIET, false);
        int at = x + 40;
        at = chip(graphics, at, row, SWITCH_CLEAR,
                "create_railway_engineering.atc.legend.switch.clear");
        at = chip(graphics, at, row, SWITCH_FAULT,
                "create_railway_engineering.atc.legend.switch.fault");
        chip(graphics, at, row, SWITCH_DARK, "create_railway_engineering.atc.legend.switch.dark");

        row += 14;
        graphics.drawString(font, Component.translatable("create_railway_engineering.atc.legend.section"),
                x, row, QUIET, false);
        int at2 = x + 40;
        at2 = chip(graphics, at2, row, SECTION_MINE,
                "create_railway_engineering.atc.legend.section.mine");
        at2 = chip(graphics, at2, row, SECTION_OTHER,
                "create_railway_engineering.atc.legend.section.other");
        // No entry for a free block: the picture draws nothing for one, and a legend entry for a
        // colour that is never on the map is a question a reader has to answer for nothing.
        chip(graphics, at2, row, SECTION_HELD,
                "create_railway_engineering.atc.legend.section.held");

        // A rule between the two kinds of answer: what a mark on the picture means, and what the
        // window does. Without it the page reads as one paragraph that changes subject halfway.
        int rule = row + 16;
        graphics.fill(x, rule, x + width, rule + 1, EDGE);
        int blocks = rule + 12;
        // The four waits, then the key to the controls: the answer to "why is this train not
        // moving" and to "what does this button do", which is what a reader opens this page for.
        //
        // Side by side on one baseline. The second block used to start where the first one ended,
        // which put the page's two halves on a diagonal: the reader read down the left column, then
        // looked for the rest of the page in the empty middle and found it below and to the right.
        int gutter = 16;
        int column = Math.max(80, (width - gutter) / 2);
        block(graphics, x, blocks, column, "create_railway_engineering.atc.help.holds");
        int right = block(graphics, x + column + gutter, blocks, column,
                "create_railway_engineering.atc.help.columns");
        // Under the key to the controls, because it is the same question one level down: the arrow
        // starts a run, and this says what that run does to the machine under the floor.
        block(graphics, x + column + gutter, right + 10, column,
                "create_railway_engineering.atc.help.engine");
    }

    /** A titled paragraph: a heading, then its body wrapped to the column. */
    private int block(GuiGraphics graphics, int x, int y, int width, String titleKey) {
        graphics.drawString(font, Component.translatable(titleKey).getString(), x, y, ACCENT, false);
        int row = y + 14;
        for (String line : wrap(Component.translatable(titleKey + ".body").getString(), width)) {
            graphics.drawString(font, line, x, row, QUIET, false);
            row += 11;
        }
        return row;
    }

    /** Where the automatic page's card sits: centred in the body, and never wider than it. */
    private int[] autoCard(int[] rect) {
        int[] body = pageBody(rect);
        int width = Math.min(640, body[2] - 20);
        int height = 132;
        // A third of the leftover height above it: a form of three rows floating in the middle of a
        // full-screen page reads as a dialog that lost its frame, while the same card a little above
        // centre reads as the page's subject.
        int top = body[1] + Math.max(0, (body[3] - height) / 3);
        return new int[]{body[0] + (body[2] - width) / 2, top, width, height};
    }

    /** Rows inside the automatic card: their height, and where the scale starts. */
    private static final int AUTO_ROW_H = 26;
    private static final int AUTO_SLIDER_Y = 84;

    /**
     * The automatic side's own page: where to go, whether to go, and how fast.
     *
     * <p><b>Three things that were three buttons, in a fixed order, with nothing saying so.</b>
     * Planning a route and running one are not independent: a run with no plan does nothing, and a
     * plan nobody runs is a line on a map. Putting them in one page makes the order the reader's
     * problem only once, and it leaves the button that opens it able to say what the run is doing -
     * which is why it is lit while running and dark otherwise.
     *
     * <p><b>The plan row names the station, or says there is none.</b> A row that said only "plan"
     * would be a row a reader presses twice to find out whether anything happened.
     */
    private void autoPage(GuiGraphics graphics, int mouseX, int mouseY) {
        int[] rect = pageRect();
        page(graphics, rect, "create_railway_engineering.atc.auto.title", mouseX, mouseY);
        int[] card = autoCard(rect);
        int x = card[0];
        int y = card[1];
        int width = card[2];

        boolean running = menu.autoRunning();
        boolean planLit = !pickedName.isEmpty();
        boolean planHover = isOver(x, y, width, AUTO_ROW_H, mouseX, mouseY);
        row(graphics, x, y, width, AUTO_ROW_H, planLit, planHover);
        String planLabel = planLit
                ? Component.translatable("create_railway_engineering.atc.auto.plan.to",
                        targetText()).getString()
                : Component.translatable("create_railway_engineering.atc.auto.plan.none")
                        .getString();
        graphics.drawString(font, planLabel, x + 8, y + 8, planLit ? TEXT : QUIET, false);
        String mark = menu.route().empty() ? ""
                : Component.translatable("create_railway_engineering.atc.auto.planned").getString();
        graphics.drawString(font, mark, x + width - 8 - font.width(mark), y + 8, ACCENT, false);

        int runY = y + AUTO_ROW_H + 4;
        boolean runHover = isOver(x, runY, width, AUTO_ROW_H, mouseX, mouseY);
        row(graphics, x, runY, width, AUTO_ROW_H, true, runHover);
        String runLabel = Component.translatable(running
                ? "create_railway_engineering.atc.auto.stop"
                : "create_railway_engineering.atc.auto.start").getString();
        graphics.drawString(font, runLabel, x + 8, runY + 8, running ? ACCENT : TEXT, false);

        // The scale, and the number it is on. The readout is above the bar rather than on it, so the
        // knob never sits on the figure it is setting.
        int value = cruiseSlider.displayValue();
        String readout = value == 0
                ? Component.translatable("create_railway_engineering.atc.cruise.default",
                        menu.cruiseKmh()).getString()
                : Component.translatable("create_railway_engineering.atc.cruise.readout", value)
                        .getString();
        int labelY = y + AUTO_SLIDER_Y;
        graphics.drawString(font, Component.translatable(
                "create_railway_engineering.atc.auto.speed").getString(), x, labelY, QUIET, false);
        graphics.drawString(font, readout, x + width - font.width(readout), labelY, TEXT, false);
    }

    /** Height of a locomotive's row, and the width of the two switches at its right end. */
    private static final int LOCO_STEP = 16;
    private static final int LOCO_BTN = 52;

    /**
     * The locomotive page: every engine in the rake, in order, with its two switches.
     *
     * <p><b>Why a page of its own.</b> The rake panel lists everything - wagons included - because
     * its job is the shape of the train. What an engine can be asked to do is a different question:
     * whether it pulls, and whether the train pipe reaches it, and those two switches only ever
     * apply to the handful of rows that have a cab. A driver looking for "which engine is cut out"
     * should not be reading past eleven wagons to find out.
     *
     * <p><b>Output is read, not set.</b> What an engine is delivering is the gearbox's answer, not a
     * setting; the switches here decide whether it takes any part at all. So the load column is a
     * reading in the same place on every row, which is what makes four engines comparable at a
     * glance, and the buttons are only ever the two cuts.
     */
    private void locoPage(GuiGraphics graphics, int mouseX, int mouseY) {
        int[] rect = pageRect();
        page(graphics, rect, "create_railway_engineering.atc.window.loco", mouseX, mouseY);
        int[] col = locoColumn(rect);
        int x = col[0];
        int width = col[2];

        int stateX = x + width * 34 / 100;
        int loadRight = x + width * 60 / 100;
        graphics.drawString(font, Component.translatable(
                "create_railway_engineering.atc.consist.state").getString(), stateX, col[1] + 2,
                QUIET, false);
        String load = Component.translatable(
                "create_railway_engineering.atc.consist.load").getString();
        graphics.drawString(font, load, loadRight - font.width(load), col[1] + 2, QUIET, false);
        String traction = Component.translatable(
                "create_railway_engineering.atc.consist.traction").getString();
        graphics.drawString(font, traction, col[0] + col[2] - 4 - LOCO_BTN - 6 - LOCO_BTN
                + (LOCO_BTN - font.width(traction)) / 2, col[1] + 2, QUIET, false);
        String brake = Component.translatable(
                "create_railway_engineering.atc.consist.brake").getString();
        graphics.drawString(font, brake, col[0] + col[2] - 4 - LOCO_BTN
                + (LOCO_BTN - font.width(brake)) / 2, col[1] + 2, QUIET, false);

        AtcConsistCache.State state = menu.consist();
        if (state == null) {
            return;
        }
        int n = 0;
        for (int i = 0; i < state.size(); i++) {
            if (!state.hasLoco(i)) {
                continue;
            }
            int rowY = locoRowY(col, n);
            n++;
            graphics.fill(x, rowY - 1, x + width, rowY + LOCO_STEP - 2,
                    isOver(x, rowY - 1, width, LOCO_STEP - 1, mouseX, mouseY) ? FACE : FACE_DEEP);

            int kind = state.kind(i);
            int colour = switch (kind) {
                case AtcConsistCache.LEAD -> ACCENT;
                case AtcConsistCache.HELPER_CUT -> ISOLATED;
                case AtcConsistCache.HELPER_DEAD -> QUIET;
                default -> TEXT;
            };
            // The mark in front of the row: the same crossroad silhouette as the button that opened
            // this page, in the colour that also says what the engine is doing. A plain square said
            // "a car with a number" and nothing else - it was the same square a wagon would get.
            paint(graphics, x + 5, rowY + 3, colour, LOCO_ROW);
            String name = font.plainSubstrByWidth(state.name(i), stateX - x - 24);
            graphics.drawString(font, name, x + 16, rowY + 1, colour, false);

            String where = switch (kind) {
                case AtcConsistCache.LEAD -> "create_railway_engineering.atc.consist.lead";
                case AtcConsistCache.HELPER -> "create_railway_engineering.atc.consist.state.in";
                case AtcConsistCache.HELPER_CUT -> "create_railway_engineering.atc.consist.state.out";
                default -> "create_railway_engineering.atc.consist.nodrive";
            };
            graphics.drawString(font, Component.translatable(where).getString(), stateX, rowY + 1,
                    colour, false);

            String percent = Component.translatable(
                    "create_railway_engineering.atc.consist.percent", state.load(i)).getString();
            graphics.drawString(font, percent, loadRight - font.width(percent), rowY + 1,
                    state.load(i) <= 0 ? QUIET : state.load(i) >= 90 ? ISOLATED : ACCENT, false);

            // The two switches, on the rows that have them. The lead cannot be cut out in its own
            // window - the server refuses it - so its traction cell is left as a dash rather than as
            // a button that would only ever be refused.
            int[] tractionAt = locoTraction(col, rowY);
            if (kind == AtcConsistCache.HELPER || kind == AtcConsistCache.HELPER_CUT) {
                boolean in = kind == AtcConsistCache.HELPER;
                pageButton(graphics, tractionAt,
                        Component.translatable(in
                                ? "create_railway_engineering.atc.consist.cut.out"
                                : "create_railway_engineering.atc.consist.cut.in").getString(),
                        true, isOver(tractionAt[0], tractionAt[1], tractionAt[2], tractionAt[3],
                                mouseX, mouseY));
            } else {
                String dash = "—";
                graphics.drawString(font, dash, tractionAt[0] + (tractionAt[2] - font.width(dash)) / 2,
                        rowY + 2, QUIET, false);
            }
            int[] brakeAt = locoBrake(col, rowY);
            if (state.hasCab(i)) {
                boolean cut = state.brakeCut(i);
                pageButton(graphics, brakeAt,
                        Component.translatable(cut
                                ? "create_railway_engineering.atc.consist.brake.in"
                                : "create_railway_engineering.atc.consist.brake.out").getString(),
                        true, isOver(brakeAt[0], brakeAt[1], brakeAt[2], brakeAt[3], mouseX,
                                mouseY));
            }
        }

        if (n == 0) {
            graphics.drawString(font, Component.translatable(
                    "create_railway_engineering.atc.window.loco.none").getString(), x, col[1] + 20,
                    QUIET, false);
            return;
        }
        int rowY = locoRowY(col, n) + 8;
        for (String line : wrap(Component.translatable(
                "create_railway_engineering.atc.window.loco.note").getString(), width - 8)) {
            graphics.drawString(font, line, x, rowY, QUIET, false);
            rowY += 10;
        }
    }

    /** The column the locomotive rows occupy: a readable width, centred in the page. */
    private int[] locoColumn(int[] rect) {
        int[] body = pageBody(rect);
        int width = Math.min(880, body[2]);
        return new int[]{body[0] + (body[2] - width) / 2, body[1] + 2, width, body[3] - 2};
    }

    private int locoRowY(int[] col, int index) {
        return col[1] + 20 + index * LOCO_STEP;
    }

    private int[] locoTraction(int[] col, int rowY) {
        return new int[]{col[0] + col[2] - 4 - LOCO_BTN - 6 - LOCO_BTN, rowY,
                LOCO_BTN, LOCO_STEP - 4};
    }

    private int[] locoBrake(int[] col, int rowY) {
        return new int[]{col[0] + col[2] - 4 - LOCO_BTN, rowY, LOCO_BTN, LOCO_STEP - 4};
    }

    /**
     * What a press on the locomotive page did: one of the two switches, on the row it was drawn on.
     *
     * <p>The packet carries the row's index in the consist, not its row on this page, and the server
     * resolves that index against a list it rebuilds - so a stale page switches nothing rather than
     * switching the engine that has since taken that place.
     */
    private void locoClick(double mouseX, double mouseY) {
        AtcConsistCache.State state = menu.consist();
        if (state == null) {
            return;
        }
        int[] col = locoColumn(pageRect());
        int n = 0;
        for (int i = 0; i < state.size(); i++) {
            if (!state.hasLoco(i)) {
                continue;
            }
            int rowY = locoRowY(col, n);
            n++;
            int[] brake = locoBrake(col, rowY);
            if (isOver(brake[0], brake[1], brake[2], brake[3], mouseX, mouseY)) {
                if (state.hasCab(i)) {
                    AtcConsistCommandPayload.sendBrake(menu.pos(), i, !state.brakeCut(i));
                }
                return;
            }
            int[] traction = locoTraction(col, rowY);
            if (!isOver(traction[0], traction[1], traction[2], traction[3], mouseX, mouseY)) {
                continue;
            }
            int kind = state.kind(i);
            if (kind == AtcConsistCache.HELPER || kind == AtcConsistCache.HELPER_CUT) {
                AtcConsistCommandPayload.sendToServer(menu.pos(), i,
                        kind == AtcConsistCache.HELPER);
            }
            return;
        }
    }

    /**
     * The station page: the list on the left, the map on the right, the two decisions at the foot.
     *
     * <p><b>The shape a navigation screen has had for thirty years.</b> A searchable column of places
     * on one side, the map on the other, and the choice made by looking at both at once. A list alone
     * answers "is this the name"; a map alone answers "where is that". Neither answers "is this where
     * I meant" on its own, and the driver is about to send a train there.
     *
     * <p><b>The right half answers whichever question is open.</b> With a plan it is the whole route
     * from the train to the destination, fitted to the pane; without one it is the ground around the
     * station being looked at, centred on that station - which is what a search result on a map is:
     * not a point in a list but a neighbourhood with a railway in it.
     *
     * <p><b>Plan and run live here rather than on the automatic page alone.</b> Choosing a station,
     * seeing the route and starting the run are one errand; a reader who had to close this page,
     * open another, and press a row that named the station he had just picked was doing the
     * window's filing for it. The automatic page keeps the same two rows - both are the same two
     * calls - and adds the speed scale, which is the one thing that is not part of picking a place.
     */
    private void stationPage(GuiGraphics graphics, int mouseX, int mouseY) {
        int[] rect = pageRect();
        page(graphics, rect, "create_railway_engineering.atc.window.list", mouseX, mouseY);
        int[] listPane = listPane(rect);
        int[] mapPane = mapPane(rect);

        // The list's own pane, so the two halves read as two panes rather than as a list on a page.
        graphics.fill(listPane[0] - 4, listPane[1] - 4, listPane[0] + listPane[2] + 4,
                listPane[1] + listPane[3] + 4, FACE);

        // One column, two jobs: the whole network to choose from, or - once a destination is chosen -
        // what the route to it calls at. The choice is what turns the first into the second, so the
        // pane that made the decision is the one that reports it.
        if (pickedName.isEmpty()) {
            placeList(graphics, listPane, mouseX, mouseY);
        } else {
            routeColumn(graphics, listPane, mouseX, mouseY);
        }
        stationMap(graphics, mapPane, mouseX, mouseY);
        stationFoot(graphics, rect, mouseX, mouseY);
    }

    /** Every station, in name order, with how far away it is. */
    private void placeList(GuiGraphics graphics, int[] pane, int mouseX, int mouseY) {
        List<RouteFinder.Place> places = sortedPlaces();
        int rows = Math.max(1, (pane[3] - LIST_TOP) / LIST_STEP);
        if (places.isEmpty()) {
            String none = stationQuery.isBlank()
                    ? Component.translatable(
                            "create_railway_engineering.atc.window.noStations").getString()
                    : Component.translatable(
                            "create_railway_engineering.atc.window.stations.none").getString();
            graphics.drawString(font, none, pane[0] + 4, pane[1] + LIST_TOP, QUIET, false);
        } else {
            for (int i = 0; i < places.size() && i < rows; i++) {
                RouteFinder.Place place = places.get(i);
                int rowY = pane[1] + LIST_TOP + i * LIST_STEP;
                boolean over = isOver(pane[0], rowY - 1, pane[2], LIST_STEP, mouseX, mouseY);
                if (over) {
                    graphics.fill(pane[0], rowY - 1, pane[0] + pane[2], rowY + LIST_STEP - 1,
                            FACE_LIGHT);
                }
                graphics.fill(pane[0] + 4, rowY + 3, pane[0] + 8, rowY + 7, STATION_OWN);
                double distance = Math.hypot(place.x() - menu.trainX(), place.z() - menu.trainZ());
                String away = String.valueOf(Math.round(distance));
                int awayWidth = font.width(away);
                String name = font.plainSubstrByWidth(place.name(),
                        pane[2] - 18 - awayWidth - 3);
                graphics.drawString(font, name, pane[0] + 10, rowY, over ? TEXT : QUIET, false);
                graphics.drawString(font, away, pane[0] + pane[2] - 4 - awayWidth, rowY,
                        over ? TEXT : 0xFF647A8C, false);
            }
        }
        if (places.size() > rows) {
            String more = Component.translatable(
                    "create_railway_engineering.atc.window.stations.more",
                    places.size() - rows).getString();
            graphics.drawString(font, more, pane[0] + 4, pane[1] + pane[3] - 10, QUIET, false);
        }
    }

    /** The destination, the ways to it, and the stops of the way in force. */
    private static final int STOP_STEP = 15;

    /** The stations the search allows, in name order. */
    private List<RouteFinder.Place> sortedPlaces() {
        List<RouteFinder.Place> places = new java.util.ArrayList<>(visiblePlaces());
        // By name, because a list of places is looked up rather than ranked: the server has its own
        // order and it is the order of a scan, which means two windows opened a minute apart can
        // show the same stations in different places.
        places.sort(java.util.Comparator.comparing(RouteFinder.Place::name,
                String.CASE_INSENSITIVE_ORDER));
        return places;
    }

    /**
     * The chosen destination's column: what it is called, the ways offered, and where each way calls.
     *
     * <p><b>Hidden, not dimmed.</b> Once a destination is chosen the other stations leave the
     * column entirely. What a reader is asking at that point is "what does this route do", and a list
     * of fifty stations he is not going to is fifty rows of noise around the eight that answer it.
     * The way back to the list is a single word in the corner, which is cheaper than the list was.
     *
     * <p><b>A line diagram, because a route is a sequence.</b> The stops are drawn the way a metro
     * map draws them - one line, a dot per call, the mileage beside it - because that is what a route
     * is: not a set of places but the order they come in, and the order is the thing a driver cannot
     * read from a map that shows the line's shape instead.
     */
    private void routeColumn(GuiGraphics graphics, int[] pane, int mouseX, int mouseY) {
        int x = pane[0];
        int width = pane[2];
        // The station's own name, and how many roads it has when it has more than one. A name alone
        // is the answer to "where am I sending this train"; the count is the answer to "why are
        // there three rows under it", which is otherwise a question the pane never raises.
        int roads = laneCount();
        String title = roads > 1
                ? Component.translatable(
                        "create_railway_engineering.atc.window.stations.roads", pickedName,
                        roads).getString()
                : pickedName;
        graphics.drawString(font, font.plainSubstrByWidth(title, width - 70), x + 4,
                pane[1] + 2, TEXT, false);

        int[] all = allLink(pane);
        boolean allHot = isOver(all[0], all[1], all[2], all[3], mouseX, mouseY);
        graphics.drawString(font, Component.translatable(
                "create_railway_engineering.atc.window.stations.all").getString(), all[0], all[1],
                allHot ? TEXT : ACCENT, false);

        int row = pane[1] + 16;
        List<TrackRoute> ways = menu.ways();
        if (ways.size() > 1) {
            for (int i = 0; i < ways.size(); i++) {
                int rowY = wayRowY(pane, i);
                boolean chosen = i == menu.chosen();
                boolean hot = isOver(x, rowY - 1, width, 12, mouseX, mouseY);
                if (chosen || hot) {
                    graphics.fill(x, rowY - 1, x + width, rowY + 11, chosen ? EDGE : FACE_LIGHT);
                }
                TrackRoute way = ways.get(i);
                // <b>A row that ends at a road says which one.</b> Once the search numbers its
                // answers by road, three rows to one station are three different platforms rather
                // than three spellings of the same errand, and the label is what tells them apart -
                // "route 2, 434 blocks" beside "route 3, 837 blocks" is a choice between lengths,
                // which is not the choice being made.
                String label = way.lane() > 0 && way.lanes() > 1
                        ? Component.translatable(
                                "create_railway_engineering.atc.window.stations.lane",
                                way.lane(), way.lanes(),
                                Math.round(way.length())).getString()
                        : Component.translatable(
                                "create_railway_engineering.atc.window.stations.way", i + 1,
                                Math.round(way.length())).getString();
                graphics.drawString(font, label, x + 4, rowY, chosen ? TEXT : QUIET, false);
                // <b>Two rows can end at the same road.</b> A platform is reachable by running round
                // the loop and by backing out of the throat the train came in through; the search
                // now offers both, and the cheaper one is the one that turns. A row that turns says
                // so, at the end of the line, which is where a cost belongs - otherwise the two rows
                // read as the same errand at two prices, and the shorter one looks like a mistake.
                if (way.reverseStart()) {
                    String turn = Component.translatable(
                            "create_railway_engineering.atc.window.way.turn").getString();
                    graphics.drawString(font, turn, x + width - 4 - font.width(turn), rowY,
                            TURN_COST, false);
                }
            }
            row = stopsTop(pane);
        }

        TrackRoute plan = menu.route();
        if (plan == null || plan.empty()) {
            // A destination with no way to it leaves the column holding nothing but its own name:
            // the reader asked a question and the pane that asked it should answer, even if the
            // answer is that there is no line. The reason itself is on the map's own banner, which
            // is where the plan would have been drawn.
            String note = Component.translatable(
                    "create_railway_engineering.atc.window.stations.noroute").getString();
            int line = pane[1] + 22;
            for (String piece : wrap(note, width - 10)) {
                graphics.drawString(font, piece, x + 4, line, QUIET, false);
                line += 11;
            }
            return;
        }
        int lineX = x + 9;
        int bottom = pane[1] + pane[3] - 4;
        List<TrackRoute.Stop> stops = plan.stops();
        int fits = Math.max(1, (bottom - row) / STOP_STEP);
        int last = Math.min(stops.size(), fits);
        if (last > 1) {
            graphics.fill(lineX, row + 4, lineX + 1, row + (last - 1) * STOP_STEP + 4,
                    0x993B5F78);
        }
        for (int i = 0; i < last; i++) {
            TrackRoute.Stop stop = stops.get(i);
            int rowY = row + i * STOP_STEP;
            boolean end = i == last - 1 && last == stops.size();
            graphics.fill(lineX - 2, rowY + 1, lineX + 3, rowY + 6, end ? ROUTE : TRACK_OWN);
            graphics.fill(lineX - 1, rowY + 2, lineX + 2, rowY + 5, MAP_BACK);
            String name = font.plainSubstrByWidth(stop.name(), width - 52);
            graphics.drawString(font, name, x + 16, rowY, i == 0 ? TEXT : QUIET, false);
            String at = String.valueOf(Math.round(stop.at()));
            graphics.drawString(font, at, x + width - 4 - font.width(at), rowY, QUIET, false);
        }
        if (last < stops.size()) {
            graphics.drawString(font, "+" + (stops.size() - last), x + 16, row + last * STOP_STEP,
                    QUIET, false);
        }
    }

    /** Where a way's row sits in the route column. */
    private int wayRowY(int[] pane, int index) {
        return pane[1] + 16 + index * 12;
    }

    /** How many roads the station being looked at has, from the plans offered for it. */
    private int laneCount() {
        int roads = 0;
        for (TrackRoute way : menu.ways()) {
            roads = Math.max(roads, way.lanes());
        }
        return roads;
    }

    /**
     * The destination, with its road when the plan ends at one of several.
     *
     * <p><b>A name is not a destination at a station with four platforms.</b> The row that says
     * where this train is going is the row a dispatcher reads before pressing start, and "st3" is
     * true of four different places a train can stand. The road is in the plan, so the row says it.
     */
    private String targetText() {
        TrackRoute plan = menu.route();
        String name = pickedName.isEmpty() ? menu.goal() : pickedName;
        if (plan != null && plan.lane() > 0 && plan.lanes() > 1) {
            return Component.translatable(
                    "create_railway_engineering.atc.window.stations.target", name, plan.lane())
                    .getString();
        }
        return name;
    }

    /** Where the stops start: below the way rows, when there are ways to choose between. */
    private int stopsTop(int[] pane) {
        return pane[1] + 16 + menu.ways().size() * 12 + 6;
    }

    /** The "all stations" link at the top right of the route column. */
    private int[] allLink(int[] pane) {
        String word = Component.translatable(
                "create_railway_engineering.atc.window.stations.all").getString();
        return new int[]{pane[0] + pane[2] - 4 - font.width(word), pane[1] + 1,
                font.width(word), 11};
    }

    /** How much of the page's height the station page's action bar takes, with a gap above it. */
    private static final int STATION_FOOT = 36;

    /** The searchable pane on the left of the station page. */
    private int[] listPane(int[] rect) {
        int[] body = pageBody(rect);
        int width = Math.max(180, (int) (body[2] * 0.42));
        return new int[]{body[0], body[1], width, body[3] - STATION_FOOT};
    }

    /** The map's pane on the right of the station page, with a gutter between the two. */
    private int[] mapPane(int[] rect) {
        int[] body = pageBody(rect);
        int[] list = listPane(rect);
        int left = list[0] + list[2] + 14;
        return new int[]{left, body[1], body[0] + body[2] - left, body[3] - STATION_FOOT};
    }

    /** The station page's action bar: what is picked on the left, plan and run on the right. */
    private int[] footRect(int[] rect) {
        int[] body = pageBody(rect);
        return new int[]{body[0], body[1] + body[3] - 24, body[2], 24};
    }

    /**
     * The action bar's buttons: one primary, and the settings for it once there is something to set.
     *
     * <p><b>The bar says one thing at a time.</b> Before a route exists the only thing to press is
     * "plan it"; once it exists the button becomes "autopilot" - the same place, the same size, the
     * next step - and a settings button appears to its right. That is also how a reader knows a plan
     * arrived: the bar changes under his hand rather than a line of text somewhere else.
     */
    private int[] settingsButton(int[] rect) {
        int[] foot = footRect(rect);
        int width = font.width(settingsLabel()) + 20;
        return new int[]{foot[0] + foot[2] - width, foot[1], width, foot[3]};
    }

    private int[] primaryButton(int[] rect) {
        int[] foot = footRect(rect);
        int width = font.width(primaryLabel()) + 20;
        int right = planned() ? settingsButton(rect)[0] - 8 : foot[0] + foot[2];
        return new int[]{right - width, foot[1], width, foot[3]};
    }

    /** Whether a route exists, which is what turns the bar from "plan" into "drive". */
    private boolean planned() {
        TrackRoute plan = menu.route();
        return plan != null && !plan.empty();
    }

    private String primaryLabel() {
        if (planned()) {
            return Component.translatable(menu.autoRunning()
                    ? "create_railway_engineering.atc.auto.stop"
                    : "create_railway_engineering.atc.window.auto").getString();
        }
        return Component.translatable(pickedName.isEmpty()
                ? "create_railway_engineering.atc.auto.plan.none"
                : "create_railway_engineering.atc.window.plan").getString();
    }

    private String settingsLabel() {
        return Component.translatable(
                "create_railway_engineering.atc.window.settings").getString();
    }

    /**
     * The action bar: what is picked, and the one thing that can be done with it.
     *
     * <p><b>One row, because the list is the picker.</b> The bar only confirms: the station name on
     * the left says what a press would act on, the primary button is the next step - plan, then
     * drive - and the settings button beside it opens the page that holds the speed, which is the
     * only part of driving that is not part of choosing a place.
     */
    private void stationFoot(GuiGraphics graphics, int[] rect, int mouseX, int mouseY) {
        int[] foot = footRect(rect);
        String picked = pickedName.isEmpty()
                ? Component.translatable(
                        "create_railway_engineering.atc.window.hint").getString()
                : Component.translatable(
                        "create_railway_engineering.atc.window.selected.short", targetText())
                        .getString();
        int room = primaryButton(rect)[0] - foot[0] - 12;
        if (font.width(picked) > room) {
            picked = font.plainSubstrByWidth(picked, room - font.width("...")) + "...";
        }
        graphics.drawString(font, picked, foot[0], foot[1] + (foot[3] - 8) / 2,
                pickedName.isEmpty() ? QUIET : TEXT, false);

        int[] primary = primaryButton(rect);
        pageButton(graphics, primary, primaryLabel(),
                planned() ? lit(ICON_AUTO) : !pickedName.isEmpty(),
                isOver(primary[0], primary[1], primary[2], primary[3], mouseX, mouseY));
        if (planned()) {
            int[] settings = settingsButton(rect);
            pageButton(graphics, settings, settingsLabel(), true,
                    isOver(settings[0], settings[1], settings[2], settings[3], mouseX, mouseY));
        }
    }

    /** A button on a page: a band, a lit edge, and a centred label. */
    private void pageButton(GuiGraphics graphics, int[] at, String label, boolean lit,
                            boolean hover) {
        graphics.fill(at[0], at[1], at[0] + at[2], at[1] + at[3] - 1,
                lit ? (hover ? FACE_LIGHT : FACE) : FACE_DEEP);
        graphics.fill(at[0], at[1], at[0] + at[2], at[1] + 1,
                lit && hover ? ACCENT : EDGE);
        graphics.drawString(font, label, at[0] + (at[2] - font.width(label)) / 2,
                at[1] + (at[3] - 8) / 2, lit ? TEXT : QUIET, false);
    }

    /**
     * The station page's map: a view of the ground, and one the reader may move.
     *
     * <p><b>A view rather than a fit.</b> The first version cut the whole plan into the pane and
     * nothing else, which answered "how long is this" and no other question. A reader wants to see
     * where the line leaves the station, which junction it takes, and whether the yard beside it is
     * the one he thought - so the pane is a map with its own camera: centred on the destination when
     * one is chosen, fitted to the whole plan the moment the plan arrives, and pannable by dragging.
     * The caption in the corner says which of those it is currently showing.
     *
     * <p><b>Re-cut only when the question changes.</b> A destination, or the first plan for it, is a
     * new question and the camera answers it; a frame that arrives while the reader is dragging is
     * not, and re-fitting then would take the map out from under his hand. So the camera is fitted
     * on those two events and left alone otherwise, which is also why the fit button exists: a
     * reader who has dragged away can ask for the overview back.
     */
    private double paneCamX;
    private double paneCamZ;
    private double paneScale;
    /**
     * How far the station map reaches either way when no plan frames it, in blocks.
     *
     * <p>Ninety rather than a hundred and thirty: the point of this half of the page is the ground
     * around one station - its throat, the lines leaving it, the yard beside it - and a wider reach
     * spends pixels on rails the reader can get from the big map behind. A plan, when one arrives,
     * frames itself by its own two ends and this figure is not used.
     */
    private static final double PANE_REACH = 90.0;
    private boolean panePlaced;
    private String paneFocus = "\u0000";
    private TrackRoute paneRoute = TrackRoute.NONE;
    private List<RouteMap.Station> paneStations = List.of();
    private boolean paneDragging;
    private double paneDragX;
    private double paneDragY;
    private double paneDragCamX;
    private double paneDragCamZ;

    private void stationMap(GuiGraphics graphics, int[] pane, int mouseX, int mouseY) {
        int x = pane[0];
        int y = pane[1];
        int width = pane[2];
        int height = pane[3];
        // <b>A panel, not a window onto the world.</b> The map's ground was the colour of the page
        // and of the picture behind it, and its only frame was two horizontal rules - so the half of
        // the page holding the map read as the world continuing past the page's edge, and a reader
        // could not tell this small map from the big one. The plate and four edges make it a
        // surface: the same plate the station list stands on, at the other side of the page.
        graphics.fill(x - 4, y - 4, x + width + 4, y + height + 4, FACE);
        graphics.fill(x, y, x + width, y + height, PANE_BACK);
        graphics.fill(x, y, x + width, y + 1, EDGE);
        graphics.fill(x, y + height - 1, x + width, y + height, EDGE);
        graphics.fill(x, y, x + 1, y + height, EDGE);
        graphics.fill(x + width - 1, y, x + width, y + height, EDGE);

        TrackRoute plan = menu.route() == null ? TrackRoute.NONE : menu.route();
        List<RouteMap.Station> stationList = menu.stations();
        if (!panePlaced || !pickedName.equals(paneFocus) || plan != paneRoute
                || (stationList != paneStations && !paneDragging)) {
            paneFocus = pickedName;
            paneRoute = plan;
            paneStations = stationList;
            fitPane(pane, plan);
            panePlaced = true;
        }

        double midX = x + width / 2.0;
        double midZ = y + height / 2.0;
        double originX = menu.originX();
        double originZ = menu.originZ();

        // Clipped to its pane: the picture behind the page is not drawn, so a line that spills would
        // be a line on the page's own ground.
        graphics.enableScissor(x, y, x + width, y + height);

        int step = 32;
        double halfX = width / 2.0 / paneScale;
        double halfZ = height / 2.0 / paneScale;
        for (long world = (long) Math.floor((paneCamX - halfX) / step) * step;
             world <= paneCamX + halfX; world += step) {
            int px = (int) Math.round(midX + (world - paneCamX) * paneScale);
            graphics.fill(px, y, px + 1, y + height, GRID);
        }
        for (long world = (long) Math.floor((paneCamZ - halfZ) / step) * step;
             world <= paneCamZ + halfZ; world += step) {
            int pz = (int) Math.round(midZ + (world - paneCamZ) * paneScale);
            graphics.fill(x, pz, x + width, pz + 1, GRID);
        }

        byte[] picture = menu.map();
        int count = RouteMap.segments(picture);
        if (count > 0) {
            Matrix4f matrix = graphics.pose().last().pose();
            VertexConsumer vertices = graphics.bufferSource().getBuffer(RenderType.gui());
            for (int i = 0; i < count; i++) {
                float[] seg = RouteMap.segment(picture, i);
                strip(vertices, matrix,
                        (float) (midX + (originX + seg[0] - paneCamX) * paneScale),
                        (float) (midZ + (originZ + seg[1] - paneCamZ) * paneScale),
                        (float) (midX + (originX + seg[2] - paneCamX) * paneScale),
                        (float) (midZ + (originZ + seg[3] - paneCamZ) * paneScale),
                        TRACK, 1.2f);
            }
        }
        if (!plan.empty()) {
            // The route over the track, in two passes for the same reason the picture draws it that
            // way: amber on slate has to keep an edge where it runs along the line it follows.
            Matrix4f matrix = graphics.pose().last().pose();
            VertexConsumer vertices = graphics.bufferSource().getBuffer(RenderType.gui());
            List<TrackRoute.Point> line = plan.line();
            for (int pass = 0; pass < 2; pass++) {
                for (int i = 0; i + 1 < line.size(); i++) {
                    TrackRoute.Point from = line.get(i);
                    TrackRoute.Point to = line.get(i + 1);
                    strip(vertices, matrix,
                            (float) (midX + (from.x() - paneCamX) * paneScale),
                            (float) (midZ + (from.z() - paneCamZ) * paneScale),
                            (float) (midX + (to.x() - paneCamX) * paneScale),
                            (float) (midZ + (to.z() - paneCamZ) * paneScale),
                            pass == 0 ? ROUTE_CASE : ROUTE, pass == 0 ? 3.8f : 1.6f);
                }
            }
        }
        // The marks are drawn inside the cut. A station two hundred blocks to one side is still a
        // station, and a marker laid down outside the pane is a square floating on the station list -
        // which is exactly what the train used to be, at a destination it had not reached yet.
        List<RouteMap.Station> way = routeStations();
        for (RouteMap.Station station : menu.stations()) {
            int sx = (int) Math.round(midX + (originX + station.dx() - paneCamX) * paneScale);
            int sy = (int) Math.round(midZ + (originZ + station.dz() - paneCamZ) * paneScale);
            int colour = station.own() ? STATION_OWN : STATION;
            if (station.name().equals(pickedName)) {
                graphics.fill(sx - 6, sy - 6, sx + 7, sy + 7, colour & 0x44FFFFFF);
                graphics.fill(sx - 3, sy - 3, sx + 4, sy + 4, colour);
            } else if (station.own()) {
                graphics.fill(sx - 3, sy - 3, sx + 4, sy + 4, colour);
            } else {
                graphics.fill(sx - 3, sy - 3, sx + 4, sy + 4, colour);
                graphics.fill(sx - 2, sy - 2, sx + 3, sy + 3, PANE_BACK);
            }
            // A ring on a station the plan calls at, in the route's own colour - the pane is a
            // close view, so here every stop can also carry its name.
            if (way.contains(station)) {
                graphics.fill(sx - 5, sy - 5, sx + 6, sy - 4, ROUTE);
                graphics.fill(sx - 5, sy + 5, sx + 6, sy + 6, ROUTE);
                graphics.fill(sx - 5, sy - 5, sx - 4, sy + 6, ROUTE);
                graphics.fill(sx + 5, sy - 5, sx + 6, sy + 6, ROUTE);
                if (sx + 8 + font.width(station.name()) < x + width - 4) {
                    graphics.drawString(font, station.name(), sx + 8, sy - 3, ROUTE, true);
                }
            }
        }
        int tx = (int) Math.round(midX + (menu.trainX() - paneCamX) * paneScale);
        int ty = (int) Math.round(midZ + (menu.trainZ() - paneCamZ) * paneScale);
        // The train is usually outside this view - the map is centred on a station the train is not
        // at - so it is pinned to the edge it lies beyond rather than dropped: "which way is my
        // train" is half of what a destination map is asked, and the caption only says how far.
        boolean beyond = tx < x + 4 || tx > x + width - 4
                || ty < y + 4 || ty > y + height - 4;
        tx = Math.max(x + 4, Math.min(x + width - 4, tx));
        ty = Math.max(y + 4, Math.min(y + height - 4, ty));
        if (beyond) {
            // A hollow mark, so an edge of the pane is not mistaken for a place inside it.
            graphics.fill(tx - 3, ty - 3, tx + 3, ty - 2, TRAIN);
            graphics.fill(tx - 3, ty + 2, tx + 3, ty + 3, TRAIN);
            graphics.fill(tx - 3, ty - 2, tx - 2, ty + 2, TRAIN);
            graphics.fill(tx + 2, ty - 2, tx + 3, ty + 2, TRAIN);
        } else {
            graphics.fill(tx - 3, ty - 3, tx + 4, ty + 4, TRAIN);
            graphics.fill(tx - 1, ty - 1, tx + 2, ty + 2, PANE_BACK);
        }
        graphics.flush();
        graphics.disableScissor();

        // A plan that was asked for and refused is not the same as one never asked for: the reason
        // is the answer to the question the reader just put, so it goes on the map rather than into
        // the chat log alone.
        if (plan.refused() && plan.failure() != null) {
            String why = Component.translatable(plan.failure(), pickedName).getString();
            if (font.width(why) > width - 24) {
                why = font.plainSubstrByWidth(why, width - 24 - font.width("...")) + "...";
            }
            graphics.fill(x, y, x + width, y + 16, 0xAA2A1216);
            graphics.drawString(font, why, x + 6, y + 4, 0xFFFF8A8A, false);
        }

        if (!plan.empty()) {
            int[] fit = fitChip(pane);
            pageButton(graphics, fit, Component.translatable(
                    "create_railway_engineering.atc.window.stations.fit").getString(), true,
                    isOver(fit[0], fit[1], fit[2], fit[3], mouseX, mouseY));
        }

        String caption;
        if (!plan.empty()) {
            caption = Component.translatable(
                    "create_railway_engineering.atc.window.stations.plan",
                    Math.round(plan.length())).getString();
        } else if (!pickedName.isEmpty()) {
            RouteFinder.Place target = pickedPlace();
            double away = target == null ? 0
                    : Math.hypot(target.x() - menu.trainX(), target.z() - menu.trainZ());
            caption = Component.translatable(
                    "create_railway_engineering.atc.window.stations.focus", pickedName,
                    Math.round(away)).getString();
        } else {
            caption = Component.translatable(
                    "create_railway_engineering.atc.window.stations.empty").getString();
        }
        if (font.width(caption) > width - 12) {
            caption = font.plainSubstrByWidth(caption, width - 12 - font.width("...")) + "...";
        }
        graphics.drawString(font, caption, x + 6, y + height - 14, QUIET, false);
    }

    /**
     * Cut the camera to the question: the plan if there is one, otherwise the destination.
     *
     * <p><b>The plan is fitted, the destination is centred.</b> A route has a natural frame - its own
     * two ends - so fitting it is the overview a reader asked for by choosing the place. A station on
     * its own has no such frame, so the pane centres on it at a fixed reach that shows its throat and
     * the lines leaving it: about a hundred and thirty blocks either way, which is the scale a track
     * diagram is drawn at.
     */
    private void fitPane(int[] pane, TrackRoute plan) {
        if (plan != null && !plan.empty()) {
            List<TrackRoute.Point> line = plan.line();
            double minX = Double.MAX_VALUE;
            double maxX = -Double.MAX_VALUE;
            double minZ = Double.MAX_VALUE;
            double maxZ = -Double.MAX_VALUE;
            for (TrackRoute.Point point : line) {
                minX = Math.min(minX, point.x());
                maxX = Math.max(maxX, point.x());
                minZ = Math.min(minZ, point.z());
                maxZ = Math.max(maxZ, point.z());
            }
            // Same frame as the big map's overview: the stations the plan calls at and the train
            // belong to the question "where does this go", so the pane gives way to them rather than
            // pinning them to its edge.
            for (RouteMap.Station station : routeStations()) {
                double sx = menu.originX() + station.dx();
                double sz = menu.originZ() + station.dz();
                minX = Math.min(minX, sx);
                maxX = Math.max(maxX, sx);
                minZ = Math.min(minZ, sz);
                maxZ = Math.max(maxZ, sz);
            }
            minX = Math.min(minX, menu.trainX());
            maxX = Math.max(maxX, menu.trainX());
            minZ = Math.min(minZ, menu.trainZ());
            maxZ = Math.max(maxZ, menu.trainZ());
            double spanX = Math.max(1, maxX - minX);
            double spanZ = Math.max(1, maxZ - minZ);
            double pad = 24;
            paneScale = Math.max(0.05, Math.min((pane[2] - 2 * pad) / spanX,
                    (pane[3] - 2 * pad) / spanZ));
            paneCamX = (minX + maxX) / 2;
            paneCamZ = (minZ + maxZ) / 2;
            return;
        }
        RouteFinder.Place target = pickedPlace();
        paneCamX = target == null ? menu.trainX() : target.x();
        paneCamZ = target == null ? menu.trainZ() : target.z();
        paneScale = Math.min(pane[2], pane[3]) / (2 * PANE_REACH);
    }

    /** The station being looked at, if it is still in the list. */
    private RouteFinder.Place pickedPlace() {
        for (RouteFinder.Place place : menu.places()) {
            if (place.name().equals(pickedName)) {
                return place;
            }
        }
        return null;
    }

    /** The fit button in the map's top right corner, when there is a plan to fit. */
    private int[] fitChip(int[] pane) {
        String label = Component.translatable(
                "create_railway_engineering.atc.window.stations.fit").getString();
        int width = font.width(label) + 14;
        return new int[]{pane[0] + pane[2] - 6 - width, pane[1] + 5, width, 14};
    }

    /** One pressable row: a filled band, brighter under the pointer, and dim when it would do nothing. */
    private void row(GuiGraphics graphics, int x, int y, int width, int height, boolean lit,
                     boolean hover) {
        graphics.fill(x, y, x + width, y + height - 1, lit ? (hover ? FACE_LIGHT : FACE) : FACE_DEEP);
        graphics.fill(x, y, x + width, y + 1, lit && hover ? ACCENT : EDGE);
    }

    /** A line of text cut to a width, at the font's own break character. */
    private List<String> wrap(String text, int width) {
        List<String> out = new java.util.ArrayList<>();
        String rest = text;
        while (font.width(rest) > width) {
            String cut = font.plainSubstrByWidth(rest, width);
            int space = cut.lastIndexOf(' ');
            if (space > 0) {
                cut = cut.substring(0, space);
            }
            // A line may not open with a closing mark. Chinese wraps anywhere, so the last character
            // of a sentence is exactly what lands at the head of the next line, and a lone "。" on a
            // line of its own is the page looking broken rather than tight.
            String tail = rest.substring(cut.length()).trim();
            if (cut.length() > 1 && !tail.isEmpty() && CLOSERS.indexOf(tail.charAt(0)) >= 0) {
                cut = cut.substring(0, cut.length() - 1);
            }
            out.add(cut);
            rest = rest.substring(cut.length()).trim();
        }
        if (!rest.isEmpty()) {
            out.add(rest);
        }
        return out;
    }

    /** Marks that close what precedes them and never start a line. */
    private static final String CLOSERS = "\u3002\uff0c\u3001\uff1b\uff1a\uff01\uff1f"
            + "\uff09\u300d\u300f\u300b\u3009\u3015\u3011\u201d\u2019,\uff1b.";

    /**
     * The ways to the goal, when the server offered more than one.
     *
     * <p><b>A list, not three lines of prose in the footer.</b> A way is a thing a reader compares
     * against another way - which is shorter, which turns the train round - and comparison is what a
     * column of rows is for. It sits above the legend, on the side of the picture the eye leaves
     * last, and it is only drawn when there is a choice to make.
     *
     * <p><b>The turn is a word, not a shade.</b> Whether a way reverses the train is the one property
     * of it that cannot be read off the line, because the line is the same line either way; a reader
     * who has to guess is a reader who finds out at the far end of the platform. The word is drawn
     * in amber, and the row that needs it sorts last in the list for the same reason.
     */
    private void waysPanel(GuiGraphics graphics, int mouseX, int mouseY) {
        List<TrackRoute> ways = menu.ways();
        if (ways.size() < 2) {
            return;
        }
        int[] rect = waysRect(ways.size());
        int x = rect[0];
        int y = rect[1];
        int width = rect[2];
        graphics.fill(x - 1, y - 1, x + width + 1, y + rect[3] + 1, OUTLINE);
        graphics.fill(x, y, x + width, y + rect[3], CHROME_HOVER);
        graphics.fill(x, y, x + width, y + 12, FACE_LIGHT);
        graphics.drawString(font, Component.translatable(
                "create_railway_engineering.atc.window.ways").getString(), x + 4, y + 2, TEXT,
                false);

        for (int i = 0; i < ways.size(); i++) {
            TrackRoute way = ways.get(i);
            int rowY = y + 14 + i * LIST_STEP;
            boolean active = i == menu.chosen();
            boolean hover = isOver(x, rowY - 1, width, LIST_STEP, mouseX, mouseY);
            if (active || hover) {
                graphics.fill(x, rowY - 1, x + width, rowY + LIST_STEP - 1,
                        active ? EDGE : FACE);
            }
            String index = String.valueOf(i + 1);
            graphics.drawString(font, index, x + 4, rowY, active ? TEXT : QUIET, false);

            String length = Component.translatable("create_railway_engineering.atc.window.way.length",
                    Math.round(way.length())).getString();
            graphics.drawString(font, length, x + 15, rowY, active ? TEXT : QUIET, false);

            // The turn, and only the turn: every row is a way to the same station, so the only thing
            // that has to be said about one is what it costs beyond the distance.
            if (way.reverseStart()) {
                String turn = Component.translatable(
                        "create_railway_engineering.atc.window.way.turn").getString();
                graphics.drawString(font, turn, x + width - 4 - font.width(turn), rowY,
                        TURN_COST, false);
            }
        }
    }

    /** Width of the ways panel: one length and one word, with room between them. */
    private static final int WAYS_WIDTH = 150;

    /**
     * The ways panel's frame: above the legend, and never so high that it covers the commands.
     *
     * <p>The floor matters on a short display: a three-row panel anchored to the legend would reach
     * up past the command column, and a button hidden under a list is a button the player stops using
     * without knowing why. Below the commands is the last place it may stand.
     */
    private int[] waysRect(int count) {
        int height = 15 + count * LIST_STEP + 3;
        int lowest = imageHeight - BOTTOM_BAR - 30 - height;
        int highest = TOP_BAR + 8 + LEFT.length * CMD_STEP + 2;
        return new int[]{MARGIN, Math.max(highest, lowest), WAYS_WIDTH, height};
    }

    /** The colour of "this way turns the train round": the same amber as a held route. */
    private static final int TURN_COST = 0xFFFFC24A;

    /** Whether a click landed on the ways panel; takes that way, or nothing. */
    private boolean waysClick(double mouseX, double mouseY) {
        List<TrackRoute> ways = menu.ways();
        if (ways.size() < 2) {
            return false;
        }
        int[] rect = waysRect(ways.size());
        int x = rect[0];
        int y = rect[1];
        int width = rect[2];
        if (!isOver(x, y, width, rect[3], mouseX, mouseY)) {
            return false;
        }
        for (int i = 0; i < ways.size(); i++) {
            int rowY = y + 14 + i * LIST_STEP;
            if (isOver(x, rowY - 1, width, LIST_STEP, mouseX, mouseY)) {
                if (i != menu.chosen()) {
                    AtcPickPayload.sendToServer(menu.pos(), i);
                }
                return true;
            }
        }
        return true;
    }

    /** A colour square and its word, returning the x the next one starts at. */
    private int chip(GuiGraphics graphics, int x, int y, int colour, String key) {
        graphics.fill(x, y + 1, x + 5, y + 6, colour);
        String word = Component.translatable(key).getString();
        graphics.drawString(font, word, x + 7, y + 1, TEXT, false);
        return x + 7 + font.width(word) + 7;
    }

    /** Station markers: a filled square for this mod's stops, hollow for Create's own. */
    private void stations(GuiGraphics graphics) {
        List<RouteMap.Station> list = menu.stations();
        List<RouteMap.Station> way = routeStations();
        int half = Math.max(2, Math.round(2f * zoom));
        for (int i = 0; i < list.size(); i++) {
            RouteMap.Station station = list.get(i);
            int x = Math.round(pxData(station.dx()));
            int y = Math.round(pyData(station.dz()));
            if (x < -half - 3 || x > imageWidth + half + 3
                    || y < -half - 3 || y > imageHeight + half + 3) {
                continue;
            }
            int colour = station.own() ? STATION_OWN : STATION;
            boolean selected = station.name().equals(pickedName);
            if (selected) {
                int halo = half + 3;
                graphics.fill(x - halo, y - halo, x + halo, y + halo, colour & 0x44FFFFFF);
                graphics.fill(x - half, y - half, x + half, y + half, colour);
            } else if (station.own()) {
                graphics.fill(x - half, y - half, x + half, y + half, colour);
            } else {
                graphics.fill(x - half, y - half, x + half, y + half, colour);
                graphics.fill(x - half + 1, y - half + 1, x + half - 1, y + half - 1, MAP_BACK);
            }
            // <b>A ring on the stations the plan calls at.</b> The map drew a route straight through
            // a yard without saying which of the places it passed were stops, so a journey of four
            // stations looked like a line that stopped nowhere. The ring is the route's own colour,
            // which is already the map's word for "part of this plan".
            if (way.contains(station)) {
                int ring = half + 2;
                graphics.fill(x - ring, y - ring, x + ring + 1, y - ring + 1, ROUTE);
                graphics.fill(x - ring, y + ring, x + ring + 1, y + ring + 1, ROUTE);
                graphics.fill(x - ring, y - ring, x - ring + 1, y + ring + 1, ROUTE);
                graphics.fill(x + ring, y - ring, x + ring + 1, y + ring + 1, ROUTE);
            }
        }
        // The names go in a second pass, so a marker drawn later cannot cut a name in half. Only
        // when the map is wide enough for letters: at an overview of a kilometre they would be a
        // grey smear across the line, and the rings already say which stations the plan calls at.
        if (zoom >= STATION_NAME_ZOOM) {
            for (RouteMap.Station station : way) {
                int x = Math.round(pxData(station.dx()));
                int y = Math.round(pyData(station.dz()));
                if (x < -40 || x > imageWidth || y < 0 || y > imageHeight) {
                    continue;
                }
                graphics.drawString(font, station.name(), x + half + 5, y - 3, ROUTE, true);
            }
        }
    }

    /** How wide the map must be for the stations on the plan to carry their names. */
    private static final float STATION_NAME_ZOOM = 0.5f;

    /**
     * The train: the stretch of line it stands on, then an arrow along its direction of travel.
     *
     * <p><b>Footprint before marker.</b> A train on a dispatcher's map is not a point - it is however
     * much of the line it occupies, and a reader deciding whether two trains will meet needs that
     * length rather than a dot. Each car is a rigid body, so each is drawn as the band between its two
     * outer bogeys, and the run of bands is the rake exactly as it stands on the rails.
     *
     * <p><b>An arrow, not a cross.</b> A cross says where the engine is; it says nothing about where
     * it is going, which is the next question anybody asks. The arrow points along the measured
     * direction of travel and is drawn over a slightly larger dark copy so it stays legible where it
     * crosses a bright line.
     */
    private void train(GuiGraphics graphics) {
        cars(graphics);
        arrow(graphics);
    }

    /** One translucent band per car, in the consist's own offsets from the train's centre. */
    private void cars(GuiGraphics graphics) {
        List<RouteMap.Car> list = menu.cars();
        if (list.isEmpty()) {
            return;
        }
        Matrix4f matrix = graphics.pose().last().pose();
        VertexConsumer vertices = graphics.bufferSource().getBuffer(RenderType.gui());
        float half = Math.max(1.6f, 2.1f * zoom);
        float centreX = menu.trainX();
        float centreZ = menu.trainZ();
        for (RouteMap.Car car : list) {
            strip(vertices, matrix,
                    pxWorld(centreX + car.dx0()), pyWorld(centreZ + car.dz0()),
                    pxWorld(centreX + car.dx1()), pyWorld(centreZ + car.dz1()),
                    OCCUPIED, half);
        }
        graphics.flush();
    }

    private void arrow(GuiGraphics graphics) {
        float x = pxWorld(menu.trainX());
        float y = pyWorld(menu.trainZ());
        float hx = menu.headingX();
        float hz = menu.headingZ();
        float length = (float) Math.sqrt(hx * hx + hz * hz);
        if (length < 0.3f) {
            // No direction yet: a train that has never moved, and the world has nothing to say about
            // which end is the front. A cross is the honest mark for "here, facing unknown".
            int arm = Math.max(4, Math.round(4f * zoom));
            graphics.fill(Math.round(x) - arm, Math.round(y), Math.round(x) + arm + 1,
                    Math.round(y) + 1, TRAIN);
            graphics.fill(Math.round(x), Math.round(y) - arm, Math.round(x) + 1,
                    Math.round(y) + arm + 1, TRAIN);
            return;
        }
        hx /= length;
        hz /= length;
        // Sized so it stays a readable arrow when the window is zoomed right out. The old floor was
        // six pixels, which at four hundred blocks across is smaller than the white car band it sits
        // on, so the direction was there and invisible - the complaint was not that it pointed the
        // wrong way but that there was nothing to see.
        float size = Math.max(10f, 7f * zoom);
        // Screen axes are already east-right and south-down, so the heading vector is used as it is.
        float tipX = x + hx * size * 1.35f;
        float tipY = y + hz * size * 1.35f;
        float backX = x - hx * size * 0.85f;
        float backY = y - hz * size * 0.85f;
        VertexConsumer vertices = graphics.bufferSource().getBuffer(RenderType.gui());
        Matrix4f matrix = graphics.pose().last().pose();
        // A dark copy underneath, a third larger, so the red arrow survives crossing a bright
        // track, a station marker or its own white footprint band.
        tri(vertices, matrix, x, y, tipX, tipY, backX, backY, hx, hz, size * 1.55f, 0xFF07121B);
        tri(vertices, matrix, x, y, tipX, tipY, backX, backY, hx, hz, size, TRAIN);
        graphics.flush();
    }

    /** A triangle whose base is a perpendicular of the given half-width across {@code (hx, hz)}. */
    private static void tri(VertexConsumer vertices, Matrix4f matrix, float x, float y,
                            float tipX, float tipY, float backX, float backY,
                            float hx, float hz, float half, int argb) {
        int r = argb >> 16 & 0xFF;
        int g = argb >> 8 & 0xFF;
        int b = argb & 0xFF;
        int a = argb >>> 24;
        vertices.addVertex(matrix, tipX, tipY, 0).setColor(r, g, b, a);
        vertices.addVertex(matrix, backX - hz * half, backY + hx * half, 0).setColor(r, g, b, a);
        vertices.addVertex(matrix, backX + hz * half, backY - hx * half, 0).setColor(r, g, b, a);
        vertices.addVertex(matrix, backX + hz * half, backY - hx * half, 0).setColor(r, g, b, a);
    }

    /**
     * The glass panel: what the machine's screen says, how fast it moves, and in what colour.
     *
     * <p><b>Why this is here rather than at the console.</b> The glass is part of the automatic unit
     * - it is the unit's own name strip that shows there by default - so the settings for it belong
     * on the unit's window. A dispatcher changing a train's display should not have to walk to the
     * far end of the locomotive to find the desk that happens to own the field.
     *
     * <p>Laid over the picture at the lower left rather than in a separate window: the point of a
     * full-screen map is that the map continues behind everything, and a modal would hide the
     * railway while the colour was being chosen.
     */
    /** Where the car list sits: centred on the display so the detail window reads as a popup. */
    private int[] carsRect(int rows) {
        int width = 252;
        int height = 18 + Math.max(1, rows) * CARS_STEP + 4;
        height = Math.min(height, imageHeight - TOP_BAR - BOTTOM_BAR - 12);
        int x = Math.max(0, (imageWidth - width) / 2);
        int y = TOP_BAR + 8;
        return new int[]{x, y, width, height};
    }

    /**
     * The whole train, front to back, with a switch on every engine.
     *
     * <p><b>Why the wagons are listed too.</b> A dispatcher asking "what is this train" and "what
     * can I switch" are asking one question: an engine that is a helper is only a helper because it
     * is not a wagon, and the wagons are what make that visible. Blank lines between the engines
     * would leave the length of the train a guess.
     *
     * <p><b>The lead has no switch.</b> Cutting the lead out from its own window would leave a
     * train with no engine pulling it and no console able to say why - the one control in this list
     * that is refused by the panel rather than by the server.
     *
     * <p><b>The type column says what the row is, not how hard it pulls.</b> A figure that reads
     * zero on every engine that is cut out or carried, and is absent on every wagon, cannot answer
     * the question this list is opened for. Two words do: a motor car has a locomotive in it, a
     * trailer has not. What that locomotive is doing with it is one column to the right.
     */
    private void carsPanel(GuiGraphics graphics, int mouseX, int mouseY) {
        if (!carsOpen) {
            return;
        }
        AtcConsistCache.State state = menu.consist();
        int rows = state == null ? 0 : state.size();
        int[] rect = carsRect(rows);
        int x = rect[0];
        int y = rect[1];
        int width = rect[2];
        int height = rect[3];
        graphics.fill(x - 1, y - 1, x + width + 1, y + height + 1, OUTLINE);
        graphics.fill(x, y, x + width, y + height, FACE);
        graphics.fill(x, y, x + width, y + 15, FACE_LIGHT);
        graphics.fill(x, y + 15, x + width, y + 16, EDGE);
        graphics.drawString(font, Component.translatable(
                "create_railway_engineering.atc.consist.title"), x + 6, y + 4, TEXT, false);
        // One caption per column, each over the column it names. A single word pinned to the panel's
        // right edge named nothing: with four columns of figures, the reader has to be told which
        // figure is which, and the answer has to sit above it.
        caption(graphics, "create_railway_engineering.atc.consist.type", x + CARS_TYPE_RIGHT, y + 4);
        caption(graphics, "create_railway_engineering.atc.consist.state",
                x + CARS_STATE_RIGHT, y + 4);
        captionCentre(graphics, "create_railway_engineering.atc.consist.traction",
                x + CARS_SWITCH_LEFT + CARS_SWITCH_W / 2, y + 4);
        captionCentre(graphics, "create_railway_engineering.atc.consist.brake",
                x + CARS_BRAKE_LEFT + CARS_BRAKE_W / 2, y + 4);
        // Close, in the corner every other panel in this window uses.
        boolean shut = isOver(x + width - 12, y, 12, 13, mouseX, mouseY);
        graphics.fill(x + width - 12, y + 4, x + width - 5, y + 5, shut ? ACCENT : QUIET);
        graphics.fill(x + width - 9, y + 1, x + width - 8, y + 8, shut ? ACCENT : QUIET);
        if (rows == 0) {
            graphics.drawString(font, Component.translatable(
                    "create_railway_engineering.atc.consist.empty"), x + 6, y + 20, QUIET, false);
            return;
        }
        int seamTip = -1;
        int brakeTip = -1;
        for (int i = 0; i < rows; i++) {
            int rowY = y + 17 + i * CARS_STEP;
            if (rowY + CARS_STEP > y + height) {
                break;
            }
            byte kind = state.kind(i);
            String name = state.name(i);
            // A wagon carries no number. It used to be named "wagon" here; now that the type
            // column says what it is, repeating that in the name column would print the same word
            // twice on one row, so an unnamed car gets a dash.
            boolean unnamed = name.isEmpty();
            if (unnamed) {
                name = "\u2014";
            }
            int colour = switch (kind) {
                case AtcConsistCache.LEAD -> ACCENT;
                case AtcConsistCache.HELPER_CUT -> QUIET;
                case AtcConsistCache.HELPER_DEAD -> QUIET;
                default -> TEXT;
            };
            if (unnamed) {
                colour = QUIET;
            }
            graphics.drawString(font, String.valueOf(i + 1), x + 4, rowY + 1, QUIET, false);
            // A joint drawn as two ends with a gap: the first row has no joint in front of it, so
            // the glyph is absent rather than present and dead.
            boolean seamHover = false;
            if (i > 0) {
                int sx = x + 16;
                seamHover = isOver(sx - 2, rowY, 12, CARS_STEP - 1, mouseX, mouseY);
                int bar = seamHover ? SEVER : EDGE;
                graphics.fill(sx, rowY + 2, sx + 1, rowY + CARS_STEP - 2, bar);
                graphics.fill(sx + 4, rowY + 2, sx + 5, rowY + CARS_STEP - 2, bar);
                if (seamHover) {
                    seamTip = i;
                }
            }
            graphics.drawString(font,
                    font.plainSubstrByWidth(name, CARS_NAME_RIGHT - 28), x + 28, rowY + 1,
                    colour, false);
            // What the car is, rather than how hard it is pulling. The figure that stood here read
            // zero on every engine that was cut out or carried, and was blank on every wagon - the
            // one question it never answered was the one the roster is read for: which of these
            // rows has a locomotive in it.
            boolean motor = kind != AtcConsistCache.WAGON;
            String type = Component.translatable(motor
                    ? "create_railway_engineering.atc.consist.type.motor"
                    : "create_railway_engineering.atc.consist.wagon").getString();
            graphics.drawString(font, type, x + CARS_TYPE_RIGHT - font.width(type),
                    rowY + 1, motor ? TEXT : QUIET, false);
            // What the car is doing, in its own column and in its own colour.
            String stateKey = switch (kind) {
                case AtcConsistCache.LEAD -> "create_railway_engineering.atc.consist.lead";
                case AtcConsistCache.HELPER -> "create_railway_engineering.atc.consist.state.in";
                case AtcConsistCache.HELPER_CUT -> "create_railway_engineering.atc.consist.state.out";
                case AtcConsistCache.HELPER_DEAD -> "create_railway_engineering.atc.consist.nodrive";
                default -> null;
            };
            if (stateKey != null) {
                String word = Component.translatable(stateKey).getString();
                int wordColour = switch (kind) {
                    case AtcConsistCache.LEAD -> ACCENT;
                    case AtcConsistCache.HELPER_CUT -> ISOLATED;
                    case AtcConsistCache.HELPER_DEAD -> QUIET;
                    default -> TEXT;
                };
                graphics.drawString(font, word, x + CARS_STATE_RIGHT - font.width(word),
                        rowY + 1, wordColour, false);
            }
            // And what a click there would do, on the only rows where a click does anything.
            if (kind == AtcConsistCache.HELPER || kind == AtcConsistCache.HELPER_CUT) {
                int bx = x + CARS_SWITCH_LEFT;
                boolean hover = isOver(bx, rowY, CARS_SWITCH_W, CARS_STEP - 1, mouseX, mouseY);
                graphics.fill(bx, rowY, bx + CARS_SWITCH_W, rowY + CARS_STEP - 1,
                        hover ? FACE_LIGHT : FACE_DEEP);
                graphics.fill(bx, rowY, bx + CARS_SWITCH_W, rowY + 1, hover ? ACCENT : EDGE);
                String label = Component.translatable(kind == AtcConsistCache.HELPER_CUT
                        ? "create_railway_engineering.atc.consist.cut.in"
                        : "create_railway_engineering.atc.consist.cut.out").getString();
                graphics.drawString(font, label, bx + (CARS_SWITCH_W - font.width(label)) / 2,
                        rowY + 1, hover ? TEXT : QUIET, false);
            }
            // The second switch, on every car that has a desk to cut out of the pipe. Its state is
            // read from its own column rather than inferred from the kind: a switched-out engine
            // still brakes unless it was cut, and that is the difference the column exists to show.
            if (state.hasCab(i)) {
                boolean cut = state.brakeCut(i);
                int bx = x + CARS_BRAKE_LEFT;
                boolean hover = isOver(bx, rowY, CARS_BRAKE_W, CARS_STEP - 1, mouseX, mouseY);
                graphics.fill(bx, rowY, bx + CARS_BRAKE_W, rowY + CARS_STEP - 1,
                        hover ? FACE_LIGHT : FACE_DEEP);
                graphics.fill(bx, rowY, bx + CARS_BRAKE_W, rowY + 1,
                        cut ? ISOLATED : hover ? ACCENT : EDGE);
                String label = Component.translatable(cut
                        ? "create_railway_engineering.atc.consist.brake.in"
                        : "create_railway_engineering.atc.consist.brake.out").getString();
                graphics.drawString(font, label, bx + (CARS_BRAKE_W - font.width(label)) / 2,
                        rowY + 1, cut ? ISOLATED : hover ? TEXT : QUIET, false);
                if (hover) {
                    brakeTip = i;
                }
            }
        }
        if (brakeTip >= 0) {
            graphics.renderTooltip(font, Component.translatable(
                    state.brakeCut(brakeTip)
                            ? "create_railway_engineering.atc.consist.brake.in.tip"
                            : "create_railway_engineering.atc.consist.brake.out.tip"),
                    mouseX, mouseY);
        } else if (seamTip > 0) {
            graphics.renderTooltip(font, Component.translatable(
                    "create_railway_engineering.atc.consist.uncouple", seamTip, seamTip + 1),
                    mouseX, mouseY);
        }
    }

    /** A column's name, right-aligned to the column's edge so figures line up under it. */
    private void caption(GuiGraphics graphics, String key, int right, int y) {
        String text = Component.translatable(key).getString();
        graphics.drawString(font, text, right - font.width(text), y, QUIET, false);
    }

    /** A column's name over a button, centred on it. */
    private void captionCentre(GuiGraphics graphics, String key, int centre, int y) {
        String text = Component.translatable(key).getString();
        graphics.drawString(font, text, centre - font.width(text) / 2, y, QUIET, false);
    }

    /** Whether a click landed on the car list; a switch, the close box, or the frame itself. */
    private boolean carsClick(double mouseX, double mouseY) {
        AtcConsistCache.State state = menu.consist();
        int rows = state == null ? 0 : state.size();
        int[] rect = carsRect(rows);
        int x = rect[0];
        int y = rect[1];
        int width = rect[2];
        int height = rect[3];
        if (!isOver(x - 1, y - 1, width + 2, height + 2, mouseX, mouseY)) {
            return false;
        }
        if (isOver(x + width - 12, y, 12, 13, mouseX, mouseY)) {
            carsOpen = false;
            return true;
        }
        if (state == null) {
            return true;
        }
        for (int i = 0; i < state.size(); i++) {
            int rowY = y + 17 + i * CARS_STEP;
            if (rowY + CARS_STEP > y + height) {
                break;
            }
            if (i > 0 && isOver(x + 14, rowY, 12, CARS_STEP - 1, mouseX, mouseY)) {
                // Server side re-resolves the seam against a rebuilt list, so the index means the
                // joint at this place in the train rather than the one that was here when drawn.
                AtcUncouplePayload.sendToServer(menu.pos(), i);
                return true;
            }
            if (isOver(x + CARS_BRAKE_LEFT, rowY, CARS_BRAKE_W, CARS_STEP - 1, mouseX, mouseY)) {
                if (state.hasCab(i)) {
                    // Cut reverses the flag the server last sent; the server rebuilds the list and
                    // checks the speed itself, so a stale window cannot cut a moving train's brake.
                    AtcConsistCommandPayload.sendBrake(menu.pos(), i, !state.brakeCut(i));
                }
                return true;
            }
            if (!isOver(x + CARS_SWITCH_LEFT, rowY, CARS_SWITCH_W, CARS_STEP - 1, mouseX, mouseY)) {
                continue;
            }
            if (state.isEngine(i)) {
                // The server resolves this index against a list it rebuilds, so a stale window
                // switches nothing rather than switching the wrong engine.
                boolean cut = state.kind(i) == AtcConsistCache.HELPER_CUT;
                AtcConsistCommandPayload.sendToServer(menu.pos(), i, !cut);
            }
            return true;
        }
        return true;
    }

    private void glassPanel(GuiGraphics graphics, int mouseX, int mouseY, float partialTick) {
        if (!glassOpen) {
            return;
        }
        int x = MARGIN;
        int y = imageHeight - BOTTOM_BAR - GLASS_H - 8;
        graphics.fill(x - 1, y - 1, x + GLASS_W + 1, y + GLASS_H + 1, OUTLINE);
        graphics.fill(x, y, x + GLASS_W, y + GLASS_H, FACE);
        graphics.fill(x, y, x + GLASS_W, y + 18, FACE_LIGHT);
        graphics.fill(x, y + 18, x + GLASS_W, y + 19, EDGE);

        graphics.drawString(font, Component.translatable(
                "create_railway_engineering.atc.window.glass.title"), x + 8, y + 5, TEXT, false);

        // Row: the train's own number. The field is a widget and draws itself over this strip, so
        // only the label and the floor of the row are painted here.
        graphics.drawString(font, Component.translatable(
                "create_railway_engineering.atc.window.glass.number"), x + 8, y + 23, QUIET, false);

        // Row: what the screen says instead. Blank means "the number itself", which is the default
        // and the reason the two rows are next to each other: one is the fact, one is the sign.
        graphics.drawString(font, Component.translatable(
                "create_railway_engineering.atc.window.glass.text"), x + 8, y + 41, QUIET, false);

        // Row: how fast it moves. One control that walks the four steps plus "hold still", which is
        // fewer things to explain than a slider and cannot land between two speeds.
        int row = y + 59;
        graphics.drawString(font, Component.translatable(
                "create_railway_engineering.atc.window.glass.scroll"), x + 8, row + 2, QUIET, false);
        int stepX = x + 44;
        int stepW = 84;
        boolean stepHover = over(mouseX, mouseY, stepX, row, stepW, 13);
        graphics.fill(stepX, row, stepX + stepW, row + 13, stepHover ? FACE_LIGHT : FACE_DEEP);
        graphics.fill(stepX, row, stepX + stepW, row + 1, stepHover ? ACCENT : EDGE);
        String speed = glassScroll <= 0
                ? Component.translatable("create_railway_engineering.atc.window.glass.hold")
                        .getString()
                : Component.translatable("create_railway_engineering.atc.window.glass.seconds",
                        glassScroll / 1000).getString();
        graphics.drawString(font, speed, stepX + 6, row + 3, stepHover ? TEXT : QUIET, false);

        // Row: what colour. Five swatches, the chosen one ringed - a colour picker with eight
        // million options is a worse control here than five that can be told apart at this size.
        int colourRow = y + 77;
        graphics.drawString(font, Component.translatable(
                "create_railway_engineering.atc.window.glass.colour"), x + 8, colourRow + 2,
                QUIET, false);
        for (int i = 0; i < GLASS_COLORS.length; i++) {
            int sx = x + 44 + i * (SWATCH + 4);
            graphics.fill(sx, colourRow, sx + SWATCH, colourRow + SWATCH, GLASS_COLORS[i]);
            boolean chosen = (glassColor | 0xFF000000) == (GLASS_COLORS[i] | 0xFF000000);
            boolean hover = over(mouseX, mouseY, sx, colourRow, SWATCH, SWATCH);
            if (chosen || hover) {
                int ring = chosen ? ACCENT : EDGE;
                graphics.fill(sx - 1, colourRow - 1, sx + SWATCH + 1, colourRow, ring);
                graphics.fill(sx - 1, colourRow + SWATCH, sx + SWATCH + 1, colourRow + SWATCH + 1, ring);
                graphics.fill(sx - 1, colourRow, sx, colourRow + SWATCH, ring);
                graphics.fill(sx + SWATCH, colourRow, sx + SWATCH + 1, colourRow + SWATCH, ring);
            }
        }

        // The note, and the button that sends it.
        graphics.drawString(font, Component.translatable(
                "create_railway_engineering.atc.window.glass.default"), x + 8, y + 98, 0xFF647A8C,
                false);
        int applyX = x + GLASS_W - 8 - 56;
        int applyY = y + GLASS_H - 8 - 15;
        boolean applyHover = over(mouseX, mouseY, applyX, applyY, 56, 15);
        graphics.fill(applyX, applyY, applyX + 56, applyY + 15,
                applyHover ? FACE_LIGHT : FACE_DEEP);
        graphics.fill(applyX, applyY, applyX + 56, applyY + 1, applyHover ? ACCENT : EDGE);
        String apply = Component.translatable(
                "create_railway_engineering.atc.window.glass.apply").getString();
        graphics.drawString(font, apply, applyX + (56 - font.width(apply)) / 2, applyY + 4,
                applyHover ? TEXT : QUIET, false);

        // The fields again, after the panel's own fill: the widget pass ran before this panel was
        // painted, so without this the boxes would be underneath it.
        if (numberField.visible) {
            numberField.render(graphics, mouseX, mouseY, partialTick);
        }
        if (glassField.visible) {
            glassField.render(graphics, mouseX, mouseY, partialTick);
        }
    }

    private static boolean over(double mouseX, double mouseY, int x, int y, int w, int h) {
        return mouseX >= x && mouseX < x + w && mouseY >= y && mouseY < y + h;
    }

    private void openGlass() {
        glassOpen = true;
        int y = imageHeight - BOTTOM_BAR - GLASS_H - 8;
        numberField.setValue(trainShown);
        numberField.setX(MARGIN + 44);
        numberField.setY(y + 21);
        numberField.setVisible(true);
        // Re-read every time it opens: the screen's text may have been changed from the other end of
        // the rake since this window was built.
        glassField.setValue(menu.screenText());
        glassField.setX(MARGIN + 44);
        glassField.setY(y + 39);
        glassField.setVisible(true);
        // The number is the one thing a driver opens this panel to change, so it takes the keyboard.
        setFocused(numberField);
        numberField.setFocused(true);
        glassField.setFocused(false);
    }

    /** Give one of the panel's two fields the keyboard, and put the cursor where the press landed. */
    private void focusGlass(EditBox field, double mouseX, double mouseY) {
        setFocused(field);
        numberField.setFocused(false);
        glassField.setFocused(false);
        field.setFocused(true);
        field.mouseClicked(mouseX, mouseY, 0);
    }

    private void closeGlass() {
        glassOpen = false;
        numberField.setVisible(false);
        numberField.setFocused(false);
        glassField.setVisible(false);
        glassField.setFocused(false);
        setFocused(null);
    }

    /**
     * Apply the number screen's settings, and the number itself.
     *
     * <p><b>The field is the train's call sign.</b> It used to be free text laid over the screen,
     * which meant a rake could be called one thing on its number screen and another everywhere
     * else. "Set the number" is the one thing a driver actually wants from this panel, so what is
     * typed here is stored as the train's name - the same write the title row makes - and the
     * screen's own text is cleared so the screen shows that name rather than a second opinion of
     * it. The colour and the scroll are still the screen's.
     */
    private void applyGlass() {
        // Two writes, two fields: the number is the train's own name - the same write the console
        // makes - and the screen's text is the panel's other half. An empty number leaves the name
        // alone; an empty text leaves the screen showing the number, which is what it does by
        // default.
        String number = com.echorbit.railwayengineering.logic.NameRules.clean(numberField.getValue());
        if (!number.isEmpty()) {
            trainShown = number;
            AtcTrainNamePayload.sendToServer(menu.pos(), number);
        }
        AtcScreenPayload.sendToServer(menu.pos(), glassField.getValue(), glassScroll, glassColor);
        closeGlass();
    }

    /** A press inside the glass panel: returns whether it was one. */
    private boolean glassClick(double mouseX, double mouseY) {
        if (!glassOpen) {
            return false;
        }
        int x = MARGIN;
        int y = imageHeight - BOTTOM_BAR - GLASS_H - 8;
        if (!over(mouseX, mouseY, x, y, GLASS_W, GLASS_H)) {
            // A press on the picture closes the panel rather than panning: a panel that cannot be
            // dismissed by clicking away is a panel a reader has to hunt for the way out of.
            closeGlass();
            return true;
        }
        int fieldX = x + 44;
        int fieldW = GLASS_W - 52;
        if (over(mouseX, mouseY, fieldX, y + 21, fieldW, 13)) {
            focusGlass(numberField, mouseX, mouseY);
            return true;
        }
        if (over(mouseX, mouseY, fieldX, y + 39, fieldW, 13)) {
            focusGlass(glassField, mouseX, mouseY);
            return true;
        }
        int stepX = x + 44;
        if (over(mouseX, mouseY, stepX, y + 59, 84, 13)) {
            glassScroll = nextScroll(glassScroll);
            return true;
        }
        int colourRow = y + 77;
        for (int i = 0; i < GLASS_COLORS.length; i++) {
            int sx = x + 44 + i * (SWATCH + 4);
            if (over(mouseX, mouseY, sx, colourRow, SWATCH, SWATCH)) {
                glassColor = GLASS_COLORS[i];
                return true;
            }
        }
        int applyX = x + GLASS_W - 8 - 56;
        int applyY = y + GLASS_H - 8 - 15;
        if (over(mouseX, mouseY, applyX, applyY, 56, 15)) {
            applyGlass();
            return true;
        }
        return true;
    }

    private static int nextScroll(int current) {
        for (int i = 0; i < SCROLL_STEPS.length; i++) {
            if (SCROLL_STEPS[i] == current) {
                return SCROLL_STEPS[(i + 1) % SCROLL_STEPS.length];
            }
        }
        return SCROLL_STEPS[2];
    }

    /**
     * Darken the top and bottom bands so the readouts stay legible over the track.
     *
     * <p>Shading rather than a solid bar: the point of a full-screen map is that the map continues
     * behind everything, and a gradient says "this is an overlay" where a bar would say "this is a
     * panel edge".
     */
    private void shade(GuiGraphics graphics) {
        graphics.fillGradient(0, 0, imageWidth, SHADE_TOP, SHADE_DARK, SHADE_CLEAR);
        graphics.fillGradient(0, imageHeight - SHADE_BOTTOM, imageWidth, imageHeight, SHADE_CLEAR,
                SHADE_DARK);
    }

    @Override
    public void render(GuiGraphics graphics, int mouseX, int mouseY, float partialTick) {
        super.render(graphics, mouseX, mouseY, partialTick);
        // A page is the window while it is open, so the map's chrome is not drawn at all: the title
        // row, both button columns and the status lines all used to be painted after the page had
        // been, which put a control from one layer on top of a control from another and left the
        // page looking like a sheet somebody had spilled the window onto.
        if (openMenu != MENU_NONE) {
            return;
        }
        // The bands were painted here until the name field arrived: super.render runs the widgets,
        // and a gradient over the top of a text box being typed into is a text box the player cannot
        // see. They now go on in renderBackground, which runs first - and so do the three left menus.
        compass(graphics);
        title(graphics);
        waysPanel(graphics, mouseX, mouseY);
        buttons(graphics, mouseX, mouseY);
        foot(graphics, mouseX, mouseY);
        tooltip(graphics, mouseX, mouseY);
        // Last, and over everything: a panel that the map can draw across is a panel that cannot be
        // read. It also has to be able to close on a press anywhere else, which the click order
        // above gives it.
        // Before the glass panel: the glass is a modal strip and has to be able to sit over it.
        carsPanel(graphics, mouseX, mouseY);
        glassPanel(graphics, mouseX, mouseY, partialTick);
    }

    /** The left menus, drawn between the picture and the widgets. */
    private void menus(GuiGraphics graphics, int mouseX, int mouseY) {
        if (stationsOpen()) {
            stationPage(graphics, mouseX, mouseY);
        }
        if (openMenu == MENU_AUTO) {
            autoPage(graphics, mouseX, mouseY);
        }
        if (openMenu == MENU_HELP) {
            helpPage(graphics, mouseX, mouseY);
        }
        if (openMenu == MENU_LOCO) {
            locoPage(graphics, mouseX, mouseY);
        }
    }

    /**
     * Keys, while either field has the keyboard.
     *
     * <p>The fields are the only two things in this window a player types into, and both commit on
     * Enter and give up on Escape. Escape must not reach the screen's own handler while a field is
     * open: closing the whole window because a player changed their mind about a train name is a
     * gesture that loses a route.
     */
    @Override
    public boolean keyPressed(int keyCode, int scanCode, int modifiers) {
        if (glassOpen) {
            if (keyCode == GLFW.GLFW_KEY_ENTER || keyCode == GLFW.GLFW_KEY_KP_ENTER) {
                applyGlass();
                return true;
            }
            if (keyCode == GLFW.GLFW_KEY_ESCAPE) {
                closeGlass();
                return true;
            }
        }
        // Escape leaves a page, from anywhere on it - including the search field, because the key
        // that closes things is the key a reader reaches for. It never closes the window while a
        // page is open: the page is the thing being left. Enter is passed through, because an
        // EditBox would swallow it and the reader would be left wondering what it did.
        if (openMenu != MENU_NONE && keyCode == GLFW.GLFW_KEY_ESCAPE) {
            closeMenu();
            return true;
        }
        return super.keyPressed(keyCode, scanCode, modifiers);
    }

    private void title(GuiGraphics graphics) {
        graphics.drawString(font, Component.translatable(
                "create_railway_engineering.atc.window.title"), MARGIN, 4, TEXT, true);
        String role = roleText();
        // Right-aligned, one compass width in from the edge so the two never collide.
        int width = font.width(role);
        graphics.drawString(font, role, imageWidth - MARGIN - 22 - width, 4, ACCENT, true);

        // The second row is the train's own name, and it is a reading rather than a control: the
        // number is set in the number panel, which is the one place that owns it. This row used to
        // open a field of its own, which meant two ways to rename a train and two chances for the
        // window and the screen to disagree.
        String name = titleText();
        int room = imageWidth - 2 * MARGIN - 40;
        if (font.width(name) > room) {
            name = font.plainSubstrByWidth(name, room - font.width("...")) + "...";
        }
        graphics.drawString(font, name, MARGIN, 13, QUIET, true);
    }

    /** What this end of the rake is, as the title row prints it on the right. */
    private String roleText() {
        return switch (menu.role()) {
            case 1 -> Component.translatable("create_railway_engineering.atc.window.role.lead")
                    .getString();
            case 2 -> Component.translatable("create_railway_engineering.atc.window.role.leadFar")
                    .getString();
            case 3 -> Component.translatable("create_railway_engineering.atc.window.role.helper")
                    .getString();
            default -> Component.translatable("create_railway_engineering.atc.window.role.none")
                    .getString();
        };
    }

    /**
     * What the title row says: the call sign, or, for a rake nobody has taken, the word for that
     * plus the locomotive number.
     *
     * <p><b>A promise, not a name.</b> The number here is not a call sign and is not stored as one:
     * it is the lead engine's own number, shown because two unnamed rakes used to read identically
     * on every screen that mentions them, and a dispatcher with two of them in the yard had nothing
     * to say. It is taken from the list rather than from a new field so the title cannot disagree
     * with the row underneath it - and the lead's row is the one a rake is named after, whichever
     * end of the coupling chain it happens to sit at.
     */
    private String titleText() {
        if (!trainShown.isEmpty()) {
            return trainShown;
        }
        AtcConsistCache.State state = menu.consist();
        String number = "";
        if (state != null) {
            for (int i = 0; i < state.size(); i++) {
                if (state.kind(i) == AtcConsistCache.LEAD) {
                    number = state.name(i);
                    break;
                }
            }
            if (number.isEmpty() && state.size() > 0) {
                number = state.name(0);
            }
        }
        return number.isEmpty()
                ? Component.translatable("create_railway_engineering.atc.window.train.none")
                        .getString()
                : Component.translatable("create_railway_engineering.atc.window.train.none.with",
                        number).getString();
    }

    /** North, under the title: the picture never turns, so one mark says which way is up. */
    private void compass(GuiGraphics graphics) {
        int cx = imageWidth - MARGIN - 9;
        int cy = 10;
        graphics.fill(cx, cy - 4, cx + 1, cy + 5, QUIET);
        graphics.fill(cx - 2, cy - 3, cx - 1, cy - 2, QUIET);
        graphics.fill(cx + 1, cy - 3, cx + 2, cy - 2, QUIET);
        graphics.drawString(font, "N", cx + 3, cy - 4, QUIET, true);
    }

    /**
     * The buttons, drawn and hovered, floating on the picture's edges.
     *
     * <p>Two columns, drawn two ways. A left button acts on the railway - it is larger, and it is
     * drawn bright only when it would do something, with a blue border while it would. A right
     * button changes what the window shows: smaller, quiet until the pointer reaches it, and lit with
     * a blue bar along its top while the panel it opened is open. The one thing a column of identical
     * squares cannot say is which of them is currently showing something, and that bar is how it says
     * it.
     */
    private void buttons(GuiGraphics graphics, int mouseX, int mouseY) {
        for (int index = 0; index < ICON_KEYS.length; index++) {
            int size = size(index);
            int[] at = buttonPos(index);
            boolean hover = isOver(at[0], at[1], size, size, mouseX, mouseY);
            boolean lit = lit(index);
            boolean held = toggled(index);
            boolean acting = leftColumn(index);
            int face;
            int outline;
            if (acting) {
                face = !lit ? 0xB00B141C : hover ? CHROME_HOVER : 0xE6142432;
                outline = !lit ? 0xFF25333F : hover ? ACCENT : CMD_EDGE;
            } else {
                face = held ? FACE_LIGHT : hover ? CHROME_HOVER : CHROME;
                outline = held || hover ? ACCENT : EDGE;
            }
            graphics.fill(at[0], at[1], at[0] + size, at[1] + size, face);
            graphics.fill(at[0], at[1], at[0] + size, at[1] + 1, outline);
            graphics.fill(at[0], at[1] + size - 1, at[0] + size, at[1] + size, outline);
            graphics.fill(at[0], at[1], at[0] + 1, at[1] + size, outline);
            graphics.fill(at[0] + size - 1, at[1], at[0] + size, at[1] + size, outline);
            if (held) {
                graphics.fill(at[0] + 2, at[1] + 2, at[0] + size - 2, at[1] + 3, ACCENT);
            }
            icon(graphics, at[0] + size / 2, at[1] + size / 2, index, lit ? TEXT : QUIET);
        }
    }

    /** Whether this button acts on the railway rather than on the picture. */
    private boolean leftColumn(int index) {
        for (int candidate : LEFT) {
            if (candidate == index) {
                return true;
            }
        }
        return false;
    }

    /** Whether a menu this button opens is open right now. */
    private boolean toggled(int index) {
        return switch (index) {
            case ICON_STATIONS -> openMenu == MENU_STATIONS;
            case ICON_AUTO -> openMenu == MENU_AUTO;
            case ICON_HELP -> openMenu == MENU_HELP;
            case ICON_CARS -> carsOpen;
            case ICON_GLASS -> glassOpen;
            case ICON_LOCO -> openMenu == MENU_LOCO;
            default -> false;
        };
    }

    /** How large a button is drawn: the railway's own act carries more weight than the view. */
    private int size(int index) {
        return leftColumn(index) ? BTN_CMD : BTN;
    }

    /** Whether a button does anything in the state the window is in. */
    private boolean lit(int index) {
        return switch (index) {
            case ICON_LEAD -> menu.status() == 0 && menu.role() != 1;
            case ICON_STATIONS, ICON_HELP -> true;
            // A run in progress can always be stopped; a run not in progress needs a plan and the
            // authority at this end, which is the same pair of answers starting it would need.
            case ICON_AUTO -> menu.autoRunning() || (!menu.route().empty() && menu.role() == 1);
            case ICON_IN -> zoom < ZOOM_MAX - 0.001f;
            case ICON_OUT -> zoom > zoomMin() + 0.001f;
            default -> true;
        };
    }

    /**
     * Screen position of a button: the railway down the left, the view down the right.
     *
     * <p>Found by walking the two columns rather than by arithmetic on the index, because the index
     * says which button it is and the column says where buttons of that kind stand - keeping both in
     * one sum is what previously put a panel button in the command column. A button that belongs to
     * neither column - the plan, which lives inside the automatic menu - falls through to the first
     * position and is never drawn there, because nothing iterates it.
     */
    private int[] buttonPos(int index) {
        for (int i = 0; i < LEFT.length; i++) {
            if (LEFT[i] == index) {
                return new int[]{MARGIN, TOP_BAR + 8 + i * CMD_STEP};
            }
        }
        for (int i = 0; i < RIGHT.length; i++) {
            if (RIGHT[i] == index) {
                return new int[]{imageWidth - MARGIN - BTN, TOP_BAR + 8 + i * BTN_STEP};
            }
        }
        return new int[]{MARGIN, TOP_BAR + 8};
    }

    /** The rows of the station list that match the search, in the order the server sent them. */
    private List<RouteFinder.Place> visiblePlaces() {
        List<RouteFinder.Place> all = menu.places();
        String query = stationQuery.trim().toLowerCase(java.util.Locale.ROOT);
        if (query.isEmpty()) {
            return all;
        }
        List<RouteFinder.Place> out = new java.util.ArrayList<>();
        for (RouteFinder.Place place : all) {
            if (place.name().toLowerCase(java.util.Locale.ROOT).contains(query)) {
                out.add(place);
            }
        }
        return out;
    }

    /**
     * A steam locomotive in profile, as a bitmap: '#' is ink, anything else is ground.
     *
     * <p><b>Borrowed from the level-crossing sign.</b> The glyph here used to be one block with a
     * rod over it and two wheels under it, which at eighteen pixels read as a machine of some kind -
     * a pump, a press, a box on wheels. What a reader has to recognise in a column of square
     * buttons is the one silhouette every railway in the world already teaches: chimney at the
     * front, smoke off the chimney, cab standing higher at the back, a row of wheels under a long
     * boiler. That is the sign at a level crossing, and it is read at a glance from a train doing
     * sixty, so it is read at a glance here too.
     *
     * <p><b>Drawn from a bitmap rather than from a list of rectangles</b> because a silhouette is
     * the one thing that cannot be described in arithmetic: which pixel is the cab roof and which
     * is the gap under the boiler is a shape, not a formula, and a shape is edited by looking at it.
     */
    private static final String[] LOCO_GLYPH = {
            "..####.......",
            ".#####.......",
            "..##...#####.",
            "..##...#####.",
            "#############",
            "#############",
            "#############",
            ".##.##.##.##.",
            ".##.##.##.##.",
    };

    /**
     * The same silhouette at row size, for the locomotive page: nine pixels is as wide as a row of
     * that list can give before the name starts, so the cab loses a column and the wheels a row.
     */
    private static final String[] LOCO_ROW = {
            "..##.....",
            "..#.####.",
            "#########",
            "#########",
            ".#.#.#.#.",
    };

    /**
     * Paint a bitmap at {@code (x, y)}, one ink colour.
     *
     * <p>Runs, not pixels: a silhouette is about fifty specks, and one draw call each would be fifty
     * calls per glyph on a screen that carries several. Horizontal runs collapse to one call per
     * stretch of ink, which for this shape is closer to twenty.
     */
    private static void paint(GuiGraphics graphics, int x, int y, int colour, String[] rows) {
        for (int row = 0; row < rows.length; row++) {
            String line = rows[row];
            int run = -1;
            for (int col = 0; col <= line.length(); col++) {
                boolean ink = col < line.length() && line.charAt(col) == '#';
                if (ink && run < 0) {
                    run = col;
                } else if (!ink && run >= 0) {
                    graphics.fill(x + run, y + row, x + col, y + row + 1, colour);
                    run = -1;
                }
            }
        }
    }

    /** A glyph eight pixels across, drawn from fills so it needs no font support. */
    private void icon(GuiGraphics graphics, int cx, int cy, int index, int colour) {
        switch (index) {
            case ICON_LEAD -> {
                for (int i = 0; i < 7; i++) {
                    graphics.fill(cx - 3 + i, cy - 4 + i, cx - 2 + i, cy + 5 - i, colour);
                }
            }
            case ICON_STATIONS -> {
                for (int i = -1; i <= 1; i++) {
                    graphics.fill(cx - 4, cy + i * 3, cx + 5, cy + i * 3 + 1, colour);
                }
            }
            case ICON_ROUTE -> {
                // A line leaving at a bend, with its head: the glyph for "a way there".
                graphics.fill(cx - 4, cy + 4, cx - 2, cy + 5, colour);
                graphics.fill(cx - 4, cy - 4, cx - 3, cy + 5, colour);
                graphics.fill(cx - 4, cy - 4, cx + 4, cy - 3, colour);
                graphics.fill(cx + 3, cy - 4, cx + 4, cy - 1, colour);
            }
            case ICON_AUTO -> {
                // One square, two readings: a filled block while the machine is driving ("stop
                // this"), a triangle while it is not ("set it going"). A transport bar's play and
                // pause occupy the same key, and so does this.
                if (menu.autoRunning()) {
                    graphics.fill(cx - 3, cy - 3, cx + 4, cy + 4, colour);
                } else {
                    for (int i = -4; i <= 4; i++) {
                        int length = 4 - Math.abs(i) / 2;
                        graphics.fill(cx - 3, cy + i, cx - 3 + Math.max(1, length), cy + i + 1,
                                colour);
                    }
                }
            }
            case ICON_HELP -> {
                // A question mark, cut from fills: the hook, the stem and the dot. The glyph has to
                // read at eight pixels, which rules out a book or a circled letter.
                graphics.fill(cx - 3, cy - 5, cx + 3, cy - 4, colour);
                graphics.fill(cx + 2, cy - 4, cx + 3, cy - 1, colour);
                graphics.fill(cx - 1, cy - 2, cx + 2, cy, colour);
                graphics.fill(cx - 1, cy, cx, cy + 3, colour);
                graphics.fill(cx - 1, cy + 5, cx, cy + 6, colour);
            }
            case ICON_IN -> {
                graphics.fill(cx - 4, cy, cx + 5, cy + 1, colour);
                graphics.fill(cx, cy - 4, cx + 1, cy + 5, colour);
            }
            case ICON_OUT -> graphics.fill(cx - 4, cy, cx + 5, cy + 1, colour);
            case ICON_GLASS -> {
                // A bezel with a line of text running through it: the glyph for "what the screen
                // shows".
                graphics.fill(cx - 5, cy - 4, cx + 5, cy - 3, colour);
                graphics.fill(cx - 5, cy + 3, cx + 5, cy + 4, colour);
                graphics.fill(cx - 5, cy - 4, cx - 4, cy + 4, colour);
                graphics.fill(cx + 4, cy - 4, cx + 5, cy + 4, colour);
                graphics.fill(cx - 3, cy - 1, cx + 2, cy, colour);
                graphics.fill(cx - 1, cy + 1, cx + 4, cy + 2, colour);
            }
            case ICON_FIT -> {
                graphics.fill(cx - 4, cy - 4, cx + 5, cy - 3, colour);
                graphics.fill(cx - 4, cy + 3, cx + 5, cy + 4, colour);
                graphics.fill(cx - 4, cy - 4, cx - 3, cy + 4, colour);
                graphics.fill(cx + 3, cy - 4, cx + 4, cy + 4, colour);
                graphics.fill(cx - 1, cy - 1, cx + 2, cy + 2, colour);
            }
            case ICON_CARS -> {
                // Three short blocks riding one line: the glyph for "the whole train".
                graphics.fill(cx - 5, cy + 2, cx + 6, cy + 3, colour);
                graphics.fill(cx - 5, cy - 3, cx - 2, cy + 1, colour);
                graphics.fill(cx - 1, cy - 1, cx + 2, cy + 1, colour);
                graphics.fill(cx + 3, cy - 3, cx + 6, cy + 1, colour);
            }
            case ICON_LOCO -> {
                // The level-crossing silhouette, filling the button: thirteen by nine, centred on
                // the eight-pixel glyph box the other icons use.
                paint(graphics, cx - 6, cy - 4, colour, LOCO_GLYPH);
            }
            default -> {
            }
        }
    }

    private void tooltip(GuiGraphics graphics, int mouseX, int mouseY) {
        for (int index = 0; index < ICON_KEYS.length; index++) {
            int[] at = buttonPos(index);
            if (isOver(at[0], at[1], size(index), size(index), mouseX, mouseY)) {
                // One word each, and nothing more. The speed ceiling used to be printed here as a
                // second line because a right-click on this button was what set it; it has a scale
                // of its own in the automatic menu now, so a tooltip repeating it would be a number
                // in two places, one of which cannot be changed.
                graphics.renderTooltip(font, Component.translatable(ICON_KEYS[index]), mouseX,
                        mouseY);
                return;
            }
        }
    }

    /** Where the edge-hugging readouts sit: two pixels, so the words touch the frame they describe. */
    private static final int HUD_EDGE = 2;

    /**
     * The window's own readouts, on the edges rather than in a status bar.
     *
     * <p><b>Where the train is, on the top edge and centred.</b> Position and speed are the two
     * figures a dispatcher glances at without leaving the picture, and the middle of the top edge is
     * where a glance lands - it is also the one strip of the window nothing else wants, because the
     * title and the role sit at the two ends. The line is placed between them and dropped rather than
     * drawn over them when the display is too narrow to hold all three.
     *
     * <p><b>The pointer at the bottom, the scale in the corner.</b> The pointer readout is a footnote
     * about the cursor, so it hangs off the bottom edge, centred like the position line; the scale is
     * a property of the view rather than of the place, so it sits in the corner it describes. The
     * plan and automatic lines moved up one row each to make room for both, and they now have the
     * full width, because nothing is printed in the corners of their rows any more.
     *
     * <p><b>All of it against the frame.</b> A readout is not a paragraph and does not want a margin:
     * eight pixels of ground between the words and the edge of the window makes four short lines look
     * like a panel somebody forgot to close. They sit two pixels in, which is as close as the font
     * lets them come without touching.
     */
    private void foot(GuiGraphics graphics, int mouseX, int mouseY) {
        double speed = menu.speedMps();
        String where = Component.translatable("create_railway_engineering.atc.window.position",
                menu.trainX(), menu.trainZ()).getString();
        String moving = Double.isNaN(speed)
                ? Component.translatable("create_railway_engineering.atc.window.stopped").getString()
                : Component.translatable("create_railway_engineering.atc.window.speed",
                        String.format(java.util.Locale.ROOT, "%.1f", Math.abs(speed) * 3.6))
                .getString();
        String place = where + " · " + moving;
        int left = MARGIN + font.width(Component.translatable(
                "create_railway_engineering.atc.window.title").getString()) + 10;
        int right = imageWidth - MARGIN - 22 - font.width(roleText()) - 10;
        if (font.width(place) <= right - left) {
            graphics.drawString(font, place, (left + right) / 2 - font.width(place) / 2, HUD_EDGE, QUIET,
                    true);
        }

        int bottom = imageHeight - 10;
        planLine(graphics, bottom - 22);
        autoLine(graphics, bottom - 11);

        // The scale first, because the pointer readout has to stay clear of it: how many blocks lie
        // across the display, which is what a pixel is worth read the other way round.
        String scale = Component.translatable("create_railway_engineering.atc.window.scale",
                Math.round(imageWidth / pxPerBlock() / 8) * 8).getString();
        int scaleLeft = imageWidth - HUD_EDGE - font.width(scale);
        graphics.drawString(font, scale, scaleLeft, bottom, QUIET, true);
        cursorLine(graphics, bottom, mouseX, mouseY, scaleLeft - 12);
    }

    /**
     * What the automatic side is doing: the run in progress with what is left, or why it stopped.
     *
     * <p>Four states share one line, and they are ordered by how much they matter: a run in
     * progress is what a dispatcher watches, a stop that came from outside is what he has to act
     * on, and the controller's own verdict - arrived, stalled, off the plan - is what he reads
     * afterwards.
     */
    private void autoLine(GuiGraphics graphics, int y) {
        AutoPilot.Mode mode = AUTO_MODES[Math.max(0, Math.min(menu.autoMode(), AUTO_MODES.length - 1))];
        String text;
        int colour = QUIET;
        if (menu.autoRunning()) {
            if (mode == AutoPilot.Mode.ALIGNING) {
                text = Component.translatable("create_railway_engineering.atc.auto.aligning")
                        .getString();
            } else if (mode == AutoPilot.Mode.HELD) {
                // Not a stop: the run is still on and the train moves off by itself. Amber rather
                // than red, and its own line rather than the running one, because "0.0 blocks left
                // at 0 km/h" is what a held train would print otherwise, and that reads as arrival.
                // Which of the four holds it is, because a driver reading "held" alone walks to the
                // wrong one of the four - the points, the machine, the other train, or the block.
                text = Component.translatable(holdKey(menu.autoHold())).getString();
                colour = 0xFFFFC24A;
            } else {
                text = Component.translatable("create_railway_engineering.atc.auto.running",
                        String.format(java.util.Locale.ROOT, "%.1f",
                                menu.autoRemainTenths() / 10.0),
                        Math.round(menu.autoTargetTenths() / 10.0 * 3.6)).getString();
            }
            colour = ACCENT;
        } else if (menu.autoStop() > 0) {
            text = Component.translatable(stopKey(menu.autoStop())).getString();
            colour = 0xFFFF8A8A;
        } else {
            switch (mode) {
                case ARRIVED -> {
                    text = Component.translatable("create_railway_engineering.atc.auto.arrived",
                            menu.goal()).getString();
                    colour = ACCENT;
                }
                case STALLED -> {
                    text = Component.translatable("create_railway_engineering.atc.auto.stalled")
                            .getString();
                    colour = 0xFFFF8A8A;
                }
                case OFF_ROUTE -> {
                    text = Component.translatable("create_railway_engineering.atc.auto.offRoute")
                            .getString();
                    colour = 0xFFFF8A8A;
                }
                default -> text = Component.translatable("create_railway_engineering.atc.auto.idle")
                        .getString();
            }
        }
        // Full width, because the scale moved to the bottom row and no longer shares this one.
        String line = keepNote(text);
        int room = imageWidth - 2 * HUD_EDGE;
        if (font.width(line) > room) {
            line = font.plainSubstrByWidth(line, room - font.width("...")) + "...";
        }
        graphics.drawString(font, line, HUD_EDGE, y, colour, true);
    }

    /**
     * The word for one of the four holds; the generic one for anything the panel cannot name.
     *
     * <p>A table rather than a switch, so that the slot's ordinal and the string's index are the
     * same number and a hold added to the controller cannot silently print its neighbour's reason.
     */
    private static String holdKey(int hold) {
        int index = Math.max(0, Math.min(hold, HOLDS.length - 1));
        return HOLDS[index].key();
    }

    /**
     * The line's second half: how far the train stands off its plan, and what ground is being held.
     *
     * <p>On the automatic line rather than on rows of their own, because both are the automatic
     * side's answers: one says the train is still on its line, the other that it will still be
     * running when nobody is watching. A dispatcher reads one line and knows both.
     */
    private String keepNote(String text) {
        int off = menu.offsetTenths();
        if (off > 0) {
            // Only while there is something to say: a train on its line does not need a zero, and
            // a figure that is always there is a figure nobody reads.
            text = text + " · " + Component.translatable(
                    "create_railway_engineering.atc.auto.offset",
                    String.format(java.util.Locale.ROOT, "%.1f", off / 10.0)).getString();
        }
        int kept = menu.keptChunks();
        if (kept <= 0) {
            return text;
        }
        return text + " · " + Component.translatable(
                "create_railway_engineering.atc.auto.keep", kept).getString();
    }

    /** The translation key for a stop that came from outside the controller. */
    private static String stopKey(int stop) {
        return switch (stop) {
            case 1 -> "create_railway_engineering.atc.auto.stop.takenOver";
            case 2 -> "create_railway_engineering.atc.auto.stop.authority";
            case 3 -> "create_railway_engineering.atc.auto.stop.route";
            case 4 -> "create_railway_engineering.atc.auto.stop.noCab";
            case 5 -> "create_railway_engineering.atc.auto.stop.gearbox";
            default -> "create_railway_engineering.atc.auto.idle";
        };
    }

    /** What the plan is, or why there is not one; the second row of the footer. */
    private void planLine(GuiGraphics graphics, int y) {
        TrackRoute plan = menu.route();
        String text;
        int colour = TEXT;
        if (plan != null && plan.refused()) {
            // A refusal is the answer to the question, so it sits where the answer would have been
            // rather than in the chat log alone.
            text = Component.translatable(plan.failure(), menu.goal()).getString();
            colour = 0xFFFF8A8A;
        } else if (plan != null && !plan.empty()) {
            text = Component.translatable("create_railway_engineering.atc.window.route.summary",
                    targetText(), Math.round(plan.length()), plan.edges(), plan.turns()).getString();
            // Then the route table's answer, on the same line: a plan is a picture, and whether the
            // line is this train's is the next thing a dispatcher needs to know about it.
            switch (menu.routeState()) {
                case 1 -> text = text + " · "
                        + Component.translatable("create_railway_engineering.atc.window.route.held")
                        .getString();
                case 2 -> {
                    text = text + " · " + (menu.routeBlock() > 0
                            ? Component.translatable(
                                    "create_railway_engineering.atc.window.route.blocked",
                                    "S" + menu.routeBlock()).getString()
                            : Component.translatable(
                                    "create_railway_engineering.atc.window.route.refused").getString());
                    colour = ISOLATED;
                }
                default -> {
                }
            }
        } else {
            text = Component.translatable("create_railway_engineering.atc.window.route.none")
                    .getString();
            colour = QUIET;
        }
        // The selection rides on this line rather than a row of its own: a picked station is part of
        // the answer to "where is this going", and it is only worth saying while it differs from
        // where the plan already goes.
        if (!pickedName.isEmpty() && !pickedName.equals(menu.goal())) {
            text = text + " · " + Component.translatable(
                    "create_railway_engineering.atc.window.selected.short", pickedName).getString();
        }
        int room = imageWidth - 2 * HUD_EDGE;
        if (font.width(text) > room) {
            text = font.plainSubstrByWidth(text, room - font.width("...")) + "...";
        }
        graphics.drawString(font, text, HUD_EDGE, y, colour, true);
    }
    /**
     * What the pointer is over, on the bottom edge and centred.
     *
     * <p>Hangs off the bottom edge like the position line hangs off the top: both are readings about
     * a place, and neither is a statement about the train. Suppressed while the pointer is on a
     * control, because a coordinate under a button is a coordinate nobody asked for, and cut short
     * of the scale in the corner rather than printed through it.
     */
    private void cursorLine(GuiGraphics graphics, int y, int mouseX, int mouseY, int right) {
        if (overChrome(mouseX, mouseY)) {
            return;
        }
        String text = Component.translatable("create_railway_engineering.atc.window.cursor",
                (int) Math.floor(worldX(mouseX)), (int) Math.floor(worldZ(mouseY))).getString();
        int width = font.width(text);
        int centre = imageWidth / 2 - width / 2;
        if (centre + width > right) {
            centre = right - width;
        }
        if (centre < HUD_EDGE) {
            return;
        }
        graphics.drawString(font, text, centre, y, QUIET, true);
    }

    /** Where the rows of the station list start inside their pane. */
    private static final int LIST_TOP = 2;

    @Override
    public boolean mouseClicked(double mouseX, double mouseY, int button) {
        // A page owns the whole window while it is open: its own widgets answer first - the search
        // field takes the keyboard, the scale takes a drag - and then its rows. Everything else is
        // swallowed rather than handed to the map, because the map is not on screen.
        if (openMenu != MENU_NONE) {
            if (button == 0 && pageWidgetClick(mouseX, mouseY)) {
                return true;
            }
            pageClick(mouseX, mouseY, button);
            return true;
        }
        if (button == 0 && glassClick(mouseX, mouseY)) {
            return true;
        }
        if (button == 0) {
            for (int index = 0; index < ICON_KEYS.length; index++) {
                int[] at = buttonPos(index);
                if (isOver(at[0], at[1], size(index), size(index), mouseX, mouseY)) {
                    // An unlit button does nothing: a press on "automatic" with no plan and no
                    // authority must not be the same gesture as the one that starts a run.
                    if (lit(index)) {
                        press(index);
                    }
                    return true;
                }
            }
        }
        if (button == 0 && carsOpen && carsClick(mouseX, mouseY)) {
            return true;
        }
        if (button == 0) {
            // Before the picture: the ways panel floats on the map, so a press on it must not also
            // start a drag that takes the camera somewhere the reader was not pointing.
            if (waysClick(mouseX, mouseY)) {
                return true;
            }
            // Everything else is the picture. A press on it may become a drag; whether it also
            // picks a station is decided when the button comes back up, so a reader who panned
            // gets no stray pick.
            dragging = true;
            dragMoved = false;
            dragStartX = mouseX;
            dragStartY = mouseY;
            dragCamX = follow ? menu.trainX() : camX;
            dragCamZ = follow ? menu.trainZ() : camZ;
            return true;
        }
        return super.mouseClicked(mouseX, mouseY, button);
    }

    @Override
    public boolean mouseDragged(double mouseX, double mouseY, int button, double dragX,
                                double dragY) {
        if (cruiseSlider.isDragging()) {
            cruiseSlider.dragTo(mouseX);
            return true;
        }
        // The station page's map moves under the hand the way the main picture does: the paper goes
        // where the pointer goes, so the camera goes the other way.
        if (paneDragging) {
            paneCamX = paneDragCamX - (mouseX - paneDragX) / paneScale;
            paneCamZ = paneDragCamZ - (mouseY - paneDragY) / paneScale;
            return true;
        }
        if (dragging) {
            if (Math.abs(mouseX - dragStartX) + Math.abs(mouseY - dragStartY) > DRAG_SLOP) {
                dragMoved = true;
            }
            if (dragMoved) {
                // The camera goes where the paper goes: dragging the picture east moves the camera
                // west, the way a map on a wall behaves.
                follow = false;
                camX = dragCamX - (mouseX - dragStartX) / pxPerBlock();
                camZ = dragCamZ - (mouseY - dragStartY) / pxPerBlock();
                clampCamera();
            }
            return true;
        }
        return super.mouseDragged(mouseX, mouseY, button, dragX, dragY);
    }

    @Override
    public boolean mouseReleased(double mouseX, double mouseY, int button) {
        if (cruiseSlider.isDragging()) {
            cruiseSlider.endDrag();
            return true;
        }
        if (paneDragging) {
            paneDragging = false;
            return true;
        }
        if (dragging && button == 0) {
            dragging = false;
            if (!dragMoved) {
                pickedName = nearestOnMap(mouseX, mouseY);
            }
            return true;
        }
        return super.mouseReleased(mouseX, mouseY, button);
    }

    private void press(int index) {
        switch (index) {
            case ICON_LEAD -> AtcCommandPayload.sendToServer(menu.pos(),
                    AtcCommandPayload.TAKE_LEAD);
            case ICON_STATIONS -> toggleMenu(MENU_STATIONS);
            case ICON_LOCO -> toggleMenu(MENU_LOCO);
            case ICON_AUTO -> toggleMenu(MENU_AUTO);
            case ICON_HELP -> toggleMenu(MENU_HELP);
            case ICON_CARS -> {
                carsOpen = !carsOpen;
                if (carsOpen) {
                    openMenu = MENU_NONE;
                    closeGlass();
                }
            }
            case ICON_IN -> zoomBy(1.25f, centreX(), centreY());
            case ICON_OUT -> zoomBy(1 / 1.25f, centreX(), centreY());
            case ICON_GLASS -> openGlass();
            case ICON_FIT -> {
                // Back to the train, which is the state the window opens in: the cross in the
                // middle and the railway running away from it.
                follow = true;
                camX = menu.trainX();
                camZ = menu.trainZ();
                zoom = Math.max(zoomMin(), zoom);
            }
            default -> {
            }
        }
    }

    /**
     * Open the asked page, or close it if it is already the one showing.
     *
     * <p><b>One page, and it owns the focus.</b> Three pages hanging off one column would stack, and
     * the two modal panels - the rake and the screen beyond the cab - are closed by opening one of
     * these, because both of them cover the picture and a reader who asked for the station list
     * wants the list. The glass panel is closed through its own routine so its field releases the
     * keyboard.
     */
    private void toggleMenu(int which) {
        if (openMenu == which) {
            closeMenu();
            return;
        }
        // A train that was already planned somewhere opens its station page on that destination's
        // route rather than on a list of the whole network: the plan is the reason the reader is
        // looking, and the destination's name is already in the unit.
        if (which == MENU_STATIONS && pickedName.isEmpty() && !menu.goal().isEmpty()) {
            pickedName = menu.goal();
        }
        openMenu = which;
        carsOpen = false;
        closeGlass();
    }

    /**
     * Close whatever page is open, and hand the keyboard back to the map.
     *
     * <p>The four places a page can be left by - the back button, Escape, the button that opened it
     * and a press on nothing in particular - all end here, because the field, the scale and the
     * focus are three pieces of state that must never be left half-released: a hidden field that
     * still holds the keyboard swallows every key the map needs.
     */
    private void closeMenu() {
        openMenu = MENU_NONE;
        paneDragging = false;
        stationField.setVisible(false);
        stationField.setFocused(false);
        if (getFocused() == stationField) {
            setFocused(null);
        }
        cruiseSlider.visible = false;
        // A page closed in the middle of a drag still owes the unit the value the hand left on the
        // bar; abandoning it would leave the knob showing a speed nothing had been told.
        cruiseSlider.endDrag();
    }

    /**
     * Place the widgets a page owns, before the widgets draw.
     *
     * <p>A page is sized from the display, so its two real widgets - the station search and the speed
     * scale - have to be placed every frame rather than once; and they are placed from the same
     * frames the page itself is drawn with, so a press and the row under it can never disagree.
     *
     * <p>The search sits in the page's title bar, at its right-hand end: it narrows what the page is
     * showing, so it belongs to the page rather than inside one of its two panes - and in the bar it
     * costs no list rows.
     */
    private void layoutMenus() {
        boolean stations = stationsOpen();
        // The field searches the list, so it is only there while the list is: once a destination has
        // turned the column into a route, a box that narrowed something no longer on screen would be
        // a control with no subject.
        stationField.setVisible(stations && pickedName.isEmpty());
        if (stationField.visible) {
            int[] rect = pageRect();
            int width = Math.min(200, Math.max(110, rect[2] / 4));
            stationField.setX(headerRight(rect) - 4 - width);
            stationField.setY(rect[1] + (PAGE_HEAD - 12) / 2);
            stationField.setWidth(width);
        }
        boolean auto = openMenu == MENU_AUTO;
        cruiseSlider.visible = auto;
        if (auto) {
            int[] card = autoCard(pageRect());
            cruiseSlider.setX(card[0] + 4);
            cruiseSlider.setY(card[1] + AUTO_SLIDER_Y + 10);
            cruiseSlider.setWidth(card[2] - 8);
            cruiseSlider.syncFromModel(menu.cruiseKmh());
        }
    }

    /**
     * The two widgets a page really owns, and their presses.
     *
     * <p><b>Taken here rather than left to the widget pass.</b> The search field and the scale are
     * real widgets and draw in the pass after the page, but this window decides its own press order -
     * so the field is handed the click directly, which is what focuses it and places its cursor, and
     * the scale is handed a drag start. A press that lands on neither belongs to the page.
     */
    private boolean pageWidgetClick(double mouseX, double mouseY) {
        if (stationsOpen() && stationField.visible
                && isOver(stationField.getX(), stationField.getY(), stationField.getWidth(),
                        stationField.getHeight(), mouseX, mouseY)) {
            setFocused(stationField);
            stationField.setFocused(true);
            stationField.mouseClicked(mouseX, mouseY, 0);
            return true;
        }
        if (openMenu == MENU_AUTO && cruiseSlider.visible
                && isOver(cruiseSlider.getX() - 2, cruiseSlider.getY() - 6,
                        cruiseSlider.getWidth() + 4, cruiseSlider.getHeight() + 12, mouseX, mouseY)) {
            cruiseSlider.beginDrag(mouseX);
            return true;
        }
        return false;
    }

    /**
     * What a press on the open page did.
     *
     * <p>Four answers, in the order a reader would expect: the way back, then the page's own rows,
     * and nothing else. A press anywhere else is swallowed rather than passed to the map, because the
     * map is not on screen and a page that let the picture pan underneath it is a page a reader loses
     * by pressing the wrong part of.
     */
    private void pageClick(double mouseX, double mouseY, int button) {
        int[] rect = pageRect();
        if (overBack(rect, mouseX, mouseY)) {
            closeMenu();
            return;
        }
        // A press anywhere but the search field gives the keyboard back: a reader who typed half a
        // station name and then pressed a row means the row.
        stationField.setFocused(false);
        if (getFocused() == stationField) {
            setFocused(null);
        }
        if (stationsOpen()) {
            stationClick(mouseX, mouseY, button);
        } else if (openMenu == MENU_AUTO) {
            autoClick(mouseX, mouseY, button);
        } else if (openMenu == MENU_LOCO) {
            locoClick(mouseX, mouseY);
        }
    }

    /**
     * What a press on the station page did: the action bar, the map, or a row of the left column.
     *
     * <p><b>Choosing a station plans a route to it.</b> That is what "destination" means - the list
     * is not a selection dialog that ends in a button, and the column only turns into a line diagram
     * because the plan exists. Pressing the chosen station again, or the "all stations" link, puts
     * the list back and clears the plan with it.
     *
     * <p>The map takes presses of its own: a drag moves its camera, and the fit chip in its corner
     * throws that away and fits the plan again.
     */
    private void stationClick(double mouseX, double mouseY, int button) {
        int[] rect = pageRect();
        int[] primary = primaryButton(rect);
        if (button == 0 && isOver(primary[0], primary[1], primary[2], primary[3], mouseX, mouseY)) {
            if (planned()) {
                if (lit(ICON_AUTO)) {
                    AtcCommandPayload.sendToServer(menu.pos(), AtcCommandPayload.TOGGLE_AUTO);
                }
            } else if (!pickedName.isEmpty()) {
                AtcPlanPayload.sendToServer(menu.pos(), pickedName);
            }
            return;
        }
        if (planned()) {
            int[] settings = settingsButton(rect);
            if (button == 0
                    && isOver(settings[0], settings[1], settings[2], settings[3], mouseX, mouseY)) {
                // The settings are the automatic page, opened from here so that a reader who has
                // just planned a route does not have to go back to the map to find its button.
                toggleMenu(MENU_AUTO);
                return;
            }
        }

        int[] map = mapPane(rect);
        if (button == 0 && isOver(map[0], map[1], map[2], map[3], mouseX, mouseY)) {
            if (planned()) {
                int[] fit = fitChip(map);
                if (isOver(fit[0], fit[1], fit[2], fit[3], mouseX, mouseY)) {
                    panePlaced = false;
                    return;
                }
            }
            paneDragging = true;
            paneDragX = mouseX;
            paneDragY = mouseY;
            paneDragCamX = paneCamX;
            paneDragCamZ = paneCamZ;
            return;
        }

        int[] pane = listPane(rect);
        if (button != 0 || !isOver(pane[0], pane[1], pane[2], pane[3], mouseX, mouseY)) {
            return;
        }
        if (!pickedName.isEmpty()) {
            int[] all = allLink(pane);
            if (isOver(all[0], all[1], all[2], all[3], mouseX, mouseY)) {
                pickedName = "";
                panePlaced = false;
                AtcPlanPayload.sendToServer(menu.pos(), "");
                return;
            }
            List<TrackRoute> ways = menu.ways();
            if (ways.size() > 1) {
                for (int i = 0; i < ways.size(); i++) {
                    int rowY = wayRowY(pane, i);
                    if (isOver(pane[0], rowY - 1, pane[2], 12, mouseX, mouseY)) {
                        AtcPickPayload.sendToServer(menu.pos(), i);
                        return;
                    }
                }
            }
            return;
        }

        int rows = Math.max(1, (pane[3] - LIST_TOP) / LIST_STEP);
        List<RouteFinder.Place> places = sortedPlaces();
        for (int i = 0; i < places.size() && i < rows; i++) {
            int rowY = pane[1] + LIST_TOP + i * LIST_STEP;
            if (isOver(pane[0], rowY - 1, pane[2], LIST_STEP, mouseX, mouseY)) {
                pickedName = places.get(i).name();
                panePlaced = false;
                AtcPlanPayload.sendToServer(menu.pos(), pickedName);
                return;
            }
        }
    }

    /**
     * What a press on the automatic page did: the plan row, or the run row.
     *
     * <p>The two rows are the two halves that used to be two buttons: plan, then run. The scale is a
     * widget and takes its own presses before this - so a click that lands on the bar never reaches
     * here, which is what keeps a drag from also being read as a row press.
     */
    private void autoClick(double mouseX, double mouseY, int button) {
        int[] card = autoCard(pageRect());
        int x = card[0];
        int width = card[2];
        int y = card[1];
        if (isOver(x, y, width, AUTO_ROW_H, mouseX, mouseY)) {
            if (button == 1) {
                // Right on the plan row: forget the plan. Clearing and never having planned are one
                // state, so this costs no extra row on the page.
                AtcPlanPayload.sendToServer(menu.pos(), "");
            } else if (button == 0 && !pickedName.isEmpty()) {
                AtcPlanPayload.sendToServer(menu.pos(), pickedName);
            }
            return;
        }
        if (isOver(x, y + AUTO_ROW_H + 4, width, AUTO_ROW_H, mouseX, mouseY)) {
            if (button == 0 && lit(ICON_AUTO)) {
                AtcCommandPayload.sendToServer(menu.pos(), AtcCommandPayload.TOGGLE_AUTO);
            }
        }
    }

    @Override
    public boolean mouseScrolled(double mouseX, double mouseY, double scrollX, double scrollY) {
        if (!overChrome(mouseX, mouseY) && scrollY != 0) {
            zoomBy(scrollY > 0 ? 1.15f : 1 / 1.15f, mouseX, mouseY);
            return true;
        }
        return super.mouseScrolled(mouseX, mouseY, scrollX, scrollY);
    }

    /** Whether a point is on a control rather than on the picture. */
    private boolean overChrome(double mouseX, double mouseY) {
        for (int index = 0; index < ICON_KEYS.length; index++) {
            int[] at = buttonPos(index);
            if (isOver(at[0], at[1], size(index), size(index), mouseX, mouseY)) {
                return true;
            }
        }
        if (openMenu != MENU_NONE) {
            int[] sheet = pageRect();
            if (isOver(sheet[0], sheet[1], sheet[2], sheet[3], mouseX, mouseY)) {
                return true;
            }
        }
        if (menu.ways().size() > 1) {
            int[] ways = waysRect(menu.ways().size());
            if (isOver(ways[0], ways[1], ways[2], ways[3], mouseX, mouseY)) {
                return true;
            }
        }
        return false;
    }

    /**
     * Change the zoom, keeping a point fixed under the pointer.
     *
     * <p>While the camera follows the train that point is the train, because the train is the middle
     * of the display; once the camera is loose, the point under the cursor is the one the reader
     * means, which is how every world map behaves. Without the anchoring, zooming out from a corner
     * throws whatever the reader was looking at off the display.
     */
    private void zoomBy(float factor, double mouseX, double mouseY) {
        float next = Math.max(zoomMin(), Math.min(ZOOM_MAX, zoom * factor));
        if (next == zoom) {
            return;
        }
        if (follow) {
            zoom = next;
            syncRadius();
            return;
        }
        double before = pxPerBlock();
        double anchorX = camX + (mouseX - centreX()) / before;
        double anchorZ = camZ + (mouseY - centreY()) / before;
        zoom = next;
        double after = pxPerBlock();
        camX = anchorX - (mouseX - centreX()) / after;
        camZ = anchorZ - (mouseY - centreY()) / after;
        clampCamera();
        syncRadius();
    }

    /**
     * Tell the unit how far this window can see, so the picture is cut to fit.
     *
     * <p><b>The diagonal, not the short side.</b> A track that leaves the picture through a corner
     * leaves it further from the centre than one that leaves through an edge, and cutting to the
     * short side would clip exactly those corners - which is where a railway running diagonally
     * across the window spends most of its time.
     *
     * <p><b>A margin, so the edge of the picture is never the edge of the view.</b> A segment that
     * ends exactly at the frame reads as a track that ends there; a tenth of a screen of spare
     * picture behind it reads as track that continues, which is what it does.
     *
     * <p><b>Only when it matters.</b> Every zoom step moves the needed reach, and re-cutting the
     * picture walks the whole track graph on the server. A fifth of the reach is far coarser than a
     * reader can see the difference of, and it turns a held-down zoom key into two or three cuts
     * rather than thirty.
     */
    private void syncRadius() {
        if (imageWidth <= 0 || imageHeight <= 0 || menu == null) {
            return;
        }
        double diagonal = 0.5 * Math.hypot(imageWidth, imageHeight);
        double need = RADIUS_MARGIN * diagonal / pxPerBlock();
        int radius = (int) Math.round(Math.max(RouteMap.MIN_RADIUS,
                Math.min(RouteMap.MAX_RADIUS, need)));
        if (requestedRadius >= 0
                && Math.abs(radius - requestedRadius) <= Math.max(16, requestedRadius / 5)) {
            return;
        }
        requestedRadius = radius;
        com.echorbit.railwayengineering.network.AtcMapRadiusPayload.sendToServer(menu.pos(), radius);
    }

    /** The name of the station whose marker the click landed closest to, within six pixels. */
    private String nearestOnMap(double mouseX, double mouseY) {
        List<RouteMap.Station> list = menu.stations();
        String best = "";
        double bestDistance = 6.0 * 6.0;
        for (RouteMap.Station station : list) {
            double dx = pxData(station.dx()) - mouseX;
            double dy = pyData(station.dz()) - mouseY;
            double distance = dx * dx + dy * dy;
            if (distance < bestDistance) {
                bestDistance = distance;
                best = station.name();
            }
        }
        return best;
    }

    private float centreX() {
        return leftPos + imageWidth / 2f;
    }

    private float centreY() {
        return topPos + imageHeight / 2f;
    }

    /**
     * How many pixels one block is worth.
     *
     * <p>Measured against the <b>short side</b>, not the width: at 1.0 the whole captured radius
     * fits across the narrow dimension, so a wide display shows more track sideways at the same
     * number of pixels per block. Measuring against the width instead would magnify the railway on
     * every wide monitor and hide most of it.
     */
    private double pxPerBlock() {
        return (double) Math.min(imageWidth, imageHeight) * zoom / (2.0 * RouteMap.RADIUS);
    }

    /** A world coordinate, east, in screen pixels. */
    private float pxWorld(double worldX) {
        return centreX() + (float) ((worldX - camX) * pxPerBlock());
    }

    /** A world coordinate, south, in screen pixels. */
    private float pyWorld(double worldZ) {
        return centreY() + (float) ((worldZ - camZ) * pxPerBlock());
    }

    /** A picture offset, east: the picture's offsets are measured from its own origin. */
    private float pxData(double dx) {
        return pxWorld(menu.originX() + dx);
    }

    private float pyData(double dz) {
        return pyWorld(menu.originZ() + dz);
    }

    /** The world coordinate under a screen point, east. */
    private double worldX(double screenX) {
        return camX + (screenX - centreX()) / pxPerBlock();
    }

    private double worldZ(double screenY) {
        return camZ + (screenY - centreY()) / pxPerBlock();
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
