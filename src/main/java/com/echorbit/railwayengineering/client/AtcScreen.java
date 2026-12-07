package com.echorbit.railwayengineering.client;

import com.echorbit.railwayengineering.logic.rail.AutoPilot;
import com.echorbit.railwayengineering.logic.rail.RouteFinder;
import com.echorbit.railwayengineering.logic.rail.RouteMap;
import com.echorbit.railwayengineering.logic.rail.TrackRoute;
import com.echorbit.railwayengineering.menu.AtcMenu;
import com.echorbit.railwayengineering.client.AtcConsistCache;
import com.echorbit.railwayengineering.network.AtcCommandPayload;
import com.echorbit.railwayengineering.network.AtcConsistCommandPayload;
import com.echorbit.railwayengineering.network.AtcUncouplePayload;
import com.echorbit.railwayengineering.network.AtcPlanPayload;
import com.echorbit.railwayengineering.network.AtcPickPayload;
import com.echorbit.railwayengineering.network.AtcScreenPayload;
import com.echorbit.railwayengineering.network.AtcTrainNamePayload;
import com.mojang.blaze3d.vertex.VertexConsumer;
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
    private static final int ICON_LIST = 1;
    private static final int ICON_ROUTE = 2;
    private static final int ICON_DRIVE = 3;
    private static final int ICON_IN = 4;
    private static final int ICON_OUT = 5;
    private static final int ICON_FIT = 6;
    private static final int ICON_GLASS = 7;
    private static final int ICON_CARS = 8;

    /**
     * The buttons, in the three groups they belong to rather than in one column each.
     *
     * <p><b>A button's shape is the first thing read, so the shape has to say what kind of act it
     * is.</b> Nine identical squares along two edges made a row of boxes a reader had to hover over
     * one at a time to tell apart, and the three buttons that move a train sat in the same column as
     * the three that move the picture. The commands are now on the left, larger, and drawn bright
     * only when they would do something; the window's own controls are on the right, smaller, in two
     * groups split by a gap - what the window shows, and how the picture is framed.
     *
     * <p>A panel button that is open stays lit while it is open, because "this panel is showing" is
     * a state, and a state that looks like every other button is a state the reader has to remember
     * instead of see.
     */
    private static final int[] COMMANDS = {ICON_LEAD, ICON_ROUTE, ICON_DRIVE};
    private static final int[] PANELS = {ICON_LIST, ICON_CARS, ICON_GLASS};
    private static final int[] VIEWS = {ICON_IN, ICON_OUT, ICON_FIT};

    /** A command is drawn at this size, against {@link #BTN} for everything else. */
    private static final int BTN_CMD = 18;
    private static final int CMD_STEP = 22;

    /** The gap between the two groups on the right, tall enough for a rule across it. */
    private static final int GROUP_GAP = 7;

    /** The border a command carries while it is available: blue, not the neutral edge. */
    private static final int CMD_EDGE = 0xFF3E6EA8;

    private static final String[] ICON_KEYS = {
            "create_railway_engineering.atc.window.lead",
            "create_railway_engineering.atc.window.list",
            "create_railway_engineering.atc.window.route",
            "create_railway_engineering.atc.window.auto",
            "create_railway_engineering.atc.window.zoom.in",
            "create_railway_engineering.atc.window.zoom.out",
            "create_railway_engineering.atc.window.recentre",
            "create_railway_engineering.atc.window.glass",
            "create_railway_engineering.atc.window.consist"};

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
    private static final int GLASS_H = 116;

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
    private static final int CARS_NAME_RIGHT = 78;
    private static final int CARS_LOAD_RIGHT = 102;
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

    /** Whether the station list is laid over the picture. */
    private boolean listOpen;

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
     * opened with, and a rename has to show up immediately rather than at the next open. What the
     * server stored is the same string - the panel applies the same rule the server does - so the
     * two agree unless the write was refused, and a refusal is announced in chat.
     */
    private String trainShown = "";
    private EditBox trainField;
    private boolean editingTrain;

    /** The glass panel: open or not, its field, and the two settings the field does not carry. */
    private boolean glassOpen;

    /** Whether the train's car list is open over the picture. */
    private boolean carsOpen;
    private EditBox glassField;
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
        trainField = new EditBox(font, MARGIN, 11, 200, 12, Component.empty());
        trainField.setMaxLength(48);
        trainField.setValue(trainShown);
        trainField.setVisible(false);
        addRenderableWidget(trainField);

        glassScroll = menu.screenScroll();
        glassColor = menu.screenColor();
        glassField = new EditBox(font, MARGIN + 44, 0, GLASS_W - 52, 12, Component.empty());
        glassField.setMaxLength(120);
        glassField.setValue(menu.screenText());
        glassField.setVisible(false);
        addRenderableWidget(glassField);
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

        grid(graphics);
        track(graphics);
        route(graphics);
        marks(graphics);
        stations(graphics);
        train(graphics);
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
        double spanX = Math.max(16.0, plan.maxX() - plan.minX());
        double spanZ = Math.max(16.0, plan.maxZ() - plan.minZ());
        double fitX = (imageWidth - 2 * pad) / spanX;
        double fitZ = (imageHeight - 2 * pad - TOP_BAR - BOTTOM_BAR) / spanZ;
        float target = (float) (Math.min(fitX, fitZ) / base);
        zoom = Math.max(zoomMin(), Math.min(ZOOM_MAX, target));
        camX = (plan.minX() + plan.maxX()) / 2.0;
        camZ = (plan.minZ() + plan.maxZ()) / 2.0;
        follow = false;
        clampCamera();
        syncRadius();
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
     * What the marks mean, in one line each.
     *
     * <p>Colour alone is not a legend: green and amber are already the station and route colours, so
     * a reader looking at four hues needs the words beside them. The plate keeps the words legible
     * on the pale part of the picture without hiding much of it.
     */
    private void legend(GuiGraphics graphics) {
        if (menu.marks().isEmpty()) {
            return;
        }
        int x = MARGIN;
        int y = imageHeight - BOTTOM_BAR - 24;
        graphics.fill(x - 5, y - 5, x + LEGEND_WIDTH, y + 22, LEGEND_BACK);
        graphics.drawString(font, Component.translatable("create_railway_engineering.atc.legend.switch"),
                x, y, QUIET, false);
        int at = x + 26;
        at = chip(graphics, at, y, SWITCH_CLEAR,
                "create_railway_engineering.atc.legend.switch.clear");
        at = chip(graphics, at, y, SWITCH_FAULT,
                "create_railway_engineering.atc.legend.switch.fault");
        chip(graphics, at, y, SWITCH_DARK, "create_railway_engineering.atc.legend.switch.dark");

        int row = y + 11;
        graphics.drawString(font, Component.translatable("create_railway_engineering.atc.legend.section"),
                x, row, QUIET, false);
        int at2 = x + 26;
        at2 = chip(graphics, at2, row, SECTION_MINE,
                "create_railway_engineering.atc.legend.section.mine");
        at2 = chip(graphics, at2, row, SECTION_OTHER,
                "create_railway_engineering.atc.legend.section.other");
        // No entry for a free block: the picture draws nothing for one, and a legend entry for a
        // colour that is never on the map is a question a reader has to answer for nothing.
        chip(graphics, at2, row, SECTION_HELD,
                "create_railway_engineering.atc.legend.section.held");
    }

    /** Width of the legend plate; the wider of its two rows plus its own margin. */
    private static final int LEGEND_WIDTH = 222;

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
        int highest = TOP_BAR + 8 + COMMANDS.length * CMD_STEP + 2;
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
        int half = Math.max(2, Math.round(2f * zoom));
        for (int i = 0; i < list.size(); i++) {
            RouteMap.Station station = list.get(i);
            int x = Math.round(pxData(station.dx()));
            int y = Math.round(pyData(station.dz()));
            if (x < -half || x > imageWidth + half || y < -half || y > imageHeight + half) {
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
        }
    }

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
    /** Where the car list sits: down the left edge, under the buttons. */
    private int[] carsRect(int rows) {
        int width = 252;
        int height = 18 + Math.max(1, rows) * CARS_STEP + 4;
        height = Math.min(height, imageHeight - TOP_BAR - BOTTOM_BAR - 12);
        return new int[]{MARGIN, TOP_BAR + 8, width, height};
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
     * <p><b>The load column is a gauge, not a setting.</b> It is the stress the engine's own output
     * network is carrying, as a percentage of what its source can supply - the same ratio Create
     * turns red when a shaft is overstressed. An engine switched in at zero is the reading that
     * matters most: it is on the train, it is not switched out, and it is nonetheless not pulling,
     * which is either a locomotive being carried or a drive line that has come apart. Amber at
     * ninety per cent rather than at a hundred, because a gauge that only warns once it has already
     * failed is a decoration.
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
        caption(graphics, "create_railway_engineering.atc.consist.load", x + CARS_LOAD_RIGHT, y + 4);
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
            if (name.isEmpty()) {
                name = Component.translatable(
                        "create_railway_engineering.atc.consist.wagon").getString();
            }
            int colour = switch (kind) {
                case AtcConsistCache.LEAD -> ACCENT;
                case AtcConsistCache.HELPER_CUT -> QUIET;
                case AtcConsistCache.HELPER_DEAD -> QUIET;
                default -> TEXT;
            };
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
            // Only on engines that could be pulling: a wagon has no gauge to read, and a switched
            // out engine reads zero because it has been told so rather than because it is idle -
            // printing that zero beside the switch would be one number saying two things.
            if (kind == AtcConsistCache.LEAD || kind == AtcConsistCache.HELPER) {
                int load = state.load(i);
                String figure = Component.translatable(
                        "create_railway_engineering.atc.consist.percent", load).getString();
                graphics.drawString(font, figure, x + CARS_LOAD_RIGHT - font.width(figure),
                        rowY + 1, load <= 0 ? QUIET : load >= 90 ? ISOLATED : ACCENT, false);
            }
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

        // Row: what it says. The field is a widget and draws itself over this strip, so only the
        // label and the floor of the row are painted here.
        graphics.drawString(font, Component.translatable(
                "create_railway_engineering.atc.window.glass.text"), x + 8, y + 23, QUIET, false);

        // Row: how fast it moves. One control that walks the four steps plus "hold still", which is
        // fewer things to explain than a slider and cannot land between two speeds.
        int row = y + 41;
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
        int colourRow = y + 59;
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
                "create_railway_engineering.atc.window.glass.default"), x + 8, y + 82, 0xFF647A8C,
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

        // The field again, after the panel's own fill: the widget pass ran before this panel was
        // painted, so without this the box would be underneath it.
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
        glassField.setX(MARGIN + 44);
        glassField.setY(y + 23);
        glassField.setVisible(true);
        setFocused(glassField);
        glassField.setFocused(true);
    }

    private void closeGlass() {
        glassOpen = false;
        glassField.setVisible(false);
        glassField.setFocused(false);
        setFocused(null);
    }

    private void applyGlass() {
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
        int stepX = x + 44;
        if (over(mouseX, mouseY, stepX, y + 41, 84, 13)) {
            glassScroll = nextScroll(glassScroll);
            return true;
        }
        int colourRow = y + 59;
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
        // The bands were painted here until the name field arrived: super.render runs the widgets,
        // and a gradient over the top of a text box being typed into is a text box the player cannot
        // see. They now go on in renderBackground, which runs first.
        compass(graphics);
        title(graphics);
        legend(graphics);
        waysPanel(graphics, mouseX, mouseY);
        buttons(graphics, mouseX, mouseY);
        foot(graphics, mouseX, mouseY);
        if (listOpen) {
            list(graphics, mouseX, mouseY);
        }
        tooltip(graphics, mouseX, mouseY);
        // Last, and over everything: a panel that the map can draw across is a panel that cannot be
        // read. It also has to be able to close on a press anywhere else, which the click order
        // above gives it.
        // Before the glass panel: the glass is a modal strip and has to be able to sit over it.
        carsPanel(graphics, mouseX, mouseY);
        glassPanel(graphics, mouseX, mouseY, partialTick);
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
        if (editingTrain) {
            if (keyCode == GLFW.GLFW_KEY_ENTER || keyCode == GLFW.GLFW_KEY_KP_ENTER) {
                commitTrain();
                return true;
            }
            if (keyCode == GLFW.GLFW_KEY_ESCAPE) {
                closeTrainField();
                return true;
            }
        }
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
        return super.keyPressed(keyCode, scanCode, modifiers);
    }

    private void title(GuiGraphics graphics) {
        graphics.drawString(font, Component.translatable(
                "create_railway_engineering.atc.window.title"), MARGIN, 4, TEXT, true);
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
        // Right-aligned, one compass width in from the edge so the two never collide.
        int width = font.width(role);
        graphics.drawString(font, role, imageWidth - MARGIN - 22 - width, 4, ACCENT, true);

        // The second row is the train's own name, and it is also the control that changes it. The
        // strip of car numbers moved out of here when the name arrived: the strip is on the machine's
        // own glass two feet away, and a window that repeated it would be two places to read the same
        // thing - while the name had no place at all until it moved here from the console.
        if (editingTrain) {
            // The field draws itself over this row; anything painted here would sit under its text.
            return;
        }
        String name = titleText();
        int room = imageWidth - 2 * MARGIN - 40;
        if (font.width(name) > room) {
            name = font.plainSubstrByWidth(name, room - font.width("...")) + "...";
        }
        graphics.drawString(font, name, MARGIN, 13, QUIET, true);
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

    /** The box the title row's name occupies, for the click test. */
    private boolean titleClick(double mouseX, double mouseY) {
        if (editingTrain) {
            return false;
        }
        String name = titleText();
        int right = MARGIN + font.width(name) + 4;
        return mouseX >= MARGIN - 2 && mouseX <= right && mouseY >= 11 && mouseY <= 23;
    }

    private void openTrainField() {
        editingTrain = true;
        trainField.setX(MARGIN);
        trainField.setY(11);
        trainField.setValue(trainShown);
        trainField.setVisible(true);
        setFocused(trainField);
        trainField.setFocused(true);
    }

    private void commitTrain() {
        String kept = com.echorbit.railwayengineering.logic.NameRules.clean(trainField.getValue());
        trainShown = kept;
        AtcTrainNamePayload.sendToServer(menu.pos(), kept);
        closeTrainField();
    }

    private void closeTrainField() {
        editingTrain = false;
        trainField.setVisible(false);
        trainField.setFocused(false);
        setFocused(null);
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
     * <p>Three groups, drawn three ways. A command is the size a command is - twenty pixels, with a
     * blue border while it would do something and a dark one while it would not, so "there is nothing
     * to take" is visible without hovering. A panel button is smaller, and stays lit while its panel
     * is open, with a blue bar along its top: the one thing a row of identical squares cannot say is
     * which of them is currently showing something. A view button is drawn quiet until the pointer
     * reaches it, because framing the picture is never urgent.
     */
    private void buttons(GuiGraphics graphics, int mouseX, int mouseY) {
        for (int index = 0; index < ICON_KEYS.length; index++) {
            int size = size(index);
            int[] at = buttonPos(index);
            boolean hover = isOver(at[0], at[1], size, size, mouseX, mouseY);
            boolean lit = lit(index);
            boolean held = toggled(index);
            boolean command = command(index);
            int face;
            int outline;
            if (command) {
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
        // The rule between the two groups on the right: a gap without a line is a gap the eye reads
        // as uneven spacing rather than as a boundary.
        int[] last = buttonPos(PANELS[PANELS.length - 1]);
        int[] first = buttonPos(VIEWS[0]);
        int rule = (last[1] + size(PANELS[PANELS.length - 1]) + first[1]) / 2;
        graphics.fill(imageWidth - MARGIN - BTN + 2, rule, imageWidth - MARGIN - 2, rule + 1, EDGE);
    }

    /** Whether this button moves the train rather than the window. */
    private boolean command(int index) {
        for (int candidate : COMMANDS) {
            if (candidate == index) {
                return true;
            }
        }
        return false;
    }

    /** Whether a panel this button opens is open right now. */
    private boolean toggled(int index) {
        return switch (index) {
            case ICON_LIST -> listOpen;
            case ICON_CARS -> carsOpen;
            case ICON_GLASS -> glassOpen;
            default -> false;
        };
    }

    /** How large a button is drawn: commands carry more weight than the rest. */
    private int size(int index) {
        return command(index) ? BTN_CMD : BTN;
    }

    /** Whether a button does anything in the state the window is in. */
    private boolean lit(int index) {
        return switch (index) {
            case ICON_LEAD -> menu.status() == 0 && menu.role() != 1;
            case ICON_LIST -> true;
            case ICON_ROUTE -> !pickedName.isEmpty();
            // A run in progress can always be stopped; a run not in progress needs a plan and the
            // authority at this end, which is the same pair of answers starting it would need.
            case ICON_DRIVE -> menu.autoRunning() || (!menu.route().empty() && menu.role() == 1);
            case ICON_IN -> zoom < ZOOM_MAX - 0.001f;
            case ICON_OUT -> zoom > zoomMin() + 0.001f;
            default -> true;
        };
    }

    /**
     * Screen position of a button: commands down the left, window controls down the right.
     *
     * <p>Found by walking the three groups rather than by arithmetic on the index, because the index
     * says which button it is and the groups say where buttons of that kind stand - keeping both in
     * one sum is what previously put the panel buttons in the command column.
     */
    private int[] buttonPos(int index) {
        for (int i = 0; i < COMMANDS.length; i++) {
            if (COMMANDS[i] == index) {
                return new int[]{MARGIN, TOP_BAR + 8 + i * CMD_STEP};
            }
        }
        for (int i = 0; i < PANELS.length; i++) {
            if (PANELS[i] == index) {
                return new int[]{imageWidth - MARGIN - BTN, TOP_BAR + 8 + i * BTN_STEP};
            }
        }
        for (int i = 0; i < VIEWS.length; i++) {
            if (VIEWS[i] == index) {
                return new int[]{imageWidth - MARGIN - BTN,
                        TOP_BAR + 8 + PANELS.length * BTN_STEP + GROUP_GAP + i * BTN_STEP};
            }
        }
        return new int[]{MARGIN, TOP_BAR + 8};
    }

    /** The list's frame: against the right-hand buttons, and never wider than the display allows. */
    private int[] listRect() {
        int width = Math.min(150, Math.max(96, imageWidth / 4));
        int height = Math.max(48, Math.min(320, imageHeight - TOP_BAR - BOTTOM_BAR - 14));
        int x = Math.max(MARGIN, imageWidth - MARGIN - BTN - 8 - width);
        return new int[]{x, TOP_BAR + 8, width, height};
    }

    /** A glyph eight pixels across, drawn from fills so it needs no font support. */
    private void icon(GuiGraphics graphics, int cx, int cy, int index, int colour) {
        switch (index) {
            case ICON_LEAD -> {
                for (int i = 0; i < 7; i++) {
                    graphics.fill(cx - 3 + i, cy - 4 + i, cx - 2 + i, cy + 5 - i, colour);
                }
            }
            case ICON_LIST -> {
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
            case ICON_DRIVE -> {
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
            default -> {
            }
        }
    }

    private void tooltip(GuiGraphics graphics, int mouseX, int mouseY) {
        for (int index = 0; index < ICON_KEYS.length; index++) {
            int[] at = buttonPos(index);
            if (isOver(at[0], at[1], size(index), size(index), mouseX, mouseY)) {
                Component line = Component.translatable(ICON_KEYS[index]);
                if (index == ICON_DRIVE) {
                    // The ceiling lives on this button because that is where the automatic side is
                    // turned on and off: a control for how fast it may run belongs one press away
                    // from the switch that starts it, not in a panel of display settings.
                    line = line.copy().append("\n")
                            .append(Component.translatable(
                                    "create_railway_engineering.atc.cruise", menu.cruiseKmh()))
                            .append("\n")
                            .append(Component.translatable(
                                            "create_railway_engineering.atc.cruise.hint")
                                    .withStyle(net.minecraft.ChatFormatting.DARK_GRAY));
                }
                graphics.renderTooltip(font, line, mouseX, mouseY);
                return;
            }
        }
    }

    private void foot(GuiGraphics graphics, int mouseX, int mouseY) {
        int foot = imageHeight - BOTTOM_BAR + 4;
        double speed = menu.speedMps();
        String where = Component.translatable("create_railway_engineering.atc.window.position",
                menu.trainX(), menu.trainZ()).getString();
        String moving = Double.isNaN(speed)
                ? Component.translatable("create_railway_engineering.atc.window.stopped").getString()
                : Component.translatable("create_railway_engineering.atc.window.speed",
                        String.format(java.util.Locale.ROOT, "%.1f", Math.abs(speed) * 3.6))
                .getString();
        graphics.drawString(font, where, MARGIN, foot, QUIET, true);
        graphics.drawString(font, moving, MARGIN + 96, foot, QUIET, true);
        cursorLine(graphics, foot, mouseX, mouseY);

        // Three rows, not four.
        //
        // <p>The row that held the selection has gone: a picked station is part of the answer to
        // "where is this going", so it now rides on the plan's own line - and the line that is freed
        // is what the alternatives to that plan are listed on. Four lines of prose and no room for a
        // choice was the wrong way round.
        planLine(graphics, foot + 11);
        autoLine(graphics, foot + 22);

        // The scale: how many blocks lie across the display, which is what a pixel is worth read
        // the other way round. Reported at the width, because that is the long side of the view.
        String scale = Component.translatable("create_railway_engineering.atc.window.scale",
                Math.round(imageWidth / pxPerBlock() / 8) * 8).getString();
        graphics.drawString(font, scale, imageWidth - MARGIN - font.width(scale), foot + 22,
                QUIET, true);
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
        // Cut short of the right corner: the scale is printed there, and two figures overlapping in
        // the last row is worse than a truncated sentence.
        String line = keepNote(text);
        int room = imageWidth - 2 * MARGIN - 64;
        if (font.width(line) > room) {
            line = font.plainSubstrByWidth(line, room - font.width("...")) + "...";
        }
        graphics.drawString(font, line, MARGIN, y, colour, true);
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
                    menu.goal(), Math.round(plan.length()), plan.edges(), plan.turns()).getString();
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
        int room = imageWidth - 2 * MARGIN;
        if (font.width(text) > room) {
            text = font.plainSubstrByWidth(text, room - font.width("...")) + "...";
        }
        graphics.drawString(font, text, MARGIN, y, colour, true);
    }
    /**
     * What the pointer is over, at the right end of the first row.
     *
     * <p>The footer used to spend a whole row on this, which left the window with four lines of text
     * and no room to say what else the plan could have been. The readout is a footnote about the
     * pointer, not a statement about the train, so it belongs on the row that says where things are
     * rather than under the plan the reader is actually reading.
     */
    private void cursorLine(GuiGraphics graphics, int y, int mouseX, int mouseY) {
        if (!pickedName.isEmpty() || overChrome(mouseX, mouseY)) {
            return;
        }
        String text = Component.translatable("create_railway_engineering.atc.window.cursor",
                (int) Math.floor(worldX(mouseX)), (int) Math.floor(worldZ(mouseY))).getString();
        int room = imageWidth - 2 * MARGIN;
        if (font.width(text) < room - 150) {
            graphics.drawString(font, text, imageWidth - MARGIN - font.width(text), y, QUIET, true);
        }
    }

    /**
     * The station list: every named station on the level, nearest first.
     *
     * <p><b>The network, not the picture.</b> A list of what is inside the captured radius would
     * only ever offer destinations the reader can already see, which is the one case a map does not
     * need a list for. The distance on each row is measured from the train and not from the map's
     * origin, because the question a row answers is "how far is that from me".
     */
    private void list(GuiGraphics graphics, int mouseX, int mouseY) {
        int[] rect = listRect();
        int x = rect[0];
        int y = rect[1];
        int width = rect[2];
        int height = rect[3];
        graphics.fill(x - 1, y - 1, x + width + 1, y + height + 1, OUTLINE);
        graphics.fill(x, y, x + width, y + height, CHROME_HOVER);
        graphics.fill(x, y, x + width, y + 13, FACE_LIGHT);

        String heading = Component.translatable(
                "create_railway_engineering.atc.window.stations").getString();
        graphics.drawString(font, heading, x + 4, y + 3, TEXT, false);
        int closeX = x + width - 10;
        graphics.drawString(font, "x", closeX, y + 3, QUIET, false);

        List<RouteFinder.Place> places = menu.places();
        int rows = (height - 18) / LIST_STEP;
        if (places.isEmpty()) {
            graphics.drawString(font, Component.translatable(
                            "create_railway_engineering.atc.window.noStations"),
                    x + 4, y + 18, QUIET, false);
            return;
        }
        for (int i = 0; i < places.size() && i < rows; i++) {
            RouteFinder.Place place = places.get(i);
            int rowY = y + 17 + i * LIST_STEP;
            boolean selected = place.name().equals(pickedName);
            boolean over = isOver(x, rowY - 1, width, LIST_STEP, mouseX, mouseY);
            if (over || selected) {
                graphics.fill(x, rowY - 1, x + width, rowY + LIST_STEP - 1,
                        selected ? EDGE : FACE);
            }
            graphics.fill(x + 3, rowY + 3, x + 7, rowY + 7, STATION_OWN);
            double distance = Math.hypot(place.x() - menu.trainX(), place.z() - menu.trainZ());
            String away = String.valueOf(Math.round(distance));
            int awayWidth = font.width(away);
            String name = font.plainSubstrByWidth(place.name(), width - 16 - awayWidth - 3);
            graphics.drawString(font, name, x + 9, rowY, selected ? TEXT : QUIET, false);
            graphics.drawString(font, away, x + width - 4 - awayWidth, rowY,
                    selected ? TEXT : 0xFF647A8C, false);
        }
    }

    @Override
    public boolean mouseClicked(double mouseX, double mouseY, int button) {
        if (button == 0 && glassClick(mouseX, mouseY)) {
            return true;
        }
        if (button == 0 && titleClick(mouseX, mouseY)) {
            openTrainField();
            return true;
        }
        if (button == 1) {
            // Right on the route button: forget the plan. Clearing and never having planned are one
            // state, so this costs no extra control on the panel.
            int[] at = buttonPos(ICON_ROUTE);
            if (isOver(at[0], at[1], size(ICON_ROUTE), size(ICON_ROUTE), mouseX, mouseY)) {
                AtcPlanPayload.sendToServer(menu.pos(), "");
                return true;
            }
            // Right on the drive button: the ceiling the automatic side may run at. Same reasoning -
            // one button, two depths - and the value is printed beside the run state, so the reader
            // can see what the gesture did without opening anything.
            int[] drive = buttonPos(ICON_DRIVE);
            if (isOver(drive[0], drive[1], size(ICON_DRIVE), size(ICON_DRIVE), mouseX, mouseY)) {
                AtcCommandPayload.sendToServer(menu.pos(), AtcCommandPayload.CYCLE_CRUISE);
                return true;
            }
        }
        if (button == 0) {
            for (int index = 0; index < ICON_KEYS.length; index++) {
                int[] at = buttonPos(index);
                if (isOver(at[0], at[1], size(index), size(index), mouseX, mouseY)) {
                    // An unlit button does nothing: a press on "plan" with nothing selected must not
                    // be the same gesture as the clear that an empty name means.
                    if (lit(index)) {
                        press(index);
                    }
                    return true;
                }
            }
            if (listOpen && listClick(mouseX, mouseY)) {
                return true;
            }
            if (carsOpen && carsClick(mouseX, mouseY)) {
                return true;
            }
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
            case ICON_LIST -> listOpen = !listOpen;
            case ICON_CARS -> carsOpen = !carsOpen;
            case ICON_ROUTE -> AtcPlanPayload.sendToServer(menu.pos(), pickedName);
            case ICON_DRIVE -> AtcCommandPayload.sendToServer(menu.pos(),
                    AtcCommandPayload.TOGGLE_AUTO);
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

    /** Whether a click landed on the list; picks a row, or closes it. */
    private boolean listClick(double mouseX, double mouseY) {
        int[] rect = listRect();
        int x = rect[0];
        int y = rect[1];
        int width = rect[2];
        int height = rect[3];
        if (!isOver(x, y, width, height, mouseX, mouseY)) {
            return false;
        }
        if (isOver(x + width - 12, y, 12, 13, mouseX, mouseY)) {
            listOpen = false;
            return true;
        }
        int rows = (height - 18) / LIST_STEP;
        List<RouteFinder.Place> places = menu.places();
        for (int i = 0; i < places.size() && i < rows; i++) {
            int rowY = y + 17 + i * LIST_STEP;
            if (isOver(x, rowY - 1, width, LIST_STEP, mouseX, mouseY)) {
                String name = places.get(i).name();
                pickedName = pickedName.equals(name) ? "" : name;
                return true;
            }
        }
        return true;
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
        if (listOpen) {
            int[] rect = listRect();
            if (isOver(rect[0], rect[1], rect[2], rect[3], mouseX, mouseY)) {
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
