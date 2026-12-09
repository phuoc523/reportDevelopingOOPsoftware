package com.scentstation.gateway;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import org.springdoc.core.properties.SwaggerUiConfigParameters;
import org.springdoc.core.properties.SwaggerUiConfigProperties;
import org.springdoc.core.properties.SwaggerUiOAuthProperties;
import org.springdoc.core.providers.ObjectMapperProvider;
import org.springdoc.webflux.ui.SwaggerIndexPageTransformer;
import org.springdoc.webflux.ui.SwaggerIndexTransformer;
import org.springdoc.webflux.ui.SwaggerWelcomeCommon;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.io.Resource;
import org.springframework.web.reactive.resource.ResourceTransformerChain;
import org.springframework.web.reactive.resource.TransformedResource;
import org.springframework.web.server.ServerWebExchange;
import reactor.core.publisher.Mono;
import reactor.core.scheduler.Schedulers;

@Configuration
public class SwaggerTimeoutConfiguration {
    private static final String FETCH_TIMEOUT_SCRIPT =
            "<script>(()=>{const f=window.fetch.bind(window);window.fetch=(input,init={})=>{"
                    + "const c=new AbortController();const t=setTimeout(()=>c.abort(),30000);"
                    + "const s=init.signal;const a=()=>c.abort();if(s){if(s.aborted)c.abort();"
                    + "else s.addEventListener('abort',a,{once:true});}"
                    + "return f(input,{...init,signal:c.signal}).finally(()=>{clearTimeout(t);"
                    + "if(s)s.removeEventListener('abort',a);});};})();</script>";

    @Bean
    SwaggerIndexTransformer swaggerIndexTransformer(
            SwaggerUiConfigProperties config,
            SwaggerUiConfigParameters configParameters,
            SwaggerUiOAuthProperties oauth,
            SwaggerWelcomeCommon welcome,
            ObjectMapperProvider objectMapperProvider) {
        return new SwaggerIndexPageTransformer(config, oauth, configParameters, welcome, objectMapperProvider) {
            @Override
            public Mono<Resource> transform(
                    ServerWebExchange exchange,
                    Resource resource,
                    ResourceTransformerChain transformerChain) {
                return super.transform(exchange, resource, transformerChain)
                        .flatMap(transformed -> {
                            if (!"index.html".equals(resource.getFilename())) {
                                return Mono.just(transformed);
                            }
                            return Mono.fromCallable(() -> addTimeoutScript(transformed))
                                    .subscribeOn(Schedulers.boundedElastic());
                        });
            }
        };
    }

    private Resource addTimeoutScript(Resource resource) throws IOException {
        String html;
        try (var input = resource.getInputStream()) {
            html = new String(input.readAllBytes(), StandardCharsets.UTF_8);
        }
        int headEnd = html.indexOf("</head>");
        if (headEnd < 0) {
            throw new IOException("Swagger UI index.html is missing its closing head tag.");
        }
        String timedHtml = html.substring(0, headEnd) + FETCH_TIMEOUT_SCRIPT + html.substring(headEnd);
        return new TransformedResource(resource, timedHtml.getBytes(StandardCharsets.UTF_8));
    }
}
