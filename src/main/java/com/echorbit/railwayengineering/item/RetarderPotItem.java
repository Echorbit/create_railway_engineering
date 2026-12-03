package com.echorbit.railwayengineering.item;

import com.echorbit.railwayengineering.block.RetarderTrackBlock;
import com.echorbit.railwayengineering.registry.ModBlocks;
import com.simibubi.create.content.trains.track.TrackBlock;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.item.context.UseOnContext;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockState;

/**
 * Retarder pot item: <b>use it on train track to fit it to the track</b>, use it anywhere else to place a
 * trackside pot.
 *
 * <p>Both kinds of track are recognised: vanilla Create track, Steam 'n' Rails and so on — any straight run
 * extending {@code TrackBlock} can be swapped whole for track carrying a pair of retarders, and afterwards
 * the track works as before while the pots work with the train.
 *
 * <p>Fitting only accepts <b>level, straight, joint-free</b> blocks, which differs from laying Retarder
 * Track: the latter quietly lays plain track on curves, slopes and switches, whereas this adds to existing
 * track, so a refusal must be explicit — the pot must not be moved beside the track to fake it, nor should
 * the player believe it was fitted.
 */
public class RetarderPotItem extends DescribedBlockItem implements TrackDeviceItem {

    private static final String MSG_STRAIGHT_ONLY = "create_railway_engineering.msg.retarder_pot.straight_only";
    private static final String MSG_JOINT = "create_railway_engineering.msg.retarder_pot.joint";
    private static final String MSG_EXISTS = "create_railway_engineering.msg.retarder_track.exists";

    public RetarderPotItem(Block block, Properties props) {
        super(block, props);
    }

    @Override
    public InteractionResult useOn(UseOnContext ctx) {
        Level level = ctx.getLevel();
        BlockPos pos = ctx.getClickedPos();
        BlockState target = level.getBlockState(pos);

        if (!(target.getBlock() instanceof TrackBlock)) {
            // Not track: place a trackside pot as an ordinary block
            return super.useOn(ctx);
        }
        if (target.getBlock() instanceof RetarderTrackBlock) {
            return reject(ctx, MSG_EXISTS);
        }
        if (isSwitchLike(target)
                || !RetarderTrackBlock.isStraightShape(target.getValue(TrackBlock.SHAPE))) {
            return reject(ctx, MSG_STRAIGHT_ONLY);
        }
        // A block with a real bezier connection is a curve / slope endpoint, and swapping the whole block
        // would tear the connection. HAS_BE alone is not enough: fitting pots forces it to true, and if
        // removing the pots does not restore it to false, the block keeps a "fake joint" and can never be
        // fitted again — so trust whether the block entity really has connections.
        if (RetarderTrackBlock.hasRealConnection(level, pos)) {
            return reject(ctx, MSG_JOINT);
        }

        if (level.isClientSide) {
            return InteractionResult.SUCCESS;
        }
        BlockState placed = ((RetarderTrackBlock) ModBlocks.RETARDER_TRACK.get())
                .fromTrack(target, level, pos);
        if (placed == null) {
            return reject(ctx, MSG_STRAIGHT_ONLY);
        }
        level.setBlock(pos, placed, Block.UPDATE_ALL);
        level.playSound(null, pos, placed.getSoundType().getPlaceSound(),
                SoundSource.BLOCKS, 1.0F, 1.0F);
        if (ctx.getPlayer() != null && !ctx.getPlayer().getAbilities().instabuild) {
            ctx.getItemInHand().shrink(1);
        }
        return InteractionResult.CONSUME;
    }

    /**
     * Switch-like tracks: this mod has no switches, but other mods' switch blocks also extend
     * {@code TrackBlock}. Swapping one of those whole would tear the point blades / frog apart, so screen by
     * class name — steadier than hardcoding a class, and a different switch implementation needs no change
     * here.
     */
    private static boolean isSwitchLike(BlockState state) {
        return state.getBlock().getClass().getSimpleName().contains("Switch");
    }

    /**
     * Send the reason to the action bar when fitting is refused.
     *
     * <p>Both sides send it: when {@code FAIL} is returned the client never sends the click to the server, so
     * writing only the server branch would leave the player without a reason forever.
     */
    private static InteractionResult reject(UseOnContext ctx, String key) {
        if (ctx.getPlayer() != null) {
            ctx.getPlayer().displayClientMessage(Component.translatable(key), true);
        }
        return InteractionResult.FAIL;
    }
}
