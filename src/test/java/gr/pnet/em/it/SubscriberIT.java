package gr.pnet.em.it;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.List;

import org.bson.Document;
import org.bson.types.ObjectId;
import org.junit.jupiter.api.Test;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.http.MediaType;

/** Subscribers in the collections free5GC's webconsole writes, through the TEP API. */
class SubscriberIT extends IntegrationTest {

    private static final String BASE = "/tep-api/v1/subscriber";
    private static final String K = "8baf473f2f8fd09487cccbd7097c6862";
    private static final String OPC = "8e27b6af0e692e750f32667a3b14605d";
    private static final String UE_ID = "imsi-208930000000001";
    private static final List<String> COLLECTIONS = List.of(
            "subscriptionData.authenticationData.webAuthenticationSubscription",
            "subscriptionData.authenticationData.authenticationSubscription",
            "subscriptionData.provisionedData.amData", "subscriptionData.provisionedData.smData",
            "subscriptionData.provisionedData.smfSelectionSubscriptionData", "subscriptionData.identityData",
            "policyData.ues.amData", "policyData.ues.smData", "policyData.ues.chargingData");

    private static String body(String imsi, String phoneNumber, String dataNetworks) {
        return """
                {"imsi":"%s","phoneNumber":"%s","authenticationManagementField":"8000",
                 "permanentKeyValue":"%s","opcValue":"%s","dataNetworks":%s}"""
                .formatted(imsi, phoneNumber, K, OPC, dataNetworks);
    }

    private static final String INTERNET = "[{\"dnn\":\"internet\",\"sst\":\"1\",\"sd\":\"010203\"}]";

    private String create(String body) throws Exception {
        String location = mvc.perform(post(BASE).contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isCreated())
                .andReturn().getResponse().getHeader("Location");
        return location.substring(location.lastIndexOf('/') + 1);
    }

    private Document one(String collection, String ueId) {
        return mongo.findOne(new Query(Criteria.where("ueId").is(ueId)), Document.class, collection);
    }

    private long count(String collection, String ueId) {
        return mongo.count(new Query(Criteria.where("ueId").is(ueId)), collection);
    }

    @Test
    void createsASubscriberInEveryWebconsoleCollection() throws Exception {
        String id = create(body("208930000000001", "+306900000001", INTERNET));

        assertThat(ObjectId.isValid(id)).isTrue();
        for (String collection : COLLECTIONS) {
            assertThat(count(collection, UE_ID)).as(collection).isEqualTo(1);
        }
        Document amData = one("subscriptionData.provisionedData.amData", UE_ID);
        assertThat(amData.getObjectId("_id").toHexString()).isEqualTo(id);
        assertThat(amData.getList("gpsis", String.class)).containsExactly("msisdn-306900000001");
        assertThat(amData.getString("servingPlmnId")).isEqualTo("20893");
        assertThat(one("subscriptionData.identityData", UE_ID).getString("gpsi")).isEqualTo("msisdn-306900000001");
        assertThat(one("subscriptionData.authenticationData.authenticationSubscription", UE_ID)
                .getString("encOpcKey")).isEqualTo(OPC);
        assertThat(one("policyData.ues.chargingData", UE_ID).getString("snssai")).isEqualTo("01010203");
        // Keyed as free5GC v4.3.0's UDR and PCF look the slice up
        assertThat(one("policyData.ues.smData", UE_ID).get("smPolicySnssaiData", Document.class))
                .containsOnlyKeys("01010203");

        mvc.perform(get(BASE + "/" + id))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.id").value(id))
                .andExpect(jsonPath("$.imsi").value("208930000000001"))
                // Stored as free5GC keeps it: digits only
                .andExpect(jsonPath("$.phoneNumber").value("306900000001"))
                .andExpect(jsonPath("$.permanentKeyValue").value(K))
                .andExpect(jsonPath("$.opcValue").value(OPC))
                .andExpect(jsonPath("$.dataNetworks[0].dnn").value("internet"))
                .andExpect(jsonPath("$.dataNetworks[0].sst").value("1"))
                .andExpect(jsonPath("$.dataNetworks[0].sd").value("010203"))
                .andExpect(jsonPath("$.extensions.servingPlmnId").value("20893"));
    }

    @Test
    void storesTheSubscriberUnderTheServingPlmnItGives() throws Exception {
        String id = create(body("001010000000001", "306900000002", "[{\"dnn\":\"internet\",\"sst\":\"1\"}]")
                .replace("\"dataNetworks\"", "\"extensions\":{\"servingPlmnId\":\"00101\"},\"dataNetworks\""));

        mvc.perform(get(BASE + "/" + id))
                .andExpect(jsonPath("$.extensions.servingPlmnId").value("00101"))
                .andExpect(jsonPath("$.dataNetworks[0].sd").doesNotExist());
        assertThat(one("subscriptionData.provisionedData.smData", "imsi-001010000000001")
                .getString("servingPlmnId")).isEqualTo("00101");
    }

    @Test
    void storesADnnWithDotsUnderItsEscapedNameAsTheUdrLooksItUp() throws Exception {
        String id = create(body("208930000000001", "+306900000001",
                "[{\"dnn\":\"ims.example\",\"sst\":\"1\",\"sd\":\"010203\"}]"));

        assertThat(one("subscriptionData.provisionedData.smData", UE_ID).get("dnnConfigurations", Document.class))
                .containsOnlyKeys("ims_example");
        assertThat(one("policyData.ues.smData", UE_ID).get("smPolicySnssaiData", Document.class)
                .get("01010203", Document.class).get("smPolicyDnnData", Document.class))
                .containsOnlyKeys("ims_example");
        mvc.perform(get(BASE + "/" + id))
                .andExpect(jsonPath("$.dataNetworks[0].dnn").value("ims.example"));
    }

    @Test
    void retrievesASubscriberByItsPhoneNumberWithOrWithoutPlus() throws Exception {
        String id = create(body("208930000000001", "+306900000001", INTERNET));

        for (String phoneNumber : List.of("+306900000001", "306900000001")) {
            mvc.perform(post(BASE + "/retrieve").contentType(MediaType.APPLICATION_JSON)
                    .content("{\"phoneNumber\":\"" + phoneNumber + "\"}"))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.id").value(id));
        }
        mvc.perform(post(BASE + "/retrieve").contentType(MediaType.APPLICATION_JSON)
                .content("{\"phoneNumber\":\"+306900000009\"}"))
                .andExpect(status().isNotFound());
    }

    @Test
    void aSecondSubscriberWithTheSameImsiOrPhoneNumberIsAConflict() throws Exception {
        create(body("208930000000001", "+306900000001", INTERNET));

        mvc.perform(post(BASE).contentType(MediaType.APPLICATION_JSON)
                .content(body("208930000000001", "+306900000002", INTERNET)))
                .andExpect(status().isConflict());
        mvc.perform(post(BASE).contentType(MediaType.APPLICATION_JSON)
                .content(body("208930000000002", "306900000001", INTERNET)))
                .andExpect(status().isConflict());
        assertThat(count("subscriptionData.provisionedData.amData", "imsi-208930000000002")).isZero();
    }

    @Test
    void rejectsWhatFree5gcCouldNotUse() throws Exception {
        mvc.perform(post(BASE).contentType(MediaType.APPLICATION_JSON)
                .content(body("208930000000001", "+306900000001", "[{\"dnn\":\"internet\",\"sst\":\"1\",\"sd\":\"1\"}]")))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.invalidParams[0].param").value("/dataNetworks/0/sd"));
        mvc.perform(post(BASE).contentType(MediaType.APPLICATION_JSON)
                .content(body("208930000000001", "+306900000001", INTERNET).replace(K, "K")))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.invalidParams[0].param").value("/permanentKeyValue"));
        assertThat(mongo.getCollection("subscriptionData.provisionedData.amData").countDocuments()).isZero();
    }

    @Test
    void aSimSwapKeepsTheIdAndMovesEveryDocument() throws Exception {
        String id = create(body("208930000000001", "+306900000001", INTERNET));
        // A flow rule and QoS flow the webconsole added to the DNN
        mongo.getCollection("policyData.ues.flowRule").insertOne(new Document("ueId", UE_ID)
                .append("servingPlmnId", "20893").append("snssai", "01010203").append("dnn", "internet")
                .append("filter", "permit out ip from any to 10.60.0.0/16").append("qosRef", 1));

        mvc.perform(put(BASE + "/" + id).contentType(MediaType.APPLICATION_JSON)
                .content(body("208930000000009", "+306900000009", INTERNET)))
                .andExpect(status().isNoContent());

        for (String collection : COLLECTIONS) {
            assertThat(count(collection, UE_ID)).as(collection).isZero();
            assertThat(count(collection, "imsi-208930000000009")).as(collection).isEqualTo(1);
        }
        assertThat(count("policyData.ues.flowRule", "imsi-208930000000009")).isEqualTo(1);
        assertThat(one("subscriptionData.identityData", "imsi-208930000000009").getString("gpsi"))
                .isEqualTo("msisdn-306900000009");
        mvc.perform(get(BASE + "/" + id))
                .andExpect(jsonPath("$.id").value(id))
                .andExpect(jsonPath("$.imsi").value("208930000000009"))
                .andExpect(jsonPath("$.phoneNumber").value("306900000009"));
    }

    @Test
    void anUpdateMergesTheDataNetworksAndKeepsWhatStays() throws Exception {
        String id = create(body("208930000000001", "+306900000001",
                "[{\"dnn\":\"internet\",\"sst\":\"1\",\"sd\":\"010203\"},{\"dnn\":\"ims\",\"sst\":\"2\"}]"));
        // The webconsole gave internet a 5QI of its own, and a flow rule to each slice
        mongo.getCollection("subscriptionData.provisionedData.smData").updateOne(
                new Document("ueId", UE_ID).append("singleNssai.sst", 1),
                new Document("$set", new Document("dnnConfigurations.internet.5gQosProfile.5qi", 7)));
        for (String[] rule : List.of(new String[] { "01010203", "internet" }, new String[] { "02", "ims" })) {
            mongo.getCollection("policyData.ues.flowRule").insertOne(new Document("ueId", UE_ID)
                    .append("snssai", rule[0]).append("dnn", rule[1]).append("qosRef", 1));
        }

        mvc.perform(put(BASE + "/" + id).contentType(MediaType.APPLICATION_JSON)
                .content(body("208930000000001", "+306900000001",
                        "[{\"dnn\":\"internet\",\"sst\":\"1\",\"sd\":\"010203\"},"
                                + "{\"dnn\":\"iot\",\"sst\":\"1\",\"sd\":\"010203\"}]")))
                .andExpect(status().isNoContent());

        Document smData = one("subscriptionData.provisionedData.smData", UE_ID);
        Document internet = smData.get("dnnConfigurations", Document.class).get("internet", Document.class);
        assertThat(internet.get("5gQosProfile", Document.class).getInteger("5qi")).isEqualTo(7);
        assertThat(smData.get("dnnConfigurations", Document.class).keySet()).containsExactly("internet", "iot");
        assertThat(count("subscriptionData.provisionedData.smData", UE_ID)).isEqualTo(1);
        assertThat(mongo.find(new Query(Criteria.where("ueId").is(UE_ID)), Document.class, "policyData.ues.flowRule"))
                .extracting(rule -> rule.getString("dnn")).containsExactly("internet");
        assertThat(mongo.find(new Query(Criteria.where("ueId").is(UE_ID)), Document.class,
                "policyData.ues.chargingData")).extracting(c -> c.getString("snssai")).containsExactly("01010203");
        mvc.perform(get(BASE + "/" + id))
                .andExpect(jsonPath("$.dataNetworks.length()").value(2))
                .andExpect(jsonPath("$.dataNetworks[1].dnn").value("iot"));
    }

    @Test
    void anUpdateToAnotherSubscribersNumberIsAConflict() throws Exception {
        String first = create(body("208930000000001", "+306900000001", INTERNET));
        create(body("208930000000002", "+306900000002", INTERNET));

        mvc.perform(put(BASE + "/" + first).contentType(MediaType.APPLICATION_JSON)
                .content(body("208930000000001", "+306900000002", INTERNET)))
                .andExpect(status().isConflict());
        mvc.perform(put(BASE + "/" + first).contentType(MediaType.APPLICATION_JSON)
                .content(body("208930000000002", "+306900000001", INTERNET)))
                .andExpect(status().isConflict());
    }

    @Test
    void deletesEveryDocumentOfTheSubscriber() throws Exception {
        String id = create(body("208930000000001", "+306900000001", INTERNET));

        mvc.perform(delete(BASE + "/" + id)).andExpect(status().isNoContent());

        for (String collection : COLLECTIONS) {
            assertThat(count(collection, UE_ID)).as(collection).isZero();
        }
        mvc.perform(get(BASE + "/" + id)).andExpect(status().isNotFound());
        mvc.perform(delete(BASE + "/" + id)).andExpect(status().isNotFound());
    }

    @Test
    void listsSubscribersInPages() throws Exception {
        String a = create(body("208930000000001", "+306900000001", INTERNET));
        String b = create(body("208930000000002", "+306900000002", INTERNET));
        String c = create(body("208930000000003", "+306900000003", INTERNET));

        mvc.perform(get(BASE).param("limit", "2").param("offset", "1"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.total").value(3))
                .andExpect(jsonPath("$.items.length()").value(2))
                .andExpect(jsonPath("$.items[0].id").value(b))
                .andExpect(jsonPath("$.items[1].id").value(c))
                .andExpect(jsonPath("$.items[1].phoneNumber").value("306900000003"));
        assertThat(a).isNotEqualTo(b);
    }

    @Test
    void readsASubscriberTheWebconsoleMade() throws Exception {
        // As the webconsole writes them: numbers as doubles, an OP rather than an OPc
        ObjectId id = new ObjectId();
        mongo.getCollection("subscriptionData.provisionedData.amData").insertOne(Document.parse("""
                {"gpsis":["msisdn-0900000000"],"ueId":"imsi-208930000000007","servingPlmnId":"20893",
                 "nssai":{"defaultSingleNssais":[{"sst":1.0,"sd":"010203"}]}}""").append("_id", id));
        mongo.getCollection("subscriptionData.authenticationData.webAuthenticationSubscription").insertOne(
                Document.parse("""
                        {"ueId":"imsi-208930000000007","permanentKey":{"permanentKeyValue":"%s"},
                         "authenticationManagementField":"8000","milenage":{"op":{"opValue":"%s"}},
                         "opc":{"opcValue":""}}""".formatted(K, K)));
        mongo.getCollection("subscriptionData.authenticationData.authenticationSubscription").insertOne(
                Document.parse("{\"ueId\":\"imsi-208930000000007\",\"encOpcKey\":\"%s\"}".formatted(OPC)));
        mongo.getCollection("subscriptionData.provisionedData.smData").insertOne(Document.parse("""
                {"ueId":"imsi-208930000000007","servingPlmnId":"20893","singleNssai":{"sst":1.0,"sd":"010203"},
                 "dnnConfigurations":{"internet":{}}}"""));

        mvc.perform(post(BASE + "/retrieve").contentType(MediaType.APPLICATION_JSON)
                .content("{\"phoneNumber\":\"0900000000\"}"))
                .andExpect(status().isOk())
                .andExpect(content().json("""
                        {"id":"%s","imsi":"208930000000007","phoneNumber":"0900000000",
                         "authenticationManagementField":"8000","permanentKeyValue":"%s","opcValue":"%s",
                         "dataNetworks":[{"dnn":"internet","sst":"1","sd":"010203"}],
                         "extensions":{"servingPlmnId":"20893"}}""".formatted(id.toHexString(), K, OPC)));
    }

    @Test
    void anIdThatIsNotOneIsABadRequest() throws Exception {
        mvc.perform(get(BASE + "/imsi-208930000000001"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.detail").value("Invalid subscriber id 'imsi-208930000000001': expected 24 hex digits"));
        mvc.perform(get(BASE + "/" + new ObjectId().toHexString())).andExpect(status().isNotFound());
    }
}
