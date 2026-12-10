package com.echorbit.railwayengineering.block;

import com.mojang.serialization.MapCodec;
import net.minecraft.world.level.block.HorizontalDirectionalBlock;

/**
 * The <b>train operating console</b>: the same desk as the diesel console, without its engine keys.
 *
 * <p><b>Why two blocks and not one block with a switch.</b> The diesel console's three keys are a
 * wire to one machine: they put a strength on a frequency, and the strength is a throttle cut for a
 * Create Diesel Generators engine. A locomotive that gets its rotation from anywhere else - a
 * shaft from a steam engine, a motor, a source this mod has never heard of - has nothing for those
 * keys to command. Left on the desk they are three buttons that light up and do nothing, which is
 * worse than absent: a driver reads a key that answers as a key that works.
 *
 * <p><b>What is left is what was there before the keys.</b> Three handles, six switch caps, the
 * key switch, the emergency button, the instruments and the settings panel - the desk this mod
 * shipped before it grew a diesel. Everything that is not the key rank is inherited unchanged, so
 * the two consoles drive a train the same way and a plan does not care which one it is talking to.
 *
 * <p><b>The block carries the difference, not the block entity.</b> The model's key rank, the click
 * volumes, the collision shape and the settings panel's last row are all read from
 * {@link #hasEngineKeys()}, and the block entity asks its own state. A client that has never heard
 * from the server therefore draws, hit-tests and pages the right desk, and the server never has to
 * tell it which console it is looking at.
 */
public class TrainCabBlock extends DriverCabBlock {

    /** Serializer. Required since 1.21: every Block has to expose one. */
    public static final MapCodec<TrainCabBlock> CODEC = simpleCodec(TrainCabBlock::new);

    public TrainCabBlock(Properties properties) {
        super(properties);
    }

    @Override
    protected MapCodec<? extends HorizontalDirectionalBlock> codec() {
        return CODEC;
    }

    /** This console has no diesel, so it carries no keys for one. */
    @Override
    public boolean hasEngineKeys() {
        return false;
    }
}
