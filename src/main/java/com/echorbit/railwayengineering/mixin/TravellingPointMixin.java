package com.echorbit.railwayengineering.mixin;

import com.echorbit.railwayengineering.logic.rail.Turnouts;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.simibubi.create.content.trains.entity.TravellingPoint;
import com.simibubi.create.content.trains.graph.TrackEdge;
import com.simibubi.create.content.trains.graph.TrackNode;
import java.util.List;
import java.util.Map;
import net.createmod.catnip.data.Pair;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;

/**
 * Lets this mod's turnouts decide which road a bogey takes, in place of the game's "straightest".
 *
 * <p><b>Where this hooks in.</b> {@code TravellingPoint.travel} asks an {@code ITrackSelector} - a
 * {@code BiFunction<TrackGraph, Pair<Boolean, List<Entry<TrackNode, TrackEdge>>>, Entry>} - to
 * choose among the edges leaving the node it has just reached; the {@code Boolean} is the direction
 * of travel, the list is Create's already-filtered candidates. That single call is the only place in
 * the game where a bogey's road is decided, so it is the only place that has to be wrapped.
 *
 * <p><b>Why this is a wrapper and not a redirect.</b> This is SimuRail's own hook, copied: the same
 * {@code @WrapOperation} on the same instruction, with the same target descriptor. That is the form
 * that composes - a plain {@code @Redirect} replaces the invocation outright, and where another mod
 * wraps the same instruction the two fight over it and one of them is dropped. Two wrappers chain:
 * each is handed the next one as its {@code Operation}, so both see the call and either may answer.
 *
 * <p><b>And the descriptor has to be the long one.</b> {@code travel} has four overloads. Naming the
 * method without a descriptor leaves Mixin an ambiguous match, and with {@code require = 0} - kept so
 * that a Create update cannot stop the mod loading - the injection is then skipped in silence. That
 * is how this hook spent a whole session doing nothing: the points were written, the panel read them
 * back, the route reported them, and every train still took the road Create would have picked on its
 * own. The signature below is the overload that carries the {@code apply} call, and it is character
 * for character the one SimuRail targets.
 *
 * <p><b>Optional on purpose.</b> {@code require = 0}: if Create renames or reshapes the call, the mod
 * keeps loading and trains simply follow the game's own selection again.
 *
 * <p><b>And SimuRail.</b> SimuRail wraps the same call with a wrapper of its own and consults its
 * "skip" flag first; that flag is raised at start-up (see {@code Turnouts}), so its switches no
 * longer answer for any edge and this mod's points decide every road.
 */
@Mixin(TravellingPoint.class)
public abstract class TravellingPointMixin {

    @Shadow
    public TrackEdge edge;

    @WrapOperation(
            method = "travel(Lcom/simibubi/create/content/trains/graph/TrackGraph;"
                    + "DLcom/simibubi/create/content/trains/entity/TravellingPoint$ITrackSelector;"
                    + "Lcom/simibubi/create/content/trains/entity/TravellingPoint$IEdgePointListener;"
                    + "Lcom/simibubi/create/content/trains/entity/TravellingPoint$ITurnListener;"
                    + "Lcom/simibubi/create/content/trains/entity/TravellingPoint$IPortalListener;)D",
            at = @At(
                    value = "INVOKE",
                    target = "Lcom/simibubi/create/content/trains/entity/TravellingPoint$ITrackSelector;"
                            + "apply(Ljava/lang/Object;Ljava/lang/Object;)Ljava/lang/Object;"),
            require = 0)
    private Object cre$steerByTurnout(TravellingPoint.ITrackSelector selector, Object graph,
                                      Object candidates, Operation<Object> original) {
        Pair<Boolean, List<Map.Entry<TrackNode, TrackEdge>>> offered = pair(candidates);
        Map.Entry<TrackNode, TrackEdge> taken = Turnouts.steer(
                graph instanceof com.simibubi.create.content.trains.graph.TrackGraph g ? g : null,
                edge, offered);
        if (taken != null) {
            return taken;
        }
        // <b>The answer nobody asked for is still an answer.</b> When no route has claimed this
        // turnout, the road is Create's - the straightest edge leaving the throat - and the bogey is
        // about to take it. The wrapper hands that answer back unchanged, and writes down which road
        // it was, so the plate on the sleepers can say where the points are instead of drawing "not
        // set" under a train that is crossing them.
        Object answer = original.call(selector, graph, candidates);
        if (offered != null && answer instanceof Map.Entry<?, ?> entry
                && entry.getKey() instanceof TrackNode node && entry.getValue() instanceof TrackEdge) {
            Turnouts.noteGiven(edge, offered.getFirst(),
                    new java.util.AbstractMap.SimpleImmutableEntry<>(node, (TrackEdge) entry.getValue()));
        }
        return answer;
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
