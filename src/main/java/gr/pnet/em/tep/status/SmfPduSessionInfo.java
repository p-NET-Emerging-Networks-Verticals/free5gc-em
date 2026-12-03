package gr.pnet.em.tep.status;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonProperty;

/**
 * A PDU session as the free5GC SMF's OAM API answers it ({@code GET /nsmf-oam/v1/ue-pdu-session-info/{smContextRef}},
 * smf/internal/sbi/processor/oam.go), with its Go field names. Only what TEP reports is mapped; the SMF reports no QoS
 * flows.
 */
@JsonIgnoreProperties(ignoreUnknown = true)
public record SmfPduSessionInfo(@JsonProperty("Supi") String supi, @JsonProperty("PDUSessionID") String pduSessionId,
        @JsonProperty("Dnn") String dnn, @JsonProperty("Sst") String sst, @JsonProperty("Sd") String sd,
        @JsonProperty("PDUAddress") String pduAddress) {
}
