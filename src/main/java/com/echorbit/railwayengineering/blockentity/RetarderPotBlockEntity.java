package com.echorbit.railwayengineering.blockentity;

import com.echorbit.railwayengineering.block.RetarderPotBlock;
import com.echorbit.railwayengineering.logic.RetarderDrive;
import com.echorbit.railwayengineering.logic.SableBogeys;
import com.echorbit.railwayengineering.logic.SimuRailBridge;
import com.echorbit.railwayengineering.logic.YardScanner;
import com.echorbit.railwayengineering.logic.YardSpec;
import com.echorbit.railwayengineering.registry.ModBlockEntities;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.HolderLookup;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;

/**
 * 减速顶：无外部能源、无外部控制，只有车辆速度高于临界速度时才顶住车轮。
 * 这与现实里的"油气减速顶"一致——慢车通过时顶帽被压下去，不起制动作用。
 *
 * <p>临界速度可在 4 档之间切换（右键），对应 P182 的"可控减速顶"思路：
 * 1.0 / 1.4 / 1.8 / 2.2 m/s，默认 1.4 m/s —— 正是《铁路站场及枢纽》P201 规定的连挂速度。
 *
 * <p>只认 Create: SimuRail 的物理转向架（{@code PhysicsBogeyBlockEntity}），
 * 原版 Create 的 contraption 列车扫不到，也不打算适配——那种车没有可施加制动力的刚体。
 *
 * <p>两件事必须每 tick 做，别省：
 * <ul>
 *   <li>制动覆盖带时间戳，SimuRail 在 {@code now - 时间戳 > 2} 时直接丢弃，
 *       隔一 tick 刷一次就会掉档。</li>
 *   <li>顶帽压下是纯视觉状态（{@link RetarderPotBlock#PRESSED}），车轮在顶上那几刻压下去，
 *       走后留 {@link #PRESS_HOLD} 刻缓冲再弹起，免得在方块边界上闪。</li>
 * </ul>
 */
public class RetarderPotBlockEntity extends BlockEntity {
    /** 默认临界速度，单位 格/刻。0.07 格/刻 = 1.4 m/s = 5 km/h。 */
    public static final double CRITICAL_SPEED = YardSpec.POT_CRITICAL_STEPS[YardSpec.POT_DEFAULT_STEP];
    /** 空场时每 4 tick 扫一次就够；有车时每 tick 扫，才能续上制动覆盖。 */
    private static final int IDLE_PERIOD = 4;
    /**
     * 顶力。油气顶是弹簧预压，顶力基本恒定，不随超速量变——所以这里给固定值。
     * 12 级 = (12/15)² ≈ 64% 制动力，5 km/h 的车在顶群首台就被压到临界速度附近。
     */
    /** 顶力级数：与轨道版共用 {@link RetarderDrive#STRENGTH}，见那里的折算说明。 */
    private static final int STRENGTH = RetarderDrive.STRENGTH;
    /** 车轮离开后顶帽还压着几刻：转向架按格跳，不留缓冲会闪。 */
    private static final int PRESS_HOLD = 5;
    private static final String TAG_STEP = "critical_step";
    private static final String TAG_PRESS = "press_ticks";

    /** 临界速度档位下标，见 {@link YardSpec#POT_CRITICAL_STEPS}。 */
    private int criticalStep = YardSpec.POT_DEFAULT_STEP;

    /** 顶帽剩余压下的刻数。 */
    private int pressTicks;

    /** 上一轮扫到车没有。空场时把扫描降到 1/4 频率。 */
    private boolean warm;

    private final Set<BlockEntity> braking = new HashSet<>();

    public RetarderPotBlockEntity(BlockPos pos, BlockState state) {
        super(ModBlockEntities.RETARDER_POT.get(), pos, state);
    }

    /** 当前档位的临界速度（格/刻）。 */
    public double criticalSpeed() {
        return YardSpec.POT_CRITICAL_STEPS[criticalStep];
    }

    /** 右键切换档位，返回新档位的临界速度（格/刻）。 */
    public double cycleCritical() {
        criticalStep = (criticalStep + 1) % YardSpec.POT_CRITICAL_STEPS.length;
        setChanged();
        return criticalSpeed();
    }

    public static void tick(Level level, BlockPos pos, BlockState state, RetarderPotBlockEntity be) {
        if (level.isClientSide) {
            return;
        }
        long now = level.getGameTime();
        if (!be.warm && now % IDLE_PERIOD != 0L) {
            return;
        }

        Direction track = state.getValue(RetarderPotBlock.FACING);
        List<YardScanner.Contact> contacts = YardScanner.contacts(level, pos, track, 1, 1.3);
        double critical = be.criticalSpeed();

        boolean wheelOn = false;
        boolean braked = false;
        Set<BlockEntity> current = new HashSet<>();
        for (YardScanner.Contact c : contacts) {
            // 车轮就在顶正上方（本格、横向不出股道）→ 顶帽被压下去
            if (Math.abs(c.along()) < 1.0 && c.lateral() <= 1.5) {
                wheelOn = true;
            }
            double v = speedOf(level, c);
            if (v <= critical) {
                continue;
            }
            SimuRailBridge.brake(c.entity(), pos, strengthFor());
            current.add(c.entity());
            braked = true;
        }

        if (contacts.isEmpty()) {
            be.warm = false;
        } else {
            be.warm = true;
        }

        // 车走了、或慢到临界速度以下，都要把覆盖撤掉，否则会在 SimuRail 里留幽灵制动
        be.braking.removeIf(entity -> {
            if (current.contains(entity)) {
                return false;
            }
            SimuRailBridge.release(entity, pos);
            return true;
        });
        be.braking.addAll(current);

        if (wheelOn) {
            be.pressTicks = PRESS_HOLD;
        } else if (be.pressTicks > 0) {
            be.pressTicks--;
        }

        boolean pressed = be.pressTicks > 0;
        // 两个属性一次写掉：分两次 setBlock 会各自触发一遍邻居更新
        BlockState want = state;
        if (state.getValue(RetarderPotBlock.ACTIVE) != braked) {
            want = want.setValue(RetarderPotBlock.ACTIVE, braked);
        }
        if (state.getValue(RetarderPotBlock.PRESSED) != pressed) {
            want = want.setValue(RetarderPotBlock.PRESSED, pressed);
            if (pressed) {
                // 顶帽落座的一声闷响，音量压低，顶群连成一片时不会吵
                level.playSound(null, pos, SoundEvents.METAL_PRESSURE_PLATE_CLICK_ON,
                        SoundSource.BLOCKS, 0.22f, 1.6f);
            }
        }
        if (want != state) {
            level.setBlock(pos, want, Block.UPDATE_ALL);
        }
    }

    /** 优先用 SimuRail 自己算的线速度；读不到才退回格子位移估计。 */
    public static double speedOf(Level level, YardScanner.Contact c) {
        double v = SimuRailBridge.speedBpt(c.entity());
        return Double.isNaN(v) ? YardScanner.speed(level, c.entity(), c.pos()) : v;
    }

    /** 顶力恒定：现实里的油气顶靠弹簧预压，不会因为车快就顶得更狠。 */
    private static int strengthFor() {
        return STRENGTH;
    }

    /**
     * {@code /create_railway_engineering pot probe} 的正文：这台顶对自己看到的车的判断依据。
     * 出问题时分得清是"没找到车"、"速度读错"还是"SimuRail 没接上"。
     */
    public static List<String> probe(Level level, BlockPos pos, BlockState state) {
        List<String> out = new ArrayList<>();
        if (!(level.getBlockEntity(pos) instanceof RetarderPotBlockEntity be)) {
            out.add("这个位置不是减速顶（没有方块实体）");
            return out;
        }
        Direction track = state.getValue(RetarderPotBlock.FACING);
        double critical = be.criticalSpeed();
        out.add(String.format(Locale.ROOT, "减速顶 %s · 轨道走向 %s · 档位 %d/%d · 临界 %.1f km/h（%.3f 格/刻）",
                pos.toShortString(), track, be.criticalStep + 1, YardSpec.POT_CRITICAL_STEPS.length,
                YardSpec.blocksPerTickToKmh(critical), critical));
        out.add("SimuRail：" + SimuRailBridge.status());
        out.add(String.format(Locale.ROOT, "速度单位：格/秒 ÷%.0f（%s）", RetarderDrive.factor(),
                RetarderDrive.calibrated() ? "已按现场对比标定" : "默认值，等有车经过再确认"));
        out.add(String.format(Locale.ROOT, "状态：active=%s（制动中） pressed=%s（顶帽压下）",
                state.getValue(RetarderPotBlock.ACTIVE), state.getValue(RetarderPotBlock.PRESSED)));

        out.add("Sable 子世界：" + (SableBogeys.available()
                ? "已接入，当前 " + SableBogeys.subLevelCount(level) + " 个"
                : "未接入（" + SableBogeys.lastError() + "）"));
        List<YardScanner.Contact> contacts = YardScanner.contacts(level, pos, track, 1, 1.3);
        out.add("扫描范围：" + contacts.size() + " 个物理转向架");
        for (YardScanner.Contact c : contacts) {
            double raw = SimuRailBridge.speedRaw(c.entity());
            double v = speedOf(level, c);
            String source = Double.isNaN(raw)
                    ? "坐标采样"
                    : String.format(Locale.ROOT, "SimuRail 原始 %.3f ÷%.0f", raw, RetarderDrive.factor());
            String verdict = v > critical ? "制动 " + strengthFor() + " 级" : "低于临界，不制动";
            out.add(String.format(Locale.ROOT, "  (%.1f, %.1f, %.1f) 沿轨 %+.1f 横向 %.1f · %.1f km/h（%s）→ %s",
                    c.wx(), c.wy(), c.wz(), c.along(), c.lateral(),
                    YardSpec.blocksPerTickToKmh(v), source, verdict));
        }
        if (contacts.isEmpty()) {
            out.add("  （没车时这是正常结果；有车经过还是 0 个，多半是转向架没被子世界列表扫到）");
        }
        return out;
    }

    @Override
    protected void saveAdditional(CompoundTag tag, HolderLookup.Provider registries) {
        super.saveAdditional(tag, registries);
        tag.putInt(TAG_STEP, criticalStep);
        tag.putInt(TAG_PRESS, pressTicks);
    }

    @Override
    protected void loadAdditional(CompoundTag tag, HolderLookup.Provider registries) {
        super.loadAdditional(tag, registries);
        int step = tag.getInt(TAG_STEP);
        criticalStep = step >= 0 && step < YardSpec.POT_CRITICAL_STEPS.length
                ? step : YardSpec.POT_DEFAULT_STEP;
        pressTicks = tag.getInt(TAG_PRESS);
    }

    @Override
    public void setRemoved() {
        if (level != null && !level.isClientSide) {
            for (BlockEntity entity : braking) {
                SimuRailBridge.release(entity, worldPosition);
            }
        }
        braking.clear();
        super.setRemoved();
    }
}
