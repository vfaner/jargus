package com.qqmu.jargus.util;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

class WebhookUrlResolverTest {

    private static WebhookUrlResolver resolver(String configured, String detectedIp) {
        return new WebhookUrlResolver(configured, 8080, () -> detectedIp);
    }

    @Test
    void explicitConfigAlwaysWins() {
        assertEquals("https://jargus.example.com",
                resolver("https://jargus.example.com/", "192.168.1.5")
                        .resolveBase("192.168.1.9:8080", false));
    }

    @Test
    void requestHostWinsOverAutoDetection() {
        assertEquals("http://192.168.1.9:8080",
                resolver("", "192.168.1.5").resolveBase("192.168.1.9:8080", false));
    }

    @Test
    void localhostRequestFallsBackToDetectedIpv4() {
        assertEquals("http://192.168.1.5:8080",
                resolver("", "192.168.1.5").resolveBase("localhost:8080", false));
        assertEquals("http://192.168.1.5:8080",
                resolver("", "192.168.1.5").resolveBase("127.0.0.1:8080", true));
    }

    @Test
    void httpsRequestKeepsScheme() {
        assertEquals("https://jargus.internal",
                resolver("", "192.168.1.5").resolveBase("jargus.internal", true));
    }

    @Test
    void noDetectionFallsBackToLocalhost() {
        assertEquals("http://localhost:8080",
                resolver("", null).resolveBase(null, false));
    }

    @Test
    void legacyLocalhostUrlIsRewrittenToRequestHost() {
        WebhookUrlResolver r = resolver("", "192.168.1.5");
        assertEquals("http://192.168.1.9:8080/api/ci/webhook/1",
                r.preferRequestHost("http://localhost:8080/api/ci/webhook/1",
                        "192.168.1.9:8080", false));
    }

    @Test
    void realStoredHostIsNotOverwritten() {
        WebhookUrlResolver r = resolver("", "192.168.1.5");
        assertEquals("https://jargus.example.com/api/ci/webhook/1",
                r.preferRequestHost("https://jargus.example.com/api/ci/webhook/1",
                        "192.168.1.9:8080", false));
    }
}
