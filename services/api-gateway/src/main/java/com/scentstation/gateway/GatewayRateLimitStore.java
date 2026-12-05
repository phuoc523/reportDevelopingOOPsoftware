package com.scentstation.gateway;

import java.time.Duration;
import reactor.core.publisher.Mono;

// TV1: Trừu tượng hóa hợp đồng lưu bộ đếm, tách filter khỏi implementation Redis.
public interface GatewayRateLimitStore {
    Mono<Long> increment(String key, Duration window);
}
