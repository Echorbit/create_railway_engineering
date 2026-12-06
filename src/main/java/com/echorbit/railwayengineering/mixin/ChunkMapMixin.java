package com.echorbit.railwayengineering.mixin;

import com.echorbit.railwayengineering.CreateRailwayEngineering;
import java.util.Queue;
import java.util.function.BooleanSupplier;
import net.minecraft.server.level.ChunkMap;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.Redirect;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * Bounds the chunk unload drain so one stuck chunk cannot wedge the server thread.
 *
 * <p>Vanilla, in {@code MinecraftServer.stopServer}, keeps ticking the chunk source with a
 * supplier hard-coded to {@code () -> true} until {@code ChunkMap.hasWork()} turns false. While
 * that supplier says "there is time", {@code ChunkMap.processUnloads} drains its unload queue
 * unconditionally, and each queued task whose holder is not {@code isReadyForSaving()} calls
 * {@code scheduleUnload} again. Because the holder's save future is already complete by then,
 * {@code thenRunAsync(..., unloadQueue::add)} runs its action inline: poll, not ready, re-queue,
 * poll again. A chunk becomes ready only when the main thread advances it, and the main thread is
 * inside that loop, so a single such chunk spins forever -- the log stops at "Saving worlds" and
 * {@code saveAllChunks} (which runs after the drain) never executes.
 *
 * <p>Two guards break it without changing behaviour when nothing is stuck:
 * <ul>
 *   <li>the drain handles at most {@link #CRE_DRAIN_BUDGET} tasks per call, so the tick can return
 *       and main-thread work (chunk generation, saving) makes progress between passes;
 *   <li>if the budget is exhausted on {@link #CRE_STALL_LIMIT} consecutive passes, unloading is
 *       declared stuck, one warning is logged, and {@code hasWork} reports false so the shutdown
 *       sequence reaches {@code saveAllChunks} and the world is written.
 * </ul>
 *
 * <p>Every injector is optional ({@code require = 0}): a method that no longer matches leaves the
 * game exactly as vanilla rather than crashing at start-up.
 */
@Mixin(ChunkMap.class)
public abstract class ChunkMapMixin {
    /** Tasks handled in one {@code processUnloads} call before the tick is handed back. */
    @Unique
    private static final int CRE_DRAIN_BUDGET = 4096;

    /** Consecutive drained-to-the-budget passes before unloading is declared stuck. */
    @Unique
    private static final int CRE_STALL_LIMIT = 120;

    @Unique
    private int railwayengineering$drained;

    @Unique
    private int railwayengineering$stalls;

    @Unique
    private boolean railwayengineering$stuck;

    @Inject(method = "processUnloads", at = @At("HEAD"), require = 0)
    private void railwayengineering$beginDrain(BooleanSupplier hasMoreTime, CallbackInfo ci) {
        this.railwayengineering$drained = 0;
    }

    @Redirect(method = "processUnloads",
            at = @At(value = "INVOKE", target = "Ljava/util/Queue;poll()Ljava/lang/Object;"),
            require = 0)
    private Object railwayengineering$boundedPoll(Queue<Runnable> queue) {
        if (this.railwayengineering$drained >= CRE_DRAIN_BUDGET) {
            if (++this.railwayengineering$stalls == 1) {
                CreateRailwayEngineering.LOGGER.warn(
                        "Chunk unload backlog: {} tasks left after {} polls in one tick, handing the "
                                + "tick back so chunk work can progress",
                        queue.size(), CRE_DRAIN_BUDGET);
            }
            return null;
        }
        this.railwayengineering$drained++;
        return queue.poll();
    }

    @Inject(method = "processUnloads", at = @At("RETURN"), require = 0)
    private void railwayengineering$endDrain(BooleanSupplier hasMoreTime, CallbackInfo ci) {
        if (this.railwayengineering$drained < CRE_DRAIN_BUDGET) {
            this.railwayengineering$stalls = 0;
        }
    }

    @Inject(method = "hasWork", at = @At("HEAD"), cancellable = true, require = 0)
    private void railwayengineering$stopWaitingForStuckUnloads(CallbackInfoReturnable<Boolean> cir) {
        if (this.railwayengineering$stuck) {
            cir.setReturnValue(false);
            return;
        }
        if (this.railwayengineering$stalls >= CRE_STALL_LIMIT) {
            this.railwayengineering$stuck = true;
            CreateRailwayEngineering.LOGGER.warn(
                    "Chunk unload made no progress for {} ticks; abandoning the remaining unload "
                            + "queue so the server can finish shutting down and save the world",
                    CRE_STALL_LIMIT);
            cir.setReturnValue(false);
        }
    }
}
