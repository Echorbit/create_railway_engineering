package com.echorbit.railwayengineering.blockentity;

import com.echorbit.railwayengineering.block.RetarderTrackBlock;
import com.echorbit.railwayengineering.logic.ProbeReport;
import com.echorbit.railwayengineering.logic.RetarderDrive;
import com.echorbit.railwayengineering.registry.ModBlockEntities;
import com.simibubi.create.content.trains.track.TrackBlock;
import com.simibubi.create.content.trains.track.TrackBlockEntity;
import java.util.List;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.HolderLookup;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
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
        // 外部工具直接改区块时不走 onRemove，方块实体会留在这里
        if (!(level.getBlockState(pos).getBlock() instanceof RetarderTrackBlock)) {
            level.removeBlockEntity(pos);
            return;
        }
        // 只有直股装顶；曲线、坡道、道岔铺得出来，但没有制动与压下动作
        if (!RetarderTrackBlock.isStraightShape(state.getValue(TrackBlock.SHAPE))) {
            return;
        }
        Direction axis = RetarderTrackBlock.axisOf(state);
        RetarderDrive.State st = drive.tick(level, pos, axis);
        if (state.getValue(RetarderTrackBlock.PRESSED) != st.pressed()) {
            level.setBlock(pos, state.setValue(RetarderTrackBlock.PRESSED, st.pressed()), Block.UPDATE_ALL);
            if (st.pressed()) {
                // 顶帽落座的一声闷响，音量压低，连成排时不会吵
                level.playSound(null, pos, SoundEvents.METAL_PRESSURE_PLATE_CLICK_ON,
                        SoundSource.BLOCKS, 0.22f, 1.6f);
            }
        }
    }

    /** {@code /create_railway_engineering pot probe} 的正文（轨道版）。 */
    public static List<String> probe(Level level, BlockPos pos, BlockState state) {
        if (!(level.getBlockEntity(pos) instanceof RetarderTrackBlockEntity be)) {
            return List.of("这个位置不是轨道减速顶（没有方块实体）");
        }
        Direction axis = RetarderTrackBlock.axisOf(state);
        String stateLine = "状态：pressed=" + state.getValue(RetarderTrackBlock.PRESSED) + "（顶帽压下）";
        return ProbeReport.build(level, pos, axis, be.drive.criticalStep(),
                be.criticalSpeed(), "轨道减速顶", stateLine);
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
    }

    @Override
    protected void read(CompoundTag tag, HolderLookup.Provider registries, boolean clientPacket) {
        super.read(tag, registries, clientPacket);
        drive.setCriticalStep(tag.getInt(TAG_STEP));
        drive.setPressTicks(tag.getInt(TAG_PRESS));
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
