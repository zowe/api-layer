/*
 * This program and the accompanying materials are made available under the terms of the
 * Eclipse Public License v2.0 which accompanies this distribution, and is available at
 * https://www.eclipse.org/legal/epl-v20.html
 *
 * SPDX-License-Identifier: EPL-2.0
 *
 * Copyright Contributors to the Zowe Project.
 */

package com.ibm.jzos;

import org.zowe.apiml.zosmock.Scenario;
import org.zowe.apiml.zosmock.ZosMock;

import java.io.OutputStream;
import java.io.PrintStream;
import java.io.PrintWriter;
import java.io.StringWriter;
import java.io.UnsupportedEncodingException;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Properties;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Test double of the JZOS class of the same name. System identity comes from the {@code system} section
 * of the scenario of the z/OS platform mock; calls that reach into the operating system do nothing.
 */
public final class ZUtil {

    private static final String PLATFORM_ENCODING = "IBM-1047";
    private static final String MOCK_VERSION = "zos-platform-mock";
    private static final Pattern SYMBOL = Pattern.compile("&([A-Za-z0-9_$#@]+)\\.?");

    private static int loggingLevel;

    private ZUtil() {
    }

    private static Scenario scenario() {
        return ZosMock.get().scenario();
    }

    public static String[] environ() {
        return System.getenv().entrySet().stream().map(e -> e.getKey() + "=" + e.getValue()).toArray(String[]::new);
    }

    public static String formatStackTrace(Throwable t) {
        StringWriter writer = new StringWriter();
        t.printStackTrace(new PrintWriter(writer));
        return writer.toString();
    }

    public static String getCodePageCurrentLocale() {
        return PLATFORM_ENCODING;
    }

    public static long getCpuTimeMicros() {
        return ProcessHandle.current().info().totalCpuDuration().map(d -> d.toNanos() / 1000L).orElse(0L);
    }

    public static String getCurrentJobId() {
        return scenario().system("jobid");
    }

    public static String getCurrentJobname() {
        return scenario().system("jobname");
    }

    public static String getCurrentProcStepname() {
        return scenario().system("procstepname");
    }

    public static String getCurrentStepname() {
        return scenario().system("stepname");
    }

    public static long getCurrentTimeMicros() {
        return System.currentTimeMillis() * 1000L;
    }

    public static String getCurrentTsoPrefix() {
        return scenario().system("tsoprefix");
    }

    public static String getCurrentUser() {
        return scenario().system("userid");
    }

    public static String getDefaultPlatformEncoding() {
        return PLATFORM_ENCODING;
    }

    public static String getEnv(String varName) {
        return System.getenv(varName);
    }

    public static Properties getEnvironment() {
        Properties properties = new Properties();
        properties.putAll(System.getenv());
        return properties;
    }

    public static String getJavaVersionInfo() {
        return System.getProperty("java.runtime.version");
    }

    public static String getJzosDllVersion() {
        return MOCK_VERSION;
    }

    public static String getJzosJarVersion() {
        return MOCK_VERSION;
    }

    public static int getLoggingLevel() {
        return loggingLevel;
    }

    public static int getPid() {
        return (int) ProcessHandle.current().pid();
    }

    public static int getPPid() {
        return ProcessHandle.current().parent().map(parent -> (int) parent.pid()).orElse(0);
    }

    public static byte[] getTodClock() {
        return new byte[8];
    }

    public static void getTodClock(byte[] buffer) {
        // the time-of-day clock is not emulated
    }

    public static byte[] getTodClockExtended() {
        return new byte[16];
    }

    public static void getTodClockExtended(byte[] buffer) {
        // the time-of-day clock is not emulated
    }

    public static void logDiagnostic(int level, String msg) {
        if (level <= loggingLevel) {
            System.err.println(msg); // NOSONAR
        }
    }

    public static PrintStream newEncodedPrintStream(OutputStream os, boolean autoFlush) {
        return new PrintStream(os, autoFlush);
    }

    public static PrintStream newEncodedPrintStream(OutputStream os, boolean autoFlush, String encoding) {
        try {
            return new PrintStream(os, autoFlush, encoding);
        } catch (UnsupportedEncodingException e) {
            throw new IllegalArgumentException(e);
        }
    }

    public static PrintStream newEncodedPrintStream(OutputStream os, boolean autoFlush, String encoding, boolean enable) {
        return enable ? newEncodedPrintStream(os, autoFlush, encoding) : newEncodedPrintStream(os, autoFlush);
    }

    public static void peekOSMemory(long address, byte[] bytes) {
        // storage of the operating system is not emulated
    }

    public static void peekOSMemory(long address, byte[] bytes, int offset, int len) {
        // storage of the operating system is not emulated
    }

    public static long peekOSMemory(long address, int len) {
        return 0;
    }

    public static void redirectStandardStreams() {
        // the standard streams stay as they are
    }

    public static boolean redirectStandardStreams(String requestedEncoding, boolean enableTranscoding) {
        return false;
    }

    public static void setDefaultPlatformEncoding(String encoding) {
        // the platform encoding cannot be changed
    }

    public static void setEnv(String varName, String varValue) {
        // the environment of the process cannot be changed
    }

    public static void setLoggingLevel(int level) {
        loggingLevel = level;
    }

    /**
     * Stores the SMF record in the audit log of the mock.
     */
    public static void smfRecord(int type, int subtype, byte[] rec) {
        Map<String, Object> smfRecord = new LinkedHashMap<>();
        smfRecord.put("type", "SMF");
        smfRecord.put("smfType", type);
        smfRecord.put("subtype", subtype);
        smfRecord.put("data", new String(rec, StandardCharsets.ISO_8859_1));
        ZosMock.get().audit().add(smfRecord);
    }

    /**
     * Replaces the system symbols the scenario defines. Unknown symbols stay in the text, as on z/OS.
     */
    public static String substituteSystemSymbols(String pattern) {
        Matcher matcher = SYMBOL.matcher(pattern);
        StringBuilder output = new StringBuilder();
        while (matcher.find()) {
            String value = scenario().symbol(matcher.group(1));
            matcher.appendReplacement(output, Matcher.quoteReplacement(value == null ? matcher.group() : value));
        }
        matcher.appendTail(output);
        return output.toString();
    }

    public static String substituteSystemSymbols(String pattern, boolean warn) {
        return substituteSystemSymbols(pattern);
    }

    public static void touch() {
        // nothing to initialize
    }

}
