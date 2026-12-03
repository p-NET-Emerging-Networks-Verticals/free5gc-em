package gr.pnet.em.nrf;

import java.net.URI;
import java.time.Duration;
import java.util.UUID;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.validation.annotation.Validated;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;

/**
 * The free5GC core this app works with ({@code free5gc.*}).
 *
 * @param nrf            the NRF this app registers with, as an AF, and finds the AMF and SMF through
 * @param amfUrl         the AMF's API root (e.g. http://127.0.0.18:8000), instead of finding it through the NRF
 * @param smfUrl         the SMF's API root (e.g. http://127.0.0.2:8000), instead of finding it through the NRF
 * @param connectTimeout for every call to the NRF, AMF and SMF
 * @param readTimeout    for every call to the NRF, AMF and SMF
 * @param servingPlmnId  the PLMN (MCC + MNC) a new subscriber's data is stored under, unless its
 *                       {@code extensions.servingPlmnId} says otherwise
 */
@Validated
@ConfigurationProperties("free5gc")
public record Free5gcProperties(@Valid @NotNull Nrf nrf, URI amfUrl, URI smfUrl, @NotNull Duration connectTimeout,
        @NotNull Duration readTimeout,
        @NotNull @Pattern(regexp = PLMN, message = "must be an MCC + MNC, e.g. 20893") String servingPlmnId) {

    /** MCC followed by a 2- or 3-digit MNC. */
    public static final String PLMN = "\\d{5,6}";

    public Free5gcProperties {
        // An empty override (AMF_URL= in the environment) is no override
        amfUrl = unlessEmpty(amfUrl);
        smfUrl = unlessEmpty(smfUrl);
    }

    private static URI unlessEmpty(URI uri) {
        return uri == null || uri.toString().isBlank() ? null : uri;
    }

    /**
     * @param uri             the NRF's API root, e.g. http://127.0.0.10:8000
     * @param nfInstanceId    this app's NF instance id, a UUID v4; a new one on every start when unset
     * @param registerAddress how the core reaches this app, put in its NF profile: an IPv4 address or an FQDN.
     *                        Optional: no network function calls this app
     * @param retryInterval   between registration attempts while the NRF doesn't answer
     */
    public record Nrf(@NotNull URI uri, String nfInstanceId, String registerAddress, Duration retryInterval) {

        public Nrf {
            if (nfInstanceId == null || nfInstanceId.isBlank()) {
                nfInstanceId = UUID.randomUUID().toString();
            } else if (!isUuidV4(nfInstanceId)) {
                // The NRF only issues tokens to an NF whose instance id is a UUID v4
                throw new IllegalArgumentException(
                        "free5gc.nrf.nf-instance-id must be a UUID v4, not '" + nfInstanceId + "'");
            }
            if (registerAddress != null && registerAddress.isBlank()) {
                registerAddress = null;
            }
            if (retryInterval == null) {
                retryInterval = Duration.ofSeconds(2);
            }
        }

        private static boolean isUuidV4(String id) {
            try {
                UUID uuid = UUID.fromString(id);
                return uuid.version() == 4 && uuid.toString().equalsIgnoreCase(id);
            } catch (IllegalArgumentException e) {
                return false;
            }
        }
    }
}
