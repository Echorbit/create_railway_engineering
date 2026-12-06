package com.echorbit.railwayengineering.network;

import com.echorbit.railwayengineering.CreateRailwayEngineering;
import com.echorbit.railwayengineering.menu.FrequencyMenu;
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
 * "Set this device's one setting to this box value", sent when a drag on the slider in the frequency
 * editor ends. The slider is a full scale on the instruments and a critical-speed step on a
 * controlled retarder, so the payload carries a box value and lets the menu say what it means.
 *
 * <p><b>Why a packet at all.</b> The full scale used to be a copper dial modelled into the track and
 * turned with a wrench, which worked because Create's value box did the writing on the server. The
 * dial is gone -- it sat in the four-foot looking like a leftover from another device -- so the
 * control is now a slider, and a drag is a client action. The value itself is a
 * server-side property of the block entity: it is what the transmitted redstone strength is computed
 * from, or what a retarder section brakes at, and it is saved with the block. Writing it on the
 * client would be overwritten by the next block entity update.
 *
 * <p><b>The open menu is the writer.</b> Same rule as {@link SetFrequencyPayload}: the handler looks
 * for the menu the player already has open and writes through it, so a stale or forged packet cannot
 * change a device the player is not looking at. The menu then clamps again before handing the value
 * to the block entity.
 */
public record SetRangePayload(BlockPos pos, int value) implements CustomPacketPayload {

    public static final Type<SetRangePayload> TYPE = new Type<>(
            ResourceLocation.fromNamespaceAndPath(CreateRailwayEngineering.MODID, "set_range"));

    public static final StreamCodec<RegistryFriendlyByteBuf, SetRangePayload> CODEC =
            StreamCodec.composite(
                    BlockPos.STREAM_CODEC, SetRangePayload::pos,
                    ByteBufCodecs.VAR_INT, SetRangePayload::value,
                    SetRangePayload::new);

    @Override
    public Type<? extends CustomPacketPayload> type() {
        return TYPE;
    }

    /** Client side only: hand the new value to the server. */
    public static void sendToServer(BlockPos pos, int value) {
        PacketDistributor.sendToServer(new SetRangePayload(pos, value));
    }

    /**
     * Server side: write the value through the player's open frequency menu.
     *
     * <p>{@code stillValid} covers "walked away" and "the block entity is gone" in one call, which
     * is the whole validation this needs.
     */
    public static void handle(SetRangePayload payload, IPayloadContext context) {
        context.enqueueWork(() -> {
            if (!(context.player() instanceof ServerPlayer player)) {
                return;
            }
            AbstractContainerMenu menu = player.containerMenu;
            if (!(menu instanceof FrequencyMenu frequency)
                    || !frequency.pos().equals(payload.pos())
                    || !frequency.stillValid(player)) {
                return;
            }
            frequency.applyRow(payload.value());
        });
    }
}
