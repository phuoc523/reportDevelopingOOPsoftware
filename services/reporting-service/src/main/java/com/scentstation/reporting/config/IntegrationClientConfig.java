package com.scentstation.reporting.config;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpHeaders;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.web.client.RestClient;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;

import java.net.http.HttpClient;
import java.time.Duration;

@Configuration
public class IntegrationClientConfig {

    @Bean
    RestClient.Builder reportingRestClientBuilder() {
        HttpClient httpClient = HttpClient.newBuilder()
                .connectTimeout(Duration.ofSeconds(3))
                .build();
        JdkClientHttpRequestFactory requestFactory = new JdkClientHttpRequestFactory(httpClient);
        requestFactory.setReadTimeout(Duration.ofSeconds(5));
        return RestClient.builder()
                .requestFactory(requestFactory)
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
