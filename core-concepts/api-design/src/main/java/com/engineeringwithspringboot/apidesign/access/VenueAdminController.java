package com.engineeringwithspringboot.apidesign.access;

import com.engineeringwithspringboot.apidesign.catalog.Catalog;
import com.engineeringwithspringboot.apidesign.errors.ApiException;
import com.engineeringwithspringboot.apidesign.security.Caller;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import java.math.BigDecimal;
import java.net.URI;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Map;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

/** Episode 8: what venue managers and reporting partners do. */
@RestController
class VenueAdminController {

    record NewEvent(@NotBlank String name, @NotNull OffsetDateTime startsAt) {
    }

    record Sales(long venueId, long bookings, long seats, BigDecimal revenue) {
    }

    private final Catalog catalog;
    private final JdbcClient jdbc;
    private final Policies policies;

    VenueAdminController(Catalog catalog, JdbcClient jdbc, Policies policies) {
        this.catalog = catalog;
        this.jdbc = jdbc;
        this.policies = policies;
    }

    @PostMapping("/venues/{venueId}/events")
    ResponseEntity<Map<String, Object>> createEvent(@PathVariable long venueId, @Valid @RequestBody NewEvent event,
                                                    HttpServletRequest http) {
        var venue = catalog.venue(venueId);
        if (!policies.of(http).mayCreateEventAt(Caller.current(), venue)) throw ApiException.forbidden();
        long id = catalog.createEvent(venueId, event.name(), event.startsAt());
        return ResponseEntity.created(URI.create("/events/" + id)).body(Map.of("id", id, "venueId", venueId));
    }

    @GetMapping("/venues/{venueId}/sales")
    Sales sales(@PathVariable long venueId, HttpServletRequest http) {
        var venue = catalog.venue(venueId);
        if (!policies.of(http).mayReadSalesOf(Caller.current(), venue)) throw ApiException.forbidden();
        return sales().stream().filter(s -> s.venueId() == venueId).findFirst()
                .orElse(new Sales(venueId, 0, 0, BigDecimal.ZERO));
    }

    /** Confirmed sales per venue, no personal data: for reporting partners (API key) and admins. */
    @GetMapping("/reports/sales")
    List<Sales> report(HttpServletRequest http) {
        if (!policies.of(http).mayReadReports(Caller.current())) throw ApiException.forbidden();
        return sales();
    }

    private List<Sales> sales() {
        return jdbc.sql("""
                SELECT e.venue_id, count(*) AS bookings, coalesce(sum(b.quantity), 0) AS seats,
                       coalesce(sum(b.total), 0) AS revenue
                FROM bookings b JOIN events e ON e.id = b.event_id
                WHERE b.status = 'CONFIRMED'
                GROUP BY e.venue_id ORDER BY e.venue_id
                """).query(Sales.class).list();
    }
}
