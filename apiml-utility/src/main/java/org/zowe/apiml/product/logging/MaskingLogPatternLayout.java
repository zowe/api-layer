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

import ch.qos.logback.classic.PatternLayout;
import ch.qos.logback.classic.spi.ILoggingEvent;

import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.IntStream;

public class MaskingLogPatternLayout extends PatternLayout {
    private static final String MASK_VALUE = "***";
    private static final Pattern maskPatterns = new MaskPatternBuilder()
        .addJsonValue("password")
        .addJsonValue("newPassword")
        .build();

    @Override
    public String doLayout(ILoggingEvent event) {
        return keepSingleLine(maskMessage(super.doLayout(event)));
    }

    /**
     * Keeps the formatted event on one line so a value supplied by a client cannot start a new log entry
     * (CWE-117). The line terminator the pattern ends the event with is kept; every other line break and control
     * character becomes a space.
     *
     * @param message the formatted and masked event
     * @return the event without line breaks inside the line
     */
    protected String keepSingleLine(String message) {
        if (message.endsWith("\r\n")) {
            return LogSanitizer.of(message.substring(0, message.length() - 2)) + "\r\n";
        }
        if (message.endsWith("\n") || message.endsWith("\r")) {
            return LogSanitizer.of(message.substring(0, message.length() - 1)) + message.charAt(message.length() - 1);
        }
        return LogSanitizer.of(message);
    }

    protected String maskMessage(String message) {
        StringBuilder sb = new StringBuilder(message);
        Matcher matcher = maskPatterns.matcher(sb);
        while (matcher.find()) {
            IntStream.rangeClosed(1, matcher.groupCount()).forEach(group -> {
                if (matcher.group(group) != null) {
                    sb.replace(matcher.start(group), matcher.end(group), MASK_VALUE);
                }
            });
        }
        return sb.toString();
    }

    public static class MaskPatternBuilder {
        private final List<String> maskPatterns = new ArrayList<>();

        public MaskPatternBuilder add(String prefix, String capture) {
            return add(prefix, capture, "");
        }

        public MaskPatternBuilder add(String prefix, String capture, String postfix) {
            maskPatterns.add(prefix + "(" + capture + ")" + postfix);
            return this;
        }

        public MaskPatternBuilder addJsonValue(String jsonKey, String... keys) {
            // pattern to get \"KEY\":\"VALUE\" with optional white space separating them
            add("\\\"" + jsonKey + "\\\"\\s*:\\s*", "\\\".*?\\\"");
            for (String k : keys) {
                add("\\\"" + k + "\\\"\\s*:\\s*", "\\\".*?\\\"");
            }
            return this;
        }

        public Pattern build() {
            return Pattern.compile(String.join("|", maskPatterns), Pattern.MULTILINE);
        }
    }
}
