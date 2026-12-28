package com.radar;

import static org.junit.jupiter.api.Assertions.*;
import org.junit.jupiter.api.Test;

class ResumeTest {
    @Test
    void extractsRolesAndSkillsFromSpanishAndEnglish() {
        var result = Resume.analyzeText("LIDER TÉCNICO y Tech Lead. Java, Angular, PostgreSQL y AWS.");
        assertEquals(java.util.List.of("Tech Lead", "Líder técnico"), result.roles());
        assertEquals(java.util.List.of("Java", "PostgreSQL", "Angular", "AWS"), result.skills());
    }

    @Test
    void doesNotInferJavaFromJavaScriptOrInventRoles() {
        var result = Resume.analyzeText("JavaScript y CSS.");
        assertEquals(java.util.List.of("JavaScript"), result.skills());
        assertTrue(result.roles().isEmpty());
    }
    @Test
    void recognizesCivilEngineeringAlongsideSoftwareProfiles() {
        var result = Resume.analyzeText("Ingeniera civil. Supervisión de obra con AutoCAD y BIM.");
        assertEquals(java.util.List.of("Ingeniera civil"), result.roles());
        assertEquals(java.util.List.of("AutoCAD", "BIM", "Supervisión de obra"), result.skills());
    }
}
