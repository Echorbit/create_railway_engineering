package com.echorbit.railwayengineering.client;

import com.echorbit.railwayengineering.CreateRailwayEngineering;
import com.echorbit.railwayengineering.block.DriverCabBlock;
import com.echorbit.railwayengineering.blockentity.DriverCabBlockEntity;
import com.echorbit.railwayengineering.logic.CabPanel;
import com.echorbit.railwayengineering.logic.DriveControls;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.phys.BlockHitResult;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.RenderGuiEvent;

import java.util.List;

/**
 * The line of text that follows the crosshair when it rests on a console control.
 *
 * <p><b>Why this exists.</b> The console has seventeen working parts on one square metre of block,
 * and the only thing distinguishing the switch at x=2.8 from the one at x=4.1 is a colour and a
 * position. A player who has to open a settings panel to find out which cap is the horn will not
 * use the horn. So the block answers the question while it is being aimed at: the name of the
 * control under the crosshair, its present value, and the click that changes it - the same
 * arrangement the desk addons this follows use, and it costs one frame of text.
 *
 * <p><b>One line, and only the state.</b> What this says is the control's name and where it stands
 * right now - "reverser · forward", "throttle · 62 %". What a click does is not said here: the
 * instruction was the same six words for every part, it sat on screen for as long as the crosshair
 * rested, and on the reverser it repeated the three positions the first line already carries.
 * Anything a driver cannot work out by clicking once belongs in the panel, not in the sight line.
 *
 * <p><b>Nothing is drawn for the desk, the panel or the hood.</b> Those are not controls, and a
 * tooltip that appears everywhere stops being information. Aiming at one of them is the same
 * gesture as aiming at the wall behind the block, and it should look the same.
 */
@EventBusSubscriber(modid = CreateRailwayEngineering.MODID, value = Dist.CLIENT)
public final class CabAimTooltip {

    /** Gap between the crosshair and the text, and the height of one line, in GUI pixels. */
    private static final int MARGIN = 12;
    private static final int LINE = 10;
    /** Padding inside the backing plate. */
    private static final int PAD = 3;
    /** Plate colour: vanilla tooltip background, opaque enough to read against daylight. */
    private static final int PLATE = 0xF0100010;
    /** The one text colour: nothing here needs emphasis. */
    private static final int NAME = 0xFFFFFFFF;

    private CabAimTooltip() {
    }

    @SubscribeEvent
    public static void onRenderGui(RenderGuiEvent.Post event) {
        Minecraft minecraft = Minecraft.getInstance();
        Player player = minecraft.player;
        if (player == null || minecraft.level == null || minecraft.screen != null) {
            return;
        }
        if (minecraft.options.hideGui || !(minecraft.hitResult instanceof BlockHitResult hit)) {
            return;
        }
        // The block entity is asked first and its own block state is used for the hit test, for the
        // same reason the wheel does it: on a car the position the ray reports and the position the
        // client's world holds a block at are two different spaces.
        DriverCabBlockEntity cab = DriverCabBlock.at(minecraft.level, hit.getBlockPos());
        if (cab == null || !(cab.getBlockState().getBlock() instanceof DriverCabBlock)) {
            return;
        }
        CabPanel.Hit part = DriverCabBlock.partAt(cab.getBlockState(), hit.getBlockPos(), hit);
        List<Component> lines = describe(cab, part);
        if (lines.isEmpty()) {
            return;
        }

        GuiGraphics graphics = event.getGuiGraphics();
        Font font = minecraft.font;
        int x = graphics.guiWidth() / 2 + MARGIN;
        int y = graphics.guiHeight() / 2 + 4;
        int widest = 0;
        for (Component line : lines) {
            widest = Math.max(widest, font.width(line));
        }
        graphics.fill(x - PAD, y - PAD, x + widest + PAD, y + lines.size() * LINE + PAD - 2, PLATE);
        for (int i = 0; i < lines.size(); i++) {
            graphics.drawString(font, lines.get(i).getVisualOrderText(), x, y + i * LINE, NAME, true);
        }
    }

    /**
     * The line for a control, or nothing when the crosshair is on something inert.
     *
     * <p>The base counts as a control here even though it is not one: it is the only part of the
     * block that opens the panel, and "settings · right-click" is the one entry a new player cannot
     * guess. It is also the only part whose line names an action, because it is the only part with
     * no state to report.
     */
    private static List<Component> describe(DriverCabBlockEntity cab, CabPanel.Hit part) {
        return switch (part.part()) {
            case MASS -> List.of();
            case BASE -> List.<Component>of(
                    name("create_railway_engineering.cab.aim.settings")
                            .append(" \u00b7 ")
                            .append(Component.translatable(
                                    "create_railway_engineering.cab.aim.settings.action")));
            case REVERSER -> List.<Component>of(
                    name("create_railway_engineering.cab.aim.reverser").append(" \u00b7 ").append(
                            Component.translatable(DriveControls.reverserKey(cab.reverser()))));
            case THROTTLE -> List.<Component>of(
                    name("create_railway_engineering.cab.aim.throttle").append(" \u00b7 ").append(reading(cab)));
            case BRAKE -> List.<Component>of(
                    name("create_railway_engineering.cab.aim.brake").append(" \u00b7 ").append(Component.translatable(
                            "create_railway_engineering.cab.brake.percent",
                            Math.round(cab.brake() * 100.0))));
            case KEY -> List.<Component>of(
                    name("create_railway_engineering.cab.aim.key").append(" \u00b7 ").append(keyState(cab)));
            case ESTOP -> List.<Component>of(name("create_railway_engineering.cab.aim.estop"));
            case SWITCH -> List.<Component>of(switchTitle(cab, part.index()));
            case BUTTON -> List.<Component>of(engineTitle(cab, part.index()));
        };
    }

    /**
     * One of the three engine keys: what it is called, what it does, and whether it is the one down.
     *
     * <p>A key with no address says only what it is. The strength it would transmit is a panel
     * setting, not something a driver reading a highlighted cap needs; the panel's page spells the
     * three numbers out.
     */
    private static Component engineTitle(DriverCabBlockEntity cab, int index) {
        String group = cab.engineName();
        MutableComponent title = group.isEmpty()
                ? Component.translatable("create_railway_engineering.cab.engine.cell")
                : Component.literal(group);
        title = title.append(" \u00b7 ").append(Component.translatable(engineKey(index)));
        if (!cab.engineWired()) {
            return title;
        }
        return title.append(" \u00b7 ").append(Component.translatable("create_railway_engineering.cab.engine.strength",
                String.valueOf(index >= 0 && index < CabPanel.ENGINE_LEVEL.length
                        ? CabPanel.ENGINE_LEVEL[index] : 0)))
                .append(cab.engineKey() == index
                        ? Component.translatable("create_railway_engineering.cab.engine.down")
                        : Component.empty());
    }

    private static String engineKey(int index) {
        return switch (index) {
            case CabPanel.ENGINE_RUN -> "create_railway_engineering.cab.engine.run";
            case CabPanel.ENGINE_IDLE -> "create_railway_engineering.cab.engine.idle";
            default -> "create_railway_engineering.cab.engine.stop";
        };
    }

    /**
     * The throttle's own reading: a detent number when the handle is stepped, a percentage when it
     * is continuously variable.
     *
     * <p>Which of the two is shown matters - the same handle position means "the sixth of nine
     * notches" or "sixty-two per cent of the rating", and a driver setting a speed wants to know
     * which mode he is in before he reads the number.
     */
    private static Component reading(DriverCabBlockEntity cab) {
        if (cab.stepped()) {
            return Component.translatable("create_railway_engineering.cab.aim.detent", DriveControls.detent(cab.power()));
        }
        return Component.translatable("create_railway_engineering.cab.brake.percent",
                Math.round(cab.power() * 100.0));
    }

    private static Component keyState(DriverCabBlockEntity cab) {
        if (!cab.authEnabled()) {
            return Component.translatable("create_railway_engineering.cab.auth.off");
        }
        String owner = cab.keyOwnerName();
        return owner.isEmpty()
                ? Component.translatable("create_railway_engineering.cab.auth.unbound")
                : Component.translatable("create_railway_engineering.cab.auth.owner", owner);
    }

    /**
     * What the cap is called, and whether it is made.
     *
     * <p><b>The player's name replaces the number, it is not added to it.</b> Once a cap is called
     * "headlight", "Switch 3" is a fact about the block, not about the lamp, and a line that leads
     * with the slot number makes the driver read past the word he is looking for. An unnamed cap
     * keeps its number, because that is the only thing that tells it apart from its neighbour.
     *
     * <p>A cap with no address carries no state: it is made or broken onto nothing, so the line is
     * its name and no more.
     */
    private static Component switchTitle(DriverCabBlockEntity cab, int index) {
        String named = cab.switchName(index);
        MutableComponent title = named.isEmpty()
                ? Component.translatable("create_railway_engineering.cab.aim.switch", index + 1)
                : Component.literal(named);
        boolean wired = cab.switchWired(index);
        if (!wired) {
            return title;
        }
        return title.append(" \u00b7 ").append(state(cab.switchOn(index)));
    }

    /** Made or broken, in one word. Shared with the panel so the two never disagree. */
    static MutableComponent state(boolean on) {
        return Component.translatable(on
                ? "create_railway_engineering.cab.switch.state.on"
                : "create_railway_engineering.cab.switch.state.off");
    }

    private static MutableComponent name(String key) {
        return Component.translatable(key);
    }
}
