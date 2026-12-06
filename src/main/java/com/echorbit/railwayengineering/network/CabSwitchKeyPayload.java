package com.echorbit.railwayengineering.network;

import com.echorbit.railwayengineering.CreateRailwayEngineering;
import com.echorbit.railwayengineering.menu.DriverCabMenu;
import net.minecraft.core.BlockPos;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.ItemStack;
import net.neoforged.neoforge.network.handling.IPayloadContext;

/**
 * "This cap's two addresses read like this", pushed to the one player who has its page open.
 *
 * <p><b>Why the addresses need a packet of their own.</b> They used to arrive as ordinary slot sync,
 * because the page had two real slots behind it. It no longer does: an address here is a copy of an
 * item the player kept, not a deposit, so there is no container for vanilla to synchronise and the
 * console has to say what its own pair is.
 *
 * <p><b>Only two stacks, only on a page, only to one player.</b> The full state packet carries what
 * every observer of the block needs; an address is the one thing that only the player reading the
 * page needs, and sending twelve of them to everybody who can see the console would be a stack of
 * items per tick for a reading nobody else is looking at.
 */
public record CabSwitchKeyPayload(BlockPos pos, int cap, ItemStack first, ItemStack second)
        implements CustomPacketPayload {

    public static final Type<CabSwitchKeyPayload> TYPE = new Type<>(
            ResourceLocation.fromNamespaceAndPath(CreateRailwayEngineering.MODID, "cab_switch_key"));

    /** Optional stacks: an address that has never been stamped is empty, and must still travel. */
    public static final StreamCodec<RegistryFriendlyByteBuf, CabSwitchKeyPayload> CODEC =
            StreamCodec.composite(
                    BlockPos.STREAM_CODEC, CabSwitchKeyPayload::pos,
                    ByteBufCodecs.VAR_INT, CabSwitchKeyPayload::cap,
                    ItemStack.OPTIONAL_STREAM_CODEC, CabSwitchKeyPayload::first,
                    ItemStack.OPTIONAL_STREAM_CODEC, CabSwitchKeyPayload::second,
                    CabSwitchKeyPayload::new);

    @Override
    public Type<? extends CustomPacketPayload> type() {
        return TYPE;
    }

    public static void handle(CabSwitchKeyPayload payload, IPayloadContext context) {
        context.enqueueWork(() -> {
            if (context.player() == null) {
                return;
            }
            if (context.player().containerMenu instanceof DriverCabMenu cab
                    && cab.pos().equals(payload.pos())) {
                cab.applyKeys(payload.cap(), payload.first(), payload.second());
            }
        });
    }
}
