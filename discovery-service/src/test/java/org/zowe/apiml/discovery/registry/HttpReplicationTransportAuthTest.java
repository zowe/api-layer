/*
 * This program and the accompanying materials are made available under the terms of the
 * Eclipse Public License v2.0 which accompanies this distribution, and is available at
 * https://www.eclipse.org/legal/epl-v20.html
 *
 * SPDX-License-Identifier: EPL-2.0
 *
 * Copyright Contributors to the Zowe Project.
 */

package org.zowe.apiml.discovery.registry;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import javax.net.ssl.SSLContext;
import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.zowe.apiml.registry.codec.RegistryCodec;
import org.zowe.apiml.registry.replication.ReplicationBatch;
import org.zowe.apiml.registry.replication.ReplicationTransport.ReplicationTransportException;

/**
 * The credentials peer replication calls with.
 * <p>
 * A protected Discovery Service answers an unauthenticated batch with 401, and the sender only sees "failed N
 * consecutive replication attempts" - so the nodes quietly stop converging on each other's registrations while
 * both look healthy. That is what the 2-instance modulith showed: the peer's Gateway never appeared, and the
 * startup check waited for it until the job timed out.
 */
class HttpReplicationTransportAuthTest {

    @Test
    @DisplayName("Configured credentials become a basic authentication header")
    void thenCredentialsBecomeTheHeader() {
        String expected = "Basic " + Base64.getEncoder()
            .encodeToString("eureka:password".getBytes(StandardCharsets.UTF_8));

        assertEquals(expected, HttpReplicationTransport.basicAuthorization("eureka", "password"));
    }

    @Test
    @DisplayName("No configured user id means no header at all")
    void thenNoUseridMeansNoHeader() {
        assertNull(HttpReplicationTransport.basicAuthorization(null, "password"));
        assertNull(HttpReplicationTransport.basicAuthorization("", "password"));
    }

    @Test
    @DisplayName("A plain HTTP peer URL is refused when AT-TLS is not enabled")
    void thenPlainHttpPeerIsRefusedWithoutAttls() throws Exception {
        try (HttpReplicationTransport transport = new HttpReplicationTransport(
            SSLContext.getDefault(), new RegistryCodec(), true, false,
            new HttpReplicationTransport.ConnectionSettings(1000, 1000, 1), "eureka", "password")) {

            var failure = assertThrows(ReplicationTransportException.class,
                () -> transport.send("http://discovery-service-2:10011/eureka", new ReplicationBatch(List.of())));

            assertTrue(failure.getMessage().contains("plain HTTP"),
                "the refusal must name the reason so the operator knows why replication is not happening");
        }
    }

}
