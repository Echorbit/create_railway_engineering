package com.echorbit.railwayengineering.logic;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.level.Level;

/**
 * {@code /create_railway_engineering pot probe} 的输出正文。
 *
 * <p>减速顶不出力时，原因无非三种：附近没有车、速度读错（SimuRail 的单位不是格/刻）、
 * 制动覆盖没接上。这里把三者并列写出，地面版与轨道版共用同一套格式。
 */
public final class ProbeReport {
    private ProbeReport() {
    }

    /**
     * @param label     设备名，用于首行
     * @param stateLine 该方块特有的状态行
     */
    public static List<String> build(Level level, BlockPos pos, Direction axis, int step,
                                     double critical, String label, String stateLine) {
        List<String> out = new ArrayList<>();
        out.add(String.format(Locale.ROOT, "%s %s · 轨道走向 %s · 档位 %d/%d · 临界 %.1f km/h（%.3f 格/刻）",
                label, pos.toShortString(), axis, step + 1, RetarderDrive.POT_CRITICAL_STEPS.length,
                RetarderDrive.blocksPerTickToKmh(critical), critical));
        out.add("SimuRail：" + SimuRailBridge.status());
        out.add(String.format(Locale.ROOT, "速度单位：格/秒 ÷%.0f（%s）", RetarderDrive.factor(),
                RetarderDrive.calibrated() ? "已按现场对比确定" : "默认值，等有车经过再确认"));
        out.add(stateLine);
        out.add("Sable 子世界：" + (SableBogeys.available()
                ? "已接入，当前 " + SableBogeys.subLevelCount(level) + " 个"
                : "未接入（" + SableBogeys.lastError() + "）"));

        List<YardScanner.Contact> contacts = YardScanner.contacts(
                level, pos, axis, RetarderDrive.SCAN_ALONG, RetarderDrive.SCAN_LATERAL);
        out.add("扫描范围：" + contacts.size() + " 个物理转向架");
        for (YardScanner.Contact c : contacts) {
            double raw = SimuRailBridge.speedRaw(c.entity());
            double v = RetarderDrive.speedOf(level, c);
            String source = Double.isNaN(raw)
                    ? "坐标采样"
                    : String.format(Locale.ROOT, "SimuRail 原始 %.3f ÷%.0f", raw, RetarderDrive.factor());
            String verdict = v > critical ? "制动 " + RetarderDrive.STRENGTH + " 级" : "低于临界，不制动";
            out.add(String.format(Locale.ROOT, "  (%.1f, %.1f, %.1f) 沿轨 %+.1f 横向 %.1f · %.1f km/h（%s）→ %s",
                    c.wx(), c.wy(), c.wz(), c.along(), c.lateral(),
                    RetarderDrive.blocksPerTickToKmh(v), source, verdict));
        }
        if (contacts.isEmpty()) {
            out.add("  （没车时这是正常结果；有车经过仍为 0 个，多半是转向架没被子世界列表扫到）");
        }
        return out;
    }
}
