package com.radar;

import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class RequestProtectionTest {
    @Test
    void authenticationHasLowerLimitsThanPublicReads() {
        assertTrue(RequestProtection.requestLimit("/api/login", "POST", false)
                < RequestProtection.requestLimit("/api/session", "GET", false));
        assertTrue(RequestProtection.requestLimit("/api/recovery/reset", "POST", false)
                < RequestProtection.requestLimit("/api/profiles", "POST", false));
    }

    @Test
    void quotasRejectAndResetWithoutMixingClients() {
        var limits = new RequestProtection.BurstLimits();
        assertTrue(limits.allow("one", 2, 0));
        assertTrue(limits.allow("one", 2, 0));
        assertFalse(limits.allow("one", 2, 0));
        assertTrue(limits.allow("other", 2, 0));
        assertTrue(limits.allow("one", 2, Duration.ofMinutes(1).toNanos()));
    }

    @Test
    void pagesAreBoundedAndOutOfRangeOffsetsReturnEmptyLists() {
        assertEquals(List.of(2, 3), new PageWindow(2, 1).slice(List.of(1, 2, 3)));
        assertTrue(new PageWindow(2, 5).slice(List.of(1, 2, 3)).isEmpty());
        assertThrows(org.springframework.web.server.ResponseStatusException.class, () -> new PageWindow(101, 0));
        assertThrows(org.springframework.web.server.ResponseStatusException.class, () -> new PageWindow(1, -1));
    }

    @Test
    void pdfHeaderChecksBytesInsteadOfDeclaredContentType() {
        assertTrue(Resume.validPdfHeader("%PDF-1.7".getBytes(StandardCharsets.US_ASCII)));
        assertFalse(Resume.validPdfHeader("Texto".getBytes(StandardCharsets.US_ASCII)));
        assertFalse(Resume.validPdfHeader(new byte[0]));
    }
}
