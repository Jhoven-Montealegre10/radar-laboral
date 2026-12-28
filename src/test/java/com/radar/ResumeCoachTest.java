package com.radar;

import static org.junit.jupiter.api.Assertions.*;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.List;
import org.junit.jupiter.api.Test;

class ResumeCoachTest {
    private final ObjectMapper json = new ObjectMapper();

    @Test
    void rendersUpToThreeSupportedFunctionsAndAnXyzAchievement() throws Exception {
        String source = """
                Ana Ruiz
                Desarrolló servicios web en Java.
                Mantuvo aplicaciones Angular.
                Revisó cambios en Git.
                Dio soporte a PostgreSQL.
                Redujo la latencia en 20 % mediante índices en PostgreSQL.
                """;
        String draft = ResumeCoach.render(json.readTree("""
                {
                  "header":"Ana Ruiz",
                  "skills":["Java","Angular"],
                  "functions":[
                    {"text":"Desarrolló servicios web en Java.","evidence":"Desarrolló servicios web en Java."},
                    {"text":"Mantuvo aplicaciones Angular.","evidence":"Mantuvo aplicaciones Angular."},
                    {"text":"Revisó cambios en Git.","evidence":"Revisó cambios en Git."},
                    {"text":"Dio soporte a PostgreSQL.","evidence":"Dio soporte a PostgreSQL."}
                  ],
                  "achievements":[
                    {"text":"Redujo la latencia un 20% mediante índices en PostgreSQL.",
                     "evidence":"Redujo la latencia en 20 % mediante índices en PostgreSQL."}
                  ]
                }
                """), source);
        assertTrue(draft.contains("FUNCIONES DESTACADAS"));
        assertTrue(draft.contains("LOGROS DESTACADOS\n- Redujo la latencia un 20% mediante índices en PostgreSQL."));
        assertFalse(draft.contains("Dio soporte"));
    }

    @Test
    void rejectsInventedMetricsAndMissingEvidence() throws Exception {
        String draft = ResumeCoach.render(json.readTree("""
                {"header":"Ana Ruiz","summary":"Lideró 9 equipos.",
                 "achievements":[
                   {"text":"Redujo la latencia un 90%.","evidence":"Redujo el tiempo de respuesta."},
                   {"text":"Creó un equipo.","evidence":"Implementó el nuevo equipo."},
                   {"text":"Redujo el tiempo de respuesta.","evidence":"Redujo el tiempo de respuesta."}]}
                """), "Ana Ruiz\nRedujo el tiempo de respuesta.");
        assertFalse(draft.contains("9 equipos"));
        assertFalse(draft.contains("90%"));
        assertFalse(draft.contains("Creó un equipo"));
        assertTrue(draft.contains("- Redujo el tiempo de respuesta."));
    }

    @Test
    void baseDraftPreservesSourceAndDetectedSkills() {
        assertEquals("HABILIDADES DETECTADAS\nJava\n\nHOJA DE VIDA\nAna\nJava\n",
                ResumeCoach.baseDraft("Ana\r\nJava", List.of("Java")));
    }
}
