package com.echorbit.railwayengineering.mixin;

import com.echorbit.railwayengineering.logic.RailwaysBridge;
import com.simibubi.create.content.trains.graph.TrackGraph;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Stops Steam 'n' Rails from re-deciding a throat this mod has been asked for.
 *
 * <p><b>What that mod does on its own.</b> An automatic {@code TrackSwitch} re-reads its three exits
 * every ten ticks: {@code tick} calls {@code switchForEdges}, which picks the exit whose edge was
 * most recently marked automatically selected and turns the blades to it. The mark is set inside
 * {@code TravellingPoint.travel}, on the way out, for whichever edge the train actually ended up
 * on. The intent is a switch that follows the train, because a train there is not expected to wait.
 *
 * <p><b>And why that is the wrong writer here.</b> This mod's plan decides the road before the
 * train arrives, and the route holds it. Two writers on one throat is the failure this codebase
 * keeps meeting: whichever answers second wins, the bogey in front and the one behind can take
 * different roads, and every lamp, every latch and every report still agrees with itself - because
 * they read the request, not the blades. A train that went the wrong way must be reported as off
 * its route and stopped, not quietly accommodated by turning the turnout after it.
 *
 * <p><b>So the hold is the condition, not the model.</b> The switch is left alone while
 * {@link RailwaysBridge#heldByRoute} answers that a live request names its throat, and is given
 * back the moment that request lapses - a machine that is unloaded, broken or gone stops renewing
 * it, its lease runs out two seconds later, and from then on that mod steers its own switch again.
 * That is the same lease the selector reads, so nothing here needs a second clock.
 *
 * <p><b>{@code require = 0}, and the target named as a string.</b> That mod may not be installed:
 * the class is then simply absent, Mixin logs one warning and skips this file, and the mod loads.
 * If it renames the method, the injection is skipped in silence and the switch goes back to
 * following trains - a switch that follows trains is not a crash. It is also why nothing here
 * shadows a field: a shadow that fails to locate is fatal, and only a skipped injection is not.
 */
@Mixin(targets = "com.railwayteam.railways.content.switches.TrackSwitch", remap = false)
public abstract class TrackSwitchMixin {

    @Inject(method = "switchForEdges", at = @At("HEAD"), cancellable = true, require = 0, remap = false)
    private void cre$holdTheRoadTheRouteAskedFor(TrackGraph graph, CallbackInfo ci) {
        if (RailwaysBridge.heldByRoute(this)) {
            ci.cancel();
        }
    }
}
