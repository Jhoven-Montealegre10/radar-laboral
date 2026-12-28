package com.radar;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.List;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class SearchRankingTest {
    private final ObjectMapper json = new ObjectMapper();

    @Test
    void appliesACompleteOrderingWithoutChangingAnyMatch() throws Exception {
        var first = job(1);
        var second = job(2);
        assertEquals(List.of(second, first), SearchRanking.applyOrder(List.of(first, second), json.readTree("[2,1]")));
    }

    @Test
    void keepsTheLocalOrderWhenTheModelAddsOmitsOrRepeatsVacancies() throws Exception {
        var jobs = List.of(job(1), job(2));
        for (String ids : List.of("[1,3]", "[1]", "[1,1]", "[2.0,1]", "[\"2\",1]")) {
            assertSame(jobs, SearchRanking.applyOrder(jobs, json.readTree(ids)));
        }
    }

    private WorkspaceApi.Match job(long id) {
        return new WorkspaceApi.Match(id, "Java", "Empresa", "Remoto", "", "https://example.com", "GH:test", List.of("Java"), 60);
    }
}
