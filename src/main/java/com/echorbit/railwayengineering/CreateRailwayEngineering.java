package com.echorbit.railwayengineering;

import com.echorbit.railwayengineering.command.ProbeCommand;
import com.echorbit.railwayengineering.logic.WrenchRemoval;
import com.echorbit.railwayengineering.registry.ModBlockEntities;
import com.echorbit.railwayengineering.registry.ModBlocks;
import com.echorbit.railwayengineering.registry.ModCreativeTab;
import com.echorbit.railwayengineering.registry.ModItems;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.fml.ModContainer;
import net.neoforged.fml.common.Mod;
import net.neoforged.neoforge.common.NeoForge;

/**
 * 机械动力：铁道工程 —— 只做两件东西：<b>减速顶</b>，以及<b>带减速顶的列车轨道</b>。
 *
 * <p>减速顶是 20 世纪编组场最基础的连续调速设备：油气式，没有外部能源，
 * 车轮压过顶帽时把车顶回去，高于临界速度才出力，低于临界速度就撒手。
 * 本模组把这条物理做在 Create 的列车轨道上——车辆检测与制动全部交给
 * Create SimuRail 的物理转向架（可选依赖），本模组不生成列车、不做调度。
 */
@Mod(CreateRailwayEngineering.MODID)
public class CreateRailwayEngineering {
    public static final String MODID = "create_railway_engineering";

    public CreateRailwayEngineering(IEventBus modBus, ModContainer container) {
        ModBlocks.BLOCKS.register(modBus);
        ModItems.ITEMS.register(modBus);
        ModBlockEntities.TYPES.register(modBus);
        ModCreativeTab.TABS.register(modBus);

        // 诊断命令：减速顶不减速时，用它分清是没找到车、速度读错，还是 SimuRail 没接上。
        NeoForge.EVENT_BUS.addListener(ProbeCommand::register);

        // 扳手拆顶：只对"另装上去"的减速顶生效，一体成型的带顶轨道不接手。
        NeoForge.EVENT_BUS.addListener(WrenchRemoval::onRightClickBlock);
    }
}
