/*
 * This program and the accompanying materials are made available under the terms of the
 * Eclipse Public License v2.0 which accompanies this distribution, and is available at
 * https://www.eclipse.org/legal/epl-v20.html
 *
 * SPDX-License-Identifier: EPL-2.0
 *
 * Copyright Contributors to the Zowe Project.
 */

package org.zowe.apiml.zaas.security.service;

import com.netflix.appinfo.InstanceInfo;
import com.netflix.discovery.EurekaClient;
import com.netflix.discovery.shared.Application;
import com.nimbusds.jose.JOSEException;
import com.nimbusds.jose.JWSVerifier;
import com.nimbusds.jwt.SignedJWT;
import com.nimbusds.jwt.proc.BadJWTException;
import com.nimbusds.jwt.proc.ExpiredJWTException;
import jakarta.annotation.PostConstruct;
import jakarta.servlet.http.Cookie;
import jakarta.servlet.http.HttpServletRequest;
import lombok.NonNull;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.apache.commons.lang3.StringUtils;
import org.jose4j.jwk.JsonWebKey;
import org.jose4j.jws.JsonWebSignature;
import org.jose4j.jwt.JwtClaims;
import org.jose4j.jwt.NumericDate;
import org.jose4j.lang.JoseException;
import org.jose4j.lang.UncheckedJoseException;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.cache.Cache;
import org.springframework.cache.CacheManager;
import org.springframework.context.ApplicationContext;
import org.springframework.context.annotation.Scope;
import org.springframework.context.annotation.ScopedProxyMode;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.security.authentication.BadCredentialsException;
import org.springframework.stereotype.Service;
import org.springframework.web.client.HttpClientErrorException;
import org.springframework.web.client.ResourceAccessException;
import org.springframework.web.client.RestTemplate;
import org.zowe.apiml.constants.ApimlConstants;
import org.zowe.apiml.mcp.McpDelegation;
import org.zowe.apiml.product.constants.CoreService;
import org.zowe.apiml.security.common.config.AuthConfigurationProperties;
import org.zowe.apiml.security.common.token.*;
import org.zowe.apiml.util.CacheUtils;
import org.zowe.apiml.util.EurekaUtils;
import org.zowe.apiml.zaas.controllers.AuthController;
import org.zowe.apiml.zaas.security.service.schema.source.AuthSource;
import org.zowe.apiml.zaas.security.service.zosmf.ZosmfService;

import java.text.ParseException;
import java.util.*;
import java.util.concurrent.atomic.AtomicReference;

import static com.google.common.net.HttpHeaders.AUTHORIZATION;
import static org.zowe.apiml.security.common.util.JwtUtils.*;
import static org.zowe.apiml.zaas.security.service.zosmf.ZosmfService.TokenType.JWT;
import static org.zowe.apiml.zaas.security.service.zosmf.ZosmfService.TokenType.LTPA;

/**
 * Service for the JWT and LTPA tokens operations
 */
@Slf4j
@Service
@RequiredArgsConstructor
@Scope(proxyMode = ScopedProxyMode.TARGET_CLASS)
@ConditionalOnMissingBean(name = "modulithConfig")
public class AuthenticationService {

    public static final String LTPA_CLAIM_NAME = "ltpa";
    private static final String DOMAIN_CLAIM_NAME = "dom";
    private static final String AUTH_PROV_CLAIM = "auth.prov";
    private static final String SCOPES = "scopes";
    private static final String CACHE_VALIDATED_JWT_TOKENS = "validatedJwtTokens";
    private static final String CACHE_INVALIDATED_JWT_TOKENS = "invalidatedJwtTokens";

    private final ApplicationContext applicationContext;
    private final AuthConfigurationProperties authConfigurationProperties;
    private final JwtSecurity jwtSecurityInitializer;
    private final ZosmfService zosmfService;
    private final EurekaClient eurekaClient;
    private final RestTemplate restTemplate;
    private final CacheManager cacheManager;
    private final CacheUtils cacheUtils;
    private boolean isModulithMode;
    private final AtomicReference<Cache> validatedJwtTokensCache = new AtomicReference<>();
    private final AtomicReference<Cache> invalidatedJwtTokensCache = new AtomicReference<>();

    @PostConstruct
    public void afterPropertiesSet() {
        isModulithMode = applicationContext.containsBean("modulithConfig");
    }

    private Cache getCacheLazy(AtomicReference<Cache> holder, String cacheName) {
        return holder.updateAndGet(prev ->
            prev == null ? cacheManager.getCache(cacheName) : prev
        );
    }

    private Optional<Cache> getValidatedJwtTokensCache() {
        return Optional.ofNullable(getCacheLazy(validatedJwtTokensCache, CACHE_VALIDATED_JWT_TOKENS));
    }

    private Optional<Cache> getInvalidatedJwtTokensCache() {
        return Optional.ofNullable(getCacheLazy(invalidatedJwtTokensCache, CACHE_INVALIDATED_JWT_TOKENS));
    }

    /**
     * Create the JWT token and set the LTPA token, the expiration time, the domain, the subject, the date of issue, the issuer and the id.
     * Sign the token with HMAC SHA512 algorithm, using the secret key
     *
     * @param username  the username
     * @param domain    the domain
     * @param ltpaToken the LTPA token
     * @return the JWT token
     */
    public String createJwtToken(@NonNull String username, String domain, String ltpaToken) {
        return createJwtToken(username, domain, ltpaToken, null);
    }

    /**
     * Create the JWT token like {@link #createJwtToken(String, String, String)} and, when an actor
     * is requested, add the actor claim {@code "act": {"sub": "<actorId>"}} (RFC 8693 section 4.1).
     * The subject stays the z/OS user, so the token expresses that the agent acts on behalf of the
     * user.
     *
     * @param username  the username (the subject of the token)
     * @param domain    the domain
     * @param ltpaToken the LTPA token
     * @param actorId   agent identity put into the actor claim, {@code null} or blank for a token
     *                  without the claim
     * @return the JWT token
     */
    public String createJwtToken(@NonNull String username, String domain, String ltpaToken, String actorId) {
        long now = System.currentTimeMillis();
        long expiration = calculateExpiration(now, username);
        Map<String, Object> claims = new HashMap<>();
        claims.put(DOMAIN_CLAIM_NAME, domain);
        claims.put(LTPA_CLAIM_NAME, ltpaToken);
        if (StringUtils.isNotBlank(actorId)) {
            claims.put(McpDelegation.ACT_CLAIM, Map.of(McpDelegation.ACT_SUB_CLAIM, actorId));
        }
        String issuer = authConfigurationProperties.getTokenProperties().getIssuer();
        return createJWT(username, issuer, claims, now, expiration);
    }

    public String createLongLivedJwtToken(@NonNull String username, int daysToLive, Set<String> scopes) {
        long now = System.currentTimeMillis();
        long expiration = now + (daysToLive * 86_400_000L);
        Map<String, Object> claims = new HashMap<>();
        claims.put(AUTH_PROV_CLAIM, authConfigurationProperties.getTokenProperties().getIssuer());
        claims.put(SCOPES, scopes);
        String issuer = QueryResponse.Source.ZOWE_PAT.value;
        return createJWT(username, issuer, claims, now, expiration);
    }

    private String createJWT(String username, String issuer, Map<String, Object> claims, long issuedAt, long expiration) {
        try {
            var newClaims = new JwtClaims();

            newClaims.setIssuer(issuer);  // who creates the token and signs it
            newClaims.setExpirationTime(NumericDate.fromMilliseconds(expiration));
            newClaims.setGeneratedJwtId();
            newClaims.setIssuedAt(NumericDate.fromMilliseconds(issuedAt));
            newClaims.setSubject(username);
            if (claims != null) {
                claims.forEach(newClaims::setClaim);
            }

            var kid = jwtSecurityInitializer.getJwkPublicKey()
                .orElseThrow(() -> new IllegalStateException("Unable to get JWK.")).getKeyId();

            var jws = new JsonWebSignature();
            jws.setPayload(newClaims.toJson());
            jws.setKeyIdHeaderValue(kid);
            jws.setKey(jwtSecurityInitializer.getJwtSecret());
            jws.setHeader("typ", "JWT");
            jws.setAlgorithmHeaderValue(jwtSecurityInitializer.getJwtAlgorithm());
            jws.setDoKeyValidation(false);
            String token = jws.getCompactSerialization();
            log.debug("JWT ({}) created with kid: {}, last chars of signature: ...{}", issuer, kid, StringUtils.right(token, 15));
            return token;
        } catch (JoseException e) {
            throw new UncheckedJoseException(e.getMessage(), e);
        }
    }

    @SuppressWarnings("java:S5659")
    // It is checking the signature securely - https://github.com/zowe/api-layer/issues/3191
    public QueryResponse parseJwtWithSignature(String jwt) {
        var tokenAuthentication = new TokenAuthentication(jwt);
        validateLocalJwtToken(tokenAuthentication);
        return tokenAuthentication.getQueryResponse();
    }

    /**
     * Method will invalidate jwtToken. It could be called from two reasons:
     * - on logout phase (distribute = true)
     * - from another ZAAS instance to notify about change (distribute = false)
     * <p>
     *
     * @param jwtToken   token to invalidate
     * @param distribute distribute invalidation to another instances?
     * @return state of invalidate (true - token was invalidated)
     */
    public Boolean invalidateJwtToken(String jwtToken, boolean distribute) {
        log.debug("Invalidating JWT: ...{}", StringUtils.right(jwtToken, 15));
        if (jwtToken != null && isInvalidated(jwtToken)) {
            return Boolean.TRUE;
        }

        Application app = isModulithMode
            ? eurekaClient.getApplication(CoreService.GATEWAY.getServiceId())
            : eurekaClient.getApplication(CoreService.ZAAS.getServiceId());

        return doInvalidateAndUpdateCaches(jwtToken, distribute, app);
    }

    private Boolean doInvalidateAndUpdateCaches(String jwtToken, boolean distribute, Application app) {
        Boolean result = doInvalidate(jwtToken, distribute, app);

        if (Boolean.TRUE.equals(result) && jwtToken != null) {
            evictValidationCache(jwtToken);
            putInvalidatedCache(jwtToken);
        }

        return result;
    }

    private Boolean doInvalidate(String jwtToken, boolean distribute, Application app) {
        boolean isInvalidatedOnAnotherInstance = false;
        if (distribute) {
            isInvalidatedOnAnotherInstance = invalidateTokenOnAnotherInstance(jwtToken, app);
            if (!isInvalidatedOnAnotherInstance) {
                return Boolean.FALSE;
            }
        }

        final QueryResponse queryResponse = parseJwtToken(jwtToken).getQueryResponse();
        try {
            switch (queryResponse.getSource()) {
                case ZOWE:
                    final String ltpaToken = getLtpaToken(jwtToken);
                    if (ltpaToken != null) zosmfService.invalidate(LTPA, ltpaToken);
                    break;
                case ZOSMF:
                    zosmfService.invalidate(JWT, jwtToken);
                    break;
                default:
                    throw new TokenFormatNotValidException("Unknown token type.");
            }
        } catch (BadCredentialsException e) {
            if (!isInvalidatedOnAnotherInstance) {
                throw e;
            }
        }

        return Boolean.TRUE;
    }

    private void putValidationCache(String jwtToken, TokenAuthentication tokenAuthentication) {
        if (jwtToken != null) {
            getValidatedJwtTokensCache().ifPresent(cache -> cache.put(jwtToken, tokenAuthentication));
        }
    }

    private void evictValidationCache(String jwtToken) {
        getValidatedJwtTokensCache().ifPresent(cache -> cache.evict(jwtToken));
    }

    private void putInvalidatedCache(String jwtToken) {
        getInvalidatedJwtTokensCache().ifPresent(cache -> cache.put(jwtToken, Boolean.TRUE));
    }

    /**
     * Method will invalidate jwtToken. It could be called from two reasons:
     * - on logout phase (distribute = true)
     * - from another ZAAS instance to notify about change (distribute = false)
     *
     * @param jwtToken   token to invalidate
     * @param distribute distribute invalidation to another instances?
     * @return state of invalidate (true - token was invalidated)
     */
    public Boolean invalidateJwtTokenGateway(String jwtToken, boolean distribute, Application app) {
        if (jwtToken != null && isInvalidated(jwtToken)) {
            return Boolean.TRUE;
        }

        return doInvalidateAndUpdateCaches(jwtToken, distribute, app);
    }

    /**
     * Obtain URL to use to invalidate a JWT
     *
     * @param instanceInfo Registration data for the authentication service used
     * @return the URL
     */
    protected String getInvalidateUrl(InstanceInfo instanceInfo) {
        return EurekaUtils.getUrl(instanceInfo) + AuthController.CONTROLLER_PATH + "/invalidate";
    }

    private boolean invalidateTokenOnAnotherInstance(String jwtToken, Application application) {
        if (application == null) {
            return Boolean.FALSE;
        }

        final String myInstanceId = eurekaClient.getApplicationInfoManager().getInfo().getInstanceId();
        boolean returnValue = Boolean.TRUE;

        for (final InstanceInfo instanceInfo : application.getInstances()) {
            if (StringUtils.equals(myInstanceId, instanceInfo.getInstanceId())) {
                continue;
            }

            final String url = getInvalidateUrl(instanceInfo);
            try {
                HttpHeaders headers = new HttpHeaders();
                headers.set(AUTHORIZATION, "Bearer " + jwtToken);
                HttpEntity<Void> requestEntity = new HttpEntity<>(headers);
                restTemplate.exchange(
                    url,
                    HttpMethod.DELETE,
                    requestEntity,
                    Void.class
                );
            } catch (HttpClientErrorException | ResourceAccessException e) {
                log.warn("Problem invalidating token on another instance url {}", url, e);
                returnValue = Boolean.FALSE;
            }

        }

        return returnValue;
    }

    /**
     * Checks if jwtToken is in the list of invalidated tokens.
     *
     * @param jwtToken token to check
     * @return true - token is invalidated, otherwise token is still valid
     */
    public boolean isInvalidated(String jwtToken) {
        boolean result = getInvalidatedJwtTokensCache()
            .map(cache -> cache.get(jwtToken))
            .map(wrapper -> Boolean.TRUE.equals(wrapper.get()))
            .orElse(false);

        if (result) {
            log.debug("JWT ...{} found in invalidated token cache.", StringUtils.right(jwtToken, 15));
        } else {
            log.trace("JWT ...{} not found in invalidated token cache.", StringUtils.right(jwtToken, 15));
        }
        return result;
    }

    private void validateLocalJwtToken(TokenAuthentication tokenAuthentication) {
        try {
            var parsedJwt = tokenAuthentication.getJwt();
            if (parsedJwt instanceof SignedJWT signedJwt) {
                var keyId = signedJwt.getHeader().getKeyID();
                String activeKid = jwtSecurityInitializer.getJwkPublicKey().map(JsonWebKey::getKeyId).orElse("unknown");
                var verifier = jwtSecurityInitializer.getJwtVerifier(keyId);
                if (verifier == null) {
                    log.debug("No public key to verify token [{}], currently active signing key kid={}. " +
                            "This instance does not hold the key that signed the token.",
                        describeJwtForLogging(signedJwt), activeKid);
                    throw new BadJWTException("No public key found to verify token signed with key ID: " + keyId);
                }
                if (isVerified(signedJwt, verifier, activeKid)) {
                    if (tokenAuthentication.isExpired()) {
                        throw new ExpiredJWTException("Token expired on %s".formatted(tokenAuthentication.getExpiration()));
                    }
                    return;
                }
                log.debug("JWT signature verification failed for token [{}], currently active signing key kid={}. " +
                        "If the token's kid does not match the active kid, this instance does not hold the key that signed the token.",
                    describeJwtForLogging(signedJwt), activeKid);
                throw new BadJWTException("Token signature is invalid for public key: " + jwtSecurityInitializer.getJwkPublicKey().get());
            } else {
                throw new BadJWTException("Token is not signed");
            }
        } catch (RuntimeException | BadJWTException | JOSEException exception) {
            throw handleJwtParserException(exception);
        }
    }

    private boolean isVerified(SignedJWT signedJwt, JWSVerifier verifier, String activeKid) throws JOSEException {
        try {
            return signedJwt.verify(verifier);
        } catch (JOSEException exception) {
            log.debug("JWT signature verification threw an exception for token [{}], currently active signing key kid={}: {}",
                describeJwtForLogging(signedJwt), activeKid, exception.getMessage());
            throw exception;
        }
    }


    /**
     * Method validate if jwtToken is valid or not. This method contains two types of verification:
     * - Zowe
     * - it checks validity of signature
     * - it checks if token is not expired
     * - it checks if token was not removed (see logout)
     * - z/OSMF
     * - it uses validation via REST directly in z/OSMF
     * <p>
     * Method uses cache to speedup validation. In case of invalidating jwtToken in z/OSMF without Zowe, method
     * can return still true until cache will expire or be evicted.
     *
     * @param jwtToken token to verification
     * @return TokenAuthentication with isAuthenticated() true  if token is still valid, otherwise false
     */
    public TokenAuthentication validateJwtToken(String jwtToken) {
        if (jwtToken == null) {
            throw new TokenNotValidException("Token is null");
        }

        log.trace("Validating JWT: ...{}", StringUtils.right(jwtToken, 15));
        if (isInvalidated(jwtToken)) {
            throw new TokenNotValidException("Token ...%s was invalidated.".formatted(StringUtils.right(jwtToken, 15)));
        }

        var tokenAuthentication = getValidatedJwtTokensCache()
            .map(wrapper -> wrapper.get(jwtToken))
            .map(Cache.ValueWrapper::get)
            .map(TokenAuthentication.class::cast)
            .orElse(null);
        if (tokenAuthentication != null) {
            if (tokenAuthentication.isAuthenticated()) {
                log.trace("JWT ...{} found in validated token cache is authenticated.", StringUtils.right(jwtToken, 15));
            } else {
                log.debug("JWT ...{} found in validated token cache is not authenticated", StringUtils.right(jwtToken, 15));
            }

            if (tokenAuthentication.isExpired()) {
                throw new TokenExpireException("Token ...%s expired on %s".formatted(StringUtils.right(jwtToken, 15), tokenAuthentication.getExpiration()));
            }
            return tokenAuthentication;
        }

        tokenAuthentication = new TokenAuthentication(jwtToken);
        switch (tokenAuthentication.getSource()) {
            case ZOWE -> validateLocalJwtToken(tokenAuthentication);
            case ZOSMF -> zosmfService.validate(jwtToken);
            default -> {
                log.debug("Invalid token type provided: {}", tokenAuthentication.getSource());
                throw new TokenNotValidException("Unknown token type.");
            }
        }
        tokenAuthentication.setAuthenticated(true);
        putValidationCache(jwtToken, tokenAuthentication);
        log.trace("JWT token ...{} is valid", StringUtils.right(jwtToken, 15));
        return tokenAuthentication;
    }

    /**
     * Method constructs {@link TokenAuthentication} marked as valid. It also stores JWT token to the cache to
     * speed up next validation call.
     *
     * @param user     username to login
     * @param jwtToken token of user
     * @return authenticated {@link TokenAuthentication} using information about invalidating of token
     */
    public TokenAuthentication createTokenAuthentication(String user, String jwtToken) {
        boolean notInvalidated = !isInvalidated(jwtToken);
        final TokenAuthentication out = new TokenAuthentication(user, jwtToken, TokenAuthentication.Type.JWT);
        out.setAuthenticated(notInvalidated);

        putValidationCache(jwtToken, out);

        return out;
    }

    /**
     * This method get all invalidated JWT token in the cache and distributes them to instance of ZAAS with name
     * in argument toInstanceId. If instance cannot be find it return false. A notification can throw an runtime
     * exception. In all other cases all invalidated token are distributed and method returns true.
     * <p>
     * Node: This method should not be used in modulith-mode
     *
     * @param toInstanceId instanceId of ZAAS where invalidated JWT token should be sent
     * @return true if all token were sent, otherwise false
     */
    public boolean distributeInvalidate(String toInstanceId) {
        var zaas = eurekaClient.getApplication(CoreService.ZAAS.getServiceId());

        if (zaas == null) return false;

        final InstanceInfo instanceInfo = zaas.getByInstanceId(toInstanceId);
        if (instanceInfo == null) return false;

        var url = EurekaUtils.getUrl(instanceInfo) + AuthController.CONTROLLER_PATH + "/invalidate";

        final Collection<String> invalidated = cacheUtils.getAllRecords(cacheManager, CACHE_INVALIDATED_JWT_TOKENS);
        for (final String invalidatedToken : invalidated) {
            HttpHeaders headers = new HttpHeaders();
            headers.set(AUTHORIZATION, "Bearer " + invalidatedToken);
            HttpEntity<Void> requestEntity = new HttpEntity<>(headers);
            restTemplate.exchange(
                url,
                HttpMethod.DELETE,
                requestEntity,
                Void.class
            );
        }

        return true;
    }

    /**
     * Validate the JWT token
     *
     * @param token the JWT token
     * @return the {@link TokenAuthentication} object containing username and valid JWT token
     * @throws TokenExpireException   if the token is expired
     * @throws TokenNotValidException if the token is not valid
     */
    public TokenAuthentication validateJwtToken(TokenAuthentication token) {
        if (token == null) {
            throw new TokenNotValidException("Null token.");
        }

        return validateJwtToken(token.getCredentials());
    }

    /**
     * Parses the JWT token and return a {@link QueryResponse} object containing the domain, user id, type (Zowe / z/OSMF),
     * date of creation and date of expiration
     *
     * @param jwtToken the JWT token
     * @return the query response
     */
    public TokenAuthentication parseJwtToken(String jwtToken) {
        log.trace("Parsing JWT: ...{}", StringUtils.right(jwtToken, 15));
        return new TokenAuthentication(jwtToken);
    }

    /**
     * This method resolves the token origin directly by decoding token claims.
     *
     * @param jwtToken the JWT token
     * @return AuthSource.Origin value based on the iss token claim.
     */
    public AuthSource.Origin getTokenOrigin(String jwtToken) {
        var claims = getJwtClaims(jwtToken);
        QueryResponse.Source source = QueryResponse.Source.valueByIssuer(claims.getIssuer());
        return AuthSource.Origin.valueByTokenSource(source);
    }

    /**
     * This method validates if JWT token is valid and if yes, then get claim from LTPA token.
     *
     * @param jwtToken the JWT token
     * @return LTPA token extracted from JWT
     */
    public String getLtpaToken(String jwtToken) {
        try {
            var tokenAuthentication = new TokenAuthentication(jwtToken);
            validateLocalJwtToken(tokenAuthentication);
            return tokenAuthentication.getClaimAsString(LTPA_CLAIM_NAME);
        } catch (ParseException e) {
            throw new TokenNotValidException(e.getMessage(), e);
        }
    }

    /**
     * Get the JWT token from the authorization header in the http request
     * <p>
     * Order:
     * 1. Cookie
     * 2. Authorization header
     *
     * @param request the http request
     * @return the JWT token
     */
    public Optional<String> getJwtTokenFromRequest(@NonNull HttpServletRequest request) {
        Optional<String> fromCookie = getTokenFromCookie(request, authConfigurationProperties.getCookieProperties().getCookieName());
        return fromCookie.isPresent() ?
            fromCookie : extractJwtTokenFromAuthorizationHeader(request.getHeader(HttpHeaders.AUTHORIZATION));
    }

    public Optional<String> getPATFromRequest(@NonNull HttpServletRequest request) {
        Optional<String> fromCookie = getTokenFromCookie(request, authConfigurationProperties.getCookieProperties().getCookieNamePAT());
        return fromCookie.isPresent() ?
            fromCookie : getAccessTokenFromHeader(request.getHeader(ApimlConstants.PAT_HEADER_NAME));
    }

    private Optional<String> getAccessTokenFromHeader(String header) {
        return header != null ? Optional.of(header) : Optional.empty();
    }

    private Optional<String> getTokenFromCookie(HttpServletRequest request, String cookieName) {
        Cookie[] cookies = request.getCookies();
        if (cookies == null) return Optional.empty();
        return Arrays.stream(cookies)
            .filter(cookie -> cookie.getName().equals(cookieName))
            .filter(cookie -> !cookie.getValue().isEmpty())
            .findFirst()
            .map(Cookie::getValue);
    }

    /**
     * Extract the JWT token from the authorization header
     *
     * @param header the http request header
     * @return the JWT token
     */
    private Optional<String> extractJwtTokenFromAuthorizationHeader(String header) {
        if (header != null && header.startsWith(ApimlConstants.BEARER_AUTHENTICATION_PREFIX)) {
            header = header.replaceFirst(ApimlConstants.BEARER_AUTHENTICATION_PREFIX, "").trim();
            if (header.isEmpty()) {
                return Optional.empty();
            }

            return Optional.of(header);
        }

        return Optional.empty();
    }

    /**
     * Calculate the expiration time
     *
     * @param now      the current time
     * @param username the username
     * @return the calculated expiration time
     */
    private long calculateExpiration(long now, String username) {
        long expiration = now + (authConfigurationProperties.getTokenProperties().getExpirationInSeconds() * 1000L);

        // calculate time for short TTL user
        if (authConfigurationProperties.getTokenProperties().getShortTtlUsername() != null
            && username.equals(authConfigurationProperties.getTokenProperties().getShortTtlUsername())) {
            expiration = now + (authConfigurationProperties.getTokenProperties().getShortTtlExpirationInSeconds() * 1000);
        }

        return expiration;
    }

}
