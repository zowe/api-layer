/*
 * This program and the accompanying materials are made available under the terms of the
 * Eclipse Public License v2.0 which accompanies this distribution, and is available at
 * https://www.eclipse.org/legal/epl-v20.html
 *
 * SPDX-License-Identifier: EPL-2.0
 *
 * Copyright Contributors to the Zowe Project.
 */

package org.zowe.apiml.zaas;

import com.fasterxml.jackson.annotation.JsonIgnore;
import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonInclude;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.util.List;

@Data
@NoArgsConstructor
@AllArgsConstructor
@Builder
@JsonIgnoreProperties(ignoreUnknown = true)
public class ZaasTokenResponse {

    private String cookieName;
    private String headerName;
    private String token;
    /**
     * Optional agent identity of the validated access token: the OAuth client ({@code client_id},
     * else {@code azp}) of an OIDC access token validated by ZAAS. Absent for every other
     * credential and when the response of an older ZAAS does not carry it.
     */
    @JsonInclude(JsonInclude.Include.NON_NULL)
    private String agentId;
    @JsonIgnore // to avoid a breaking change, this value is needed only in Otel via API call, not rest
    private String userId;
    @JsonIgnore // to avoid a breaking change, this value is needed only in Otel via API call, not rest
    private List<String> distributedIds;
    @JsonIgnore // to avoid a breaking change, this value is needed only in Otel via API call, not rest
    private String authSourceType;

}
