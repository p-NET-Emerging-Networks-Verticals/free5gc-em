package gr.pnet.em.error;

/** A free5GC network function (NRF, AMF or SMF) failed or gave an unusable answer. */
public class UpstreamException extends RuntimeException {

    public UpstreamException(String message) {
        super(message);
    }

    public UpstreamException(String message, Throwable cause) {
        super(message, cause);
    }
}
