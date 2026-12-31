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

import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Proxy;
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
        return maskMessage(super.doLayout(singleLineMessage(event)));
    }

    /**
     * Keeps the message of the event on one line so a value supplied by a client cannot start a new log entry
     * (CWE-117): every line break and control character in it becomes a space. Only the message is rewritten, so
     * the line breaks of a stack trace the pattern appends stay and the frames remain readable and splittable.
     *
     * @param event the event to log
     * @return a view of the event whose message has no line breaks
     */
    protected ILoggingEvent singleLineMessage(ILoggingEvent event) {
        String message = event.getMessage();
        String formatted = event.getFormattedMessage();
        if (!hasControlCharacter(message) && !hasControlCharacter(formatted)) {
            return event;
        }
        return (ILoggingEvent) Proxy.newProxyInstance(ILoggingEvent.class.getClassLoader(),
            new Class<?>[] {ILoggingEvent.class}, (proxy, method, args) -> {
                if (method.getParameterCount() == 0) {
                    if ("getFormattedMessage".equals(method.getName())) {
                        return formatted == null ? null : LogSanitizer.of(formatted);
                    }
                    if ("getMessage".equals(method.getName())) {
                        return message == null ? null : LogSanitizer.of(message);
                    }
                }
                try {
                    return method.invoke(event, args);
                } catch (InvocationTargetException e) {
                    throw e.getCause();
                }
            });
    }

    private static boolean hasControlCharacter(String value) {
        return value != null && !value.equals(LogSanitizer.of(value));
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
