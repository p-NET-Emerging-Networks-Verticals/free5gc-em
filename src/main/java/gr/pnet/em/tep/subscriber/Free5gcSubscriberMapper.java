package gr.pnet.em.tep.subscriber;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.regex.Pattern;

import org.bson.Document;
import org.bson.types.ObjectId;

import gr.pnet.em.error.InvalidRequestException;
import gr.pnet.em.generated.tep.model.TepSubscriber;
import gr.pnet.em.generated.tep.model.TepSubscriberDataNetwork;
import gr.pnet.em.generated.tep.model.TepSubscriberRef;

/**
 * Maps between TEP subscribers and the documents free5GC keeps a subscriber in, as its webconsole writes them
 * ({@code WebUI/api_webui.go} dbOperation), with the defaults it fills in for everything TEP doesn't set. Values are
 * written the way the webconsole's own round trip through its Go models leaves them: empty strings and lists left out.
 * Documents stay raw {@link Document}s, so the fields TEP doesn't know survive an update.
 */
final class Free5gcSubscriberMapper {

    // The collections of a subscriber, all keyed by ueId (imsi-<IMSI>), most also by servingPlmnId
    static final String WEB_AUTHENTICATION = "subscriptionData.authenticationData.webAuthenticationSubscription";
    static final String AUTHENTICATION = "subscriptionData.authenticationData.authenticationSubscription";
    static final String AM_DATA = "subscriptionData.provisionedData.amData";
    static final String SM_DATA = "subscriptionData.provisionedData.smData";
    static final String SMF_SELECTION = "subscriptionData.provisionedData.smfSelectionSubscriptionData";
    static final String IDENTITY = "subscriptionData.identityData";
    static final String AM_POLICY = "policyData.ues.amData";
    static final String SM_POLICY = "policyData.ues.smData";
    static final String FLOW_RULE = "policyData.ues.flowRule";
    static final String QOS_FLOW = "policyData.ues.qosFlow";
    static final String CHARGING = "policyData.ues.chargingData";

    static final String UE_ID = "ueId";
    static final String SERVING_PLMN_ID = "servingPlmnId";
    /** The TEP extension that holds the PLMN a subscriber's data is stored under. */
    static final String SERVING_PLMN_ID_EXTENSION = "servingPlmnId";

    // The webconsole's defaults for a new subscriber
    static final String AUTHENTICATION_METHOD = "5G_AKA";
    static final String SEQUENCE_NUMBER = "000000000023";
    static final String UE_AMBR_UPLINK = "1 Gbps";
    static final String UE_AMBR_DOWNLINK = "2 Gbps";
    static final String SESSION_AMBR = "1000 Mbps";
    static final int DEFAULT_5QI = 9;
    static final int DEFAULT_ARP_PRIORITY_LEVEL = 8;
    static final String SUBSCRIPTION_CATEGORY = "free5gc";

    private static final Pattern IMSI = Pattern.compile("^\\d{5,15}$");
    private static final Pattern KEY = Pattern.compile("^[0-9a-fA-F]{32}$");
    private static final Pattern AMF = Pattern.compile("^[0-9a-fA-F]{4}$");
    private static final Pattern PLMN = Pattern.compile("^\\d{5,6}$");

    private Free5gcSubscriberMapper() {
    }

    // --- What a TEP subscriber gives

    /** The ueId free5GC keys a subscriber by: imsi- and the IMSI. */
    static String ueId(TepSubscriber subscriber) {
        String imsi = subscriber.getImsi();
        if (imsi == null || !IMSI.matcher(imsi).matches()) {
            throw new InvalidRequestException("/imsi", "Invalid IMSI '" + imsi + "': expected 5 to 15 digits");
        }
        return "imsi-" + imsi;
    }

    /** Rejects credentials free5GC's UDM couldn't authenticate with: K and OPc of 32 hex digits, an AMF of 4. */
    static void requireValidCredentials(TepSubscriber subscriber) {
        require(KEY, subscriber.getPermanentKeyValue(), "/permanentKeyValue", "32 hex digits");
        require(KEY, subscriber.getOpcValue(), "/opcValue", "32 hex digits");
        require(AMF, subscriber.getAuthenticationManagementField(), "/authenticationManagementField",
                "4 hex digits");
    }

    private static void require(Pattern pattern, String value, String param, String expected) {
        if (value == null || !pattern.matcher(value).matches()) {
            throw new InvalidRequestException(param, "Invalid " + param.substring(1) + ": expected " + expected);
        }
    }

    /** The subscriber's extensions.servingPlmnId, or the fallback if it gives none. */
    static String servingPlmnId(TepSubscriber subscriber, String fallback) {
        Map<String, Object> extensions = subscriber.getExtensions();
        Object plmn = extensions == null ? null : extensions.get(SERVING_PLMN_ID_EXTENSION);
        if (plmn == null) {
            return fallback;
        }
        if (!(plmn instanceof String value) || !PLMN.matcher(value).matches()) {
            throw new InvalidRequestException("/extensions/" + SERVING_PLMN_ID_EXTENSION, "Invalid servingPlmnId '"
                    + plmn + "': expected an MCC + MNC, e.g. 20893");
        }
        return value;
    }

    /** The subscriber's DNNs by slice, both in the order given; a DNN given twice in a slice counts once. */
    static Map<Snssai, List<String>> slices(List<TepSubscriberDataNetwork> dataNetworks) {
        Map<Snssai, List<String>> slices = new LinkedHashMap<>();
        List<TepSubscriberDataNetwork> given = dataNetworks == null ? List.of() : dataNetworks;
        for (int i = 0; i < given.size(); i++) {
            TepSubscriberDataNetwork dataNetwork = given.get(i);
            String param = "/dataNetworks/" + i;
            if (dataNetwork.getDnn() == null || dataNetwork.getDnn().isBlank()) {
                throw new InvalidRequestException(param + "/dnn", "A data network needs a DNN");
            }
            if (!Snssai.isValidSd(dataNetwork.getSd())) {
                throw new InvalidRequestException(param + "/sd", "Invalid sd '" + dataNetwork.getSd()
                        + "': expected 6 hex digits");
            }
            Snssai slice = new Snssai(sst(dataNetwork.getSst(), param + "/sst"), dataNetwork.getSd());
            List<String> dnns = slices.computeIfAbsent(slice, s -> new ArrayList<>());
            if (!dnns.contains(dataNetwork.getDnn())) {
                dnns.add(dataNetwork.getDnn());
            }
        }
        return slices;
    }

    private static int sst(String sst, String param) {
        try {
            int value = Integer.parseInt(sst);
            if (value >= 0 && value <= 255) {
                return value;
            }
        } catch (NumberFormatException e) {
            // reported below
        }
        throw new InvalidRequestException(param, "Invalid sst '" + sst + "': expected a number from 0 to 255");
    }

    // --- The documents of a new subscriber

    /** The credentials as the webconsole keeps them: what it shows, and derives the UDR's copy from. */
    static Document webAuthenticationSubscription(String ueId, TepSubscriber subscriber) {
        return new Document("authenticationMethod", AUTHENTICATION_METHOD)
                .append("permanentKey", key("permanentKeyValue", subscriber.getPermanentKeyValue()))
                .append("sequenceNumber", SEQUENCE_NUMBER)
                .append("authenticationManagementField", subscriber.getAuthenticationManagementField())
                .append("milenage", new Document("op", key("opValue", "")))
                .append("opc", key("opcValue", subscriber.getOpcValue()))
                .append(UE_ID, ueId);
    }

    private static Document key(String field, String value) {
        return new Document(field, value).append("encryptionKey", 0).append("encryptionAlgorithm", 0);
    }

    /** The credentials as the UDR reads them (the webconsole's WebAuthSubToModels, with the OPc given). */
    static Document authenticationSubscription(String ueId, TepSubscriber subscriber) {
        return new Document("authenticationMethod", AUTHENTICATION_METHOD)
                .append("encPermanentKey", subscriber.getPermanentKeyValue())
                .append("sequenceNumber", new Document("sqnScheme", "GENERAL").append("sqn", SEQUENCE_NUMBER))
                .append("authenticationManagementField", subscriber.getAuthenticationManagementField())
                .append("encOpcKey", subscriber.getOpcValue())
                .append(UE_ID, ueId);
    }

    /** Access and mobility data. Its _id, a new ObjectId, is the subscriber's TEP id. */
    static Document amData(String ueId, String servingPlmnId, String gpsi, Map<Snssai, List<String>> slices) {
        return new Document("_id", new ObjectId())
                .append("gpsis", List.of(gpsi))
                .append("subscribedUeAmbr", new Document("uplink", UE_AMBR_UPLINK).append("downlink", UE_AMBR_DOWNLINK))
                .append("nssai", nssai(new Document(), slices.keySet().stream().toList()))
                .append(UE_ID, ueId)
                .append(SERVING_PLMN_ID, servingPlmnId);
    }

    /** Session management data: one document per slice, with a DNN configuration per DNN. */
    static Document smData(String ueId, String servingPlmnId, Snssai slice, Document dnnConfigurations) {
        return new Document("singleNssai", slice.toDocument())
                .append("dnnConfigurations", dnnConfigurations)
                .append(UE_ID, ueId)
                .append(SERVING_PLMN_ID, servingPlmnId);
    }

    /** A new DNN's configuration: IPv4, SSC mode 1, 5QI 9 with ARP priority 8, and a session AMBR of 1000 Mbps. */
    static Document dnnConfiguration() {
        return new Document("pduSessionTypes", new Document("defaultSessionType", "IPV4")
                .append("allowedSessionTypes", List.of("IPV4")))
                .append("sscModes", new Document("defaultSscMode", "SSC_MODE_1")
                        .append("allowedSscModes", List.of("SSC_MODE_2", "SSC_MODE_3")))
                .append("5gQosProfile", new Document("5qi", DEFAULT_5QI)
                        .append("arp", new Document("priorityLevel", DEFAULT_ARP_PRIORITY_LEVEL))
                        .append("priorityLevel", DEFAULT_ARP_PRIORITY_LEVEL))
                .append("sessionAmbr", new Document("uplink", SESSION_AMBR).append("downlink", SESSION_AMBR));
    }

    static Document smfSelection(String ueId, String servingPlmnId, Document subscribedSnssaiInfos) {
        return new Document("subscribedSnssaiInfos", subscribedSnssaiInfos)
                .append(UE_ID, ueId)
                .append(SERVING_PLMN_ID, servingPlmnId);
    }

    static Document amPolicy(String ueId) {
        return new Document("subscCats", List.of(SUBSCRIPTION_CATEGORY)).append(UE_ID, ueId);
    }

    static Document smPolicy(String ueId, Document smPolicySnssaiData) {
        return new Document("smPolicySnssaiData", smPolicySnssaiData).append(UE_ID, ueId);
    }

    /** Offline charging for a slice, with no quota (the webconsole's slice-level charging data). */
    static Document chargingData(String ueId, String servingPlmnId, Snssai slice) {
        return new Document("snssai", slice.hexKey())
                .append("dnn", "")
                .append("filter", "")
                .append("chargingMethod", "Offline")
                .append("quota", "0")
                .append("unitCost", "1")
                .append(UE_ID, ueId)
                .append(SERVING_PLMN_ID, servingPlmnId);
    }

    /** The ueId of a GPSI, which the webconsole checks a phone number's uniqueness by. */
    static Document identityData(String ueId, String gpsi) {
        return new Document(UE_ID, ueId).append("gpsi", gpsi);
    }

    // --- Merging the slices into what is stored. With nothing stored, each gives what a new subscriber has.

    /**
     * The DNN configurations of a slice for its DNNs, each under its escaped name, as the UDR looks a DNN up: a DNN
     * already configured (under its escaped name, or as the webconsole stores it, unescaped) keeps its configuration
     * (QoS, AMBR, static address), a new one gets the default.
     */
    static Document dnnConfigurations(Document existing, List<String> dnns) {
        Document stored = existing == null ? new Document() : existing;
        Document merged = new Document();
        for (String dnn : dnns) {
            Object current = stored.containsKey(escapeDnn(dnn)) ? stored.get(escapeDnn(dnn)) : stored.get(dnn);
            merged.append(escapeDnn(dnn),
                    current instanceof Document configuration ? configuration : dnnConfiguration());
        }
        return merged;
    }

    /**
     * The default and other S-NSSAIs the UE may use: a slice that stays keeps its place in either list, a new one is
     * a default one.
     */
    static Document nssai(Document existing, List<Snssai> slices) {
        Document stored = existing == null ? new Document() : existing;
        List<Snssai> others = documents(stored, "singleNssais").stream().map(Snssai::of)
                .filter(slices::contains).toList();
        List<Document> defaults = new ArrayList<>();
        List<Document> nonDefaults = new ArrayList<>();
        for (Snssai slice : slices) {
            (others.contains(slice) ? nonDefaults : defaults).add(slice.toDocument());
        }
        Document merged = new Document(stored);
        merged.put("defaultSingleNssais", defaults);
        if (nonDefaults.isEmpty()) {
            merged.remove("singleNssais");
        } else {
            merged.put("singleNssais", nonDefaults);
        }
        return merged;
    }

    /** The DNNs the SMF may be selected for, by slice; an existing entry keeps its fields (e.g. default DNN). */
    static Document subscribedSnssaiInfos(Document existing, Map<Snssai, List<String>> slices) {
        Document stored = existing == null ? new Document() : existing;
        Document merged = new Document();
        for (Map.Entry<Snssai, List<String>> slice : slices.entrySet()) {
            List<Document> current = stored.entrySet().stream()
                    .filter(e -> slice.getKey().isKey(e.getKey()) && e.getValue() instanceof Document)
                    .findFirst()
                    .map(e -> documents((Document) e.getValue(), "dnnInfos"))
                    .orElse(List.of());
            List<Document> dnnInfos = new ArrayList<>();
            for (String dnn : slice.getValue()) {
                dnnInfos.add(current.stream().filter(info -> dnn.equals(info.getString("dnn"))).findFirst()
                        .orElseGet(() -> new Document("dnn", dnn)));
            }
            merged.append(slice.getKey().webKey(), new Document("dnnInfos", dnnInfos));
        }
        return merged;
    }

    /**
     * The SM policy data by slice, keyed by the slice's hex form ({@link Snssai#hexKey()}), which free5GC v4.3.0's UDR
     * and PCF look a slice up by (later UDRs go by the snssai in each entry), with each DNN's data under its escaped
     * name (the webconsole's EscapeDnn); an existing slice or DNN keeps its fields.
     */
    static Document smPolicySnssaiData(Document existing, Map<Snssai, List<String>> slices) {
        Document stored = existing == null ? new Document() : existing;
        Document merged = new Document();
        for (Map.Entry<Snssai, List<String>> slice : slices.entrySet()) {
            Document current = stored.values().stream()
                    .filter(Document.class::isInstance).map(Document.class::cast)
                    .filter(data -> slice.getKey().equals(Snssai.of(data.get("snssai", Document.class))))
                    .findFirst().orElse(null);
            Document storedDnns = current == null ? new Document()
                    : Objects.requireNonNullElse(current.get("smPolicyDnnData", Document.class), new Document());
            Document dnnData = new Document();
            for (String dnn : slice.getValue()) {
                String key = escapeDnn(dnn);
                dnnData.append(key, storedDnns.get(key) instanceof Document data ? data : new Document("dnn", dnn));
            }
            Document data = current == null ? new Document() : new Document(current);
            data.put("snssai", slice.getKey().toDocument());
            data.put("smPolicyDnnData", dnnData);
            merged.append(slice.getKey().hexKey(), data);
        }
        return merged;
    }

    /** A DNN as a key of the SM data and SM policy data, as free5GC's UDR looks it up (its EscapeDnn). */
    static String escapeDnn(String dnn) {
        return dnn.replace('.', '_');
    }

    /** A DNN from such a key, as free5GC's UDR reads it back (its UnescapeDnn). */
    static String unescapeDnn(String key) {
        return key.replace('_', '.');
    }

    // --- Reading

    static TepSubscriberRef toRef(Document amData) {
        return new TepSubscriberRef(SubscriberIds.id(amData.get("_id")), imsi(amData), phoneNumber(amData));
    }

    /**
     * The TEP subscriber from its documents: the access and mobility data, the credentials (as the webconsole shows
     * them, else as the UDR reads them) and the session management data of each slice.
     */
    static TepSubscriber toTep(Document amData, Document webAuthentication, Document authentication,
            List<Document> smData) {
        Document web = webAuthentication == null ? new Document() : webAuthentication;
        Document udr = authentication == null ? new Document() : authentication;
        String k = nested(web, "permanentKey", "permanentKeyValue");
        String opc = nested(web, "opc", "opcValue");
        String amf = web.getString("authenticationManagementField");
        TepSubscriber subscriber = new TepSubscriber(imsi(amData), phoneNumber(amData),
                amf == null || amf.isEmpty() ? udr.getString("authenticationManagementField") : amf,
                k == null || k.isEmpty() ? udr.getString("encPermanentKey") : k,
                // A subscriber the webconsole made with an OP has no OPc of its own, only the one derived from it
                opc == null || opc.isEmpty() ? udr.getString("encOpcKey") : opc,
                dataNetworks(smData))
                .id(SubscriberIds.id(amData.get("_id")));
        String plmn = amData.getString(SERVING_PLMN_ID);
        if (plmn != null) {
            subscriber.setExtensions(new LinkedHashMap<>(Map.of(SERVING_PLMN_ID_EXTENSION, plmn)));
        }
        return subscriber;
    }

    private static List<TepSubscriberDataNetwork> dataNetworks(List<Document> smData) {
        List<TepSubscriberDataNetwork> dataNetworks = new ArrayList<>();
        for (Document data : smData) {
            Snssai slice = Snssai.of(data.get("singleNssai", Document.class));
            Document configurations = data.get("dnnConfigurations", Document.class);
            if (slice == null || configurations == null) {
                continue;
            }
            for (String key : configurations.keySet()) {
                // As the UDR gives it to the core
                dataNetworks.add(new TepSubscriberDataNetwork(unescapeDnn(key), String.valueOf(slice.sst()))
                        .sd(slice.sd()));
            }
        }
        return dataNetworks;
    }

    static String imsi(Document amData) {
        String ueId = amData.getString(UE_ID);
        return ueId != null && ueId.startsWith("imsi-") ? ueId.substring("imsi-".length()) : ueId;
    }

    /** The phone number of the subscriber's first MSISDN GPSI, as stored (digits only). */
    static String phoneNumber(Document amData) {
        return gpsis(amData).stream().map(SubscriberIds::phoneNumber).filter(Objects::nonNull).findFirst()
                .orElse(null);
    }

    /** The subscriber's GPSIs with its phone number (its first MSISDN GPSI) replaced; any others are kept. */
    static List<String> replacePhoneNumber(Document amData, String gpsi) {
        List<String> gpsis = new ArrayList<>(gpsis(amData));
        int first = -1;
        for (int i = 0; i < gpsis.size(); i++) {
            if (gpsis.get(i).startsWith(SubscriberIds.MSISDN_PREFIX)) {
                first = i;
                break;
            }
        }
        if (first < 0) {
            gpsis.add(0, gpsi);
        } else {
            gpsis.set(first, gpsi);
        }
        // The new number may have been one of the others
        List<String> unique = new ArrayList<>();
        gpsis.stream().filter(g -> !unique.contains(g)).forEach(unique::add);
        return unique;
    }

    private static List<String> gpsis(Document amData) {
        List<?> gpsis = amData.get("gpsis", List.class);
        return gpsis == null ? List.of()
                : gpsis.stream().filter(String.class::isInstance).map(String.class::cast).toList();
    }

    static List<Document> documents(Document parent, String field) {
        Object value = parent.get(field);
        if (!(value instanceof List<?> list)) {
            return List.of();
        }
        return list.stream().filter(Document.class::isInstance).map(Document.class::cast).toList();
    }

    private static String nested(Document parent, String field, String child) {
        Document document = parent.get(field, Document.class);
        return document == null ? null : document.getString(child);
    }
}
