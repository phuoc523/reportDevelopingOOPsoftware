package com.scentstation.identity.config;

import jakarta.servlet.http.HttpServletRequest;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import org.springdoc.core.properties.SwaggerUiConfigProperties;
import org.springdoc.core.properties.SwaggerUiConfigParameters;
import org.springdoc.core.properties.SwaggerUiOAuthProperties;
import org.springdoc.core.providers.ObjectMapperProvider;
import org.springdoc.webmvc.ui.SwaggerIndexPageTransformer;
import org.springdoc.webmvc.ui.SwaggerIndexTransformer;
import org.springdoc.webmvc.ui.SwaggerWelcomeCommon;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.io.Resource;
import org.springframework.web.servlet.resource.ResourceTransformerChain;
import org.springframework.web.servlet.resource.TransformedResource;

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
        return new SwaggerIndexPageTransformer(
                config, oauth, configParameters, welcome, objectMapperProvider) {
            @Override
            public Resource transform(
                    HttpServletRequest request,
                    Resource resource,
                    ResourceTransformerChain transformerChain) throws IOException {
                Resource transformed = super.transform(request, resource, transformerChain);
                if (!"index.html".equals(resource.getFilename())) {
                    return transformed;
                }

                String html;
                try (var input = transformed.getInputStream()) {
                    html = new String(input.readAllBytes(), StandardCharsets.UTF_8);
                }
                int headEnd = html.indexOf("</head>");
                if (headEnd < 0) {
                    throw new IOException("Swagger UI index.html is missing its closing head tag.");
                }
                String timedHtml = html.substring(0, headEnd) + FETCH_TIMEOUT_SCRIPT + html.substring(headEnd);
                return new TransformedResource(transformed, timedHtml.getBytes(StandardCharsets.UTF_8));
            }
        };
    }
}
