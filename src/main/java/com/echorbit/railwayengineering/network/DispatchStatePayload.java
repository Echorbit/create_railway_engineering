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
 * The moving part of a dispatch wall: trains, block colours, clock and selection.
 *
 * <p>A few hundred bytes four times a second, which is what makes a train crawl across the panel
 * instead of jumping once a second. The picture it is drawn on arrives separately and stays put.
 */
public record DispatchStatePayload(BlockPos origin, byte[] data) implements CustomPacketPayload {

    public static final Type<DispatchStatePayload> TYPE = new Type<>(
            ResourceLocation.fromNamespaceAndPath(CreateRailwayEngineering.MODID, "dispatch_state"));

    public static final StreamCodec<RegistryFriendlyByteBuf, DispatchStatePayload> CODEC =
            StreamCodec.composite(
                    BlockPos.STREAM_CODEC, DispatchStatePayload::origin,
                    ByteBufCodecs.BYTE_ARRAY, DispatchStatePayload::data,
                    DispatchStatePayload::new);

    @Override
    public Type<? extends CustomPacketPayload> type() {
        return TYPE;
    }

    public static void handle(DispatchStatePayload payload, IPayloadContext context) {
        context.enqueueWork(() -> DispatchPanelCache.putState(payload.origin(), payload.data()));
    }
}
