package gr.pnet.em.tep.qualityprofile;

import org.springframework.http.ResponseEntity;
import org.springframework.stereotype.Service;

import gr.pnet.em.error.NotImplementedException;
import gr.pnet.em.generated.tep.QualityProfilesApiDelegate;
import gr.pnet.em.generated.tep.model.TepQualityProfile;
import gr.pnet.em.generated.tep.model.TepQualityProfilePage;

/**
 * The quality profiles: not implemented on free5GC (501). A profile is only there for an AS session with QoS to name
 * in its qosReference, and those aren't available on free5GC, so listing profiles would offer QoS the core can't give.
 */
@Service
public class QualityProfileDelegate implements QualityProfilesApiDelegate {

    static final String NOT_IMPLEMENTED = "Quality profiles aren't available on free5GC: a profile is what an AS "
            + "session with QoS names in its qosReference, and free5GC can't give a UE an AS session's QoS, so no "
            + "profile could be realized";

    @Override
    public ResponseEntity<TepQualityProfilePage> listQualityProfiles(String xCorrelator, Integer limit,
            Integer offset) {
        throw new NotImplementedException(NOT_IMPLEMENTED);
    }

    @Override
    public ResponseEntity<TepQualityProfile> getQualityProfile(String name, String xCorrelator) {
        throw new NotImplementedException(NOT_IMPLEMENTED);
    }
}
