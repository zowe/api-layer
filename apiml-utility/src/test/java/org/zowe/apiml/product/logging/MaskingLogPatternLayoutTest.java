/*
 * This program and the accompanying materials are made available under the terms of the
 * Eclipse Public License v2.0 which accompanies this distribution, and is available at
 * https://www.eclipse.org/legal/epl-v20.html
 *
 * SPDX-License-Identifier: EPL-2.0
 *
 * Copyright Contributors to the Zowe Project.
 */

package org.zowe.apiml.product.logging;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.LoggerContext;
import ch.qos.logback.classic.spi.LoggingEvent;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

public class MaskingLogPatternLayoutTest {
    @Nested
    class WhenBuildMask {
        private MaskingLogPatternLayout.MaskPatternBuilder underTest;

        @BeforeEach
        void setup() {
            underTest = new MaskingLogPatternLayout.MaskPatternBuilder();
        }

        @Test
        void givenMultiplePatterns_thenReturnMaskRegexForBoth() {
            String expectedRegex = "one(cap1)|two(cap2)post";
            underTest.add("one", "cap1").add("two", "cap2", "post");

            assertEquals(expectedRegex, underTest.build().pattern());
        }

        @Test
        void givenJsons_thenMaskRegexWithJsonFormat() {
            String expectedRegex = "\\\"key1\\\"\\s*:\\s*(\\\".*?\\\")|\\\"key2\\\"\\s*:\\s*(\\\".*?\\\")";
            underTest.addJsonValue("key1", "key2");

            assertEquals(expectedRegex, underTest.build().pattern());
        }
    }

    @Nested
    class WhenMaskMessage {
        private MaskingLogPatternLayout underTest;

        @BeforeEach
        void setup() {
            underTest = new MaskingLogPatternLayout();
        }

        @Test
        void givenNothingToMask_thenNoMask() {
            String message = "expected log";
            String actual = underTest.maskMessage(message);
            assertEquals(message, actual);
        }

        @Test
        void givenSensitiveData_thenMaskData() {
            String actual = underTest.maskMessage("\"password\":\"mypassword\"");
            assertEquals("\"password\":***", actual);
        }
    }

    @Nested
    class WhenKeepSingleLine {
        private MaskingLogPatternLayout underTest;

        @BeforeEach
        void setup() {
            underTest = new MaskingLogPatternLayout();
        }

        @Test
        void givenLineBreaksInside_thenTheyBecomeSpaces() {
            assertEquals("before after next end", underTest.keepSingleLine("before\nafter\r\nnext\rend"));
        }

        @Test
        void givenLineTerminatorAtTheEnd_thenItIsKept() {
            assertEquals("log entry\n", underTest.keepSingleLine("log entry\n"));
            assertEquals("log entry\r\n", underTest.keepSingleLine("log entry\r\n"));
        }

        @Test
        void givenLineBreaksAndATerminator_thenTheLineIsSingleAndTerminated() {
            assertEquals("user text forged line\n", underTest.keepSingleLine("user\ntext\r\nforged line\n"));
        }
    }

    @Nested
    class WhenLayoutAnEvent {
        private LoggerContext context;
        private MaskingLogPatternLayout underTest;

        @BeforeEach
        void setup() {
            context = new LoggerContext();
            underTest = new MaskingLogPatternLayout();
            underTest.setContext(context);
            underTest.setPattern("%msg%n");
            underTest.start();
        }

        @Test
        void givenAnEventWithLineBreaksInTheMessage_thenOneTerminatedLineIsWritten() {
            var event = new LoggingEvent(MaskingLogPatternLayoutTest.class.getName(), context.getLogger("test"),
                Level.WARN, "user\ntext\r\nforged line", null, null);

            assertEquals("user text forged line" + System.lineSeparator(), underTest.doLayout(event));
        }

        @Test
        void givenAnEventWithAThrowable_thenTheStackTraceIsOneTerminatedLine() {
            var event = new LoggingEvent(MaskingLogPatternLayoutTest.class.getName(), context.getLogger("test"),
                Level.ERROR, "failure", new IllegalStateException("boom"), null);

            String layout = underTest.doLayout(event);

            assertTrue(layout.contains("java.lang.IllegalStateException"), layout);
            assertTrue(layout.endsWith(System.lineSeparator()), layout);
            assertEquals(1, layout.lines().count(), layout);
            assertEquals(layout.length() - System.lineSeparator().length(),
                layout.indexOf(System.lineSeparator()), layout);
        }
    }
}
