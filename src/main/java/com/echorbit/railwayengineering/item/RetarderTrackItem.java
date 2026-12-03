package com.echorbit.railwayengineering.item;

import com.simibubi.create.content.trains.track.TrackBlockItem;
import java.util.List;
import net.minecraft.ChatFormatting;
import net.minecraft.network.chat.Component;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.TooltipFlag;
import net.minecraft.world.level.block.Block;

/**
 * 「带减速顶的列车轨道」：一节<b>自带一对减速顶的轨道</b>。
 *
 * <p><b>不覆写 {@code useOn}</b>——这是刻意的，也是这次修 bug 的关键。
 *
 * <p>Create 的两点选线、预览线、自动接轨、连续延长、拆轨回退，全部写在
 * {@link TrackBlockItem#useOn} 内部，并且依赖它自己维护的两个数据组件
 * （{@code TRACK_CONNECTING_FROM} / {@code TRACK_EXTENDED_CURVE}）。子类只要在中间插一次
 * 判断并返回 {@code FAIL}，链路就断了：第二击落在"不是严格同轴 / 同对角"的位置时，Create
 * 本来会铺一段曲线，我们先拒绝——表现就是"点了没反应，也接不上"。
 *
 * <p>Railway（Steam 'n' Rails）给自定义轨道注册物品时用的就是
 * {@code .item(TrackBlockItem::new)}，同样不加子类逻辑，所以它的轨道铺起来和原版一致。
 *
 * <p>那"减速顶只能装在直股"这条规则放哪了？放在<b>方块侧</b>：
 * <ul>
 *   <li>外观：减速顶只画在 {@code z_ortho / x_ortho / pd / nd} 四个模型上，弯道与坡道沿用
 *       Create 自己的分段模型，本来就没有顶；</li>
 *   <li>功能：{@code RetarderTrackBlockEntity.tick} 一开头就判 shape，非直股直接跳过；</li>
 *   <li>方块实体：{@link com.echorbit.railwayengineering.block.RetarderTrackBlock#onPlace}
 *       只给直股补 {@code HAS_BE}，曲线段的连接仍由 Create 自己管。</li>
 * </ul>
 *
 * <p>铺出来的是不是本模组的方块，也不由物品决定：{@code TrackPlacement.placeTracks} 按
 * {@code TrackMaterial.getBlock()} 取方块，{@code TrackMaterial.fromItem} 又走方块的
 * {@code getMaterial()}，所以手里拿本物品铺出来的必然是本模组的方块（见
 * {@link com.echorbit.railwayengineering.registry.ModTrackMaterial}）。
 */
public class RetarderTrackItem extends TrackBlockItem {

    public RetarderTrackItem(Block block, Properties props) {
        super(block, props);
    }

    @Override
    public void appendHoverText(ItemStack stack, TooltipContext ctx, List<Component> lines, TooltipFlag flag) {
        super.appendHoverText(stack, ctx, lines, flag);
        String id = getDescriptionId();
        lines.add(Component.translatable(id + ".desc").withStyle(ChatFormatting.GRAY));
        lines.add(Component.translatable(id + ".hint").withStyle(ChatFormatting.DARK_GRAY));
    }
}
