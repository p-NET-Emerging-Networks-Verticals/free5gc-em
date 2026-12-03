package gr.pnet.em.nrf;

import java.net.URI;
import java.util.Optional;

import org.springframework.http.HttpStatus;
import org.springframework.http.HttpStatusCode;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.web.client.ResourceAccessException;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;
import org.springframework.web.client.RestClientResponseException;
import org.springframework.web.util.UriComponentsBuilder;

import gr.pnet.em.error.UpstreamException;

/**
 * Calls to a service of the AMF or SMF: at the API root configured for its NF (free5gc.amf-url, free5gc.smf-url), or
 * else the one the NRF knows, with an access token when the NRF requires them. A 404 is an empty answer, since free5GC
 * answers 404 for a UE or session it has no context for; any other failure is an {@link UpstreamException} naming the
 * function, which is a 500.
 */
@Component
public class NfServices {

    private final RestClient restClient;
    private final NrfClient nrf;
    private final AccessTokens tokens;
    private final URI amfUrl;
    private final URI smfUrl;

    public NfServices(NfRestClients clients, NrfClient nrf, AccessTokens tokens, Free5gcProperties properties) {
        this.restClient = clients.restClient();
        this.nrf = nrf;
        this.tokens = tokens;
        this.amfUrl = properties.amfUrl();
        this.smfUrl = properties.smfUrl();
    }

    /** GET a resource of the service; empty on a 404. */
    public <T> Optional<T> get(NfService service, Class<T> type, String path, Object... variables) {
        URI uri = uri(service, path, variables);
        try {
            return Optional.ofNullable(restClient.get().uri(uri)
                    .accept(MediaType.APPLICATION_JSON)
                    .headers(headers -> token(service).ifPresent(headers::setBearerAuth))
                    .retrieve()
                    .body(type));
        } catch (RestClientException e) {
            return notFoundOrFail(service, uri, e);
        }
    }

    /** POST a JSON body to the service; empty on a 404. */
    public <T> Optional<T> post(NfService service, Object body, Class<T> type, String path, Object... variables) {
        URI uri = uri(service, path, variables);
        try {
            return Optional.ofNullable(restClient.post().uri(uri)
                    .contentType(MediaType.APPLICATION_JSON)
                    .accept(MediaType.APPLICATION_JSON)
                    .headers(headers -> token(service).ifPresent(headers::setBearerAuth))
                    .body(body)
                    .retrieve()
                    .body(type));
        } catch (RestClientException e) {
            return notFoundOrFail(service, uri, e);
        }
    }

    private Optional<String> token(NfService service) {
        return tokens.token(service.serviceName(), service.nfType());
    }

    private URI uri(NfService service, String path, Object... variables) {
        return UriComponentsBuilder.fromUri(apiRoot(service))
                .path(service.path() + path)
                .buildAndExpand(variables)
                .encode()
                .toUri();
    }

    private URI apiRoot(NfService service) {
        URI configured = switch (service.nfType()) {
            case "AMF" -> amfUrl;
            case "SMF" -> smfUrl;
            default -> null;
        };
        return configured != null ? configured : nrf.apiRoot(service);
    }

    private <T> Optional<T> notFoundOrFail(NfService service, URI uri, RestClientException e) {
        if (e instanceof RestClientResponseException response) {
            HttpStatusCode status = response.getStatusCode();
            if (status.value() == HttpStatus.NOT_FOUND.value()) {
                return Optional.empty();
            }
            if (status.value() == HttpStatus.UNAUTHORIZED.value() || status.value() == HttpStatus.FORBIDDEN.value()) {
                tokens.forget(service.serviceName(), service.nfType());
                throw new UpstreamException("The free5GC " + service.label() + " refused this app's access ("
                        + status.value() + ")", e);
            }
            throw new UpstreamException("The free5GC " + service.label() + " answered " + status.value(), e);
        }
        if (e instanceof ResourceAccessException) {
            // It may have moved: find it again next time
            nrf.forget(service);
        }
        throw new UpstreamException("free5GC " + service.label() + " unavailable at " + uri.getScheme() + "://"
                + uri.getAuthority(), e);
    }
}
