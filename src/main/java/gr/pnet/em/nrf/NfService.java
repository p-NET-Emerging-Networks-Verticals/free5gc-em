package gr.pnet.em.nrf;

/** The free5GC services this app calls, each with the NF type that offers it and its API version. */
public enum NfService {

    /** The AMF's OAM API: the registered UEs. */
    AMF_OAM("namf-oam", "AMF"),
    /** Namf_Location: where a UE is. */
    AMF_LOCATION("namf-loc", "AMF"),
    /** The SMF's OAM API: a PDU session. */
    SMF_OAM("nsmf-oam", "SMF"),
    /** Nnrf_NFManagement: this app's registration. */
    NRF_MANAGEMENT("nnrf-nfm", "NRF"),
    /** Nnrf_NFDiscovery: where the AMF and SMF are. */
    NRF_DISCOVERY("nnrf-disc", "NRF");

    private final String serviceName;
    private final String nfType;

    NfService(String serviceName, String nfType) {
        this.serviceName = serviceName;
        this.nfType = nfType;
    }

    /** The service name, which is also the OAuth 2.0 scope of a token for it. */
    public String serviceName() {
        return serviceName;
    }

    public String nfType() {
        return nfType;
    }

    /** The service's path under its NF's API root: /{serviceName}/v1. */
    public String path() {
        return "/" + serviceName + "/v1";
    }

    /** The function and service, for error details: "AMF (namf-oam)". */
    public String label() {
        return nfType + " (" + serviceName + ")";
    }
}
