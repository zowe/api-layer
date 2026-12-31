/*
 * This program and the accompanying materials are made available under the terms of the
 * Eclipse Public License v2.0 which accompanies this distribution, and is available at
 * https://www.eclipse.org/legal/epl-v20.html
 *
 * SPDX-License-Identifier: EPL-2.0
 *
 * Copyright Contributors to the Zowe Project.
 */

package org.zowe.apiml.discovery.registry.interceptor;

import lombok.extern.slf4j.Slf4j;
import org.zowe.apiml.message.log.ApimlLogger;
import org.zowe.apiml.message.yaml.YamlMessageServiceInstance;
import org.zowe.apiml.registry.RegistryAccessDeniedException;
import org.zowe.apiml.registry.RegistryReplicationDeniedException;
import org.zowe.apiml.registry.model.ServiceInstance;
import org.zowe.apiml.registry.spi.RegistrationInterceptor;
import org.zowe.apiml.registry.spi.RegistryCaller;
import org.zowe.apiml.registry.spi.RegistryOperation;

import javax.security.auth.x500.X500Principal;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.concurrent.ConcurrentHashMap;

/**
 * The registry ownership policy (finding R-2, proposed answer Q6).
 * <p>
 * The registry API authenticates its callers - a trusted client certificate, or HTTP Basic authentication when
 * certificate verification is disabled - but does not authorise them: any authenticated client can write any
 * service's registration. This interceptor closes that gap when the operator configures who owns what.
 * <p>
 * The ownership mapping assigns principals (the subject distinguished name of the client certificate, or the
 * basic-auth user name when certificate verification is disabled) to the serviceIds they may write. The policy
 * has three modes:
 * <ul>
 *     <li>{@code off} - no check at all;</li>
 *     <li>{@code warn} (the default) - every write to a service the caller is not mapped to is allowed and
 *         reported once per (principal, serviceId) at WARN, so an operator can build the mapping from real
 *         traffic before enforcing it;</li>
 *     <li>{@code enforce} - such a write is refused with {@link RegistryAccessDeniedException} before the
 *         registry is touched.</li>
 * </ul>
 * With no mapping configured the policy is a no-op in every mode: the default Zowe install shares one server
 * certificate across components, so subject-based ownership only means something once an operator configures it.
 * <p>
 * A caller that presents no identity owns nothing: in {@code enforce} mode an unidentified write to a mapped
 * deployment is refused, rather than let through.
 * <p>
 * Peer replication ({@code POST /eureka/peerreplication/batch}) is not a per-service write - its items carry the
 * peer semantics and skip the ownership check - so it is restricted at the batch level instead: with a mapping
 * configured in {@code enforce} mode only a principal listed in {@code apiml.registry.ownership.peers} may
 * submit a batch (refused with {@link RegistryReplicationDeniedException}); {@code warn} reports an unlisted
 * caller once and lets it through.
 */
@Slf4j
public class OwnershipInterceptor implements RegistrationInterceptor {

    static final String OWNERSHIP_DENIED_KEY = "org.zowe.apiml.discovery.registry.ownershipDenied";
    static final String PEER_REPLICATION_DENIED_KEY = "org.zowe.apiml.discovery.registry.peerReplicationDenied";

    private static final String UNIDENTIFIED = "unidentified";

    /** What the policy does with a write by a principal that is not mapped to the target service. */
    public enum Mode {
        OFF,
        WARN,
        ENFORCE;

        public static Mode parse(String value) {
            if (value == null || value.isBlank()) {
                return WARN;
            }
            return switch (value.trim().toLowerCase(Locale.ROOT)) {
                case "off" -> OFF;
                case "warn" -> WARN;
                case "enforce" -> ENFORCE;
                default -> throw new IllegalArgumentException(
                    "apiml.registry.ownership.mode must be one of off, warn, enforce but was '" + value.trim() + "'");
            };
        }
    }

    private final Mode mode;
    private final Map<String, Set<String>> ownership;
    private final Set<String> peers;
    private final ApimlLogger apimlLog;
    /** Reported pairs already logged in WARN mode - one line per pair, not per request. */
    private final Set<String> reported = ConcurrentHashMap.newKeySet();

    public OwnershipInterceptor(Mode mode, String mapping) {
        this(mode, mapping, "");
    }

    public OwnershipInterceptor(Mode mode, String mapping, String peers) {
        this(mode, parseMapping(mapping), parsePeers(peers),
            ApimlLogger.of(OwnershipInterceptor.class, YamlMessageServiceInstance.getInstance()));
    }

    OwnershipInterceptor(Mode mode, Map<String, Set<String>> ownership, ApimlLogger apimlLog) {
        this(mode, ownership, Set.of(), apimlLog);
    }

    OwnershipInterceptor(Mode mode, Map<String, Set<String>> ownership, Set<String> peers, ApimlLogger apimlLog) {
        this.mode = mode == null ? Mode.WARN : mode;
        this.ownership = ownership;
        this.peers = peers;
        this.apimlLog = apimlLog;
    }

    /**
     * Parses {@code apiml.registry.ownership.mapping}: entries separated by {@code ;}, each
     * {@code <principal>=><serviceId>[,<serviceId>...]}.
     * <p>
     * The separator is {@code =>} rather than {@code =} because a distinguished name is full of {@code =}
     * signs ({@code CN=gateway,OU=api,O=Zowe}); serviceIds are matched case-insensitively. A malformed entry is
     * rejected at startup rather than silently dropped, because an operator who mistypes an ownership rule must
     * not end up with a policy that quietly allows what it was meant to refuse.
     * <p>
     * A principal that is a valid distinguished name is normalised through {@link X500Principal} to the RFC 2253
     * form the certificate subject is read in, so the spacing {@code keytool} prints
     * ({@code CN=gateway, OU=api, O=Zowe}) matches as well. A basic-auth user name is kept verbatim.
     */
    public static Map<String, Set<String>> parseMapping(String mapping) {
        if (mapping == null || mapping.isBlank()) {
            return Map.of();
        }
        Map<String, Set<String>> parsed = new LinkedHashMap<>();
        for (String entry : mapping.split(";")) {
            if (entry.isBlank()) {
                continue;
            }
            int separator = entry.indexOf("=>");
            if (separator < 0) {
                throw new IllegalArgumentException(
                    "Invalid apiml.registry.ownership.mapping entry '" + entry.trim()
                        + "': expected '<principal>=><serviceId>[,<serviceId>...]'");
            }
            String principal = normalizePrincipal(entry.substring(0, separator));
            String serviceIds = entry.substring(separator + 2).trim();
            if (principal.isEmpty() || serviceIds.isEmpty()) {
                throw new IllegalArgumentException(
                    "Invalid apiml.registry.ownership.mapping entry '" + entry.trim()
                        + "': both the principal and at least one serviceId are required");
            }
            Set<String> services = parsed.computeIfAbsent(principal, key -> new TreeSet<>());
            for (String serviceId : serviceIds.split(",")) {
                if (!serviceId.isBlank()) {
                    services.add(serviceId.trim().toLowerCase(Locale.ROOT));
                }
            }
            if (services.isEmpty()) {
                throw new IllegalArgumentException(
                    "Invalid apiml.registry.ownership.mapping entry '" + entry.trim()
                        + "': at least one serviceId is required");
            }
        }
        return Collections.unmodifiableMap(parsed);
    }

    /**
     * Parses {@code apiml.registry.ownership.peers}: the principals allowed to submit a replication batch when
     * the policy is enforcing and a mapping is configured. A {@code ;}-separated list of the same principal
     * forms as the mapping - a certificate subject distinguished name or, in DISABLED certificate mode, a
     * basic-auth user name (which never contains {@code ;}).
     */
    public static Set<String> parsePeers(String peers) {
        if (peers == null || peers.isBlank()) {
            return Set.of();
        }
        Set<String> parsed = new TreeSet<>();
        for (String peer : peers.split(";")) {
            if (!peer.isBlank()) {
                parsed.add(normalizePrincipal(peer));
            }
        }
        return Collections.unmodifiableSet(parsed);
    }

    /**
     * A distinguished name is matched in the RFC 2253 form the certificate subject is read in, so operator
     * input with the spacing {@code keytool} prints still matches. Input that does not parse as a DN is a
     * basic-auth user name and is kept as it is.
     */
    static String normalizePrincipal(String principal) {
        String trimmed = principal == null ? "" : principal.trim();
        if (trimmed.isEmpty()) {
            return trimmed;
        }
        try {
            return new X500Principal(trimmed).getName();
        } catch (IllegalArgumentException e) {
            return trimmed;
        }
    }

    @Override
    public ServiceInstance intercept(ServiceInstance instance) {
        return instance;
    }

    @Override
    public void authorize(RegistryOperation operation, String appName, String instanceId, RegistryCaller caller) {
        if (mode == Mode.OFF || ownership.isEmpty()) {
            return;
        }
        String serviceId = appName == null ? "" : appName.toLowerCase(Locale.ROOT);
        String principal = caller == null ? null : caller.principal();
        if (principal != null && ownership.getOrDefault(principal, Set.of()).contains(serviceId)) {
            return;
        }

        String shownPrincipal = sanitize(principal == null ? UNIDENTIFIED : principal);
        String shownService = sanitize(serviceId);
        if (mode == Mode.WARN) {
            if (reported.add(String.valueOf(principal) + '\u0000' + serviceId)) {
                apimlLog.log(OWNERSHIP_DENIED_KEY, shownPrincipal, shownService);
            }
            return;
        }
        apimlLog.log(OWNERSHIP_DENIED_KEY, shownPrincipal, shownService);
        throw new RegistryAccessDeniedException(shownPrincipal, shownService);
    }

    @Override
    public void authorizeReplication(RegistryCaller caller) {
        if (mode == Mode.OFF || ownership.isEmpty()) {
            return;
        }
        String principal = caller == null ? null : caller.principal();
        if (principal != null && peers.contains(principal)) {
            return;
        }

        String shownPrincipal = sanitize(principal == null ? UNIDENTIFIED : principal);
        if (mode == Mode.WARN) {
            if (reported.add("\u0000replication\u0000" + principal)) {
                apimlLog.log(PEER_REPLICATION_DENIED_KEY, shownPrincipal);
            }
            return;
        }
        apimlLog.log(PEER_REPLICATION_DENIED_KEY, shownPrincipal);
        throw new RegistryReplicationDeniedException(shownPrincipal);
    }

    @Override
    public int order() {
        // After the domain allow list; the ownership policy is the last word on a client write.
        return 40;
    }

    /** Neutralises control characters so a caller-controlled identifier cannot forge log lines (CWE-117). */
    static String sanitize(String value) {
        if (value == null) {
            return "";
        }
        StringBuilder out = new StringBuilder(value.length());
        for (int i = 0; i < value.length(); i++) {
            char c = value.charAt(i);
            out.append(c < 0x20 || c == 0x7f ? '_' : c);
        }
        return out.toString();
    }

}
