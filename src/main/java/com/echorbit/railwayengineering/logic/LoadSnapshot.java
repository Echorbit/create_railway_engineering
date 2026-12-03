package com.echorbit.railwayengineering.logic;

import java.util.List;
import java.util.Locale;
import net.minecraft.ChatFormatting;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;

/**
 * The "last train that passed" data: bogey style, axle count, axle load, this car and the whole train.
 *
 * <p>Shared by the trackside pot and the track-mounted pot, so neither has to reimplement tonnage formatting
 * and NaN checks. The data is computed on the server and written into NBT, and the goggles panel (client side)
 * reads it directly without doing any physics.
 */
public final class LoadSnapshot {
    private static final String TAG_STYLE = "load_style";
    private static final String TAG_AXLES = "load_axles";
    private static final String TAG_CAR_BOGEYS = "load_car_bogeys";
    private static final String TAG_CAR = "load_car";
    private static final String TAG_FLEET = "load_fleet";
    private static final String TAG_FLEET_CARS = "load_fleet_cars";
    private static final String TAG_BOGEY = "load_bogey";
    private static final String TAG_AXLE = "load_axle";

    private String styleId = "";
    private int axles;
    private int carBogeys;
    private double carMass = Double.NaN;
    private double fleetMass = Double.NaN;
    private int fleetCars;
    private double bogeyLoad = Double.NaN;
    private double axleLoad = Double.NaN;

    /** Whether there is any vehicle data to show. Knowing only the whole-car mass, without a bogey, still counts. */
    public boolean hasVehicle() {
        return axles > 0 || !Double.isNaN(carMass);
    }

    /**
     * Store one computation result.
     *
     * <p>{@code bogey()} may be null: unless "which bogey to focus on" is specified, {@link TrainLoad#ofCar}
     * only returns the car and train summaries, so the per-bogey and per-axle rows have no data. The style and
     * total mass must still be shown in that case, so the whole snapshot cannot simply be dropped.
     */
    public void apply(TrainLoad.Report r) {
        if (r == null || !r.known()) {
            clear();
            return;
        }
        carBogeys = r.carBogeys();
        carMass = r.carMass();
        fleetMass = r.fleetMass();
        fleetCars = r.fleetCars();
        if (r.bogey() == null) {
            styleId = "";
            axles = 0;
            bogeyLoad = Double.NaN;
            axleLoad = Double.NaN;
            return;
        }
        styleId = r.bogey().info().styleId();
        axles = r.bogey().info().axles();
        bogeyLoad = r.bogey().load();
        axleLoad = r.axleLoad();
    }

    public void clear() {
        styleId = "";
        axles = 0;
        carBogeys = 0;
        carMass = Double.NaN;
        fleetMass = Double.NaN;
        fleetCars = 0;
        bogeyLoad = Double.NaN;
        axleLoad = Double.NaN;
    }

    public void write(CompoundTag tag) {
        tag.putString(TAG_STYLE, styleId);
        tag.putInt(TAG_AXLES, axles);
        tag.putInt(TAG_CAR_BOGEYS, carBogeys);
        tag.putDouble(TAG_CAR, carMass);
        tag.putDouble(TAG_FLEET, fleetMass);
        tag.putInt(TAG_FLEET_CARS, fleetCars);
        tag.putDouble(TAG_BOGEY, bogeyLoad);
        tag.putDouble(TAG_AXLE, axleLoad);
    }

    public void read(CompoundTag tag) {
        styleId = tag.getString(TAG_STYLE);
        axles = tag.getInt(TAG_AXLES);
        carBogeys = tag.getInt(TAG_CAR_BOGEYS);
        carMass = tag.contains(TAG_CAR) ? tag.getDouble(TAG_CAR) : Double.NaN;
        fleetMass = tag.contains(TAG_FLEET) ? tag.getDouble(TAG_FLEET) : Double.NaN;
        fleetCars = tag.getInt(TAG_FLEET_CARS);
        bogeyLoad = tag.contains(TAG_BOGEY) ? tag.getDouble(TAG_BOGEY) : Double.NaN;
        axleLoad = tag.contains(TAG_AXLE) ? tag.getDouble(TAG_AXLE) : Double.NaN;
    }

    /** Panel rows; a single hint line when no train has passed. */
    public void addRows(List<Component> tooltip, String keyPrefix) {
        if (!hasVehicle()) {
            tooltip.add(row(Component.translatable(keyPrefix + "bogey.none")));
            return;
        }
        if (!styleId.isEmpty() || axles > 0) {
            tooltip.add(row(Component.translatable(keyPrefix + "bogey.style", BogeyNames.of(styleId))));
            tooltip.add(row(Component.translatable(keyPrefix + "bogey.axles", axles)));
        }
        if (!Double.isNaN(bogeyLoad)) {
            tooltip.add(row(Component.translatable(keyPrefix + "bogey.load", tonnes(bogeyLoad))));
        }
        if (!Double.isNaN(axleLoad)) {
            tooltip.add(row(Component.translatable(keyPrefix + "bogey.axle_load", tonnes(axleLoad))));
        }
        if (!Double.isNaN(carMass)) {
            tooltip.add(row(Component.translatable(keyPrefix + "car.mass", tonnes(carMass), carBogeys)));
        }
        if (!Double.isNaN(fleetMass) && fleetCars > 1) {
            tooltip.add(row(Component.translatable(keyPrefix + "fleet.mass", tonnes(fleetMass), fleetCars)));
        }
    }

    private static Component row(Component value) {
        return Component.literal(" ").append(value).withStyle(ChatFormatting.GRAY);
    }

    private static String tonnes(double units) {
        return String.format(Locale.ROOT, "%.1f", units / TrainLoad.UNITS_PER_TONNE);
    }
}
