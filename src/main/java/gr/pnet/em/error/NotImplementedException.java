package gr.pnet.em.error;

/** 501: an operation the spec defines but free5GC can't support; the message says why. */
public class NotImplementedException extends RuntimeException {

    public NotImplementedException(String message) {
        super(message);
    }
}
