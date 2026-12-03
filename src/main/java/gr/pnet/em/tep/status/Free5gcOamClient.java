package gr.pnet.em.tep.status;

import java.util.Optional;

import org.springframework.stereotype.Component;

import gr.pnet.em.nrf.NfService;
import gr.pnet.em.nrf.NfServices;

/** Reads a UE's state from the OAM APIs of the free5GC AMF (registration, PDU sessions) and SMF (a PDU session). */
@Component
public class Free5gcOamClient {

    private final NfServices services;

    public Free5gcOamClient(NfServices services) {
        this.services = services;
    }

    /**
     * The UE's context at the AMF, over 3GPP access; empty if it isn't registered. The AMF answers 404 for a SUPI it
     * has no context for, and no context for an access it isn't registered over.
     */
    public Optional<AmfUeContext> ueContext(String supi) {
        return services.get(NfService.AMF_OAM, AmfUeContext[].class, "/registered-ue-context/{supi}", supi)
                .flatMap(contexts -> contexts.length == 0 ? Optional.empty() : Optional.of(contexts[0]));
    }

    /** The PDU session the SMF has under this reference; empty if it has none. */
    public Optional<SmfPduSessionInfo> pduSession(String smContextRef) {
        return services.get(NfService.SMF_OAM, SmfPduSessionInfo.class, "/ue-pdu-session-info/{smContextRef}",
                smContextRef);
    }
}
