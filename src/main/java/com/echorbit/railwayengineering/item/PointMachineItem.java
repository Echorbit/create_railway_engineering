package com.echorbit.railwayengineering.item;

import com.echorbit.railwayengineering.block.PointMachineBlock;
import com.echorbit.railwayengineering.logic.SimuRailBridge;
import com.echorbit.railwayengineering.logic.rail.Turnouts;
import com.echorbit.railwayengineering.registry.ModDataComponents;
import net.minecraft.ChatFormatting;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.context.UseOnContext;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;

/**
 * The point machine, as an item: choose the turnout first, then place the box.
 *
 * <p><b>Why the order is the other way round from what the block does.</b> A machine discovers its
 * switch by sweeping, and a sweep cannot know which of two turnouts in reach was meant. Choosing
 * first makes the intent explicit, and it is the gesture a player already knows from SimuRail's own
 * track switch: click the turnout, then put the thing down beside it. The choice is kept on the
 * stack so picking the box up and moving it does not lose it.
 *
 * <p><b>Rails answer as well as a switch block.</b> The thing a player sees at a turnout is the
 * plate on the sleepers, not a block beside it - so a click on the track looks the throat up in the
 * track graph, and only a click on the ground places the machine. A SimuRail switch block, if one is
 * still standing there from before this mod drove its own points, answers as well. Sneaking always
 * places: a build that is going to be aimed at the sweep, or one being put down in a hurry, should
 * not have to fight the item for it.
 */
public class PointMachineItem extends DescribedBlockItem {

    /** How far from a clicked rail the switch may stand and still be taken as "the one aimed at". */
    private static final double RAIL_REACH = 4.0;

    public PointMachineItem(Block block, Properties props) {
        super(block, props);
    }

    @Override
    public InteractionResult useOn(UseOnContext ctx) {
        Player player = ctx.getPlayer();
        if (player != null && player.isShiftKeyDown()) {
            return super.useOn(ctx);
        }
        Level level = ctx.getLevel();
        BlockPos clicked = ctx.getClickedPos();
        // A machine already standing there is a control, not a place to put another one: the item
        // hands the press to it rather than trying to build on top of it.
        if (level.getBlockState(clicked).getBlock() instanceof PointMachineBlock) {
            return PointMachineBlock.press(level, clicked, player);
        }
        BlockPos chosen = switchAt(level, clicked);
        if (chosen == null && isRail(level, clicked)) {
            // The node under the crosshair, exactly as the other two mods pick it: the sleepers
            // the cursor is on, not the block it rounds to.
            chosen = Turnouts.anchorOf(Turnouts.under(level, ctx.getClickLocation(), RAIL_REACH));
        }
        if (chosen == null) {
            return super.useOn(ctx);
        }
        ItemStack stack = ctx.getItemInHand();
        stack.set(ModDataComponents.SWITCH_TARGET.get(), chosen.immutable());
        if (!level.isClientSide && player != null) {
            player.displayClientMessage(Component.translatable(
                            "create_railway_engineering.point_machine.chosen",
                            chosen.getX(), chosen.getY(), chosen.getZ())
                    .withStyle(ChatFormatting.YELLOW), true);
        }
        return InteractionResult.sidedSuccess(level.isClientSide);
    }

    /** The switch block at a position, or null. */
    private static BlockPos switchAt(Level level, BlockPos pos) {
        return SimuRailBridge.isSwitchAt(level, pos) ? pos : null;
    }

    /**
     * Whether a click landed on railway track rather than on the ground.
     *
     * <p>Asked by class name rather than by importing Create's track block: this mod already talks to
     * Create, but a track is SimuRail's surface as much as Create's, and the test only has to answer
     * "is there something here that a player would call the turnout".
     */
    private static boolean isRail(Level level, BlockPos pos) {
        String name = level.getBlockState(pos).getBlock().getClass().getName();
        return name.endsWith("TrackBlock") || name.endsWith("TrackSwitchBlock");
    }

    /**
     * The throat nearest a clicked rail, as the position to remember.
     *
     * <p><b>Asked of the track graph, not of the blocks around the click.</b> A turnout is a node of
     * the graph; the block a player aims at is one of the sleepers near it, and which sleeper does
     * not matter. The old search walked a cube of blocks looking for a switch block, which only ever
     * found one when a SimuRail switch happened to be in that cube - so pointing at the rails of a
     * plain turnout, the gesture every other railway mod teaches, found nothing at all.
     */
}
