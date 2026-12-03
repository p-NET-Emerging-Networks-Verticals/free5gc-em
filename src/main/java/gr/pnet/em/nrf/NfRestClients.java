package gr.pnet.em.nrf;

import java.net.URI;
import java.net.http.HttpClient;

import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;

import gr.pnet.em.support.OutboundCalls;

/**
 * The HTTP client for every call to the free5GC network functions: their timeouts, and one log line per call, naming
 * the function by the service the path starts with (nnrf-* and oauth2 the NRF, namf-* the AMF, nsmf-* the SMF).
 * free5GC's SBI is HTTP/1.1 or h2c with upgrade by default, which the JDK client speaks.
 */
@Component
public class NfRestClients {

    private final RestClient restClient;

    public NfRestClients(RestClient.Builder builder, Free5gcProperties properties) {
        HttpClient httpClient = HttpClient.newBuilder()
                .version(HttpClient.Version.HTTP_1_1)
                .connectTimeout(properties.connectTimeout())
                .build();
        JdkClientHttpRequestFactory requestFactory = new JdkClientHttpRequestFactory(httpClient);
        requestFactory.setReadTimeout(properties.readTimeout());
        this.restClient = builder.requestFactory(requestFactory)
                .requestInterceptor(OutboundCalls.restClient(NfRestClients::target))
                .build();
    }

    public RestClient restClient() {
        return restClient;
    }

    /** The network function a URL belongs to, by its service name. */
    static String target(URI url) {
        String path = url.getRawPath() == null ? "" : url.getRawPath();
        if (path.contains("/nnrf-") || path.contains("/oauth2/")) {
            return "NRF";
        }
        if (path.contains("/namf-")) {
            return "AMF";
        }
        if (path.contains("/nsmf-")) {
            return "SMF";
        }
        return url.getHost();
    }
}
