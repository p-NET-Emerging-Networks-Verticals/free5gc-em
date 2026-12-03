package gr.pnet.em.nrf;

import java.net.URI;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.util.LinkedMultiValueMap;
import org.springframework.util.MultiValueMap;
import org.springframework.web.client.HttpClientErrorException;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;
import org.springframework.web.util.UriComponentsBuilder;

import com.fasterxml.jackson.annotation.JsonProperty;

import gr.pnet.em.error.UpstreamException;

/**
 * The OAuth 2.0 access tokens this app calls the free5GC functions with, when the NRF requires them: the NRF says so
 * in its answer to the registration ({@code customInfo.oauth2}), and its default is to require them. A token is
 * requested from the NRF's {@code /oauth2/token} (client credentials, TS 29.510 clause 5.4.2.2) for one service of
 * one NF type, and reused until shortly before it expires.
 */
@Component
public class AccessTokens {

    /** A token is replaced this long before it expires, or at half its lifetime if that is shorter. */
    static final Duration RENEW_BEFORE_EXPIRY = Duration.ofSeconds(30);

    private final RestClient restClient;
    private final URI tokenUri;
    private final String nfInstanceId;
    private final Clock clock;
    private final Map<String, Token> tokens = new ConcurrentHashMap<>();
    private volatile boolean required;

    @Autowired
    public AccessTokens(NfRestClients clients, Free5gcProperties properties) {
        this(clients.restClient(), properties, Clock.systemUTC());
    }

    AccessTokens(RestClient restClient, Free5gcProperties properties, Clock clock) {
        this.restClient = restClient;
        this.tokenUri = UriComponentsBuilder.fromUri(properties.nrf().uri()).path("/oauth2/token").build().toUri();
        this.nfInstanceId = properties.nrf().nfInstanceId();
        this.clock = clock;
    }

    /** Applies the NRF's OAuth 2.0 setting, from its answer to the registration. */
    public void setRequired(boolean required) {
        this.required = required;
        tokens.clear();
    }

    public boolean isRequired() {
        return required;
    }

    /**
     * A token for the service ({@code scope}, e.g. namf-oam) of the NF type (AMF, SMF, NRF), or none if the NRF
     * doesn't require them.
     *
     * @throws AccessTokenRefusedException if the NRF refuses it
     * @throws UpstreamException           if the NRF can't be reached
     */
    public Optional<String> token(String scope, String targetNfType) {
        if (!required) {
            return Optional.empty();
        }
        String key = scope + " " + targetNfType;
        Instant now = clock.instant();
        Token token = tokens.get(key);
        if (token == null || !now.isBefore(token.renewAt())) {
            token = request(scope, targetNfType, now);
            tokens.put(key, token);
        }
        return Optional.of(token.value());
    }

    /** Forgets the token for the service, after the function it was for rejected it. */
    public void forget(String scope, String targetNfType) {
        tokens.remove(scope + " " + targetNfType);
    }

    private Token request(String scope, String targetNfType, Instant now) {
        MultiValueMap<String, String> form = new LinkedMultiValueMap<>();
        form.add("grant_type", "client_credentials");
        form.add("nfInstanceId", nfInstanceId);
        form.add("nfType", "AF");
        form.add("targetNfType", targetNfType);
        form.add("scope", scope);
        TokenResponse response;
        try {
            response = restClient.post().uri(tokenUri)
                    .contentType(MediaType.APPLICATION_FORM_URLENCODED)
                    .body(form)
                    .retrieve()
                    .body(TokenResponse.class);
        } catch (HttpClientErrorException e) {
            TokenError error = errorOf(e);
            throw new AccessTokenRefusedException(scope,
                    error == null || error.error() == null ? e.getStatusCode().toString() : error.error());
        } catch (RestClientException e) {
            throw new UpstreamException("free5GC NRF unavailable for an access token for " + scope, e);
        }
        if (response == null || response.accessToken() == null) {
            throw new UpstreamException("The free5GC NRF answered without an access token for " + scope);
        }
        long lifetime = response.expiresIn() == null ? 0 : response.expiresIn();
        Duration margin = Duration.ofSeconds(Math.min(RENEW_BEFORE_EXPIRY.toSeconds(), lifetime / 2));
        return new Token(response.accessToken(), now.plusSeconds(lifetime).minus(margin));
    }

    private static TokenError errorOf(HttpClientErrorException e) {
        try {
            return e.getResponseBodyAs(TokenError.class);
        } catch (RuntimeException unreadable) {
            return null;
        }
    }

    private record Token(String value, Instant renewAt) {
    }

    record TokenResponse(@JsonProperty("access_token") String accessToken,
            @JsonProperty("token_type") String tokenType, @JsonProperty("expires_in") Long expiresIn) {
    }

    record TokenError(String error, @JsonProperty("error_description") String errorDescription) {
    }
}
