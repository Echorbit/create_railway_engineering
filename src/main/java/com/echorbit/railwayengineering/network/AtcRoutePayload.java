package com.echorbit.railwayengineering.network;

import com.echorbit.railwayengineering.CreateRailwayEngineering;
import com.echorbit.railwayengineering.logic.rail.TrackRoute;
import com.echorbit.railwayengineering.menu.AtcMenu;
import java.util.ArrayList;
import java.util.List;
import net.minecraft.core.BlockPos;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;
import net.neoforged.neoforge.network.handling.IPayloadContext;

/**
 * The ways to a station, or the reason there are none, for a window that asked for them.
 *
 * <p><b>Sent per window, not to everyone near the block.</b> A plan belongs to the person who made
 * it: two dispatchers can be looking at the same unit with two different destinations in mind, and
 * a route in block entity data would have them overwriting each other's.
 *
 * <p><b>More than one way, in one packet.</b> They are answers to one question, and a window that
 * received them one at a time would draw a list that grows under the reader's hand - and, worse,
 * would have to pair each arriving way with the question it belongs to. One question, one packet,
 * one list.
 *
 * <p><b>Positions travel as offsets from the picture's origin.</b> A route can run further than the
 * captured picture; what it cannot do is be measured from somewhere the client does not know. The
 * origin rides with the route, and the client turns every point back into world coordinates the
 * moment it arrives, so a later picture re-cut cannot displace a line that is already drawn.
 *
 * <p><b>The chosen index travels too.</b> It is one number and it is not deducible: the server sends
 * the same list back after a reader switches ways, so a window that reset its highlight to the first
 * entry would put itself on a line the train is not following - which is what it did, and why a press
 * on the second way looked ignored while the plan behind the window had already changed.
 */
public record AtcRoutePayload(BlockPos pos, int originX, int originZ, String goal, int chosen,
                              List<byte[]> routes) implements CustomPacketPayload {

    public static final Type<AtcRoutePayload> TYPE = new Type<>(
            ResourceLocation.fromNamespaceAndPath(CreateRailwayEngineering.MODID, "atc_route"));

    /** More than any window offers; a longer list than this is a packet to distrust. */
    private static final int MAX_ROUTES = 16;

    /**
     * Written by hand rather than composed.
     *
     * <p>A list of byte arrays has no composite form worth the indirection: the count is written
     * once and read once, and the loop that does it is clearer than the nested codecs that would say
     * the same thing.
     */
    public static final StreamCodec<RegistryFriendlyByteBuf, AtcRoutePayload> CODEC =
            StreamCodec.of((buffer, payload) -> {
                BlockPos.STREAM_CODEC.encode(buffer, payload.pos());
                buffer.writeVarInt(payload.originX());
                buffer.writeVarInt(payload.originZ());
                buffer.writeUtf(payload.goal(), 160);
                buffer.writeVarInt(payload.chosen());
                buffer.writeVarInt(payload.routes().size());
                for (byte[] route : payload.routes()) {
                    buffer.writeByteArray(route);
                }
            }, buffer -> {
                BlockPos pos = BlockPos.STREAM_CODEC.decode(buffer);
                int originX = buffer.readVarInt();
                int originZ = buffer.readVarInt();
                String goal = buffer.readUtf(160);
                int chosen = buffer.readVarInt();
                int count = buffer.readVarInt();
                if (count < 0 || count > MAX_ROUTES) {
                    return new AtcRoutePayload(pos, originX, originZ, goal, chosen, List.of());
                }
                List<byte[]> routes = new ArrayList<>(count);
                for (int i = 0; i < count; i++) {
                    routes.add(buffer.readByteArray());
                }
                return new AtcRoutePayload(pos, originX, originZ, goal, chosen,
                        List.copyOf(routes));
            });

    @Override
    public Type<? extends CustomPacketPayload> type() {
        return TYPE;
    }

    public static AtcRoutePayload of(BlockPos pos, int originX, int originZ, String goal, int chosen,
                                     List<TrackRoute> routes) {
        List<byte[]> packed = new ArrayList<>(routes.size());
        for (TrackRoute route : routes) {
            packed.add(route.encode(originX, originZ));
        }
        return new AtcRoutePayload(pos, originX, originZ, goal, chosen, List.copyOf(packed));
    }

    public static void handle(AtcRoutePayload payload, IPayloadContext context) {
        context.enqueueWork(() -> {
            if (context.player().containerMenu instanceof AtcMenu menu
                    && menu.pos().equals(payload.pos())) {
                List<TrackRoute> routes = new ArrayList<>(payload.routes().size());
                for (byte[] packed : payload.routes()) {
                    routes.add(TrackRoute.decode(packed, payload.originX(), payload.originZ()));
                }
                menu.acceptRoutes(List.copyOf(routes), payload.goal(), payload.chosen());
            }
        });
    }
}
