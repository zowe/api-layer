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
//    @Setter(AccessLevel.NONE)
    private String additionalHost;
//    @Getter(AccessLevel.NONE)
    private String additionalPort;

    DiscoveryServiceConfiguration(String scheme, String user, String password, String host, String additionalHost, String port, String additionalPort, int instances) {
        super(scheme, null, host, port, instances);
        this.user = user;
        this.password = password;
        this.additionalHost = additionalHost;
        this.additionalPort = additionalPort;
    }
//
//    public void setAdditionalHost(String additionalHost) {
//        this.additionalHost = Objects.requireNonNullElse(additionalHost, "");
//    }
//
//    public void setAdditionalPort(String additionalPort) {
//        this.additionalHost = Objects.requireNonNullElse(additionalPort, "");
//    }
//
//    //
//    public void setAdditionalHost(String additionalHost) {
//        if (additionalHost == null) {
//            this.additionalHost = "";
//        } else {
//            this.additionalHost = additionalHost.trim();
//        }
//    }

//    public void setAdditionalPort(String additionalPort) {
//        if (additionalPort != null) {
//            this.additionalPort = Integer.parseInt(additionalPort.trim());
//        }
//    }

    public Integer getAdditionalPort() {
        if (StringUtils.isBlank(additionalPort)) { return null; }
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

    //TODO - make additional host single
    //Reconsider complexity of supporting multiple values for the additional hosts

//    /**
//     * additionalHost is a second host list, separate from getHost(), so it needs its own
//     * lookup against additionalConnectPorts (comma-list, for more than one additional instance,
//     * e.g. apiml-2 AND apiml-3) / additionalPort (single value, the common 2-instance case),
//     * falling through to the primary host/connectPorts lookup for anything else.
//     */
//    @Override
//    public int getPortForHost(String host) {
//        if(StringUtils.isBlank(getAdditionalHost()) || StringUtils.isBlank(getAdditionalPort())) {
//            super.getPortForHost(host);
//        }
//
//        String[] hostArr = getAdditionalHost().split(",");
//        String[] portArr = getAdditionalPort().split(",");
//
//        if (hostArr.length != portArr.length) {
//            throw new IllegalArgumentException("Host and port must have same length");
//        }
//
//        for (int i = 0; i < hostArr.length; i++) {
//            if (hostArr[i].trim().equalsIgnoreCase(host.trim())) {
//                return Integer.parseInt(portArr[i].trim());
//            }
//        }
//        return super.getPortForHost(host);
//    }

}

