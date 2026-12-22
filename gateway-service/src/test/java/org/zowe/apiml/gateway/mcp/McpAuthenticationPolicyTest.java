/*
 * This program and the accompanying materials are made available under the terms of the
 * Eclipse Public License v2.0 which accompanies this distribution, and is available at
 * https://www.eclipse.org/legal/epl-v20.html
 *
 * SPDX-License-Identifier: EPL-2.0
 *
 * Copyright Contributors to the Zowe Project.
 */

package org.zowe.apiml.gateway.mcp;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.LoggerContext;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;
import org.zowe.apiml.auth.AuthenticationScheme;
import org.zowe.apiml.message.yaml.YamlMessageService;
import org.zowe.apiml.mcp.McpServiceMetadata;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class McpAuthenticationPolicyTest {

    private static final String SERVICE_ID = "mcp-service";

    private final McpAuthenticationPolicy policy =
        new McpAuthenticationPolicy(new YamlMessageService("/gateway-log-messages.yml"), "");

    private List<ILoggingEvent> warnings(Runnable action) {
        LoggerContext context = (LoggerContext) LoggerFactory.getILoggerFactory();
        ch.qos.logback.classic.Logger logger = context.getLogger(McpAuthenticationPolicy.class);
        Level previousLevel = logger.getLevel();
        ListAppender<ILoggingEvent> appender = new ListAppender<>();
        appender.setContext(context);
        appender.start();
        logger.setLevel(Level.WARN);
        logger.addAppender(appender);
        try {
            action.run();
        } finally {
            logger.detachAppender(appender);
            logger.setLevel(previousLevel);
        }
        return appender.list.stream()
            .filter(event -> event.getLevel() == Level.WARN)
            .toList();
    }

    @Nested
    class SupportedSchemes {

        @Test
        void givenSchemeReplacingCredentials_whenCheck_thenClientCredentialsAreNotForwarded() {
            for (AuthenticationScheme scheme : List.of(
                AuthenticationScheme.ZOWE_JWT,
                AuthenticationScheme.SAF_IDT,
                AuthenticationScheme.HTTP_BASIC_PASSTICKET,
                AuthenticationScheme.ZOSMF,
                AuthenticationScheme.X509
            )) {
                assertFalse(McpAuthenticationPolicy.forwardsClientCredentials(scheme), scheme.toString());
            }
        }

        @Test
        void givenBypassOrMissingScheme_whenCheck_thenClientCredentialsWouldBeForwarded() {
            assertTrue(McpAuthenticationPolicy.forwardsClientCredentials(AuthenticationScheme.BYPASS));
            assertTrue(McpAuthenticationPolicy.forwardsClientCredentials(null));
        }

        @Test
        void givenSupportedSchemeAndAudience_whenRoutesAreBuilt_thenNothingIsWarned() {
            McpAuthenticationPolicy policyWithAudience =
                new McpAuthenticationPolicy(new YamlMessageService("/gateway-log-messages.yml"), "api-ml");

            List<ILoggingEvent> warnings = warnings(() ->
                policyWithAudience.warnOnRouteBuild(SERVICE_ID, AuthenticationScheme.ZOWE_JWT));

            assertTrue(warnings.isEmpty(), warnings.toString());
        }

    }

    @Nested
    class AudienceWarning {

        @Test
        void givenAudienceNotConfigured_whenMcpServiceIsRegistered_thenWarnOnceForGateway() {
            List<ILoggingEvent> warnings = warnings(() -> {
                policy.warnOnRouteBuild(SERVICE_ID, AuthenticationScheme.ZOWE_JWT);
                policy.warnOnRouteBuild("another-mcp-service", AuthenticationScheme.ZOWE_JWT);
            });

            assertEquals(1, warnings.size(), warnings.toString());
            String message = warnings.get(0).getFormattedMessage();
            assertTrue(message.contains("ZWEAG728W"), message);
            assertTrue(message.contains("'apiml.security.oidc.aud'"), message);
        }

        @Test
        void givenAudienceConfigured_whenMcpServiceIsRegistered_thenDoNotWarn() {
            McpAuthenticationPolicy policyWithAudience =
                new McpAuthenticationPolicy(new YamlMessageService("/gateway-log-messages.yml"), "api-ml");

            List<ILoggingEvent> warnings = warnings(() ->
                policyWithAudience.warnOnRouteBuild(SERVICE_ID, AuthenticationScheme.ZOWE_JWT));

            assertTrue(warnings.isEmpty(), warnings.toString());
        }

    }

    @Nested
    class InvalidPathWarning {

        private final McpAuthenticationPolicy policyWithAudience =
            new McpAuthenticationPolicy(new YamlMessageService("/gateway-log-messages.yml"), "api-ml");

        @Test
        void givenInvalidPath_whenWarnedRepeatedly_thenWarnOncePerServiceWithMessageKey() {
            Map<String, String> metadata = Map.of(McpServiceMetadata.MCP_PATH, "/other/mcp");

            List<ILoggingEvent> warnings = warnings(() -> {
                policyWithAudience.warnOnInvalidMcpPath(SERVICE_ID, metadata);
                policyWithAudience.warnOnInvalidMcpPath(SERVICE_ID, metadata);
            });

            assertEquals(1, warnings.size(), warnings.toString());
            String message = warnings.get(0).getFormattedMessage();
            assertTrue(message.contains("ZWEAG733W"), message);
            assertTrue(message.contains("'/" + "other/mcp'"), message);
            assertTrue(message.contains("'" + SERVICE_ID + "'"), message);
        }

        @Test
        void givenValidPath_whenChecked_thenDoNotWarn() {
            List<ILoggingEvent> warnings = warnings(() ->
                policyWithAudience.warnOnInvalidMcpPath(SERVICE_ID, Map.of(McpServiceMetadata.MCP_PATH, "/mcp-service/api/v1/mcp")));

            assertTrue(warnings.isEmpty(), warnings.toString());
        }

        @Test
        void givenMissingOrBlankPath_whenChecked_thenDoNotWarn() {
            List<ILoggingEvent> warnings = warnings(() -> {
                policyWithAudience.warnOnInvalidMcpPath(SERVICE_ID, Map.of(McpServiceMetadata.MCP_ENABLED, "true"));
                policyWithAudience.warnOnInvalidMcpPath(SERVICE_ID, Map.of(McpServiceMetadata.MCP_PATH, " "));
            });

            assertTrue(warnings.isEmpty(), warnings.toString());
        }

    }

    @Nested
    class UnsupportedSchemeWarning {

        private final McpAuthenticationPolicy policyWithAudience =
            new McpAuthenticationPolicy(new YamlMessageService("/gateway-log-messages.yml"), "api-ml");

        @Test
        void givenBypassService_whenRoutesAreBuiltRepeatedly_thenWarnOncePerService() {
            List<ILoggingEvent> warnings = warnings(() -> {
                policyWithAudience.warnOnRouteBuild(SERVICE_ID, AuthenticationScheme.BYPASS);
                policyWithAudience.warnOnRouteBuild(SERVICE_ID, AuthenticationScheme.BYPASS);
                policyWithAudience.warnOnRouteBuild(SERVICE_ID, AuthenticationScheme.BYPASS);
            });

            assertEquals(1, warnings.size(), warnings.toString());
            String message = warnings.get(0).getFormattedMessage();
            assertTrue(message.contains("ZWEAG726W"), message);
            assertTrue(message.contains("'" + SERVICE_ID + "'"), message);
            assertTrue(message.contains("'bypass'"), message);
        }

        @Test
        void givenTwoUnsupportedServices_whenRoutesAreBuilt_thenWarnOncePerService() {
            List<ILoggingEvent> warnings = warnings(() -> {
                policyWithAudience.warnOnRouteBuild(SERVICE_ID, AuthenticationScheme.BYPASS);
                policyWithAudience.warnOnRouteBuild("another-mcp-service", null);
                policyWithAudience.warnOnRouteBuild("another-mcp-service", null);
            });

            assertEquals(2, warnings.size(), warnings.toString());
            assertTrue(warnings.stream().anyMatch(event -> event.getFormattedMessage().contains("'none'")),
                warnings.toString());
        }

    }

}
