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

import org.zowe.apiml.zosmock.AuditLog;
import org.zowe.apiml.zosmock.Scenario;
import org.zowe.apiml.zosmock.ZosMock;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Test double of the JZOS class of the same name. {@link #issue()} stores the record in the audit log of
 * the z/OS platform mock instead of writing an SMF record.
 */
public class Rauditx {

    private static final String SUCCESSES = "logSuccesses";
    private static final String FAILURES = "logFailures";
    private static final String ALWAYS = "ALWAYS";
    private static final String NEVER = "NEVER";

    private final Map<String, Object> fields = new LinkedHashMap<>();
    private final List<String> messageSegments = new ArrayList<>();
    private final List<Map<String, Object>> relocateSections = new ArrayList<>();

    public void setAttributes(long attributeBits) {
        fields.put("attributes", attributeBits);
    }

    public void setEventSuccess() {
        fields.put("result", "SUCCESS");
    }

    public void setEventFailure() {
        fields.put("result", "FAILURE");
    }

    public void setAuthorizationEvent() {
        fields.put("type", "AUTHORIZATION");
    }

    public void setAuthenticationEvent() {
        fields.put("type", "AUTHENTICATION");
    }

    public void setAlwaysLogSuccesses() {
        fields.put(SUCCESSES, ALWAYS);
    }

    public void setNeverLogSuccesses() {
        fields.put(SUCCESSES, NEVER);
    }

    public void setAlwaysLogFailures() {
        fields.put(FAILURES, ALWAYS);
    }

    public void setNeverLogFailures() {
        fields.put(FAILURES, NEVER);
    }

    public void setCheckWarningMode() {
        fields.put("checkWarningMode", true);
    }

    public void setRacfClass(String racfClass) {
        fields.put("class", racfClass);
    }

    public void setComponent(String component) {
        fields.put("component", component);
    }

    public void setEvent(int event) {
        fields.put("event", event);
    }

    public void setFmid(String fmid) {
        fields.put("fmid", fmid);
    }

    public void setIgnoreSuccessWithNoAuditLogRecord(boolean ignoreSuccessWithNoAuditLogRecord) {
        fields.put("ignoreSuccessWithNoAuditLogRecord", ignoreSuccessWithNoAuditLogRecord);
    }

    public void setLinkValue(byte[] bytes) {
        fields.put("linkValue", new String(bytes, StandardCharsets.ISO_8859_1));
    }

    public void setLinkValue(String string) {
        fields.put("linkValue", string);
    }

    public void setLogString(String logString) {
        fields.put("logString", logString);
    }

    public void setQualifier(int qualifier) {
        fields.put("qualifier", qualifier);
    }

    public void setResource(String resource) {
        fields.put("resource", resource);
    }

    public void setSubtype(int subtype) {
        fields.put("subtype", subtype);
    }

    public void addMessageSegment(String message) {
        messageSegments.add(message);
    }

    public void addRelocateSection(int type, byte[] data) {
        addRelocateSection(type, new String(data, StandardCharsets.ISO_8859_1));
    }

    public void addRelocateSection(int type, String string) {
        Map<String, Object> section = new LinkedHashMap<>();
        section.put("type", type);
        section.put("data", string);
        relocateSections.add(section);
    }

    public void issue() throws RauditxException {
        AuditLog audit = ZosMock.get().audit();
        Scenario.ReturnCodes failure = audit.failure();
        if (failure != null) {
            throw new RauditxException(failure.saf(), failure.racf(), failure.reason());
        }
        Map<String, Object> auditRecord = new LinkedHashMap<>(fields);
        auditRecord.put("messageSegments", List.copyOf(messageSegments));
        auditRecord.put("relocateSections", List.copyOf(relocateSections));
        audit.add(auditRecord);
    }

}
