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

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class AdditionalRegistrationTest {

    @Test
    void toStringMasksCredentialsEmbeddedInDiscoveryServiceUrls() {
        var registration = AdditionalRegistration.builder()
            .discoveryServiceUrls("https://user:dummy-pw@host:10011/eureka")
            .build();

        assertThat(registration.toString())
            .contains("host:10011")
            .doesNotContain("dummy-pw");
    }

    @Test
    void maskCredentialsHidesUserInfoAndKeepsTheRestOfEachUrl() {
        assertThat(AdditionalRegistration.maskCredentials(
            "https://user:dummy-pw@registry-1:10011/eureka,https://registry-2:10011/eureka"))
            .isEqualTo("https://*****@registry-1:10011/eureka,https://registry-2:10011/eureka");
        assertThat(AdditionalRegistration.maskCredentials(null)).isNull();
    }

    @Test
    void toStringWithoutCredentialsKeepsTheUrlsUnchanged() {
        var registration = AdditionalRegistration.builder()
            .discoveryServiceUrls("https://host:10011/eureka")
            .build();

        assertThat(registration.toString()).contains("https://host:10011/eureka");
    }
}
