/*
 * This program and the accompanying materials are made available under the terms of the
 * Eclipse Public License v2.0 which accompanies this distribution, and is available at
 * https://www.eclipse.org/legal/epl-v20.html
 *
 * SPDX-License-Identifier: EPL-2.0
 *
 * Copyright Contributors to the Zowe Project.
 */

package org.zowe.apiml.registry.client;

import lombok.extern.slf4j.Slf4j;
import org.apache.hc.client5.http.classic.methods.HttpDelete;
import org.apache.hc.client5.http.classic.methods.HttpGet;
import org.apache.hc.client5.http.classic.methods.HttpPost;
import org.apache.hc.client5.http.classic.methods.HttpPut;
import org.apache.hc.client5.http.classic.methods.HttpUriRequestBase;
import org.apache.hc.client5.http.config.RequestConfig;
import org.apache.hc.client5.http.impl.classic.CloseableHttpClient;
import org.apache.hc.client5.http.impl.classic.HttpClients;
import org.apache.hc.client5.http.impl.io.PoolingHttpClientConnectionManagerBuilder;
import org.apache.hc.client5.http.ssl.DefaultHostnameVerifier;
import org.apache.hc.client5.http.ssl.NoopHostnameVerifier;
import org.apache.hc.client5.http.ssl.SSLConnectionSocketFactoryBuilder;
import org.apache.hc.core5.http.ContentType;
import org.apache.hc.core5.http.HttpHeaders;
import org.apache.hc.core5.http.io.entity.EntityUtils;
import org.apache.hc.core5.http.io.entity.StringEntity;
import org.apache.hc.core5.util.Timeout;
import org.zowe.apiml.registry.codec.RegistryCodec;
import org.zowe.apiml.registry.codec.WireFormat;
import org.zowe.apiml.registry.model.Applications;
import org.zowe.apiml.registry.model.ServiceInstance;

import javax.net.ssl.SSLContext;
import java.net.URI;
import java.net.URISyntaxException;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Talks to a Discovery Service over HTTP.
 * <p>
 * Apache HttpClient 5, not the version 4 client Eureka's Jersey transport used.
 * <p>
 * Every read sends {@code Accept: application/json} explicitly. That is not cosmetic: the registry's default
 * representation is XML - no {@code Accept} header, or {@code Accept: *}{@code /*}, both yield
 * {@code application/xml}, as recorded in {@code wire-contract/http-contract.json}. A client that omits the
 * header gets XML and, if it only parses JSON, fails in a way that looks like a corrupt registry.
 */
@Slf4j
public final class HttpRegistryTransport implements RegistryTransport, AutoCloseable {

    /**
     * A syntactically valid stand-in for the per-request URI. Apache HttpClient requests are immutable in the
     * path they were built with, and the real address is only known inside the per-URL failover loop, so each
     * request is created with this and re-addressed there.
     */
    private static final String PLACEHOLDER_URI = "https://placeholder.invalid/";

    private final List<String> serviceUrls;
    private final CloseableHttpClient client;
    private final RegistryCodec codec;
    /** One {@code Authorization} header value per configured URL, {@code null} where that URL sends none. */
    private final List<String> authorizationHeaders;

    /**
     * Which configured URL to try first.
     * <p>
     * Advanced on failure so a client does not keep hammering a node that is down while another is healthy.
     * Eureka's equivalent was a whole resolver/decorator stack; a rotating index over a short list is enough for
     * the handful of Discovery Services an APIML deployment runs.
     */
    private final AtomicInteger preferredUrl = new AtomicInteger();

    /**
     * Basic-auth credentials for the configured Discovery Service; credentials embedded in a configured URL take
     * precedence for that URL only and are never sent to another configured URL.
     *
     * @param userid   the user id, or null for none
     * @param password the password, or null for an empty one
     */
    public record Credentials(String userid, String password) {

        public static final Credentials NONE = new Credentials(null, null);

        @Override
        public String toString() {
            // Never let the password reach a log line through an accidental toString().
            return "Credentials[userid=" + userid + ", password=****]";
        }

    }

    /** The URLs as configured but without embedded credentials, in configuration order. */
    List<String> serviceUrls() {
        return serviceUrls;
    }

    /** The {@code Authorization} header sent to each configured URL, {@code null} where none is sent. */
    List<String> authorizationHeaders() {
        return authorizationHeaders;
    }

    public HttpRegistryTransport(
        List<String> serviceUrls,
        SSLContext sslContext,
        RegistryCodec codec,
        boolean strictHostnameVerification,
        int connectTimeoutMs,
        int readTimeoutMs,
        Credentials credentials
    ) {
        if (serviceUrls == null || serviceUrls.isEmpty()) {
            throw new IllegalArgumentException("At least one Discovery Service URL is required");
        }
        // Credentials can arrive embedded in these URLs; they have to come out before the URL is called.
        var addresses = serviceUrls.stream().map(HttpRegistryTransport::withoutEmbeddedCredentials).toList();
        this.serviceUrls = addresses.stream().map(Address::url).toList();
        for (String url : this.serviceUrls) {
            // Restores the warning the Eureka client's transport emitted for the same configuration
            // (org.zowe.apiml.common.insecureHttpWarning): plain HTTP is only safe when AT-TLS terminates TLS
            // below the application, and without that the credentials and registrations travel in clear text.
            if (url != null && url.regionMatches(true, 0, "http://", 0, "http://".length())) {
                log.warn("Discovery Service URL {} uses plain HTTP; credentials and registrations are sent "
                    + "unencrypted unless server.attlsClient.enabled is true", url);
            }
        }
        var configured = credentials == null ? Credentials.NONE : credentials;
        // Credentials embedded in one configured URL belong to that URL only: another URL in the list may be a
        // different registry and must not learn them. URLs without embedded credentials use the configured set.
        this.authorizationHeaders = addresses.stream()
            .map(address -> address.userid() != null
                ? basicAuthHeader(address.userid(), address.password())
                : basicAuthHeader(configured.userid(), configured.password()))
            .toList();
        this.codec = codec;

        // Host name verification follows the zowe.verifyCertificates mode the way HttpsFactory.getHostnameVerifier()
        // decides it for the rest of APIML: STRICT verifies the certificate chain and the host name; NONSTRICT
        // still verifies the chain with the trust store of the SSLContext but not the host name; DISABLED also
        // skips the chain, because HttpsFactory.getSslContext() then hands out a trust-all context. The transport
        // makes no verification decision of its own.
        var hostnameVerifier = strictHostnameVerification
            ? new DefaultHostnameVerifier()
            : NoopHostnameVerifier.INSTANCE; // NOSONAR: no host name check only with verifyCertificates NONSTRICT or DISABLED
        var socketFactory = SSLConnectionSocketFactoryBuilder.create()
            .setSslContext(sslContext)
            .setHostnameVerifier(hostnameVerifier)
            .build();

        this.client = HttpClients.custom()
            .setConnectionManager(PoolingHttpClientConnectionManagerBuilder.create()
                .setSSLSocketFactory(socketFactory)
                .build())
            // A registry client must stay on the node it addressed; following a redirect would silently read a
            // different registry.
            .disableRedirectHandling()
            .setDefaultRequestConfig(RequestConfig.custom()
                .setConnectTimeout(Timeout.ofMilliseconds(connectTimeoutMs))
                .setResponseTimeout(Timeout.ofMilliseconds(readTimeoutMs))
                .build())
            .build();
    }

    /** A configured Discovery Service URL and whatever credentials were embedded in it. */
    record Address(String url, String userid, String password) {
    }

    private static String basicAuthHeader(String userid, String password) {
        if (userid == null || userid.isEmpty()) {
            return null;
        }
        String secret = password == null ? "" : password;
        return "Basic " + Base64.getEncoder().encodeToString(
            (userid + ":" + secret).getBytes(StandardCharsets.UTF_8));
    }

    /**
     * Takes any credentials out of a configured Discovery Service URL, returning the URL as it may be called.
     * <p>
     * {@code EurekaBasicAuthEnvironmentPostProcessor} injects {@code userid:password@} into
     * {@code apiml.registry.client.serviceUrl.defaultZone} (or its deprecated legacy alias
     * {@code eureka.client.serviceUrl.defaultZone}) whenever {@code apiml.discovery.userid} and
     * {@code apiml.discovery.password} are set, so that registry clients authenticate. The legacy client accepts such
     * a URL, so the injection went unnoticed; this transport calls the registry with Apache HttpClient 5, which
     * refuses a request URI whose authority carries a userinfo component:
     * <pre>
     *   ClientProtocolException: Request URI authority contains deprecated userinfo component
     * </pre>
     * Every registration and every renewal then failed, and the service never appeared in any registry - while the
     * failure was reported as "is unreachable" and read as a network problem, a TLS problem and a credential
     * problem in turn before the cause was named.
     * <p>
     * The credentials are not thrown away: they are used the way this transport sends credentials, as a basic
     * authentication header, taking precedence over the separately configured ones because they are the more
     * specific statement of intent.
     */
    static Address withoutEmbeddedCredentials(String configuredUrl) {
        if (configuredUrl == null || configuredUrl.indexOf('@') < 0) {
            return new Address(configuredUrl, null, null);
        }
        try {
            var uri = URI.create(configuredUrl);
            var userInfo = uri.getUserInfo();
            if (userInfo == null) {
                return new Address(configuredUrl, null, null);
            }
            var withoutUserInfo = new URI(uri.getScheme(), null, uri.getHost(), uri.getPort(),
                uri.getPath(), uri.getQuery(), uri.getFragment()).toString();
            var separator = userInfo.indexOf(':');
            return new Address(
                withoutUserInfo,
                separator < 0 ? userInfo : userInfo.substring(0, separator),
                separator < 0 ? "" : userInfo.substring(separator + 1));
        } catch (IllegalArgumentException | URISyntaxException e) {
            // an URL this method cannot make sense of is left for the transport to report on as it always has
            return new Address(configuredUrl, null, null);
        }
    }

    // ---------------------------------------------------------------------------------------------------------
    // Reads
    // ---------------------------------------------------------------------------------------------------------

    @Override
    public Applications fetchApplications() throws RegistryTransportException {
        return codec.decodeApplications(get("apps"));
    }

    @Override
    public Applications fetchDelta() throws RegistryTransportException {
        return codec.decodeApplications(get("apps/delta"));
    }

    // ---------------------------------------------------------------------------------------------------------
    // Writes
    // ---------------------------------------------------------------------------------------------------------

    @Override
    public void register(ServiceInstance instance) throws RegistryTransportException {
        var post = new HttpPost(PLACEHOLDER_URI);
        post.setEntity(new StringEntity(
            codec.encode(instance, WireFormat.JSON_FULL), ContentType.APPLICATION_JSON, "UTF-8", false));
        execute(post, "apps/" + instance.appName(), status -> status >= 200 && status < 300);
    }

    @Override
    public boolean renew(String appName, String instanceId) throws RegistryTransportException {
        // 404 is not a failure: it is the registry saying it does not know this instance, which the caller turns
        // into a re-registration. Anything else non-2xx is a transport problem.
        var result = execute(new HttpPut(PLACEHOLDER_URI), path(appName, instanceId),
            status -> (status >= 200 && status < 300) || status == 404);
        return result.status() != 404;
    }

    @Override
    public void cancel(String appName, String instanceId) throws RegistryTransportException {
        execute(new HttpDelete(PLACEHOLDER_URI), path(appName, instanceId),
            status -> (status >= 200 && status < 300) || status == 404);
    }

    private static String path(String appName, String instanceId) {
        return "apps/" + appName + "/" + instanceId;
    }

    // ---------------------------------------------------------------------------------------------------------
    // Plumbing
    // ---------------------------------------------------------------------------------------------------------

    private record Result(int status, String body) {
    }

    private String get(String path) throws RegistryTransportException {
        return execute(new HttpGet(PLACEHOLDER_URI), path, status -> status >= 200 && status < 300).body();
    }

    /**
     * Runs a request against each configured URL in turn until one answers acceptably.
     *
     * @param acceptable which status codes count as an answer rather than a failure to try elsewhere
     */
    private Result execute(HttpUriRequestBase request, String path, java.util.function.IntPredicate acceptable)
        throws RegistryTransportException {

        RegistryTransportException last = null;
        int start = preferredUrl.get();

        for (int attempt = 0; attempt < serviceUrls.size(); attempt++) {
            int index = (start + attempt) % serviceUrls.size();
            String base = serviceUrls.get(index);
            String url = base.endsWith("/") ? base + path : base + "/" + path;

            try {
                request.setUri(java.net.URI.create(url));
                // Explicit: the registry serves XML by default.
                request.setHeader(HttpHeaders.ACCEPT, ContentType.APPLICATION_JSON.getMimeType());
                String authorization = authorizationHeaders.get(index);
                if (authorization != null) {
                    request.setHeader(HttpHeaders.AUTHORIZATION, authorization);
                } else {
                    // The request object is reused across the failover loop, so a header set for an earlier URL
                    // would otherwise follow the call to a URL that must not receive it.
                    request.removeHeaders(HttpHeaders.AUTHORIZATION);
                }

                Result result = client.execute(request, response -> {
                    String body = response.getEntity() == null
                        ? null
                        : EntityUtils.toString(response.getEntity(), StandardCharsets.UTF_8);
                    return new Result(response.getCode(), body);
                });

                if (acceptable.test(result.status())) {
                    preferredUrl.set(index);
                    return result;
                }
                last = new RegistryTransportException(
                    "Discovery Service at " + base + " answered " + result.status() + " for " + path);
            } catch (IOException | RuntimeException e) {
                // The cause is named in the message, not only carried. "is unreachable" on its own turned a TLS
                // handshake failure into a connectivity problem and sent the reader to the wrong layer.
                last = new RegistryTransportException(
                    "Discovery Service at " + base + " is unreachable: " + e, e);
            }
        }
        throw last;
    }

    @Override
    public void close() throws IOException {
        client.close();
    }

}
