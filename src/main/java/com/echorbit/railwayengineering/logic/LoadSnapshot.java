package com.echorbit.railwayengineering.logic;

import java.util.List;
import java.util.Locale;
import net.minecraft.ChatFormatting;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;

/**
 * 「最近经过的车辆」这份数据：车型、轴数、单轴载荷、本节车厢与全列重量。
 *
 * <p>地面减速顶与轨道减速顶共用，避免两边各写一遍吨位格式化和 NaN 判断。
 * 数据在服务端算好写进 NBT，护目镜面板（客户端）直接读，不做任何物理计算。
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

    /** 有没有可显示的车辆数据。只知道整节重量、说不出转向架时也算有。 */
    public boolean hasVehicle() {
        return axles > 0 || !Double.isNaN(carMass);
    }

    /**
     * 落一份计算结果。
     *
     * <p>{@code bogey()} 可以是 null：只要不指定「重点看哪一台」，{@link TrainLoad#ofCar}
     * 只给整节与全列的汇总，单架 / 单轴两行就没有数据。这种情况仍然要显示车型与总重，
     * 所以不能整份丢掉。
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

    /** 面板行；没有车经过时只给一行提示。 */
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
