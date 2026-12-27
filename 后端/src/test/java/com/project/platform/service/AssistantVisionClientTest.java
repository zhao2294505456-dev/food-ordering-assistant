package com.project.platform.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpEntity;
import org.springframework.web.client.ResourceAccessException;
import org.springframework.web.client.RestTemplate;

import java.math.BigDecimal;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class AssistantVisionClientTest {
    private final ObjectMapper json = new ObjectMapper();

    private JsonNode ok(String content) {
        return json.valueToTree(Map.of(
            "choices", List.of(Map.of(
                "finish_reason", "stop",
                "message", Map.of("role", "assistant", "content", content)
            ))
        ));
    }

    @Test
    void unconfiguredClientSkipsNetwork() {
        RestTemplate http = mock(RestTemplate.class);
        var client = new AssistantVisionClient("", "", http);
        assertFalse(client.configured());
        assertTrue(client.recognizeSelection(new byte[]{1, 2}).isEmpty());
        assertTrue(client.recognizeBill(new byte[]{1, 2}).isEmpty());
        assertTrue(client.recognizeDeliveryEta(new byte[]{1, 2}).isEmpty());
        verifyNoInteractions(http);
    }

    @Test void arrivalVisionOnlyAcceptsExplicitEtaTextAndFallsBackOnFailure() {
        RestTemplate http=mock(RestTemplate.class);
        when(http.postForObject(eq(AssistantVisionClient.ENDPOINT),any(HttpEntity.class),eq(JsonNode.class)))
            .thenReturn(ok("{\"etaText\":\"预计送达12:35-12:45\"}"),ok("{\"etaText\":\"\"}"));
        var client=new AssistantVisionClient("test-key","deepseek-flash",http);
        assertEquals("预计送达12:35-12:45",client.recognizeDeliveryEta(new byte[]{1}).orElseThrow());
        assertTrue(client.recognizeDeliveryEta(new byte[]{1}).isEmpty());
        when(http.postForObject(eq(AssistantVisionClient.ENDPOINT),any(HttpEntity.class),eq(JsonNode.class))).thenThrow(new ResourceAccessException("timeout"));
        assertTrue(client.recognizeDeliveryEta(new byte[]{1}).isEmpty());
    }

    @Test
    void parsesSelectionAndBillJsonAndFallsBackOnError() {
        RestTemplate http = mock(RestTemplate.class);
        when(http.postForObject(eq(AssistantVisionClient.ENDPOINT), any(HttpEntity.class), eq(JsonNode.class)))
            .thenReturn(
                ok("{\"items\":[{\"name\":\"蒜泥粉丝大茄子\",\"specification\":\"\",\"quantity\":1},{\"name\":\"五花肉小串\",\"specification\":\"微辣\",\"quantity\":10}]}"),
                ok("{\"items\":[{\"name\":\"招牌羊肉串\",\"quantity\":3,\"amount\":\"12.00\"}],\"packagingAmount\":\"2.90\",\"deliveryFee\":\"0.00\",\"discountAmount\":\"5.00\",\"actualAmount\":\"9.90\"}")
            );

        var client = new AssistantVisionClient("test-key", "deepseek-flash", http);
        var sel = client.recognizeSelection(new byte[]{1, 2, 3});
        assertTrue(sel.isPresent());
        assertEquals(2, sel.get().size());
        assertEquals(10, sel.get().get(1).quantity());
        assertEquals(BigDecimal.ZERO, sel.get().get(1).amount());

        var bill = client.recognizeBill(new byte[]{1, 2, 3});
        assertTrue(bill.isPresent());
        assertEquals(3, bill.get().items().get(0).quantity());
        assertEquals(new BigDecimal("12.00"), bill.get().items().get(0).amount());
        assertEquals(new BigDecimal("2.90"), bill.get().packagingAmount());
        assertEquals(new BigDecimal("9.90"), bill.get().actualAmount());

        when(http.postForObject(eq(AssistantVisionClient.ENDPOINT), any(HttpEntity.class), eq(JsonNode.class)))
            .thenThrow(new ResourceAccessException("timeout"));
        assertTrue(client.recognizeBill(new byte[]{1, 2, 3}).isEmpty());
    }
}
