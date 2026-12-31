/*
 * This program and the accompanying materials are made available under the terms of the
 * Eclipse Public License v2.0 which accompanies this distribution, and is available at
 * https://www.eclipse.org/legal/epl-v20.html
 *
 * SPDX-License-Identifier: EPL-2.0
 *
 * Copyright Contributors to the Zowe Project.
 */

package org.zowe.apiml.discovery.registry.interceptor;

import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;
import org.zowe.apiml.registry.model.DataCenterInfo;
import org.zowe.apiml.registry.model.InstanceStatus;
import org.zowe.apiml.registry.model.PortInfo;
import org.zowe.apiml.registry.model.ServiceInstance;

import java.util.LinkedHashMap;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * CWE-117: the conformance warnings name the registrant's instanceId, appName and serviceId, which come from the
 * registration body, so a line break in them must not start a new log entry.
 */
class ConformanceWarningInterceptorTest {

    @Test
    void whenTheIdentifiersContainsLineBreaks_thenTheWarningsStayOnOneLine() {
        var instance = ServiceInstance.builder()
            .instanceId("localhost:bad\napp:10010")
            .appName("bad\napp")
            .hostName("localhost")
            .ipAddr("127.0.0.1")
            .port(new PortInfo(10010, false))
            .securePort(new PortInfo(10010, true))
            .homePageUrl("https://localhost:10010/")
            .status(InstanceStatus.UP)
            .dataCenterInfo(DataCenterInfo.MY_OWN)
            .metadata(new LinkedHashMap<>())
            .build();

        var logger = (Logger) LoggerFactory.getLogger(ConformanceWarningInterceptor.class);
        var appender = new ListAppender<ILoggingEvent>();
        appender.start();
        logger.addAppender(appender);
        try {
            new ConformanceWarningInterceptor().intercept(instance);
        } finally {
            logger.detachAppender(appender);
        }

        var warnings = appender.list.stream().map(ILoggingEvent::getFormattedMessage).toList();
        assertFalse(warnings.isEmpty(), "Expected conformance warnings for the non-conformant identity");
        for (String message : warnings) {
            assertFalse(message.contains("\n"), message);
            assertFalse(message.contains("\r"), message);
        }
        assertTrue(warnings.stream().anyMatch(message -> message.contains("localhost:bad app:10010")), warnings.toString());
        assertTrue(warnings.stream().anyMatch(message -> message.contains("Invalid serviceId [bad app]")), warnings.toString());
    }

}
