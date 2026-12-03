package gr.pnet.em.it;

import java.util.UUID;

import org.junit.jupiter.api.BeforeEach;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.testcontainers.mongodb.MongoDBContainer;

import gr.pnet.em.HttpStub;

/**
 * The whole app against a real MongoDB, with the free5GC network functions stubbed by one {@link HttpStub}: the NRF
 * (registration, without OAuth2, and a discovery that points every service back at the stub), the AMF and the SMF.
 * <p>
 * Mongo is TEST_MONGODB_URI if set (CI: a mongo service container), otherwise a Testcontainers one. Every IT shares
 * one context and one database, which is emptied before each test. The home PLMN is application-it.yaml's.
 */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("it")
public abstract class IntegrationTest {

    protected static final String NF_INSTANCE_ID = "3f1e9c7a-2b4d-4e6f-8a1b-9c0d2e3f4a5b";
    private static final String DATABASE = "em_it_" + UUID.randomUUID().toString().substring(0, 8);
    private static final String MONGODB_URI = mongoUri();

    /** The NRF, AMF and SMF. */
    protected static final HttpStub CORE = HttpStub.start();

    @Autowired
    protected MockMvc mvc;

    @Autowired
    protected MongoTemplate mongo;

    @DynamicPropertySource
    static void properties(DynamicPropertyRegistry registry) {
        registry.add("spring.mongodb.uri", () -> MONGODB_URI);
        registry.add("spring.mongodb.database", () -> DATABASE);
        registry.add("free5gc.nrf.uri", CORE::url);
        registry.add("free5gc.nrf.nf-instance-id", () -> NF_INSTANCE_ID);
        registry.add("logging.structured.format.console", () -> "");
        nrf();
    }

    @BeforeEach
    void resetState() {
        mongo.getDb().drop();
        CORE.reset();
        nrf();
    }

    /**
     * The NRF: registration without OAuth2, and every service at the stub itself, registered as free5GC v4.3.0's NFs
     * register theirs: an absolute apiPrefix and an IP endpoint.
     */
    private static void nrf() {
        CORE.on("PUT", "/nnrf-nfm/v1/nf-instances/" + NF_INSTANCE_ID, 201,
                "{\"heartBeatTimer\":3600,\"customInfo\":{\"oauth2\":false}}");
        int port = java.net.URI.create(CORE.url()).getPort();
        CORE.on("GET", "/nnrf-disc/v1/nf-instances", 200, """
                {"nfInstances":[{"nfStatus":"REGISTERED","nfServices":[
                  {"serviceName":"namf-oam","scheme":"http","nfServiceStatus":"REGISTERED","apiPrefix":"http://127.0.0.1:%1$d",
                   "ipEndPoints":[{"ipv4Address":"127.0.0.1","port":%1$d}]},
                  {"serviceName":"namf-loc","scheme":"http","nfServiceStatus":"REGISTERED","apiPrefix":"http://127.0.0.1:%1$d",
                   "ipEndPoints":[{"ipv4Address":"127.0.0.1","port":%1$d}]},
                  {"serviceName":"nsmf-oam","scheme":"http","nfServiceStatus":"REGISTERED","apiPrefix":"http://127.0.0.1:%1$d",
                   "ipEndPoints":[{"ipv4Address":"127.0.0.1","port":%1$d}]}]}]}""".formatted(port));
    }

    private static String mongoUri() {
        String uri = System.getenv("TEST_MONGODB_URI");
        if (uri != null && !uri.isBlank()) {
            return uri;
        }
        // Stopped by Testcontainers when the test JVM exits
        MongoDBContainer container = new MongoDBContainer("mongo:7");
        container.start();
        return container.getConnectionString();
    }
}
