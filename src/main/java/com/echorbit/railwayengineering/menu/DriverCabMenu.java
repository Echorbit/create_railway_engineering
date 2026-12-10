package com.echorbit.railwayengineering.menu;

import com.echorbit.railwayengineering.blockentity.DriverCabBlockEntity;
import com.echorbit.railwayengineering.logic.CabControl;
import com.echorbit.railwayengineering.logic.CabPanel;
import com.echorbit.railwayengineering.logic.DriveControls;
import com.echorbit.railwayengineering.logic.NameRules;
import com.echorbit.railwayengineering.network.CabCommandPayload;
import com.echorbit.railwayengineering.network.CabControlPayload;
import com.echorbit.railwayengineering.network.DriverCabStatePayload;
import com.echorbit.railwayengineering.registry.ModMenus;
import net.minecraft.core.BlockPos;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.world.Container;
import net.minecraft.world.SimpleContainer;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import com.echorbit.railwayengineering.network.CabSwitchKeyPayload;
import net.neoforged.neoforge.network.PacketDistributor;
import net.minecraft.world.inventory.Slot;
import net.minecraft.world.inventory.AbstractContainerMenu;

/**
 * The console's settings panel: the throttle's mode and rating, the brake, what the six switches are
 * wired to, who the key answers to, and the authority rows.
 *
 * <p><b>One panel for the whole console, not one per control.</b> Dashpanels gives every switch its
 * own settings screen, which is right for a panel made of arbitrary widgets and wrong here: these
 * are six caps on one machine and their functions are chosen together, against the same panel and the
 * same key. So the block has one screen, and the controls themselves are worked on the model.
 *
 * <p><b>No inventory.</b> This is not a container and nothing is put into it. A cab is opened while
 * the player is at the desk, not while sorting items.
 *
 * <p><b>The panel holds no block entity on the client, on purpose.</b> A console on a car lives in a
 * Sable sub-level: its coordinates are local to that car, so the client cannot look it up by position.
 * The state therefore travels in the open packet, and every change goes back to the server, which is
 * the only side that owns it.
 */
public class DriverCabMenu extends AbstractContainerMenu {

    /**
     * 208 rather than vanilla's 176.
     *
     * <p>A CJK glyph is nine pixels wide against six for Latin, so the captions, the six switch
     * labels and the two readouts on one row need roughly a fifth more width than an English panel
     * of the same structure. 176 makes them touch; 208 leaves the gutters the rows are laid out for.
     */
    public static final int WIDTH = 208;
    public static final int HEIGHT = 240;

    /** Panel inset: no text is drawn nearer the edge than this. */
    public static final int MARGIN = 12;

    /** The identity row: locomotive number on the left, train number on the right. */
    public static final int ROW_IDENTITY_Y = 19;
    /** Who answers to whom: the consist line, and the take-over action on its right. */
    public static final int ROW_ROLE_Y = 31;
    /** Which end holds the key, and the change-ends action on its right. */
    public static final int ROW_END_Y = 43;

    /** The throttle section: its heading carries the mode action. */
    public static final int ROW_THROTTLE_Y = 59;
    /** The rating caption, with the value plate on its right. */
    public static final int ROW_MAX_Y = 71;
    /** The rating slider. */
    public static final int SLIDER_X = 12;
    public static final int SLIDER_Y = 85;
    public static final int SLIDER_W = 184;
    public static final int SLIDER_H = 12;

    /** The brake section. */
    public static final int ROW_BRAKE_Y = 107;

    /** The switch section: two columns of three, each cell a function cycle. */
    public static final int ROW_SWITCH_Y = 123;
    public static final int SWITCH_ROW_Y = 134;
    public static final int SWITCH_ROW_PITCH = 14;
    public static final int SWITCH_CELL_W = 89;
    public static final int SWITCH_CELL_H = 13;

    /** The key section: authentication, and the register/forget action. */
    public static final int ROW_KEY_Y = 183;
    public static final int ROW_KEY_NAME_Y = 195;

    /** Readouts. */
    public static final int ROW_SPEED_Y = 212;
    public static final int ROW_STATE_Y = 224;

    /**
     * Horizontal rules between sections.
     *
     * <p>Without them the panel reads as eleven lines of equal weight, and the two things a driver
     * must never confuse - the throttle rating and the brake - sit one under the other with nothing
     * between them but white space.
     */
    public static final int[] RULES = {55, 103, 119, 179, 208};

    /** Ticks between speed pushes while nothing else on the panel changed. */
    private static final int ACTUAL_PERIOD = 4;

    private final BlockPos pos;
    /** Server side only; the client never has one. */
    private final DriverCabBlockEntity serverCab;
    /** Server side only: the one player whose panel is this menu. */
    private final net.minecraft.server.level.ServerPlayer owner;

    // ---- client mirror
    private float clientPower;
    private float clientBrake;
    private int clientReverser;
    private boolean clientStepped;
    private float clientMax = (float) DriveControls.DEFAULT_MAX_MPS;
    /** Whether the rating follows the driveline; the button on the rating row shows this. */
    private boolean clientMaxAuto = true;
    /** What the driveline can reach, so the panel can offer it even while the plate is manual. */
    private float clientRated = (float) DriveControls.DEFAULT_MAX_MPS;
    private int clientSwitchOn;
    /** One bit per cap: whether it ignores the link range. */
    private int clientFar;
    private boolean clientAuth;
    private String clientKeyName = "";
    private boolean clientPermitted = true;
    private boolean clientHeld;
    private float clientActual = Float.NaN;
    private String[] clientSwitchNames = new String[CabPanel.CAPS];
    /**
     * Which engine key is down, as the panel last heard.
     *
     * <p>The engine group is not a cap: its three keys are one control at three levels, so the bit
     * mask of "on" switches cannot say which of them is latched. It is one number, and it arrives on
     * the same state packet as everything else.
     */
    private int clientEngineKey = CabPanel.ENGINE_STOP;

    /**
     * Whether the desk this panel belongs to carries the diesel's three keys.
     *
     * <p>Six caps or seven: the plain console has no engine group, so its last page, its name well
     * and its frequency pair do not exist. The flag rides along with the panel's state because the
     * client is drawing whatever block it stands at, and both consoles share one block entity type
     * and one menu.
     */
    private boolean clientEngineKeys = true;

    /** How many caps this panel has, on whichever side is reading. */
    public int caps() {
        if (serverCab != null) {
            return serverCab.caps();
        }
        return CabPanel.caps(clientEngineKeys);
    }

    /** Whether this desk carries the diesel keys, on whichever side is reading. */
    public boolean engineKeys() {
        if (serverCab != null) {
            return serverCab.hasEngineKeys();
        }
        return clientEngineKeys;
    }

    /**
     * Which cap's settings page this panel is showing, or -1 for the main page.
     *
     * <p>Per panel, not per console: two players at the same desk are looking at different pages,
     * and the block has no business remembering which one. It is still held on both sides, because
     * the two frequency slots in the menu write through to whichever cap this says.
     */
    private int openCap = -1;

    /**
     * Client side mirror of the open cap's two addresses.
     *
     * <p><b>Not slots, and not a container.</b> A slot holds items: whatever is put in comes out of
     * the player's inventory and comes back when it is taken out. An address is not held, it is
     * copied - the player holds a brass ingot up to the console and says "this is the frequency",
     * and the ingot stays in his hand. Two mirrors of the console's own pair are all the page needs
     * to draw, and nothing here can take an item away from anyone.
     */
    private ItemStack keyA = ItemStack.EMPTY;
    private ItemStack keyB = ItemStack.EMPTY;
    private int viewCap = -2;

    private String clientCab = "";
    private String clientTrain = "";
    private String clientLocomotive = "";
    private boolean clientLead = true;
    private String clientLeadNumber = "";
    private int clientConsistSize = 1;
    private int clientEnd = 1;
    private int clientEndCount = 1;
    private boolean clientActiveEnd = true;

    // ---- last pushed, so a steady console is not re-sent every tick
    private float sentPower;
    private float sentBrake;
    private int sentReverser;
    private boolean sentStepped;
    private float sentMax;
    private int sentSwitchOn;
    private int sentSwitchFar;
    private boolean sentAuth;
    private String sentKeyName = "";
    private boolean sentPermitted = true;
    private boolean sentHeld;
    private float sentActual = Float.NaN;
    private String sentSwitchNames = "\u0000\u0000\u0000\u0000\u0000\u0000\u0000\u0000\u0000\u0000\u0000";
    private String sentCab = "";
    private String sentTrain = "";
    private boolean sentLead = true;
    private String sentLeadNumber = "";
    private int sentConsistSize = 1;
    private int sentEnd = 1;
    private int sentEndCount = 1;
    private boolean sentActiveEnd = true;
    private boolean sentMaxAuto = true;
    /** Which engine key was down when the panel was last pushed. */
    private int sentEngineKey = CabPanel.ENGINE_STOP;
    private int syncTicks;

    public DriverCabMenu(int id, Inventory inventory, BlockPos pos, DriverCabBlockEntity cab, Player player) {
        super(ModMenus.DRIVER_CAB.get(), id);
        this.pos = pos;
        this.serverCab = cab;
        this.owner = player instanceof net.minecraft.server.level.ServerPlayer server ? server : null;
        // Empty, not null: the panel can be drawn before the first state packet arrives, and a null
        // name would be a crash in Component.literal rather than an empty cell.
        java.util.Arrays.fill(this.clientSwitchNames, "");
        if (cab != null) {
            this.clientPower = (float) cab.power();
            this.clientBrake = (float) cab.brake();
            this.clientReverser = cab.reverser();
            this.clientStepped = cab.stepped();
            this.clientMax = (float) cab.maxMps();
            this.clientMaxAuto = cab.maxAuto();
            this.clientRated = (float) cab.ratedMaxMps();
            this.clientSwitchOn = packOn(cab);
            this.clientFar = packFar(cab);
            this.clientAuth = cab.authEnabled();
            this.clientKeyName = cab.keyOwnerName();
            this.clientPermitted = cab.permitted(player);
            this.clientHeld = cab.isHeld();
            // NaN, not zero: a console with no gearbox has no speed reading at all.
            this.clientActual = (float) cab.actualMps();
            for (int i = 0; i < clientSwitchNames.length; i++) {
                this.clientSwitchNames[i] = cab.switchName(i);
            }
            this.clientCab = cab.displayName();
            this.clientTrain = cab.displayTrainName();
            this.clientLocomotive = cab.cabNumber();
            this.clientLead = cab.shownLead();
            this.clientLeadNumber = cab.shownLeadNumber();
            this.clientConsistSize = cab.shownConsistSize();
            this.clientEnd = cab.endIndex();
            this.clientEndCount = cab.endCount();
            this.clientActiveEnd = cab.isActiveEnd();
        }
        captureSent();
        // Panel-relative positions, the same two the page draws its frames at. The +1 centres a
        // 16-pixel item inside the 18-pixel well.
        this.wellA = addSlot(new WellSlot(0, SWITCH_SLOT_X + 1, SWITCH_WELL_Y + 1));
        this.wellB = addSlot(new WellSlot(1, SWITCH_SLOT_X + SWITCH_SLOT_STEP + 1, SWITCH_WELL_Y + 1));
    }

    /** Where the switch page draws its two address wells, panel-relative. */
    public static final int SWITCH_SLOT_X = 12;
    public static final int SWITCH_SLOT_Y = 138;
    public static final int SWITCH_SLOT_STEP = 22;
    /** The wells sit under the "红石频率" caption, 16 pixels inside an 18-pixel frame. */
    public static final int SWITCH_WELL_Y = 108;

    /**
     * A well, as a slot the game can see.
     *
     * <p><b>Why there are slots after all.</b> An address is still a likeness - stamped from what the
     * player holds, never taken from him - so this slot cannot be filled or emptied by clicking: it
     * has no container of its own and answers every read from the console. It exists because AFN's
     * frequency boards are edited in place: hovering a board in a slot and pressing Space opens the
     * board's own editor, and that lookup goes through {@code getSlotUnderMouse()}, which knows only
     * slots. Without one the boards in these wells were inert, which is exactly what a player
     * reported.
     */
    private final class WellSlot extends Slot {
        private final int which;

        WellSlot(int which, int x, int y) {
            super(WELLS, which, x, y);
            this.which = which;
        }

        @Override
        public ItemStack getItem() {
            // A copy: AFN's editor may write into the stack it is handed, and the console's own
            // copy must only change through the server.
            return wellStack(which).copy();
        }

        @Override
        public boolean hasItem() {
            return !wellStack(which).isEmpty();
        }

        /** Only while a cap's page is open; a closed page must not be clickable or drawn. */
        @Override
        public boolean isActive() {
            return openCap >= 0;
        }

        @Override
        public boolean mayPlace(ItemStack stack) {
            return false;
        }

        @Override
        public boolean mayPickup(Player player) {
            return false;
        }

        @Override
        public void set(ItemStack stack) {
            // Writes arrive through the board editor (afnSetBoard) or a stamp, never through a click.
        }

        @Override
        public void setChanged() {
        }
    }

    /** Backing for the two well slots; it holds nothing, every read goes to the console. */
    private static final Container WELLS = new SimpleContainer(2);

    private final Slot wellA;
    private final Slot wellB;

    /**
     * Six names as one string, separated by a NUL.
     *
     * <p>A NUL cannot appear in a cleaned name (it is not a letter, a digit, or one of the four
     * allowed marks), so the separator is unambiguous without escaping. The alternative - six more
     * fields in an already twenty-two-field packet - would be six more places to get the order
     * wrong against the block's open packet.
     */
    private static String packNames(String[] names) {
        return String.join("\u0000", names);
    }

    /**
     * The twelve labels of the switch row: six names, then six AFN channels.
     *
     * <p>One string rather than twelve fields, for the reason the names were packed in the first
     * place: this payload is hand-written on both sides, every added field is another place for the
     * order to disagree, and a NUL cannot occur in a cleaned name or channel. The two halves share
     * the separator and are split by position.
     */
    private static final int LABELS = CabPanel.SWITCHES * 2;

    private static String[] unpackNames(String packed) {
        String[] out = new String[LABELS];
        int start = 0;
        for (int i = 0; i < out.length; i++) {
            int end = packed.indexOf('\u0000', start);
            out[i] = end < 0 ? packed.substring(start) : packed.substring(start, end);
            if (end < 0) {
                for (int rest = i + 1; rest < out.length; rest++) {
                    out[rest] = "";
                }
                return out;
            }
            start = end + 1;
        }
        return out;
    }

    private static int packOn(DriverCabBlockEntity cab) {
        int mask = 0;
        for (int i = 0; i < CabPanel.SWITCHES; i++) {
            if (cab.switchOn(i)) {
                mask |= 1 << i;
            }
        }
        return mask;
    }

    /** One bit per cap, engine group included: which of them reach past the link range. */
    private static int packFar(DriverCabBlockEntity cab) {
        int mask = 0;
        for (int i = 0; i < cab.caps(); i++) {
            if (cab.switchFar(i)) {
                mask |= 1 << i;
            }
        }
        return mask;
    }

    /**
     * Rebuild on the client from the open packet.
     *
     * <p>Reads exactly the values {@code DriverCabBlock.openPanel} writes, in that order. A missing
     * write on the other side does not fail loudly - the next read silently consumes the following
     * byte - so the two lists are kept in step by hand.
     */
    public static DriverCabMenu fromNetwork(int id, Inventory inventory, RegistryFriendlyByteBuf buf) {
        BlockPos pos = buf.readBlockPos();
        float power = buf.readFloat();
        float brake = buf.readFloat();
        int reverser = buf.readVarInt();
        boolean stepped = buf.readBoolean();
        float max = buf.readFloat();
        boolean maxAuto = buf.readBoolean();
        float rated = buf.readFloat();
        int mask = 0;
        for (int i = 0; i < CabPanel.SWITCHES; i++) {
            if (buf.readBoolean()) {
                mask |= 1 << i;
            }
        }
        boolean auth = buf.readBoolean();
        String keyName = buf.readUtf();
        boolean permitted = buf.readBoolean();
        boolean held = buf.readBoolean();
        float actual = buf.readFloat();
        String cab = buf.readUtf();
        String train = buf.readUtf();
        boolean lead = buf.readBoolean();
        String leadNumber = buf.readUtf();
        int consistSize = buf.readVarInt();
        int end = buf.readVarInt();
        int endCount = buf.readVarInt();
        boolean activeEnd = buf.readBoolean();
        int engineKey = buf.readVarInt();
        String engineName = buf.readUtf();
        boolean engineKeys = buf.readBoolean();

        DriverCabMenu menu = CabMenus.create(id, inventory, pos, null, inventory.player);
        menu.clientPower = power;
        menu.clientBrake = brake;
        menu.clientReverser = Integer.compare(reverser, 0);
        menu.clientStepped = stepped;
        menu.clientMax = max;
        menu.clientMaxAuto = maxAuto;
        menu.clientRated = rated;
        menu.clientSwitchOn = mask;
        menu.clientAuth = auth;
        menu.clientKeyName = keyName;
        menu.clientPermitted = permitted;
        menu.clientHeld = held;
        menu.clientActual = actual;
        menu.clientCab = cab;
        menu.clientTrain = train;
        menu.clientLead = lead;
        menu.clientLeadNumber = leadNumber;
        menu.clientConsistSize = consistSize;
        menu.clientEnd = end;
        menu.clientEndCount = endCount;
        menu.clientActiveEnd = activeEnd;
        menu.clientEngineKey = engineKey;
        menu.clientSwitchNames[CabPanel.ENGINE_CAP] = engineName;
        menu.clientEngineKeys = engineKeys;
        menu.captureSent();
        return menu;
    }

    private void captureSent() {
        sentPower = clientPower;
        sentBrake = clientBrake;
        sentReverser = clientReverser;
        sentStepped = clientStepped;
        sentMax = clientMax;
        sentSwitchOn = clientSwitchOn;
        sentSwitchFar = clientFar;
        sentAuth = clientAuth;
        sentKeyName = clientKeyName;
        sentPermitted = clientPermitted;
        sentHeld = clientHeld;
        sentActual = clientActual;
        sentCab = clientCab;
        sentTrain = clientTrain;
        sentLead = clientLead;
        sentLeadNumber = clientLeadNumber;
        sentConsistSize = clientConsistSize;
        sentEnd = clientEnd;
        sentEndCount = clientEndCount;
        sentActiveEnd = clientActiveEnd;
        sentMaxAuto = clientMaxAuto;
    }

    public BlockPos pos() {
        return pos;
    }

    // ---------------------------------------------------------------- reading

    public float power() {
        return serverCab != null ? (float) serverCab.power() : clientPower;
    }

    public float brake() {
        return serverCab != null ? (float) serverCab.brake() : clientBrake;
    }

    public int reverser() {
        return serverCab != null ? serverCab.reverser() : clientReverser;
    }

    public boolean stepped() {
        return serverCab != null ? serverCab.stepped() : clientStepped;
    }

    public float maxMps() {
        return serverCab != null ? (float) serverCab.maxMps() : clientMax;
    }

    /** Whether the rating on the plate is computed from the driveline. */
    public boolean maxAuto() {
        return serverCab != null ? serverCab.maxAuto() : clientMaxAuto;
    }

    /** What the driveline can reach, metres per second. */
    public float ratedMps() {
        return serverCab != null ? (float) serverCab.ratedMaxMps() : clientRated;
    }

    public boolean switchOn(int index) {
        int mask = serverCab != null ? packOn(serverCab) : clientSwitchOn;
        return (mask & (1 << index)) != 0;
    }

    /**
     * Which engine key is down: 0 run, 1 idle, 2 stop.
     *
     * <p>Not a bit mask and not a cap's on/off: the three keys are one control at three strengths,
     * so the panel asks one question and gets one answer.
     */
    public int engineKey() {
        return serverCab != null ? serverCab.engineKey() : clientEngineKey;
    }

    /** Client side: press one engine key. The console decides whether the press is accepted. */
    public void requestEngineKey(int key) {
        clientEngineKey = key;
        CabControlPayload.sendToServer(pos, CabControl.ENGINE_KEY, key, 0f);
    }

    /**
     * Whether one cap carries a frequency at all, and so has a distance to talk about.
     *
     * <p>On the client the two items live in the menu's slots - that is where the server pushes them
     * - so the question is asked of the open cap's container rather than of the console.
     */
    public boolean switchWired(int index) {
        if (index < 0 || index >= caps()) {
            return false;
        }
        if (serverCab != null) {
            return serverCab.switchWired(index);
        }
        return index == openCap && (!keyA.isEmpty() || !keyB.isEmpty());
    }

    /**
     * The open cap's address {@code slot}: the console's copy on the server, the pushed mirror on the
     * client.
     */
    private ItemStack wellStack(int slot) {
        if (serverCab != null && openCap >= 0) {
            return serverCab.switchFrequency(openCap, slot < 1 ? 0 : 1);
        }
        return slot == 0 ? keyA : keyB;
    }

    // ------------------------------------------------------------ board-editor hooks

    /**
     * AFN asks these four questions when a player presses Space over a slot holding a frequency
     * board: which group of slots is this one part of, what is in that group, may this player edit
     * it, and write the edited board back.
     *
     * <p>They live here in menu-neutral form and are wired to AFN's {@code MenuBoardHost} by
     * {@code compat.afn.AfnCabMenu}, because a menu that implemented that interface directly would
     * fail to load on a pack without AFN - and this panel must work with only Create installed.
     */
    protected boolean isWellSlot(int slot) {
        return slot >= 0 && slot < slots.size() && (slots.get(slot) == wellA || slots.get(slot) == wellB);
    }

    /** Which of the two wells a menu slot is: 0 or 1. */
    protected int wellIndex(int slot) {
        return slots.get(slot) == wellA ? 0 : 1;
    }

    /** The pair the editor is allowed to page through: both addresses of the open cap. */
    protected java.util.List<ItemStack> wellPair() {
        return java.util.List.of(wellStack(0), wellStack(1));
    }

    /** The cap whose page is open, which is the group the wells belong to; -1 when none is. */
    protected int boardGroup() {
        return openCap;
    }

    protected boolean canEditWell(int slot, Player player) {
        if (!isWellSlot(slot) || openCap < 0) {
            return false;
        }
        boolean allowed = serverCab != null ? serverCab.permitted(player) : clientPermitted;
        return allowed && !wellStack(wellIndex(slot)).isEmpty();
    }

    /**
     * Write an edited board back into one well.
     *
     * <p>The editor is the only thing that may change a board in place: it hands back the stack it
     * edited, and the console keeps a copy - the player's own board is untouched, exactly as when he
     * stamps an address. An empty stack clears the address.
     */
    protected boolean setWell(int slot, ItemStack stack, Player player) {
        if (!isWellSlot(slot)) {
            return false;
        }
        boolean allowed = serverCab != null ? serverCab.permitted(player) : clientPermitted;
        // **Never answer false for a well.** AFN treats a rejected write as an invariant break and
        // throws, which on the server is a crashed village rather than a refused edit. A stale panel
        // (no console, page closed, permission withdrawn mid-session) simply writes nothing; the
        // next state push puts the truth back on the screen.
        if (!allowed || serverCab == null || owner == null || openCap < 0) {
            return true;
        }
        serverCab.setSwitchFrequency(openCap, wellIndex(slot), stack, player);
        PacketDistributor.sendToPlayer(owner, new CabSwitchKeyPayload(pos, openCap,
                serverCab.switchFrequency(openCap, 0), serverCab.switchFrequency(openCap, 1)));
        return true;
    }

    /** Client side: the two addresses the console just stamped onto the open cap. */
    public void applyKeys(int cap, ItemStack first, ItemStack second) {
        if (cap != openCap) {
            return;
        }
        keyA = first == null ? ItemStack.EMPTY : first;
        keyB = second == null ? ItemStack.EMPTY : second;
    }

    /** Whether one cap reaches past the link range. */
    public boolean switchFar(int index) {
        int mask = serverCab != null ? packFar(serverCab) : clientFar;
        return (mask & (1 << index)) != 0;
    }

    /** Client side: ask the console to take one cap off, or put it back on, the link range. */
    public void requestSwitchFar(int index, boolean far) {
        if (index < 0 || index >= caps()) {
            return;
        }
        clientFar = far ? clientFar | (1 << index) : clientFar & ~(1 << index);
        CabControlPayload.sendToServer(pos, CabControl.SWITCH_RANGE, index, far ? 1f : 0f);
    }

    /**
     * The player's name for a switch, or empty.
     *
     * <p>Empty means "unnamed", and the panel falls back to the function name - which is what a
     * switch that has just been wired up should read as. The distinction is kept rather than being
     * filled in with the function, because a player who renames a switch to "headlight" and then
     * rewires it to the horn would otherwise be told it is still a headlight.
     */
    public String switchName(int index) {
        if (serverCab != null) {
            return serverCab.switchName(index);
        }
        if (index < 0 || index >= clientSwitchNames.length) {
            return "";
        }
        return clientSwitchNames[index];
    }

    public boolean authEnabled() {
        return serverCab != null ? serverCab.authEnabled() : clientAuth;
    }

    public String keyOwnerName() {
        return serverCab != null ? serverCab.keyOwnerName() : clientKeyName;
    }

    /** Whether the player this panel belongs to is the registered driver. */
    public boolean permitted() {
        if (serverCab != null) {
            return serverCab.permitted(owner);
        }
        return clientPermitted;
    }

    public boolean held() {
        return serverCab != null ? serverCab.isHeld() : clientHeld;
    }

    public float actualMps() {
        return serverCab != null ? (float) serverCab.actualMps() : clientActual;
    }

    /**
     * The locomotive's display name: the player's name for it, or its number when it has none.
     *
     * <p>Deliberately not called {@code cabNumber}: the panel shows one field, and what it shows is
     * the name. The number itself is not hidden from the player - it is what the field starts as -
     * but it is not a separate readout that could disagree with the field above it.
     */
    public String cabName() {
        return serverCab != null ? serverCab.displayName() : clientCab;
    }

    /** The train's display name: the player's name for it, or its number when it has none. */
    public String trainName() {
        return serverCab != null ? serverCab.displayTrainName() : clientTrain;
    }

    /**
     * The locomotive's own number, which is not the train's.
     *
     * <p><b>What a rake with no call sign is called.</b> A consist cut off a train has no number
     * until a desk takes it, but the engine in it is still a numbered machine - unique in the save
     * and never reissued. That number is the only thing that can tell two unnamed rakes standing in
     * one yard apart, so the panel shows it beside the word "no number" rather than leaving the row
     * identical on both.
     */
    public String cabNumber() {
        return serverCab != null ? serverCab.cabNumber() : clientLocomotive;
    }

    public boolean isLead() {
        return serverCab != null ? serverCab.shownLead() : clientLead;
    }

    public String leadNumber() {
        return serverCab != null ? serverCab.shownLeadNumber() : clientLeadNumber;
    }

    public int consistSize() {
        return serverCab != null ? serverCab.shownConsistSize() : clientConsistSize;
    }

    public int endIndex() {
        return serverCab != null ? serverCab.endIndex() : clientEnd;
    }

    public int endCount() {
        return serverCab != null ? serverCab.endCount() : clientEndCount;
    }

    public boolean isActiveEnd() {
        return serverCab != null ? serverCab.isActiveEnd() : clientActiveEnd;
    }

    /** Whether the controls can be worked at all right now. */
    public boolean canOperate() {
        return !held() && isLead() && isActiveEnd() && permitted();
    }

    /** Speed the handles are asking for, m/s, signed. */
    public double targetMps() {
        if (brake() > DriveControls.ZERO) {
            return 0;
        }
        return DriveControls.speed(power(), reverser(), maxMps());
    }

    /** Whether a gearbox is fitted beside this console. */
    public boolean linked() {
        return !Float.isNaN(actualMps());
    }

    // ---------------------------------------------------------------- client requests

    /** Move the rating slider's value; sent when the hand lets go. */
    public void requestMax(double value) {
        clientMax = (float) DriveControls.clampMax(value);
        clientMaxAuto = false;
        CabControlPayload.sendToServer(pos, CabControl.MAX_SPEED_SET, 0, clientMax);
    }

    /**
     * Hand the rating back to the driveline, or take it away again.
     *
     * <p>Both directions are the same request with a flag, and the value is the computed one when
     * turning it on - the client is told that figure on opening the panel, so the number appears
     * immediately rather than after a round trip.
     */
    public void requestMaxAuto(boolean value) {
        clientMaxAuto = value;
        if (value) {
            clientMax = clientRated;
        }
        CabControlPayload.sendToServer(pos, CabControl.MAX_SPEED_AUTO, 0, value ? 1f : 0f);
    }

    /** Switch the throttle between nine detents and continuously variable. */
    public void requestStepped(boolean value) {
        clientStepped = value;
        CabControlPayload.sendToServer(pos, CabControl.MODE_SET, 0, value ? 1 : 0);
    }

    /**
     * Client side: stamp one of the open cap's two addresses with what the player is holding.
     *
     * <p>The client sends only "slot 0 of cap 3" - which item that is, is the server's business,
     * because the item is read out of the player's hand and never travels as a container change.
     * An empty hand means "clear this address", so there is one gesture for both directions.
     */
    public void requestSwitchStamp(int cap, int slot) {
        CabControlPayload.sendToServer(pos, CabControl.SWITCH_STAMP, cap, slot);
    }

    public void requestAuth(boolean value) {
        clientAuth = value;
        CabControlPayload.sendToServer(pos, CabControl.AUTH_SET, 0, value ? 1 : 0);
    }

    public void requestBindKey() {
        CabControlPayload.sendToServer(pos, CabControl.BIND_KEY, 0, 0);
    }

    public void requestClearKey() {
        clientAuth = false;
        clientKeyName = "";
        CabControlPayload.sendToServer(pos, CabControl.CLEAR_KEY, 0, 0);
    }

    /** Client side: press the key. */
    /** Ask the server to rename this locomotive. */
    public void requestCabName(String name) {
        if (serverCab != null) {
            applyAct(CabControl.CAB_NAME, -1, 0f, name);
            return;
        }
        CabControlPayload.sendName(pos, CabControl.CAB_NAME, -1, name);
    }

    /** Ask the server to rename one switch cap. */
    public void requestSwitchName(int index, String name) {
        if (serverCab != null) {
            applyAct(CabControl.SWITCH_NAME, index, 0f, name);
            return;
        }
        CabControlPayload.sendName(pos, CabControl.SWITCH_NAME, index, name);
    }

    /** The AFN channel of one cap, as the panel shows it. */
    /** Which cap's page is open, or -1. */
    public int openCap() {
        return openCap;
    }

    /**
     * Client side: open one cap's settings page, or close it with -1.
     *
     * <p>The client moves first so the page turns on the click rather than a round trip later; the
     * server sets its own copy from the same act, and it is the server's copy that decides which
     * cap a slot writes to.
     */
    public void requestOpenSwitch(int index) {
        openCap = index >= 0 && index < caps() ? index : -1;
        // The two addresses on the page belong to the cap that was open a moment ago; blank them
        // before the console answers for this one, or the new page opens showing the old pair.
        keyA = ItemStack.EMPTY;
        keyB = ItemStack.EMPTY;
        CabControlPayload.sendToServer(pos, CabControl.SWITCH_OPEN, Math.max(0, index), index < 0 ? -1 : index);
    }

    public void requestKey() {
        CabCommandPayload.sendToServer(pos, CabCommandPayload.TAKE_LEAD);
    }

    /** Client side: press the change-ends action. */
    public void requestEnd() {
        if (!isLead() || endCount() <= 1) {
            return;
        }
        CabCommandPayload.sendToServer(pos, CabCommandPayload.CHANGE_END);
    }

    // ---------------------------------------------------------------- server side

    /** Server side: one control from the panel. */
    public String applyAct(CabControl control, int index, float value) {
        return applyAct(control, index, value, "");
    }

    /** Server side: one control, possibly carrying a name for the three naming commands. */
    public String applyAct(CabControl control, int index, float value, String text) {
        if (control == CabControl.SWITCH_OPEN) {
            // A page is the panel's own state, never the console's: nothing to validate beyond the
            // range, and nothing to store. The console is only asked for the pair the page draws,
            // because addresses no longer travel through a slot.
            int cap = Math.round(value);
            openCap = cap >= 0 && cap < caps() ? cap : -1;
            if (openCap >= 0 && serverCab != null && owner != null) {
                PacketDistributor.sendToPlayer(owner, new CabSwitchKeyPayload(pos, openCap,
                        serverCab.switchFrequency(openCap, 0),
                        serverCab.switchFrequency(openCap, 1)));
            }
            return null;
        }
        if (serverCab == null) {
            return "create_railway_engineering.cab.refused.gone";
        }
        return serverCab.act(control, index, value, text, owner);
    }

    /**
     * Server side: take the consist, or change ends.
     *
     * @return null on success, otherwise the translation key explaining the refusal
     */
    public String applyCommand(int action) {
        if (serverCab == null) {
            return "create_railway_engineering.cab.refused.gone";
        }
        return switch (action) {
            case CabCommandPayload.TAKE_LEAD -> serverCab.takeKey(owner);
            case CabCommandPayload.CHANGE_END -> changeEndRefusal();
            default -> "create_railway_engineering.cab.refused.gone";
        };
    }

    /**
     * The change-ends command, with the reason it was refused.
     *
     * <p>The interlock is checked here rather than inside the block entity so the message can say
     * which condition failed: "handle not at zero" and "still rolling" are different mistakes.
     */
    private String changeEndRefusal() {
        if (!serverCab.onLeadLocomotive()) {
            return "create_railway_engineering.cab.refused.helper";
        }
        if (serverCab.power() > DriveControls.ZERO || serverCab.reverser() != 0) {
            return "create_railway_engineering.cab.refused.not_zero";
        }
        double speed = serverCab.actualMps();
        if (!Double.isNaN(speed) && Math.abs(speed) > DriveControls.STANDSTILL) {
            return "create_railway_engineering.cab.refused.moving";
        }
        if (serverCab.endCount() <= 1) {
            return "create_railway_engineering.cab.refused.single_end";
        }
        return serverCab.changeEnd() ? null : "create_railway_engineering.cab.refused.not_zero";
    }

    /** Client side: the server says the console now looks like this. */
    public void applyState(DriverCabStatePayload state) {
        clientPower = state.power();
        clientBrake = state.brake();
        clientReverser = Integer.compare(state.reverser(), 0);
        clientStepped = state.stepped();
        clientMax = state.maxMps();
        clientMaxAuto = state.maxAuto();
        clientRated = state.ratedMps();
        clientSwitchOn = state.switchOn();
        clientFar = state.switchFar();
        String[] labels = unpackNames(state.switchNames());
        // The packet still carries twelve labels for the sake of the wire format: slot six is the
        // engine group's own label, and the rest were the AFN channel names, which no longer exist.
        for (int i = 0; i < caps(); i++) {
            clientSwitchNames[i] = labels[i];
        }
        clientAuth = state.authEnabled();
        clientKeyName = state.keyOwnerName();
        clientPermitted = state.permitted();
        clientHeld = state.held();
        clientActual = state.actual();
        clientCab = state.cabNumber();
        clientTrain = state.trainNumber();
        clientLocomotive = state.locomotiveNumber();
        clientLead = state.lead();
        clientLeadNumber = state.leadNumber();
        clientConsistSize = state.consistSize();
        clientEnd = state.end();
        clientEndCount = state.endCount();
        clientActiveEnd = state.activeEnd();
        clientEngineKey = state.engineKey();
    }

    /**
     * Once a tick while this panel is open: push the console's state if it moved.
     *
     * <p>This is the only channel the client has to the console, so it is also how a take-over
     * appears on the panel while the driver is looking at it - without it the desk would keep
     * reading "pulling" on a car a stop marker has already stopped, which is the one lie a console
     * must not tell.
     */
    @Override
    public void broadcastChanges() {
        super.broadcastChanges();
        if (serverCab == null || owner == null) {
            return;
        }
        float power = (float) serverCab.power();
        float brake = (float) serverCab.brake();
        int reverser = serverCab.reverser();
        boolean stepped = serverCab.stepped();
        float max = (float) serverCab.maxMps();
        int mask = packOn(serverCab);
        int far = packFar(serverCab);
        int engineKey = serverCab.engineKey();
        String[] names = new String[LABELS];
        for (int i = 0; i < CabPanel.SWITCHES; i++) {
            names[i] = serverCab.switchName(i);
        }
        // Slot six is the engine group's label, which shares this packet with the cap names; the
        // rest of the retired half is empty strings, not nulls, or String.join writes "null".
        names[CabPanel.ENGINE_CAP] = serverCab.switchName(CabPanel.ENGINE_CAP);
        for (int i = CabPanel.ENGINE_CAP + 1; i < LABELS; i++) {
            names[i] = "";
        }
        String packedNames = packNames(names);
        boolean auth = serverCab.authEnabled();
        String keyName = serverCab.keyOwnerName();
        boolean permitted = serverCab.permitted(owner);
        boolean held = serverCab.isHeld();
        float actual = (float) serverCab.actualMps();
        String cab = serverCab.displayName();
        String train = serverCab.displayTrainName();
        boolean lead = serverCab.shownLead();
        String leadNumber = serverCab.shownLeadNumber();
        int size = serverCab.shownConsistSize();
        int end = serverCab.endIndex();
        int endCount = serverCab.endCount();
        boolean activeEnd = serverCab.isActiveEnd();
        boolean maxAuto = serverCab.maxAuto();
        float rated = (float) serverCab.ratedMaxMps();
        boolean moved = Math.abs(power - sentPower) > 1.0e-4f
                || Math.abs(brake - sentBrake) > 1.0e-4f
                || reverser != sentReverser
                || stepped != sentStepped
                || Math.abs(max - sentMax) > 1.0e-4f
                || mask != sentSwitchOn
                || far != sentSwitchFar
                || !packedNames.equals(sentSwitchNames)
                || auth != sentAuth
                || !keyName.equals(sentKeyName)
                || permitted != sentPermitted
                || held != sentHeld
                || !cab.equals(sentCab)
                || !train.equals(sentTrain)
                || lead != sentLead
                || !leadNumber.equals(sentLeadNumber)
                || size != sentConsistSize
                || end != sentEnd
                || endCount != sentEndCount
                || activeEnd != sentActiveEnd
                || engineKey != sentEngineKey
                || maxAuto != sentMaxAuto;
        // A big change goes out at once so a brake application is seen as it happens; the speed is a
        // continuous reading and waits for the period, since sending it every tick would cost twenty
        // packets a second for a number the eye cannot resolve at that rate.
        boolean jumped = !Float.isNaN(actual) && (Float.isNaN(sentActual)
                || Math.abs(actual - sentActual) > 0.5f);
        if (!moved && !jumped && ++syncTicks < ACTUAL_PERIOD) {
            return;
        }
        syncTicks = 0;
        sentPower = power;
        sentBrake = brake;
        sentReverser = reverser;
        sentStepped = stepped;
        sentMax = max;
        sentSwitchOn = mask;
        sentSwitchFar = far;
        sentSwitchNames = packedNames;
        sentAuth = auth;
        sentKeyName = keyName;
        sentPermitted = permitted;
        sentHeld = held;
        sentActual = actual;
        sentCab = cab;
        sentTrain = train;
        sentLead = lead;
        sentLeadNumber = leadNumber;
        sentConsistSize = size;
        sentEnd = end;
        sentEndCount = endCount;
        sentActiveEnd = activeEnd;
        sentMaxAuto = maxAuto;
        sentEngineKey = engineKey;
        net.neoforged.neoforge.network.PacketDistributor.sendToPlayer(owner,
                new DriverCabStatePayload(containerId, power, brake, reverser, stepped, max,
                        mask, far, packedNames, auth, keyName, permitted, held, actual,
                        cab, train, lead, leadNumber, size, end, endCount, activeEnd,
                        maxAuto, rated, serverCab.cabNumber(), engineKey));
    }

    @Override
    public boolean stillValid(Player player) {
        // See the class note: a sub-level position and a world position are not comparable.
        return true;
    }

    @Override
    public ItemStack quickMoveStack(Player player, int index) {
        return ItemStack.EMPTY;
    }
}
