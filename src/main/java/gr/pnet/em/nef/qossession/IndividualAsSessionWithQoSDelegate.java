package gr.pnet.em.nef.qossession;

import org.springframework.http.ResponseEntity;
import org.springframework.stereotype.Service;

import gr.pnet.em.error.NotImplementedException;
import gr.pnet.em.generated.tep.IndividualAsSessionWithRequiredQoSSubscriptionApiDelegate;
import gr.pnet.em.generated.tep.model.AsSessionWithQoSSubscription;
import gr.pnet.em.generated.tep.model.AsSessionWithQoSSubscriptionPatch;
import gr.pnet.em.generated.tep.model.UserPlaneNotificationData;

/**
 * /tep-api/v1/3gpp-as-session-with-qos/v1/{scsAsId}/subscriptions/{subscriptionId}: not implemented on free5GC (501),
 * as {@link AsSessionWithQoSDelegate} explains.
 */
@Service
public class IndividualAsSessionWithQoSDelegate implements IndividualAsSessionWithRequiredQoSSubscriptionApiDelegate {

    @Override
    public ResponseEntity<AsSessionWithQoSSubscription> fetchIndASSessionWithQoSSubscription(String scsAsId,
            String subscriptionId) {
        throw new NotImplementedException(AsSessionWithQoSDelegate.NOT_IMPLEMENTED);
    }

    @Override
    public ResponseEntity<UserPlaneNotificationData> deleteIndASSessionWithQoSSubscription(String scsAsId,
            String subscriptionId) {
        throw new NotImplementedException(AsSessionWithQoSDelegate.NOT_IMPLEMENTED);
    }

    @Override
    public ResponseEntity<AsSessionWithQoSSubscription> updateIndASSessionWithQoSSubscription(String scsAsId,
            String subscriptionId, AsSessionWithQoSSubscription subscription) {
        throw new NotImplementedException(AsSessionWithQoSDelegate.NOT_IMPLEMENTED);
    }

    @Override
    public ResponseEntity<AsSessionWithQoSSubscription> modifyIndASSessionWithQoSSubscription(String scsAsId,
            String subscriptionId, AsSessionWithQoSSubscriptionPatch patch) {
        throw new NotImplementedException(AsSessionWithQoSDelegate.NOT_IMPLEMENTED);
    }
}
