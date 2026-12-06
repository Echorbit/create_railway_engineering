package com.echorbit.railwayengineering.network;

import com.echorbit.railwayengineering.CreateRailwayEngineering;
import com.echorbit.railwayengineering.logic.rail.RouteMap;
import com.echorbit.railwayengineering.menu.AtcMenu;
import net.minecraft.core.BlockPos;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;
import net.neoforged.neoforge.network.handling.IPayloadContext;

/**
 * A newly cut picture for an ATC window that is already open.
 *
 * <p><b>Why the picture is not block entity data.</b> The unit mirrors its picture to whichever
 * clients are near the block, which is right for the thumbnail on the desk - it is drawn by a block
 * entity renderer that exists wherever the block does. The window is different: it can be open on a
 * player a thousand blocks away, and what it needs is the picture as it was re-cut around the train,
 * which is the same bytes but a different question. So the menu pushes it to its own reader.
 *
 * <p><b>Origin included, deliberately.</b> Segments alone are meaningless: they are offsets from
 * wherever the picture was cut, and a client holding a new picture with an old origin would draw the
 * railway displaced by the distance the train travelled between the two. One packet carries one
 * consistent fact.
 *
 * <p><b>Rare, not every tick.</b> Ten to twenty of these a second would be a train-length of
 * bandwidth spent redrawing track that has not changed. The unit re-cuts when the train has covered
 * a third of the radius, or when the track near it was edited; between those, the window slides the
 * picture it already has.
 */
public record AtcMapPayload(BlockPos pos, int originX, int originZ, byte[] map, byte[] stations,
                            byte[] cars, byte[] marks) implements CustomPacketPayload {

    public static final Type<AtcMapPayload> TYPE = new Type<>(
            ResourceLocation.fromNamespaceAndPath(CreateRailwayEngineering.MODID, "atc_map"));

    /**
     * Written by hand rather than composed.
     *
     * <p>{@code StreamCodec.composite} stops at six fields, and this payload already had six before
     * the marks were added. The layout is read back in the order it is written, which is the same
     * order the record is declared in.
     */
    public static final StreamCodec<RegistryFriendlyByteBuf, AtcMapPayload> CODEC =
            StreamCodec.of((buf, value) -> {
                buf.writeBlockPos(value.pos());
                buf.writeVarInt(value.originX());
                buf.writeVarInt(value.originZ());
                buf.writeByteArray(value.map());
                buf.writeByteArray(value.stations());
                buf.writeByteArray(value.cars());
                buf.writeByteArray(value.marks() == null ? new byte[0] : value.marks());
            }, buf -> new AtcMapPayload(buf.readBlockPos(), buf.readVarInt(), buf.readVarInt(),
                    buf.readByteArray(), buf.readByteArray(), buf.readByteArray(),
                    buf.readByteArray()));

    @Override
    public Type<? extends CustomPacketPayload> type() {
        return TYPE;
    }

    /**
     * Hand the picture to whichever window is open on the unit it was cut for.
     *
     * <p>The menu is found through the player's own container rather than through the screen: the
     * menu is the thing that holds the picture, and the screen reads it every frame, so a screen
     * that is opening or resizing cannot be out of step with it.
     */
    public static void handle(AtcMapPayload payload, IPayloadContext context) {
        context.enqueueWork(() -> {
            if (context.player().containerMenu instanceof AtcMenu menu
                    && menu.pos().equals(payload.pos())) {
                menu.acceptMap(payload.map(), RouteMap.decodeStations(payload.stations()),
                        RouteMap.decodeCars(payload.cars()), RouteMap.decodeMarks(payload.marks()),
                        payload.originX(), payload.originZ());
            }
        });
    }
}
