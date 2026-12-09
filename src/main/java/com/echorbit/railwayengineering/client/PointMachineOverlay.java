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

    /** The road the points are set for: the colour this mod uses for "set". */
    private static final Color SET = new Color(0x42, 0x84, 0xD9);

    /** The throat the crosshair is on: the one a click would choose. */
    private static final Color AIMED = new Color(0x6F, 0xA8, 0xFF);

    /** No machine holds this throat: neutral, so it reads as "nothing decided here". */
    private static final Color FREE = new Color(0x8E, 0x8E, 0x8E);

    /**
     * One colour per road, so the three directions are told apart at a glance even when the points
     * are released: 0 = the road the throat leads away along (the stem), 1 and 2 = the two that
     * diverge from it, in the order {@link Turnouts#exits} names them.
     */
    private static final Color[] ROAD = {
            new Color(0xE8, 0xE8, 0xE8), new Color(0xF2, 0xA5, 0x3D), new Color(0x45, 0xB8, 0xC8)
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
        List<Turnouts.Seat> seats = Turnouts.near(minecraft.level, player.getEyePosition(), RADIUS);
        if (seats.isEmpty()) {
            // Said out loud because "nothing is drawn" has two causes that look identical: no throat
            // found, or a throat found and a mark that never reaches the screen. The graph count
            // separates them.
            if (holding && ++quietTicks % 100 == 0) {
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
        BlockPos aimed = holding ? aimedThroat(minecraft) : null;
        Outliner outliner = Outliner.getInstance();
        for (Turnouts.Seat seat : seats) {
            BlockPos anchor = Turnouts.anchorOf(seat);
            Vec3 at = Turnouts.world(seat.location());
            if (anchor == null || at == null) {
                continue;
            }
            int held = HELD.getOrDefault(anchor, -1);
            List<Turnouts.Exit> roads = Turnouts.exits(seat);
            // Without the item in hand only turnouts a machine actually drives are marked: those are
            // the ones a driver has to read, and marking every throat in sight would turn the
            // scenery into a grid.
            if (!holding && held < 0) {
                continue;
            }
            boolean isAimed = anchor.equals(aimed);
            // The plate: a flat mark lying on the sleepers, which is what the other two mods draw
            // with a block model - their switch is a thin overlay model on the rails, not a box
            // standing beside them.
            outliner.showAABB(Long.valueOf(anchor.asLong() * 8L + 7),
                            AABB.ofSize(at.add(0, 0.06, 0), 1.0, 0.12, 1.0))
                    .colored(held >= 0 ? SET : isAimed ? AIMED : FREE)
                    .lineWidth(BOLD);
            if (holding) {
                // One block, centred on the node: SimuRail's size, not Railways' 2x2x2. A throat
                // is a single sleeper, and a box two blocks across marks four of them.
                outliner.showAABB(anchor, AABB.ofSize(at.add(0, 0.5, 0), 1.0, 1.0, 1.0))
                        .colored(held >= 0 ? SET : isAimed ? AIMED : FREE)
                        .lineWidth(BOLD);
            }
            if (held >= 0 && held < roads.size() && roads.get(held) != null) {
                // An arrow along the road the points are set for: the same information the lamp
                // gives, written on the rails where the driver is looking.
                arrow(outliner, anchor, at.add(0, 0.16, 0), roads.get(held));
            }
            if (!holding) {
                continue;
            }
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
     * A chevron pointing along one road: a shaft and two wings at its tip.
     *
     * <p>Three short line segments rather than a model, because the outliner is already the tool
     * both other switch mods use to show where a turnout is, and a model of our own would be a new
     * asset for every road count a throat can have. The shaft stops short of the tip so the wings
     * read as an arrowhead from above rather than as a cross.
     */
    private static void arrow(Outliner outliner, BlockPos anchor, Vec3 from, Turnouts.Exit road) {
        double tip = 1.3;
        Vec3 end = new Vec3(from.x + road.dirX() * tip, from.y, from.z + road.dirZ() * tip);
        outliner.showLine(Long.valueOf(anchor.asLong() * 8L + 4), from, end)
                .colored(SET).lineWidth(BOLD);
        for (int side = 0; side < 2; side++) {
            double angle = side == 0 ? Math.PI * 0.78 : -Math.PI * 0.78;
            double cos = Math.cos(angle);
            double sin = Math.sin(angle);
            double wx = road.dirX() * cos - road.dirZ() * sin;
            double wz = road.dirX() * sin + road.dirZ() * cos;
            Vec3 back = new Vec3(end.x + wx * 0.45, end.y, end.z + wz * 0.45);
            outliner.showLine(Long.valueOf(anchor.asLong() * 8L + 5 + side), end, back)
                    .colored(SET).lineWidth(BOLD);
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
