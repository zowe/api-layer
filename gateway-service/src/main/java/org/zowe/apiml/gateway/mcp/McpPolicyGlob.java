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

/**
 * Case-insensitive glob matching of the embedded policy engine (decision G5 of #5108):
 * {@code *} matches any sequence of characters (including none), {@code ?} matches exactly one
 * character and every other character is literal. There is no regular expression and no
 * backtracking blow-up beyond the square of the compared length: compared values and patterns
 * are capped at {@value #MAX_COMPARE_LENGTH} characters.
 */
public final class McpPolicyGlob {

    /**
     * Largest number of characters of a compared value or pattern.
     */
    public static final int MAX_COMPARE_LENGTH = 1024;

    private McpPolicyGlob() {
        throw new IllegalStateException("Utility class");
    }

    /**
     * Matches a value against a glob ignoring case. The first
     * {@value #MAX_COMPARE_LENGTH} characters of the pattern and of the value are compared.
     *
     * @param pattern glob with {@code *} and {@code ?} wildcards, {@code null} treated as empty
     * @param value   value to match, {@code null} treated as empty
     * @return {@code true} when the whole value matches the glob
     */
    public static boolean matches(String pattern, String value) {
        String glob = limit(pattern);
        String text = limit(value);
        int p = 0;
        int t = 0;
        int star = -1;
        int starText = 0;
        while (t < text.length()) {
            if ((p < glob.length()) && ((glob.charAt(p) == '?') || same(glob.charAt(p), text.charAt(t)))) {
                p++;
                t++;
            } else if ((p < glob.length()) && (glob.charAt(p) == '*')) {
                star = p++;
                starText = t;
            } else if (star >= 0) {
                p = star + 1;
                t = ++starText;
            } else {
                return false;
            }
        }
        while ((p < glob.length()) && (glob.charAt(p) == '*')) {
            p++;
        }
        return p == glob.length();
    }

    /**
     * @param value value to cap, {@code null} treated as empty
     * @return the first {@value #MAX_COMPARE_LENGTH} characters of the value
     */
    public static String limit(String value) {
        if (value == null) {
            return "";
        }
        return (value.length() <= MAX_COMPARE_LENGTH) ? value : value.substring(0, MAX_COMPARE_LENGTH);
    }

    private static boolean same(char pattern, char value) {
        return (pattern == value) || (Character.toLowerCase(pattern) == Character.toLowerCase(value));
    }

}
