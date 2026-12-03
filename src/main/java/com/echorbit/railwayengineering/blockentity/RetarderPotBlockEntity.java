package com.echorbit.railwayengineering.blockentity;

import com.echorbit.railwayengineering.block.RetarderPotBlock;
import com.echorbit.railwayengineering.logic.ProbeReport;
import com.echorbit.railwayengineering.logic.RetarderDrive;
import com.echorbit.railwayengineering.registry.ModBlockEntities;
import java.util.List;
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
 * 地面减速顶的方块实体。
 *
 * <p>本身不判断速度，检测与制动全部委托给 {@link RetarderDrive}；这里只负责把结果落到方块状态、
 * 补一声顶帽落座的响动，以及存读档。
 *
 * <p>只认 SimuRail 的物理转向架：原版 Create 的 contraption 列车没有可施加制动力的刚体，
 * 扫不到也不作适配。
 */
public class RetarderPotBlockEntity extends BlockEntity {
    private static final String TAG_STEP = "critical_step";
    private static final String TAG_PRESS = "press_ticks";

    private final RetarderDrive drive = new RetarderDrive();

    public RetarderPotBlockEntity(BlockPos pos, BlockState state) {
        super(ModBlockEntities.RETARDER_POT.get(), pos, state);
    }

    public double criticalSpeed() {
        return drive.criticalSpeed();
    }

    public double cycleCritical() {
        setChanged();
        return drive.cycleCritical();
    }

    public static void tick(Level level, BlockPos pos, BlockState state, RetarderPotBlockEntity be) {
        if (level.isClientSide) {
            return;
        }
        Direction track = state.getValue(RetarderPotBlock.FACING);
        RetarderDrive.State st = be.drive.tick(level, pos, track);
        // 两个属性一次写掉：分两次 setBlock 会各自触发一遍邻居更新
        BlockState want = state
                .setValue(RetarderPotBlock.ACTIVE, st.braking())
                .setValue(RetarderPotBlock.PRESSED, st.pressed());
        if (want != state) {
            boolean landing = st.pressed() && !state.getValue(RetarderPotBlock.PRESSED);
            level.setBlock(pos, want, Block.UPDATE_ALL);
            if (landing) {
                // 顶帽落座的一声闷响，音量压低，连成排时不会吵
                level.playSound(null, pos, SoundEvents.METAL_PRESSURE_PLATE_CLICK_ON,
                        SoundSource.BLOCKS, 0.22f, 1.6f);
            }
        }
    }

    /** {@code /create_railway_engineering pot probe} 的正文。 */
    public static List<String> probe(Level level, BlockPos pos, BlockState state) {
        if (!(level.getBlockEntity(pos) instanceof RetarderPotBlockEntity be)) {
            return List.of("这个位置不是减速顶（没有方块实体）");
        }
        Direction track = state.getValue(RetarderPotBlock.FACING);
        String stateLine = String.format("状态：active=%s（制动中） pressed=%s（顶帽压下）",
                state.getValue(RetarderPotBlock.ACTIVE), state.getValue(RetarderPotBlock.PRESSED));
        return ProbeReport.build(level, pos, track, be.drive.criticalStep(),
                be.criticalSpeed(), "减速顶", stateLine);
    }

    @Override
    protected void saveAdditional(CompoundTag tag, HolderLookup.Provider registries) {
        super.saveAdditional(tag, registries);
        tag.putInt(TAG_STEP, drive.criticalStep());
        tag.putInt(TAG_PRESS, drive.pressTicks());
    }

    @Override
    protected void loadAdditional(CompoundTag tag, HolderLookup.Provider registries) {
        super.loadAdditional(tag, registries);
        drive.setCriticalStep(tag.getInt(TAG_STEP));
        drive.setPressTicks(tag.getInt(TAG_PRESS));
    }

    @Override
    public void setRemoved() {
        if (level != null && !level.isClientSide) {
            drive.releaseAll(worldPosition);
        }
        super.setRemoved();
    }
}
