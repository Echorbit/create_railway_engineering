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
 * <p><b>Six states, named like SimuRail's overlays.</b> {@code none}, {@code 3way_straight},
 * {@code 3way_left}, {@code 3way_right}, {@code left_straight}, {@code left_turn} - a three-road
 * throat uses the {@code 3way_} set, a two-road one the {@code left_} pair. Which road is set comes
 * from the machine's own field, not from the graph: Create only resends a graph when it changes, and
 * a road written by an ATC unit after the client joined need not be in the client's copy.
 *
 * <p><b>The plate is turned to the road, not the road to the plate.</b> Every texture has the same
 * arrow pointing "up"; the yaw here aims that up along the road the points are set for. A branch
 * angle is different at every turnout - these are four to seven degrees apart in one place and
 * thirty in another - so a texture with a fixed angled arrow would be wrong almost everywhere.
 */
public class TurnoutPlateRenderer implements BlockEntityRenderer<PointMachineBlockEntity> {

    private static final double HALF = 0.5;

    /** Just above the sleepers, and above them enough not to shimmer against the rail base. */
    private static final float LIFT = 0.02f;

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
            return;
        }
        Turnouts.Seat seat = Turnouts.seat(be.getLevel(), throat);
        if (seat == null) {
            return;
        }
        List<Turnouts.Exit> roads = Turnouts.exits(seat);
        if (roads.isEmpty()) {
            return;
        }
        Vec3 at = Turnouts.world(seat.location());
        if (at == null) {
            return;
        }
        int held = be.target();
        ResourceLocation texture = texture(roads.size(), held);
        // The road the arrow follows: the set one when there is one, the road the throat leads away
        // along otherwise. A plate that points nowhere would read as a fault.
        int along = held >= 0 && held < roads.size() ? held : 0;
        Turnouts.Exit road = roads.get(along);
        if (road == null) {
            return;
        }
        double dx = road.dirX();
        double dz = road.dirZ();
        float yaw = (float) Math.atan2(-dx, -dz);

        BlockPos base = be.getBlockPos();
        pose.pushPose();
        pose.translate(at.x - base.getX(), at.y - base.getY() + LIFT, at.z - base.getZ());
        pose.mulPose(com.mojang.math.Axis.YP.rotation(yaw));

        VertexConsumer vc = buffer.getBuffer(RenderType.entityCutoutNoCull(texture));
        Matrix4f matrix = pose.last().pose();
        // One horizontal quad, centred on the throat and a block across, which is the size the
        // other two mods' switch plates cover on the sleepers.
        vc.addVertex(matrix, (float) -HALF, 0, (float) -HALF)
                .setColor(255, 255, 255, 255).setUv(0, 0)
                .setOverlay(OverlayTexture.NO_OVERLAY).setLight(packedLight)
                .setNormal(0, 1, 0);
        vc.addVertex(matrix, (float) -HALF, 0, (float) HALF)
                .setColor(255, 255, 255, 255).setUv(0, 1)
                .setOverlay(OverlayTexture.NO_OVERLAY).setLight(packedLight)
                .setNormal(0, 1, 0);
        vc.addVertex(matrix, (float) HALF, 0, (float) HALF)
                .setColor(255, 255, 255, 255).setUv(1, 1)
                .setOverlay(OverlayTexture.NO_OVERLAY).setLight(packedLight)
                .setNormal(0, 1, 0);
        vc.addVertex(matrix, (float) HALF, 0, (float) -HALF)
                .setColor(255, 255, 255, 255).setUv(1, 0)
                .setOverlay(OverlayTexture.NO_OVERLAY).setLight(packedLight)
                .setNormal(0, 1, 0);
        pose.popPose();
    }

    /**
     * The plate's reach, not the machine's cube.
     *
     * <p>The plate is drawn at the throat, up to eight blocks from the block that owns it. Culling is
     * decided from the block entity's own frustum test, so without this box the plate disappears the
     * moment the machine - not the throat - leaves the view, which is exactly when a driver is
     * looking at the points.
     */
    @Override
    public net.minecraft.world.phys.AABB getRenderBoundingBox(PointMachineBlockEntity be) {
        double reach = 10.0;
        return new net.minecraft.world.phys.AABB(-reach, -reach, -reach,
                reach + 1, reach + 1, reach + 1);
    }

    /** The overlay SimuRail would have chosen for the same state. */
    private static ResourceLocation texture(int roads, int held) {
        String name;
        if (held < 0 || held > 2) {
            name = "none";
        } else if (roads >= 3) {
            name = switch (held) {
                case 0 -> "3way_straight";
                case 1 -> "3way_left";
                default -> "3way_right";
            };
        } else {
            name = held == 0 ? "left_straight" : "left_turn";
        }
        return ResourceLocation.fromNamespaceAndPath(CreateRailwayEngineering.MODID,
                "textures/block/turnout_plate/turnout_plate_" + name + ".png");
    }
}
