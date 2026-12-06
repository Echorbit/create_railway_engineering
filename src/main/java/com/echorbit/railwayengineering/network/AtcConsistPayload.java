package com.echorbit.railwayengineering.network;

import com.echorbit.railwayengineering.CreateRailwayEngineering;
import com.echorbit.railwayengineering.client.AtcConsistCache;
import java.util.List;
import net.minecraft.core.BlockPos;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;
import net.neoforged.neoforge.network.handling.IPayloadContext;

/**
 * Every car in this unit's train, front to back, as the lead's window lists them.
 *
 * <p><b>The whole train, not just the engines.</b> A dispatcher looking at a rake of eight wagons
 * and two locomotives is asking two questions at once - which of these is pulling, and which of
 * these is dead weight - and a list of engines answers only the first. So every car appears, engine
 * or not, with a kind that says which it is.
 *
 * <p><b>What a kind means.</b> {@code 3} is the lead: the engine whose console is answering, which
 * cannot be switched out from its own window. {@code 1} is a helper that is switched in, {@code 2}
 * a helper switched out, {@code 0} a car with no locomotive in it at all, and {@code 4} an engine
 * whose drive line does not reach its wheels - a cab on a wagon. Only {@code 1} and {@code 2} can be
 * acted on; {@code 4} has nothing to switch in, and the server decides that again for itself rather
 * than trusting the kind it sent.
 *
 * <p><b>A third list says how hard each engine is working.</b> A kind is a configuration and it
 * changes when somebody presses a switch; the load is a measurement and it changes by the tick. They
 * travel together because they are read together - "switched in" beside "and delivering nothing" is
 * the pair of readings a fitter needs, and one without the other is a guess.
 *
 * <p><b>The load is a percentage of the engine's own capacity</b>, {@code 0} for a wagon and {@code
 * 0} for an engine that is turning but carrying nothing. It is a ratio rather than a number of
 * stress units because stress units mean nothing to a reader, while "this engine is at its limit"
 * means exactly one thing.
 *
 * <p><b>A fourth list says which cars the brake does not reach.</b> A kind describes a machine's
 * power; brake isolation is a separate switch and a separate question - an engine cut out of the
 * pipe may still be pulling, and one that pulls nothing may still brake - so it travels as its own
 * column rather than as another kind, which would have had to enumerate combinations.
 *
 * <p>Parallel lists rather than a list of records: fixed shape, small, and a flat codec keeps a
 * packet sent twice a second free of nested-type negotiation. The client must not reorder them - a
 * command travels back as an index.
 *
 * <p>Cached on the client beside the window rather than inside the block entity, for the reason
 * {@code AtcMotionCache} gives: the packet's coordinates are a plot's, and looking the entity up by
 * them is a coin toss.
 */
public record AtcConsistPayload(BlockPos pos, List<String> names, List<Byte> kinds,
                                List<Byte> loads, List<Byte> brakes)
        implements CustomPacketPayload {

    public static final Type<AtcConsistPayload> TYPE = new Type<>(
            ResourceLocation.fromNamespaceAndPath(CreateRailwayEngineering.MODID, "atc_consist"));

    /** A train long enough to need more cars than this is a train nobody can see the end of. */
    private static final int MAX_CARS = 64;

    /** A car with no locomotive in it. */
    public static final byte WAGON = 0;

    /** A locomotive that is switched in and pulling with the lead. */
    public static final byte HELPER = 1;

    /** A locomotive whose traction is switched out: an engine being carried as a wagon. */
    public static final byte HELPER_CUT = 2;

    /** The locomotive whose console is answering: the lead, which cannot switch itself out here. */
    public static final byte LEAD = 3;

    /** A locomotive with a cab but no drive line behind it: a wagon with a desk in it. */
    public static final byte HELPER_DEAD = 4;

    public static final StreamCodec<RegistryFriendlyByteBuf, AtcConsistPayload> CODEC =
            StreamCodec.composite(
                    BlockPos.STREAM_CODEC, AtcConsistPayload::pos,
                    ByteBufCodecs.stringUtf8(64).apply(ByteBufCodecs.list(MAX_CARS)),
                    AtcConsistPayload::names,
                    ByteBufCodecs.BYTE.apply(ByteBufCodecs.list(MAX_CARS)),
                    AtcConsistPayload::kinds,
                    ByteBufCodecs.BYTE.apply(ByteBufCodecs.list(MAX_CARS)),
                    AtcConsistPayload::loads,
                    ByteBufCodecs.BYTE.apply(ByteBufCodecs.list(MAX_CARS)),
                    AtcConsistPayload::brakes,
                    AtcConsistPayload::new);

    @Override
    public Type<? extends CustomPacketPayload> type() {
        return TYPE;
    }

    public static void handle(AtcConsistPayload payload, IPayloadContext context) {
        context.enqueueWork(() -> AtcConsistCache.put(payload.pos(), payload.names(),
                payload.kinds(), payload.loads(), payload.brakes()));
    }
}
