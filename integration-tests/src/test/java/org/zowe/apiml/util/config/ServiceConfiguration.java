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
import java.util.Collections;
import java.util.List;

@Data
@AllArgsConstructor
@NoArgsConstructor
public abstract class ServiceConfiguration {

    private String scheme;
    private String url;
    private String host;
    /**
     * Comma-separated list of ports positionally paired with {@link #host}, one per host.
     * Resolve a single instance's port with {@link #getPortForHost(String)} instead of reading
     * this value directly - it is only a single number for single-instance configurations.
     */
    private String port;
    private int instances;

    public abstract String getServiceId();

    public boolean isStaticallyRegistred() {
        return false;
    }

    public String getServletContext() {
        return "/";
    }

    public boolean isBasicAuthenticationSupported() {
        return true;
    }

    /**
     * Returns the first host in the list
     */
    public String getFirstHost() {
        return getHosts().get(0);
    }

    /**
     * Returns the list of hosts parsed from the comma-separated {@link #host} field.
     */
    public List<String> getHosts() {
        if (StringUtils.isBlank(this.host)) {
            return Collections.emptyList();
        }
        return Arrays.asList(host.split(","));
    }

    /**
     * Resolve the port for a specific hostname taken from host's comma-separated list,
     * pairing it positionally with ports defined. A single port is shared by all hosts.
     */
    public int getPortForHost(String hostToMatch) {
        var hosts = getHosts();
        if (hosts.isEmpty()) {
            throw new IllegalArgumentException(
                "No host configured for service %s, cannot resolve a port for %s".formatted(getServiceId(), hostToMatch));
        }
        if (StringUtils.isBlank(this.port)) {
            throw new IllegalArgumentException(
                "No port configured for service %s, cannot resolve a port for %s".formatted(getServiceId(), hostToMatch));
        }
        var ports = Arrays.asList(this.port.split(","));

        if (ports.size() == 1) {
            // a single port is shared by all hosts (e.g. the same port on every LPAR)
            return Integer.parseInt(ports.get(0).trim());
        }

        if (hosts.size() != ports.size()) {
            throw new IllegalArgumentException(
                "Host and port must have same length: hosts=%s, ports=%s".formatted(this.host, this.port));
        }

        for (int i = 0; i < hosts.size(); i++) {
            if (hosts.get(i).trim().equalsIgnoreCase(hostToMatch.trim())) {
                return Integer.parseInt(ports.get(i).trim());
            }
        }

        throw new IllegalArgumentException("Hostname %s not found in service configuration".formatted(hostToMatch));
    }

}
