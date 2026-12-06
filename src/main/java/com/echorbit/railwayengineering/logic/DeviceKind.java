package com.echorbit.railwayengineering.logic;

import com.echorbit.railwayengineering.blockentity.RetarderTrackBlockEntity;
import com.echorbit.railwayengineering.blockentity.SectionSensorBlockEntity;
import com.echorbit.railwayengineering.blockentity.SensorTrackBlockEntity;
import net.minecraft.world.level.block.entity.BlockEntity;

/**
 * What a dispatch desk is looking at.
 *
 * <p>Resolved from the block entity at read time instead of stored: the desk remembers only a
 * position, so replacing a speed section with a weighing section under the same desk simply changes
 * what the desk reports. Storing the kind would leave the desk reading a device that is no longer
 * there.
 */
public enum DeviceKind {
    NONE("none"),
    SECTION("section"),
    SPEED("speed"),
    WEIGH("weigh"),
    RETARDER("retarder");

    private final String key;

    DeviceKind(String key) {
        this.key = key;
    }

    /** Name shown on the desk face and in the goggles panel. */
    public String translationKey() {
        return "create_railway_engineering.desk.device." + key;
    }

    /** Classify a block entity, or {@link #NONE} for anything this desk cannot display. */
    public static DeviceKind of(BlockEntity be) {
        if (be instanceof SectionSensorBlockEntity) {
            return SECTION;
        }
        if (be instanceof SensorTrackBlockEntity sensor) {
            return sensor.kind() == SensorKind.WEIGH ? WEIGH : SPEED;
        }
        if (be instanceof RetarderTrackBlockEntity) {
            return RETARDER;
        }
        return NONE;
    }
}
