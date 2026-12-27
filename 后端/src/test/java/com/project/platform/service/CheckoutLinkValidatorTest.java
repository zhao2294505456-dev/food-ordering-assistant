package com.project.platform.service;

import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class CheckoutLinkValidatorTest {
    @org.junit.jupiter.api.TestFactory
    java.util.stream.Stream<org.junit.jupiter.api.DynamicTest> sharedFrontendBackendCases() throws Exception {
        try (var stream = getClass().getResourceAsStream("/checkout-links.json")) {
            var cases = new com.fasterxml.jackson.databind.ObjectMapper().readTree(stream);
            return java.util.stream.StreamSupport.stream(cases.spliterator(), false).map(row ->
                org.junit.jupiter.api.DynamicTest.dynamicTest(row.path("platform").asText() + ": " + row.path("input").asText(), () -> {
                    var input = row.path("input").asText();
                    var platform = row.path("platform").asText();
                    java.util.function.Supplier<String> parse = () -> "jd".equals(platform)
                        ? CheckoutLinkValidator.normalizeOrderShareLink(input) : CheckoutLinkValidator.normalize(input, platform);
                    if (row.path("error").asBoolean()) assertThrows(IllegalArgumentException.class, parse::get);
                    else assertEquals(row.path("expected").asText(), parse.get());
                }));
        }
    }
    @Test void extractsOfficialLinksFromShareText() {
        assertEquals("https://dpurl.cn/Ab12", CheckoutLinkValidator.normalize("来拼单 https://dpurl.cn/Ab12。复制打开", "meituan"));
        assertEquals("https://e.tb.cn/h.A12?tk=123", CheckoutLinkValidator.normalize("店铺分享 https://e.tb.cn/h.A12?tk=123", "taobao"));
        assertEquals("https://h5.ele.me/shop?id=1", CheckoutLinkValidator.normalize("https://h5.ele.me/shop?id=1", "taobao"));
    }

    @Test void emptyInputRestoresPlatformEntry() {
        assertEquals("", CheckoutLinkValidator.normalize(null, "meituan"));
        assertEquals("", CheckoutLinkValidator.normalize("  ", "taobao"));
    }

    @Test void rejectsUnsafeProtocolsLookalikesCredentialsAndCrossPlatformLinks() {
        for (String link : new String[]{"javascript:alert(1)", "data:text/html,hello", "http://meituan.com:443/shop",
                "https://meituan.com.evil.example/shop", "https://evilmeituan.com/shop",
                "https://meituan.com@evil.example", "https://user@meituan.com/",
                "https://meituan.com:444/", "https://e.tb.cn/test", "仅复制这条口令"}) {
            assertThrows(IllegalArgumentException.class, () -> CheckoutLinkValidator.normalize(link, "meituan"), link);
        }
    }

    @Test void rejectsUnsupportedPlatformAndOversizedInput() {
        assertThrows(IllegalArgumentException.class, () -> CheckoutLinkValidator.normalize("", "other"));
        assertThrows(IllegalArgumentException.class, () -> CheckoutLinkValidator.normalize("a".repeat(6001), "meituan"));
    }
}
