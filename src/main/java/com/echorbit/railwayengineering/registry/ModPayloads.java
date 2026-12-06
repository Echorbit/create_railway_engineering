package com.echorbit.railwayengineering.registry;

import com.echorbit.railwayengineering.network.CabCommandPayload;
import com.echorbit.railwayengineering.network.CabSwitchKeyPayload;
import com.echorbit.railwayengineering.network.CabControlPayload;
import com.echorbit.railwayengineering.network.DriverCabStatePayload;
import com.echorbit.railwayengineering.network.GearboxStatePayload;
import com.echorbit.railwayengineering.network.SetCruisePayload;
import com.echorbit.railwayengineering.network.SetFrequencyPayload;
import com.echorbit.railwayengineering.network.SetRangePayload;
import net.neoforged.neoforge.network.event.RegisterPayloadHandlersEvent;
import net.neoforged.neoforge.network.registration.PayloadRegistrar;

/**
 * The mod's own packets.
 *
 * <p>Almost everything the blocks do reaches the client through block entity data the blocks send
 * themselves; these are the exceptions, in both directions. Client to server: the frequency a JEI
 * ingredient dropped into the editor means, the full scale a slider was dragged to, and the cab
 * handle a notch was clicked at. Server to client: the cab state, which cannot travel as block data
 * because a cab on a car has no world position for the client to fetch it from.
 *
 * <p>The registration is unconditional even though the frequency payload is only sent by the JEI
 * integration: a payload that exists on one side and not the other breaks the connection handshake,
 * and a pack without JEI must still be able to join a world with this mod in it. Sending it costs
 * nothing when nothing sends it.
 */
public final class ModPayloads {

    /** Protocol version of this mod's own payloads; bumped only if a payload's shape changes. */
    private static final String VERSION = "1";

    public static void register(RegisterPayloadHandlersEvent event) {
        PayloadRegistrar registrar = event.registrar(VERSION);
        registrar.playToServer(SetFrequencyPayload.TYPE, SetFrequencyPayload.CODEC,
                SetFrequencyPayload::handle);
        registrar.playToServer(SetRangePayload.TYPE, SetRangePayload.CODEC,
                SetRangePayload::handle);
        registrar.playToServer(CabControlPayload.TYPE, CabControlPayload.CODEC,
                CabControlPayload::handle);
        registrar.playToServer(CabCommandPayload.TYPE, CabCommandPayload.CODEC,
                CabCommandPayload::handle);
        registrar.playToServer(SetCruisePayload.TYPE, SetCruisePayload.CODEC,
                SetCruisePayload::handle);
        registrar.playToClient(DriverCabStatePayload.TYPE, DriverCabStatePayload.CODEC,
                DriverCabStatePayload::handle);
        registrar.playToClient(GearboxStatePayload.TYPE, GearboxStatePayload.CODEC,
                GearboxStatePayload::handle);
        registrar.playToClient(CabSwitchKeyPayload.TYPE, CabSwitchKeyPayload.CODEC,
                CabSwitchKeyPayload::handle);
    }

    private ModPayloads() {
    }
}
