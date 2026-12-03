package com.echorbit.railwayengineering.blockentity;

import com.echorbit.railwayengineering.block.RetarderTrackBlock;
import com.echorbit.railwayengineering.logic.RetarderDrive;
import com.echorbit.railwayengineering.logic.SableBogeys;
import com.echorbit.railwayengineering.logic.SimuRailBridge;
import com.echorbit.railwayengineering.logic.YardScanner;
import com.echorbit.railwayengineering.logic.YardSpec;
import com.echorbit.railwayengineering.registry.ModBlockEntities;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.HolderLookup;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.level.Level;
import com.simibubi.create.content.trains.track.TrackBlockEntity;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockState;

/**
 * 轨道减速顶的方块实体：制动、顶帽动画，外加 <b>Create 的贝塞尔连接存储</b>。
 *
 * <p>必须继承 {@code TrackBlockEntity}：这个方块可以用铺轨的方式单独铺设，
 * 而 {@code TrackPlacement} 铺完曲线后会把 {@code BezierConnection} 塞进
 * {@code level.getBlockEntity(pos)}，那里先做 {@code instanceof TrackBlockEntity}
 * 判断——不继承的话曲线和坡道会"铺得出来但接不上"，轨道图是断的。
 *
 * <p>一对减速顶是同一个方块的模型元素，切换一次 {@link RetarderTrackBlock#PRESSED}
 * 左右两台同时动作。压在顶上的判定、临界速度、制动覆盖全在 {@link RetarderDrive}，
 * 与地面减速顶共用同一套逻辑。
 */
public class RetarderTrackBlockEntity extends TrackBlockEntity {
    private static final String TAG_STEP = "critical_step";
    private static final String TAG_PRESS = "press_ticks";

    private final RetarderDrive drive = new RetarderDrive();

    public RetarderTrackBlockEntity(BlockPos pos, BlockState state) {
        super(ModBlockEntities.RETARDER_TRACK.get(), pos, state);
    }

    public double criticalSpeed() {
        return drive.criticalSpeed();
    }

    public double cycleCritical() {
        setChanged();
        return drive.cycleCritical();
    }

    public static void tick(Level level, BlockPos pos, BlockState state, RetarderTrackBlockEntity be) {
        be.tick();
    }

    @Override
    public void tick() {
        // 先跑 Create 自己那套（连接校验、倾斜平滑），再算减速顶
        super.tick();
        Level level = getLevel();
        BlockPos pos = worldPosition;
        BlockState state = getBlockState();
        if (level == null || level.isClientSide) {
            return;
        }
        // 外部工具（WorldEdit / Axiom）直接改区块时不走 onRemove，方块实体会留在这里
        if (!(level.getBlockState(pos).getBlock() instanceof RetarderTrackBlock)) {
            level.removeBlockEntity(pos);
            return;
        }

        // 只有直股才有减速顶。曲线/坡道/道岔形状铺得出来，但上面不装顶，
        // 也就没有制动与压下动作。
        if (!RetarderTrackBlock.isStraightShape(state.getValue(com.simibubi.create.content.trains.track.TrackBlock.SHAPE))) {
            return;
        }
        Direction axis = RetarderTrackBlock.axisOf(state);
        boolean pressed = drive.tick(level, pos, axis);
        if (state.getValue(RetarderTrackBlock.PRESSED) != pressed) {
            BlockState want = state.setValue(RetarderTrackBlock.PRESSED, pressed);
            level.setBlock(pos, want, Block.UPDATE_ALL);
            if (pressed) {
                // 顶帽落座的一声闷响，音量压低，顶群连成一片时不会吵
                level.playSound(null, pos, SoundEvents.METAL_PRESSURE_PLATE_CLICK_ON,
                        SoundSource.BLOCKS, 0.22f, 1.6f);
            }
        }
    }

    /**
     * {@code /create_railway_engineering pot probe} 的正文（轨道版）：与地面版输出同一套判断依据。
     */
    public static List<String> probe(Level level, BlockPos pos, BlockState state) {
        List<String> out = new ArrayList<>();
        if (!(level.getBlockEntity(pos) instanceof RetarderTrackBlockEntity be)) {
            out.add("这个位置不是轨道减速顶（没有方块实体）");
            return out;
        }
        Direction axis = RetarderTrackBlock.axisOf(state);
        double critical = be.criticalSpeed();
        out.add(String.format(Locale.ROOT, "轨道减速顶 %s · 轨道走向 %s · 档位 %d/%d · 临界 %.1f km/h（%.3f 格/刻）",
                pos.toShortString(), axis, be.drive.criticalStep() + 1,
                YardSpec.POT_CRITICAL_STEPS.length,
                YardSpec.blocksPerTickToKmh(critical), critical));
        out.add("SimuRail：" + SimuRailBridge.status());
        out.add(String.format(Locale.ROOT, "速度单位：格/秒 ÷%.0f（%s）", RetarderDrive.factor(),
                RetarderDrive.calibrated() ? "已按现场对比标定" : "默认值，等有车经过再确认"));
        out.add("Sable 子世界：" + (SableBogeys.available()
                ? "已接入，当前 " + SableBogeys.subLevelCount(level) + " 个"
                : "未接入（" + SableBogeys.lastError() + "）"));
        out.add("状态：pressed=" + state.getValue(RetarderTrackBlock.PRESSED) + "（顶帽压下）");

        List<YardScanner.Contact> contacts = YardScanner.contacts(level, pos, axis, 1, 1.3);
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
                    YardSpec.blocksPerTickToKmh(v), source, verdict));
        }
        if (contacts.isEmpty()) {
            out.add("  （没车时这是正常结果；有车经过还是 0 个，多半是转向架没被子世界列表扫到）");
        }
        return out;
    }

    /** 拆掉/替换方块时松掉所有制动覆盖。 */
    public void releaseAll(BlockPos controller) {
        drive.releaseAll(controller);
    }

    /** SmartBlockEntity 把 saveAdditional 收成 final 了，只能覆写 write/read。 */
    @Override
    protected void write(CompoundTag tag, HolderLookup.Provider registries, boolean clientPacket) {
        super.write(tag, registries, clientPacket);
        tag.putInt(TAG_STEP, drive.criticalStep());
        tag.putInt(TAG_PRESS, drive.pressTicks());
    }

    @Override
    protected void read(CompoundTag tag, HolderLookup.Provider registries, boolean clientPacket) {
        super.read(tag, registries, clientPacket);
        drive.setCriticalStep(tag.getInt(TAG_STEP));
        drive.setPressTicks(tag.getInt(TAG_PRESS));
    }

    /** SmartBlockEntity 的 setRemoved 是 final，移除钩子改在这里。 */
    @Override
    public void remove() {
        if (level != null && !level.isClientSide) {
            drive.releaseAll(worldPosition);
        }
        super.remove();
    }
}
