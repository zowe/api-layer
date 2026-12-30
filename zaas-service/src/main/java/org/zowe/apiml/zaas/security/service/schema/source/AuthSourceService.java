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

import jakarta.servlet.http.HttpServletRequest;
import java.util.Optional;

/**
 * Interface represents main methods of service which gets the source of authentication and process it.
 */
public interface AuthSourceService {
    /**
     * Core method of the interface. Gets specific source of authentication from request and defines precedence
     * in case if more than one source is present.
     * @return AuthSource object which hold original source of authentication (JWT token, client certificate etc.)
     */
    Optional<AuthSource> getAuthSourceFromRequest(HttpServletRequest request);

    /**
     * Implements validation logic for specific source of authentication.
     * @param authSource AuthSource object which hold original source of authentication (JWT token, client certificate etc.)
     * @return true if authentication source is valid
     */
    boolean isValid(AuthSource authSource);

    /**
     * Parses the source of authentication and provides basic details like userId or expiration date.
     * @param authSource AuthSource object which hold original source of authentication (JWT token, client certificate etc.)
     * @return authentication source in parsed form
     */
    AuthSource.Parsed parse(AuthSource authSource);

    /**
     * Validates credentials and resolves the caller without issuing credentials or authentication
     * audit records. Sources whose parsing performs auditing must override this method.
     *
     * @return the mapped user ID, or null if no validated identity is available
     */
    default String resolveUserId(AuthSource authSource) {
        if (!isValid(authSource)) {
            return null;
        }
        AuthSource.Parsed parsed = parse(authSource);
        return parsed == null ? null : parsed.getUserId();
    }

    String getJWT(AuthSource authSource);

    /**
     * Provides the Zowe JWT for the authentication source, carrying the actor claim of a
     * delegation token when an actor is requested (decision G4 of #5108).
     *
     * @param authSource AuthSource object which hold original source of authentication (JWT token, client certificate etc.)
     * @param actorId    agent identity put into the {@code act} claim of the minted token, {@code null}
     *                   or blank when the token must not carry the claim; a token of the source that
     *                   is passed through unchanged is never nested
     * @return the Zowe JWT, with {@code "act": {"sub": "<actorId>"}} when the actor is requested
     *     and the source mints the token
     */
    String getJWT(AuthSource authSource, String actorId);
}
