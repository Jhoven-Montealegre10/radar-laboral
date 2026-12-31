package com.radar;

import static org.junit.jupiter.api.Assertions.*;
import org.junit.jupiter.api.Test;

class VacancySourcesTest {
    @Test
    void normalizesTrackingWithoutDroppingJobIdentifiers() {
        assertEquals("https://empleo.example/trabajo?id=123",
                VacancySources.canonicalUrl("https://EMPLEO.example:443/trabajo/?utm_source=portal&id=123&trk=feed#vista"));
        assertNotEquals(VacancySources.canonicalUrl("https://empleo.example/trabajo?id=123"),
                VacancySources.canonicalUrl("https://empleo.example/trabajo?id=124"));
    }

    @Test
    void acceptsOnlyIdentifiableVacanciesWithHttpsLinks() {
        assertFalse(VacancySources.validJob(new VacancySources.Job("Java","Empresa","Bogotá","", "http://empleo.example/123")));
        assertFalse(VacancySources.validJob(new VacancySources.Job("Java","Empresa","Bogotá","", "https://usuario@empleo.example/123")));
        assertTrue(VacancySources.validJob(new VacancySources.Job("Java","Empresa","Bogotá","", "https://empleo.example/123")));
    }
}
