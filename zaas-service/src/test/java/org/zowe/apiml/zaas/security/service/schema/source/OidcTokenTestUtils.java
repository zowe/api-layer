/*
 * This program and the accompanying materials are made available under the terms of the
 * Eclipse Public License v2.0 which accompanies this distribution, and is available at
 * https://www.eclipse.org/legal/epl-v20.html
 *
 * SPDX-License-Identifier: EPL-2.0
 *
 * Copyright Contributors to the Zowe Project.
 */

package org.zowe.apiml.zaas.security.service.schema.source;

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.stream.Collectors;

/**
 * Builds OIDC access tokens with arbitrary claims for unit tests. The signature is not valid for
 * anybody; ZAAS reads the claims of an already validated token only.
 */
public final class OidcTokenTestUtils {

    private OidcTokenTestUtils() {
        throw new IllegalStateException("Utility class");
    }

    public static String token(Map<String, Object> claims) {
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("sub", "testuser");
        payload.put("iat", Instant.now().getEpochSecond());
        payload.put("exp", Instant.now().plusSeconds(600).getEpochSecond());
        payload.putAll(claims);

        return encode("{\"typ\":\"JWT\",\"alg\":\"RS256\"}") + "." + encode(toJson(payload)) + ".c2lnbmF0dXJl";
    }

    private static String encode(String json) {
        return Base64.getUrlEncoder().withoutPadding().encodeToString(json.getBytes(StandardCharsets.UTF_8));
    }

    private static String toJson(Map<String, Object> claims) {
        return claims.entrySet().stream()
            .map(entry -> "\"" + entry.getKey() + "\":" + value(entry.getValue()))
            .collect(Collectors.joining(",", "{", "}"));
    }

    private static String value(Object value) {
        if (value instanceof String text) {
            return "\"" + text + "\"";
        }
        return String.valueOf(value);
    }

}
