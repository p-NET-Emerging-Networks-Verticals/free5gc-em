package gr.pnet.em.tep.cell;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.time.OffsetDateTime;
import java.util.Optional;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.data.mongodb.core.MongoOperations;

import gr.pnet.em.error.NotImplementedException;
import gr.pnet.em.error.ResourceNotFoundException;
import gr.pnet.em.error.UpstreamException;
import gr.pnet.em.generated.tep.model.TepGeoPoint;
import gr.pnet.em.generated.tep.model.TepSubscriberLocation;
import gr.pnet.em.nrf.AccessTokenRefusedException;
import gr.pnet.em.tep.cell.AmfLocationClient.Ncgi;
import gr.pnet.em.tep.cell.AmfLocationClient.NrLocation;
import gr.pnet.em.tep.cell.AmfLocationClient.PlmnId;
import gr.pnet.em.tep.cell.AmfLocationClient.ProvideLocInfo;
import gr.pnet.em.tep.cell.AmfLocationClient.UserLocation;
import gr.pnet.em.tep.subscriber.SubscriberService;

/** Where a subscriber is, from the AMF's Namf_Location; the cells themselves are covered by TepResourcesIT. */
class CellServiceTest {

    private static final String PHONE = "+306900000001";
    private static final String SUPI = "imsi-208930000000001";

    private final MongoOperations mongo = mock(MongoOperations.class);
    private final SubscriberService subscribers = mock(SubscriberService.class);
    private final AmfLocationClient amf = mock(AmfLocationClient.class);
    private CellService cells;

    @BeforeEach
    void setUp() {
        when(mongo.getCollectionName(CellDocument.class)).thenReturn("cells");
        when(subscribers.supi(PHONE)).thenReturn(SUPI);
        cells = new CellService(mongo, subscribers, amf);
    }

    private static Optional<ProvideLocInfo> located(String nrCellId, String timestamp) {
        return Optional.of(new ProvideLocInfo(new UserLocation(
                new NrLocation(new Ncgi(new PlmnId("208", "93"), nrCellId), timestamp))));
    }

    @Test
    void answersTheCellTheAmfHasWithItsCoverageArea() {
        when(amf.provideLocInfo(SUPI)).thenReturn(located("000000010", "2026-12-01T10:15:30.123456789+02:00"));
        when(mongo.findById("20893-000000010", CellDocument.class)).thenReturn(new CellDocument("20893-000000010",
                "cell", new CellDocument.Plmn("208", "93"), "000000010", new CellDocument.Point(38.2, 21.7), 300.0));

        TepSubscriberLocation location = cells.locate(PHONE);

        assertThat(location).isEqualTo(new TepSubscriberLocation("20893-000000010")
                .center(new TepGeoPoint(38.2, 21.7)).radius(300.0)
                .lastUpdated(OffsetDateTime.parse("2026-12-01T10:15:30.123456789+02:00")));
    }

    @Test
    void anUnknownCellHasOnlyItsIdAndTheIdIsLowercase() {
        when(amf.provideLocInfo(SUPI)).thenReturn(located("00000ABCD", "not a time"));

        TepSubscriberLocation location = cells.locate(PHONE);

        assertThat(location).isEqualTo(new TepSubscriberLocation("20893-00000abcd"));
    }

    @Test
    void aUeTheAmfHasNoNrLocationForHasNoLocation() {
        when(amf.provideLocInfo(SUPI)).thenReturn(Optional.empty());
        assertThatThrownBy(() -> cells.locate(PHONE)).isInstanceOf(ResourceNotFoundException.class)
                .hasMessage("Subscriber " + PHONE + " isn't registered in an NR cell, so it has no location");

        when(amf.provideLocInfo(SUPI)).thenReturn(Optional.of(new ProvideLocInfo(new UserLocation(null))));
        assertThatThrownBy(() -> cells.locate(PHONE)).isInstanceOf(ResourceNotFoundException.class);

        when(amf.provideLocInfo(SUPI)).thenReturn(located("", null));
        assertThatThrownBy(() -> cells.locate(PHONE)).isInstanceOf(ResourceNotFoundException.class);
    }

    @Test
    void anInvalidCellIdentityIsAnUpstreamFailure() {
        when(amf.provideLocInfo(SUPI)).thenReturn(located("1000000000", null));

        assertThatThrownBy(() -> cells.locate(PHONE)).isInstanceOf(UpstreamException.class)
                .hasMessageContaining("'1000000000'");
    }

    @Test
    void anAmfThatAllowsAnAfNoLocationIsNotImplemented() {
        when(amf.provideLocInfo(SUPI)).thenThrow(new AccessTokenRefusedException("namf-loc", "invalid_scope"));

        assertThatThrownBy(() -> cells.locate(PHONE)).isInstanceOf(NotImplementedException.class)
                .hasMessageContaining("GMLC or UDM").hasMessageContaining("oauth set to false");
    }

    @Test
    void anyOtherRefusalIsAnUpstreamFailure() {
        when(amf.provideLocInfo(SUPI)).thenThrow(new AccessTokenRefusedException("namf-loc", "invalid_client"));

        assertThatThrownBy(() -> cells.locate(PHONE)).isInstanceOf(AccessTokenRefusedException.class);
    }
}
