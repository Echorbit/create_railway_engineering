package com.echorbit.railwayengineering.network;

import com.echorbit.railwayengineering.CreateRailwayEngineering;
import com.echorbit.railwayengineering.logic.FrequencySlots;
import com.echorbit.railwayengineering.menu.FrequencyMenu;
import net.minecraft.core.BlockPos;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.item.ItemStack;
import net.neoforged.neoforge.network.PacketDistributor;
import net.neoforged.neoforge.network.handling.IPayloadContext;

/**
 * "Put this item into that frequency slot", sent by the client on the player's behalf.
 *
 * <p><b>Why the client cannot do this itself.</b> A frequency is not a screen-side quantity: writing
 * it runs {@code LinkBehaviour.setFrequency}, which drops the behaviour off its old frequency,
 * stores the new one, sends the block entity data and registers on the new frequency. All of that is
 * server work, and {@link FrequencySlots#setItem} refuses to run on the client for exactly that
 * reason. Clicking a slot with the mouse does not hit this problem -- vanilla sends a container click
 * and the server applies it. Dragging an ingredient out of JEI is not a click at all, so it needs a
 * message, and this is the message.
 *
 * <p><b>The open menu is the writer, not the block.</b> The handler looks for the menu the player
 * already has open and writes through its slot, so a drop from JEI and a drag with the mouse reach
 * the same {@code Slot.set}, and therefore the same {@code setItem} / {@code setChanged} pair. If the
 * menu is gone, closed, or belongs to a different block, the payload does nothing: there is nothing
 * to put the item into, and inventing a fallback write to the block would let a stale packet edit a
 * device the player is no longer looking at.
 *
 * <p>An empty stack is meaningful: it clears the slot, which is the same thing taking the item back
 * out does.
 */
public record SetFrequencyPayload(BlockPos pos, int index, ItemStack stack) implements CustomPacketPayload {

    public static final Type<SetFrequencyPayload> TYPE = new Type<>(
            ResourceLocation.fromNamespaceAndPath(CreateRailwayEngineering.MODID, "set_frequency"));

    /**
     * The block position, then which of the two slots, then the item.
     *
     * <p>The stack is optional so an empty one can travel: that is how a drop of nothing clears a
     * frequency, and a non-optional codec would throw on it before the handler ever ran.
     */
    public static final StreamCodec<RegistryFriendlyByteBuf, SetFrequencyPayload> CODEC =
            StreamCodec.composite(
                    BlockPos.STREAM_CODEC, SetFrequencyPayload::pos,
                    ByteBufCodecs.VAR_INT, SetFrequencyPayload::index,
                    ItemStack.OPTIONAL_STREAM_CODEC, SetFrequencyPayload::stack,
                    SetFrequencyPayload::new);

    @Override
    public Type<? extends CustomPacketPayload> type() {
        return TYPE;
    }

    /** Client side only: hand the drop to the server. */
    public static void sendToServer(BlockPos pos, int index, ItemStack stack) {
        PacketDistributor.sendToServer(new SetFrequencyPayload(pos, index, stack));
    }

    /**
     * Server side: write the drop through the player's open frequency menu.
     *
     * <p>{@code enqueueWork} is what puts this on the server thread; {@code stillValid} covers both
     * "walked away" and "the block entity is gone", so a closed or out-of-reach menu is the whole
     * validation this needs.
     */
    public static void handle(SetFrequencyPayload payload, IPayloadContext context) {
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
            if (payload.index() < 0 || payload.index() >= FrequencySlots.SIZE) {
                return;
            }
            ItemStack one = payload.stack().isEmpty()
                    ? ItemStack.EMPTY
                    : payload.stack().copyWithCount(1);
            frequency.getSlot(payload.index()).set(one);
        });
    }
}
