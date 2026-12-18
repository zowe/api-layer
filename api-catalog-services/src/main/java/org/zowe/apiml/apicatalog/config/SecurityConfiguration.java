/*
 * This program and the accompanying materials are made available under the terms of the
 * Eclipse Public License v2.0 which accompanies this distribution, and is available at
 * https://www.eclipse.org/legal/epl-v20.html
 *
 * SPDX-License-Identifier: EPL-2.0
 *
 * Copyright Contributors to the Zowe Project.
 */

package org.zowe.apiml.apicatalog.config;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.apache.commons.lang3.ArrayUtils;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.annotation.Order;
import org.springframework.core.io.buffer.DataBuffer;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.security.authentication.ReactiveAuthenticationManager;
import org.springframework.security.config.annotation.method.configuration.EnableReactiveMethodSecurity;
import org.springframework.security.config.annotation.web.reactive.EnableWebFluxSecurity;
import org.springframework.security.config.web.server.SecurityWebFiltersOrder;
import org.springframework.security.config.web.server.ServerHttpSecurity;
import org.springframework.security.web.server.SecurityWebFilterChain;
import org.springframework.security.web.server.ServerAuthenticationEntryPoint;
import org.springframework.security.web.server.context.NoOpServerSecurityContextRepository;
import org.springframework.security.web.server.header.XFrameOptionsServerHttpHeadersWriter;
import org.springframework.security.web.server.util.matcher.ServerWebExchangeMatchers;
import org.springframework.util.AntPathMatcher;
import org.springframework.web.server.WebFilter;
import org.zowe.apiml.constants.ApimlConstants;
import org.zowe.apiml.message.api.ApiMessageView;
import org.zowe.apiml.message.core.MessageService;
import org.zowe.apiml.security.common.config.SafSecurityConfigurationProperties;
import reactor.core.publisher.Mono;

import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.util.stream.Stream;

import static org.apache.hc.core5.http.HttpStatus.SC_UNAUTHORIZED;

/**
 * Main configuration class of Spring web security for Api Catalog
 * binds authentication managers
 * configures ignores for static content
 * adds endpoints and secures them
 * adds security filters
 */
@Slf4j
@Configuration
@EnableWebFluxSecurity
@RequiredArgsConstructor
@EnableReactiveMethodSecurity
@EnableConfigurationProperties(SafSecurityConfigurationProperties.class)
public class SecurityConfiguration {

    private static final String APIDOC_ROUTES = "/apidoc/**";
    private static final String STATIC_REFRESH_ROUTE = "/static-api/refresh";
    private static final String APPLICATION_HEALTH = "/application/health";


    @Value("${apiml.security.ssl.verifySslCertificatesOfServices:true}")
    private boolean verifySslCertificatesOfServices;



    private String[] getFullUrls(String... baseUrl) {
        String prefix = "/apicatalog/api/v1";
        for (int i = 0; i < baseUrl.length; i++) {
            baseUrl[i] = prefix + baseUrl[i];
        }
        return baseUrl;
    }

    /**
     * Default filter chain to protect all routes with MF credentials.
     */
    @Bean
    @Order(7)
    SecurityWebFilterChain webSecurityCustomizer(
        ServerHttpSecurity http,
        ServerAuthenticationEntryPoint serverAuthenticationEntryPoint
    ) {
        return baseConfiguration(http, serverAuthenticationEntryPoint)
            .securityMatcher(ServerWebExchangeMatchers.pathMatchers(HttpMethod.GET,
                ArrayUtils.addAll(getFullUrls(
                    "",
                    "/",
                    "/static/**",
                    "/favicon.ico",
                    "/v3/api-docs",
                    "/index.html",
                    "/application/info",
                    "/oidc/provider"
                ), "/")))
            .authorizeExchange(authorizeExchangeSpec -> authorizeExchangeSpec.anyExchange().permitAll())
            .build();
    }

    private ServerHttpSecurity baseConfiguration(
        ServerHttpSecurity http,
        ServerAuthenticationEntryPoint serverAuthenticationEntryPoint,
        WebFilter... webFiltersAuthorization
    ) {
        var antMatcher = new AntPathMatcher();

        http
            .csrf(ServerHttpSecurity.CsrfSpec::disable)

            .securityContextRepository(NoOpServerSecurityContextRepository.getInstance())
            .formLogin(ServerHttpSecurity.FormLoginSpec::disable)
            .httpBasic(ServerHttpSecurity.HttpBasicSpec::disable)

            .headers(httpSecurityHeadersConfigurer ->
                httpSecurityHeadersConfigurer.hsts(ServerHttpSecurity.HeaderSpec.HstsSpec::disable)
                    .frameOptions(spec -> spec.mode(XFrameOptionsServerHttpHeadersWriter.Mode.SAMEORIGIN))
                    .contentSecurityPolicy(csp -> csp
                        .policyDirectives("default-src 'self'; script-src 'self' 'unsafe-inline'; style-src 'self' 'unsafe-inline'; font-src 'self' data:; img-src 'self' data:; connect-src 'self'; frame-ancestors 'self';")
                    )
            )
            .exceptionHandling(exceptionHandlingSpec -> exceptionHandlingSpec
                .authenticationEntryPoint((exchange, exception) -> {
                    String requestedPath = exchange.getRequest().getPath().toString();
                    log.debug("Unauthorized access to '{}' endpoint", requestedPath);

                    if (Stream.of(getFullUrls(
                        "/application/**",
                        APIDOC_ROUTES,
                        STATIC_REFRESH_ROUTE
                    )).anyMatch(pattern -> antMatcher.match(pattern, requestedPath))
                    ) {
                        exchange.getResponse().getHeaders().add(HttpHeaders.WWW_AUTHENTICATE, ApimlConstants.BASIC_AUTHENTICATION_PREFIX);
                    }

                    return serverAuthenticationEntryPoint.commence(exchange, exception);
                })
            );

        Stream.of(webFiltersAuthorization).forEach(webFilter -> http.addFilterBefore(webFilter, SecurityWebFiltersOrder.AUTHENTICATION));

        return http;
    }

    @Bean
    ReactiveAuthenticationManager reactiveAuthenticationManager() {
        return Mono::just;
    }

    @Bean
    ServerAuthenticationEntryPoint serverAuthenticationEntryPoint(
        MessageService messageService,
        ObjectMapper mapper
    ) {
        return (exchange, authenticationException) -> {
            try {
                var path = URLDecoder.decode(String.valueOf(exchange.getRequest().getPath()), StandardCharsets.UTF_8);
                ApiMessageView message = messageService.createMessage("org.zowe.apiml.security.login.invalidCredentials", path).mapToView();
                DataBuffer buffer = exchange.getResponse().bufferFactory().wrap(mapper.writeValueAsBytes(message));
                exchange.getResponse().setRawStatusCode(SC_UNAUTHORIZED);
                exchange.getResponse().getHeaders().setContentType(MediaType.APPLICATION_JSON);
                return exchange.getResponse().writeWith(Mono.just(buffer));
            } catch (JsonProcessingException e) {
                throw new IllegalStateException("Cannot serialize the error message about invalid credentials", e);
            }
        };
    }

}
