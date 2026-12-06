package com.echorbit.railwayengineering.registry;

import com.echorbit.railwayengineering.CreateRailwayEngineering;
import com.echorbit.railwayengineering.blockentity.AtcUnitBlockEntity;
import com.echorbit.railwayengineering.blockentity.ControlledRetarderTrackBlockEntity;
import com.echorbit.railwayengineering.blockentity.DispatchDeskBlockEntity;
import com.echorbit.railwayengineering.blockentity.DispatchScreenBlockEntity;
import com.echorbit.railwayengineering.blockentity.DriverCabBlockEntity;
import com.echorbit.railwayengineering.blockentity.PointMachineBlockEntity;
import com.echorbit.railwayengineering.blockentity.RetarderPotBlockEntity;
import com.echorbit.railwayengineering.blockentity.RetarderTrackBlockEntity;
import com.echorbit.railwayengineering.blockentity.SectionSensorBlockEntity;
import com.echorbit.railwayengineering.blockentity.SensorTrackBlockEntity;
import com.echorbit.railwayengineering.blockentity.StopMarkerBlockEntity;
import com.echorbit.railwayengineering.blockentity.TrainGearboxBlockEntity;
import com.echorbit.railwayengineering.logic.SensorKind;
import net.minecraft.core.registries.Registries;
import net.minecraft.world.level.block.entity.BlockEntityType;
import net.neoforged.neoforge.registries.DeferredHolder;
import net.neoforged.neoforge.registries.DeferredRegister;

public final class ModBlockEntities {
    public static final DeferredRegister<BlockEntityType<?>> TYPES =
            DeferredRegister.create(Registries.BLOCK_ENTITY_TYPE, CreateRailwayEngineering.MODID);

    public static final DeferredHolder<BlockEntityType<?>, BlockEntityType<RetarderPotBlockEntity>> RETARDER_POT =
            TYPES.register("retarder_pot", () -> BlockEntityType.Builder
                    .of(RetarderPotBlockEntity::new, ModBlocks.RETARDER_POT.get()).build(null));

    /** Track-mounted retarder: the pots and the braking both live here, and the block entity also holds Create's bezier connections. */
    public static final DeferredHolder<BlockEntityType<?>, BlockEntityType<RetarderTrackBlockEntity>> RETARDER_TRACK =
            TYPES.register("retarder_track", () -> BlockEntityType.Builder
                    .of(RetarderTrackBlockEntity::new, ModBlocks.RETARDER_TRACK.get()).build(null));

    /** Controlled retarder track. Its own type: a separate block, a separate visualizer registration. */
    public static final DeferredHolder<BlockEntityType<?>, BlockEntityType<ControlledRetarderTrackBlockEntity>> CONTROLLED_RETARDER_TRACK =
            TYPES.register("controlled_retarder_track", () -> BlockEntityType.Builder
                    .of(ControlledRetarderTrackBlockEntity::new, ModBlocks.CONTROLLED_RETARDER_TRACK.get())
                    .build(null));

    /** Speed section. Its own type: the block entity reads its kind from the constructor, and Flywheel looks visualizers up by type. */
    public static final DeferredHolder<BlockEntityType<?>, BlockEntityType<SensorTrackBlockEntity>> SPEED_TRACK =
            TYPES.register("speed_track", () -> BlockEntityType.Builder
                    .of((pos, state) -> new SensorTrackBlockEntity(
                                    ModBlockEntities.SPEED_TRACK.get(), pos, state, SensorKind.SPEED),
                            ModBlocks.SPEED_TRACK.get())
                    .build(null));

    /** Weighing section. Same class as the speed section, a different kind and block. */
    public static final DeferredHolder<BlockEntityType<?>, BlockEntityType<SensorTrackBlockEntity>> WEIGH_TRACK =
            TYPES.register("weigh_track", () -> BlockEntityType.Builder
                    .of((pos, state) -> new SensorTrackBlockEntity(
                                    ModBlockEntities.WEIGH_TRACK.get(), pos, state, SensorKind.WEIGH),
                            ModBlocks.WEIGH_TRACK.get())
                    .build(null));

    /** Section sensor (track circuit). Its own type, so Flywheel can attach Create's track visualizer to it. */
    public static final DeferredHolder<BlockEntityType<?>, BlockEntityType<SectionSensorBlockEntity>> SECTION_SENSOR =
            TYPES.register("section_sensor", () -> BlockEntityType.Builder
                    .of(SectionSensorBlockEntity::new, ModBlocks.SECTION_SENSOR.get())
                    .build(null));

    /** Stop marker. Its own type, so Flywheel can attach Create's track visualizer to it. */
    public static final DeferredHolder<BlockEntityType<?>, BlockEntityType<StopMarkerBlockEntity>> STOP_MARKER =
            TYPES.register("stop_marker", () -> BlockEntityType.Builder
                    .of(StopMarkerBlockEntity::new, ModBlocks.STOP_MARKER.get())
                    .build(null));

    /** Dispatch wall cell. One per cell, because each cell draws its own slice and answers its own clicks. */
    public static final DeferredHolder<BlockEntityType<?>, BlockEntityType<DispatchScreenBlockEntity>> DISPATCH_SCREEN =
            TYPES.register("dispatch_screen", () -> BlockEntityType.Builder
                    .of(DispatchScreenBlockEntity::new, ModBlocks.DISPATCH_SCREEN.get())
                    .build(null));

    /** Dispatch desk. An ordinary block entity, not a track one: the desk stands beside the track. */
    public static final DeferredHolder<BlockEntityType<?>, BlockEntityType<DispatchDeskBlockEntity>> DISPATCH_DESK =
            TYPES.register("dispatch_desk", () -> BlockEntityType.Builder
                    .of(DispatchDeskBlockEntity::new, ModBlocks.DISPATCH_DESK.get())
                    .build(null));

    /**
     * Driver's cab. An ordinary block entity, not a kinetic one: the desk generates nothing and joins
     * no network. It writes a speed into the gearbox beside it and reads the consist; the rotation
     * the train runs on belongs to the player's own power source.
     */
    public static final DeferredHolder<BlockEntityType<?>, BlockEntityType<DriverCabBlockEntity>> DRIVER_CAB =
            TYPES.register("driver_cab", () -> BlockEntityType.Builder
                    .of(DriverCabBlockEntity::new, ModBlocks.DRIVER_CAB.get())
                    .build(null));

    /**
     * ATC unit. An ordinary block entity, like the console beside it: it generates nothing, joins no
     * network, and its whole job for now is knowing whether it is allowed to run.
     */
    public static final DeferredHolder<BlockEntityType<?>, BlockEntityType<AtcUnitBlockEntity>> ATC_UNIT =
            TYPES.register("atc_unit", () -> BlockEntityType.Builder
                    .of(AtcUnitBlockEntity::new, ModBlocks.ATC_UNIT.get())
                    .build(null));

    /**
     * Train gearbox. A {@code GeneratingKineticBlockEntity}: it is the one source on the bogeys' side
     * of the drive line, publishing the upstream network's capacity downstream and generating the
     * shaft speed the governor asks for.
     */
    public static final DeferredHolder<BlockEntityType<?>, BlockEntityType<TrainGearboxBlockEntity>> TRAIN_GEARBOX =
            TYPES.register("train_gearbox", () -> BlockEntityType.Builder
                    .of(TrainGearboxBlockEntity::new, ModBlocks.TRAIN_GEARBOX.get())
                    .build(null));

    /**
     * Point machine. An ordinary block entity: the switch it drives belongs to SimuRail and is
     * reached through that mod's own API, so there is nothing of Create's for it to extend.
     */
    public static final DeferredHolder<BlockEntityType<?>, BlockEntityType<PointMachineBlockEntity>> POINT_MACHINE =
            TYPES.register("point_machine", () -> BlockEntityType.Builder
                    .of(PointMachineBlockEntity::new, ModBlocks.POINT_MACHINE.get())
                    .build(null));

    private ModBlockEntities() {
    }
}
