package gr.pnet.em.tep.cell;

import java.util.Map;
import java.util.Optional;

import org.springframework.stereotype.Component;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;

import gr.pnet.em.nrf.NfService;
import gr.pnet.em.nrf.NfServices;

/**
 * Where a UE is, from the free5GC AMF's Namf_Location ProvideLocationInfo (TS 29.518 clause 5.5.2.3): the location the
 * AMF last got from the RAN for it.
 */
@Component
public class AmfLocationClient {

    private final NfServices services;

    public AmfLocationClient(NfServices services) {
        this.services = services;
    }

    /** The UE's 5GS location; empty if the AMF has no context for it. */
    public Optional<ProvideLocInfo> provideLocInfo(String supi) {
        return services.post(NfService.AMF_LOCATION, Map.of("req5gsLoc", true), ProvideLocInfo.class,
                "/{ueContextId}/provide-loc-info", supi);
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record ProvideLocInfo(UserLocation location) {
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record UserLocation(NrLocation nrLocation) {
    }

    /** The NR cell (NCGI) and when the UE was last located in it, as an RFC 3339 date-time. */
    @JsonIgnoreProperties(ignoreUnknown = true)
    public record NrLocation(Ncgi ncgi, String ueLocationTimestamp) {
    }

    /** The PLMN and the 36-bit NR cell identity, as nine hex digits. */
    @JsonIgnoreProperties(ignoreUnknown = true)
    public record Ncgi(PlmnId plmnId, String nrCellId) {
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record PlmnId(String mcc, String mnc) {
    }
}
