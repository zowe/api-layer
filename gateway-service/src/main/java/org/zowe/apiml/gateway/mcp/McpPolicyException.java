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

/**
 * The policy file of the embedded policy engine is empty, is not valid YAML or does not describe
 * a valid policy (decision G5 of #5108). The message names the offending rule (or the position of
 * the error) and the line.
 */
public class McpPolicyException extends RuntimeException {

    private static final long serialVersionUID = 1L;

    public McpPolicyException(String message) {
        super(message);
    }

    public McpPolicyException(String message, Throwable cause) {
        super(message, cause);
    }

}
