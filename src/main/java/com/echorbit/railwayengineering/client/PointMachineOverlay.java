package com.echorbit.railwayengineering.client;

import com.echorbit.railwayengineering.CreateRailwayEngineering;
import com.echorbit.railwayengineering.blockentity.PointMachineBlockEntity;
import com.echorbit.railwayengineering.logic.rail.Turnouts;
import com.echorbit.railwayengineering.registry.ModItems;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import net.createmod.catnip.outliner.Outliner;
import net.createmod.catnip.theme.Color;
import net.minecraft.client.Minecraft;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.core.BlockPos;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.ClientTickEvent;

/**
 * Where the turnouts are, and which road each is set to, while the machine is in hand.
 *
 * <p><b>Copied from the two switch mods, deliberately.</b> Railways draws one
 * {@code AABB.ofSize(node + (0, 0.5, 0), 2, 2, 2)} per candidate throat through Catnip's
 * {@link Outliner}; SimuRail draws the exits as coloured rays with the road in use in one colour and
 * the others in another. This does both, because the two answers a player needs are "which sleeper
 * is the throat" and "which of its three roads is it set for".
 *
 * <p><b>Centred on the node itself, not on its block.</b> A throat sits on the half-block grid - the
 * node by this track is at x = -55.5 - and rounding it to a block moved every mark half a block off
 * the sleepers. The geometry here uses the node's {@code Vec3} as-is; only the block position, which
 * is what a machine remembers and what a key needs, is floored.
 *
 * <p><b>The set road comes from the machine, not from the graph.</b> The points are edge points of
 * Create's graph, and Create only sends a graph to a client when it changes - a road written by an
 * ATC unit after the client joined is not necessarily in the client's copy. The machine's block
 * entity, on the other hand, is synchronised on every change by its own update tag, so the road it
 * holds is read from the boxes standing beside the throat.
 */
@EventBusSubscriber(modid = CreateRailwayEngineering.MODID, value = Dist.CLIENT)
public final class PointMachineOverlay {

    /** How far from the player a turnout is drawn, in blocks. */
    private static final double RADIUS = 24.0;

    /** How far along each road the ray reaches; long enough to read over the sleepers. */
    private static final double RAY = 2.6;

    /**
     * How far the mark is set down the track from the node, in blocks.
     *
     * <p>Half a block, copied from SimuRail: its hint box is centred half a block along an edge from
     * the throat rather than on the throat itself. See the render loop for why that matters.
     */
    private static final double HALF = 0.5;

    /** The road the points are set for: the colour this mod uses for "set". */
    private static final Color SET = new Color(0x42, 0x84, 0xD9);

    /** The throat the crosshair is on: the one a click would choose. */
    private static final Color AIMED = new Color(0x6F, 0xA8, 0xFF);

    /** No machine holds this throat: neutral, so it reads as "nothing decided here". */
    private static final Color FREE = new Color(0x8E, 0x8E, 0x8E);

    /**
     * One colour per road, so the directions are told apart at a glance even when the points are
     * released: 0 = the road the throat leads away along (the stem), the rest in the order
     * {@link Turnouts#exits} names them.
     *
     * <p>Eight of them, because a station throat can have that many and a ray that shares its
     * neighbour's colour is a diagram that lies. The plate uses the same eight, so the box, the
     * sleepers and the goggles name a road the same way.
     */
    private static final Color[] ROAD = {
            new Color(0xE8, 0xE8, 0xE8), new Color(0xF2, 0xA5, 0x3D), new Color(0x45, 0xB8, 0xC8),
            new Color(0xC8, 0x7A, 0xE8), new Color(0xF0, 0x6C, 0x9A), new Color(0xFF, 0xD2, 0x4A),
            new Color(0x8F, 0xB8, 0xE8), new Color(0xB0, 0xD8, 0x9A)
    };

    /** Line width of a box, and of the road that is set: one pixel at 16x. */
    private static final float BOLD = 0.0625f;

    /** Line width of the roads that are not set: thinner, so the set one carries the eye. */
    private static final float THIN = 0.03125f;

    /** The road each machine holds, by throat; refreshed every few ticks rather than per frame. */
    private static final Map<BlockPos, Integer> HELD = new HashMap<>();

    private static int refresh;

    private PointMachineOverlay() {
    }

    /** Ticks spent holding the machine with nothing found; rate-limits the diagnostic below. */
    private static int quietTicks;

    @SubscribeEvent
    public static void onTick(ClientTickEvent.Post event) {
        Minecraft minecraft = Minecraft.getInstance();
        LocalPlayer player = minecraft.player;
        if (player == null || minecraft.level == null || minecraft.screen != null
                || minecraft.options.hideGui) {
            return;
        }
        boolean holding = holding(player);
        if (!holding) {
            // The plate itself is drawn by TurnoutPlateRenderer and is always there; this overlay is
            // the answer to "which turnout will this box drive", which is only being asked while the
            // item is in hand.
            return;
        }
        List<Turnouts.Seat> seats = Turnouts.near(minecraft.level, player.getEyePosition(), RADIUS);
        if (seats.isEmpty()) {
            // Said out loud because "nothing is drawn" has two causes that look identical: no throat
            // found, or a throat found and a mark that never reaches the screen. The graph count
            // separates them.
            if (++quietTicks % 100 == 0) {
                CreateRailwayEngineering.LOGGER.info(
                        "turnout marks: no throat within {} blocks; the client sees {} track graph(s)",
                        (int) RADIUS, Turnouts.graphs(minecraft.level).size());
            }
            return;
        }
        quietTicks = 0;
        if (refresh++ % 5 == 0) {
            HELD.clear();
            for (Turnouts.Seat seat : seats) {
                BlockPos anchor = Turnouts.anchorOf(seat);
                if (anchor != null) {
                    HELD.put(anchor, heldRoad(minecraft, anchor));
                }
            }
        }
        BlockPos aimed = aimedThroat(minecraft);
        Outliner outliner = Outliner.getInstance();
        for (Turnouts.Seat seat : seats) {
            BlockPos anchor = Turnouts.anchorOf(seat);
            Vec3 at = Turnouts.world(seat.location());
            if (anchor == null || at == null) {
                continue;
            }
            int held = HELD.getOrDefault(anchor, -1);
            boolean isAimed = anchor.equals(aimed);
            List<Turnouts.Exit> roads = Turnouts.exits(seat);
            // <b>Half a block along the stem, and half a block up: SimuRail's own placement.</b>
            // Its hint box is {@code AABB.ofSize(node + dir * 0.5 + (0, 0.5, 0), 1, 1, 1)} in
            // {@code TrackSwitchHintOutline}, so the mark lies on the sleepers a half block down the
            // single-track side rather than straddling the split. Centred exactly on the node it
            // stands diagonally across four sleepers and reads as half a block out of place beside
            // the reference mod's, which is what a player compares it with.
            Vec3 centre = at.add(0, 0.5, 0);
            if (!roads.isEmpty() && roads.get(0) != null) {
                centre = centre.add(roads.get(0).dirX() * HALF, 0, roads.get(0).dirZ() * HALF);
            }
            outliner.showAABB(anchor, AABB.ofSize(centre, 1.0, 1.0, 1.0))
                    .colored(held >= 0 ? SET : isAimed ? AIMED : FREE)
                    .lineWidth(BOLD);
            Vec3 from = at.add(0, 0.25, 0);
            for (int i = 0; i < roads.size(); i++) {
                Turnouts.Exit road = roads.get(i);
                if (road == null) {
                    continue;
                }
                Vec3 to = from.add(road.dirX() * RAY, 0, road.dirZ() * RAY);
                // One key per road, so a road's ray is updated in place instead of piling up a new
                // entry every tick; the outliner keeps entries by key and drops ones not refreshed.
                outliner.showLine(Long.valueOf(anchor.asLong() * 8L + i), from, to)
                        .colored(i == held ? SET : ROAD[Math.min(i, ROAD.length - 1)])
                        .lineWidth(i == held ? BOLD : THIN);
            }
        }
    }

    /**
     * The road the machine standing at this throat holds, or -1 for none.
     *
     * <p>Scans the chunks around the throat rather than the graph: the machine may stand in any of
     * them, and there are at most nine to look at.
     */
    private static int heldRoad(Minecraft minecraft, BlockPos anchor) {
        int baseX = anchor.getX() >> 4;
        int baseZ = anchor.getZ() >> 4;
        for (int cx = -1; cx <= 1; cx++) {
            for (int cz = -1; cz <= 1; cz++) {
                for (BlockEntity block : minecraft.level.getChunk(baseX + cx, baseZ + cz)
                        .getBlockEntities().values()) {
                    if (block instanceof PointMachineBlockEntity machine
                            && anchor.equals(machine.switchPos())) {
                        return machine.target();
                    }
                }
            }
        }
        return -1;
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
        return Turnouts.anchorOf(Turnouts.under(minecraft.level, hit.getLocation(), 4.0));
    }
}
