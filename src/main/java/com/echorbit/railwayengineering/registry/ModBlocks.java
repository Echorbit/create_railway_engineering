package com.echorbit.railwayengineering.registry;

import com.echorbit.railwayengineering.CreateRailwayEngineering;
import com.echorbit.railwayengineering.block.AtcUnitBlock;
import com.echorbit.railwayengineering.block.ControlledRetarderTrackBlock;
import com.echorbit.railwayengineering.block.DispatchDeskBlock;
import com.echorbit.railwayengineering.block.DispatchScreenBlock;
import com.echorbit.railwayengineering.block.DriverCabBlock;
import com.echorbit.railwayengineering.block.PointMachineBlock;
import com.echorbit.railwayengineering.block.RetarderPotBlock;
import com.echorbit.railwayengineering.block.RetarderTrackBlock;
import com.echorbit.railwayengineering.block.SensorTrackBlock;
import com.echorbit.railwayengineering.block.SectionSensorBlock;
import com.echorbit.railwayengineering.block.StopMarkerBlock;
import com.echorbit.railwayengineering.block.TrainGearboxBlock;
import com.echorbit.railwayengineering.logic.SensorKind;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.SoundType;
import net.minecraft.world.level.block.state.BlockBehaviour;
import net.minecraft.world.level.material.MapColor;
import net.neoforged.neoforge.registries.DeferredHolder;
import net.neoforged.neoforge.registries.DeferredRegister;

/** Block registry: the trackside pot, the two retarder tracks, and the two measuring sections. */
public final class ModBlocks {
    public static final DeferredRegister<Block> BLOCKS =
            DeferredRegister.create(BuiltInRegistries.BLOCK, CreateRailwayEngineering.MODID);

    /** Trackside retarder pot: a single unit placed beside the rails or on the ballast, not taking a track block. */
    public static final DeferredHolder<Block, RetarderPotBlock> RETARDER_POT =
            BLOCKS.register("retarder_pot", () -> new RetarderPotBlock(props()));

    /**
     * Retarder track: extends Create's track block, with one retarder inside each rail.
     * The base track reuses Create's straight model directly, with only a pair of retarders and the pressed
     * animation layered on top.
     */
    public static final DeferredHolder<Block, RetarderTrackBlock> RETARDER_TRACK =
            BLOCKS.register("retarder_track", () -> new RetarderTrackBlock(trackProps()));

    /**
     * Controlled retarder track: pots on the outside of each rail, working only while the section has
     * a redstone signal. Same laying rules as the retarder track (straight runs only).
     */
    public static final DeferredHolder<Block, ControlledRetarderTrackBlock> CONTROLLED_RETARDER_TRACK =
            BLOCKS.register("controlled_retarder_track",
                    () -> new ControlledRetarderTrackBlock(trackProps()));

    /**
     * Speed section: track that reads how fast a train passes, plus that train's peak and the last
     * passage. Laid and connected like ordinary track; only straight runs keep the section.
     */
    public static final DeferredHolder<Block, SensorTrackBlock> SPEED_TRACK =
            BLOCKS.register("speed_track", () -> new SensorTrackBlock(
                    trackProps(), ModTrackMaterial.SPEED, SensorKind.SPEED));

    /**
     * Weighing section: track that reads axle load, car mass and train mass. Straight runs only —
     * the load distribution assumes a level run, so a curve or gradient is not a valid place for it.
     */
    public static final DeferredHolder<Block, SensorTrackBlock> WEIGH_TRACK =
            BLOCKS.register("weigh_track", () -> new SensorTrackBlock(
                    trackProps(), ModTrackMaterial.WEIGH, SensorKind.WEIGH));

    /**
     * Section sensor: a track circuit. Reports whether a vehicle stands on the run of track it owns,
     * through redstone, and carries the section's name, length and capacity on its panel. Two of them
     * delimit a section; unlike a block signal it needs no signal mast and adds no aspect to the line.
     */
    public static final DeferredHolder<Block, SectionSensorBlock> SECTION_SENSOR =
            BLOCKS.register("section_sensor", () -> new SectionSensorBlock(trackProps()));

    /**
     * Stop marker: the point on a track where a train has to come to a stand. Brakes an approaching
     * physical train along a deceleration curve and holds it on the mark; see {@link StopMarkerBlock}.
     * Straight runs only, like the other machines here.
     */
    public static final DeferredHolder<Block, StopMarkerBlock> STOP_MARKER =
            BLOCKS.register("stop_marker", () -> new StopMarkerBlock(trackProps()));

    /**
     * Dispatch desk: one block standing in for a console plus a separate link block. Joins with its
     * neighbours into one counter, reads one device, and runs that device's wrench action from here.
     */
    public static final DeferredHolder<Block, DispatchDeskBlock> DISPATCH_DESK =
            BLOCKS.register("dispatch_desk", () -> new DispatchDeskBlock(props()));

    /**
     * Dispatch wall cell: a screen plate that joins its neighbours into one panel and shows the whole
     * railway of the dimension on it. Placed like a picture, operated by clicking the picture.
     */
    public static final DeferredHolder<Block, DispatchScreenBlock> DISPATCH_SCREEN =
            BLOCKS.register("dispatch_screen", () -> new DispatchScreenBlock(props()));

    /**
     * Driver's cab: the traction source a physical train has never had. A kinetic generator with a
     * handle - build it on the car, shaft it to the bogeys, and the notch decides how fast they turn.
     * It is not a controller for Create's logic trains; see {@link DriverCabBlock} for why a
     * physicalised rake cannot be commanded any other way.
     */
    public static final DeferredHolder<Block, DriverCabBlock> DRIVER_CAB =
            BLOCKS.register("driver_cab", () -> new DriverCabBlock(props()));

    /**
     * ATC unit: the cabinet a locomotive needs in order to run itself.
     *
     * <p>Beside a console and one per machine - not because two units would not fit, but because two
     * computers agreeing about one train is a story with no answer when they disagree. See
     * {@link AtcUnitBlock}.
     */
    public static final DeferredHolder<Block, AtcUnitBlock> ATC_UNIT =
            BLOCKS.register("atc_unit", () -> new AtcUnitBlock(props()));

    /**
     * Train gearbox: the block between a power source and the bogeys.
     *
     * <p>Points at its <b>output</b>; the opposite face is the input. Registered as an ordinary
     * kinetic block, not as a track block - it is fitted to a car or set beside a source, and has no
     * opinion about rails.
     */
    public static final DeferredHolder<Block, TrainGearboxBlock> TRAIN_GEARBOX =
            BLOCKS.register("train_gearbox", () -> new TrainGearboxBlock(props()));

    /**
     * Point machine: the trackside box that holds a switch in the road a route asked for.
     *
     * <p>Beside the track, not on it - the switch it drives is a SimuRail block with its own
     * placement rules, and the machine only needs to be within a few blocks of it. See
     * {@link com.echorbit.railwayengineering.block.PointMachineBlock}.
     */
    public static final DeferredHolder<Block, PointMachineBlock> POINT_MACHINE =
            BLOCKS.register("point_machine", () -> new PointMachineBlock(props()));

    private static BlockBehaviour.Properties props() {
        return BlockBehaviour.Properties.of()
                .mapColor(MapColor.METAL)
                .strength(3.5F, 6.0F)
                .requiresCorrectToolForDrops()
                .noOcclusion()
                .sound(SoundType.METAL);
    }

    /** Track-like block: thin, does not block light, collision follows the track itself. */
    private static BlockBehaviour.Properties trackProps() {
        return BlockBehaviour.Properties.of()
                .mapColor(MapColor.METAL)
                .strength(2.0F, 6.0F)
                .noOcclusion()
                .sound(SoundType.METAL);
    }

    private ModBlocks() {
    }
}
