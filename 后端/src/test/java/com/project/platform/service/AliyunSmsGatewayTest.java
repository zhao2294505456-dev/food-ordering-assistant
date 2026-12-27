package com.project.platform.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.project.platform.config.SmsAuthProperties;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.TreeMap;
import java.util.concurrent.Flow;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class AliyunSmsGatewayTest {
    @Test void invalidCodeIsNotReportedAsAServiceConfigurationFailure() throws Exception {
        var http = client("{\"Code\":\"isv.ValidateFail\",\"Success\":false,\"Message\":\"fixture-private\"}");
        var error = assertThrows(IllegalArgumentException.class,
                () -> new AliyunSmsGateway(config(), new ObjectMapper(), http).verify("13800000001", "LOGIN", "fixture", "654321"));
        assertTrue(error.getMessage().contains("验证码"));
        assertFalse(error.getMessage().contains("配置"));
        assertFalse(error.getMessage().contains("fixture-private"));
    }

    @Test void permissionDenialIsActionableAndNeverExposesProviderDetails() throws Exception {
        var http = client("{\"Code\":\"Forbidden.NoPermission\",\"Success\":false,\"Message\":\"fixture-secret must stay private\"}");
        var error = assertThrows(IllegalArgumentException.class,
                () -> new AliyunSmsGateway(config(), new ObjectMapper(), http).send("13800000001", "LOGIN", "fixture"));
        assertTrue(error.getMessage().contains("权限"));
        assertFalse(error.getMessage().contains("fixture-secret"));
        assertFalse(error.getMessage().contains("13800000001"));
    }
    SmsAuthProperties config() {
        var c = new SmsAuthProperties();
        c.setEnabled(true);
        c.setProvider("aliyun");
        c.setAccessKeyId("fixture-id");
        c.setAccessKeySecret("fixture-secret");
        c.setSignName("fixture-sign");
        return c;
    }

    @SuppressWarnings("unchecked")
    HttpClient client(String body) throws Exception {
        HttpClient client = mock(HttpClient.class);
        HttpResponse<String> response = mock(HttpResponse.class);
        when(response.statusCode()).thenReturn(200);
        when(response.body()).thenReturn(body);
        when(client.send(any(HttpRequest.class), any(HttpResponse.BodyHandler.class))).thenReturn(response);
        return client;
    }

    @Test
    void requestSuccessIsNotEquivalentToCodePassing() throws Exception {
        var client = client("{\"Code\":\"OK\",\"Success\":true,\"Model\":{\"VerifyResult\":\"UNKNOWN\"}}");
        assertFalse(new AliyunSmsGateway(config(), new ObjectMapper(), client).verify("13800000001", "LOGIN", "fixture", "654321"));
    }

    @Test
    void passIsRequiredForVerification() throws Exception {
        var client = client("{\"Code\":\"OK\",\"Success\":true,\"Model\":{\"VerifyResult\":\"PASS\"}}");
        assertTrue(new AliyunSmsGateway(config(), new ObjectMapper(), client).verify("13800000001", "BIND", "fixture", "654321"));
    }

    @Test
    void sendsDynamicCodeAndDoesNotRequestCodeInResponse() throws Exception {
        var client = client("{\"Code\":\"OK\",\"Success\":true,\"Model\":{\"BizId\":\"fixture\"}}");
        new AliyunSmsGateway(config(), new ObjectMapper(), client).send("13800000001", "LOGIN", "fixture");
        var capture = ArgumentCaptor.forClass(HttpRequest.class);
        verify(client).send(capture.capture(), any());
        HttpRequest request = capture.getValue();
        assertEquals("https://dypnsapi.aliyuncs.com/", request.uri().toString());
        assertEquals("POST", request.method());
        StringBuilder body = new StringBuilder();
        request.bodyPublisher().orElseThrow().subscribe(new Flow.Subscriber<ByteBuffer>() {
            public void onSubscribe(Flow.Subscription subscription) { subscription.request(Long.MAX_VALUE); }
            public void onNext(ByteBuffer buffer) {
                byte[] bytes = new byte[buffer.remaining()];
                buffer.get(bytes);
                body.append(new String(bytes, StandardCharsets.UTF_8));
            }
            public void onError(Throwable error) { fail(error); }
            public void onComplete() {}
        });
        String form = java.net.URLDecoder.decode(body.toString(), StandardCharsets.UTF_8);
        assertTrue(form.contains("ReturnVerifyCode=false"));
        assertTrue(form.contains("##code##"));
        assertTrue(form.contains("SchemeName=campus_login"));
        assertTrue(form.contains("TemplateCode=100001"));
        assertFalse(form.contains("fixture-secret"));
    }

    @Test
    void signatureAndEncodingFollowRpcCanonicalRules() throws Exception {
        var params = new TreeMap<String, String>();
        params.put("b", "a+b c~*");
        params.put("a", "中文");
        assertEquals("a=%E4%B8%AD%E6%96%87&b=a%2Bb%20c~%2A", AliyunSmsGateway.query(params));
        String canonical = "POST&%2F&a%3D%25E4%25B8%25AD%25E6%2596%2587%26b%3Da%252Bb%2520c~%252A";
        var mac = javax.crypto.Mac.getInstance("HmacSHA1");
        mac.init(new javax.crypto.spec.SecretKeySpec("fixture&".getBytes(StandardCharsets.UTF_8), "HmacSHA1"));
        assertEquals(Base64.getEncoder().encodeToString(mac.doFinal(canonical.getBytes(StandardCharsets.UTF_8))),
                AliyunSmsGateway.sign("POST", params, "fixture"));
    }

    @Test
    void unavailableConfigurationNeverSendsNetworkTraffic() {
        var c = config();
        c.setEnabled(false);
        HttpClient client = mock(HttpClient.class);
        assertThrows(IllegalArgumentException.class, () -> new AliyunSmsGateway(c, new ObjectMapper(), client).send("13800000001", "LOGIN", "fixture"));
        verifyNoInteractions(client);
    }
}
