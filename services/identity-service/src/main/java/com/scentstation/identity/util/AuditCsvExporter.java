package com.scentstation.identity.util;

import com.scentstation.identity.entity.AuditEvent;
import com.scentstation.identity.service.AuditSearch;
import com.scentstation.identity.service.AuditService;
import org.springframework.stereotype.Service;

/** Bounded export of one filtered page. Excludes before/after payloads. */
@Service
public class AuditCsvExporter {
    private final AuditService audit;

    public AuditCsvExporter(AuditService audit) { this.audit = audit; }

    public String export(Long tenantId, AuditSearch filters, int page, int size) {
        var rows = audit.search(tenantId, filters, page, size);
        StringBuilder csv = new StringBuilder("\uFEFFid,occurredAt,actorId,tenantId,action,targetType,targetId,outcome\r\n");
        for (AuditEvent event : rows.items()) {
            Object[] values = {event.getId(), event.getOccurredAt(), event.getActorId(),
                event.getTenantId(), event.getAction(), event.getTargetType(), event.getTargetId(), event.getOutcome()};
            for (int j = 0; j < values.length; j++) {
                if (j > 0) csv.append(',');
                csv.append(cell(values[j]));
            }
            csv.append("\r\n");
        }
        return csv.toString();
    }

    static String cell(Object value) {
        String text = value == null ? "" : value.toString();
        String stripped = text.stripLeading();
        // Prevent spreadsheet formula execution, including leading whitespace/control characters.
        if (!stripped.isEmpty() && "=+-@".indexOf(stripped.charAt(0)) >= 0
                || !text.isEmpty() && (text.charAt(0) == '\t' || text.charAt(0) == '\r' || text.charAt(0) == '\n')) {
            text = "'" + text;
        }
        return "\"" + text.replace("\"", "\"\"") + "\"";
    }
}
