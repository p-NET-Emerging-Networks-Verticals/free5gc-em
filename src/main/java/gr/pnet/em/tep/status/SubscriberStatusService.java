package gr.pnet.em.tep.status;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import org.springframework.stereotype.Service;

import gr.pnet.em.generated.tep.model.TepSubscriberStatus;
import gr.pnet.em.tep.subscriber.SubscriberService;

/** Real-time status: the subscriber's UE as the AMF and SMF currently see it, by its SUPI. */
@Service
public class SubscriberStatusService {

    private final SubscriberService subscribers;
    private final Free5gcOamClient oam;
    private final Set<String> homePlmns;

    public SubscriberStatusService(SubscriberService subscribers, Free5gcOamClient oam, HomePlmnProperties homePlmns) {
        this.subscribers = subscribers;
        this.oam = oam;
        this.homePlmns = homePlmns.plmns();
    }

    /** The status of the subscriber with this phone number. */
    public TepSubscriberStatus status(String phoneNumber) {
        AmfUeContext context = oam.ueContext(subscribers.supi(phoneNumber)).orElse(null);
        Map<String, SmfPduSessionInfo> sessions = new LinkedHashMap<>();
        List<AmfUeContext.PduSession> pduSessions = context == null || context.pduSessions() == null ? List.of()
                : context.pduSessions();
        for (AmfUeContext.PduSession pdu : pduSessions) {
            if (pdu.smContextRef() != null && !pdu.smContextRef().isEmpty()) {
                oam.pduSession(pdu.smContextRef()).ifPresent(session -> sessions.put(pdu.smContextRef(), session));
            }
        }
        return SubscriberStatusMapper.toTep(context, sessions, homePlmns);
    }
}
