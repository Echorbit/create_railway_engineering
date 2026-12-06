package com.echorbit.railwayengineering.network;

import com.echorbit.railwayengineering.CreateRailwayEngineering;
import com.echorbit.railwayengineering.block.DriverCabBlock;
import com.echorbit.railwayengineering.blockentity.DriverCabBlockEntity;
import com.echorbit.railwayengineering.logic.CabControl;
import com.echorbit.railwayengineering.menu.DriverCabMenu;
import net.minecraft.core.BlockPos;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.neoforged.neoforge.network.PacketDistributor;
import net.neoforged.neoforge.network.handling.IPayloadContext;

/**
 * "Work this control on the console", from a click on the model or a wheel notch over it.
 *
 * <p><b>Why a packet at all.</b> A plain right-click reaches the server as a block interaction and is
 * handled there directly; the wheel does not - vanilla never routes it to a block - so the client has
 * to say what it did. Rather than keep two implementations of every control, the wheel sends this,
 * and so does the panel's own settings.
 *
 * <p><b>Two ways to resolve the console, and both are checked.</b> A player with the panel open gets
 * the console that panel belongs to, which is the one the state on screen came from. A player
 * pointing at the block gets the console at that position, looked up through the sub-level map
 * because a console on a car is not at a world position. A packet that resolves to nothing is
 * dropped: there is no way to reach a console by guessing a coordinate, since one has to exist there
 * first.
 */
public record CabControlPayload(BlockPos pos, int control, int index, float value, String text)
        implements CustomPacketPayload {

    public static final Type<CabControlPayload> TYPE = new Type<>(
            ResourceLocation.fromNamespaceAndPath(CreateRailwayEngineering.MODID, "cab_control"));

    public static final StreamCodec<RegistryFriendlyByteBuf, CabControlPayload> CODEC =
            StreamCodec.composite(
                    BlockPos.STREAM_CODEC, CabControlPayload::pos,
                    ByteBufCodecs.VAR_INT, CabControlPayload::control,
                    ByteBufCodecs.VAR_INT, CabControlPayload::index,
                    ByteBufCodecs.FLOAT, CabControlPayload::value,
                    ByteBufCodecs.STRING_UTF8, CabControlPayload::text,
                    CabControlPayload::new);

    @Override
    public Type<? extends CustomPacketPayload> type() {
        return TYPE;
    }

    /** Client side: one control, one value. */
    public static void sendToServer(BlockPos pos, CabControl control, int index, float value) {
        PacketDistributor.sendToServer(new CabControlPayload(pos, control.id(), index, value, ""));
    }

    /**
     * Client side: one control, one name.
     *
     * <p>The text field is only ever used by the three naming commands; every other control sends
     * an empty string, which is one byte on the wire. Keeping it in the same record rather than
     * adding a second packet keeps the sender honest about which menu the name is meant for.
     */
    public static void sendName(BlockPos pos, CabControl control, int index, String text) {
        PacketDistributor.sendToServer(new CabControlPayload(pos, control.id(), index, 0f, text));
    }

    public static void handle(CabControlPayload payload, IPayloadContext context) {
        context.enqueueWork(() -> {
            if (!(context.player() instanceof ServerPlayer player)) {
                return;
            }
            CabControl control = CabControl.byId(payload.control());
            if (control == null) {
                return;
            }
            String refusal;
            AbstractContainerMenu menu = player.containerMenu;
            if (menu instanceof DriverCabMenu cab && cab.pos().equals(payload.pos())) {
                refusal = cab.applyAct(control, payload.index(), payload.value(), payload.text());
            } else {
                DriverCabBlockEntity cab = DriverCabBlock.at(player.level(), payload.pos());
                refusal = cab == null ? null
                        : cab.act(control, payload.index(), payload.value(), payload.text(), player);
            }
            if (refusal != null) {
                player.displayClientMessage(
                        net.minecraft.network.chat.Component.translatable(refusal)
                                .withStyle(net.minecraft.ChatFormatting.RED), true);
            }
        });
    }
}
