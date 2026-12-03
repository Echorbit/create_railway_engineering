package com.echorbit.railwayengineering.blockentity;

import com.echorbit.railwayengineering.block.RetarderPotBlock;
import com.echorbit.railwayengineering.logic.LoadSnapshot;
import com.echorbit.railwayengineering.logic.ProbeReport;
import com.echorbit.railwayengineering.logic.RetarderDrive;
import com.echorbit.railwayengineering.logic.TrainLoad;
import com.echorbit.railwayengineering.registry.ModBlockEntities;
import com.simibubi.create.api.equipment.goggles.IHaveGoggleInformation;
import java.util.List;
import java.util.Locale;
import net.minecraft.ChatFormatting;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.HolderLookup;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;
import net.minecraft.network.protocol.Packet;
import net.minecraft.network.protocol.game.ClientGamePacketListener;
import net.minecraft.network.protocol.game.ClientboundBlockEntityDataPacket;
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
public class RetarderPotBlockEntity extends BlockEntity implements IHaveGoggleInformation {
    private static final String TAG_STEP = "critical_step";
    private static final String TAG_PRESS = "press_ticks";

    /** 护目镜面板的数据行键前缀，与轨道版共用同一批文案。 */
    private static final String GOGGLE = "create_railway_engineering.goggles.";

    private final RetarderDrive drive = new RetarderDrive();

    /** 最近经过车辆的数据，面板要读，所以随同步包一起下发。 */
    private final LoadSnapshot load = new LoadSnapshot();
    /** 上次算过的转向架，避免每 tick 重算。 */
    private BlockEntity loadFor;

    public RetarderPotBlockEntity(BlockPos pos, BlockState state) {
        super(ModBlockEntities.RETARDER_POT.get(), pos, state);
    }

    public double criticalSpeed() {
        return drive.criticalSpeed();
    }

    public double cycleCritical() {
        double speed = drive.cycleCritical();
        setChanged();
        // 档位存在方块实体里，客户端护目镜面板要靠这份数据才知道改了。
        // 普通 BlockEntity 默认不发更新包，所以下面补了 getUpdatePacket / getUpdateTag。
        syncToClient();
        return speed;
    }

    /**
     * 工程师护目镜面板（地面减速顶）。
     *
     * <p>与轨道版共用 {@code create_railway_engineering.goggles.*} 文案，区别只在最后一行：
     * 地面版没有「一体式 / 另装」之分。Create 的 {@code GoggleOverlayRenderer} 只对
     * {@code instanceof IHaveGoggleInformation} 的方块实体、且玩家戴着护目镜时才会调用本方法。
     */
    @Override
    public boolean addToGoggleTooltip(List<Component> tooltip, boolean isPlayerSneaking) {
        BlockState state = getBlockState();
        if (!(state.getBlock() instanceof RetarderPotBlock)) {
            return false;
        }
        tooltip.add(row(Component.translatable(GOGGLE + "step",
                drive.criticalStep() + 1, RetarderDrive.POT_CRITICAL_STEPS.length)));
        tooltip.add(row(Component.translatable(GOGGLE + "critical", kmh())));
        tooltip.add(row(Component.translatable(GOGGLE
                + (state.getValue(RetarderPotBlock.PRESSED) ? "cap.down" : "cap.up"))));
        tooltip.add(row(Component.translatable(GOGGLE
                + (state.getValue(RetarderPotBlock.ACTIVE) ? "working.on" : "working.off"))));
        // 与轨道版同一份载重快照：车型、轴数、本架 / 单轴载荷、本节与全列重量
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

    private void syncToClient() {
        Level level = getLevel();
        if (level == null || level.isClientSide) {
            return;
        }
        BlockState state = getBlockState();
        level.sendBlockUpdated(worldPosition, state, state, Block.UPDATE_CLIENTS);
    }

    /** 普通 BlockEntity 默认不把数据发给客户端；护目镜面板要读档位，得自己接上。 */
    @Override
    public CompoundTag getUpdateTag(HolderLookup.Provider registries) {
        return saveWithoutMetadata(registries);
    }

    @Override
    public Packet<ClientGamePacketListener> getUpdatePacket() {
        return ClientboundBlockEntityDataPacket.create(this);
    }

    public static void tick(Level level, BlockPos pos, BlockState state, RetarderPotBlockEntity be) {
        if (level.isClientSide) {
            return;
        }
        Direction track = state.getValue(RetarderPotBlock.FACING);
        RetarderDrive.State st = be.drive.tick(level, pos, track);

        // 有车刚经过就重算一次载重（与轨道版同一套算法，按转向架缓存，
        // 同一列车经过多台设备时不会把全子世界的质量重复累加）。
        BlockEntity passing = be.drive.lastBogey();
        if (passing != null && passing != be.loadFor) {
            be.loadFor = passing;
            be.load.apply(TrainLoad.of(level, passing, track.getStepX(), track.getStepZ()));
            be.syncToClient();
        }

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
    public static List<Component> probe(Level level, BlockPos pos, BlockState state) {
        if (!(level.getBlockEntity(pos) instanceof RetarderPotBlockEntity be)) {
            return List.of(Component.translatable(ProbeReport.KEY + "not.pot"));
        }
        Direction track = state.getValue(RetarderPotBlock.FACING);
        Component stateLine = Component.translatable(ProbeReport.KEY + "state.pot",
                state.getValue(RetarderPotBlock.ACTIVE), state.getValue(RetarderPotBlock.PRESSED));
        return ProbeReport.build(level, pos, track, be.drive.criticalStep(),
                be.criticalSpeed(), state.getBlock().getDescriptionId(), stateLine);
    }

    @Override
    protected void saveAdditional(CompoundTag tag, HolderLookup.Provider registries) {
        super.saveAdditional(tag, registries);
        tag.putInt(TAG_STEP, drive.criticalStep());
        tag.putInt(TAG_PRESS, drive.pressTicks());
        load.write(tag);
    }

    @Override
    protected void loadAdditional(CompoundTag tag, HolderLookup.Provider registries) {
        super.loadAdditional(tag, registries);
        drive.setCriticalStep(tag.getInt(TAG_STEP));
        drive.setPressTicks(tag.getInt(TAG_PRESS));
        load.read(tag);
    }

    @Override
    public void setRemoved() {
        if (level != null && !level.isClientSide) {
            drive.releaseAll(worldPosition);
        }
        super.setRemoved();
    }
}
