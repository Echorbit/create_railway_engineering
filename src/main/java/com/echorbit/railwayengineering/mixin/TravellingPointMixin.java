package com.echorbit.railwayengineering.mixin;

import com.echorbit.railwayengineering.logic.rail.Turnouts;
import com.simibubi.create.content.trains.entity.TravellingPoint;
import com.simibubi.create.content.trains.graph.TrackEdge;
import com.simibubi.create.content.trains.graph.TrackGraph;
import com.simibubi.create.content.trains.graph.TrackNode;
import java.util.List;
import java.util.Map;
import net.createmod.catnip.data.Pair;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Redirect;

/**
 * Lets this mod's turnouts decide which road a bogey takes, in place of the game's "straightest".
 *
 * <p><b>Where this hooks in.</b> {@code TravellingPoint.travel} asks an {@code ITrackSelector} - a
 * {@code BiFunction<TrackGraph, Pair<Boolean, List<Entry<TrackNode, TrackEdge>>>, Entry>} - to choose
 * among the edges leaving the node it has just reached; the {@code Boolean} is the direction of
 * travel, the list is Create's already-filtered candidates. That single call is the only place in
 * the game where a bogey's road is decided, so it is the only place that has to be wrapped.
 *
 * <p><b>Why a redirect and not an event.</b> There is no event: Create builds its selector in
 * {@code Train.tick} and calls it inline. {@code @Redirect} is used rather than MixinExtras'
 * {@code @WrapOperation} only because this project already builds against plain Mixin (see
 * {@code ChunkMapMixin}); calling the selector back inside the handler is the documented way to
 * redirect a call while keeping the original behaviour, and it is what happens whenever
 * {@link Turnouts#steer} has no answer.
 *
 * <p><b>Optional on purpose.</b> {@code require = 0}: if Create renames or reshapes the call, the
 * mod keeps loading and trains simply follow the game's own selection again, rather than failing to
 * start.
 *
 * <p><b>And SimuRail.</b> SimuRail hooks the same call with its own wrapper and only defers to the
 * game when no switch of its own governs the edge. Its switches are asked for nothing by this mod
 * any more, and its own "skip" flag is raised at start-up (see {@code Turnouts}), so the two never
 * argue over the same points.
 */
@Mixin(TravellingPoint.class)
public abstract class TravellingPointMixin {

    @Shadow
    public TrackEdge edge;

    @Redirect(
            method = "travel",
            at = @At(
                    value = "INVOKE",
                    target = "Lcom/simibubi/create/content/trains/entity/TravellingPoint$ITrackSelector;"
                            + "apply(Ljava/lang/Object;Ljava/lang/Object;)Ljava/lang/Object;"),
            require = 0)
    private Object cre$steerByTurnout(TravellingPoint.ITrackSelector selector, Object graph,
                                      Object candidates) {
        Pair<Boolean, List<Map.Entry<TrackNode, TrackEdge>>> offered = pair(candidates);
        Map.Entry<TrackNode, TrackEdge> taken = Turnouts.steer(edge, offered);
        if (taken != null) {
            return taken;
        }
        return selector.apply((TrackGraph) graph, offered);
    }

    /**
     * The candidate list, typed.
     *
     * <p>The cast is unchecked because the selector's argument is erased to {@code Object}; the pair
     * it is handed is always {@code Pair<Boolean, List<Entry<TrackNode, TrackEdge>>>}, which is what
     * Create builds and what SimuRail reads with the same cast.
     */
    @SuppressWarnings("unchecked")
    private static Pair<Boolean, List<Map.Entry<TrackNode, TrackEdge>>> pair(Object candidates) {
        return candidates instanceof Pair<?, ?> pair
                ? (Pair<Boolean, List<Map.Entry<TrackNode, TrackEdge>>>) (Object) pair : null;
    }
}
