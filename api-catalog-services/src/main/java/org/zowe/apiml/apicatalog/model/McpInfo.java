/*
 * This program and the accompanying materials are made available under the terms of the
 * Eclipse Public License v2.0 which accompanies this distribution, and is available at
 * https://www.eclipse.org/legal/epl-v20.html
 *
 * SPDX-License-Identifier: EPL-2.0
 *
 * Copyright Contributors to the Zowe Project.
 */

package org.zowe.apiml.apicatalog.model;

import io.swagger.v3.oas.annotations.media.Schema;
import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.io.Serial;
import java.io.Serializable;

/**
 * MCP information of an API service.
 */
@Data
@NoArgsConstructor
@AllArgsConstructor
public class McpInfo implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;

    @Schema(description = "Whether the service is registered as MCP-enabled")
    private boolean enabled;

    @Schema(description = "The Gateway URL path of the service's MCP endpoint")
    private String path;

}
