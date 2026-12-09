package com.echorbit.railwayengineering.client;

import com.echorbit.railwayengineering.CreateRailwayEngineering;
import com.echorbit.railwayengineering.logic.rail.Turnouts;
import com.echorbit.railwayengineering.registry.ModItems;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import java.util.List;
import net.minecraft.client.Minecraft;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.core.BlockPos;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.RenderLevelStageEvent;
import org.joml.Matrix4f;

/**
 * Where the turnouts are, and where their points stand, while the machine is in hand.
 *
 * <p><b>Why it exists.</b> Every railway mod that has a switch item shows the turnout before it is
 * placed: Railways and SimuRail both outline the split and say which road the points are set for.
 * This mod's machine binds to a <i>node of the track graph</i>, which is not a block a player can
 * see - the throat is the sleeper where the rails part. Without a mark, the only way to learn
 * whether the box found that sleeper was to put it down and read the goggles, and the answer there
 * ("no turnout") said nothing about where the turnout actually was.
 *
 * <p><b>Three marks per turnout.</b> A box on the throat, and a dotted stub along each of the three
 * roads leaving it. The road the points are asked for is drawn in blue and the other two in grey, so
 * the state of the points is legible on the rails themselves rather than only in a panel. This is
 * the same information the lamp gives, drawn where the driver is looking.
 *
 * <p><b>Only while the machine is in hand.</b> A turnout is not scenery, and a mark that is always
 * on becomes something the eye edits out. Holding the item is the one moment the question "which
 * turnout will this box drive" is being asked, so that is when the answer is drawn.
 *
 * <p><b>Read from the graph, not from the block entities.</b> The throats are found with
 * {@link Turnouts#near}, which walks the track graph, so a turnout is drawn before any machine has
 * been placed there and whether or not its chunk holds a block entity that has been synced yet.
 */
@EventBusSubscriber(modid = CreateRailwayEngineering.MODID, value = Dist.CLIENT)
public final class PointMachineOverlay {

    /** How far from the player a turnout is drawn, in blocks. */
    private static final double RADIUS = 24.0;

    /** The road the points are asked for: blue, the colour this mod uses for "set". */
    private static final float[] SET = {0.26f, 0.52f, 0.85f, 1.0f};

    /** Everything else: neutral, so the one blue line is the answer and not decoration. */
    private static final float[] FREE = {0.62f, 0.62f, 0.62f, 0.75f};

    /** The throat of the turnout the crosshair is on: the one a click would choose. */
    private static final float[] AIMED = {0.36f, 0.66f, 0.98f, 1.0f};

    /** Dotted stubs: how many marks, and how far apart, in blocks. */
    private static final int BEADS = 5;
    private static final double BEAD_GAP = 0.45;

    private PointMachineOverlay() {
    }

    @SubscribeEvent
    public static void onStage(RenderLevelStageEvent event) {
        if (event.getStage() != RenderLevelStageEvent.Stage.AFTER_PARTICLES) {
            return;
        }
        Minecraft minecraft = Minecraft.getInstance();
        LocalPlayer player = minecraft.player;
        if (player == null || minecraft.level == null || minecraft.screen != null
                || minecraft.options.hideGui) {
            return;
        }
        if (!holding(player)) {
            return;
        }
        Vec3 camera = event.getCamera().getPosition();
        List<Turnouts.Seat> seats = Turnouts.near(minecraft.level, camera, RADIUS);
        if (seats.isEmpty()) {
            return;
        }
        BlockPos aimed = aimedThroat(minecraft);

        PoseStack pose = event.getPoseStack();
        pose.pushPose();
        pose.translate(-camera.x, -camera.y, -camera.z);
        Matrix4f matrix = pose.last().pose();
        VertexConsumer lines = minecraft.renderBuffers().bufferSource().getBuffer(
                net.minecraft.client.renderer.RenderType.lines());
        for (Turnouts.Seat seat : seats) {
            BlockPos anchor = Turnouts.anchorOf(seat);
            if (anchor == null) {
                continue;
            }
            boolean isAimed = anchor.equals(aimed);
            cube(matrix, lines, anchor.getX() - 0.55, anchor.getY() + 0.03,
                    anchor.getZ() - 0.55, anchor.getX() + 0.55, anchor.getY() + 1.03,
                    anchor.getZ() + 0.55, isAimed ? AIMED : FREE);
            int held = Turnouts.read(minecraft.level, anchor);
            List<Turnouts.Exit> roads = Turnouts.exits(seat);
            for (int i = 0; i < roads.size(); i++) {
                Turnouts.Exit road = roads.get(i);
                if (road == null) {
                    continue;
                }
                float[] colour = i == held ? SET : FREE;
                for (int bead = 1; bead <= BEADS; bead++) {
                    double along = 0.55 + bead * BEAD_GAP;
                    double x = anchor.getX() + road.dirX() * along;
                    double z = anchor.getZ() + road.dirZ() * along;
                    double size = i == held ? 0.13 : 0.09;
                    cube(matrix, lines, x - size, anchor.getY() + 0.06, z - size,
                            x + size, anchor.getY() + 0.06 + size * 2, z + size, colour);
                }
            }
        }
        pose.popPose();
        minecraft.renderBuffers().bufferSource().endBatch(
                net.minecraft.client.renderer.RenderType.lines());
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

    /** Twelve edges of a box, in world space. */
    private static void cube(Matrix4f matrix, VertexConsumer lines,
                             double x0, double y0, double z0,
                             double x1, double y1, double z1, float[] colour) {
        edge(matrix, lines, colour, x0, y0, z0, x1, y0, z0);
        edge(matrix, lines, colour, x0, y0, z1, x1, y0, z1);
        edge(matrix, lines, colour, x0, y1, z0, x1, y1, z0);
        edge(matrix, lines, colour, x0, y1, z1, x1, y1, z1);
        edge(matrix, lines, colour, x0, y0, z0, x0, y0, z1);
        edge(matrix, lines, colour, x1, y0, z0, x1, y0, z1);
        edge(matrix, lines, colour, x0, y1, z0, x0, y1, z1);
        edge(matrix, lines, colour, x1, y1, z0, x1, y1, z1);
        edge(matrix, lines, colour, x0, y0, z0, x0, y1, z0);
        edge(matrix, lines, colour, x1, y0, z0, x1, y1, z0);
        edge(matrix, lines, colour, x0, y0, z1, x0, y1, z1);
        edge(matrix, lines, colour, x1, y0, z1, x1, y1, z1);
    }

    private static void edge(Matrix4f matrix, VertexConsumer lines, float[] colour,
                             double ax, double ay, double az, double bx, double by, double bz) {
        lines.addVertex(matrix, (float) ax, (float) ay, (float) az)
                .setColor(colour[0], colour[1], colour[2], colour[3])
                .setNormal(0.0f, 1.0f, 0.0f);
        lines.addVertex(matrix, (float) bx, (float) by, (float) bz)
                .setColor(colour[0], colour[1], colour[2], colour[3])
                .setNormal(0.0f, 1.0f, 0.0f);
    }
}
