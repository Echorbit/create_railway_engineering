package com.echorbit.railwayengineering.network;

import com.echorbit.railwayengineering.CreateRailwayEngineering;
import com.echorbit.railwayengineering.client.DispatchPanelCache;
import net.minecraft.core.BlockPos;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;
import net.neoforged.neoforge.network.handling.IPayloadContext;

/**
 * The track picture of one dispatch wall, sent when it changes.
 *
 * <p><b>Not block entity data.</b> The picture is tens of kilobytes and changes when somebody lays
 * track, while the cells' own update tags are small and travel on every neighbour change. Keeping
 * them apart means placing a cell does not drag the whole yard through the wire, and the picture
 * reaches clients standing in front of the wall rather than every client that has a chunk loaded.
 *
 * <p>Keyed by the wall's origin, because that is what every cell in it already agrees on.
 */
public record DispatchGeometryPayload(BlockPos origin, byte[] data) implements CustomPacketPayload {

    public static final Type<DispatchGeometryPayload> TYPE = new Type<>(
            ResourceLocation.fromNamespaceAndPath(CreateRailwayEngineering.MODID, "dispatch_geometry"));

    public static final StreamCodec<RegistryFriendlyByteBuf, DispatchGeometryPayload> CODEC =
            StreamCodec.composite(
                    BlockPos.STREAM_CODEC, DispatchGeometryPayload::origin,
                    ByteBufCodecs.BYTE_ARRAY, DispatchGeometryPayload::data,
                    DispatchGeometryPayload::new);

    @Override
    public Type<? extends CustomPacketPayload> type() {
        return TYPE;
    }

    public static void handle(DispatchGeometryPayload payload, IPayloadContext context) {
        context.enqueueWork(() -> DispatchPanelCache.putGeometry(payload.origin(), payload.data()));
    }
}
