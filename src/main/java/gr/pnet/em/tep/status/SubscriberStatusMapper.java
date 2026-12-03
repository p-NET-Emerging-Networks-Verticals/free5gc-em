package gr.pnet.em.tep.status;

import java.util.List;
import java.util.Map;
import java.util.Set;

import gr.pnet.em.generated.tep.model.TepSubscriberStatus;
import gr.pnet.em.generated.tep.model.TepSubscriberStatus.ConnectionStateEnum;
import gr.pnet.em.generated.tep.model.TepSubscriberStatusPduSession;
import gr.pnet.em.support.SliceDifferentiators;

/**
 * Combines a UE's AMF context (registration, tracking area, PDU sessions) and the SMF's view of each PDU session (its
 * address) into a TEP subscriber status. The free5GC SMF doesn't report a session's QoS flows, so there are none.
 */
final class SubscriberStatusMapper {

    private SubscriberStatusMapper() {
    }

    /**
     * Without an AMF context the UE is deregistered. The UE is roaming when its tracking area's PLMN isn't one of the
     * home PLMNs; without either, that can't be told.
     *
     * @param sessions the SMF's PDU sessions by smContextRef; a session the SMF doesn't have is reported as the AMF
     *                 has it
     */
    static TepSubscriberStatus toTep(AmfUeContext context, Map<String, SmfPduSessionInfo> sessions,
            Set<String> homePlmns) {
        if (context == null) {
            return new TepSubscriberStatus(ConnectionStateEnum.DEREGISTERED);
        }
        TepSubscriberStatus status = new TepSubscriberStatus("CONNECTED".equalsIgnoreCase(context.cmState())
                ? ConnectionStateEnum.CONNECTED : ConnectionStateEnum.IDLE);
        if (isPresent(context.mcc()) && isPresent(context.mnc())) {
            status.setMcc(context.mcc());
            status.setMnc(context.mnc());
            if (!homePlmns.isEmpty()) {
                status.setRoaming(!homePlmns.contains(context.mcc() + context.mnc()));
            }
        }
        List<AmfUeContext.PduSession> pduSessions = context.pduSessions();
        if (pduSessions != null && !pduSessions.isEmpty()) {
            status.setPduSessions(pduSessions.stream()
                    .map(pdu -> toTep(pdu, pdu.smContextRef() == null ? null : sessions.get(pdu.smContextRef())))
                    .toList());
        }
        return status;
    }

    private static TepSubscriberStatusPduSession toTep(AmfUeContext.PduSession pdu, SmfPduSessionInfo session) {
        String dnn = session != null && isPresent(session.dnn()) ? session.dnn() : pdu.dnn();
        // The slice as one function reports it: its SD belongs with its SST
        boolean smfSlice = session != null && isPresent(session.sst());
        String sst = smfSlice ? session.sst() : pdu.sst();
        String sd = smfSlice ? session.sd() : pdu.sd();
        return new TepSubscriberStatusPduSession()
                .pduSessionId(present(pdu.pduSessionId()))
                .dnn(present(dnn))
                .sst(present(sst))
                // No SD, whether left out or ffffff
                .sd(SliceDifferentiators.present(sd))
                .pduAddress(session == null ? null : present(session.pduAddress()));
    }

    private static boolean isPresent(String value) {
        return value != null && !value.isEmpty();
    }

    // free5GC's OAM structs have no omitempty: an unset field is an empty string
    private static String present(String value) {
        return isPresent(value) ? value : null;
    }
}
