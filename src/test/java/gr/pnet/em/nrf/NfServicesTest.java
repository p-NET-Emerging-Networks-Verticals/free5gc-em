package gr.pnet.em.nrf;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.net.URI;
import java.time.Duration;
import java.util.Map;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.web.client.RestClient;

import gr.pnet.em.HttpStub;
import gr.pnet.em.error.UpstreamException;

class NfServicesTest {

    private final HttpStub core = HttpStub.start();
    private final MutableClock clock = new MutableClock();

    @AfterEach
    void stop() {
        core.close();
    }

    record Answer(String value) {
    }

    /** The AMF found through the NRF, the SMF at a configured URL; all of them the stub. */
    private NfServices services(boolean oauth2) {
        Free5gcProperties discovered = AccessTokensTest.properties(core);
        Free5gcProperties properties = new Free5gcProperties(discovered.nrf(), null, URI.create(core.url()),
                Duration.ofSeconds(1), Duration.ofSeconds(1), "20893");
        AccessTokens tokens = new AccessTokens(RestClient.create(), properties, clock);
        tokens.setRequired(oauth2);
        NrfClient nrf = new NrfClient(RestClient.create(), properties, tokens, clock);
        core.on("GET", "/nnrf-disc/v1/nf-instances", 200, """
                {"nfInstances":[{"nfServices":[{"serviceName":"namf-oam","scheme":"http",
                  "ipEndPoints":[{"ipv4Address":"127.0.0.1","port":%d}]}]}]}"""
                .formatted(URI.create(core.url()).getPort()));
        core.on("POST", "/oauth2/token", 200, "{\"access_token\":\"t\",\"expires_in\":1000}");
        return new NfServices(new NfRestClientsStub(), nrf, tokens, properties);
    }

    /** NfRestClients without Spring, with a plain RestClient. */
    private static final class NfRestClientsStub extends NfRestClients {

        NfRestClientsStub() {
            super(RestClient.builder(), new Free5gcProperties(
                    new Free5gcProperties.Nrf(URI.create("http://nrf"), null, null, null), null, null,
                    Duration.ofSeconds(1), Duration.ofSeconds(1), "20893"));
        }
    }

    @Test
    void getsFromAServiceFoundThroughTheNrfWithAToken() {
        NfServices services = services(true);
        core.on("GET", "/namf-oam/v1/registered-ue-context/imsi-208930000000001", 200, "{\"value\":\"x\"}");

        assertThat(services.get(NfService.AMF_OAM, Answer.class, "/registered-ue-context/{supi}",
                "imsi-208930000000001")).contains(new Answer("x"));

        HttpStub.Request call = core.drain().stream().filter(r -> r.path().startsWith("/namf-oam")).findFirst()
                .orElseThrow();
        assertThat(call.header("Authorization")).isEqualTo("Bearer t");
        assertThat(call.header("Accept")).contains("application/json");
    }

    @Test
    void postsToAConfiguredServiceWithoutATokenWhenNoneIsRequired() {
        NfServices services = services(false);
        core.on("POST", "/nsmf-oam/v1/x", 200, "{\"value\":\"y\"}");

        assertThat(services.post(NfService.SMF_OAM, Map.of("a", 1), Answer.class, "/x")).contains(new Answer("y"));

        HttpStub.Request call = core.take();
        assertThat(call.path()).isEqualTo("/nsmf-oam/v1/x");
        assertThat(call.header("Authorization")).isNull();
        assertThat(call.body()).isEqualTo("{\"a\":1}");
    }

    @Test
    void aNotFoundIsAnEmptyAnswer() {
        NfServices services = services(false);

        assertThat(services.get(NfService.SMF_OAM, Answer.class, "/ue-pdu-session-info/{ref}", "r")).isEmpty();
        assertThat(services.post(NfService.SMF_OAM, Map.of(), Answer.class, "/x")).isEmpty();
    }

    @Test
    void aRefusedAccessIsAnUpstreamFailureAndTheTokenIsAskedForAgain() {
        NfServices services = services(true);
        core.on("GET", "/nsmf-oam/v1/x", 401, "");

        assertThatThrownBy(() -> services.get(NfService.SMF_OAM, Answer.class, "/x"))
                .isInstanceOf(UpstreamException.class)
                .hasMessage("The free5GC SMF (nsmf-oam) refused this app's access (401)");
        assertThatThrownBy(() -> services.get(NfService.SMF_OAM, Answer.class, "/x"))
                .isInstanceOf(UpstreamException.class);

        assertThat(core.drain()).extracting(HttpStub.Request::path)
                .containsExactly("/oauth2/token", "/nsmf-oam/v1/x", "/oauth2/token", "/nsmf-oam/v1/x");
    }

    @Test
    void anErrorIsAnUpstreamFailureNamingTheFunction() {
        NfServices services = services(false);
        core.on("GET", "/nsmf-oam/v1/x", 500, "");

        assertThatThrownBy(() -> services.get(NfService.SMF_OAM, Answer.class, "/x"))
                .isInstanceOf(UpstreamException.class)
                .hasMessage("The free5GC SMF (nsmf-oam) answered 500");
    }

    @Test
    void anUnreachableServiceIsFoundAgainNextTime() {
        NfServices services = services(false);
        core.on("GET", "/namf-oam/v1/x", 200, "{}");
        services.get(NfService.AMF_OAM, Answer.class, "/x");
        core.drain();
        core.close();

        assertThatThrownBy(() -> services.get(NfService.AMF_OAM, Answer.class, "/x"))
                .isInstanceOf(UpstreamException.class)
                .hasMessageStartingWith("free5GC AMF (namf-oam) unavailable at http://127.0.0.1:");
        // Discovery is asked again, and fails as the NRF is gone too
        assertThatThrownBy(() -> services.get(NfService.AMF_OAM, Answer.class, "/x"))
                .isInstanceOf(UpstreamException.class)
                .hasMessage("free5GC NRF discovery of the AMF failed");
    }
}
