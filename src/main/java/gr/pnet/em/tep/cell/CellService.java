package gr.pnet.em.tep.cell;

import java.time.OffsetDateTime;
import java.time.format.DateTimeParseException;

import org.springframework.data.mongodb.core.MongoOperations;
import org.springframework.stereotype.Service;

import gr.pnet.em.error.InvalidRequestException;
import gr.pnet.em.error.NotImplementedException;
import gr.pnet.em.error.ResourceNotFoundException;
import gr.pnet.em.error.UpstreamException;
import gr.pnet.em.generated.tep.model.TepCell;
import gr.pnet.em.generated.tep.model.TepSubscriberLocation;
import gr.pnet.em.nrf.AccessTokenRefusedException;
import gr.pnet.em.support.MongoStore;
import gr.pnet.em.support.Slice;
import gr.pnet.em.tep.subscriber.SubscriberService;

/** Cells, and the cell a subscriber is in. */
@Service
public class CellService {

    static final String LOCATION_NOT_ALLOWED = "Location isn't available on this free5GC deployment: its AMF lets "
            + "only a GMLC or UDM use Namf_Location (free5GC after v4.3.0), and with OAuth2 on, its NRF gives this "
            + "element manager, an AF, no token for it. It works with the NRF's oauth set to false, or on v4.3.0";

    private final MongoOperations mongo;
    private final MongoStore<CellDocument> store;
    private final SubscriberService subscribers;
    private final AmfLocationClient amf;

    public CellService(MongoOperations mongo, SubscriberService subscribers, AmfLocationClient amf) {
        this.mongo = mongo;
        this.store = new MongoStore<>(mongo, CellDocument.class, "Cell");
        this.subscribers = subscribers;
        this.amf = amf;
    }

    public Slice<TepCell> list(int limit, int offset) {
        return store.page(limit, offset).map(CellDocument::toTep);
    }

    public TepCell get(String id) {
        return store.get(id).toTep();
    }

    /** Stores the cell under the id its plmn and nci give, and returns that id. */
    public String create(TepCell cell) {
        CellDocument document = CellDocument.from(cell);
        store.insert(document.id(), document);
        return document.id();
    }

    public void update(String id, TepCell cell) {
        CellDocument document = CellDocument.from(cell);
        if (!id.equals(document.id())) {
            throw new InvalidRequestException(
                    "The plmn and nci give the cell id " + document.id() + ", not the path id " + id);
        }
        store.replace(id, document);
    }

    public void delete(String id) {
        store.delete(id);
    }

    /**
     * Where the UE of the subscriber with this phone number last reported from: the NR cell the AMF has for it
     * (Namf_Location), with that cell's coverage area if TEP has the cell. A UE the AMF has no NR location for has
     * no answer (404).
     */
    public TepSubscriberLocation locate(String phoneNumber) {
        String supi = subscribers.supi(phoneNumber);
        AmfLocationClient.ProvideLocInfo info;
        try {
            info = amf.provideLocInfo(supi).orElse(null);
        } catch (AccessTokenRefusedException e) {
            if ("invalid_scope".equals(e.getError())) {
                throw new NotImplementedException(LOCATION_NOT_ALLOWED);
            }
            throw e;
        }
        AmfLocationClient.NrLocation nr = info == null || info.location() == null ? null
                : info.location().nrLocation();
        AmfLocationClient.Ncgi ncgi = nr == null ? null : nr.ncgi();
        if (ncgi == null || ncgi.plmnId() == null || ncgi.nrCellId() == null || ncgi.nrCellId().isEmpty()) {
            throw new ResourceNotFoundException(
                    "Subscriber " + phoneNumber + " isn't registered in an NR cell, so it has no location");
        }
        String id = CellDocument.id(ncgi.plmnId().mcc() + ncgi.plmnId().mnc(), nci(ncgi.nrCellId()));
        TepSubscriberLocation answer = new TepSubscriberLocation(id).lastUpdated(time(nr.ueLocationTimestamp()));
        CellDocument cell = mongo.findById(id, CellDocument.class);
        if (cell != null && cell.center() != null) {
            answer.center(cell.center().toTep()).radius(cell.radius());
        }
        return answer;
    }

    // The NR cell identity is 36 bits, in nine hex digits
    private static long nci(String nrCellId) {
        try {
            long nci = Long.parseLong(nrCellId, 16);
            if (nci >= 0 && nci < (1L << 36)) {
                return nci;
            }
        } catch (NumberFormatException e) {
            // reported below
        }
        throw new UpstreamException("The free5GC AMF reported an invalid NR cell identity '" + nrCellId + "'");
    }

    private static OffsetDateTime time(String timestamp) {
        if (timestamp == null || timestamp.isEmpty()) {
            return null;
        }
        try {
            return OffsetDateTime.parse(timestamp);
        } catch (DateTimeParseException e) {
            return null;
        }
    }
}
