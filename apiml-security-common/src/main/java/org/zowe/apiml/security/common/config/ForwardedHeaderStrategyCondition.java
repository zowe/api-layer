/*
 * This program and the accompanying materials are made available under the terms of the
 * Eclipse Public License v2.0 which accompanies this distribution, and is available at
 * https://www.eclipse.org/legal/epl-v20.html
 *
 * SPDX-License-Identifier: EPL-2.0
 *
 * Copyright Contributors to the Zowe Project.
 */

package org.zowe.apiml.security.common.config;

import org.springframework.context.annotation.Condition;
import org.springframework.context.annotation.ConditionContext;
import org.springframework.core.type.AnnotatedTypeMetadata;

/**
 * Matches when forwarded header processing is delegated to Spring Framework,
 * via either the current property ({@code server.request.header.forwarded.strategy})
 * or its deprecated predecessor ({@code server.forward-headers-strategy}, which
 * Boot maps at bean-binding time and therefore never appears under the new
 * property name in the environment). Only then is a
 * {@link ForwardedHeaderTransformer} bean in charge of the request.
 */
class ForwardedHeaderStrategyCondition implements Condition {

    static final String CURRENT_PROPERTY = "server.request.header.forwarded.strategy";
    static final String DEPRECATED_PROPERTY = "server.forward-headers-strategy";

    @Override
    public boolean matches(ConditionContext context, AnnotatedTypeMetadata metadata) {
        String strategy = context.getEnvironment().getProperty(CURRENT_PROPERTY);
        if (strategy == null) {
            strategy = context.getEnvironment().getProperty(DEPRECATED_PROPERTY);
        }
        return "framework".equalsIgnoreCase(strategy);
    }

}
