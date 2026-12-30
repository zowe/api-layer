/*
 * This program and the accompanying materials are made available under the terms of the
 * Eclipse Public License v2.0 which accompanies this distribution, and is available at
 * https://www.eclipse.org/legal/epl-v20.html
 *
 * SPDX-License-Identifier: EPL-2.0
 *
 * Copyright Contributors to the Zowe Project.
 */

package org.zowe.apiml.util.config;

import lombok.*;
import org.apache.commons.lang3.StringUtils;

import java.util.Arrays;
import org.zowe.apiml.product.constants.CoreService;

@Data
@EqualsAndHashCode(callSuper = true)
@NoArgsConstructor
public class DiscoveryServiceConfiguration extends ServiceConfiguration {
    private String user;
    private String password;
    private String additionalHost;
    private String additionalPort;

    DiscoveryServiceConfiguration(String scheme, String user, String password, String host, String additionalHost, String port, String additionalPort, int instances) {
        super(scheme, null, host, port, instances);
        this.user = user;
        this.password = password;
        this.additionalHost = additionalHost;
        this.additionalPort = additionalPort;
    }

    public Integer getAdditionalPort() {
        if (StringUtils.isBlank(additionalPort)) {
            return null;
        }
        return Integer.parseInt(additionalPort);
    }

    /**
     * additionalHost is a second host list, separate from the primary getHost() list, paired with
     * additionalPort (a single port shared by all additional hosts, or a comma-separated list of
     * the same length as additionalHost). Falls through to the primary host/port lookup for
     * anything else.
     */
    @Override
    public int getPortForHost(String hostToMatch) {
        if (StringUtils.isNotBlank(additionalHost) && StringUtils.isNotBlank(additionalPort)) {
            var extraHosts = Arrays.asList(additionalHost.split("[,;]"));
            var extraPorts = Arrays.asList(additionalPort.split(","));
            int index = -1;
            for (int i = 0; i < extraHosts.size(); i++) {
                if (extraHosts.get(i).trim().equalsIgnoreCase(hostToMatch.trim())) {
                    index = i;
                    break;
                }
            }
            if (index >= 0) {
                if (extraPorts.size() == extraHosts.size()) {
                    return Integer.parseInt(extraPorts.get(index).trim());
                }
                if (extraPorts.size() == 1) {
                    return Integer.parseInt(extraPorts.get(0).trim());
                }
            }
        }
        return super.getPortForHost(hostToMatch);
    }

    @Override
    public String getServiceId() {
        return CoreService.DISCOVERY.getServiceId();
    }

}
