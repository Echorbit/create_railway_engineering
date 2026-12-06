package com.echorbit.railwayengineering.logic;

import com.simibubi.create.content.redstone.link.LinkBehaviour;
import net.minecraft.world.Container;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;

/**
 * The two link frequencies, exposed as an ordinary container so a menu can edit them.
 *
 * <p><b>There is no second copy of the state.</b> {@code getItem} reads straight out of
 * {@code LinkBehaviour.getNetworkKey()} and {@code setItem} writes straight into
 * {@code LinkBehaviour.setFrequency}, which is the same call Create's own slot handler makes. That
 * matters for more than tidiness: {@code setFrequency} is what unregisters the behaviour from the
 * old frequency, stores the new one, sends the block entity data and registers it on the new
 * frequency. Duplicating the {@code ItemStack}s here would mean maintaining that network bookkeeping
 * a second time, and the two copies would drift the moment a frequency arrived from a blueprint,
 * from AFN's own board, or from a clipboard paste.
 *
 * <p><b>Any item is a frequency.</b> Create addresses a link by the item in the slot together with
 * its data components, not by a dedicated "frequency item", so {@code mayPlace} is left open on
 * purpose. A stack of ten counts as one frequency: the count never takes part in the address, which
 * is why {@code setItem} copies down to a single item instead of refusing the stack.
 *
 * <p><b>An empty slot clears its frequency</b>, because {@code Frequency.of(EMPTY)} is
 * {@code Frequency.EMPTY} and a link with an empty frequency is simply not on the network. That is
 * the gesture a player expects from taking the item back out.
 */
public final class FrequencySlots implements Container {

    /** First and second frequency, in the order the menu lays them out. */
    public static final int SIZE = 2;

    private final LinkBehaviour link;

    /**
     * @param link the behaviour that owns the frequencies; may be {@code null} if the chunk is not
     *             loaded on the client that opened the menu, in which case every read is empty and
     *             every write is dropped
     */
    public FrequencySlots(LinkBehaviour link) {
        this.link = link;
    }

    @Override
    public int getContainerSize() {
        return SIZE;
    }

    @Override
    public boolean isEmpty() {
        return getItem(0).isEmpty() && getItem(1).isEmpty();
    }

    @Override
    public ItemStack getItem(int index) {
        if (link == null || index < 0 || index >= SIZE) {
            return ItemStack.EMPTY;
        }
        return link.getNetworkKey().get(index == 0).getStack();
    }

    @Override
    public ItemStack removeItem(int index, int amount) {
        ItemStack current = getItem(index);
        if (current.isEmpty() || amount <= 0) {
            return ItemStack.EMPTY;
        }
        ItemStack taken = current.copyWithCount(Math.min(amount, current.getCount()));
        setItem(index, ItemStack.EMPTY);
        return taken;
    }

    @Override
    public ItemStack removeItemNoUpdate(int index) {
        ItemStack current = getItem(index);
        setItem(index, ItemStack.EMPTY);
        return current;
    }

    @Override
    public void setItem(int index, ItemStack stack) {
        if (link == null || index < 0 || index >= SIZE) {
            return;
        }
        // Client-side prediction must not touch the behaviour. setFrequency unregisters from the
        // old frequency, sends the block entity data and registers on the new one -- all server
        // work, and running it on the client would leave the client's own reading of the frequency
        // ahead of the server's. Skipping it here costs one frame of feedback: the server's edit
        // arrives back through the usual block entity update.
        if (link.blockEntity != null && link.blockEntity.getLevel() != null
                && link.blockEntity.getLevel().isClientSide) {
            return;
        }
        ItemStack one = stack.isEmpty() ? ItemStack.EMPTY : stack.copyWithCount(1);
        link.setFrequency(index == 0, one);
    }

    /**
     * Mark the block entity dirty so the new frequency reaches the save file.
     *
     * <p>The packet is already on its way: {@code setFrequency} calls {@code sendData} itself. All
     * that is missing here is the save flag, and calling {@code sendData} again would only put a
     * second packet on the wire for the same edit.
     */
    @Override
    public void setChanged() {
        if (link != null && link.blockEntity != null) {
            link.blockEntity.setChanged();
        }
    }

    @Override
    public boolean stillValid(Player player) {
        return true;
    }

    @Override
    public void clearContent() {
        setItem(0, ItemStack.EMPTY);
        setItem(1, ItemStack.EMPTY);
    }
}
