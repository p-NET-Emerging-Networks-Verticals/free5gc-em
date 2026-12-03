package gr.pnet.em.nrf;

import static org.assertj.core.api.Assertions.assertThat;

import java.net.URI;
import java.util.Optional;

import org.junit.jupiter.api.Test;

import tools.jackson.databind.json.JsonMapper;

class NfProfilesTest {

    private static final JsonMapper JSON = JsonMapper.builder().build();

    private static Optional<URI> apiRoot(String searchResult, String service) {
        return NfProfiles.apiRoot(JSON.readValue(searchResult, NfProfiles.SearchResult.class), service);
    }

    @Test
    void takesTheIpEndpointOfTheService() {
        // As the free5GC NRF answers a discovery of the AMF
        String result = """
                {"validityPeriod":100,"nfInstances":[{"nfInstanceId":"a","nfType":"AMF","nfStatus":"REGISTERED",
                  "ipv4Addresses":["127.0.0.18"],
                  "nfServices":[
                    {"serviceInstanceId":"0","serviceName":"namf-comm","scheme":"http","nfServiceStatus":"REGISTERED",
                     "ipEndPoints":[{"ipv4Address":"127.0.0.18","transport":"TCP","port":8000}]},
                    {"serviceInstanceId":"4","serviceName":"namf-oam","scheme":"http","nfServiceStatus":"REGISTERED",
                     "ipEndPoints":[{"ipv4Address":"127.0.0.18","transport":"TCP","port":8000}],"apiPrefix":""}]}]}""";

        assertThat(apiRoot(result, "namf-oam")).contains(URI.create("http://127.0.0.18:8000"));
        assertThat(apiRoot(result, "namf-loc")).isEmpty();
    }

    @Test
    void appendsTheApiPrefix() {
        String result = """
                {"nfInstances":[{"nfStatus":"REGISTERED","nfServiceList":{"0":{"serviceName":"nsmf-oam","scheme":"http",
                  "nfServiceStatus":"REGISTERED","apiPrefix":"/smf/",
                  "ipEndPoints":[{"ipv6Address":"fd00::2","port":8000}]}}}]}""";

        assertThat(apiRoot(result, "nsmf-oam")).contains(URI.create("http://[fd00::2]:8000/smf"));
    }

    @Test
    void anHttpsServiceIsReachedByItsName() {
        String result = """
                {"nfInstances":[{"fqdn":"amf.free5gc.svc","ipv4Addresses":["10.0.0.1"],
                  "nfServices":[{"serviceName":"namf-loc","scheme":"https","nfServiceStatus":"REGISTERED",
                                 "ipEndPoints":[{"ipv4Address":"10.0.0.1","port":443}]}]}]}""";

        assertThat(apiRoot(result, "namf-loc")).contains(URI.create("https://amf.free5gc.svc:443"));
    }

    @Test
    void withoutEndpointsTakesTheAddressOfTheNf() {
        String result = """
                {"nfInstances":[{"ipv4Addresses":["10.0.0.1"],
                  "nfServices":[{"serviceName":"namf-oam","scheme":"http"}]}]}""";

        assertThat(apiRoot(result, "namf-oam")).contains(URI.create("http://10.0.0.1"));
    }

    @Test
    void prefersTheLowestPriorityAndSkipsWhatIsNotRegisteredOrUsable() {
        String result = """
                {"nfInstances":[
                  {"nfStatus":"SUSPENDED","priority":0,"ipv4Addresses":["10.0.0.9"],
                   "nfServices":[{"serviceName":"namf-oam","scheme":"http"}]},
                  {"priority":5,"ipv4Addresses":["10.0.0.5"],
                   "nfServices":[{"serviceName":"namf-oam","scheme":"http"}]},
                  {"priority":5,"ipv4Addresses":["10.0.0.8"],
                   "nfServices":[{"serviceName":"namf-oam","scheme":"http","nfServiceStatus":"UNDISCOVERABLE"}]},
                  {"nfServices":[{"serviceName":"namf-oam","scheme":"ftp","priority":1}]},
                  {"nfServices":[{"serviceName":"namf-oam","scheme":"http","priority":1}]},
                  {"priority":9,"ipv4Addresses":["10.0.0.1"],
                   "nfServices":[{"serviceName":"namf-oam","scheme":"http","priority":2}]}]}""";

        assertThat(apiRoot(result, "namf-oam")).contains(URI.create("http://10.0.0.1"));
    }

    @Test
    void takesAnAbsoluteApiPrefixAsTheRoot() {
        String result = """
                {"nfInstances":[{"nfServices":[{"serviceName":"namf-oam","scheme":"http",
                  "apiPrefix":"http://amf:8000/"}]}]}""";

        assertThat(apiRoot(result, "namf-oam")).contains(URI.create("http://amf:8000"));
    }

    @Test
    void anEmptyAnswerHasNoRoot() {
        assertThat(apiRoot("{}", "namf-oam")).isEmpty();
        assertThat(NfProfiles.apiRoot(null, "namf-oam")).isEmpty();
    }
}
