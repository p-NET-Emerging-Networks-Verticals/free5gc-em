package gr.pnet.em.nrf;

import static gr.pnet.em.nrf.AccessTokensTest.INSTANCE_ID;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.net.URI;
import java.time.Duration;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.web.client.RestClient;

import gr.pnet.em.HttpStub;
import gr.pnet.em.error.UpstreamException;

class NrfClientTest {

    private static final String INSTANCE = "/nnrf-nfm/v1/nf-instances/" + INSTANCE_ID;
    private static final String DISCOVERY = "/nnrf-disc/v1/nf-instances";
    private static final String AMF_PROFILES = """
            {"nfInstances":[{"nfStatus":"REGISTERED","nfServices":[{"serviceName":"namf-oam","scheme":"http",
              "nfServiceStatus":"REGISTERED","ipEndPoints":[{"ipv4Address":"127.0.0.18","port":8000}]}]}]}""";

    private final HttpStub nrf = HttpStub.start();
    private final MutableClock clock = new MutableClock();
    private final Free5gcProperties properties = AccessTokensTest.properties(nrf);
    private final AccessTokens tokens = new AccessTokens(RestClient.create(), properties, clock);
    private final NrfClient client = new NrfClient(RestClient.create(), properties, tokens, clock);

    @AfterEach
    void stop() {
        nrf.close();
    }

    private void registered(boolean oauth2) {
        nrf.on("PUT", INSTANCE, 201, "{\"nfInstanceId\":\"%s\",\"nfType\":\"AF\",\"heartBeatTimer\":10,\"customInfo\":{\"oauth2\":%s}}"
                .formatted(INSTANCE_ID, oauth2));
        nrf.on("POST", "/oauth2/token", 200, "{\"access_token\":\"nrf-token\",\"expires_in\":1000}");
        client.maintain();
        nrf.drain();
    }

    @Test
    void registersAsAnAfAndAdoptsTheNrfsOauthSetting() {
        nrf.on("PUT", INSTANCE, 201, "{\"heartBeatTimer\":10,\"customInfo\":{\"oauth2\":true}}");

        client.maintain();

        assertThat(client.isRegistered()).isTrue();
        assertThat(tokens.isRequired()).isTrue();
        HttpStub.Request put = nrf.take();
        assertThat(put.method()).isEqualTo("PUT");
        assertThat(put.path()).isEqualTo(INSTANCE);
        // Registration itself needs no token
        assertThat(put.header("Authorization")).isNull();
        assertThat(put.body()).contains("\"nfType\":\"AF\"", "\"nfStatus\":\"REGISTERED\"",
                "\"nfInstanceId\":\"" + INSTANCE_ID + "\"").doesNotContain("ipv4Addresses", "fqdn");
    }

    @Test
    void anNrfWithoutOauthNeedsNoTokens() {
        registered(false);

        assertThat(client.isRegistered()).isTrue();
        assertThat(tokens.isRequired()).isFalse();
    }

    @Test
    void putsItsAddressInItsProfile() {
        Free5gcProperties.Nrf byIp = new Free5gcProperties.Nrf(URI.create(nrf.url()), INSTANCE_ID, "10.0.0.7", null);
        Free5gcProperties.Nrf byName = new Free5gcProperties.Nrf(URI.create(nrf.url()), INSTANCE_ID,
                "free5gc-em.tep.svc.cluster.local", null);

        assertThat(new NrfClient(RestClient.create(), withNrf(byIp), tokens, clock).profile())
                .containsEntry("ipv4Addresses", List.of("10.0.0.7"));
        assertThat(new NrfClient(RestClient.create(), withNrf(byName), tokens, clock).profile())
                .containsEntry("fqdn", "free5gc-em.tep.svc.cluster.local")
                .containsEntry("customInfo", Map.of("AfType", "tep-em"));
    }

    private Free5gcProperties withNrf(Free5gcProperties.Nrf nrfProperties) {
        return new Free5gcProperties(nrfProperties, null, null, Duration.ofSeconds(1), Duration.ofSeconds(1), "20893");
    }

    @Test
    void retriesTheRegistrationLessAndLessOften() {
        client.maintain();
        assertThat(client.isRegistered()).isFalse();
        assertThat(nrf.drain()).hasSize(1);

        clock.advance(Duration.ofSeconds(1));
        client.maintain();
        assertThat(nrf.drain()).isEmpty();

        clock.advance(Duration.ofSeconds(1));
        client.maintain();
        assertThat(nrf.drain()).hasSize(1);

        // Now four seconds
        clock.advance(Duration.ofSeconds(3));
        client.maintain();
        assertThat(nrf.drain()).isEmpty();
        nrf.on("PUT", INSTANCE, 200, "{}");
        clock.advance(Duration.ofSeconds(1));
        client.maintain();
        assertThat(client.isRegistered()).isTrue();
    }

    @Test
    void sendsHeartbeatsAheadOfTheNrfsTimerWithAToken() {
        registered(true);
        nrf.on("PATCH", INSTANCE, 204, "");

        clock.advance(Duration.ofSeconds(7));
        client.maintain();
        assertThat(nrf.drain()).isEmpty();

        clock.advance(Duration.ofSeconds(1));
        client.maintain();
        List<HttpStub.Request> requests = nrf.drain();
        HttpStub.Request token = requests.get(0);
        assertThat(token.body()).contains("scope=nnrf-nfm", "targetNfType=NRF");
        HttpStub.Request patch = requests.get(1);
        assertThat(patch.method()).isEqualTo("PATCH");
        assertThat(patch.header("Content-Type")).startsWith("application/json-patch+json");
        assertThat(patch.header("Authorization")).isEqualTo("Bearer nrf-token");
        assertThat(patch.body()).contains("\"op\":\"replace\"", "\"path\":\"/nfStatus\"", "\"value\":\"REGISTERED\"");
    }

    @Test
    void registersAgainWhenTheNrfForgotIt() {
        registered(false);
        nrf.on("PATCH", INSTANCE, 404, "");

        clock.advance(Duration.ofSeconds(8));
        client.maintain();
        assertThat(client.isRegistered()).isFalse();

        client.maintain();
        assertThat(client.isRegistered()).isTrue();
    }

    @Test
    void aFailedHeartbeatIsRetriedSoon() {
        registered(false);
        nrf.on("PATCH", INSTANCE, 500, "");

        clock.advance(Duration.ofSeconds(8));
        client.maintain();
        assertThat(client.isRegistered()).isTrue();
        nrf.drain();

        clock.advance(Duration.ofSeconds(2));
        client.maintain();
        assertThat(nrf.drain()).extracting(HttpStub.Request::method).containsExactly("PATCH");
    }

    @Test
    void aRefusedHeartbeatTokenIsAskedForAgain() {
        registered(true);
        nrf.on("PATCH", INSTANCE, 401, "");

        clock.advance(Duration.ofSeconds(8));
        client.maintain();
        clock.advance(Duration.ofSeconds(2));
        client.maintain();

        assertThat(nrf.drain()).extracting(HttpStub.Request::path)
                .containsExactly("/oauth2/token", INSTANCE, "/oauth2/token", INSTANCE);
    }

    @Test
    void deregistersOnShutdownOnlyIfRegistered() {
        client.deregister();
        assertThat(nrf.drain()).isEmpty();

        registered(false);
        nrf.on("DELETE", INSTANCE, 204, "");
        client.deregister();

        assertThat(nrf.take().method()).isEqualTo("DELETE");
        assertThat(client.isRegistered()).isFalse();
    }

    @Test
    void aFailedDeregistrationIsOnlyLogged() {
        registered(false);
        nrf.close();

        client.deregister();

        assertThat(client.isRegistered()).isFalse();
    }

    @Test
    void findsAServiceThroughTheNrfOnce() {
        registered(true);
        nrf.on("GET", DISCOVERY, 200, AMF_PROFILES);

        assertThat(client.apiRoot(NfService.AMF_OAM)).isEqualTo(URI.create("http://127.0.0.18:8000"));
        assertThat(client.apiRoot(NfService.AMF_OAM)).isEqualTo(URI.create("http://127.0.0.18:8000"));

        List<HttpStub.Request> requests = nrf.drain();
        assertThat(requests).extracting(HttpStub.Request::path).containsExactly("/oauth2/token", DISCOVERY);
        assertThat(requests.get(0).body()).contains("scope=nnrf-disc");
        assertThat(requests.get(1).query()).isEqualTo("target-nf-type=AMF&requester-nf-type=AF");
        assertThat(requests.get(1).header("Authorization")).isEqualTo("Bearer nrf-token");

        client.forget(NfService.AMF_OAM);
        client.apiRoot(NfService.AMF_OAM);
        assertThat(nrf.drain()).extracting(HttpStub.Request::path).containsExactly(DISCOVERY);
    }

    @Test
    void aServiceNoInstanceOffersIsAnUpstreamFailure() {
        nrf.on("GET", DISCOVERY, 200, AMF_PROFILES);

        assertThatThrownBy(() -> client.apiRoot(NfService.AMF_LOCATION)).isInstanceOf(UpstreamException.class)
                .hasMessage("The free5GC NRF knows no AMF offering namf-loc");
    }

    @Test
    void aFailedDiscoveryIsAnUpstreamFailure() {
        nrf.on("GET", DISCOVERY, 503, "");

        assertThatThrownBy(() -> client.apiRoot(NfService.SMF_OAM)).isInstanceOf(UpstreamException.class)
                .hasMessage("free5GC NRF discovery of the SMF failed");
    }

    @Test
    void anUnsetInstanceIdIsANewUuidV4AndAnInvalidOneIsRejected() {
        Free5gcProperties.Nrf generated = new Free5gcProperties.Nrf(URI.create("http://nrf"), null, " ", null);

        assertThat(java.util.UUID.fromString(generated.nfInstanceId()).version()).isEqualTo(4);
        assertThat(generated.registerAddress()).isNull();
        assertThat(generated.retryInterval()).isEqualTo(Duration.ofSeconds(2));
        assertThatThrownBy(() -> new Free5gcProperties.Nrf(URI.create("http://nrf"),
                "8d4b1c2e-5f6a-1b7c-8d9e-0f1a2b3c4d5e", null, null))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("UUID v4");
        assertThatThrownBy(() -> new Free5gcProperties.Nrf(URI.create("http://nrf"), "nf-1", null, null))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void anEmptyAmfOrSmfUrlIsNoOverride() {
        Free5gcProperties empty = new Free5gcProperties(properties.nrf(), URI.create(""), URI.create(""),
                Duration.ofSeconds(1), Duration.ofSeconds(1), "20893");

        assertThat(empty.amfUrl()).isNull();
        assertThat(empty.smfUrl()).isNull();
    }
}
