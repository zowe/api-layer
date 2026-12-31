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

import java.util.regex.Pattern;

/**
 * Neutralises values that a client or an external system supplied before they are written to a log line.
 * <p>
 * A line break or any other control character in such a value starts a new log entry or edits the terminal
 * output (CWE-117). Every such character is replaced by a single space, so the value stays readable and on one
 * line. {@link MaskingLogPatternLayout} applies the same rule to the whole formatted event; call this at the
 * call site where a value is known to be client-controlled, so the sanitising does not depend on the layout.
 */
public final class LogSanitizer {

    private static final Pattern LINE_BREAKS_AND_CONTROL_CHARACTERS = Pattern.compile("\\r\\n|[\\p{Cc}\\u2028\\u2029]");

    private LogSanitizer() {
    }

    /**
     * @param value a value that may come from a client, null is rendered as the text {@code null}
     * @return the value without line breaks or control characters
     */
    public static String of(String value) {
        if (value == null) {
            return "null";
        }
        return LINE_BREAKS_AND_CONTROL_CHARACTERS.matcher(value).replaceAll(" ");
    }

}
