package com.radar;

import static org.junit.jupiter.api.Assertions.*;
import java.util.List;
import java.util.stream.LongStream;
import org.junit.jupiter.api.Test;

class DailySearchTest {
    @Test
    void restrictsRecommendationsToConfiguredSourcesAndStrongMatches() {
        var trusted = match(1, "GH:example", 40);
        var partner = match(4, "INDEED", 60);
        assertEquals(List.of(trusted, partner), DailySearch.shortlist(List.of(
                match(2, "MANUAL", 100), match(3, "GH:example", 39), trusted, partner)));
    }

    @Test
    void capsTheDailyListAtForty() {
        var matches = LongStream.rangeClosed(1, 50).mapToObj(id -> match(id, "GH:example", 80)).toList();
        assertEquals(matches.subList(0, 40), DailySearch.shortlist(matches));
    }

    private WorkspaceApi.Match match(long id, String source, int score) {
        return new WorkspaceApi.Match(id, "Java", "Empresa", "Remoto", "", "https://example.com", source, List.of("Java"), score);
    }
}
