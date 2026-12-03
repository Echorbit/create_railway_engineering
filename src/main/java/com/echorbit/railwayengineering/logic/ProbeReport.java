package com.echorbit.railwayengineering.logic;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.network.chat.Component;
import net.minecraft.world.level.Level;

/**
 * Body of the {@code /create_railway_engineering pot probe} output.
 *
 * <p>When a retarder applies no force there are only three possible reasons: no train nearby, the speed read
 * wrong (SimuRail's unit is not blocks per tick), or the brake override not bound. This prints all three side by
 * side; the trackside and track versions share the same format.
 *
 * <p>Every line goes through the language files: {@code en_us} is the default and {@code zh_cn} the Chinese pack.
 */
public final class ProbeReport {
    public static final String KEY = "command.create_railway_engineering.probe.";

    private ProbeReport() {
    }

    /**
     * @param labelKey  language key of the device name (reusing the block's own name)
     * @param stateLine the state line specific to that block
     */
    public static List<Component> build(Level level, BlockPos pos, Direction axis, int step,
                                        double critical, String labelKey, Component stateLine) {
        List<Component> out = new ArrayList<>();
        out.add(Component.translatable(KEY + "header",
                Component.translatable(labelKey), pos.toShortString(), axis.getName(),
                step + 1, RetarderDrive.POT_CRITICAL_STEPS.length,
                kmh(critical), fixed(critical, 3)));
        out.add(Component.translatable(KEY + "simurail", simuRail()));
        out.add(Component.translatable(KEY + "unit", fixed(RetarderDrive.factor(), 0),
                Component.translatable(KEY + (RetarderDrive.calibrated()
                        ? "unit.calibrated" : "unit.default"))));
        out.add(stateLine);
        out.add(Component.translatable(KEY + "sable", sable(level)));

        List<YardScanner.Contact> contacts = YardScanner.contacts(
                level, pos, axis, RetarderDrive.SCAN_ALONG, RetarderDrive.SCAN_LATERAL);
        out.add(Component.translatable(KEY + "scan", contacts.size()));
        for (YardScanner.Contact c : contacts) {
            double raw = SimuRailBridge.speedRaw(c.entity());
            double v = RetarderDrive.speedOf(level, c);
            Component source = Double.isNaN(raw)
                    ? Component.translatable(KEY + "source.sample")
                    : Component.translatable(KEY + "source.raw",
                            fixed(raw, 3), fixed(RetarderDrive.factor(), 0));
            Component verdict = Component.translatable(KEY + (v > critical
                    ? "verdict.brake" : "verdict.idle"), RetarderDrive.STRENGTH);
            out.add(Component.translatable(KEY + "contact",
                    fixed(c.wx(), 1), fixed(c.wy(), 1), fixed(c.wz(), 1),
                    signed(c.along()), fixed(c.lateral(), 1),
                    kmh(v), source, verdict));
        }
        if (contacts.isEmpty()) {
            out.add(Component.translatable(KEY + "empty"));
        }
        return out;
    }

    private static Component simuRail() {
        return switch (SimuRailBridge.link()) {
            case ABSENT -> Component.translatable(KEY + "simurail.absent");
            case UNBOUND -> Component.translatable(KEY + "simurail.unbound",
                    SimuRailBridge.linkDetail());
            case FAULTED -> Component.translatable(KEY + "simurail.faulted",
                    SimuRailBridge.linkDetail());
            case READY -> Component.translatable(KEY + "simurail.ready");
        };
    }

    private static Component sable(Level level) {
        boolean ready = SableBogeys.available();
        return Component.translatable(KEY + (ready ? "sable.ready" : "sable.absent"),
                ready ? (Object) SableBogeys.subLevelCount(level) : SableBogeys.lastError());
    }

    /** Numbers are always formatted first and then handed to the language files, so no language disagrees about placeholder precision. */
    private static String fixed(double value, int digits) {
        return String.format(Locale.ROOT, "%." + digits + "f", value);
    }

    private static String signed(double value) {
        return String.format(Locale.ROOT, "%+.1f", value);
    }

    private static String kmh(double blocksPerTick) {
        return fixed(RetarderDrive.blocksPerTickToKmh(blocksPerTick), 1);
    }
}
