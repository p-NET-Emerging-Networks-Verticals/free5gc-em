package gr.pnet.em.nef.qossession;

import java.util.List;

import org.springframework.http.ResponseEntity;
import org.springframework.stereotype.Service;

import gr.pnet.em.error.NotImplementedException;
import gr.pnet.em.generated.tep.AsSessionWithRequiredQoSSubscriptionsApiDelegate;
import gr.pnet.em.generated.tep.model.AsSessionWithQoSSubscription;
import gr.pnet.em.generated.tep.model.IpAddr;

/**
 * /tep-api/v1/3gpp-as-session-with-qos/v1/{scsAsId}/subscriptions: not implemented on free5GC (501), since nothing
 * there would give the UE the QoS. See the README, "What answers 501, and why".
 */
@Service
public class AsSessionWithQoSDelegate implements AsSessionWithRequiredQoSSubscriptionsApiDelegate {

    /** Why every AsSessionWithQoS operation answers 501. */
    public static final String NOT_IMPLEMENTED = "AS sessions with QoS aren't available on free5GC: its SMF never "
            + "signals a QoS flow the PCF adds for an app session to the UE or the gNB (it only reprograms the UPF), "
            + "and its PCF ignores the session's qosReference, priority and pre-emption, taking the 5QI from the "
            + "media type alone";

    @Override
    public ResponseEntity<AsSessionWithQoSSubscription> createASSessionWithQoSSubscription(String scsAsId,
            AsSessionWithQoSSubscription subscription) {
        throw new NotImplementedException(NOT_IMPLEMENTED);
    }

    @Override
    public ResponseEntity<List<AsSessionWithQoSSubscription>> fetchAllASSessionWithQoSSubscriptions(String scsAsId,
            List<IpAddr> ipAddrs, String ipDomain, List<String> macAddrs) {
        throw new NotImplementedException(NOT_IMPLEMENTED);
    }
}
