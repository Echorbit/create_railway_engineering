package com.echorbit.railwayengineering.logic;

/**
 * 编组场尺度规范：把《铁路站场及枢纽》（李海鹰、张超，中国铁道出版社 2011）第四篇
 * 的驼峰设计参数换成方块数，作为建筑、数据包和方块逻辑的统一口径。
 *
 * <p><b>两套比例尺，故意分开：</b>
 * <ul>
 *   <li><b>建筑尺度</b> {@link #M_PER_BLOCK} = 1.7 m/格。依据：Create 一节车厢 8 格，
 *       对应 C62 敞车全长 13.4 m，13.4/8 ≈ 1.68。用它算站场宽度、股道间距、坡长。</li>
 *   <li><b>速度尺度</b> 按 1 格 = 1 m 计。纯为了手感：真实连挂速度 1.4 m/s 若按 1.7 m/格
 *       折算只有 0.041 格/刻，在游戏里慢得看不出在动。按 1 m/格 得 0.07 格/刻，
 *       视觉上正好是"车在慢慢滑"。</li>
 * </ul>
 *
 * <p>所有常量都标了出处页码，改数值前先回去对书。
 */
public final class YardSpec {
    /** 建筑尺度：每格代表的实际长度（米）。 */
    public static final double M_PER_BLOCK = 1.7;

    // ── 驼峰分类（P178）───────────────────────────────────────────────
    /** 大能力驼峰：日解体 &gt;4000 辆，≥30 条调车线，2 条溜放线。 */
    public static final int LARGE_TRACKS_MIN = 30;
    /** 中能力驼峰：日解体 2000~4000 辆，17~29 条调车线。 */
    public static final int MEDIUM_TRACKS_MIN = 17;
    /** 小能力驼峰：日解体 &lt;2000 辆，≤16 条调车线，1 条溜放线。 */
    public static final int SMALL_TRACKS_MAX = 16;

    // ── 平面布置（P200、P212、P213）──────────────────────────────────
    /** 相邻调车线线间距 5 m（P200「路间距不应小于 4 m」，常用 5 m）。 */
    public static final int TRACK_PITCH = blocks(5.0);          // 3 格
    /** 两条推送线之间的线间距 ≥6.5 m（P212）。 */
    public static final int PUSH_TRACK_PITCH = blocks(6.5);     // 4 格
    /** 峰顶至第一分路道岔基本轨缝 30~40 m（加速坡 30~55‰ 时，P200）。 */
    public static final int CREST_TO_FIRST_SWITCH = blocks(35.0); // 21 格
    /** 车场制动位（Ⅲ 制动位）长度 25 m（P203 算例）。 */
    public static final int YARD_BRAKE_LENGTH = blocks(25.0);   // 15 格
    /** 制动位出口后的直线段至少一辆车 14 m（P200）。 */
    public static final int BRAKE_TO_CURVE = blocks(14.0);      // 8 格
    /** 打靶区长度 100 m（P203 算例）。 */
    public static final int SHOT_AREA = blocks(100.0);          // 59 格
    /** 禁溜线有效长：12 条以上调车线取 150 m，以下取 100 m（P213）。 */
    public static final int NO_HUMP_SIDING_LONG = blocks(150.0); // 88 格
    public static final int NO_HUMP_SIDING_SHORT = blocks(100.0); // 59 格

    // ── 纵断面（P205、P206）────────────────────────────────────────
    /** 峰顶平台净长：压钩坡 + 加速坡之间的平坡，实测常用 8~12 m。 */
    public static final int CREST_PLATFORM = blocks(10.0);      // 6 格
    /** 压钩坡 ≥10‰、长 ≥50 m（P212），提钩需要。 */
    public static final int COUPLER_GRADE_LENGTH = blocks(50.0); // 29 格
    /** 加速坡 35~55‰；中间坡第二段 ≥8‰；道岔区坡平均 ≤2.5‰（P206）。 */
    public static final int ACCEL_GRADE_PERMILLE_MIN = 35;
    public static final int ACCEL_GRADE_PERMILLE_MAX = 55;
    /** 迂回线坡度 ≤20‰（P213）。 */
    public static final int AROUND_TRACK_PERMILLE_MAX = 20;

    /**
     * 峰高：36 股道点连式驼峰算例 3.481 m（P204）。换到 1.7 m/格 ≈ 2 格。
     * <p>Create 的上坡轨道是 1:2（每格升 0.5 格），40‰ 的真实坡度根本做不出来，
     * 所以建筑上只能用「1:2 坡轨降 2 格」，把坡度差留给方块逻辑去补。
     */
    public static final int HUMP_HEIGHT = (int) Math.round(3.481 / M_PER_BLOCK); // 2 格

    // ── 调速设备（P181、P182）───────────────────────────────────────
    /** T·JK 型钳夹式减速器：单组 6 节、全长 12.5 m、全制动 0.4 s、全缓解 1.2 s。 */
    public static final int RETARDER_LENGTH = blocks(12.5);      // 7 格
    public static final int RETARDER_CLAMP_TICKS = 8;            // 0.4 s
    public static final int RETARDER_RELEASE_TICKS = 24;         // 1.2 s
    /** 减速器最大允许入口速度 5 m/s（P181 表 4-1-1 取常用值）。 */
    public static final double RETARDER_MAX_ENTRY_MPS = 5.0;

    /** T·DJ 型减速顶：临界速度 0~5 m/s 可调，最高限制速度 25 km/h。 */
    public static final double POT_MAX_MPS = 25.0 / 3.6;         // 6.94 m/s
    /** 减速顶安装间距：真实约每 5~7.5 m 一个，取 5 m。 */
    public static final int POT_PITCH = blocks(5.0);             // 3 格
    /** 顶群长度：调车线头部密集布顶段，常用 30~50 m。 */
    public static final int POT_GROUP_LENGTH = blocks(40.0);     // 24 格
    /** 单个减速顶制动功 0.1~0.135 t·m/轮次（最小轮重 1.625 t，P181）。 */
    public static final double POT_WORK_PER_AXLE = 0.135;        // t·m

    /**
     * 减速顶临界速度档位，单位 格/刻（速度尺度 1 格 = 1 m）。
     *
     * <p>取值依据《中国铁路减速顶与调速技术》(2012) 第三章：外侧减速顶出厂只有 I 档、速度阀开量不可调，
     * TDW901C 为 1.25 m/s（4.5 km/h），TDJ-303B/402B 为 1.11 m/s（4.0 km/h）。
     * 这里保留四档便于编组场调不同车组，但前三档都在书中的实测区间内，
     * 第四档 1.4 m/s 是 P201 规定的连挂速度，用作上限。
     *
     * <p>0.05 / 0.0555 / 0.0625 / 0.07 格/刻 = 1.00 / 1.11 / 1.25 / 1.40 m/s = 3.6 / 4.0 / 4.5 / 5.0 km/h。
     */
    public static final double[] POT_CRITICAL_STEPS = {0.05, 0.0555, 0.0625, 0.07};
    public static final int POT_DEFAULT_STEP = 2;

    /** 推峰速度 1.4~1.9 m/s（P200）；换算成 格/刻 是 0.07~0.095。 */
    public static final double PUSH_SPEED_MIN = 1.4 / 20.0;
    public static final double PUSH_SPEED_MAX = 1.9 / 20.0;

    private YardSpec() {
    }

    /** 米 → 方块（四舍五入）。 */
    public static int blocks(double meters) {
        return (int) Math.round(meters / M_PER_BLOCK);
    }

    /** 米/秒 → 格/刻（速度尺度 1 格 = 1 m）。 */
    public static double mpsToBlocksPerTick(double mps) {
        return mps / 20.0;
    }

    /** 格/刻 → 公里/小时（速度尺度 1 格 = 1 m），仅用于提示文本。 */
    public static double blocksPerTickToKmh(double bpt) {
        return bpt * 20.0 * 3.6;
    }
}
