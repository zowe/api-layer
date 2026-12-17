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

import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.util.HashSet;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class RandomPortsTest {

    @ParameterizedTest
    @ValueSource(ints = { 1, 2, 3 })
    void givenSize_whenGenerateUniquePorts_thenReturnRequestedNumberOfDistinctPorts(int size) {
        List<Integer> ports = RandomPorts.generateUniquePorts(size);

        assertNotNull(ports);
        assertEquals(size, ports.size());
        ports.forEach(Assertions::assertNotNull);
        assertEquals(size, new HashSet<>(ports).size());
        ports.forEach(port -> assertTrue(RandomPort.available(port)));
    }

}
