package gr.pnet.em.it;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.Duration;
import java.time.Instant;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;

import gr.pnet.em.HttpStub;
import gr.pnet.em.nrf.NrfClient;

/** Cells, and a subscriber's status and location from the stubbed AMF and SMF, through the TEP API. */
class TepResourcesIT extends IntegrationTest {

    private static final String BASE = "/tep-api/v1";
    private static final String DEVICE = "{\"phoneNumber\":\"+306900000001\"}";
    private static final String SUPI = "imsi-208930000000001";
    private static final String CELL = """
            {"name":"cell-1","plmn":{"mcc":"208","mnc":"93"},"nci":"000000010",
             "center":{"lat":38.2466,"lon":21.7346},"radius":300}""";

    @Autowired
    private NrfClient nrf;

    @BeforeEach
    void subscriber() throws Exception {
        mvc.perform(post(BASE + "/subscriber").contentType(MediaType.APPLICATION_JSON).content("""
                {"imsi":"208930000000001","phoneNumber":"+306900000001","authenticationManagementField":"8000",
                 "permanentKeyValue":"8baf473f2f8fd09487cccbd7097c6862","opcValue":"8e27b6af0e692e750f32667a3b14605d",
                 "dataNetworks":[{"dnn":"internet","sst":"1","sd":"010203"}]}"""))
                .andExpect(status().isCreated());
    }

    @Test
    void registersWithTheNrfAsAnAf() throws InterruptedException {
        Instant deadline = Instant.now().plus(Duration.ofSeconds(10));
        while (!nrf.isRegistered() && Instant.now().isBefore(deadline)) {
            Thread.sleep(50);
        }
        assertThat(nrf.isRegistered()).isTrue();
        assertThat(nrf.nfInstanceId()).isEqualTo(NF_INSTANCE_ID);
    }

    @Test
    void managesCellsInPages() throws Exception {
        mvc.perform(post(BASE + "/cell").contentType(MediaType.APPLICATION_JSON).content(CELL))
                .andExpect(status().isCreated())
                .andExpect(header().string("Location", "http://localhost/tep-api/v1/cell/20893-000000010"));
        mvc.perform(post(BASE + "/cell").contentType(MediaType.APPLICATION_JSON).content(CELL))
                .andExpect(status().isConflict());
        mvc.perform(post(BASE + "/cell").contentType(MediaType.APPLICATION_JSON)
                .content(CELL.replace("000000010", "000000020")))
                .andExpect(status().isCreated());

        mvc.perform(get(BASE + "/cell").param("limit", "1").param("offset", "1"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.total").value(2))
                .andExpect(jsonPath("$.items[0].id").value("20893-000000020"));
        mvc.perform(put(BASE + "/cell/20893-000000010").contentType(MediaType.APPLICATION_JSON)
                .content(CELL.replace("300", "500")))
                .andExpect(status().isNoContent());
        mvc.perform(get(BASE + "/cell/20893-000000010"))
                .andExpect(jsonPath("$.radius").value(500.0));
        mvc.perform(put(BASE + "/cell/20893-000000020").contentType(MediaType.APPLICATION_JSON).content(CELL))
                .andExpect(status().isBadRequest());
        mvc.perform(delete(BASE + "/cell/20893-000000010")).andExpect(status().isNoContent());
        mvc.perform(get(BASE + "/cell/20893-000000010")).andExpect(status().isNotFound());
    }

    @Test
    void theStatusIsTheAmfContextAndTheSmfSessions() throws Exception {
        CORE.on("GET", "/namf-oam/v1/registered-ue-context/" + SUPI, 200, """
                [{"AccessType":"3GPP_ACCESS","Supi":"%s","Mcc":"208","Mnc":"93","Tac":"000001",
                  "PduSessions":[{"PduSessionId":"1","SmContextRef":"urn:uuid:sm-1","Sst":"1","Sd":"010203",
                                  "Dnn":"internet"}],
                  "CmState":"IDLE"}]""".formatted(SUPI));
        CORE.on("GET", "/nsmf-oam/v1/ue-pdu-session-info/urn:uuid:sm-1", 200, """
                {"Supi":"%s","PDUSessionID":"1","Dnn":"internet","Sst":"1","Sd":"010203",
                 "PDUAddress":"10.60.0.1"}""".formatted(SUPI));

        mvc.perform(post(BASE + "/subscriber/status").contentType(MediaType.APPLICATION_JSON).content(DEVICE)
                .header("x-correlator", "corr-status"))
                .andExpect(status().isOk())
                .andExpect(header().string("x-correlator", "corr-status"))
                .andExpect(content().json("""
                        {"connectionState":"IDLE","mcc":"208","mnc":"93","roaming":false,
                         "pduSessions":[{"pduSessionId":"1","dnn":"internet","sst":"1","sd":"010203",
                                         "pduAddress":"10.60.0.1"}]}""", org.springframework.test.json.JsonCompareMode.STRICT));

        // The correlator went on to the core
        assertThat(CORE.drain()).filteredOn(r -> r.path().startsWith("/n"))
                .filteredOn(r -> !r.path().startsWith("/nnrf"))
                .allSatisfy(r -> assertThat(r.header("x-correlator")).isEqualTo("corr-status"));
    }

    @Test
    void aUeTheAmfDoesNotKnowIsDeregistered() throws Exception {
        mvc.perform(post(BASE + "/subscriber/status").contentType(MediaType.APPLICATION_JSON).content(DEVICE))
                .andExpect(status().isOk())
                .andExpect(content().json("{\"connectionState\":\"DEREGISTERED\"}",
                        org.springframework.test.json.JsonCompareMode.STRICT));
    }

    @Test
    void aFailingAmfIsAProblem500NamingIt() throws Exception {
        CORE.on("GET", "/namf-oam/v1/registered-ue-context/" + SUPI, 503, "");

        mvc.perform(post(BASE + "/subscriber/status").contentType(MediaType.APPLICATION_JSON).content(DEVICE))
                .andExpect(status().isInternalServerError())
                .andExpect(jsonPath("$.detail").value("The free5GC AMF (namf-oam) answered 503"));
    }

    @Test
    void theLocationIsTheCellTheAmfReportsWithItsCoverageArea() throws Exception {
        CORE.on("POST", "/namf-loc/v1/" + SUPI + "/provide-loc-info", 200, """
                {"currentLoc":true,"location":{"nrLocation":{
                  "tai":{"plmnId":{"mcc":"208","mnc":"93"},"tac":"000001"},
                  "ncgi":{"plmnId":{"mcc":"208","mnc":"93"},"nrCellId":"000000010"},
                  "ueLocationTimestamp":"2026-12-01T10:15:30Z"}}}""");
        mvc.perform(post(BASE + "/cell").contentType(MediaType.APPLICATION_JSON).content(CELL))
                .andExpect(status().isCreated());

        mvc.perform(post(BASE + "/subscriber/location").contentType(MediaType.APPLICATION_JSON).content(DEVICE))
                .andExpect(status().isOk())
                .andExpect(content().json("""
                        {"cellId":"20893-000000010","center":{"lat":38.2466,"lon":21.7346},"radius":300.0,
                         "lastUpdated":"2026-12-01T10:15:30Z"}"""));

        HttpStub.Request request = CORE.drain().stream().filter(r -> r.path().startsWith("/namf-loc")).findFirst()
                .orElseThrow();
        assertThat(request.method()).isEqualTo("POST");
        assertThat(request.body()).isEqualTo("{\"req5gsLoc\":true}");
    }

    @Test
    void aUeTheAmfHasNoLocationForHasNone() throws Exception {
        mvc.perform(post(BASE + "/subscriber/location").contentType(MediaType.APPLICATION_JSON).content(DEVICE))
                .andExpect(status().isNotFound());
        mvc.perform(post(BASE + "/subscriber/location").contentType(MediaType.APPLICATION_JSON)
                .content("{\"phoneNumber\":\"+306900000009\"}"))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.detail").value("No subscriber has phone number +306900000009"));
    }

    @Test
    void whatFree5gcCanNotDoIsA501() throws Exception {
        mvc.perform(get(BASE + "/quality-profile").header("x-correlator", "corr-qp"))
                .andExpect(status().isNotImplemented())
                .andExpect(header().string("x-correlator", "corr-qp"));
        mvc.perform(post(BASE + "/subscriber/swaps").contentType(MediaType.APPLICATION_JSON).content(DEVICE))
                .andExpect(status().isNotImplemented());
        mvc.perform(get(BASE + "/3gpp-as-session-with-qos/v1/as1/subscriptions"))
                .andExpect(status().isNotImplemented());
    }

    @Test
    void servesTheSpecForSwaggerUi() throws Exception {
        mvc.perform(get("/openapi/tep-api.openapi.yaml"))
                .andExpect(status().isOk())
                .andExpect(content().string(org.hamcrest.Matchers.containsString("openapi: 3.0.3")));
        mvc.perform(get("/openapi/TS29122_AsSessionWithQoS_Bundle.openapi.yaml")).andExpect(status().isOk());
    }
}
