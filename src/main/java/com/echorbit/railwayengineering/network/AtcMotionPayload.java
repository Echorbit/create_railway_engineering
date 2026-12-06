package com.echorbit.railwayengineering.network;

import com.echorbit.railwayengineering.CreateRailwayEngineering;
import net.minecraft.core.BlockPos;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;
import net.neoforged.neoforge.network.handling.IPayloadContext;

/**
 * Where the train is and which way it is running, a few ticks at a time.
 *
 * <p><b>Why this is not block entity data.</b> Every other field this unit owns travels in its
 * update tag, and that tag carries the whole track picture - half a kilobyte that has to be
 * re-sent with each update. So updates were only worth making every thirty-two blocks of travel,
 * which is exactly why the desk's map lagged a moving train: the marker sat where the train had
 * been two hundred ticks ago, then jumped. A position is forty bytes; sending it on its own lets it
 * arrive ten times a second without touching the picture.
 *
 * <p>Floats, not ints, for the same reason: a block of quantisation is a block of visible jump at
 * the scale the desk is read at.
 */
public record AtcMotionPayload(BlockPos pos, float x, float z, float headX, float headZ)
        implements CustomPacketPayload {

    public static final Type<AtcMotionPayload> TYPE = new Type<>(
            ResourceLocation.fromNamespaceAndPath(CreateRailwayEngineering.MODID, "atc_motion"));

    public static final StreamCodec<RegistryFriendlyByteBuf, AtcMotionPayload> CODEC =
            StreamCodec.composite(
                    BlockPos.STREAM_CODEC, AtcMotionPayload::pos,
                    ByteBufCodecs.FLOAT, AtcMotionPayload::x,
                    ByteBufCodecs.FLOAT, AtcMotionPayload::z,
                    ByteBufCodecs.FLOAT, AtcMotionPayload::headX,
                    ByteBufCodecs.FLOAT, AtcMotionPayload::headZ,
                    AtcMotionPayload::new);

    @Override
    public Type<? extends CustomPacketPayload> type() {
        return TYPE;
    }

    public static void handle(AtcMotionPayload payload, IPayloadContext context) {
        context.enqueueWork(() -> com.echorbit.railwayengineering.client.AtcMotionCache.put(
                payload.pos(), payload.x(), payload.z(), payload.headX(), payload.headZ()));
    }
}
