package com.scentstation.identity.dto.response;

import java.util.List;
import java.util.Locale;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

public record SearchPage<T>(List<T> items, int page, int size, long totalElements, int totalPages) {
    public static <T> SearchPage<T> from(Page<T> page) {
        return new SearchPage<>(page.getContent(), page.getNumber(), page.getSize(),
            page.getTotalElements(), page.getTotalPages());
    }

    public static PageRequest request(int page, int size, String... sort) {
        if (page < 0 || size < 1 || size > 100 || (long) page * size > Integer.MAX_VALUE) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Invalid page or size");
        }
        return PageRequest.of(page, size, Sort.by(Sort.Direction.DESC, sort));
    }

    public static String pattern(String query) {
        if (query == null || query.isBlank()) return null;
        String value = query.strip().toLowerCase(Locale.ROOT);
        if (value.length() > 100) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Search text exceeds 100 characters");
        }
        return "%" + value.replace("!", "!!").replace("%", "!%").replace("_", "!_") + "%";
    }
}
