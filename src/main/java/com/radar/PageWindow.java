package com.radar;

import java.util.List;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

record PageWindow(int limit, int offset) {
    static final String DEFAULT = "50";
    static final int MAX_LIMIT = 100;

    PageWindow {
        if (limit < 1 || limit > MAX_LIMIT || offset < 0 || offset > 100_000) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Paginación inválida.");
        }
    }

    <T> List<T> slice(List<T> rows) {
        int from = Math.min(offset, rows.size());
        return rows.subList(from, Math.min(from + limit, rows.size()));
    }
}
