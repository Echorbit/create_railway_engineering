package com.echorbit.railwayengineering.network;

import com.echorbit.railwayengineering.CreateRailwayEngineering;
import com.echorbit.railwayengineering.logic.rail.TrackRoute;
import com.echorbit.railwayengineering.menu.AtcMenu;
import net.minecraft.core.BlockPos;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;
import net.neoforged.neoforge.network.handling.IPayloadContext;

/**
 * A planned route, or the reason there is not one, for a window that asked for it.
 *
 * <p><b>Sent per window, not to everyone near the block.</b> A plan belongs to the person who made
 * it: two dispatchers can be looking at the same unit with two different destinations in mind, and
 * a route in block entity data would have them overwriting each other's.
 *
 * <p><b>Positions travel as offsets from the picture's origin.</b> A route can run further than the
 * captured picture; what it cannot do is be measured from somewhere the client does not know. The
 * origin rides with the route, and the client turns every point back into world coordinates the
 * moment it arrives, so a later picture re-cut cannot displace a line that is already drawn.
 */
public record AtcRoutePayload(BlockPos pos, int originX, int originZ, String goal, byte[] route)
        implements CustomPacketPayload {

    public static final Type<AtcRoutePayload> TYPE = new Type<>(
            ResourceLocation.fromNamespaceAndPath(CreateRailwayEngineering.MODID, "atc_route"));

    public static final StreamCodec<RegistryFriendlyByteBuf, AtcRoutePayload> CODEC =
            StreamCodec.composite(
                    BlockPos.STREAM_CODEC, AtcRoutePayload::pos,
                    ByteBufCodecs.VAR_INT, AtcRoutePayload::originX,
                    ByteBufCodecs.VAR_INT, AtcRoutePayload::originZ,
                    ByteBufCodecs.stringUtf8(160), AtcRoutePayload::goal,
                    ByteBufCodecs.BYTE_ARRAY, AtcRoutePayload::route,
                    AtcRoutePayload::new);

    @Override
    public Type<? extends CustomPacketPayload> type() {
        return TYPE;
    }

    public static AtcRoutePayload of(BlockPos pos, int originX, int originZ, String goal,
                                     TrackRoute route) {
        return new AtcRoutePayload(pos, originX, originZ, goal, route.encode(originX, originZ));
    }

    public static void handle(AtcRoutePayload payload, IPayloadContext context) {
        context.enqueueWork(() -> {
            if (context.player().containerMenu instanceof AtcMenu menu
                    && menu.pos().equals(payload.pos())) {
                menu.acceptRoute(TrackRoute.decode(payload.route(), payload.originX(),
                        payload.originZ()), payload.goal());
            }
        });
    }
}
