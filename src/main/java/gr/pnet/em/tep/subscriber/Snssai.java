package gr.pnet.em.tep.subscriber;

import java.util.Locale;
import java.util.regex.Pattern;

import org.bson.Document;

/**
 * A network slice (S-NSSAI): its SST, and its SD as six lowercase hex digits, or null for none (missing, empty or the
 * reserved ffffff, TS 23.003). free5GC spells a slice three ways in its documents:
 * <ul>
 * <li>{@link #hexKey()}: two hex digits of the SST, then the SD, as its PCF looks up flow rules, QoS flows and
 * charging data, and v4.3.0's UDR and PCF the SM policy data ({@code SnssaiModelsToHex});</li>
 * <li>{@link #webKey()}: the SST in decimal, padded to two digits, then the SD, as its webconsole keys the SMF
 * selection data (and spells flow rules, QoS flows, charging data and, up to v4.3.0, the SM policy data; the same
 * as the hex form below SST 10);</li>
 * <li>{@link #mapKey()}: the TS 29.571 map key, the SST in decimal and "-" and the SD, as webconsoles after v4.3.0
 * key the SM policy data ({@code SnssaiModelsToMapKey}).</li>
 * </ul>
 * This app writes the form each reader of v4.3.0 needs, and reads all three.
 */
record Snssai(int sst, String sd) {

    private static final Pattern SD = Pattern.compile("^[0-9a-fA-F]{6}$");
    private static final String NO_SD = "ffffff";

    Snssai {
        sd = sd == null || sd.isEmpty() || sd.equalsIgnoreCase(NO_SD) ? null : sd.toLowerCase(Locale.ROOT);
    }

    /** Whether an SD as given (null or empty for none) is six hex digits, as free5GC's UDR requires. */
    static boolean isValidSd(String sd) {
        return sd == null || sd.isEmpty() || SD.matcher(sd).matches();
    }

    /** The slice of a stored {sst, sd} document (a Snssai of free5GC); null if it has no SST. */
    static Snssai of(Document snssai) {
        if (snssai == null || !(snssai.get("sst") instanceof Number sst)) {
            return null;
        }
        return new Snssai(sst.intValue(), snssai.get("sd") instanceof String sd ? sd : null);
    }

    String hexKey() {
        return "%02x".formatted(sst) + (sd == null ? "" : sd);
    }

    String webKey() {
        return "%02d".formatted(sst) + (sd == null ? "" : sd);
    }

    String mapKey() {
        return sst + (sd == null ? "" : "-" + sd);
    }

    /** Whether a stored slice key, in any of free5GC's spellings, is this slice's. */
    boolean isKey(String key) {
        return key != null && (key.equalsIgnoreCase(hexKey()) || key.equalsIgnoreCase(webKey())
                || key.equalsIgnoreCase(mapKey()));
    }

    /** The slice as free5GC stores a Snssai: {sst, sd}, without an sd for none. */
    Document toDocument() {
        Document document = new Document("sst", sst);
        if (sd != null) {
            document.append("sd", sd);
        }
        return document;
    }
}
