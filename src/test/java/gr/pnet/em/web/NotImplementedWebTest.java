package gr.pnet.em.web;

import static org.hamcrest.Matchers.containsString;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.stream.Stream;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

import gr.pnet.em.generated.tep.AsSessionWithRequiredQoSSubscriptionsApiController;
import gr.pnet.em.generated.tep.IndividualAsSessionWithRequiredQoSSubscriptionApiController;
import gr.pnet.em.generated.tep.QualityProfilesApiController;
import gr.pnet.em.generated.tep.SubscribersApiController;
import gr.pnet.em.nef.qossession.AsSessionWithQoSDelegate;
import gr.pnet.em.nef.qossession.IndividualAsSessionWithQoSDelegate;
import gr.pnet.em.tep.cell.CellService;
import gr.pnet.em.tep.qualityprofile.QualityProfileDelegate;
import gr.pnet.em.tep.status.SubscriberStatusService;
import gr.pnet.em.tep.subscriber.SubscriberDelegate;
import gr.pnet.em.tep.subscriber.SubscriberService;

/**
 * What free5GC can't support answers 501, with a problem that says why: the 3GPP AsSessionWithQoS routes, the quality
 * profiles, and SIM and device swaps.
 */
@WebMvcTest({ AsSessionWithRequiredQoSSubscriptionsApiController.class,
        IndividualAsSessionWithRequiredQoSSubscriptionApiController.class, QualityProfilesApiController.class,
        SubscribersApiController.class })
@Import({ AsSessionWithQoSDelegate.class, IndividualAsSessionWithQoSDelegate.class, QualityProfileDelegate.class,
        SubscriberDelegate.class })
class NotImplementedWebTest {

    private static final String SUBSCRIPTIONS = "/tep-api/v1/3gpp-as-session-with-qos/v1/as1/subscriptions";
    private static final String SESSION = """
            {"supportedFeatures":"12","notificationDestination":"http://scs-as:30101/callback/v0",
             "flowInfo":[{"flowId":0,"flowDescriptions":["permit in ip from 10.60.0.1 any to 0.0.0.0/0 any",
               "permit out ip from 0.0.0.0/0 any to 10.60.0.1 any"]}],
             "qosReference":"QOS_S","ueIpv4Addr":"10.60.0.1"}""";

    @Autowired
    private MockMvc mvc;

    @MockitoBean
    private SubscriberService subscribers;
    @MockitoBean
    private SubscriberStatusService statuses;
    @MockitoBean
    private CellService cells;

    private static MockHttpServletRequestBuilder json(MockHttpServletRequestBuilder request, String body) {
        return request.contentType(MediaType.APPLICATION_JSON).content(body);
    }

    static Stream<Arguments> asSessionsWithQos() {
        return Stream.of(
                Arguments.of("create", json(post(SUBSCRIPTIONS), SESSION)),
                Arguments.of("list", get(SUBSCRIPTIONS)),
                Arguments.of("read", get(SUBSCRIPTIONS + "/s1")),
                Arguments.of("replace", json(put(SUBSCRIPTIONS + "/s1"), SESSION)),
                Arguments.of("change", patch(SUBSCRIPTIONS + "/s1").contentType("application/merge-patch+json")
                        .content("{\"qosReference\":\"QOS_M\"}")),
                Arguments.of("end", delete(SUBSCRIPTIONS + "/s1")));
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource
    void asSessionsWithQos(String operation, MockHttpServletRequestBuilder request) throws Exception {
        mvc.perform(request.header("x-correlator", "corr-501"))
                .andExpect(status().isNotImplemented())
                .andExpect(content().contentType("application/problem+json"))
                .andExpect(header().string("x-correlator", "corr-501"))
                .andExpect(jsonPath("$.status").value(501))
                .andExpect(jsonPath("$.title").value("Not Implemented"))
                .andExpect(jsonPath("$.detail").value(AsSessionWithQoSDelegate.NOT_IMPLEMENTED))
                .andExpect(jsonPath("$.detail").value(containsString("never signals")))
                .andExpect(jsonPath("$.detail").value(containsString("qosReference")));
    }

    @Test
    void anInvalidSessionIsStillABadRequest() throws Exception {
        mvc.perform(json(post(SUBSCRIPTIONS), "{\"qosReference\":\"QOS_S\"}"))
                .andExpect(status().isBadRequest());
    }

    @Test
    void qualityProfiles() throws Exception {
        mvc.perform(get("/tep-api/v1/quality-profile").header("x-correlator", "corr-qp"))
                .andExpect(status().isNotImplemented())
                .andExpect(content().contentType("application/problem+json"))
                .andExpect(header().string("x-correlator", "corr-qp"))
                .andExpect(jsonPath("$.detail").value(containsString("Quality profiles aren't available")));
        mvc.perform(get("/tep-api/v1/quality-profile/QOS_S"))
                .andExpect(status().isNotImplemented())
                .andExpect(jsonPath("$.detail").value(containsString("no profile could be realized")));
    }

    @Test
    void swaps() throws Exception {
        mvc.perform(json(post("/tep-api/v1/subscriber/swaps"), "{\"phoneNumber\":\"+306900000001\"}")
                .header("x-correlator", "corr-swaps"))
                .andExpect(status().isNotImplemented())
                .andExpect(content().contentType("application/problem+json"))
                .andExpect(header().string("x-correlator", "corr-swaps"))
                .andExpect(jsonPath("$.detail").value(containsString("SIM and device swaps aren't available")))
                .andExpect(jsonPath("$.detail").value(containsString("IMEISV")));
        verifyNoInteractions(subscribers);
    }

    @Test
    void swapsStillNeedTheDevicesPhoneNumber() throws Exception {
        mvc.perform(json(post("/tep-api/v1/subscriber/swaps"), "{}"))
                .andExpect(status().isBadRequest());
    }
}
