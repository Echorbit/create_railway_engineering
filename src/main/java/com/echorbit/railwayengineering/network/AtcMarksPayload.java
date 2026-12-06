package com.echorbit.railwayengineering.network;

import com.echorbit.railwayengineering.CreateRailwayEngineering;
import com.echorbit.railwayengineering.menu.AtcMenu;
import net.minecraft.core.BlockPos;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;
import net.neoforged.neoforge.network.handling.IPayloadContext;

/**
 * The states of the marks already on an open window's picture.
 *
 * <p><b>Why this is not part of the picture.</b> A switch changes when a lever is pulled and a
 * section changes with every wheel that rolls over it, while the picture is re-cut only when the
 * train has covered a third of its radius or the track was edited. Carrying the states with the
 * picture would leave the window showing where the points stood half a minute ago; carrying them
 * separately is a few dozen bytes against a few kilobytes.
 *
 * <p><b>Indexed, not located.</b> The bytes are one per mark, in the order the picture wrote them,
 * so the window needs no lookup and no agreement about rounding: mark {@code i} is byte {@code i}.
 * A picture that has been replaced since the states were cut is a different set of marks, and the
 * window drops a payload whose length does not match what it holds rather than painting a state on
 * the wrong switch.
 */
public record AtcMarksPayload(BlockPos pos, byte[] aspects) implements CustomPacketPayload {

    public static final Type<AtcMarksPayload> TYPE = new Type<>(
            ResourceLocation.fromNamespaceAndPath(CreateRailwayEngineering.MODID, "atc_marks"));

    public static final StreamCodec<RegistryFriendlyByteBuf, AtcMarksPayload> CODEC =
            StreamCodec.composite(
                    BlockPos.STREAM_CODEC, AtcMarksPayload::pos,
                    ByteBufCodecs.BYTE_ARRAY, AtcMarksPayload::aspects,
                    AtcMarksPayload::new);

    @Override
    public Type<? extends CustomPacketPayload> type() {
        return TYPE;
    }

    public static void handle(AtcMarksPayload payload, IPayloadContext context) {
        context.enqueueWork(() -> {
            if (context.player().containerMenu instanceof AtcMenu menu
                    && menu.pos().equals(payload.pos())) {
                menu.acceptAspects(payload.aspects());
            }
        });
    }
}
