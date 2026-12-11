package com.scentstation.identity.service;

import com.scentstation.identity.entity.AuditEvent;

import com.scentstation.identity.dto.response.SearchPage;
import jakarta.persistence.criteria.Predicate;
import java.time.Instant;
import java.util.ArrayList;
import org.springframework.data.jpa.domain.Specification;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

public record AuditSearch(String q, String action, String outcome, String targetType, Long actorId,
    @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) Instant from,
    @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) Instant to) {
    Specification<AuditEvent> within(Long tenantId) {
        if (from != null && to != null && !from.isBefore(to)) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Expected from before to");
        }
        String pattern = SearchPage.pattern(q);
        return (event, query, cb) -> {
            var filters = new ArrayList<Predicate>();
            if (tenantId != null) filters.add(cb.equal(event.get("tenantId"), tenantId));
            if (actorId != null) filters.add(cb.equal(event.get("actorId"), actorId));
            if (action != null) filters.add(cb.equal(event.get("action"), action));
            if (outcome != null) filters.add(cb.equal(event.get("outcome"), outcome));
            if (targetType != null) filters.add(cb.equal(event.get("targetType"), targetType));
            if (from != null) filters.add(cb.greaterThanOrEqualTo(event.get("occurredAt"), from));
            if (to != null) filters.add(cb.lessThan(event.get("occurredAt"), to));
            if (pattern != null) {
                filters.add(cb.or(cb.like(cb.lower(event.get("action")), pattern, '!'),
                    cb.like(cb.lower(event.get("targetType")), pattern, '!'),
                    cb.like(cb.lower(event.get("targetId")), pattern, '!')));
            }
            return cb.and(filters.toArray(Predicate[]::new));
        };
    }
}
