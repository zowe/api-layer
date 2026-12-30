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

import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;
import org.zowe.apiml.registry.InMemoryServiceRegistry;
import org.zowe.apiml.registry.RegistrySettings;
import org.zowe.apiml.registry.codec.RegistryCodec;
import org.zowe.apiml.registry.model.InstanceStatus;
import org.zowe.apiml.registry.model.Lease;
import org.zowe.apiml.registry.model.ServiceInstance;
import org.zowe.apiml.registry.replication.ReplicationAction;
import org.zowe.apiml.registry.replication.ReplicationBatch;
import org.zowe.apiml.registry.replication.ReplicationItem;
import org.zowe.apiml.registry.spi.RegistryCaller;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * CWE-117: the identifiers in a replication batch come from the peer's request body, so they must not be able to
 * start a new line in the warning logged when an item is refused.
 */
class RegistryReplicationLogSanitizingTest {

    private static final long NOW = 1_700_000_000_000L;

    @Test
    void whenAReplicatedItemIsRefused_thenItsIdentifiersCannotForgeALogLine() {
        var registry = new InMemoryServiceRegistry(RegistrySettings.defaults(), List.of(), () -> NOW);
        var codec = new RegistryCodec();
        var endpoints = new RegistryEndpoints(registry, codec);
        // No hostName: InMemoryServiceRegistry.validateRegistration refuses the registration.
        var instance = ServiceInstance.builder()
            .instanceId("localhost:gateway:10010")
            .appName("GATEWAY\nforged-app")
            .ipAddr("127.0.0.1")
            .port(10010, true)
            .vipAddress("gateway")
            .status(InstanceStatus.UP)
            .lease(Lease.renewable(30, 90, NOW))
            .build();
        var item = new ReplicationItem(ReplicationAction.REGISTER, "GATEWAY\nforged-app",
            "localhost:gateway:10010\r\nZWEAG100E forged line", NOW, "UP", null, instance, null);

        var logger = (Logger) LoggerFactory.getLogger(RegistryEndpoints.class);
        var appender = new ListAppender<ILoggingEvent>();
        appender.start();
        logger.addAppender(appender);
        try {
            endpoints.replicate(codec.encode(new ReplicationBatch(List.of(item))), RegistryCaller.UNIDENTIFIED);
        } finally {
            logger.detachAppender(appender);
        }

        var refusals = appender.list.stream()
            .map(ILoggingEvent::getFormattedMessage)
            .filter(message -> message.contains("Refused replicated"))
            .toList();
        assertFalse(refusals.isEmpty(), "Expected the refused replication item to be logged");
        for (String message : refusals) {
            assertFalse(message.contains("\n"), message);
            assertFalse(message.contains("\r"), message);
            assertTrue(message.contains("GATEWAY forged-app/localhost:gateway:10010 ZWEAG100E forged line"), message);
        }
    }

}
