package gr.pnet.em.nrf;

import java.net.URI;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;

/**
 * The parts of an NRF discovery answer (TS 29.510 SearchResult) needed to reach a service, and how its API root is
 * built from them, as free5GC's own consumers do (util/serviceuri): the service's scheme, an address (an IP endpoint
 * of the service, else an FQDN, else an address of the NF) and port, then the service's apiPrefix.
 */
final class NfProfiles {

    private static final String REGISTERED = "REGISTERED";

    private NfProfiles() {
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    record SearchResult(List<NfProfile> nfInstances) {
    }

    /** TS 29.510 NFProfile; an NRF gives the services as nfServiceList or the deprecated nfServices. */
    @JsonIgnoreProperties(ignoreUnknown = true)
    record NfProfile(String nfInstanceId, String nfType, String nfStatus, String fqdn, List<String> ipv4Addresses,
            List<String> ipv6Addresses, Integer priority, List<NfServiceInfo> nfServices,
            Map<String, NfServiceInfo> nfServiceList) {

        List<NfServiceInfo> services() {
            if (nfServiceList != null && !nfServiceList.isEmpty()) {
                return List.copyOf(nfServiceList.values());
            }
            return nfServices == null ? List.of() : nfServices;
        }
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    record NfServiceInfo(String serviceName, String nfServiceStatus, String scheme, String fqdn, String apiPrefix,
            List<IpEndPoint> ipEndPoints, Integer priority) {
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    record IpEndPoint(String ipv4Address, String ipv6Address, Integer port) {
    }

    private record Candidate(NfProfile profile, NfServiceInfo service, int priority) {
    }

    /**
     * The API root of the named service in a discovery answer: of the registered instances offering it, the one with
     * the lowest priority that gives a usable address. Empty if none does.
     */
    static Optional<URI> apiRoot(SearchResult result, String serviceName) {
        List<Candidate> candidates = new ArrayList<>();
        for (NfProfile profile : result == null || result.nfInstances() == null ? List.<NfProfile>of()
                : result.nfInstances()) {
            if (profile.nfStatus() != null && !REGISTERED.equals(profile.nfStatus())) {
                continue;
            }
            for (NfServiceInfo service : profile.services()) {
                if (serviceName.equals(service.serviceName())
                        && (service.nfServiceStatus() == null || REGISTERED.equals(service.nfServiceStatus()))) {
                    candidates.add(new Candidate(profile, service, priority(profile, service)));
                }
            }
        }
        return candidates.stream()
                .sorted(Comparator.comparingInt(Candidate::priority))
                .map(c -> apiRoot(c.profile(), c.service()))
                .flatMap(Optional::stream)
                .findFirst();
    }

    // A service's priority has precedence over its NF's; 0 is taken as unset, as free5GC does
    private static int priority(NfProfile profile, NfServiceInfo service) {
        if (service.priority() != null && service.priority() != 0) {
            return service.priority();
        }
        return profile.priority() == null ? 0 : profile.priority();
    }

    static Optional<URI> apiRoot(NfProfile profile, NfServiceInfo service) {
        String scheme = service.scheme() == null ? "" : service.scheme().toLowerCase(Locale.ROOT);
        if (!scheme.equals("http") && !scheme.equals("https")) {
            return Optional.empty();
        }
        String prefix = service.apiPrefix() == null ? "" : service.apiPrefix();
        if (prefix.startsWith("http://") || prefix.startsWith("https://")) {
            // An absolute apiPrefix, as free5GC v4.3.0's NFs register it (e.g. http://127.0.0.18:8000)
            return Optional.of(URI.create(stripTrailingSlash(prefix)));
        }
        List<IpEndPoint> endpoints = service.ipEndPoints() == null ? List.of() : service.ipEndPoints();
        Integer port = endpoints.stream().map(IpEndPoint::port).filter(Objects::nonNull).findFirst().orElse(null);
        String fqdn = service.fqdn() != null ? service.fqdn() : profile.fqdn();
        String host;
        if (scheme.equals("https")) {
            // TLS needs a name to verify
            host = fqdn;
        } else {
            IpEndPoint endpoint = endpoints.stream()
                    .filter(e -> e.ipv4Address() != null || e.ipv6Address() != null)
                    .findFirst().orElse(null);
            if (endpoint != null) {
                host = endpoint.ipv4Address() != null ? endpoint.ipv4Address() : "[" + endpoint.ipv6Address() + "]";
                port = endpoint.port();
            } else if (fqdn != null) {
                host = fqdn;
            } else if (profile.ipv4Addresses() != null && !profile.ipv4Addresses().isEmpty()) {
                host = profile.ipv4Addresses().get(0);
            } else if (profile.ipv6Addresses() != null && !profile.ipv6Addresses().isEmpty()) {
                host = "[" + profile.ipv6Addresses().get(0) + "]";
            } else {
                host = null;
            }
        }
        if (host == null || host.isBlank()) {
            return Optional.empty();
        }
        String authority = port == null || port == 0 ? host : host + ":" + port;
        return Optional.of(URI.create(scheme + "://" + authority + stripTrailingSlash(prefix)));
    }

    private static String stripTrailingSlash(String value) {
        return value.endsWith("/") ? value.substring(0, value.length() - 1) : value;
    }
}
