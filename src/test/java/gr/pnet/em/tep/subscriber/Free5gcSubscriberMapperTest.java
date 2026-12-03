package gr.pnet.em.tep.subscriber;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.List;
import java.util.Map;

import org.bson.Document;
import org.bson.types.ObjectId;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import gr.pnet.em.error.InvalidRequestException;
import gr.pnet.em.generated.tep.model.TepSubscriber;
import gr.pnet.em.generated.tep.model.TepSubscriberDataNetwork;

class Free5gcSubscriberMapperTest {

    private static final String UE_ID = "imsi-208930000000001";
    private static final String K = "8baf473f2f8fd09487cccbd7097c6862";
    private static final String OPC = "8e27b6af0e692e750f32667a3b14605d";
    private static final Snssai EMBB = new Snssai(1, "010203");
    private static final Snssai NO_SD = new Snssai(1, null);

    private static TepSubscriber subscriber(TepSubscriberDataNetwork... dataNetworks) {
        return new TepSubscriber("208930000000001", "+306900000001", "8000", K, OPC, List.of(dataNetworks));
    }

    private static TepSubscriberDataNetwork dataNetwork(String dnn, String sst, String sd) {
        return new TepSubscriberDataNetwork(dnn, sst).sd(sd);
    }

    // --- What a TEP subscriber gives

    @Test
    void theUeIdIsTheImsiAsASupi() {
        assertThat(Free5gcSubscriberMapper.ueId(subscriber())).isEqualTo(UE_ID);
    }

    @ParameterizedTest
    @ValueSource(strings = { "", "2089", "2089300000000011", "20893000000000a", "imsi-208930000000001" })
    void rejectsAnImsiThatIsNotDigits(String imsi) {
        TepSubscriber subscriber = subscriber().imsi(imsi);

        assertThatThrownBy(() -> Free5gcSubscriberMapper.ueId(subscriber))
                .isInstanceOfSatisfying(InvalidRequestException.class, e -> assertThat(e.getParam()).isEqualTo("/imsi"));
    }

    @Test
    void acceptsCredentialsTheUdmCanUse() {
        Free5gcSubscriberMapper.requireValidCredentials(subscriber());
    }

    @Test
    void rejectsCredentialsTheUdmCanNotUse() {
        assertThatThrownBy(() -> Free5gcSubscriberMapper.requireValidCredentials(subscriber().permanentKeyValue("K")))
                .isInstanceOfSatisfying(InvalidRequestException.class,
                        e -> assertThat(e.getParam()).isEqualTo("/permanentKeyValue"));
        assertThatThrownBy(() -> Free5gcSubscriberMapper.requireValidCredentials(subscriber().opcValue(K + "00")))
                .isInstanceOfSatisfying(InvalidRequestException.class,
                        e -> assertThat(e.getParam()).isEqualTo("/opcValue"));
        assertThatThrownBy(() -> Free5gcSubscriberMapper
                .requireValidCredentials(subscriber().authenticationManagementField("80001")))
                .isInstanceOfSatisfying(InvalidRequestException.class,
                        e -> assertThat(e.getParam()).isEqualTo("/authenticationManagementField"));
    }

    @Test
    void theServingPlmnIsTheExtensionsOrTheDefault() {
        assertThat(Free5gcSubscriberMapper.servingPlmnId(subscriber(), "20893")).isEqualTo("20893");
        assertThat(Free5gcSubscriberMapper.servingPlmnId(
                subscriber().extensions(Map.of("servingPlmnId", "001001")), "20893")).isEqualTo("001001");
        assertThat(Free5gcSubscriberMapper.servingPlmnId(subscriber().extensions(Map.of("other", 1)), "20893"))
                .isEqualTo("20893");
    }

    @ParameterizedTest
    @ValueSource(strings = { "2089", "2089300", "208-93" })
    void rejectsAServingPlmnThatIsNotAnMccAndMnc(String plmn) {
        TepSubscriber subscriber = subscriber().extensions(Map.of("servingPlmnId", plmn));

        assertThatThrownBy(() -> Free5gcSubscriberMapper.servingPlmnId(subscriber, "20893"))
                .isInstanceOfSatisfying(InvalidRequestException.class,
                        e -> assertThat(e.getParam()).isEqualTo("/extensions/servingPlmnId"));
    }

    @Test
    void groupsTheDataNetworksBySliceInTheirOrder() {
        Map<Snssai, List<String>> slices = Free5gcSubscriberMapper.slices(List.of(
                dataNetwork("internet", "1", "010203"), dataNetwork("ims", "1", null),
                dataNetwork("iot", "1", "010203"), dataNetwork("internet", "1", "010203")));

        assertThat(slices).containsExactly(Map.entry(EMBB, List.of("internet", "iot")),
                Map.entry(NO_SD, List.of("ims")));
    }

    @Test
    void anSdOfFfffffOrEmptyIsNoSdAndAnSdIsLowercase() {
        Map<Snssai, List<String>> slices = Free5gcSubscriberMapper.slices(List.of(
                dataNetwork("a", "1", "FFFFFF"), dataNetwork("b", "1", ""), dataNetwork("c", "2", "0A0B0C")));

        assertThat(slices.keySet()).containsExactly(NO_SD, new Snssai(2, "0a0b0c"));
    }

    @ParameterizedTest
    @ValueSource(strings = { "x", "-1", "256" })
    void rejectsAnSstOutOfRange(String sst) {
        assertThatThrownBy(() -> Free5gcSubscriberMapper.slices(List.of(dataNetwork("internet", sst, null))))
                .isInstanceOfSatisfying(InvalidRequestException.class,
                        e -> assertThat(e.getParam()).isEqualTo("/dataNetworks/0/sst"));
    }

    @ParameterizedTest
    @ValueSource(strings = { "1", "0102030", "01020g" })
    void rejectsAnSdThatIsNotSixHexDigits(String sd) {
        assertThatThrownBy(() -> Free5gcSubscriberMapper.slices(List.of(dataNetwork("internet", "1", sd))))
                .isInstanceOfSatisfying(InvalidRequestException.class,
                        e -> assertThat(e.getParam()).isEqualTo("/dataNetworks/0/sd"));
    }

    @Test
    void rejectsADataNetworkWithoutADnn() {
        assertThatThrownBy(() -> Free5gcSubscriberMapper.slices(List.of(dataNetwork(" ", "1", null))))
                .isInstanceOfSatisfying(InvalidRequestException.class,
                        e -> assertThat(e.getParam()).isEqualTo("/dataNetworks/0/dnn"));
    }

    // --- The documents of a new subscriber

    @Test
    void writesTheCredentialsAsTheWebconsoleAndTheUdrKeepThem() {
        Document web = Free5gcSubscriberMapper.webAuthenticationSubscription(UE_ID, subscriber());
        Document udr = Free5gcSubscriberMapper.authenticationSubscription(UE_ID, subscriber());

        assertThat(web).isEqualTo(Document.parse("""
                {"authenticationMethod":"5G_AKA",
                 "permanentKey":{"permanentKeyValue":"%s","encryptionKey":0,"encryptionAlgorithm":0},
                 "sequenceNumber":"000000000023","authenticationManagementField":"8000",
                 "milenage":{"op":{"opValue":"","encryptionKey":0,"encryptionAlgorithm":0}},
                 "opc":{"opcValue":"%s","encryptionKey":0,"encryptionAlgorithm":0},
                 "ueId":"imsi-208930000000001"}""".formatted(K, OPC)));
        assertThat(udr).isEqualTo(Document.parse("""
                {"authenticationMethod":"5G_AKA","encPermanentKey":"%s",
                 "sequenceNumber":{"sqnScheme":"GENERAL","sqn":"000000000023"},
                 "authenticationManagementField":"8000","encOpcKey":"%s","ueId":"imsi-208930000000001"}"""
                .formatted(K, OPC)));
    }

    @Test
    void writesTheAccessAndMobilityDataWithEverySliceADefaultOne() {
        Document amData = Free5gcSubscriberMapper.amData(UE_ID, "20893", "msisdn-306900000001",
                Map.of(EMBB, List.of("internet")));

        assertThat(amData.get("_id")).isInstanceOf(ObjectId.class);
        amData.remove("_id");
        assertThat(amData).isEqualTo(Document.parse("""
                {"gpsis":["msisdn-306900000001"],"subscribedUeAmbr":{"uplink":"1 Gbps","downlink":"2 Gbps"},
                 "nssai":{"defaultSingleNssais":[{"sst":1,"sd":"010203"}]},
                 "ueId":"imsi-208930000000001","servingPlmnId":"20893"}"""));
    }

    @Test
    void writesASessionManagementDocumentPerSliceWithTheDefaultDnnConfiguration() {
        Document smData = Free5gcSubscriberMapper.smData(UE_ID, "20893", NO_SD,
                Free5gcSubscriberMapper.dnnConfigurations(null, List.of("internet")));

        assertThat(smData).isEqualTo(Document.parse("""
                {"singleNssai":{"sst":1},
                 "dnnConfigurations":{"internet":{
                    "pduSessionTypes":{"defaultSessionType":"IPV4","allowedSessionTypes":["IPV4"]},
                    "sscModes":{"defaultSscMode":"SSC_MODE_1","allowedSscModes":["SSC_MODE_2","SSC_MODE_3"]},
                    "5gQosProfile":{"5qi":9,"arp":{"priorityLevel":8},"priorityLevel":8},
                    "sessionAmbr":{"uplink":"1000 Mbps","downlink":"1000 Mbps"}}},
                 "ueId":"imsi-208930000000001","servingPlmnId":"20893"}"""));
    }

    @Test
    void keysEachSliceAsTheFunctionReadingItDoes() {
        Map<Snssai, List<String>> slices = Map.of(new Snssai(12, "010203"), List.of("ims.example"));

        // SMF selection data as the webconsole writes it: decimal SST, two digits
        assertThat(Free5gcSubscriberMapper.subscribedSnssaiInfos(null, slices))
                .isEqualTo(Document.parse("{\"12010203\":{\"dnnInfos\":[{\"dnn\":\"ims.example\"}]}}"));
        // SM policy data as v4.3.0's UDR and PCF look it up: hex SST, with the DNN escaped
        assertThat(Free5gcSubscriberMapper.smPolicySnssaiData(null, slices)).isEqualTo(Document.parse("""
                {"0c010203":{"snssai":{"sst":12,"sd":"010203"},
                              "smPolicyDnnData":{"ims_example":{"dnn":"ims.example"}}}}"""));
        // SM data with the DNN escaped, as the UDR looks it up
        assertThat(Free5gcSubscriberMapper.dnnConfigurations(null, List.of("ims.example")).keySet())
                .containsExactly("ims_example");
        // Charging data as the PCF looks it up: hex SST
        assertThat(Free5gcSubscriberMapper.chargingData(UE_ID, "20893", new Snssai(12, "010203")))
                .isEqualTo(Document.parse("""
                        {"snssai":"0c010203","dnn":"","filter":"","chargingMethod":"Offline","quota":"0",
                         "unitCost":"1","ueId":"imsi-208930000000001","servingPlmnId":"20893"}"""));
    }

    @Test
    void writesThePolicyAndIdentityData() {
        assertThat(Free5gcSubscriberMapper.amPolicy(UE_ID))
                .isEqualTo(Document.parse("{\"subscCats\":[\"free5gc\"],\"ueId\":\"imsi-208930000000001\"}"));
        assertThat(Free5gcSubscriberMapper.identityData(UE_ID, "msisdn-306900000001"))
                .isEqualTo(Document.parse("{\"ueId\":\"imsi-208930000000001\",\"gpsi\":\"msisdn-306900000001\"}"));
        assertThat(Free5gcSubscriberMapper.smfSelection(UE_ID, "20893", new Document()).getString("servingPlmnId"))
                .isEqualTo("20893");
        assertThat(Free5gcSubscriberMapper.smPolicy(UE_ID, new Document()).getString("ueId")).isEqualTo(UE_ID);
    }

    // --- Merging

    @Test
    void aDnnThatStaysKeepsItsConfiguration() {
        Document custom = new Document("5gQosProfile", new Document("5qi", 7));
        Document stored = new Document("internet", custom).append("old", new Document());

        Document merged = Free5gcSubscriberMapper.dnnConfigurations(stored, List.of("internet", "iot"));

        assertThat(merged.keySet()).containsExactly("internet", "iot");
        assertThat(merged.get("internet")).isSameAs(custom);
        assertThat(merged.get("iot")).isEqualTo(Free5gcSubscriberMapper.dnnConfiguration());
    }

    @Test
    void aDnnWithDotsKeepsItsConfigurationUnderItsEscapedName() {
        Document custom = new Document("5gQosProfile", new Document("5qi", 5));

        // As the webconsole stores it, unescaped, and as this app does
        assertThat(Free5gcSubscriberMapper.dnnConfigurations(new Document("ims.example", custom),
                List.of("ims.example"))).isEqualTo(new Document("ims_example", custom));
        assertThat(Free5gcSubscriberMapper.dnnConfigurations(new Document("ims_example", custom),
                List.of("ims.example"))).isEqualTo(new Document("ims_example", custom));
    }

    @Test
    void aSliceThatStaysKeepsItsPlaceAmongTheSNssais() {
        Document stored = Document.parse("""
                {"defaultSingleNssais":[{"sst":1,"sd":"010203"}],"singleNssais":[{"sst":2}, {"sst":3}],
                 "supportedFeatures":"x"}""");

        Document merged = Free5gcSubscriberMapper.nssai(stored, List.of(EMBB, new Snssai(2, null), NO_SD));

        assertThat(merged).isEqualTo(Document.parse("""
                {"defaultSingleNssais":[{"sst":1,"sd":"010203"},{"sst":1}],"singleNssais":[{"sst":2}],
                 "supportedFeatures":"x"}"""));
        assertThat(Free5gcSubscriberMapper.nssai(stored, List.of(EMBB))).doesNotContainKey("singleNssais");
    }

    @Test
    void aSliceThatStaysKeepsItsSmfSelectionFieldsUnderAnyKey() {
        Document stored = Document.parse("""
                {"01010203":{"dnnInfos":[{"dnn":"internet","defaultDnnIndicator":true},{"dnn":"old"}]},
                 "02":{"dnnInfos":[{"dnn":"gone"}]}}""");

        Document merged = Free5gcSubscriberMapper.subscribedSnssaiInfos(stored,
                Map.of(EMBB, List.of("internet", "iot")));

        assertThat(merged).isEqualTo(Document.parse("""
                {"01010203":{"dnnInfos":[{"dnn":"internet","defaultDnnIndicator":true},{"dnn":"iot"}]}}"""));
    }

    @Test
    void aSliceThatStaysKeepsItsSmPolicyFieldsWhateverItsKey() {
        // A TS 29.571 key, as webconsoles after v4.3.0 write it
        Document stored = Document.parse("""
                {"1-010203":{"snssai":{"sst":1,"sd":"010203"},"ueSliceMbr":{"uplink":"1 Gbps"},
                             "smPolicyDnnData":{"internet":{"dnn":"internet","gbrUl":"1 Mbps"},"old":{"dnn":"old"}}},
                 "02":{"snssai":{"sst":2},"smPolicyDnnData":{}}}""");

        Document merged = Free5gcSubscriberMapper.smPolicySnssaiData(stored,
                Map.of(EMBB, List.of("internet", "iot")));

        assertThat(merged).isEqualTo(Document.parse("""
                {"01010203":{"snssai":{"sst":1,"sd":"010203"},"ueSliceMbr":{"uplink":"1 Gbps"},
                             "smPolicyDnnData":{"internet":{"dnn":"internet","gbrUl":"1 Mbps"},
                                                "iot":{"dnn":"iot"}}}}"""));
    }

    @Test
    void replacesThePhoneNumberAndKeepsTheOtherGpsis() {
        Document amData = new Document("gpsis", List.of("extid-a@b", "msisdn-306900000001", "msisdn-306900000002"));

        assertThat(Free5gcSubscriberMapper.replacePhoneNumber(amData, "msisdn-306900000009"))
                .containsExactly("extid-a@b", "msisdn-306900000009", "msisdn-306900000002");
        assertThat(Free5gcSubscriberMapper.replacePhoneNumber(amData, "msisdn-306900000002"))
                .containsExactly("extid-a@b", "msisdn-306900000002");
        assertThat(Free5gcSubscriberMapper.replacePhoneNumber(new Document(), "msisdn-306900000009"))
                .containsExactly("msisdn-306900000009");
    }

    // --- Reading

    @Test
    void readsASubscriberTheWebconsoleMade() {
        // As the webconsole stores it: numbers as doubles, an OP instead of an OPc
        ObjectId id = new ObjectId();
        Document amData = Document.parse("""
                {"gpsis":["msisdn-306900000001"],"ueId":"imsi-208930000000001","servingPlmnId":"20893"}""")
                .append("_id", id);
        Document web = Document.parse("""
                {"permanentKey":{"permanentKeyValue":"%s"},"authenticationManagementField":"8000",
                 "milenage":{"op":{"opValue":"aaaa"}},"opc":{"opcValue":""}}""".formatted(K));
        Document udr = Document.parse("{\"encOpcKey\":\"%s\"}".formatted(OPC));
        List<Document> smData = List.of(
                Document.parse("""
                        {"singleNssai":{"sst":1.0,"sd":"010203"},"dnnConfigurations":{"internet":{},"iot":{}}}"""),
                Document.parse("{\"singleNssai\":{\"sst\":2.0},\"dnnConfigurations\":{\"ims_example\":{}}}"));

        TepSubscriber subscriber = Free5gcSubscriberMapper.toTep(amData, web, udr, smData);

        assertThat(subscriber.getId()).isEqualTo(id.toHexString());
        assertThat(subscriber.getImsi()).isEqualTo("208930000000001");
        assertThat(subscriber.getPhoneNumber()).isEqualTo("306900000001");
        assertThat(subscriber.getPermanentKeyValue()).isEqualTo(K);
        assertThat(subscriber.getOpcValue()).isEqualTo(OPC);
        assertThat(subscriber.getAuthenticationManagementField()).isEqualTo("8000");
        assertThat(subscriber.getDataNetworks()).containsExactly(dataNetwork("internet", "1", "010203"),
                // An escaped DNN as the UDR reads it back
                dataNetwork("iot", "1", "010203"), dataNetwork("ims.example", "2", null));
        assertThat(subscriber.getExtensions()).containsExactly(Map.entry("servingPlmnId", "20893"));
    }

    @Test
    void readsTheCredentialsTheUdrHasWithoutTheWebconsoles() {
        Document amData = new Document("_id", new ObjectId()).append("ueId", UE_ID);
        Document udr = Free5gcSubscriberMapper.authenticationSubscription(UE_ID, subscriber());

        TepSubscriber subscriber = Free5gcSubscriberMapper.toTep(amData, null, udr, List.of());

        assertThat(subscriber.getPermanentKeyValue()).isEqualTo(K);
        assertThat(subscriber.getOpcValue()).isEqualTo(OPC);
        assertThat(subscriber.getAuthenticationManagementField()).isEqualTo("8000");
        assertThat(subscriber.getPhoneNumber()).isNull();
        assertThat(subscriber.getExtensions()).isNull();
    }

    @Test
    void aRefIsTheIdImsiAndPhoneNumber() {
        ObjectId id = new ObjectId();
        Document amData = new Document("_id", id).append("ueId", UE_ID).append("gpsis", List.of("msisdn-306900000001"));

        assertThat(Free5gcSubscriberMapper.toRef(amData).getId()).isEqualTo(id.toHexString());
        assertThat(Free5gcSubscriberMapper.toRef(amData).getImsi()).isEqualTo("208930000000001");
        assertThat(Free5gcSubscriberMapper.toRef(amData).getPhoneNumber()).isEqualTo("306900000001");
    }

    @Test
    void aSliceKeyIsReadInAnyOfFree5gcsSpellings() {
        Snssai slice = new Snssai(12, "0A0B0C");

        assertThat(slice.sd()).isEqualTo("0a0b0c");
        assertThat(slice.isKey("0c0a0b0c")).isTrue();
        assertThat(slice.isKey("120A0B0C")).isTrue();
        assertThat(slice.isKey("12-0a0b0c")).isTrue();
        assertThat(slice.isKey("13-0a0b0c")).isFalse();
        assertThat(slice.isKey(null)).isFalse();
        assertThat(Snssai.of(null)).isNull();
        assertThat(Snssai.of(new Document("sd", "010203"))).isNull();
    }
}
