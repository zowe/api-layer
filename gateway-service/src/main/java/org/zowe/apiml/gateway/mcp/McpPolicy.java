/*
 * This program and the accompanying materials are made available under the terms of the
 * Eclipse Public License v2.0 which accompanies this distribution, and is available at
 * https://www.eclipse.org/legal/epl-v20.html
 *
 * SPDX-License-Identifier: EPL-2.0
 *
 * Copyright Contributors to the Zowe Project.
 */

package org.zowe.apiml.gateway.mcp;

import java.util.List;

/**
 * Loaded policy of the embedded policy engine (decision G5 of #5108): the format version, the
 * effect applied when no rule matches and the rules in the order they are evaluated (first match
 * wins).
 *
 * @param version       format version of the policy, {@value McpPolicyLoader#SUPPORTED_VERSION}
 * @param defaultEffect effect applied when no rule matches, {@link McpPolicyEffect#ALLOW} when
 *                      omitted
 * @param rules         rules of the policy in the order they are evaluated
 */
public record McpPolicy(int version, McpPolicyEffect defaultEffect, List<McpPolicyRule> rules) {

    public McpPolicy {
        defaultEffect = (defaultEffect == null) ? McpPolicyEffect.ALLOW : defaultEffect;
        rules = (rules == null) ? List.of() : List.copyOf(rules);
    }

}
