package gr.pnet.em.nrf;

import java.net.URI;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.regex.Pattern;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.web.client.HttpClientErrorException;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;
import org.springframework.web.client.RestClientResponseException;
import org.springframework.web.util.UriComponentsBuilder;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;

import gr.pnet.em.error.UpstreamException;
import jakarta.annotation.PreDestroy;

/**
 * This app at the free5GC NRF, as an AF, the way free5GC's webconsole is: it registers its NF profile (TS 29.510
 * NFRegister) and keeps it alive with heartbeats at the interval the NRF sets, deregisters on shutdown, and finds the
 * AMF and SMF services it calls (NFDiscovery). The NRF's answer to the registration says whether the core requires
 * OAuth 2.0 access tokens, and the NRF only issues them to a registered NF.
 * <p>
 * Registration runs in the background and retries until the NRF answers, so the app starts without it; until then,
 * calls that need a token or a discovery fail with a 500 naming the NRF.
 */
@Component
public class NrfClient {

    private static final Logger log = LoggerFactory.getLogger(NrfClient.class);
    private static final Pattern IPV4 = Pattern.compile("^\\d{1,3}(\\.\\d{1,3}){3}$");
    private static final MediaType JSON_PATCH = MediaType.valueOf("application/json-patch+json");
    /** What the NRF's heartbeat timer is taken to be if it doesn't say. */
    static final Duration DEFAULT_HEARTBEAT = Duration.ofSeconds(10);
    private static final Duration MAX_RETRY_INTERVAL = Duration.ofMinutes(1);

    private final RestClient restClient;
    private final URI root;
    private final Free5gcProperties.Nrf nrf;
    private final AccessTokens tokens;
    private final Clock clock;
    private final Map<NfService, URI> discovered = new ConcurrentHashMap<>();

    private volatile boolean registered;
    private volatile Instant nextAttempt = Instant.MIN;
    private volatile Instant nextHeartbeat = Instant.MAX;
    private volatile Duration heartbeat = DEFAULT_HEARTBEAT;
    private int failedAttempts;

    @Autowired
    public NrfClient(NfRestClients clients, Free5gcProperties properties, AccessTokens tokens) {
        this(clients.restClient(), properties, tokens, Clock.systemUTC());
    }

    NrfClient(RestClient restClient, Free5gcProperties properties, AccessTokens tokens, Clock clock) {
        this.restClient = restClient;
        this.nrf = properties.nrf();
        this.root = properties.nrf().uri();
        this.tokens = tokens;
        this.clock = clock;
    }

    public String nfInstanceId() {
        return nrf.nfInstanceId();
    }

    public boolean isRegistered() {
        return registered;
    }

    /** Registers while not registered, and sends the heartbeats once it is. */
    @Scheduled(fixedDelayString = "${free5gc.nrf.tick:1s}")
    public synchronized void maintain() {
        Instant now = clock.instant();
        if (!registered) {
            if (!now.isBefore(nextAttempt)) {
                register(now);
            }
        } else if (!now.isBefore(nextHeartbeat)) {
            heartbeat(now);
        }
    }

    /** NFRegister (TS 29.510 clause 5.2.2.2): PUT this app's AF profile. */
    void register(Instant now) {
        try {
            RegisteredProfile profile = restClient.put().uri(instanceUri())
                    .contentType(MediaType.APPLICATION_JSON)
                    .body(profile())
                    .retrieve()
                    .body(RegisteredProfile.class);
            boolean oauth2 = profile != null && profile.customInfo() != null
                    && Boolean.TRUE.equals(profile.customInfo().get("oauth2"));
            tokens.setRequired(oauth2);
            heartbeat = profile == null || profile.heartBeatTimer() == null || profile.heartBeatTimer() <= 0
                    ? DEFAULT_HEARTBEAT : Duration.ofSeconds(profile.heartBeatTimer());
            registered = true;
            failedAttempts = 0;
            nextHeartbeat = now.plus(heartbeatInterval());
            log.info("Registered with the NRF at {} as AF {} (heartbeat {}s, OAuth2 {})", root, nrf.nfInstanceId(),
                    heartbeat.toSeconds(), oauth2 ? "required" : "not required");
        } catch (RestClientException e) {
            failedAttempts++;
            Duration wait = retryInterval();
            nextAttempt = now.plus(wait);
            log.warn("Registration with the NRF at {} failed ({}); retrying in {}s", root, reason(e),
                    wait.toSeconds());
        }
    }

    /** NFUpdate (TS 29.510 clause 5.2.2.3): the heartbeat, which sets the status to REGISTERED again. */
    void heartbeat(Instant now) {
        try {
            restClient.patch().uri(instanceUri())
                    .contentType(JSON_PATCH)
                    .headers(headers -> bearer(NfService.NRF_MANAGEMENT, headers))
                    .body(List.of(Map.of("op", "replace", "path", "/nfStatus", "value", "REGISTERED")))
                    .retrieve()
                    .toBodilessEntity();
            nextHeartbeat = now.plus(heartbeatInterval());
        } catch (HttpClientErrorException.NotFound e) {
            // The NRF dropped this app's profile (missed heartbeats, or an NRF restart)
            log.warn("The NRF no longer has this app's profile; registering again");
            registered = false;
            nextAttempt = now;
        } catch (RestClientException | UpstreamException e) {
            if (e instanceof HttpClientErrorException client && client.getStatusCode() == HttpStatus.UNAUTHORIZED) {
                tokens.forget(NfService.NRF_MANAGEMENT.serviceName(), NfService.NRF_MANAGEMENT.nfType());
            }
            log.warn("Heartbeat to the NRF at {} failed ({})", root, reason(e));
            nextHeartbeat = now.plus(nrf.retryInterval());
        }
    }

    /** NFDeregister (TS 29.510 clause 5.2.2.4), on shutdown: the NRF would otherwise wait for missed heartbeats. */
    @PreDestroy
    public synchronized void deregister() {
        if (!registered) {
            return;
        }
        try {
            restClient.delete().uri(instanceUri())
                    .headers(headers -> bearer(NfService.NRF_MANAGEMENT, headers))
                    .retrieve()
                    .toBodilessEntity();
            log.info("Deregistered from the NRF at {}", root);
        } catch (RestClientException | UpstreamException e) {
            log.warn("Deregistration from the NRF at {} failed ({})", root, reason(e));
        }
        registered = false;
    }

    /**
     * The API root (scheme, host, port, apiPrefix) of an instance offering the service, found through the NRF and
     * kept until {@link #forget(NfService)}.
     *
     * @throws UpstreamException if the NRF can't be asked, or no registered instance offers the service
     */
    public URI apiRoot(NfService service) {
        URI known = discovered.get(service);
        if (known != null) {
            return known;
        }
        URI found = NfProfiles.apiRoot(search(service), service.serviceName())
                .orElseThrow(() -> new UpstreamException("The free5GC NRF knows no " + service.nfType()
                        + " offering " + service.serviceName()));
        discovered.put(service, found);
        return found;
    }

    /** Forgets where the service is, after a call to it failed: the next call finds it again. */
    public void forget(NfService service) {
        discovered.remove(service);
    }

    // NFDiscovery (TS 29.510 clause 5.3.2.2): the instances of the service's NF type
    private NfProfiles.SearchResult search(NfService service) {
        URI uri = UriComponentsBuilder.fromUri(root).path(NfService.NRF_DISCOVERY.path() + "/nf-instances")
                .queryParam("target-nf-type", service.nfType())
                .queryParam("requester-nf-type", "AF")
                .build().toUri();
        try {
            return restClient.get().uri(uri)
                    .headers(headers -> bearer(NfService.NRF_DISCOVERY, headers))
                    .retrieve()
                    .body(NfProfiles.SearchResult.class);
        } catch (RestClientException e) {
            throw new UpstreamException("free5GC NRF discovery of the " + service.nfType() + " failed", e);
        }
    }

    private void bearer(NfService service, HttpHeaders headers) {
        tokens.token(service.serviceName(), service.nfType()).ifPresent(headers::setBearerAuth);
    }

    /** This app's NF profile: an AF, with an address if one is configured. */
    Map<String, Object> profile() {
        Map<String, Object> profile = new LinkedHashMap<>();
        profile.put("nfInstanceId", nrf.nfInstanceId());
        profile.put("nfType", "AF");
        profile.put("nfStatus", "REGISTERED");
        String address = nrf.registerAddress();
        if (address != null) {
            if (IPV4.matcher(address).matches()) {
                profile.put("ipv4Addresses", List.of(address));
            } else {
                profile.put("fqdn", address);
            }
        }
        profile.put("customInfo", Map.of("AfType", "tep-em"));
        return profile;
    }

    private URI instanceUri() {
        return UriComponentsBuilder.fromUri(root)
                .path(NfService.NRF_MANAGEMENT.path() + "/nf-instances/{id}")
                .buildAndExpand(nrf.nfInstanceId()).toUri();
    }

    // Ahead of the NRF's timer, so a slow heartbeat still arrives in time
    private Duration heartbeatInterval() {
        return heartbeat.multipliedBy(4).dividedBy(5);
    }

    // The retry interval, doubling with every failed attempt up to a minute
    private Duration retryInterval() {
        Duration wait = nrf.retryInterval().multipliedBy(1L << Math.min(failedAttempts - 1, 10));
        return wait.compareTo(MAX_RETRY_INTERVAL) > 0 ? MAX_RETRY_INTERVAL : wait;
    }

    private static String reason(RuntimeException e) {
        if (e instanceof RestClientResponseException http) {
            return http.getStatusCode().toString();
        }
        return e instanceof UpstreamException ? e.getMessage() : e.getClass().getSimpleName();
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    record RegisteredProfile(Integer heartBeatTimer, Map<String, Object> customInfo) {
    }
}
