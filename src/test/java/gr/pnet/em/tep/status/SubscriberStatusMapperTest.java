package gr.pnet.em.tep.status;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import java.util.Map;
import java.util.Set;

import org.junit.jupiter.api.Test;

import gr.pnet.em.generated.tep.model.TepSubscriberStatus;
import gr.pnet.em.generated.tep.model.TepSubscriberStatus.ConnectionStateEnum;
import gr.pnet.em.generated.tep.model.TepSubscriberStatusPduSession;
import tools.jackson.databind.json.JsonMapper;

class SubscriberStatusMapperTest {

    private static final Set<String> HOME = Set.of("20893");
    private static final JsonMapper JSON = JsonMapper.builder().build();

    // As the free5GC AMF's OAM API answers GET /registered-ue-context/{supi}
    private static final String AMF_CONTEXT = """
            [{"AccessType":"3GPP_ACCESS","Supi":"imsi-208930000000001","Guti":"20893cafe0000000001",
              "Mcc":"208","Mnc":"93","Tac":"000001",
              "PduSessions":[{"PduSessionId":"1","SmContextRef":"urn:uuid:a","Sst":"1","Sd":"010203","Dnn":"internet"},
                             {"PduSessionId":"2","SmContextRef":"urn:uuid:b","Sst":"1","Sd":"","Dnn":"ims"}],
              "CmState":"CONNECTED"}]""";
    // As its SMF's OAM API answers GET /ue-pdu-session-info/{smContextRef}
    private static final String SMF_SESSION = """
            {"Supi":"imsi-208930000000001","PDUSessionID":"1","Dnn":"internet","Sst":"1","Sd":"010203",
             "AnType":"3GPP_ACCESS","PDUAddress":"10.60.0.1","SessionRule":{},"UpCnxState":"ACTIVATED",
             "Tunnel":{}}""";

    private static AmfUeContext context(String json) {
        return JSON.readValue(json, AmfUeContext[].class)[0];
    }

    @Test
    void withoutAnAmfContextTheUeIsDeregistered() {
        TepSubscriberStatus status = SubscriberStatusMapper.toTep(null, Map.of(), HOME);

        assertThat(status).isEqualTo(new TepSubscriberStatus(ConnectionStateEnum.DEREGISTERED));
    }

    @Test
    void combinesTheAmfContextAndTheSmfSessions() {
        SmfPduSessionInfo session = JSON.readValue(SMF_SESSION, SmfPduSessionInfo.class);

        TepSubscriberStatus status = SubscriberStatusMapper.toTep(context(AMF_CONTEXT), Map.of("urn:uuid:a", session),
                HOME);

        assertThat(status.getConnectionState()).isEqualTo(ConnectionStateEnum.CONNECTED);
        assertThat(status.getMcc()).isEqualTo("208");
        assertThat(status.getMnc()).isEqualTo("93");
        assertThat(status.getRoaming()).isFalse();
        assertThat(status.getPduSessions()).containsExactly(
                new TepSubscriberStatusPduSession().pduSessionId("1").dnn("internet").sst("1").sd("010203")
                        .pduAddress("10.60.0.1"),
                // The SMF doesn't have it: as the AMF has it, without an address
                new TepSubscriberStatusPduSession().pduSessionId("2").dnn("ims").sst("1"));
        // The free5GC SMF reports no QoS flows
        assertThat(status.getPduSessions()).allSatisfy(pdu -> assertThat(pdu.getQosFlows()).isNull());
    }

    @Test
    void anIdleUeAwayFromHomeIsRoaming() {
        AmfUeContext idle = new AmfUeContext("3GPP_ACCESS", "imsi-208930000000001", "001", "01", "000001", null,
                "IDLE");

        TepSubscriberStatus status = SubscriberStatusMapper.toTep(idle, Map.of(), HOME);

        assertThat(status.getConnectionState()).isEqualTo(ConnectionStateEnum.IDLE);
        assertThat(status.getRoaming()).isTrue();
        assertThat(status.getPduSessions()).isNull();
    }

    @Test
    void withoutHomePlmnsOrATrackingAreaRoamingIsUnknown() {
        AmfUeContext context = new AmfUeContext(null, null, "208", "93", null, List.of(), "CONNECTED");
        AmfUeContext noTai = new AmfUeContext(null, null, "", "", null, List.of(), "CONNECTED");

        assertThat(SubscriberStatusMapper.toTep(context, Map.of(), Set.of()).getRoaming()).isNull();
        assertThat(SubscriberStatusMapper.toTep(noTai, Map.of(), HOME).getRoaming()).isNull();
        assertThat(SubscriberStatusMapper.toTep(noTai, Map.of(), HOME).getMcc()).isNull();
    }

    @Test
    void anSdOfFfffffIsNoSd() {
        AmfUeContext context = new AmfUeContext(null, null, "208", "93", null,
                List.of(new AmfUeContext.PduSession("1", "", "1", "ffffff", "internet")), "CONNECTED");

        TepSubscriberStatus status = SubscriberStatusMapper.toTep(context, Map.of(), HOME);

        assertThat(status.getPduSessions().get(0).getSd()).isNull();
    }
}
