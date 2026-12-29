package cn.iocoder.yudao.module.parkingdevice.b30;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;

class B30ProtocolTest {
    private final ObjectMapper json = new ObjectMapper();
    private final B30Protocol protocol = new B30Protocol(json);

    @Test
    void areaQueryUsesVendorEnvelopeAndSignatureOrder() throws Exception {
        JsonNode data = json.readTree("""
                {"PageSize":25,"QueryCondition":[],"PageIndex":1,"OrderBy":"Uid","OrderType":0}
                """);
        JsonNode request = json.readTree(protocol.request("1726313394251322", "fvytu5eq",
                "Verify-Example", "1728559158205", "836867", "request-1", "AreaQuery", data));

        assertEquals("1726313394251322", request.path("ParkKey").asText());
        assertEquals("fvytu5eq", request.path("AppId").asText());
        assertEquals("1728559158205", request.path("TimeStamp").asText());
        assertEquals("836867", request.path("Nonce").asText());
        assertEquals("request-1", request.path("RequestId").asText());
        assertEquals("AreaQuery", request.path("Route").asText());
        assertEquals(data, request.path("Data"));
        assertEquals("zvf8brzrlya5/lc+dep+nzdri/sj46crvmpvsbnyi88=", request.path("Sign").asText());
        assertFalse(request.has("AppSecret"));
    }

    @Test
    void signSortsConditionListAndIgnoresNullProperties() throws Exception {
        JsonNode data = json.readTree("""
                {"Flag":false,"Conditions":[
                  {"Value":"4","Operator":2,"Field":"Uid","Unused":null},
                  {"Operator":0,"Field":"Plate","Value":"湘A12345"}
                ]}
                """);
        assertEquals("3txbzxvx1zy3vqfvs/rbafmvbifttyxtpatlevfoamw=",
                protocol.sign("k", "App", "Verify-Example", "1728559158205", "n", data));
    }

    @Test
    void nullDataContributesAnEmptyValueWithoutMd5() {
        assertEquals("b5atiek6es40gria7yupioqpfwcsnkbc0xxd7g3vyqc=",
                protocol.sign("1726313394251322", "fvytu5eq", "Verify-Example", "1728559158205", "836867", null));
    }

    @Test
    void responseCarriesRequestIdAndBusinessResult() throws Exception {
        B30MqttClient.Reply reply = protocol.reply("""
                {"ResultCode":401,"ResultMsg":"认证失败","ResultId":"request-1","Data":null}
                """.getBytes(java.nio.charset.StandardCharsets.UTF_8));

        assertEquals("request-1", reply.resultId());
        assertEquals(401, reply.resultCode());
        assertEquals("认证失败", reply.resultMsg());
    }

    @Test
    void responseWithoutMatchingFieldCannotBeCorrelated() {
        assertThrows(IllegalArgumentException.class, () -> protocol.reply("""
                {"ResultCode":200,"ResultId":null,"Data":{}}
                """.getBytes(java.nio.charset.StandardCharsets.UTF_8)));
    }
}
