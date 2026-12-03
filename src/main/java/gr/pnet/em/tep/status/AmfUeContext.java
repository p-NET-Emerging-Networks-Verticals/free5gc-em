package gr.pnet.em.tep.status;

import java.util.List;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonProperty;

/**
 * A registered UE as the free5GC AMF's OAM API answers it ({@code GET /namf-oam/v1/registered-ue-context/{supi}},
 * amf/internal/sbi/processor/oam.go), with its Go field names: the tracking area it is in, its PDU sessions and its
 * connection state. It has no cell.
 *
 * @param cmState CONNECTED or IDLE
 */
@JsonIgnoreProperties(ignoreUnknown = true)
public record AmfUeContext(@JsonProperty("AccessType") String accessType, @JsonProperty("Supi") String supi,
        @JsonProperty("Mcc") String mcc, @JsonProperty("Mnc") String mnc, @JsonProperty("Tac") String tac,
        @JsonProperty("PduSessions") List<PduSession> pduSessions, @JsonProperty("CmState") String cmState) {

    /** A PDU session as the AMF knows it; the SMF has the rest under smContextRef. */
    @JsonIgnoreProperties(ignoreUnknown = true)
    public record PduSession(@JsonProperty("PduSessionId") String pduSessionId,
            @JsonProperty("SmContextRef") String smContextRef, @JsonProperty("Sst") String sst,
            @JsonProperty("Sd") String sd, @JsonProperty("Dnn") String dnn) {
    }
}
