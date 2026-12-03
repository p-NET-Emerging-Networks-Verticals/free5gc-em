package gr.pnet.em.nrf;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.net.URI;
import java.time.Duration;
import java.util.List;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.web.client.RestClient;

import gr.pnet.em.HttpStub;
import gr.pnet.em.error.UpstreamException;

class AccessTokensTest {

    static final String INSTANCE_ID = "8d4b1c2e-5f6a-4b7c-8d9e-0f1a2b3c4d5e";

    private final HttpStub nrf = HttpStub.start();
    private final MutableClock clock = new MutableClock();
    private final AccessTokens tokens = new AccessTokens(RestClient.create(), properties(nrf), clock);

    static Free5gcProperties properties(HttpStub nrf) {
        return new Free5gcProperties(
                new Free5gcProperties.Nrf(URI.create(nrf.url()), INSTANCE_ID, null, Duration.ofSeconds(2)),
                null, null, Duration.ofSeconds(1), Duration.ofSeconds(2), "20893");
    }

    private static String token(String value, int expiresIn) {
        return "{\"access_token\":\"%s\",\"token_type\":\"Bearer\",\"expires_in\":%d,\"scope\":\"namf-oam\"}"
                .formatted(value, expiresIn);
    }

    @AfterEach
    void stop() {
        nrf.close();
    }

    @Test
    void noTokenWhileTheNrfDoesNotRequireThem() {
        assertThat(tokens.isRequired()).isFalse();
        assertThat(tokens.token("namf-oam", "AMF")).isEmpty();
        assertThat(nrf.drain()).isEmpty();
    }

    @Test
    void asksTheNrfForAClientCredentialsTokenAsAnAf() {
        nrf.on("POST", "/oauth2/token", 200, token("t1", 1000));
        tokens.setRequired(true);

        assertThat(tokens.token("namf-oam", "AMF")).contains("t1");

        HttpStub.Request request = nrf.take();
        assertThat(request.header("Content-Type")).startsWith("application/x-www-form-urlencoded");
        assertThat(List.of(request.body().split("&"))).containsExactlyInAnyOrder("grant_type=client_credentials",
                "nfInstanceId=" + INSTANCE_ID, "nfType=AF", "targetNfType=AMF", "scope=namf-oam");
    }

    @Test
    void reusesATokenUntilShortlyBeforeItExpires() {
        nrf.on("POST", "/oauth2/token", 200, token("t1", 1000));
        tokens.setRequired(true);
        tokens.token("namf-oam", "AMF");

        clock.advance(Duration.ofSeconds(969));
        assertThat(tokens.token("namf-oam", "AMF")).contains("t1");
        nrf.on("POST", "/oauth2/token", 200, token("t2", 1000));
        clock.advance(Duration.ofSeconds(1));
        assertThat(tokens.token("namf-oam", "AMF")).contains("t2");
        assertThat(nrf.drain()).hasSize(2);
    }

    @Test
    void keepsATokenPerServiceAndNfType() {
        nrf.on("POST", "/oauth2/token", 200, token("t1", 1000));
        tokens.setRequired(true);

        tokens.token("namf-oam", "AMF");
        tokens.token("nsmf-oam", "SMF");
        tokens.token("namf-oam", "AMF");

        assertThat(nrf.drain()).hasSize(2);
    }

    @Test
    void aForgottenOrClearedTokenIsAskedForAgain() {
        nrf.on("POST", "/oauth2/token", 200, token("t1", 1000));
        tokens.setRequired(true);
        tokens.token("namf-oam", "AMF");

        tokens.forget("namf-oam", "AMF");
        tokens.token("namf-oam", "AMF");
        tokens.setRequired(true);
        tokens.token("namf-oam", "AMF");

        assertThat(nrf.drain()).hasSize(3);
    }

    @Test
    void aShortLivedTokenIsRenewedAtHalfItsLifetime() {
        nrf.on("POST", "/oauth2/token", 200, token("t1", 20));
        tokens.setRequired(true);
        tokens.token("namf-oam", "AMF");

        clock.advance(Duration.ofSeconds(9));
        tokens.token("namf-oam", "AMF");
        clock.advance(Duration.ofSeconds(1));
        tokens.token("namf-oam", "AMF");

        assertThat(nrf.drain()).hasSize(2);
    }

    @Test
    void aRefusalCarriesTheOauthError() {
        nrf.on("POST", "/oauth2/token", 400, "{\"error\":\"invalid_scope\"}");
        tokens.setRequired(true);

        assertThatThrownBy(() -> tokens.token("namf-loc", "AMF"))
                .isInstanceOfSatisfying(AccessTokenRefusedException.class, e -> {
                    assertThat(e.getError()).isEqualTo("invalid_scope");
                    assertThat(e.getScope()).isEqualTo("namf-loc");
                })
                .hasMessage("The free5GC NRF refused an access token for namf-loc: invalid_scope");
    }

    @Test
    void aRefusalWithoutAnOauthErrorCarriesTheStatus() {
        nrf.on("POST", "/oauth2/token", 401, "not json");
        tokens.setRequired(true);

        assertThatThrownBy(() -> tokens.token("namf-oam", "AMF"))
                .isInstanceOfSatisfying(AccessTokenRefusedException.class,
                        e -> assertThat(e.getError()).startsWith("401"));
    }

    @Test
    void anNrfThatDoesNotAnswerOrGivesNoTokenIsAnUpstreamFailure() {
        tokens.setRequired(true);
        nrf.on("POST", "/oauth2/token", 200, "{}");
        assertThatThrownBy(() -> tokens.token("namf-oam", "AMF")).isExactlyInstanceOf(UpstreamException.class)
                .hasMessageContaining("without an access token");

        nrf.close();
        assertThatThrownBy(() -> tokens.token("namf-oam", "AMF")).isExactlyInstanceOf(UpstreamException.class)
                .hasMessageContaining("NRF unavailable");
    }
}
