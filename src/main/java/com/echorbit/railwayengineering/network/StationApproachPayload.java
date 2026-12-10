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
 * "Which named stop is this train coming up to", five times a second.
 *
 * <p><b>Why the console sends it rather than the marker.</b> A stop marker is a passive sign now: it
 * does not know which trains are near it, and asking it would mean every marker in the world walking
 * its neighbourhood every tick. The console already has the train's position every fifth tick for
 * its own readouts, and the station index is an index on the graph the train is standing on, so the
 * one entity that knows both halves answers.
 *
 * <p><b>Signed distance, not a flag.</b> {@code along} is how far the train still has to run,
 * measured along the direction of travel; negative means it has gone past. A sign costs nothing to
 * carry and lets the notice say "past" on the tick the train overruns, without a second field the
 * two sides have to keep in step. An empty name means "nothing near": the console is the only thing
 * that knows when to take the notice down, so it has to be able to say so.
 */
public record StationApproachPayload(BlockPos pos, String name, int lane, int lanes, float along)
        implements CustomPacketPayload {

    public static final Type<StationApproachPayload> TYPE = new Type<>(
            ResourceLocation.fromNamespaceAndPath(CreateRailwayEngineering.MODID,
                    "station_approach"));

    public static final StreamCodec<RegistryFriendlyByteBuf, StationApproachPayload> CODEC =
            StreamCodec.composite(
                    BlockPos.STREAM_CODEC, StationApproachPayload::pos,
                    ByteBufCodecs.stringUtf8(48), StationApproachPayload::name,
                    ByteBufCodecs.VAR_INT, StationApproachPayload::lane,
                    // How many roads the station has, so the notice can say "2 of 4" instead of
                    // "lane 2" - a driver reading "lane 1" at a three-road station has no way to
                    // tell whether that is the first road of three or the only one.
                    ByteBufCodecs.VAR_INT, StationApproachPayload::lanes,
                    ByteBufCodecs.FLOAT, StationApproachPayload::along,
                    StationApproachPayload::new);

    @Override
    public Type<? extends CustomPacketPayload> type() {
        return TYPE;
    }

    public static void handle(StationApproachPayload payload, IPayloadContext context) {
        context.enqueueWork(() -> com.echorbit.railwayengineering.client.ApproachNotice.put(
                payload.pos(), payload.name(), payload.lane(), payload.lanes(), payload.along()));
    }
}
