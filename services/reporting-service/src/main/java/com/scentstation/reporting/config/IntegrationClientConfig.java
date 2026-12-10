package com.scentstation.reporting.config;

import com.scentstation.reporting.client.ClientHttpFactory;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpHeaders;
import org.springframework.web.client.RestClient;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;

@Configuration
public class IntegrationClientConfig {

    @Bean
    RestClient.Builder reportingRestClientBuilder() {
        return RestClient.builder()
                .requestFactory(ClientHttpFactory.defaultRequestFactory())
                .requestInterceptor((request, body, execution) -> {
                    if (!request.getHeaders().containsKey(HttpHeaders.AUTHORIZATION)
                            && !request.getHeaders().containsKey("X-Internal-Service-Key")) {
                        var attrs = RequestContextHolder.getRequestAttributes();
                        if (attrs instanceof ServletRequestAttributes servletAttrs) {
                            String auth = servletAttrs.getRequest().getHeader(HttpHeaders.AUTHORIZATION);
                            if (auth != null && !auth.isBlank()) {
                                request.getHeaders().set(HttpHeaders.AUTHORIZATION, auth);
                            }
                        }
                    }
                    return execution.execute(request, body);
                });
    }
}
