/*
 * This program and the accompanying materials are made available under the terms of the
 * Eclipse Public License v2.0 which accompanies this distribution, and is available at
 * https://www.eclipse.org/legal/epl-v20.html
 *
 * SPDX-License-Identifier: EPL-2.0
 *
 * Copyright Contributors to the Zowe Project.
 */

package org.zowe.apiml.apicatalog.mcp;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.extern.slf4j.Slf4j;
import org.apache.commons.lang3.StringUtils;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.core.io.buffer.DataBufferLimitException;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.web.reactive.function.client.WebClient;
import org.zowe.apiml.product.gateway.GatewayClient;
import org.zowe.apiml.product.instance.ServiceAddress;
import org.zowe.apiml.security.SecurityUtils;
import org.zowe.apiml.security.common.config.AuthConfigurationProperties;

import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Base64;
import java.util.List;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Supplier;

/**
 * Technical user of the API Catalog's MCP tool discovery.
 * <p>
 * The user logs in at the Gateway ({@code POST /gateway/api/v1/auth/login}) with its client
 * certificate. The returned Zowe JWT is kept in memory only, used as
 * {@code Authorization: Bearer} on MCP calls, and refreshed by a new login once on HTTP 401 or
 * when its {@code exp} claim is reached. The JWT is never logged.
 */
@Slf4j
@Component
public class McpTechnicalUserAuthenticator {

    /**
     * Gateway path of the login endpoint.
     */
    @SuppressWarnings("squid:S1075") // fixed path of the internal Gateway API
    public static final String LOGIN_PATH = "/gateway/api/v1/auth/login";

    private static final Duration EXPIRY_SKEW = Duration.ofSeconds(30);
    private static final Duration LOGIN_BLOCK_TIMEOUT = McpDiscoveryLimits.READ_TIMEOUT.plusSeconds(5);

    private final Supplier<WebClient> webClientSupplier;
    private final GatewayClient gatewayClient;
    private final ObjectMapper objectMapper;
    private final String cookieName;
    private final Clock clock;
    private final Object lock = new Object();

    private final AtomicReference<Token> token = new AtomicReference<>();

    @Autowired
    public McpTechnicalUserAuthenticator(
        McpDiscoveryWebClients webClients,
        GatewayClient gatewayClient,
        ObjectMapper objectMapper,
        AuthConfigurationProperties authConfigurationProperties
    ) {
        this(webClients::loginClient, gatewayClient, objectMapper,
            cookieName(authConfigurationProperties), Clock.systemUTC());
    }

    McpTechnicalUserAuthenticator(
        Supplier<WebClient> webClientSupplier,
        GatewayClient gatewayClient,
        ObjectMapper objectMapper,
        String cookieName,
        Clock clock
    ) {
        this.webClientSupplier = webClientSupplier;
        this.gatewayClient = gatewayClient;
        this.objectMapper = objectMapper;
        this.cookieName = StringUtils.isBlank(cookieName) ? SecurityUtils.COOKIE_AUTH_NAME : cookieName;
        this.clock = clock;
    }

    private static String cookieName(AuthConfigurationProperties authConfigurationProperties) {
        if ((authConfigurationProperties == null) || (authConfigurationProperties.getCookieProperties() == null)) {
            return SecurityUtils.COOKIE_AUTH_NAME;
        }
        return authConfigurationProperties.getCookieProperties().getCookieName();
    }

    /**
     * Returns a valid JWT of the technical user, logging in when there is none or it expired.
     *
     * @return the JWT and its claims
     * @throws McpDiscoveryException when the login fails
     */
    public Token token() {
        Token current = token.get();
        if (isValid(current)) {
            return current;
        }
        synchronized (lock) {
            current = token.get();
            if (isValid(current)) {
                return current;
            }
            Token renewed = login();
            token.set(renewed);
            return renewed;
        }
    }

    /**
     * Logs in again after the Gateway rejected the given token (HTTP 401). When the token was
     * already replaced by a concurrent caller, the newer token is reused instead of logging in
     * twice.
     *
     * @param rejected token the Gateway rejected
     * @return the new (or already renewed) JWT and its claims
     * @throws McpDiscoveryException when the login fails
     */
    public Token reauthenticate(Token rejected) {
        synchronized (lock) {
            Token current = token.get();
            if ((current != null) && isValid(current)
                && ((rejected == null) || !current.jwt().equals(rejected.jwt()))) {
                return current;
            }
            token.set(null);
            Token renewed = login();
            token.set(renewed);
            return renewed;
        }
    }

    /**
     * @return user id ({@code sub} claim) of the current token, {@code null} when not logged in
     */
    public String currentUserId() {
        Token current = token.get();
        return (current == null) ? null : current.userId();
    }

    private boolean isValid(Token candidate) {
        return (candidate != null) && ((candidate.expiresAt() == null)
            || clock.instant().isBefore(candidate.expiresAt().minus(EXPIRY_SKEW)));
    }

    private Token login() {
        String url = gatewayBaseUrl() + LOGIN_PATH;
        LoginResponse response;
        try {
            response = webClientSupplier.get()
                .post()
                .uri(url)
                .headers(headers -> headers.setAccept(List.of(MediaType.APPLICATION_JSON)))
                .exchangeToMono(clientResponse -> clientResponse.bodyToMono(String.class)
                    .defaultIfEmpty("")
                    .map(body -> new LoginResponse(clientResponse.statusCode().value(), clientResponse.headers().asHttpHeaders())))
                .block(LOGIN_BLOCK_TIMEOUT);
        } catch (DataBufferLimitException e) {
            throw new McpDiscoveryException("technical user login failed: response too large");
        } catch (RuntimeException e) {
            throw new McpDiscoveryException("technical user login failed (" + McpHttpUtils.shortThrowable(e) + ")");
        }
        if (response == null) {
            throw new McpDiscoveryException("technical user login failed: no response");
        }
        if ((response.status() < 200) || (response.status() >= 300)) {
            throw new McpDiscoveryException("technical user login failed: " + McpHttpUtils.statusReason(response.status()));
        }

        String jwt = authenticationCookie(response.headers());
        if (StringUtils.isBlank(jwt)) {
            throw new McpDiscoveryException("technical user login failed: no authentication cookie returned");
        }
        Token loggedIn = parseToken(jwt);
        log.info("API Catalog MCP technical user '{}' logged in to the Gateway", loggedIn.userId());
        return loggedIn;
    }

    private String gatewayBaseUrl() {
        try {
            ServiceAddress address = gatewayClient.getGatewayConfigProperties();
            return address.getScheme() + "://" + address.getHostname();
        } catch (RuntimeException e) {
            throw new McpDiscoveryException("Gateway is not available");
        }
    }

    private String authenticationCookie(HttpHeaders headers) {
        List<String> setCookies = headers.get(HttpHeaders.SET_COOKIE);
        if (setCookies == null) {
            return null;
        }
        for (String setCookie : setCookies) {
            if (setCookie == null) {
                continue;
            }
            int semicolon = setCookie.indexOf(';');
            String pair = (semicolon >= 0) ? setCookie.substring(0, semicolon) : setCookie;
            int equals = pair.indexOf('=');
            if ((equals > 0) && cookieName.equals(pair.substring(0, equals).trim())) {
                return pair.substring(equals + 1).trim();
            }
        }
        return null;
    }

    private Token parseToken(String jwt) {
        String[] parts = jwt.split("\\.");
        if (parts.length < 2) {
            throw new McpDiscoveryException("technical user login failed: invalid JWT");
        }
        JsonNode claims;
        try {
            byte[] payload = Base64.getUrlDecoder().decode(parts[1]);
            claims = objectMapper.readTree(new String(payload, StandardCharsets.UTF_8));
        } catch (Exception e) {
            throw new McpDiscoveryException("technical user login failed: invalid JWT");
        }
        if ((claims == null) || !claims.isObject()) {
            throw new McpDiscoveryException("technical user login failed: invalid JWT");
        }
        JsonNode sub = claims.get("sub");
        if ((sub == null) || !sub.isTextual() || StringUtils.isBlank(sub.asText())) {
            throw new McpDiscoveryException("technical user login failed: JWT has no subject");
        }
        Instant expiresAt = null;
        JsonNode exp = claims.get("exp");
        if ((exp != null) && exp.isNumber()) {
            expiresAt = Instant.ofEpochSecond(exp.asLong());
        }
        return new Token(jwt, sub.asText(), expiresAt);
    }

    /**
     * Zowe JWT of the technical user kept in memory.
     *
     * @param jwt       the JWT used as {@code Authorization: Bearer}, never logged
     * @param userId    the {@code sub} claim of the JWT
     * @param expiresAt the {@code exp} claim of the JWT, {@code null} when absent
     */
    public record Token(String jwt, String userId, Instant expiresAt) {
    }

    private record LoginResponse(int status, HttpHeaders headers) {
    }

}
