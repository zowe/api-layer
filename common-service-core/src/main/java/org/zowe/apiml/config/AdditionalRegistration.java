/*
 * This program and the accompanying materials are made available under the terms of the
 * Eclipse Public License v2.0 which accompanies this distribution, and is available at
 * https://www.eclipse.org/legal/epl-v20.html
 *
 * SPDX-License-Identifier: EPL-2.0
 *
 * Copyright Contributors to the Zowe Project.
 */

package org.zowe.apiml.config;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.util.List;

@Data
@Builder
@AllArgsConstructor
@NoArgsConstructor
public class AdditionalRegistration {

    private String discoveryServiceUrls;
    private List<Route> routes;

    /**
     * Hides credentials an operator embedded in configured URLs before they reach a log line.
     */
    public static String maskCredentials(String urls) {
        if (urls == null) {
            return null;
        }
        return urls.replaceAll("(//)[^/@\\s]+@", "$1*****@");
    }

    /**
     * URLs may carry the only credentials an additional registration authenticates with, so the generated
     * {@code @Data} toString would print them in clear wherever a registration is logged.
     */
    @Override
    public String toString() {
        return "AdditionalRegistration(discoveryServiceUrls=" + maskCredentials(discoveryServiceUrls)
            + ", routes=" + routes + ")";
    }

    @Data
    @AllArgsConstructor
    @NoArgsConstructor
    public static class Route {
        private String gatewayUrl;
        private String serviceUrl;
    }
}
