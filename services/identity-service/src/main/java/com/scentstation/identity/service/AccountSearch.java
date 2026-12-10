package com.scentstation.identity.service;

import com.scentstation.identity.dto.response.SearchPage;
import com.scentstation.identity.entity.Role;
import com.scentstation.identity.entity.User;
import jakarta.persistence.criteria.Predicate;
import java.util.ArrayList;
import java.util.Set;
import org.springframework.data.jpa.domain.Specification;

public record AccountSearch(String q, Role role, Boolean active, Boolean locked, Boolean pendingApproval) {
    Specification<User> within(Long tenantId) {
        String pattern = SearchPage.pattern(q);
        return (user, query, cb) -> {
            var filters = new ArrayList<Predicate>();
            if (tenantId != null) filters.add(cb.equal(user.get("tenantId"), tenantId));
            if (active != null) filters.add(cb.equal(user.get("active"), active));
            if (locked != null) filters.add(cb.equal(user.get("locked"), locked));
            if (pendingApproval != null) filters.add(cb.equal(user.get("pendingApproval"), pendingApproval));
            if (role != null) {
                filters.add(cb.isMember(role.name(), user.<Set<String>>get("roles")));
            }
            if (pattern != null) {
                filters.add(cb.or(cb.like(cb.lower(user.get("username")), pattern, '!'),
                    cb.like(cb.lower(user.get("email")), pattern, '!'),
                    cb.like(cb.lower(user.get("fullName")), pattern, '!')));
            }
            return cb.and(filters.toArray(Predicate[]::new));
        };
    }
}
