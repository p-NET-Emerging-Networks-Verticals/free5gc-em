package gr.pnet.em.tep.subscriber;

import static gr.pnet.em.tep.subscriber.Free5gcSubscriberMapper.AM_DATA;
import static gr.pnet.em.tep.subscriber.Free5gcSubscriberMapper.AM_POLICY;
import static gr.pnet.em.tep.subscriber.Free5gcSubscriberMapper.AUTHENTICATION;
import static gr.pnet.em.tep.subscriber.Free5gcSubscriberMapper.CHARGING;
import static gr.pnet.em.tep.subscriber.Free5gcSubscriberMapper.FLOW_RULE;
import static gr.pnet.em.tep.subscriber.Free5gcSubscriberMapper.IDENTITY;
import static gr.pnet.em.tep.subscriber.Free5gcSubscriberMapper.QOS_FLOW;
import static gr.pnet.em.tep.subscriber.Free5gcSubscriberMapper.SERVING_PLMN_ID;
import static gr.pnet.em.tep.subscriber.Free5gcSubscriberMapper.SMF_SELECTION;
import static gr.pnet.em.tep.subscriber.Free5gcSubscriberMapper.SM_DATA;
import static gr.pnet.em.tep.subscriber.Free5gcSubscriberMapper.SM_POLICY;
import static gr.pnet.em.tep.subscriber.Free5gcSubscriberMapper.UE_ID;
import static gr.pnet.em.tep.subscriber.Free5gcSubscriberMapper.WEB_AUTHENTICATION;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;

import org.bson.Document;
import org.bson.conversions.Bson;
import org.springframework.data.mongodb.core.MongoOperations;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.stereotype.Service;

import com.mongodb.client.MongoCollection;
import com.mongodb.client.model.Filters;
import com.mongodb.client.model.ReplaceOptions;
import com.mongodb.client.model.Sorts;
import com.mongodb.client.model.Updates;

import gr.pnet.em.error.ResourceConflictException;
import gr.pnet.em.error.ResourceNotFoundException;
import gr.pnet.em.generated.tep.model.TepSubscriber;
import gr.pnet.em.generated.tep.model.TepSubscriberRef;
import gr.pnet.em.nrf.Free5gcProperties;
import gr.pnet.em.support.Paging;
import gr.pnet.em.support.Slice;

/**
 * Subscribers, straight from the free5GC database, in the collections its webconsole writes; the webconsole shows
 * them, and changes made there show here. A subscriber is listed by its access and mobility data (amData), whose
 * {@code _id} is its TEP id.
 * <p>
 * A subscriber spans a dozen documents, and free5GC's MongoDB is usually a standalone server, without transactions. So
 * the writes are ordered for a retry to repair an interrupted one: the amData last on a create (an interrupted create
 * isn't listed, and creating it again completes it), and first found, last changed on an update and a delete (the
 * same request again finishes the job).
 */
@Service
public class SubscriberService {

    /** The collections with the subscriber's servingPlmnId, besides its ueId. */
    private static final Set<String> BY_PLMN = Set.of(AM_DATA, SM_DATA, SMF_SELECTION, FLOW_RULE, QOS_FLOW, CHARGING);
    /** Every collection but the amData, in the order they are written. */
    private static final List<String> DATA = List.of(WEB_AUTHENTICATION, AUTHENTICATION, SM_DATA, SMF_SELECTION,
            AM_POLICY, SM_POLICY, FLOW_RULE, QOS_FLOW, CHARGING, IDENTITY);
    private static final ReplaceOptions UPSERT = new ReplaceOptions().upsert(true);

    private final MongoOperations mongo;
    private final String defaultServingPlmnId;

    public SubscriberService(MongoOperations mongo, Free5gcProperties properties) {
        this.mongo = mongo;
        this.defaultServingPlmnId = properties.servingPlmnId();
    }

    public Slice<TepSubscriberRef> list(int limit, int offset) {
        Query query = new Query();
        query.fields().include(UE_ID, "gpsis");
        return Paging.page(mongo, query, Document.class, AM_DATA, limit, offset)
                .map(Free5gcSubscriberMapper::toRef);
    }

    /** The amData of the subscriber with this TEP id, as stored. */
    public Document find(String id) {
        Document amData = mongo.findOne(new Query(SubscriberIds.byId(id)), Document.class, AM_DATA);
        if (amData == null) {
            throw new ResourceNotFoundException("Subscriber " + id + " not found");
        }
        return amData;
    }

    /** The amData of the subscriber with this phone number (from a request body), as stored. */
    public Document findByPhoneNumber(String phoneNumber) {
        Document amData = mongo.findOne(new Query(SubscriberIds.byPhoneNumber(phoneNumber)), Document.class,
                AM_DATA);
        if (amData == null) {
            throw new ResourceNotFoundException("No subscriber has phone number " + phoneNumber);
        }
        return amData;
    }

    /** The SUPI of the subscriber with this phone number: its ueId, imsi-<IMSI>. */
    public String supi(String phoneNumber) {
        return findByPhoneNumber(phoneNumber).getString(UE_ID);
    }

    public TepSubscriber get(String id) {
        return read(find(id));
    }

    public TepSubscriber getByPhoneNumber(String phoneNumber) {
        return read(findByPhoneNumber(phoneNumber));
    }

    private TepSubscriber read(Document amData) {
        String ueId = amData.getString(UE_ID);
        Bson slices = amData.getString(SERVING_PLMN_ID) == null ? Filters.eq(UE_ID, ueId)
                : Filters.and(Filters.eq(UE_ID, ueId), Filters.eq(SERVING_PLMN_ID, amData.getString(SERVING_PLMN_ID)));
        return Free5gcSubscriberMapper.toTep(amData,
                collection(WEB_AUTHENTICATION).find(Filters.eq(UE_ID, ueId)).first(),
                collection(AUTHENTICATION).find(Filters.eq(UE_ID, ueId)).first(),
                collection(SM_DATA).find(slices).sort(Sorts.ascending("_id")).into(new ArrayList<>()));
    }

    /** Creates the subscriber, with free5GC's defaults for what TEP doesn't set, and answers its TEP id. */
    public String create(TepSubscriber subscriber) {
        String ueId = Free5gcSubscriberMapper.ueId(subscriber);
        String gpsi = SubscriberIds.gpsi(subscriber.getPhoneNumber());
        Free5gcSubscriberMapper.requireValidCredentials(subscriber);
        String plmn = Free5gcSubscriberMapper.servingPlmnId(subscriber, defaultServingPlmnId);
        Map<Snssai, List<String>> slices = Free5gcSubscriberMapper.slices(subscriber.getDataNetworks());
        requireUnique(subscriber, ueId, gpsi, null);

        // What an earlier, interrupted create left is replaced
        replace(WEB_AUTHENTICATION, ueId, Free5gcSubscriberMapper.webAuthenticationSubscription(ueId, subscriber));
        replace(AUTHENTICATION, ueId, Free5gcSubscriberMapper.authenticationSubscription(ueId, subscriber));
        collection(SM_DATA).deleteMany(Filters.eq(UE_ID, ueId));
        slices.forEach((slice, dnns) -> collection(SM_DATA).insertOne(Free5gcSubscriberMapper.smData(ueId, plmn,
                slice, Free5gcSubscriberMapper.dnnConfigurations(null, dnns))));
        replace(SMF_SELECTION, ueId, Free5gcSubscriberMapper.smfSelection(ueId, plmn,
                Free5gcSubscriberMapper.subscribedSnssaiInfos(null, slices)));
        replace(AM_POLICY, ueId, Free5gcSubscriberMapper.amPolicy(ueId));
        replace(SM_POLICY, ueId, Free5gcSubscriberMapper.smPolicy(ueId,
                Free5gcSubscriberMapper.smPolicySnssaiData(null, slices)));
        collection(FLOW_RULE).deleteMany(Filters.eq(UE_ID, ueId));
        collection(QOS_FLOW).deleteMany(Filters.eq(UE_ID, ueId));
        collection(CHARGING).deleteMany(Filters.eq(UE_ID, ueId));
        slices.keySet().forEach(slice -> collection(CHARGING)
                .insertOne(Free5gcSubscriberMapper.chargingData(ueId, plmn, slice)));
        replace(IDENTITY, ueId, Free5gcSubscriberMapper.identityData(ueId, gpsi));
        Document amData = Free5gcSubscriberMapper.amData(ueId, plmn, gpsi, slices);
        collection(AM_DATA).insertOne(amData);
        return SubscriberIds.id(amData.get("_id"));
    }

    /**
     * Sets only what TEP owns: the IMSI, the phone number, the credentials, the serving PLMN and the data networks.
     * Everything else stays as it is, among it the configuration of every DNN that stays and its flow rules, QoS
     * flows and charging data. A new IMSI (a SIM swap) or serving PLMN moves all the subscriber's documents to it in
     * place, so the subscriber keeps its amData, and so its TEP id.
     */
    public void update(String id, TepSubscriber subscriber) {
        Document amData = find(id);
        String oldUeId = amData.getString(UE_ID);
        String ueId = Free5gcSubscriberMapper.ueId(subscriber);
        String gpsi = SubscriberIds.gpsi(subscriber.getPhoneNumber());
        Free5gcSubscriberMapper.requireValidCredentials(subscriber);
        String oldPlmn = amData.getString(SERVING_PLMN_ID);
        String plmn = Free5gcSubscriberMapper.servingPlmnId(subscriber,
                oldPlmn == null ? defaultServingPlmnId : oldPlmn);
        Map<Snssai, List<String>> slices = Free5gcSubscriberMapper.slices(subscriber.getDataNetworks());
        requireUnique(subscriber, ueId, gpsi, amData);

        if (!ueId.equals(oldUeId) || !plmn.equals(oldPlmn)) {
            for (String collection : DATA) {
                Bson move = BY_PLMN.contains(collection)
                        ? Updates.combine(Updates.set(UE_ID, ueId), Updates.set(SERVING_PLMN_ID, plmn))
                        : Updates.set(UE_ID, ueId);
                collection(collection).updateMany(Filters.eq(UE_ID, oldUeId), move);
            }
        }
        updateCredentials(ueId, subscriber);
        replace(IDENTITY, ueId, Free5gcSubscriberMapper.identityData(ueId, gpsi));
        updateSlices(ueId, plmn, slices);
        collection(AM_DATA).updateOne(Filters.eq("_id", amData.get("_id")), Updates.combine(
                Updates.set(UE_ID, ueId),
                Updates.set(SERVING_PLMN_ID, plmn),
                Updates.set("gpsis", Free5gcSubscriberMapper.replacePhoneNumber(amData, gpsi)),
                Updates.set("nssai", Free5gcSubscriberMapper.nssai(amData.get("nssai", Document.class),
                        List.copyOf(slices.keySet())))));
    }

    // The credentials in both the webconsole's copy and the UDR's
    private void updateCredentials(String ueId, TepSubscriber subscriber) {
        if (collection(WEB_AUTHENTICATION).updateOne(Filters.eq(UE_ID, ueId), Updates.combine(
                Updates.set("permanentKey.permanentKeyValue", subscriber.getPermanentKeyValue()),
                Updates.set("authenticationManagementField", subscriber.getAuthenticationManagementField()),
                Updates.set("opc.opcValue", subscriber.getOpcValue()))).getMatchedCount() == 0) {
            replace(WEB_AUTHENTICATION, ueId,
                    Free5gcSubscriberMapper.webAuthenticationSubscription(ueId, subscriber));
        }
        if (collection(AUTHENTICATION).updateOne(Filters.eq(UE_ID, ueId), Updates.combine(
                Updates.set("encPermanentKey", subscriber.getPermanentKeyValue()),
                Updates.set("authenticationManagementField", subscriber.getAuthenticationManagementField()),
                Updates.set("encOpcKey", subscriber.getOpcValue()))).getMatchedCount() == 0) {
            replace(AUTHENTICATION, ueId, Free5gcSubscriberMapper.authenticationSubscription(ueId, subscriber));
        }
    }

    /**
     * Merges the data networks into every collection that has them: a slice or DNN that stays keeps what it has, a new
     * one gets the defaults, and one that went is dropped, with its flow rules, QoS flows and charging data.
     */
    private void updateSlices(String ueId, String plmn, Map<Snssai, List<String>> slices) {
        MongoCollection<Document> smData = collection(SM_DATA);
        List<Snssai> kept = new ArrayList<>();
        for (Document data : smData.find(Filters.eq(UE_ID, ueId)).into(new ArrayList<>())) {
            Snssai slice = Snssai.of(data.get("singleNssai", Document.class));
            if (slice == null || !slices.containsKey(slice) || kept.contains(slice)) {
                smData.deleteOne(Filters.eq("_id", data.get("_id")));
                continue;
            }
            kept.add(slice);
            smData.updateOne(Filters.eq("_id", data.get("_id")), Updates.set("dnnConfigurations",
                    Free5gcSubscriberMapper.dnnConfigurations(data.get("dnnConfigurations", Document.class),
                            slices.get(slice))));
        }
        slices.forEach((slice, dnns) -> {
            if (!kept.contains(slice)) {
                smData.insertOne(Free5gcSubscriberMapper.smData(ueId, plmn, slice,
                        Free5gcSubscriberMapper.dnnConfigurations(null, dnns)));
            }
        });

        Document smfSelection = collection(SMF_SELECTION).find(Filters.eq(UE_ID, ueId)).first();
        Document infos = Free5gcSubscriberMapper.subscribedSnssaiInfos(
                smfSelection == null ? null : smfSelection.get("subscribedSnssaiInfos", Document.class), slices);
        if (smfSelection == null) {
            replace(SMF_SELECTION, ueId, Free5gcSubscriberMapper.smfSelection(ueId, plmn, infos));
        } else {
            collection(SMF_SELECTION).updateOne(Filters.eq("_id", smfSelection.get("_id")),
                    Updates.set("subscribedSnssaiInfos", infos));
        }

        if (collection(AM_POLICY).countDocuments(Filters.eq(UE_ID, ueId)) == 0) {
            replace(AM_POLICY, ueId, Free5gcSubscriberMapper.amPolicy(ueId));
        }
        Document smPolicy = collection(SM_POLICY).find(Filters.eq(UE_ID, ueId)).first();
        Document policies = Free5gcSubscriberMapper.smPolicySnssaiData(
                smPolicy == null ? null : smPolicy.get("smPolicySnssaiData", Document.class), slices);
        if (smPolicy == null) {
            replace(SM_POLICY, ueId, Free5gcSubscriberMapper.smPolicy(ueId, policies));
        } else {
            collection(SM_POLICY).updateOne(Filters.eq("_id", smPolicy.get("_id")),
                    Updates.set("smPolicySnssaiData", policies));
        }

        // Flow rules, QoS flows and flow-level charging belong to a DNN of a slice; slice-level charging to a slice
        for (String collection : List.of(FLOW_RULE, QOS_FLOW, CHARGING)) {
            for (Document data : collection(collection).find(Filters.eq(UE_ID, ueId)).into(new ArrayList<>())) {
                if (!belongs(data, slices)) {
                    collection(collection).deleteOne(Filters.eq("_id", data.get("_id")));
                }
            }
        }
        List<Document> charging = collection(CHARGING).find(Filters.eq(UE_ID, ueId)).into(new ArrayList<>());
        for (Snssai slice : slices.keySet()) {
            boolean charged = charging.stream().anyMatch(data -> slice.isKey(data.getString("snssai"))
                    && isBlank(data.getString("dnn")) && isBlank(data.getString("filter")));
            if (!charged) {
                collection(CHARGING).insertOne(Free5gcSubscriberMapper.chargingData(ueId, plmn, slice));
            }
        }
    }

    // Whether a flow rule, QoS flow or charging data is for one of the slices, and for one of its DNNs if it names one
    private static boolean belongs(Document data, Map<Snssai, List<String>> slices) {
        String dnn = data.getString("dnn");
        return slices.entrySet().stream().anyMatch(slice -> slice.getKey().isKey(data.getString("snssai"))
                && (isBlank(dnn) || slice.getValue().contains(dnn)));
    }

    /** Removes every document of the subscriber, its amData last. */
    public void delete(String id) {
        Document amData = find(id);
        String ueId = amData.getString(UE_ID);
        for (String collection : DATA) {
            collection(collection).deleteMany(Filters.eq(UE_ID, ueId));
        }
        collection(AM_DATA).deleteOne(Filters.eq("_id", amData.get("_id")));
    }

    /**
     * No other subscriber may have the IMSI or the phone number: none whose amData has the ueId or the GPSI, and no
     * other ueId with the GPSI in the identity data, which the webconsole checks a phone number's uniqueness by.
     */
    private void requireUnique(TepSubscriber subscriber, String ueId, String gpsi, Document self) {
        Bson others = self == null ? Filters.empty() : Filters.ne("_id", self.get("_id"));
        boolean clash = collection(AM_DATA).countDocuments(Filters.and(others,
                Filters.or(Filters.eq(UE_ID, ueId), Filters.eq("gpsis", gpsi)))) > 0;
        if (!clash) {
            List<String> mine = self == null ? List.of(ueId) : List.of(ueId, self.getString(UE_ID));
            clash = collection(IDENTITY).countDocuments(Filters.and(Filters.eq("gpsi", gpsi),
                    Filters.nin(UE_ID, mine))) > 0;
        }
        if (clash) {
            throw new ResourceConflictException((self == null ? "A" : "Another") + " subscriber already has phone "
                    + "number " + subscriber.getPhoneNumber() + " or IMSI " + subscriber.getImsi());
        }
    }

    private void replace(String collection, String ueId, Document document) {
        collection(collection).replaceOne(Filters.eq(UE_ID, ueId), document, UPSERT);
    }

    private MongoCollection<Document> collection(String name) {
        return mongo.getCollection(name);
    }

    private static boolean isBlank(String value) {
        return value == null || value.isBlank();
    }
}
