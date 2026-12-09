package com.echorbit.railwayengineering.client;

import com.echorbit.railwayengineering.CreateRailwayEngineering;
import com.echorbit.railwayengineering.logic.rail.Turnouts;
import com.echorbit.railwayengineering.registry.ModItems;
import java.util.List;
import net.createmod.catnip.outliner.Outliner;
import net.createmod.catnip.theme.Color;
import net.minecraft.client.Minecraft;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.core.BlockPos;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.ClientTickEvent;

/**
 * Where the turnouts are, and where their points stand, while the machine is in hand.
 *
 * <p><b>Why it exists.</b> Railways and SimuRail both show a turnout before the switch is placed:
 * where a switch may go, and which road it is set for. This mod's machine binds to a <i>node of the
 * track graph</i>, which is not a block a player can see - the throat is the sleeper where the rails
 * part - so without a mark the only way to learn whether the box found that sleeper was to put it
 * down and read the goggles. Both mods answer that question with the same tool, and so does this one.
 *
 * <p><b>Drawn through Catnip's {@link Outliner}, not by hand.</b> The outliner is a shared, deferred
 * list of boxes and lines: a mod adds entries during the tick, and {@code PonderClient.onRenderWorld}
 * renders the whole list once per frame with {@code renderOutlines(pose, buffer, camera, partial)}
 * followed by {@code buffer.draw()} - it owns the stage, the buffer, the depth state and the line
 * width. Railways' {@code TrackSwitchDebugVisualizer} and SimuRail's {@code TrackSwitchHintOutline}
 * both do exactly this, one {@code showAABB} per candidate position, and neither touches
 * {@code RenderType} or {@code MultiBufferSource} itself. An earlier version of this class built its
 * own {@code RenderType.lines()} buffer inside {@code RenderLevelStageEvent} and never appeared on
 * screen; the entries here are the same shape as the two mods' that do appear.
 *
 * <p><b>Three marks per turnout.</b> A box on the throat, and a straight ray along each of the three
 * roads leaving it. The road the points are asked for is blue and the other two grey, so the state
 * of the points is legible on the rails themselves rather than only in a panel - the same
 * information the lamp gives, drawn where the driver is looking.
 *
 * <p><b>Only while the machine is in hand.</b> A turnout is not scenery, and a mark that is always on
 * becomes something the eye edits out. Holding the item is the one moment the question "which
 * turnout will this box drive" is being asked, so that is when the answer is drawn.
 *
 * <p><b>Read from the graph, not from the block entities.</b> The throats are found with
 * {@link Turnouts#near}, which walks the track graph - the client's copy, see {@link Turnouts#graphs}
 * - so a turnout is drawn before any machine has been placed there and whether or not its chunk
 * holds a synced block entity.
 */
@EventBusSubscriber(modid = CreateRailwayEngineering.MODID, value = Dist.CLIENT)
public final class PointMachineOverlay {

    /** How far from the player a turnout is drawn, in blocks. */
    private static final double RADIUS = 24.0;

    /** How far along each road the ray reaches; long enough to read over the sleepers. */
    private static final double RAY = 3.0;

    /** The road the points are asked for: blue, the colour this mod uses for "set". */
    private static final Color SET = new Color(0x42, 0x84, 0xD9);

    /** Everything else: neutral, so the one blue ray is the answer and not decoration. */
    private static final Color FREE = new Color(0x9A, 0x9A, 0x9A);

    /** The throat of the turnout the crosshair is on: the one a click would choose. */
    private static final Color AIMED = new Color(0x6F, 0xA8, 0xFF);

    /** Line width of a box, and of the ray of the road that is set: one pixel at 16x. */
    private static final float BOLD = 0.0625f;

    /** Line width of the two roads that are not set: thinner, so they read as background. */
    private static final float THIN = 0.03125f;

    private PointMachineOverlay() {
    }

    /** Ticks spent holding the machine with nothing found; rate-limits the diagnostic above. */
    private static int quietTicks;

    @SubscribeEvent
    public static void onTick(ClientTickEvent.Post event) {
        Minecraft minecraft = Minecraft.getInstance();
        LocalPlayer player = minecraft.player;
        if (player == null || minecraft.level == null || minecraft.screen != null
                || minecraft.options.hideGui) {
            return;
        }
        if (!holding(player)) {
            return;
        }
        List<Turnouts.Seat> seats = Turnouts.near(minecraft.level, player.getEyePosition(), RADIUS);
        if (seats.isEmpty()) {
            // Said out loud because "nothing is drawn" has two causes that look identical: no throat
            // found, or a throat found and a mark that never reaches the screen. The graph count
            // separates them - an empty client graph is a synchronisation fault, a populated one is
            // this drawing, and guessing between the two costs a restart each time.
            if (++quietTicks % 100 == 0) {
                CreateRailwayEngineering.LOGGER.info(
                        "turnout marks: no throat within {} blocks; the client sees {} track graph(s)",
                        (int) RADIUS, Turnouts.graphs(minecraft.level).size());
            }
            return;
        }
        quietTicks = 0;
        BlockPos aimed = aimedThroat(minecraft);
        Outliner outliner = Outliner.getInstance();
        for (Turnouts.Seat seat : seats) {
            BlockPos anchor = Turnouts.anchorOf(seat);
            if (anchor == null) {
                continue;
            }
            boolean isAimed = anchor.equals(aimed);
            double x = anchor.getX();
            double y = anchor.getY();
            double z = anchor.getZ();
            outliner.showAABB(anchor,
                            new AABB(x - 0.55, y + 0.02, z - 0.55, x + 0.55, y + 1.02, z + 0.55))
                    .colored(isAimed ? AIMED : FREE)
                    .lineWidth(BOLD);
            int held = Turnouts.read(minecraft.level, anchor);
            List<Turnouts.Exit> roads = Turnouts.exits(seat);
            Vec3 from = new Vec3(x, y + 0.12, z);
            for (int i = 0; i < roads.size(); i++) {
                Turnouts.Exit road = roads.get(i);
                if (road == null) {
                    continue;
                }
                Vec3 to = new Vec3(x + road.dirX() * RAY, y + 0.12, z + road.dirZ() * RAY);
                // One key per road, so a road's ray is updated in place instead of piling up a new
                // entry every tick; the outliner keeps entries by key and drops the ones not refreshed.
                outliner.showLine(Long.valueOf(anchor.asLong() * 8L + i), from, to)
                        .colored(i == held ? SET : FREE)
                        .lineWidth(i == held ? BOLD : THIN);
            }
        }
    }

    /** Whether the machine is in either hand: the question this overlay answers. */
    private static boolean holding(LocalPlayer player) {
        return isMachine(player.getMainHandItem()) || isMachine(player.getOffhandItem());
    }

    private static boolean isMachine(ItemStack stack) {
        return stack != null && stack.getItem() == ModItems.POINT_MACHINE.get();
    }

    /** The throat the crosshair would choose, or null when it is not on one. */
    private static BlockPos aimedThroat(Minecraft minecraft) {
        if (!(minecraft.hitResult instanceof BlockHitResult hit)) {
            return null;
        }
        return Turnouts.anchorOf(Turnouts.nearest(minecraft.level, hit.getBlockPos(), 5.0, 3));
    }
}
