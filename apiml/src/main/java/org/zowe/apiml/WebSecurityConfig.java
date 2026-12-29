/*
 * This program and the accompanying materials are made available under the terms of the
 * Eclipse Public License v2.0 which accompanies this distribution, and is available at
 * https://www.eclipse.org/legal/epl-v20.html
 *
 * SPDX-License-Identifier: EPL-2.0
 *
 * Copyright Contributors to the Zowe Project.
 */

package org.zowe.apiml;

import lombok.RequiredArgsConstructor;
import lombok.Setter;
import lombok.extern.slf4j.Slf4j;
import org.apache.commons.lang3.StringUtils;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.annotation.Order;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.security.authentication.*;
import org.springframework.security.config.annotation.method.configuration.EnableReactiveMethodSecurity;
import org.springframework.security.config.annotation.web.reactive.EnableWebFluxSecurity;
import org.springframework.security.config.web.server.SecurityWebFiltersOrder;
import org.springframework.security.config.web.server.ServerHttpSecurity;
import org.springframework.security.web.server.SecurityWebFilterChain;
import org.springframework.security.web.server.ServerAuthenticationEntryPoint;
import org.springframework.security.web.server.authentication.HttpStatusServerEntryPoint;
import org.springframework.security.web.server.authentication.logout.HttpStatusReturningServerLogoutSuccessHandler;
import org.springframework.security.web.server.authorization.AuthorizationContext;
import org.springframework.security.web.server.header.XFrameOptionsServerHttpHeadersWriter;
import org.springframework.security.web.server.util.matcher.AndServerWebExchangeMatcher;
import org.springframework.security.web.server.util.matcher.NegatedServerWebExchangeMatcher;
import org.springframework.security.web.server.util.matcher.OrServerWebExchangeMatcher;
import org.springframework.security.web.server.util.matcher.ServerWebExchangeMatcher;
import org.springframework.security.web.server.util.matcher.ServerWebExchangeMatcher.MatchResult;
import org.springframework.security.web.server.util.matcher.ServerWebExchangeMatchers;
import org.zowe.apiml.constants.ApimlConstants;
import org.zowe.apiml.filter.*;
import org.zowe.apiml.gateway.filters.security.AuthExceptionHandlerReactive;
import org.zowe.apiml.gateway.filters.security.TokenAuthFilter;
import org.zowe.apiml.gateway.mcp.McpAggregationController;
import org.zowe.apiml.gateway.mcp.McpProperties;
import org.zowe.apiml.gateway.mcp.McpUnauthorizedResponder;
import org.zowe.apiml.handler.FailedAuthenticationWebHandler;
import org.zowe.apiml.handler.LocalTokenProvider;
import org.zowe.apiml.mcp.ConditionalOnMcpEnabled;
import org.zowe.apiml.product.constants.CoreService;
import org.zowe.apiml.security.common.auth.saf.SafAuthorizationManager;
import org.zowe.apiml.security.common.auth.saf.SafResourceAccessVerifying;
import org.zowe.apiml.security.common.config.AuthConfigurationProperties;
import org.zowe.apiml.security.common.filter.CategorizeCertsWebFilter;
import org.zowe.apiml.security.common.token.OIDCProvider;
import org.zowe.apiml.security.common.util.X509Util;
import org.zowe.apiml.security.common.verify.CertificateValidator;
import org.zowe.apiml.util.HttpUtils;
import org.zowe.apiml.zaas.security.config.CompoundAuthProvider;
import org.zowe.apiml.zaas.security.login.x509.X509AuthenticationProvider;
import org.zowe.apiml.zaas.security.mapping.AuthenticationMapper;
import org.zowe.apiml.zaas.security.query.TokenAuthenticationProvider;
import reactor.core.publisher.Mono;

import java.util.Arrays;
import java.util.List;
import java.util.Set;

import static org.springframework.http.HttpMethod.*;
import static org.springframework.security.web.server.util.matcher.ServerWebExchangeMatchers.pathMatchers;
import static org.zowe.apiml.gateway.services.ServicesInfoController.SERVICES_FULL_URL;
import static org.zowe.apiml.gateway.services.ServicesInfoController.SERVICES_SHORT_URL;
import static org.zowe.apiml.gateway.mcp.McpPinsController.MCP_PINS_URL;
import static org.zowe.apiml.gateway.mcp.McpToolsController.MCP_SERVICES_URL;

@Configuration
@EnableWebFluxSecurity
@EnableReactiveMethodSecurity
@RequiredArgsConstructor
@Slf4j
public class WebSecurityConfig {

    private static final String CONTEXT_PATH = String.format("/%s", CoreService.GATEWAY.getServiceId());
    private static final String REGISTRY_PATH = CONTEXT_PATH + "/api/v1/registry";
    private static final String APPLICATION = "/application/**";
    private static final String APPLICATION_HEALTH = "/application/health";
    private static final String APPLICATION_INFO = "/application/info";
    private static final String APPLICATION_VERSION = "/application/version";
    private static final String APPLICATION_GW_VERSION = "/gateway/version";
    private static final String APPLICATION_GW_VERSION_ROUTE = "/gateway/api/v1/version";

    private final CompoundAuthProvider compoundAuthProvider;
    private final X509AuthenticationProvider x509AuthenticationProvider;
    private final LocalTokenProvider localTokenProvider;
    private final Set<String> publicKeyCertificatesBase64; // Base64 encoded public keys of APIML certificates
    private final CertificateValidator certificateValidator; // Service for validating certificates
    private final FailedAuthenticationWebHandler failedAuthenticationWebHandler;
    private final TokenAuthenticationProvider tokenAuthenticationProvider;
    private final HttpUtils httpUtils;

    @Setter(onMethod_ = {@Autowired(required = false)})
    private OIDCProvider oidcProvider;

    @Setter(onMethod_ = {@Autowired(required = false), @Qualifier("oidcMapper")})
    private AuthenticationMapper oidcMapper;

    @Value("${apiml.security.oidc.userIdField:sub}")
    private String oidcUserIdFieldPath;

    @Value("${apiml.health.protected:true}")
    private boolean isHealthEndpointProtected;

    @Value("${apiml.security.ssl.verifySslCertificatesOfServices:true}")
    private boolean verifySslCertificatesOfServices;

    @Value("${apiml.discovery.userid:#{null}}")
    private String discoveryUserid;

    @Value("${apiml.discovery.password:#{null}}")
    private char[] discoveryPassword;

    @Value("${apiml.service.port}")
    private int gatewayPort;

    @Value("${apiml.internal-discovery.port:10011}")
    private int internalDiscoveryPort;

    @Value("${apiml.security.oidc.enabled:false}")
    private boolean isOidcEnabled;

    private static final List<String> UNAUTHENTICATED_PATTERNS = List.of(
        "/eureka/css/**",
        "/eureka/js/**",
        "/eureka/fonts/**",
        "/eureka/images/**",
        "/favicon.ico"
    );

    private final ServerWebExchangeMatcher discoveryPortMatcher = exchange -> exchange.getRequest().getURI().getPort() == internalDiscoveryPort ? MatchResult.match() : MatchResult.notMatch();
    private final ServerWebExchangeMatcher isInUnauthenticatedPaths = pathMatchers(UNAUTHENTICATED_PATTERNS.toArray(new String[]{}));
    private final ServerWebExchangeMatcher notInUnauthenticatedPaths = new NegatedServerWebExchangeMatcher(isInUnauthenticatedPaths);

    @Bean
    SecurityWebFilterChain errorFilterChain(ServerHttpSecurity http) {
        return http
            .securityMatcher(pathMatchers("/error"))
            .authorizeExchange(exchanges -> exchanges.anyExchange().permitAll())
            .build();
    }

    /**
     * This chain is only applicable for the Discovery Service connector in the API ML modulith
     * Secures the /eureka/** API endpoints with an explicit exclusion for /eureka (homepage)
     *
     * @param http
     * @return
     */
    @Bean
    @Order(0)
    SecurityWebFilterChain discoveryServiceClientCertificateFilterChain(ServerHttpSecurity http) {
        http.csrf(ServerHttpSecurity.CsrfSpec::disable)
            .securityMatcher(new AndServerWebExchangeMatcher(
                discoveryPortMatcher,
                pathMatchers("/eureka/**"),
                notInUnauthenticatedPaths,
                exchange -> exchange.getRequest().getURI().getPath().startsWith("/eureka/") ? MatchResult.match() : MatchResult.notMatch() // Prevents matching /eureka (mapping for homepage in modulith)
            ))
            .authorizeExchange(authorizeExchangeSpec -> authorizeExchangeSpec.anyExchange().authenticated())
            .formLogin(ServerHttpSecurity.FormLoginSpec::disable);

        if (verifySslCertificatesOfServices) {
            http.httpBasic(ServerHttpSecurity.HttpBasicSpec::disable);
            return x509SecurityConfig(http).build();
        }

        http.httpBasic(basic -> basic.authenticationManager(eurekaReactiveAuthManager()));
        return http.build();
    }

    /**
     * This chain is only applicable for the Discovery Service connector in the API ML modulith
     * Secures the /discovery/** API endpoints
     *
     * @param http
     * @param authConfigurationProperties
     * @param authExceptionHandlerReactive
     * @return
     */
    @Bean
    @Order(1)
    SecurityWebFilterChain discoveryServiceBasicAuthOrTokenOrCertFilterChain(ServerHttpSecurity http,
                                                                             AuthConfigurationProperties authConfigurationProperties, AuthExceptionHandlerReactive authExceptionHandlerReactive) {
        http
            .securityMatcher(new AndServerWebExchangeMatcher(
                discoveryPortMatcher,
                notInUnauthenticatedPaths,
                pathMatchers("/discovery/**")
            ))
            .authorizeExchange(exchange -> exchange.anyExchange().authenticated())
            .httpBasic(ServerHttpSecurity.HttpBasicSpec::disable)
            .addFilterAfter(new TokenAuthFilter(localTokenProvider, authConfigurationProperties, authExceptionHandlerReactive), SecurityWebFiltersOrder.AUTHENTICATION)
            .addFilterAfter(new BasicLoginFilter(compoundAuthProvider, failedAuthenticationWebHandler), SecurityWebFiltersOrder.AUTHENTICATION);

        if (verifySslCertificatesOfServices) {
            return x509SecurityConfig(http).build();
        }
        return http.build();
    }

    /**
     * Set up the default x509 authentication mode. It verifies only trusted certificates such as server certs, without mapping
     */
    private ReactiveAuthenticationManager eurekaReactiveAuthManager() {
        return authentication -> {
            String principal = authentication.getName();
            Object credentials = authentication.getCredentials();
            String password = credentials != null ? credentials.toString() : null;
            if (isValidAuthentication(principal, password)) {
                return Mono.just(new UsernamePasswordAuthenticationToken(principal, null, List.of()));
            }
            return Mono.error(new BadCredentialsException("Invalid Eureka credentials"));
        };
    }

    private boolean isValidAuthentication(String principal, String password) {
        return StringUtils.isNotEmpty(discoveryUserid)
            && discoveryUserid.equals(principal)
            && discoveryPassword != null
            && password != null
            && Arrays.equals(discoveryPassword, password.toCharArray());
    }

    private ServerHttpSecurity x509SecurityConfig(ServerHttpSecurity http, boolean defaultExceptionHandler) {
        http
            .x509(x509 -> x509
                .principalExtractor(X509Util.x509PrincipalExtractor())
                .authenticationManager(X509Util.x509ReactiveAuthenticationManager())
            )
            .csrf(ServerHttpSecurity.CsrfSpec::disable);

        if (defaultExceptionHandler) {
            return http.exceptionHandling(exceptionHandlingSpec ->
                exceptionHandlingSpec.authenticationEntryPoint(new HttpStatusServerEntryPoint(HttpStatus.FORBIDDEN))
            );
        }
        return http;
    }

    private ServerHttpSecurity x509SecurityConfig(ServerHttpSecurity http) {
        return x509SecurityConfig(http, true);
    }

    private OIDCAuthFilter createOidcAuthFilter(AuthConfigurationProperties authConfigurationProperties) {
        List<String> fieldPath = Arrays.asList(oidcUserIdFieldPath.trim().split("\\."));
        return new OIDCAuthFilter(oidcProvider, oidcMapper, authConfigurationProperties, fieldPath);
    }

    /**
     * Adds the OIDC filter before AUTHENTICATION so it runs before TokenAuthFilter.
     * On successful OIDC validation the filter strips the token from the request,
     * preventing TokenAuthFilter from re-validating and rejecting it.
     */
    private ServerHttpSecurity addOidcFilterIfEnabled(ServerHttpSecurity http, AuthConfigurationProperties authConfigurationProperties) {
        if (isOidcEnabled) {
            http.addFilterBefore(createOidcAuthFilter(authConfigurationProperties), SecurityWebFiltersOrder.AUTHENTICATION);
        }
        return http;
    }

    /**
     * This chain is only applicable for the Discovery Service connector in the API ML modulith
     *
     * @param http
     * @return
     */
    @Bean
    @Order(9)
    SecurityWebFilterChain discoveryAllowedEndpoints(ServerHttpSecurity http) {
        http
            .headers(headers -> headers
                .hsts(ServerHttpSecurity.HeaderSpec.HstsSpec::disable)
            )
            .securityMatcher(new AndServerWebExchangeMatcher(
                discoveryPortMatcher,
                isInUnauthenticatedPaths
            ))
            .csrf(ServerHttpSecurity.CsrfSpec::disable)
            .authorizeExchange(exchange -> {
                exchange
                    .pathMatchers(
                        "/eureka/css/**",
                        "/eureka/js/**",
                        "/eureka/fonts/**",
                        "/eureka/images/**",
                        APPLICATION_INFO,
                        "/favicon.ico"
                    )
                    .permitAll();
                exchange.anyExchange().authenticated();
            });
        return http.build();
    }

    /**
     * Optionally protect the /application/health endpoint due to the information exposed there
     * This one applies independently of connector, it covers /application/health in both GW and DS
     *
     * @param http
     * @param authConfigurationProperties  Obtain auth configuration such as auth cookie name
     * @param authExceptionHandlerReactive Exception handler
     * @return The configured {@link SecurityWebFilterChain} to optionally protect /application/health path
     */
    @Bean
    @Order(2)
    SecurityWebFilterChain healthEndpointFilterChain(ServerHttpSecurity http,
                                                     AuthConfigurationProperties authConfigurationProperties,
                                                     AuthExceptionHandlerReactive authExceptionHandlerReactive) {
        http
            .headers(headers -> headers
                .hsts(ServerHttpSecurity.HeaderSpec.HstsSpec::disable)
            )
            .securityMatcher(pathMatchers(APPLICATION_HEALTH, APPLICATION_GW_VERSION, APPLICATION_GW_VERSION_ROUTE, APPLICATION_INFO, APPLICATION_VERSION))
            .csrf(ServerHttpSecurity.CsrfSpec::disable)
            .authorizeExchange(exchange -> {
                if (!isHealthEndpointProtected) {
                    exchange.anyExchange().permitAll();
                } else {
                    exchange.anyExchange().authenticated();
                }
            })
            .httpBasic(ServerHttpSecurity.HttpBasicSpec::disable);
        if (isHealthEndpointProtected) {
            http.addFilterAfter(new TokenAuthFilter(localTokenProvider, authConfigurationProperties, authExceptionHandlerReactive), SecurityWebFiltersOrder.AUTHENTICATION)
                .addFilterAfter(new BasicLoginFilter(compoundAuthProvider, failedAuthenticationWebHandler), SecurityWebFiltersOrder.AUTHENTICATION);
        }
        return http.build();
    }

    @Bean
    SafAuthorizationManager<AuthorizationContext> actuatorAuthorizationManager(SafResourceAccessVerifying safResourceAccessVerifying) {
        return new SafAuthorizationManager<>(safResourceAccessVerifying, "ZOWE", "APIML.DEBUG", "CONTROL");
    }

    @ConditionalOnMcpEnabled
    @Bean
    @Order(3)
    SecurityWebFilterChain mcpProtectedResourceMetadataFilterChain(ServerHttpSecurity http) {
        return http
            .securityMatcher(pathMatchers(McpProperties.PROTECTED_RESOURCE_METADATA_PATH + "/**"))
            .csrf(ServerHttpSecurity.CsrfSpec::disable)
            .authorizeExchange(exchange -> exchange.anyExchange().permitAll())
            .httpBasic(ServerHttpSecurity.HttpBasicSpec::disable)
            .formLogin(ServerHttpSecurity.FormLoginSpec::disable)
            .build();
    }

    /**
     * Security filter chain that protects all endpoints under the path "/application/**",
     * except for "/application/health" - which is handled separately based on the configuration.
     * <p>
     * This chain requires that all incoming requests to the matched paths are authenticated,
     * either via Basic Authentication or Bearer JWT token.
     * <p>
     * The chain disables relies on custom filters to handle authentication:
     * <ul>
     *     <li>{@link TokenAuthFilter} - Validates JWT tokens</li>
     *     <li>{@link BasicLoginFilter} - Validates Basic Authentication credentials</li>
     * </ul>
     *
     * @param http                         HTTP security configuration
     * @param authConfigurationProperties  authentication configuration properties
     * @param authExceptionHandlerReactive custom handler for authentication failures
     * @return the configured {@link SecurityWebFilterChain} for protecting "/application/**" paths
     */
    @Bean
    SecurityWebFilterChain applicationEndpointsProtected(ServerHttpSecurity http,
                                                         AuthConfigurationProperties authConfigurationProperties,
                                                         AuthExceptionHandlerReactive authExceptionHandlerReactive,
                                                         SafAuthorizationManager<AuthorizationContext> actuatorAuthorizationManager) {

        return http
            .securityMatcher(new AndServerWebExchangeMatcher(
                pathMatchers(APPLICATION),
                new NegatedServerWebExchangeMatcher(pathMatchers(APPLICATION_HEALTH, APPLICATION_INFO, APPLICATION_VERSION))
            ))
            .csrf(ServerHttpSecurity.CsrfSpec::disable)
            .httpBasic(ServerHttpSecurity.HttpBasicSpec::disable)
            .authorizeExchange(exchange -> exchange.matchers(
                new OrServerWebExchangeMatcher(
                    pathMatchers(HttpMethod.GET, APPLICATION),
                    pathMatchers(HttpMethod.HEAD, APPLICATION)
                ))
                .authenticated()
            )
            .authorizeExchange(exchange -> exchange.matchers(pathMatchers(APPLICATION))
                .access(actuatorAuthorizationManager)
            )
            .addFilterAfter(new TokenAuthFilter(localTokenProvider, authConfigurationProperties, authExceptionHandlerReactive), SecurityWebFiltersOrder.AUTHENTICATION)
            .addFilterAfter(new BasicLoginFilter(compoundAuthProvider, failedAuthenticationWebHandler), SecurityWebFiltersOrder.AUTHENTICATION)
            .build();
    }

    /**
     * Filter chain for protecting endpoints with MF credentials (basic or token)
     */
    @Bean
    @Order(10)
    SecurityWebFilterChain discoveryBasicAuthOrToken(ServerHttpSecurity http,
                                                     AuthConfigurationProperties authConfigurationProperties, AuthExceptionHandlerReactive authExceptionHandlerReactive) {
        return http
            .securityMatcher(new AndServerWebExchangeMatcher(
                discoveryPortMatcher,
                notInUnauthenticatedPaths
            ))
            .authorizeExchange(exchange -> exchange.anyExchange().authenticated())
            .httpBasic(ServerHttpSecurity.HttpBasicSpec::disable)
            .addFilterAfter(new TokenAuthFilter(localTokenProvider, authConfigurationProperties, authExceptionHandlerReactive), SecurityWebFiltersOrder.AUTHENTICATION) // waiting for the new one not relying on zaas
            .addFilterAfter(new BasicLoginFilter(compoundAuthProvider, failedAuthenticationWebHandler), SecurityWebFiltersOrder.AUTHENTICATION)
            .build();
    }

    /**
     * This filter chain secures the /logout endpoint
     * The /login endpoint is explicitly permitted for clarity
     *
     * @param http
     * @param logoutHandler the logout handler
     * @return
     */
    @Bean
    SecurityWebFilterChain loginAndLogoutSecurityWebFilterChain(ServerHttpSecurity http, LogoutHandler logoutHandler,
                                                                AuthConfigurationProperties authConfigurationProperties) {
        var man = new ProviderManager(x509AuthenticationProvider);
        var reactiveX509provider = new ReactiveAuthenticationManagerAdapter(man);
        http.csrf(ServerHttpSecurity.CsrfSpec::disable)
            .securityMatcher(new AndServerWebExchangeMatcher(
                pathMatchers(POST, "gateway/api/v1/auth/login", "gateway/api/v1/auth/logout", "apicatalog/api/v1/auth/login")
            ))
            .authorizeExchange(exchange ->
                exchange.matchers(pathMatchers(POST, "gateway/api/v1/auth/logout")).authenticated()
            )
            .authorizeExchange(exchange ->
                exchange.matchers(pathMatchers(POST, "gateway/api/v1/auth/login", "apicatalog/api/v1/auth/login")).permitAll()
            )
            .logout(c -> c
                .logoutUrl("/gateway/api/v1/auth/logout")
                .logoutHandler(logoutHandler)
                .logoutSuccessHandler(new HttpStatusReturningServerLogoutSuccessHandler(HttpStatus.NO_CONTENT)))
            .httpBasic(ServerHttpSecurity.HttpBasicSpec::disable)
            .addFilterAfter(new CachedBodyFilter(), SecurityWebFiltersOrder.FIRST)
            .addFilterAfter(new ContentTypeFilter(), SecurityWebFiltersOrder.FIRST)
            .addFilterAfter(new CategorizeCertsWebFilter(publicKeyCertificatesBase64, certificateValidator), SecurityWebFiltersOrder.FIRST)
            .addFilterAfter(new BasicLoginFilter(compoundAuthProvider, failedAuthenticationWebHandler), SecurityWebFiltersOrder.AUTHENTICATION)
            .addFilterAfter(new X509AuthFilter(reactiveX509provider), SecurityWebFiltersOrder.AUTHENTICATION);
        addOidcFilterIfEnabled(http, authConfigurationProperties);

        return http.build();
    }

    /**
     * This security filter chain secures the /query endpoint.
     * Supports OIDC token authentication (when enabled) in addition to APIML JWT.
     * The OIDC filter runs before QueryWebFilter; on successful OIDC auth it strips the token
     * from the request so QueryWebFilter does not attempt to re-validate the non-APIML JWT.
     *
     * @param http
     * @param authConfigurationProperties
     * @return
     */
    @Bean
    SecurityWebFilterChain queryFilter(ServerHttpSecurity http, AuthConfigurationProperties authConfigurationProperties) {
        var man = new ProviderManager(tokenAuthenticationProvider);
        var reactiveTokenAuthProvider = new ReactiveAuthenticationManagerAdapter(man);

        addOidcFilterIfEnabled(http, authConfigurationProperties);
        return http.csrf(ServerHttpSecurity.CsrfSpec::disable)
            .securityMatcher(new AndServerWebExchangeMatcher(
                pathMatchers("gateway/api/v1/auth/query")
            ))
            .authorizeExchange(exchange -> exchange.anyExchange().authenticated())
            .httpBasic(ServerHttpSecurity.HttpBasicSpec::disable)
            .addFilterAfter(new QueryWebFilter(failedAuthenticationWebHandler, HttpMethod.GET, false, reactiveTokenAuthProvider, httpUtils), SecurityWebFiltersOrder.AUTHENTICATION)
            .build();

    }

    /**
     * Secures endpoints:
     * - /auth/access-token/generate
     * <p>
     * Requires authentication by a client certificate or basic authentication, supports credentials in header and body.
     * The request is fulfilled by the filter chain only, there is no controller to handle it.
     * Order of custom filters:
     * - CategorizeCertsWebFilter - checks for forwarded client certificate and put it into a custom request attribute
     * - X509AuthFilter - attempts to log in a user using forwarded client certificate, generates access token and stops the chain on success, reply with the token
     * - ShouldBeAlreadyAuthenticatedFilter - stops filter chain if none of the authentications was successful
     */
    @Bean
    SecurityWebFilterChain accessTokenFilter(ServerHttpSecurity http) {
        var man = new ProviderManager(x509AuthenticationProvider);
        var reactiveX509provider = new ReactiveAuthenticationManagerAdapter(man);
        return http
            .csrf(ServerHttpSecurity.CsrfSpec::disable)
            .securityMatcher(pathMatchers(POST, "/gateway/api/v1/auth/access-token/generate"))
            .authorizeExchange(exchange -> exchange.anyExchange().authenticated())
            .httpBasic(ServerHttpSecurity.HttpBasicSpec::disable)
            .addFilterAfter(new CategorizeCertsWebFilter(publicKeyCertificatesBase64, certificateValidator), SecurityWebFiltersOrder.FIRST)
            .addFilterAfter(new BasicLoginFilter(compoundAuthProvider, failedAuthenticationWebHandler), SecurityWebFiltersOrder.AUTHENTICATION)
            .addFilterAfter(new X509AuthFilter(reactiveX509provider), SecurityWebFiltersOrder.AUTHENTICATION)
            .build();
    }

    /**
     * Secures endpoints:
     * - /auth/access-token/revoke/tokens/**
     * - /auth/access-token/evict
     * <p>
     * Requires authentication by a client certificate forwarded form Gateway or basic authentication, supports only credentials in header.
     * Order of custom filters:
     * - CategorizeCertsWebFilter - checks for forwarded client certificate and put it into a custom request attribute
     * - X509AuthFilter - attempts to log in using a user using forwarded client certificate, replaces pre-authentication in security context by the authentication result
     * - BasicLoginFilter - attempts to log in a user using credentials from basic authentication header
     */
    @Bean
    SecurityWebFilterChain revokeTokenFilterChain(ServerHttpSecurity http) {
        var man = new ProviderManager(x509AuthenticationProvider);
        var reactiveX509provider = new ReactiveAuthenticationManagerAdapter(man);
        return http
            .csrf(ServerHttpSecurity.CsrfSpec::disable)
            .securityMatcher(pathMatchers("/gateway/api/v1/auth/access-token/revoke/tokens/**", "/gateway/api/v1/auth/access-token/evict"))
            .authorizeExchange(exchange -> exchange.anyExchange().authenticated())
            .httpBasic(ServerHttpSecurity.HttpBasicSpec::disable)
            .addFilterAfter(new CategorizeCertsWebFilter(publicKeyCertificatesBase64, certificateValidator), SecurityWebFiltersOrder.FIRST)
            .addFilterAfter(new X509AuthFilter(reactiveX509provider), SecurityWebFiltersOrder.AUTHENTICATION)
            .addFilterAfter(new BasicLoginFilter(compoundAuthProvider, failedAuthenticationWebHandler), SecurityWebFiltersOrder.AUTHENTICATION)
            .build();
    }


    /**
     * This security filter chain secures the /refresh access token (PAT) endpoint
     *
     * @param http
     * @return
     */
    @ConditionalOnProperty(name = "apiml.security.allowTokenRefresh", havingValue = "true")
    @Bean
    SecurityWebFilterChain refreshTokenFilter(ServerHttpSecurity http) {
        var man = new ProviderManager(tokenAuthenticationProvider);
        var reactiveTokenAuthProvider = new ReactiveAuthenticationManagerAdapter(man);
        return x509SecurityConfig(http)
            .securityMatcher(new AndServerWebExchangeMatcher(
                pathMatchers(POST, "gateway/api/v1/auth/refresh")
            ))
            .authorizeExchange(exchange -> exchange.anyExchange().authenticated())
            .httpBasic(ServerHttpSecurity.HttpBasicSpec::disable)
            .addFilterAfter(new QueryWebFilter(failedAuthenticationWebHandler, POST, true, reactiveTokenAuthProvider, httpUtils), SecurityWebFiltersOrder.AUTHENTICATION)
            .build();
    }

    /**
     * This security filter chain secures the auth/distribute/** and auth/invalidate/** endpoints
     * They require only a trusted certificate
     *
     * @param http
     * @return
     */
    @Bean
    SecurityWebFilterChain gatewayInvalidateAndDistribute(ServerHttpSecurity http) {
        return x509SecurityConfig(http)
            .securityMatcher(
                new OrServerWebExchangeMatcher(
                    pathMatchers(DELETE, "gateway/api/v1/auth/invalidate/**"),
                    pathMatchers(GET, "gateway/api/v1/auth/distribute/**")
                )
            )
            .authorizeExchange(exchange -> exchange.anyExchange().authenticated())
            .httpBasic(ServerHttpSecurity.HttpBasicSpec::disable)
            .build();
    }


    /**
     * This security filter chain secures the /ticket endpoint
     *
     * @param http
     * @return
     */
    @Bean
    SecurityWebFilterChain ticketFilter(ServerHttpSecurity http) {
        var man = new ProviderManager(tokenAuthenticationProvider);
        var reactiveTokenAuthProvider = new ReactiveAuthenticationManagerAdapter(man);
        return x509SecurityConfig(http)
            .securityMatcher(new AndServerWebExchangeMatcher(
                pathMatchers("gateway/api/v1/auth/ticket")
            ))
            .authorizeExchange(exchange -> exchange.anyExchange().authenticated())
            .httpBasic(ServerHttpSecurity.HttpBasicSpec::disable)
            .addFilterAfter(new QueryWebFilter(failedAuthenticationWebHandler, POST, true, reactiveTokenAuthProvider, httpUtils), SecurityWebFiltersOrder.AUTHENTICATION)
            .build();
    }

    /**
     * This security filter chain secures the SAF Resource check endpoint
     *
     * @param http
     * @param authConfigurationProperties
     * @param authExceptionHandlerReactive
     * @return
     */
    @Bean
    SecurityWebFilterChain safResourceCheckFilter(ServerHttpSecurity http,
                                                  AuthConfigurationProperties authConfigurationProperties,
                                                  AuthExceptionHandlerReactive authExceptionHandlerReactive) {
        var man = new ProviderManager(x509AuthenticationProvider);
        var reactiveX509provider = new ReactiveAuthenticationManagerAdapter(man);

        return x509SecurityConfig(http)
            .securityMatcher(new AndServerWebExchangeMatcher(
                pathMatchers("gateway/auth/check")
            ))
            .authorizeExchange(exchange -> exchange.anyExchange().authenticated())
            .httpBasic(ServerHttpSecurity.HttpBasicSpec::disable)
            .addFilterAfter(new CategorizeCertsWebFilter(publicKeyCertificatesBase64, certificateValidator), SecurityWebFiltersOrder.FIRST)
            .addFilterAfter(new TokenAuthFilter(localTokenProvider, authConfigurationProperties, authExceptionHandlerReactive), SecurityWebFiltersOrder.AUTHENTICATION)
            .addFilterAfter(new BasicLoginFilter(compoundAuthProvider, failedAuthenticationWebHandler), SecurityWebFiltersOrder.AUTHENTICATION)
            .addFilterAfter(new X509AuthFilter(reactiveX509provider), SecurityWebFiltersOrder.AUTHENTICATION)
            .build();
    }

    /**
     * Secures the API Catalog's apidoc and static-api refresh endpoints in the modulith.
     * These endpoints additionally support x509 client certificate authentication.
     * Unauthenticated requests receive a WWW-Authenticate: Basic header.
     */
    @Bean
    SecurityWebFilterChain apiCatalogCertEndpoints(ServerHttpSecurity http,
                                                   AuthConfigurationProperties authConfigurationProperties,
                                                   AuthExceptionHandlerReactive authExceptionHandlerReactive,
                                                   ServerAuthenticationEntryPoint serverAuthenticationEntryPoint) {
        http
            .securityMatcher(pathMatchers(
                "/apicatalog/api/v1/apidoc/**",
                "/apicatalog/api/v1/static-api/refresh"
            ))
            .csrf(ServerHttpSecurity.CsrfSpec::disable)
            .authorizeExchange(exchange -> exchange.anyExchange().authenticated())
            .httpBasic(ServerHttpSecurity.HttpBasicSpec::disable)
            .exceptionHandling(eh -> eh.authenticationEntryPoint(
                catalogEntryPoint(serverAuthenticationEntryPoint)
            ));

        if (verifySslCertificatesOfServices) {
            http.x509(x509 -> x509
                .principalExtractor(X509Util.x509PrincipalExtractor())
                .authenticationManager(X509Util.x509ReactiveAuthenticationManager())
            );
        }

        http
            .addFilterAfter(new TokenAuthFilter(localTokenProvider, authConfigurationProperties, authExceptionHandlerReactive), SecurityWebFiltersOrder.AUTHENTICATION)
            .addFilterAfter(new BasicLoginFilter(compoundAuthProvider, failedAuthenticationWebHandler), SecurityWebFiltersOrder.AUTHENTICATION);

        return http.build();
    }

    /**
     * Secures the API Catalog's remaining protected endpoints in the modulith.
     * Supports authentication via JWT token, basic credentials, and OIDC token (when enabled).
     * The OIDC filter runs before TokenAuthFilter; on successful OIDC auth it strips the token
     * from the request so TokenAuthFilter does not reject the non-APIML JWT.
     */
    @Bean
    SecurityWebFilterChain apiCatalogAuthenticatedEndpoints(ServerHttpSecurity http,
                                                            AuthConfigurationProperties authConfigurationProperties,
                                                            AuthExceptionHandlerReactive authExceptionHandlerReactive,
                                                            ServerAuthenticationEntryPoint serverAuthenticationEntryPoint) {
        http
            .securityMatcher(pathMatchers(
                "/apicatalog/api/v1/static-api/**",
                "/apicatalog/api/v1/containers",
                "/apicatalog/api/v1/containers/**",
                "/apicatalog/api/v1/search",
                "/apicatalog/api/v1/application/**",
                "/apicatalog/api/v1/services/**",
                "/apicatalog/api/v1/mcp/**"
            ))
            .csrf(ServerHttpSecurity.CsrfSpec::disable)
            .authorizeExchange(exchange -> exchange.anyExchange().authenticated())
            .httpBasic(ServerHttpSecurity.HttpBasicSpec::disable)
            .exceptionHandling(eh -> eh.authenticationEntryPoint(
                catalogEntryPoint(serverAuthenticationEntryPoint)
            ));

        addOidcFilterIfEnabled(http, authConfigurationProperties);

        http
            .addFilterAfter(new TokenAuthFilter(localTokenProvider, authConfigurationProperties, authExceptionHandlerReactive), SecurityWebFiltersOrder.AUTHENTICATION)
            .addFilterAfter(new BasicLoginFilter(compoundAuthProvider, failedAuthenticationWebHandler), SecurityWebFiltersOrder.AUTHENTICATION);

        return http.build();
    }

    private ServerAuthenticationEntryPoint catalogEntryPoint(ServerAuthenticationEntryPoint delegate) {
        return (exchange, exception) -> {
            exchange.getResponse().getHeaders().set(HttpHeaders.WWW_AUTHENTICATE, ApimlConstants.BASIC_AUTHENTICATION_PREFIX);
            return delegate.commence(exchange, exception);
        };
    }

    /**
     * This security filter chain secures the Gateway's endpoints:
     * /services
     * /registry
     *
     * @param http
     * @param authConfigurationProperties
     * @param authExceptionHandlerReactive
     * @return
     */
    @Bean
    SecurityWebFilterChain gatewayAuthenticatedEndpoints(ServerHttpSecurity http, AuthConfigurationProperties authConfigurationProperties, AuthExceptionHandlerReactive authExceptionHandlerReactive) {
        return x509SecurityConfig(http, false)
            .securityMatcher(pathMatchers(
                REGISTRY_PATH,
                REGISTRY_PATH + "/**",
                SERVICES_SHORT_URL,
                SERVICES_SHORT_URL + "/**",
                SERVICES_FULL_URL,
                SERVICES_FULL_URL + "/**",
                MCP_SERVICES_URL,
                MCP_SERVICES_URL + "/**",
                MCP_PINS_URL,
                MCP_PINS_URL + "/**"
            ))
            .authorizeExchange(authorizeExchangeSpec ->
                authorizeExchangeSpec
                    .anyExchange().authenticated()
            )
            .httpBasic(ServerHttpSecurity.HttpBasicSpec::disable)
            .addFilterAfter(new TokenAuthFilter(localTokenProvider, authConfigurationProperties, authExceptionHandlerReactive), SecurityWebFiltersOrder.AUTHENTICATION)
            .addFilterAfter(new BasicLoginFilter(compoundAuthProvider, failedAuthenticationWebHandler), SecurityWebFiltersOrder.AUTHENTICATION)
            .build();
    }

    /**
     * Secures the aggregated MCP endpoint of the Gateway in the modulith. Only registered while
     * {@code apiml.mcp.aggregation.enabled} is on; an unauthenticated request is answered with
     * HTTP 401 and the RFC 9728 challenge pointing to the Protected Resource Metadata of the
     * endpoint.
     */
    @Bean
    @Order(4)
    @ConditionalOnMcpEnabled
    @ConditionalOnProperty(name = "apiml.mcp.aggregation.enabled", havingValue = "true")
    SecurityWebFilterChain mcpAggregationFilterChain(ServerHttpSecurity http,
                                                      AuthConfigurationProperties authConfigurationProperties,
                                                      AuthExceptionHandlerReactive authExceptionHandlerReactive,
                                                      McpProperties mcpProperties) {
        return x509SecurityConfig(http, false)
            .securityMatcher(pathMatchers(McpAggregationController.MCP_URL))
            .authorizeExchange(exchange -> exchange.anyExchange().authenticated())
            .httpBasic(ServerHttpSecurity.HttpBasicSpec::disable)
            .exceptionHandling(eh -> eh.authenticationEntryPoint(
                (exchange, exception) -> McpUnauthorizedResponder.writeUnauthorized(exchange, mcpProperties)
            ))
            .addFilterAfter(new TokenAuthFilter(localTokenProvider, authConfigurationProperties, authExceptionHandlerReactive), SecurityWebFiltersOrder.AUTHENTICATION)
            .addFilterAfter(new BasicLoginFilter(compoundAuthProvider, failedAuthenticationWebHandler), SecurityWebFiltersOrder.AUTHENTICATION)
            .build();
    }

    @Bean
    @Order(0)
    SecurityWebFilterChain apiCatalogUiSecurityFilterChain(ServerHttpSecurity http) {
        return http
            .securityMatcher(ServerWebExchangeMatchers.pathMatchers(
                "/apicatalog/ui/v1/index.html"
            ))
            .csrf(ServerHttpSecurity.CsrfSpec::disable)
            .headers(headers -> headers
                .hsts(ServerHttpSecurity.HeaderSpec.HstsSpec::disable)
                .frameOptions(spec -> spec.mode(XFrameOptionsServerHttpHeadersWriter.Mode.SAMEORIGIN))
                .contentSecurityPolicy(csp -> csp
                    .policyDirectives("default-src 'self'; script-src 'self' 'unsafe-inline'; style-src 'self' 'unsafe-inline'; font-src 'self' data:; img-src 'self' data:; connect-src 'self'; frame-ancestors 'self';")
                )
            )
            .authorizeExchange(exchanges -> exchanges.anyExchange().permitAll())
            .build();
    }
}
