package com.echorbit.railwayengineering.command;

import com.echorbit.railwayengineering.CreateRailwayEngineering;
import com.echorbit.railwayengineering.block.RetarderPotBlock;
import com.echorbit.railwayengineering.block.RetarderTrackBlock;
import com.echorbit.railwayengineering.blockentity.RetarderPotBlockEntity;
import com.echorbit.railwayengineering.blockentity.RetarderTrackBlockEntity;
import com.echorbit.railwayengineering.logic.ProbeReport;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.neoforged.neoforge.event.RegisterCommandsEvent;

/**
 * {@code /create_railway_engineering pot probe}：把最近的减速顶"看到的车"打出来。
 *
 * <p>减速顶不出力时，原因只有三种：附近没有车、速度读错（SimuRail 的单位不是格/刻）、
 * SimuRail 的制动覆盖没接上。这条命令把三者一次列清，省得靠猜。
 */
public final class ProbeCommand {
    /** 探测半径（格）：斜向也算，编组场里一格一台，8 格够找到手边那一台。 */
    private static final int RADIUS = 8;

    private ProbeCommand() {
    }

    public static void register(RegisterCommandsEvent event) {
        event.getDispatcher().register(
                Commands.literal(CreateRailwayEngineering.MODID)
                        .then(Commands.literal("pot")
                                .then(Commands.literal("probe")
                                        .executes(ctx -> probe(ctx.getSource())))));
    }

    private static int probe(CommandSourceStack src) {
        BlockPos origin = BlockPos.containing(src.getPosition());
        ServerLevel level = src.getLevel();
        BlockPos best = null;
        double bestDist = Double.MAX_VALUE;
        for (BlockPos p : BlockPos.betweenClosed(
                origin.offset(-RADIUS, -4, -RADIUS), origin.offset(RADIUS, 4, RADIUS))) {
            var block = level.getBlockState(p).getBlock();
            if (block instanceof RetarderPotBlock || block instanceof RetarderTrackBlock) {
                double d = p.distSqr(origin);
                if (d < bestDist) {
                    bestDist = d;
                    best = p.immutable();
                }
            }
        }
        if (best == null) {
            src.sendFailure(Component.translatable(ProbeReport.KEY + "none", RADIUS));
            return 0;
        }
        var state = level.getBlockState(best);
        var lines = state.getBlock() instanceof RetarderTrackBlock
                ? RetarderTrackBlockEntity.probe(level, best, state)
                : RetarderPotBlockEntity.probe(level, best, state);
        for (Component line : lines) {
            src.sendSuccess(() -> line, false);
        }
        return 1;
    }
}
