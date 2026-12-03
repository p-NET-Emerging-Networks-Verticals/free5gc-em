package gr.pnet.em.tep.subscriber;

import java.util.regex.Matcher;
import java.util.regex.Pattern;

import org.bson.types.ObjectId;
import org.springframework.data.mongodb.core.query.Criteria;

import gr.pnet.em.error.InvalidRequestException;

/**
 * How a subscriber is found. In the path, by its TEP id: the {@code _id} of its free5GC amData document, which an
 * in-place update keeps through SIM swaps and number changes. In a request body, by its phone number (MSISDN), with or
 * without a leading '+': free5GC keeps it as the GPSI {@code msisdn-<digits>}, digits only, as its webconsole needs.
 */
public final class SubscriberIds {

    private static final Pattern PHONE_NUMBER = Pattern.compile("^\\+?(\\d{1,15})$");
    /** The JSON pointer of the phone number in every body that carries one (a TepDevice or a TepSubscriber). */
    static final String PHONE_NUMBER_PARAM = "/phoneNumber";
    static final String MSISDN_PREFIX = "msisdn-";

    private SubscriberIds() {
    }

    /** The TEP id of a subscriber document. */
    public static String id(Object documentId) {
        return documentId instanceof ObjectId objectId ? objectId.toHexString() : String.valueOf(documentId);
    }

    /** Matches the subscriber with this TEP id. */
    public static Criteria byId(String id) {
        if (id == null || !ObjectId.isValid(id)) {
            throw new InvalidRequestException("Invalid subscriber id '" + id + "': expected 24 hex digits");
        }
        return Criteria.where("_id").is(new ObjectId(id));
    }

    /** Matches the subscriber whose GPSIs include this phone number from a request body, in either form. */
    public static Criteria byPhoneNumber(String phoneNumber) {
        return Criteria.where("gpsis").is(gpsi(phoneNumber));
    }

    /** The GPSI free5GC keeps a phone number as: {@code msisdn-} and its digits, without the '+'. */
    static String gpsi(String phoneNumber) {
        Matcher matcher = PHONE_NUMBER.matcher(phoneNumber == null ? "" : phoneNumber);
        if (!matcher.matches()) {
            throw new InvalidRequestException(PHONE_NUMBER_PARAM, "Invalid phone number '" + phoneNumber
                    + "': expected up to 15 digits, optionally starting with '+'");
        }
        return MSISDN_PREFIX + matcher.group(1);
    }

    /** The phone number in an MSISDN GPSI, as stored; null for any other GPSI. */
    static String phoneNumber(String gpsi) {
        return gpsi != null && gpsi.startsWith(MSISDN_PREFIX) ? gpsi.substring(MSISDN_PREFIX.length()) : null;
    }
}
