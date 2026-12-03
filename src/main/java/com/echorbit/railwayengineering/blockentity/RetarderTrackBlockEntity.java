package com.echorbit.railwayengineering.blockentity;

import com.echorbit.railwayengineering.block.RetarderTrackBlock;
import com.echorbit.railwayengineering.logic.LoadSnapshot;
import com.echorbit.railwayengineering.logic.ProbeReport;
import com.echorbit.railwayengineering.logic.RetarderDrive;
import com.echorbit.railwayengineering.logic.TrainLoad;
import com.echorbit.railwayengineering.registry.ModBlockEntities;
import com.simibubi.create.api.equipment.goggles.IHaveGoggleInformation;
import com.simibubi.create.content.trains.track.TrackBlock;
import com.simibubi.create.content.trains.track.TrackBlockEntity;
import java.util.List;
import java.util.Locale;
import net.minecraft.ChatFormatting;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.HolderLookup;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;

/**
 * 轨道减速顶的方块实体：制动与顶帽动画，外加 Create 的贝塞尔连接存储。
 *
 * <p>必须继承 {@code TrackBlockEntity}：本方块可以直接用铺轨方式铺设，铺完曲线后
 * {@code TrackPlacement} 会把 {@code BezierConnection} 写进该位置的方块实体，并在写入前
 * 做 {@code instanceof TrackBlockEntity} 判断。不继承的话曲线与坡道会「铺得出来但接不上」，
 * 轨道图是断的。
 *
 * <p>检测与制动委托给 {@link RetarderDrive}，与地面减速顶共用同一套判断。
 */
public class RetarderTrackBlockEntity extends TrackBlockEntity implements IHaveGoggleInformation {
    private static final String TAG_STEP = "critical_step";
    private static final String TAG_PRESS = "press_ticks";
    private static final String TAG_BRAKE = "braking";

    /** 护目镜面板的数据行键前缀，具体文案在语言文件里。 */
    private static final String GOGGLE = "create_railway_engineering.goggles.";

    private final RetarderDrive drive = new RetarderDrive();

    /**
     * 最近一次 tick 是否在出力。护栏要求：这个值要同步给客户端，护目镜面板才读得到；
     * 顶上压没压下去看方块状态 {@code PRESSED} 就够了，不必再同步。
     */
    private boolean braking;

    /** 最近经过车辆的数据，面板要读，所以随 clientPacket 一起同步。 */
    private final LoadSnapshot load = new LoadSnapshot();
    /** 上次算过的转向架，避免每 tick 重算。 */
    private BlockEntity loadFor;

    public RetarderTrackBlockEntity(BlockPos pos, BlockState state) {
        super(ModBlockEntities.RETARDER_TRACK.get(), pos, state);
    }

    public double criticalSpeed() {
        return drive.criticalSpeed();
    }

    public double cycleCritical() {
        double speed = drive.cycleCritical();
        // 档位存在方块实体里，客户端面板要靠 clientPacket 那份 NBT 才知道改了
        notifyUpdate();
        return speed;
    }

    /**
     * 工程师护目镜面板。
     *
     * <p>照 Create 的做法：{@code GoggleOverlayRenderer.renderOverlay} 对鼠标指向的方块实体做
     * {@code instanceof IHaveGoggleInformation} 判断，并且只在玩家戴着护目镜时调用本方法；
     * 返回 {@code true} 才画那个盒子。Create 自己用 {@code CreateLang...forGoggles(tooltip)}
     * 排版，这里没有 catnip 依赖，直接给灰色小字 + 一个前导空格，成品观感一致。
     *
     * <p>只有直股（ZO / XO / 平地斜线）才有减速顶，别的形状返回 false，免得对着普通曲线
     * 冒出一个空面板。
     */
    @Override
    public boolean addToGoggleTooltip(List<Component> tooltip, boolean isPlayerSneaking) {
        BlockState state = getBlockState();
        if (!(state.getBlock() instanceof RetarderTrackBlock)) {
            return false;
        }
        if (!RetarderTrackBlock.isStraightShape(state.getValue(TrackBlock.SHAPE))) {
            return false;
        }
        boolean pressed = state.getValue(RetarderTrackBlock.PRESSED);
        boolean builtin = !state.getValue(RetarderTrackBlock.MOUNTED);

        tooltip.add(row(Component.translatable(GOGGLE + "step",
                drive.criticalStep() + 1, RetarderDrive.POT_CRITICAL_STEPS.length)));
        tooltip.add(row(Component.translatable(GOGGLE + "critical", kmh())));
        tooltip.add(row(Component.translatable(GOGGLE + (pressed ? "cap.down" : "cap.up"))));
        tooltip.add(row(Component.translatable(GOGGLE + (braking ? "working.on" : "working.off"))));
        tooltip.add(row(Component.translatable(GOGGLE + (builtin ? "mount.builtin" : "mount.addon"))));
        // 最近经过的车辆：车型、轴数、本架 / 单轴载荷、本节与全列重量。
        // 文案与数据格式都在 LoadSnapshot 里，地面减速顶共用同一份。
        load.addRows(tooltip, GOGGLE);
        return true;
    }

    /** 面板里的一行：与 Create 的 {@code forGoggles} 一致的缩进与灰色。 */
    private static Component row(Component value) {
        return Component.literal(" ").append(value).withStyle(ChatFormatting.GRAY);
    }

    private String kmh() {
        return String.format(Locale.ROOT, "%.1f", RetarderDrive.blocksPerTickToKmh(drive.criticalSpeed()));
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
        // 外部工具直接改区块时不走 onRemove，方块实体会留在这里
        if (!(level.getBlockState(pos).getBlock() instanceof RetarderTrackBlock)) {
            level.removeBlockEntity(pos);
            return;
        }
        // 只有平地直股装顶；曲线、坡道、道岔铺得出来，但没有制动与压下动作
        if (!RetarderTrackBlock.isStraightShape(state.getValue(TrackBlock.SHAPE))) {
            return;
        }
        // 斜线的走向是 (±1, ±1)，Direction 表达不了，用向量
        double[] dir = RetarderTrackBlock.trackDirection(state);
        RetarderDrive.State st = drive.tick(level, pos, dir[0], dir[1]);

        // 有车刚经过就重算一次载重。按转向架缓存，同一列车经过多台设备时
        // TrainLoad 内部按 tick 复用结果，不会把全子世界的质量重复累加。
        BlockEntity passing = drive.lastBogey();
        if (passing != null && passing != loadFor) {
            loadFor = passing;
            applyLoad(TrainLoad.of(level, passing, dir[0], dir[1]));
            sendData();
        }

        if (braking != st.braking()) {
            braking = st.braking();
            // 只补发方块实体数据；顶帽那次 setBlock 本身已经发过方块更新了
            sendData();
        }
        if (state.getValue(RetarderTrackBlock.PRESSED) != st.pressed()) {
            level.setBlock(pos, state.setValue(RetarderTrackBlock.PRESSED, st.pressed()), Block.UPDATE_ALL);
            if (st.pressed()) {
                // 顶帽落座的一声闷响，音量压低，连成排时不会吵
                level.playSound(null, pos, SoundEvents.METAL_PRESSURE_PLATE_CLICK_ON,
                        SoundSource.BLOCKS, 0.22f, 1.6f);
            }
        }
    }

    /** 把一次载重计算的结果落到快照上（随后由 {@code write(clientPacket)} 同步）。 */
    private void applyLoad(TrainLoad.Report r) {
        load.apply(r);
    }

    /** {@code /create_railway_engineering pot probe} 的正文（轨道版）。 */
    public static List<Component> probe(Level level, BlockPos pos, BlockState state) {
        if (!(level.getBlockEntity(pos) instanceof RetarderTrackBlockEntity be)) {
            return List.of(Component.translatable(ProbeReport.KEY + "not.track"));
        }
        Direction axis = RetarderTrackBlock.axisOf(state);
        Component stateLine = Component.translatable(ProbeReport.KEY + "state.track",
                state.getValue(RetarderTrackBlock.PRESSED));
        return ProbeReport.build(level, pos, axis, be.drive.criticalStep(),
                be.criticalSpeed(), state.getBlock().getDescriptionId(), stateLine);
    }

    /** 拆掉或替换方块时松掉所有制动覆盖。 */
    public void releaseAll(BlockPos controller) {
        drive.releaseAll(controller);
    }

    /** SmartBlockEntity 把 saveAdditional 收成 final 了，只能覆写 write / read。 */
    @Override
    protected void write(CompoundTag tag, HolderLookup.Provider registries, boolean clientPacket) {
        super.write(tag, registries, clientPacket);
        tag.putInt(TAG_STEP, drive.criticalStep());
        tag.putInt(TAG_PRESS, drive.pressTicks());
        tag.putBoolean(TAG_BRAKE, braking);
        load.write(tag);
    }

    @Override
    protected void read(CompoundTag tag, HolderLookup.Provider registries, boolean clientPacket) {
        super.read(tag, registries, clientPacket);
        drive.setCriticalStep(tag.getInt(TAG_STEP));
        drive.setPressTicks(tag.getInt(TAG_PRESS));
        braking = tag.getBoolean(TAG_BRAKE);
        load.read(tag);
    }

    /** SmartBlockEntity 的 setRemoved 是 final，移除钩子改在 remove。 */
    @Override
    public void remove() {
        if (level != null && !level.isClientSide) {
            drive.releaseAll(worldPosition);
        }
        super.remove();
    }
}
