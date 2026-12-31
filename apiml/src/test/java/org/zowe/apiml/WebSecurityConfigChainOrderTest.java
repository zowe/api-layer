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

import org.junit.jupiter.api.Test;
import org.springframework.context.annotation.Bean;
import org.springframework.core.annotation.Order;
import org.springframework.security.web.server.SecurityWebFilterChain;
import org.zowe.apiml.caching.config.SpringSecurityConfig;
import org.zowe.apiml.gateway.config.WebSecurity;

import java.lang.reflect.Method;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The security chains of one API ML process are selected by their {@link Order}: two chains that accept the
 * same request are decided by it, and a chain without one ranks behind every chain that has one. The order
 * therefore belongs in the code, not in bean creation order.
 * <p>
 * {@code discoveryBasicAuthOrToken} is the policy of the internal discovery connector. Every chain that
 * serves the external connectors has to run after it, or it would claim its paths on the internal connector
 * again - which is how the Gateway and ZAAS endpoints that require a client certificate became reachable
 * there with a user token.
 */
class WebSecurityConfigChainOrderTest {

    private static final String DISCOVERY_CONNECTOR_POLICY_CHAIN = "discoveryBasicAuthOrToken";

    /**
     * The chains that belong to the internal discovery connector, plus the health chain, which serves the
     * external connectors and hands the same paths on the internal connector to the policy chain.
     */
    private static final List<String> CHAINS_BEFORE_OR_AT_THE_DISCOVERY_CONNECTOR_POLICY = List.of(
        "discoveryServiceClientCertificateFilterChain",
        "discoveryServiceBasicAuthOrTokenOrCertFilterChain",
        "healthEndpointFilterChain",
        "discoveryAllowedEndpoints",
        DISCOVERY_CONNECTOR_POLICY_CHAIN
    );

    /**
     * The configurations that declare a security chain in one process: the API ML modulith configuration and
     * the two modules whose chains it brings in.
     */
    private static List<Class<?>> chainConfigurations() {
        return List.of(WebSecurityConfig.class, WebSecurity.class, SpringSecurityConfig.class);
    }

    private static Map<String, Integer> chainOrders() {
        var result = new LinkedHashMap<String, Integer>();
        for (var configuration : chainConfigurations()) {
            for (Method method : configuration.getDeclaredMethods()) {
                if (!method.isAnnotationPresent(Bean.class)
                    || !SecurityWebFilterChain.class.isAssignableFrom(method.getReturnType())) {
                    continue;
                }
                var order = method.getAnnotation(Order.class);
                assertNotNull(order, configuration.getSimpleName() + "." + method.getName() + " has no explicit @Order");
                assertFalse(result.containsKey(method.getName()), "Two chains are named " + method.getName());
                result.put(method.getName(), order.value());
            }
        }
        return result;
    }

    @Test
    void everyChainDeclaresAnOrderAndNoTwoChainsShareOne() {
        var orders = chainOrders();

        assertTrue(orders.size() >= 20, "Found only " + orders.size() + " security chains");
        var seen = new LinkedHashMap<Integer, String>();
        orders.forEach((name, order) -> {
            String other = seen.put(order, name);
            assertNull(other, "The chains " + other + " and " + name + " share the order " + order);
        });
    }

    @Test
    void theDiscoveryConnectorPolicyRunsBeforeEveryChainOfTheExternalConnectors() {
        var orders = chainOrders();
        var policyOrder = orders.get(DISCOVERY_CONNECTOR_POLICY_CHAIN);
        assertNotNull(policyOrder, "The discovery connector policy chain is missing");

        orders.forEach((name, order) -> {
            if (CHAINS_BEFORE_OR_AT_THE_DISCOVERY_CONNECTOR_POLICY.contains(name)) {
                assertTrue(order <= policyOrder, name + " runs after the discovery connector policy chain " + policyOrder);
            } else {
                assertTrue(order > policyOrder, name + " runs before the discovery connector policy chain "
                    + policyOrder + " and would claim its paths on the internal discovery connector");
            }
        });
    }

    @Test
    void theSpecificApiCatalogChainRunsBeforeTheGenericOne() {
        var orders = chainOrders();

        assertTrue(orders.get("apiCatalogCertEndpoints") < orders.get("apiCatalogAuthenticatedEndpoints"),
            "Both chains accept /apicatalog/api/v1/static-api/refresh; the one that supports certificate "
                + "authentication has to decide it");
    }

}
