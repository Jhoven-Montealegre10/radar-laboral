package com.radar;

import java.util.List;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

@RestController
@RequestMapping("/api/admin/observability")
class ObservabilityApi {
    private final OperationsMonitor monitor;

    ObservabilityApi(OperationsMonitor monitor) {
        this.monitor = monitor;
    }

    record Snapshot(boolean mailConfigured, List<OperationsMonitor.Incident> incidents) {}

    @GetMapping
    Snapshot snapshot(@RequestParam(defaultValue="25") int limit, @RequestParam(defaultValue="0") int offset) {
        return new Snapshot(monitor.mailConfigured(), monitor.recent(new PageWindow(limit, offset)));
    }

    @PostMapping("/test")
    @ResponseStatus(HttpStatus.ACCEPTED)
    void test() {
        if (!monitor.mailConfigured()) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Configura SMTP para enviar alertas.");
        }
        monitor.queueTest();
    }
}
