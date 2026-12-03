package gr.pnet.em.support;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.net.URI;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.slf4j.MDC;
import org.springframework.web.client.ResourceAccessException;
import org.springframework.web.client.RestClient;

import gr.pnet.em.HttpStub;
import gr.pnet.em.web.CorrelatorFilter;

class OutboundCallsTest {

    private final HttpStub server = HttpStub.start();

    @AfterEach
    void stop() {
        server.close();
        MDC.clear();
    }

    private static RestClient client(String target) {
        return RestClient.builder().requestInterceptor(OutboundCalls.restClient(url -> target)).build();
    }

    @Test
    void forwardsTheCorrelator() {
        server.on("GET", "/namf-oam/v1/registered-ue-context", 200, "[]");
        MDC.put(CorrelatorFilter.MDC_KEY, "corr-2");

        client("AMF").get().uri(URI.create(server.url("/namf-oam/v1/registered-ue-context?x=1"))).retrieve()
                .toBodilessEntity();

        assertThat(server.take().header(CorrelatorFilter.HEADER)).isEqualTo("corr-2");
    }

    @Test
    void sendsNoCorrelatorWithoutOne() {
        server.on("GET", "/nsmf-oam/v1/ue-pdu-session-info/1", 200, "{}");

        client("SMF").get().uri(URI.create(server.url("/nsmf-oam/v1/ue-pdu-session-info/1"))).retrieve()
                .toBodilessEntity();

        assertThat(server.take().header(CorrelatorFilter.HEADER)).isNull();
    }

    @Test
    void keepsACorrelatorTheCallerSet() {
        server.on("GET", "/x", 200, "{}");
        MDC.put(CorrelatorFilter.MDC_KEY, "corr-3");

        client("NRF").get().uri(URI.create(server.url("/x"))).header(CorrelatorFilter.HEADER, "own").retrieve()
                .toBodilessEntity();

        assertThat(server.take().header(CorrelatorFilter.HEADER)).isEqualTo("own");
    }

    @Test
    void aCallWithoutAnAnswerStillFails() {
        URI smf = URI.create(server.url("/nsmf-oam/v1/ue-pdu-session-info/1"));
        server.close();

        assertThatThrownBy(() -> client("SMF").get().uri(smf).retrieve().toBodilessEntity())
                .isInstanceOf(ResourceAccessException.class);
    }

    @Test
    void masksPhoneNumbers() {
        assertThat(Masking.maskAll("no subscriber +306912345678 or %2B306912345678"))
                .isEqualTo("no subscriber +3069******78 or %2B3069******78");
        assertThat(Masking.maskAll(null)).isNull();
    }
}
