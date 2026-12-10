package com.echorbit.railwayengineering.client;

import com.echorbit.railwayengineering.CreateRailwayEngineering;
import com.echorbit.railwayengineering.blockentity.PointMachineBlockEntity;
import com.echorbit.railwayengineering.logic.rail.Turnouts;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import java.util.List;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.renderer.blockentity.BlockEntityRenderer;
import net.minecraft.client.renderer.texture.OverlayTexture;
import net.minecraft.core.BlockPos;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import org.joml.Matrix4f;

/**
 * The plate that lies on the sleepers at a turnout, showing which road the points are set for.
 *
 * <p><b>Why a plate and not a box.</b> This is what Railways and SimuRail both put on the rails: a
 * thin overlay model on the sleepers, read by the driver from the cab. Our machine is a trackside
 * box and cannot be the mark, because a block cannot stand where the rails are - so the mark is
 * drawn by this renderer, at the throat, in the machine's honour.
 *
 * <p><b>The plate lies with the approach track; only the arrow leans.</b> The overlay models this
 * copies are placed on the track node and turn with the rails, so their edges run along the
 * sleepers and it is the indicator inside them that points at a branch. Turning the whole plate to
 * face the branch - which an earlier version did - leaves a square lying diagonally across the
 * sleepers, which reads as a block somebody put down crooked rather than as a sign.
 *
 * <p><b>And the arrow is aimed, not baked.</b> SimuRail's six overlays each carry a fixed indicator
 * angle, which is right only on a turnout whose branch leaves at that angle; a branch here is four
 * to seven degrees at one turnout and thirty at the next. So the arrow is its own quad, turned to
 * the exact heading of the road the points are set for and tinted with that road's colour - the
 * same three colours the hand-held overlay draws its roads in, so the box, the plate and the
 * goggles all name a road the same way.
 */
public class TurnoutPlateRenderer implements BlockEntityRenderer<PointMachineBlockEntity> {

    /**
     * The plate's geometry, taken from the model the other two mods both inherit.
     *
     * <p>{@code create:block/track_overlay/station} is the template Create puts a station marker on
     * the sleepers with, and it is the parent of all six of SimuRail's switch overlays: one element,
     * {@code from [1, 1, 1]} to {@code to [15, 3, 15]} - fourteen sixteenths across, its underside
     * one sixteenth and its top face three sixteenths above the block's own origin.
     *
     * <p><b>Why those numbers and not the node's height.</b> The template is anchored to the
     * <i>trackbed block</i>. Create's sleeper is an obj whose top sits at {@code y = 0.0776} of that
     * same block (read out of {@code create:models/block/track/tie.obj}), so an overlay starting at
     * 1/16 is just under the sleeper's top and one ending at 3/16 clears it by a tenth of a block -
     * which is exactly how the station marker sits. Drawing at {@code node.y + 0.02} instead put the
     * plate inside the sleeper, where nobody can see it.
     */
    private static final float PLATE_BOTTOM = 1f / 16f;

    /** The template's own top face. */
    private static final float PLATE_TOP = 3f / 16f;

    /** Fourteen sixteenths, as the same template has it ({@code 1} to {@code 15}). */
    private static final float PLATE_HALF = 7f / 16f;

    /** One texel of the 32-wide plate, for the edge faces: a plain steel band, not a smeared arrow. */
    private static final float EDGE_U = 1f / 32f;

    /** Enough to keep the arrow out of the plate's own top face, small enough not to float. */
    private static final float ARROW_LIFT = 0.0008f;

    /** The roads' colours, matching {@code PointMachineOverlay}'s rays; see there for why eight. */
    private static final int[] ROAD =
            {0xE8E8E8, 0xF2A53D, 0x45B8C8, 0xC87AE8, 0xF06C9A, 0xFFD24A, 0x8FB8E8, 0xB0D89A};

    public TurnoutPlateRenderer() {
    }

    @Override
    public void render(PointMachineBlockEntity be, float partialTick, PoseStack pose,
                       MultiBufferSource buffer, int packedLight, int packedOverlay) {
        if (be.getLevel() == null) {
            return;
        }
        BlockPos throat = be.switchPos();
        if (throat == null) {
            skipped(be, "this box has no throat");
            return;
        }
        Turnouts.Seat seat = Turnouts.seat(be.getLevel(), throat);
        if (seat == null) {
            skipped(be, "the client's track graph has no node at the throat");
            return;
        }
        List<Turnouts.Exit> roads = Turnouts.exits(seat);
        if (roads.isEmpty()) {
            skipped(be, "the throat's roads could not be read");
            return;
        }
        Vec3 at = Turnouts.world(seat.location());
        if (at == null) {
            skipped(be, "the throat has no position");
            return;
        }
        // Road 0 is the stem - the approach - so its heading is the direction the plate lies in.
        Turnouts.Exit stem = roads.get(0);
        if (stem == null) {
            skipped(be, "the throat has no stem");
            return;
        }
        float plateYaw = heading(stem);

        BlockPos base = be.getBlockPos();
        pose.pushPose();
        // <b>A throat is a node, and a node is a block corner.</b> A track's node sits on the
        // boundary between two track blocks (a straight rail's nodes are one block apart, at
        // integer coordinates), so a plate centred on the node straddles four blocks: half of it in
        // the block the sleepers are under and half over the next, which reads from the cab as a
        // sign dropped beside the track however it is turned. The templates this is modelled on -
        // Create's station marker and SimuRail's switch overlays - are placed on a <i>track block</i>
        // and lie in its middle. So the plate is centred on the middle of the block the throat
        // stands in: half a block along the track from the node, on the sleepers, where a driver
        // looks for it. The height is still the block's floor, because the sixteenths of the
        // template are measured from there.
        double plateX = Math.floor(at.x) + 0.5;
        double plateY = Math.floor(at.y);
        double plateZ = Math.floor(at.z) + 0.5;
        pose.translate(plateX - base.getX(), plateY - base.getY(), plateZ - base.getZ());
        pose.mulPose(com.mojang.math.Axis.YP.rotation(plateYaw));

        // <b>The position of the points, not the request on the box.</b> A turnout no route has
        // claimed still sends a passing train down one of its roads, and this plate used to draw the
        // crossed "no road" for it: the driver read "not set" on the sleepers the wheels were
        // crossing. {@code position} answers with the request when there is one and with the road the
        // last train was given when there is not, so the plate always shows where the points are.
        int held = slotOn(roads, be.shownAt(), be.shown());
        if (held < 0) {
            held = be.target();
        }
        drew(be, held, plateX, plateY, plateZ);
        VertexConsumer plates = buffer.getBuffer(RenderType.entityCutoutNoCull(texture(held)));
        Matrix4f m = pose.last().pose();
        // Top face first: this is the plate a driver reads, and the only face most angles will show.
        face(plates, m, packedLight, 0xFFFFFF, 0, 1, 0,
                -PLATE_HALF, PLATE_TOP, -PLATE_HALF, 0f, 0f,
                -PLATE_HALF, PLATE_TOP, PLATE_HALF, 0f, 1f,
                PLATE_HALF, PLATE_TOP, PLATE_HALF, 1f, 1f,
                PLATE_HALF, PLATE_TOP, -PLATE_HALF, 1f, 0f);
        // Then the two-sixteenths skirt, so the plate reads as a slab on the sleepers from a low
        // angle instead of as a decal floating over them.
        face(plates, m, packedLight, 0xFFFFFF, 0, 0, 1,
                -PLATE_HALF, PLATE_BOTTOM, PLATE_HALF, 0f, 0f,
                PLATE_HALF, PLATE_BOTTOM, PLATE_HALF, EDGE_U, 0f,
                PLATE_HALF, PLATE_TOP, PLATE_HALF, EDGE_U, 1f,
                -PLATE_HALF, PLATE_TOP, PLATE_HALF, 0f, 1f);
        face(plates, m, packedLight, 0xFFFFFF, 0, 0, -1,
                PLATE_HALF, PLATE_BOTTOM, -PLATE_HALF, 0f, 0f,
                -PLATE_HALF, PLATE_BOTTOM, -PLATE_HALF, EDGE_U, 0f,
                -PLATE_HALF, PLATE_TOP, -PLATE_HALF, EDGE_U, 1f,
                PLATE_HALF, PLATE_TOP, -PLATE_HALF, 0f, 1f);
        face(plates, m, packedLight, 0xFFFFFF, 1, 0, 0,
                PLATE_HALF, PLATE_BOTTOM, PLATE_HALF, 0f, 0f,
                PLATE_HALF, PLATE_BOTTOM, -PLATE_HALF, EDGE_U, 0f,
                PLATE_HALF, PLATE_TOP, -PLATE_HALF, EDGE_U, 1f,
                PLATE_HALF, PLATE_TOP, PLATE_HALF, 0f, 1f);
        face(plates, m, packedLight, 0xFFFFFF, -1, 0, 0,
                -PLATE_HALF, PLATE_BOTTOM, -PLATE_HALF, 0f, 0f,
                -PLATE_HALF, PLATE_BOTTOM, PLATE_HALF, EDGE_U, 0f,
                -PLATE_HALF, PLATE_TOP, PLATE_HALF, EDGE_U, 1f,
                -PLATE_HALF, PLATE_TOP, -PLATE_HALF, 0f, 1f);

        // <b>The position of the points, not the request on the box.</b> A turnout no route has
        // claimed still sends a passing train down one of its roads, and this plate used to draw the
        // crossed "no road" for it: the driver read "not set" on the sleepers the wheels were
        // crossing. {@code position} answers with the request when there is one and with the road the
        // last train was given when there is not, so the plate always shows where the points are.
        if (held >= 0 && held < roads.size()) {
            Turnouts.Exit road = roads.get(held);
            if (road != null) {
                int tint = ROAD[Math.min(held, ROAD.length - 1)];
                pose.pushPose();
                pose.translate(0, ARROW_LIFT, 0);
                pose.mulPose(com.mojang.math.Axis.YP.rotation(heading(road) - plateYaw));
                VertexConsumer arrows = buffer.getBuffer(RenderType.entityCutoutNoCull(ARROW));
                Matrix4f am = pose.last().pose();
                face(arrows, am, packedLight, tint, 0, 1, 0,
                        -PLATE_HALF, PLATE_TOP, -PLATE_HALF, 0f, 0f,
                        -PLATE_HALF, PLATE_TOP, PLATE_HALF, 0f, 1f,
                        PLATE_HALF, PLATE_TOP, PLATE_HALF, 1f, 1f,
                        PLATE_HALF, PLATE_TOP, -PLATE_HALF, 1f, 0f);
                pose.popPose();
            }
        }
        pose.popPose();
    }

    /** The yaw that aims a texture's "up" (which is -Z) along a road's heading. */
    private static float heading(Turnouts.Exit road) {
        return (float) Math.atan2(-road.dirX(), -road.dirZ());
    }

    /**
     * The slot this machine's road occupies in <i>this</i> side's three roads, found by node.
     *
     * <p><b>Because a road number is only meaningful beside the enumeration that produced it.</b>
     * The server resolves {@code shown} against its copy of the graph; this renderer has a copy of
     * its own, and the two agree except while one of them is being rebuilt. Reading the number
     * blind then aims the arrow down a different branch than the one the panel names - a plate that
     * contradicts the box beside it, with no fault reported anywhere. The node the server sent is
     * the same piece of track in both enumerations, so it is what the arrow is aimed by; the number
     * is only the fallback for a client that cannot find it at all.
     */
    private static int slotOn(List<Turnouts.Exit> roads, BlockPos at, int fallback) {
        if (at != null) {
            for (int i = 0; i < roads.size(); i++) {
                Turnouts.Exit exit = roads.get(i);
                if (exit != null && at.equals(Turnouts.blockOf(exit.node()))) {
                    return i;
                }
            }
        }
        return fallback;
    }

    /**
     * One line the first time the plate cannot be drawn, per machine.
     *
     * <p><b>Because "the plate is not there" has five different causes and one appearance.</b> A box
     * with no throat, a client whose track graph has not arrived, a throat whose roads cannot be
     * read, a node with no position and a throat with no stem all end in the same silence, and the
     * only way to tell them apart from outside the game is a line in the log. The same reasoning as
     * the start-up self-test on the steering hook: silence is not evidence, and a session spent
     * guessing at it is a session wasted.
     */
    private static void skipped(PointMachineBlockEntity be, String why) {
        if (be.getLevel() == null || !TOLD.add(be.getBlockPos().asLong())) {
            return;
        }
        CreateRailwayEngineering.LOGGER.info(
                "[create_railway_engineering] turnout plate not drawn at {}: {}",
                be.getBlockPos().toShortString(), why);
    }

    /** Machines whose failure has already been named, so the log gets one line each and no more. */
    private static final java.util.Set<Long> TOLD = java.util.concurrent.ConcurrentHashMap.newKeySet();

    /** The same, once each, for a plate that was drawn - so the other side of the question is too. */
    private static void drew(PointMachineBlockEntity be, int held, double x, double y, double z) {
        if (!DRAWN.add(be.getBlockPos().asLong())) {
            return;
        }
        CreateRailwayEngineering.LOGGER.info(
                "[create_railway_engineering] turnout plate drawn for {} at {}, road {}",
                be.getBlockPos().toShortString(),
                String.format(java.util.Locale.ROOT, "%.2f %.2f %.2f", x, y, z),
                held);
    }

    private static final java.util.Set<Long> DRAWN = java.util.concurrent.ConcurrentHashMap.newKeySet();

    private static void face(VertexConsumer vc, Matrix4f m, int packedLight, int rgb,
                             float nx, float ny, float nz,
                             float x0, float y0, float z0, float u0, float v0,
                             float x1, float y1, float z1, float u1, float v1,
                             float x2, float y2, float z2, float u2, float v2,
                             float x3, float y3, float z3, float u3, float v3) {
        int r = (rgb >> 16) & 0xFF;
        int g = (rgb >> 8) & 0xFF;
        int b = rgb & 0xFF;
        vc.addVertex(m, x0, y0, z0).setColor(r, g, b, 255).setUv(u0, v0)
                .setOverlay(OverlayTexture.NO_OVERLAY).setLight(packedLight).setNormal(nx, ny, nz);
        vc.addVertex(m, x1, y1, z1).setColor(r, g, b, 255).setUv(u1, v1)
                .setOverlay(OverlayTexture.NO_OVERLAY).setLight(packedLight).setNormal(nx, ny, nz);
        vc.addVertex(m, x2, y2, z2).setColor(r, g, b, 255).setUv(u2, v2)
                .setOverlay(OverlayTexture.NO_OVERLAY).setLight(packedLight).setNormal(nx, ny, nz);
        vc.addVertex(m, x3, y3, z3).setColor(r, g, b, 255).setUv(u3, v3)
                .setOverlay(OverlayTexture.NO_OVERLAY).setLight(packedLight).setNormal(nx, ny, nz);
    }

    /**
     * The plate's reach, not the machine's cube.
     *
     * <p><b>A world-space box, which is what the game asks for.</b> NeoForge culls a block entity
     * with {@code Frustum.isVisible(renderer.getRenderBoundingBox(be))} - see
     * {@code ClientHooks.isBlockEntityRendererVisible} - and the default it replaces is
     * {@code new AABB(be.getBlockPos())}, the machine's own cube in world coordinates. This used to
     * return a box built around the <i>origin</i>, so the frustum test was asking whether world
     * (0,0,0) was on screen: on a railway a few hundred blocks out, that is almost never, and the
     * plate appeared only when the camera swung through the origin's direction - the flash the
     * driver saw while a train went by.
     *
     * <p>The plate is drawn at the throat, up to eight blocks from the block that owns it, so the
     * box has to cover that distance; a machine's own cube would drop the plate the moment the
     * machine - not the throat - left the view, which is exactly when a driver is looking at the
     * points.
     */
    @Override
    public AABB getRenderBoundingBox(PointMachineBlockEntity be) {
        return new AABB(be.getBlockPos()).inflate(10.0);
    }

    private static final ResourceLocation ARROW = texture("arrow");

    /**
     * The plate a given state wears: the plain steel one, or the crossed one for "no road".
     *
     * <p>The crossed one is {@code turnout_plate_none.png}, not {@code turnout_none.png}: the
     * generator names all three files {@code turnout_plate*}, and asking for a name it does not
     * write is not a missing texture in the log alone - the game draws the black-and-magenta
     * checkerboard over the sleepers.
     */
    private static ResourceLocation texture(int held) {
        return texture(held < 0 ? "plate_none" : "plate");
    }

    private static ResourceLocation texture(String name) {
        return ResourceLocation.fromNamespaceAndPath(CreateRailwayEngineering.MODID,
                "textures/block/turnout_plate/turnout_" + name + ".png");
    }
}
