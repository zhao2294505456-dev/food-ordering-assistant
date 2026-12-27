package com.project.platform.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.project.platform.dto.AssistantRequest;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.http.HttpEntity;
import org.springframework.web.client.ResourceAccessException;
import org.springframework.web.client.RestTemplate;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class AssistantModelClientTest {
    private final ObjectMapper json = new ObjectMapper();

    private JsonNode deepSeekResponse(String finishReason, String content) throws Exception {
        return json.valueToTree(Map.of(
            "choices", List.of(Map.of(
                "finish_reason", finishReason,
                "message", Map.of("role", "assistant", "content", content)
            ))
        ));
    }

    @Test
    void unconfiguredClientReportsFalseAndThrowsWithoutNetworkCall() {
        RestTemplate http = mock(RestTemplate.class);
        var client = new AssistantModelClient("   ", "", http);
        assertFalse(client.configured());
        assertThrows(IllegalStateException.class, () ->
            client.interpret(new AssistantRequest.Chat("你好", null, "", "", null, null), "", "", null, ""));
        verifyNoInteractions(http);
    }

    @Test
    void sendsJsonModeNonThinkingPayloadWithYuanContextAndDefaultModel() throws Exception {
        RestTemplate http = mock(RestTemplate.class);
        when(http.postForObject(eq(AssistantModelClient.ENDPOINT), any(HttpEntity.class), eq(JsonNode.class)))
            .thenReturn(deepSeekResponse("stop",
                "{\"intent\":\"recommend\",\"shopName\":\"东门饭店\",\"pickupPoint\":\"杏苑1栋楼下\",\"gapYuan\":\"12.50\",\"clearGap\":false,\"answer\":\"帮你找找搭子\"}"));

        var client = new AssistantModelClient("test-secret-key", "   ", http);
        assertTrue(client.configured());
        var req = new AssistantRequest.Chat("还差12.5元找搭子", null, "", "", 1000,
            List.of(new AssistantRequest.Turn("user", "  想拼东门饭店  ")));
        var intent = client.interpret(req, "东门饭店", "", 1000, "OPEN");

        assertTrue(intent.recommend());
        assertEquals("东门饭店", intent.shopName());
        assertEquals("杏苑1栋楼下", intent.pickupPoint());
        assertEquals(1250, intent.gapCents());
        assertFalse(intent.clearGap());
        assertEquals("帮你找找搭子", intent.answer());

        @SuppressWarnings("unchecked")
        ArgumentCaptor<HttpEntity<Map<String, Object>>> captor = ArgumentCaptor.forClass(HttpEntity.class);
        verify(http).postForObject(eq(AssistantModelClient.ENDPOINT), captor.capture(), eq(JsonNode.class));
        HttpEntity<Map<String, Object>> entity = captor.getValue();
        assertEquals("Bearer test-secret-key", entity.getHeaders().getFirst("Authorization"));
        Map<String, Object> payload = entity.getBody();
        assertNotNull(payload);
        assertEquals("deepseek-flash", payload.get("model"));
        assertEquals(Map.of("type", "json_object"), payload.get("response_format"));
        assertEquals(Map.of("type", "disabled"), payload.get("thinking"));
        assertEquals(false, payload.get("stream"));

        @SuppressWarnings("unchecked")
        List<Map<String, String>> messages = (List<Map<String, String>>) payload.get("messages");
        assertEquals(3, messages.size());
        assertEquals("想拼东门饭店", messages.get(1).get("content"));
        JsonNode userContent = json.readTree(messages.get(2).get("content"));
        assertEquals("10.00", userContent.get("contextGapYuan").asText());
        assertEquals("OPEN", userContent.get("groupStatus").asText());
    }

    @Test
    void acceptsNumericAndEmptyGapYuanAndClearGapFlag() throws Exception {
        RestTemplate http = mock(RestTemplate.class);
        when(http.postForObject(eq(AssistantModelClient.ENDPOINT), any(HttpEntity.class), eq(JsonNode.class)))
            .thenReturn(
                deepSeekResponse("stop", "{\"intent\":\"recommend\",\"shopName\":\"奶茶店\",\"pickupPoint\":\"北门\",\"gapYuan\":8.5,\"answer\":\"好的\"}"),
                deepSeekResponse("stop", "{\"intent\":\"help\",\"shopName\":null,\"pickupPoint\":null,\"gapYuan\":\"\",\"answer\":\"你好呀\"}"),
                deepSeekResponse("stop", "{\"intent\":\"recommend\",\"shopName\":\"奶茶店\",\"pickupPoint\":\"北门\",\"gapYuan\":\"10\",\"clearGap\":true,\"answer\":\"好的\"}")
            );
        var client = new AssistantModelClient("test-key", "deepseek-flash", http);
        var chat = new AssistantRequest.Chat("测试", null, "", "", null, null);

        assertEquals(850, client.interpret(chat, "", "", null, "").gapCents());
        var help = client.interpret(chat, "", "", null, "");
        assertFalse(help.recommend());
        assertNull(help.gapCents());
        assertEquals("你好呀", help.answer());

        var cleared = client.interpret(chat, "", "", 1200, "");
        assertTrue(cleared.clearGap());
        assertNull(cleared.gapCents());
    }

    @Test
    void rejectsTruncatedMalformedOrOutOfRangeModelOutputWithoutLeakingSecrets() throws Exception {
        RestTemplate http = mock(RestTemplate.class);
        var client = new AssistantModelClient("sk-super-secret-value", "deepseek-flash", http);
        var chat = new AssistantRequest.Chat("找搭子", null, "", "", null, null);

        List<JsonNode> badResponses = List.of(
            deepSeekResponse("length", "{\"intent\":\"help\",\"answer\":\"截断"),
            deepSeekResponse("stop", "   "),
            deepSeekResponse("stop", "not-json"),
            deepSeekResponse("stop", "[]"),
            deepSeekResponse("stop", "{\"intent\":\"join\",\"answer\":\"已帮你加入\"}"),
            deepSeekResponse("stop", "{\"intent\":\"recommend\",\"gapYuan\":\"0\",\"answer\":\"ok\"}"),
            deepSeekResponse("stop", "{\"intent\":\"recommend\",\"gapYuan\":\"-5\",\"answer\":\"ok\"}"),
            deepSeekResponse("stop", "{\"intent\":\"recommend\",\"gapYuan\":\"10000\",\"answer\":\"ok\"}"),
            deepSeekResponse("stop", "{\"intent\":\"recommend\",\"gapYuan\":\"1.234\",\"answer\":\"ok\"}"),
            deepSeekResponse("stop", "{\"intent\":\"recommend\",\"gapYuan\":\"12元\",\"answer\":\"ok\"}"),
            deepSeekResponse("stop", "{\"intent\":\"recommend\",\"shopName\":123,\"answer\":\"ok\"}")
        );

        for (JsonNode bad : badResponses) {
            when(http.postForObject(eq(AssistantModelClient.ENDPOINT), any(HttpEntity.class), eq(JsonNode.class)))
                .thenReturn(bad);
            IllegalStateException error = assertThrows(IllegalStateException.class,
                () -> client.interpret(chat, "", "", null, ""));
            assertEquals("模型暂不可用", error.getMessage());
        }

        when(http.postForObject(eq(AssistantModelClient.ENDPOINT), any(HttpEntity.class), eq(JsonNode.class)))
            .thenThrow(new ResourceAccessException("timeout with sk-super-secret-value"));
        IllegalStateException timeout = assertThrows(IllegalStateException.class,
            () -> client.interpret(chat, "", "", null, ""));
        assertEquals("模型暂不可用", timeout.getMessage());
        assertFalse(timeout.getMessage().contains("sk-super-secret-value"));
    }
}
