package com.project.platform.service;

import com.fasterxml.jackson.databind.*;
import com.project.platform.dto.DingdingRequest;
import com.project.platform.vo.DingdingView;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.http.*;
import org.springframework.web.client.RestTemplate;
import java.time.LocalDateTime;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class DingdingModelClientTest {
    ObjectMapper json=new ObjectMapper();
    DingdingView.Snapshot snapshot() {
        return new DingdingView.Snapshot(List.of(new DingdingView.Fact("notice:1","JOINED","小林加入测试店",LocalDateTime.now(),true,"private-campus-group-guid","DETAIL",null)),1,LocalDateTime.now(),false);
    }
    JsonNode response(String content) { return json.valueToTree(Map.of("choices",List.of(Map.of("finish_reason","stop","message",Map.of("content",content))))); }
    @Test void reusesConfiguredEndpointModelAndKeyButSendsOnlyDisplayEvidence() throws Exception {
        var http=mock(RestTemplate.class);
        when(http.postForObject(eq(AssistantModelClient.ENDPOINT),any(HttpEntity.class),eq(JsonNode.class)))
            .thenReturn(response("{\"intent\":\"PEOPLE\",\"refs\":[\"notice:1\"]}"));
        var model=new AssistantModelClient("existing-private-key","existing-model",http);
        var selection=model.selectNotifications(new DingdingRequest.Chat("谁找我拼单",null,List.of()),snapshot());
        assertEquals(List.of("notice:1"),selection.refs());
        var capture=ArgumentCaptor.forClass(HttpEntity.class); verify(http).postForObject(eq(AssistantModelClient.ENDPOINT),capture.capture(),eq(JsonNode.class));
        assertEquals("Bearer existing-private-key",capture.getValue().getHeaders().getFirst("Authorization"));
        JsonNode body=json.valueToTree(capture.getValue().getBody()); assertEquals("existing-model",body.path("model").asText());
        String prompt=body.toString(); assertFalse(prompt.contains("existing-private-key")); assertFalse(prompt.contains("private-campus-group-guid"));
        assertEquals("json_object",body.path("response_format").path("type").asText());
    }
    @Test void fabricatedRefsExtraFreeTextAndTruncatedOutputAreRejected() {
        var http=mock(RestTemplate.class); var model=new AssistantModelClient("key","existing-model",http);
        for(String bad:List.of("{\"intent\":\"PEOPLE\",\"refs\":[\"other-user-ref\"]}",
                "{\"intent\":\"PEOPLE\",\"refs\":[],\"answer\":\"杜撰的人找你\"}",
                "{\"intent\":\"PAY\",\"refs\":[]}"," ","null","{\"intent\":")) {
            when(http.postForObject(anyString(),any(HttpEntity.class),eq(JsonNode.class))).thenReturn(response(bad));
            var error=assertThrows(IllegalStateException.class,()->model.selectNotifications(new DingdingRequest.Chat("test",null,List.of()),snapshot()));
            assertEquals("模型暂不可用",error.getMessage());
        }
    }
    @Test void missingConfigurationNeverAccessesTheNetwork() {
        var http=mock(RestTemplate.class); var model=new AssistantModelClient("","existing-model",http);
        assertThrows(IllegalStateException.class,()->model.selectNotifications(new DingdingRequest.Chat("test",null,List.of()),snapshot())); verifyNoInteractions(http);
    }
    @Test void paymentRequiredIsReportedWithoutRawProviderContent() {
        var http=mock(RestTemplate.class);
        when(http.postForObject(anyString(),any(HttpEntity.class),eq(JsonNode.class)))
            .thenThrow(new org.springframework.web.client.HttpClientErrorException(HttpStatus.PAYMENT_REQUIRED,"fixture-private-detail"));
        var model=new AssistantModelClient("fixture-private-key","existing-model",http);
        var error=assertThrows(AssistantModelClient.NotificationModelUnavailable.class,
            ()->model.selectNotifications(new DingdingRequest.Chat("test",null,List.of()),snapshot()));
        assertEquals("BALANCE",error.reason()); assertFalse(error.getMessage().contains("fixture-private"));
    }
}
