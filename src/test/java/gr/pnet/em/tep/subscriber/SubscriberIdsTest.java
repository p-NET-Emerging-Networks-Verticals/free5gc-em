package gr.pnet.em.tep.subscriber;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.bson.Document;
import org.bson.types.ObjectId;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import gr.pnet.em.error.InvalidRequestException;

class SubscriberIdsTest {

    @Test
    void theIdIsTheHexOfTheAmDataObjectId() {
        ObjectId id = new ObjectId("6731f0c2a4b5c6d7e8f90123");

        assertThat(SubscriberIds.id(id)).isEqualTo("6731f0c2a4b5c6d7e8f90123");
        assertThat(SubscriberIds.byId("6731f0c2a4b5c6d7e8f90123").getCriteriaObject())
                .isEqualTo(new Document("_id", id));
    }

    @ParameterizedTest
    @ValueSource(strings = { "abc", "imsi-208930000000001", "6731f0c2a4b5c6d7e8f9012", "+306900000001" })
    void anythingButAnObjectIdIsAnInvalidId(String id) {
        assertThatThrownBy(() -> SubscriberIds.byId(id))
                .isInstanceOf(InvalidRequestException.class)
                .hasMessageContaining("24 hex digits");
    }

    @Test
    void aMissingIdIsInvalid() {
        assertThatThrownBy(() -> SubscriberIds.byId(null)).isInstanceOf(InvalidRequestException.class);
    }

    @ParameterizedTest
    @ValueSource(strings = { "+306900000001", "306900000001" })
    void aPhoneNumberIsAnMsisdnGpsiOfItsDigits(String phoneNumber) {
        assertThat(SubscriberIds.gpsi(phoneNumber)).isEqualTo("msisdn-306900000001");
        assertThat(SubscriberIds.byPhoneNumber(phoneNumber).getCriteriaObject())
                .isEqualTo(new Document("gpsis", "msisdn-306900000001"));
    }

    @ParameterizedTest
    @ValueSource(strings = { "", "abc", "+", "++306900000001", "3069000000011234", "+30 690 000 0001" })
    void anInvalidPhoneNumberNamesItsField(String phoneNumber) {
        assertThatThrownBy(() -> SubscriberIds.gpsi(phoneNumber))
                .isInstanceOfSatisfying(InvalidRequestException.class,
                        e -> assertThat(e.getParam()).isEqualTo("/phoneNumber"));
    }

    @Test
    void readsThePhoneNumberOfAnMsisdnGpsiOnly() {
        assertThat(SubscriberIds.phoneNumber("msisdn-306900000001")).isEqualTo("306900000001");
        assertThat(SubscriberIds.phoneNumber("extid-user@example.com")).isNull();
        assertThat(SubscriberIds.phoneNumber(null)).isNull();
    }
}
