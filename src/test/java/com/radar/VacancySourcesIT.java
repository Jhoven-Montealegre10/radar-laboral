package com.radar;

import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.core.env.StandardEnvironment;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.transaction.support.TransactionTemplate;
import com.fasterxml.jackson.databind.ObjectMapper;

import static org.junit.jupiter.api.Assertions.*;

class VacancySourcesIT {
    @Test
    void sharesPublicVacanciesAcrossSourcesAndRetiresOnlyTheLastListing() {
        var datasource = new DriverManagerDataSource(System.getenv("RADAR_TEST_JDBC_URL"), "radar",
                System.getenv("RADAR_TEST_DB_PASSWORD"));
        var db = new JdbcTemplate(datasource);
        var importer = new VacancySources(db, new TransactionTemplate(new DataSourceTransactionManager(datasource)),
                new StandardEnvironment(), new ObjectMapper());
        String description = "Desarrollo Java y Spring Boot con PostgreSQL y responsabilidad de mantener servicios productivos.";
        var a = new VacancySources.Job("Desarrollador Java de control", "Empresa de control", "Bogotá",
                description, "https://empleo.example/trabajo/123?utm_source=linkedin");
        var b = new VacancySources.Job(a.title(), a.company(), a.location(), a.description(),
                "https://otro.example/jobs/912?utm_source=indeed");

        assertEquals(1, importer.replace("LINKEDIN", List.of(a, a)));
        assertEquals(1, importer.replace("INDEED", List.of(b)));
        assertEquals(1, db.queryForObject("select count(*) from vacancies where title=? and active", Integer.class, a.title()));
        assertEquals(2, db.queryForObject("""
                select count(*) from vacancy_sources s join vacancies v on v.id=s.vacancy_id
                where v.title=? and s.active
                """, Integer.class, a.title()));

        importer.replace("LINKEDIN", List.of());
        assertEquals("https://otro.example/jobs/912", db.queryForObject(
                "select url from vacancies where title=? and active", String.class, a.title()));
        assertEquals(1, db.queryForObject("select count(*) from vacancies where title=? and active", Integer.class, a.title()));
        importer.replace("INDEED", List.of());
        assertEquals(0, db.queryForObject("select count(*) from vacancies where title=? and active", Integer.class, a.title()));
    }
}
