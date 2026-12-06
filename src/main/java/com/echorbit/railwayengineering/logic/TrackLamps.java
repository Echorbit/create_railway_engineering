package com.echorbit.railwayengineering.logic;

import com.simibubi.create.content.trains.track.TrackBlock;
import com.simibubi.create.content.trains.track.TrackShape;
import net.minecraft.core.BlockPos;
import net.minecraft.core.particles.DustParticleOptions;
import net.minecraft.util.RandomSource;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.state.BlockState;

/**
 * The redstone dust a lit signal plate gives off.
 *
 * <p><b>Where this comes from.</b> Vanilla's redstone torch sprinkles {@code DustParticleOptions.REDSTONE}
 * over its tip every tick while it is lit -- that is the one vanilla redstone part that has a particle
 * at all, and it is what makes a live circuit readable from a distance without looking at the block.
 * The same thing is done here for the three machines' signal plates: while the block is
 * {@code POWERED}, a wisp of red dust comes off each plate.
 *
 * <p><b>Why the coordinates are written down here.</b> The plates are geometry in the block model, and
 * a block model cannot be read at runtime. The numbers below are the plate centres and their outward
 * normals, in model units (1/16 of a block) on the {@code zo} model -- the shape every other one is
 * derived from. They have to stay in step with {@code LAMP_*} in {@code tools/gen_sensor_models.py}
 * and {@code tools/gen_controlled_track.py}; a plate that moves without these moving means dust
 * coming out of the casing a few millimetres off, which nobody will notice, or out of mid-air, which
 * everybody will.
 *
 * <p><b>Why the shape is re-applied by hand.</b> Every straight shape has its own model file, so the
 * geometry is already turned for that shape -- but the block state does not carry a {@code FACING} or
 * a rotation, and the only thing that says which model was used is {@code TrackShape}. {@code XO} is
 * the {@code zo} geometry with x and z swapped; {@code PD} and {@code ND} are the straight geometry
 * turned 45 degrees about the block centre (see {@code to_diagonal}). Replaying exactly those two
 * transforms gets the plate back into world space on all four shapes.
 *
 * <p>Client side only in effect: {@code animateTick} is not called on the server, and the check is
 * there so a mis-placed call does nothing rather than throwing.
 */
public final class TrackLamps {

    /** How far outside the plate a particle is born, in model units, so it clears the casing face. */
    private static final double CLEAR = 0.22;

    /** Half-width of the jitter, so a 0.1-block plate does not emit from a single point. */
    private static final double SPREAD = 0.03;

    /** Chance of a puff per plate per tick. A torch is every tick; an indicator lamp is less. */
    private static final float CHANCE = 0.34F;

    /** {x, y, z, normalX, normalZ} of each plate, on the zo model. See the class note. */
    private static final double[][] SPEED = {
            {-2.70, 2.319, 5.64, 0.0, -1.0},
            {18.70, 2.319, 5.64, 0.0, -1.0},
    };
    private static final double[][] WEIGH = {
            {-4.66, 2.644, 8.0, -1.0, 0.0},
            {20.66, 2.644, 8.0, 1.0, 0.0},
    };
    private static final double[][] POT = {
            {-12.66, -0.981, 8.0, -1.0, 0.0},
            {28.66, -0.981, 8.0, 1.0, 0.0},
    };

    /** The stop marker's lamp, on the face of the board a driver is looking at. */
    private static final double[][] STOP = {
            // Centre of the lamp, which runs through the board at x 26.6..29.4, y 9.6..11.4
            {28.0, 10.5, 8.0, 0.0, 0.0},
    };

    public static void stop(Level level, BlockPos pos, BlockState state) {
        emit(level, pos, state, STOP);
    }

    public static void speed(Level level, BlockPos pos, BlockState state) {
        emit(level, pos, state, SPEED);
    }

    public static void weigh(Level level, BlockPos pos, BlockState state) {
        emit(level, pos, state, WEIGH);
    }

    /**
     * The retarder's plates, which sit on the fixed body casting rather than on the sliding cap.
     *
     * <p>They used to ride the cap and this method took a {@code lowered} flag to drop them with it.
     * The plates are now low on the casting beside the foot, so a pressed cap moves past them and
     * nothing here depends on it -- one plate set, one position, whichever model the blockstate
     * chose.
     */
    public static void retarder(Level level, BlockPos pos, BlockState state) {
        emit(level, pos, state, POT);
    }

    private static void emit(Level level, BlockPos pos, BlockState state, double[][] plates) {
        if (!level.isClientSide) {
            return;
        }
        RandomSource random = level.getRandom();
        TrackShape shape = state.getValue(TrackBlock.SHAPE);
        for (double[] plate : plates) {
            if (random.nextFloat() >= CHANCE) {
                continue;
            }
            double x = plate[0];
            double y = plate[1];
            double z = plate[2];
            double nx = plate[3];
            double nz = plate[4];

            // Same two transforms the model itself went through (see to_diagonal / the x-axis
            // generators). Kept inline rather than factored out: it is four lines and one caller.
            if (shape == TrackShape.XO) {
                double t = x;
                x = z;
                z = t;
                t = nx;
                nx = nz;
                nz = t;
            } else if (shape == TrackShape.PD || shape == TrackShape.ND) {
                double c = Math.sqrt(0.5);
                double px = x - 8.0;
                double pz = z - 8.0;
                x = 8.0 + px * c - pz * c;
                z = 8.0 + px * c + pz * c;
                double ox = nx * c - nz * c;
                double oz = nx * c + nz * c;
                nx = ox;
                nz = oz;
            }

            level.addParticle(DustParticleOptions.REDSTONE,
                    pos.getX() + (x + nx * CLEAR) / 16.0 + (random.nextDouble() - 0.5) * SPREAD,
                    pos.getY() + y / 16.0 + (random.nextDouble() - 0.5) * SPREAD,
                    pos.getZ() + (z + nz * CLEAR) / 16.0 + (random.nextDouble() - 0.5) * SPREAD,
                    0.0, 0.0, 0.0);
        }
    }

    private TrackLamps() {
    }
}
