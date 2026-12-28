package com.radar;

import static com.radar.SearchFilters.*;
import static org.junit.jupiter.api.Assertions.*;
import java.util.Set;
import org.junit.jupiter.api.Test;
import org.springframework.web.server.ResponseStatusException;

class SearchFiltersTest {
    @Test
    void matchesIntersectingMonthlyRangesInTheSameCurrency() {
        var preference = options(2_000_000, 4_000_000, Currency.COP, null, null, null, null);
        assertTrue(matches(preference, options(4_000_000, 5_000_000, Currency.COP, null, null, null, null)));
        assertFalse(matches(preference, options(4_000_001, 5_000_000, Currency.COP, null, null, null, null)));
        assertFalse(matches(preference, options(2_000_000, 4_000_000, Currency.USD, null, null, null, null)));
        assertFalse(matches(preference, EMPTY));
    }

    @Test
    void combinesGroupsWithAndAndSelectionsWithinEachGroupWithOr() {
        var preference = options(null, null, null, Set.of(Contract.SERVICES, Contract.PERMANENT),
                Set.of(Schedule.REMOTE, Schedule.HYBRID), Set.of(Language.ENGLISH), Set.of(Market.CO, Market.ES));
        var eligible = options(null, null, null, Set.of(Contract.PERMANENT),
                Set.of(Schedule.HYBRID), Set.of(Language.ENGLISH), Set.of(Market.ES));
        assertTrue(matches(preference, eligible));
        assertFalse(matches(preference, options(null, null, null, eligible.contracts(),
                eligible.schedules(), Set.of(Language.SPANISH), eligible.markets())));
        assertFalse(matches(preference, options(null, null, null, Set.of(Contract.PROJECT),
                eligible.schedules(), eligible.languages(), eligible.markets())));
        assertFalse(matches(preference, options(null, null, null, eligible.contracts(),
                Set.of(Schedule.HOURLY), eligible.languages(), eligible.markets())));
    }

    @Test
    void handlesWorldwideAndLatinAmericaWithoutAssumingRemoteMeansWorldwide() {
        var latinAmerica = options(null, null, null, null, null, null, Set.of(Market.LATAM));
        var colombia = options(null, null, null, null, null, null, Set.of(Market.CO));
        var world = options(null, null, null, null, null, null, Set.of(Market.WORLD));
        assertTrue(matches(latinAmerica, withLocation(EMPTY, "Bogotá, Colombia · Híbrido")));
        assertTrue(matches(colombia, withLocation(EMPTY, "Remote · Latin America")));
        assertFalse(matches(colombia, withLocation(EMPTY, "Remote")));
        assertTrue(matches(colombia, withLocation(EMPTY, "Remote worldwide")));
        assertFalse(matches(colombia, withLocation(EMPTY, "Remote · United States")));
        assertTrue(matches(world, EMPTY));
        assertFalse(matches(latinAmerica, withLocation(EMPTY, "Madrid, España")));
    }

    @Test
    void explicitEmployerFactsOverrideLocationHints() {
        var confirmed = options(null, null, null, null, Set.of(Schedule.ONSITE), null, Set.of(Market.PE));
        assertEquals(confirmed, withLocation(confirmed, "Remote · Colombia"));
        assertTrue(matches(EMPTY, EMPTY));
    }

    @Test
    void validatesSalaryPairsAndDoesNotRequireAnOptionalSalary() {
        assertDoesNotThrow(EMPTY::validate);
        assertThrows(ResponseStatusException.class, () -> options(4, 3, Currency.COP, null, null, null, null).validate());
        assertThrows(ResponseStatusException.class, () -> options(2, null, Currency.COP, null, null, null, null).validate());
        assertThrows(ResponseStatusException.class, () -> options(2, 4, null, null, null, null, null).validate());
    }

    private static Options options(Integer min, Integer max, Currency currency, Set<Contract> contracts,
                                   Set<Schedule> schedules, Set<Language> languages, Set<Market> markets) {
        return new Options(min, max, currency, contracts, schedules, languages, markets);
    }
}
