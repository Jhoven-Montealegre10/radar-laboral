package com.radar;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.EnumSet;
import java.util.Set;
import java.util.regex.Pattern;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

@Service
class SearchFilters {
    enum Currency { COP, USD, EUR }
    enum Contract { SERVICES, PERMANENT, PROJECT, FIXED_TERM }
    enum Schedule { REMOTE, HYBRID, ONSITE, HOURLY }
    enum Language { SPANISH, ENGLISH }
    enum Market { WORLD, LATAM, CO, US, ES, MX, AR, CL, PE, BR, OTHER }

    record Options(Integer salaryMin, Integer salaryMax, Currency currency, Set<Contract> contracts,
                   Set<Schedule> schedules, Set<Language> languages, Set<Market> markets) {
        Options {
            contracts = copy(contracts);
            schedules = copy(schedules);
            languages = copy(languages);
            markets = copy(markets);
        }

        private static <T> Set<T> copy(Set<T> values) {
            return values == null ? Set.of() : Set.copyOf(values);
        }

        void validate() {
            boolean hasSalary = salaryMin != null || salaryMax != null;
            if (hasSalary && (salaryMin == null || salaryMax == null || currency == null ||
                    salaryMin < 1 || salaryMax < salaryMin || salaryMax > 1_000_000_000)) {
                throw new ResponseStatusException(HttpStatus.BAD_REQUEST,
                        "Indica un rango mensual válido y su moneda, o deja ambos montos vacíos.");
            }
        }
    }

    static final Options EMPTY = new Options(null, null, null, null, null, null, null);
    private static final Set<Market> LATAM = EnumSet.of(Market.CO, Market.MX, Market.AR, Market.CL, Market.PE, Market.BR);
    private final ObjectMapper mapper;
    private final JdbcTemplate db;

    SearchFilters(ObjectMapper mapper, JdbcTemplate db) {
        this.mapper = mapper;
        this.db = db;
    }

    Options read(String json) {
        if (json == null) return EMPTY;
        try {
            return mapper.readValue(json, Options.class);
        } catch (JsonProcessingException exception) {
            throw new IllegalStateException("No se pudieron leer los filtros guardados.", exception);
        }
    }

    String write(Options options) {
        if (options == null) return "{}";
        options.validate();
        try {
            return mapper.writeValueAsString(options);
        } catch (JsonProcessingException exception) {
            throw new IllegalStateException("No se pudieron guardar los filtros.", exception);
        }
    }

    boolean eligible(long profile, long vacancy) {
        return db.query("""
                select p.search_filters::text,v.search_facts::text,v.location
                from profiles p cross join vacancies v where p.id=? and v.id=?
                """, (rs, index) -> matches(read(rs.getString(1)), withLocation(read(rs.getString(2)), rs.getString(3))),
                profile, vacancy).stream().findFirst().orElse(false);
    }

    static boolean matches(Options wanted, Options offer) {
        if (wanted.salaryMin() != null && (offer.salaryMin() == null || offer.salaryMax() == null
                || wanted.currency() != offer.currency() || wanted.salaryMin() > offer.salaryMax()
                || wanted.salaryMax() < offer.salaryMin())) return false;
        return overlaps(wanted.contracts(), offer.contracts())
                && overlaps(wanted.schedules(), offer.schedules())
                && overlaps(wanted.languages(), offer.languages())
                && marketMatches(wanted.markets(), offer.markets());
    }

    private static boolean marketMatches(Set<Market> wanted, Set<Market> offer) {
        if (wanted.isEmpty() || wanted.contains(Market.WORLD) || offer.contains(Market.WORLD)) return true;
        if (!java.util.Collections.disjoint(wanted, offer)) return true;
        return (wanted.contains(Market.LATAM) && !java.util.Collections.disjoint(LATAM, offer))
                || (offer.contains(Market.LATAM) && !java.util.Collections.disjoint(wanted, LATAM));
    }

    private static <T> boolean overlaps(Set<T> wanted, Set<T> offer) {
        return wanted.isEmpty() || !java.util.Collections.disjoint(wanted, offer);
    }

    static Options withLocation(Options facts, String location) {
        Set<Market> markets = facts.markets().isEmpty() ? marketsFromLocation(location) : facts.markets();
        Set<Schedule> schedules = facts.schedules().isEmpty() ? schedulesFromLocation(location) : facts.schedules();
        return new Options(facts.salaryMin(), facts.salaryMax(), facts.currency(), facts.contracts(),
                schedules, facts.languages(), markets);
    }

    private static Set<Market> marketsFromLocation(String location) {
        var result = EnumSet.noneOf(Market.class);
        addMarket(result, Market.CO, location, "Colombia|Bogot[aá]|Medell[ií]n");
        addMarket(result, Market.US, location, "Estados Unidos|United States|USA|U\\.S\\.A\\.");
        addMarket(result, Market.ES, location, "España|Spain|Madrid|Barcelona");
        addMarket(result, Market.MX, location, "M[eé]xico|Mexico City");
        addMarket(result, Market.AR, location, "Argentina|Buenos Aires");
        addMarket(result, Market.CL, location, "Chile");
        addMarket(result, Market.PE, location, "Per[uú]");
        addMarket(result, Market.BR, location, "Brasil|Brazil");
        addMarket(result, Market.LATAM, location, "LATAM|Latin America|Latinoam[eé]rica|Am[eé]rica Latina");
        if (result.isEmpty() && contains(location, "worldwide|anywhere in the world|todo el mundo|remoto global")) {
            result.add(Market.WORLD);
        }
        return result;
    }

    private static void addMarket(Set<Market> result, Market market, String location, String terms) {
        if (contains(location, terms)) result.add(market);
    }

    private static Set<Schedule> schedulesFromLocation(String location) {
        if (contains(location, "h[ií]brid[oa]|hybrid")) return Set.of(Schedule.HYBRID);
        if (contains(location, "presencial|on[- ]?site|in person")) return Set.of(Schedule.ONSITE);
        if (contains(location, "remot[oa]|remote")) return Set.of(Schedule.REMOTE);
        if (contains(location, "por horas|hourly")) return Set.of(Schedule.HOURLY);
        return Set.of();
    }

    private static boolean contains(String text, String terms) {
        return Pattern.compile("(?<![\\p{L}\\p{N}])(?:" + terms + ")(?![\\p{L}\\p{N}])",
                Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE).matcher(text).find();
    }
}
