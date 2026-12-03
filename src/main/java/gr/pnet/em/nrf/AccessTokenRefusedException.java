package gr.pnet.em.nrf;

import gr.pnet.em.error.UpstreamException;

/**
 * The NRF answered a token request with an OAuth 2.0 error (RFC 6749 clause 5.2), e.g. {@code invalid_scope} when the
 * target function doesn't allow an AF to use the service.
 */
public class AccessTokenRefusedException extends UpstreamException {

    private final String scope;
    private final String error;

    public AccessTokenRefusedException(String scope, String error) {
        super("The free5GC NRF refused an access token for " + scope + ": " + error);
        this.scope = scope;
        this.error = error;
    }

    public String getScope() {
        return scope;
    }

    /** The OAuth 2.0 error code, e.g. invalid_scope or invalid_client. */
    public String getError() {
        return error;
    }
}
