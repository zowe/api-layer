/*
 * This program and the accompanying materials are made available under the terms of the
 * Eclipse Public License v2.0 which accompanies this distribution, and is available at
 * https://www.eclipse.org/legal/epl-v20.html
 *
 * SPDX-License-Identifier: EPL-2.0
 *
 * Copyright Contributors to the Zowe Project.
 */

package org.zowe.apiml.zosmock;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Immutable description of the mocked z/OS system: system identity, users, SAF profiles, PassTicket
 * applications and audit settings. It is read from a YAML document, see {@code zos-mock-default.yml}.
 */
public final class Scenario {

    /** External security manager. Some return codes differ between them. */
    public enum Esm { RACF, TSS, ACF2 }

    /** State of a user ID in the security database. */
    public enum UserState { ACTIVE, REVOKED, EXPIRED }

    /** Access a user holds to a profile. {@code FAILURE} makes the check end with a security product error. */
    public enum Access {
        NONE(0), READ(1), UPDATE(2), CONTROL(3), ALTER(4), FAILURE(-1);

        private final int level;

        Access(int level) {
            this.level = level;
        }

        public int level() {
            return level;
        }
    }

    /**
     * @param password initial password or password phrase
     * @param state    initial state
     */
    public record User(String password, UserState state) { }

    /**
     * @param key              secret the PassTickets of the application are derived from
     * @param replayProtection when true a PassTicket can be evaluated only once
     */
    public record PassTicketApplication(String key, boolean replayProtection) { }

    /**
     * @param saf    SAF return code
     * @param racf   RACF return code
     * @param reason RACF reason code
     */
    public record ReturnCodes(int saf, int racf, int reason) { }

    private static final String DEFAULT_JOBNAME = "ZWE1AG";

    private final String source;
    private final Esm esm;
    private final Map<String, String> system;
    private final int revokeAfter;
    private final boolean mixedCasePasswords;
    private final Map<String, User> users;
    private final Map<String, Map<String, Map<String, Access>>> profiles;
    private final Map<String, PassTicketApplication> passTickets;
    private final String auditFile;
    private final ReturnCodes auditFailure;

    @SuppressWarnings("unchecked")
    Scenario(String source, Map<String, Object> data) {
        this.source = source;
        Map<String, Object> root = data == null ? Map.of() : data;

        Map<String, Object> systemData = map(root.get("system"), "system");
        this.esm = Esm.valueOf(upper(string(systemData.getOrDefault("esm", "RACF"))));
        this.revokeAfter = integer(systemData.getOrDefault("passwordRevokeAfter", 0), "system.passwordRevokeAfter");
        this.mixedCasePasswords = Boolean.parseBoolean(string(systemData.getOrDefault("mixedCasePasswords", false)));
        Map<String, String> sys = new LinkedHashMap<>();
        sys.put("sysname", "MOCK1");
        sys.put("sysclone", "M1");
        sys.put("sysplex", "MOCKPLEX");
        sys.put("smfid", "MCK1");
        sys.put("jobname", DEFAULT_JOBNAME);
        sys.put("jobid", "STC00001");
        sys.put("userid", "ZWESVUSR");
        sys.put("oslevel", "030100");
        systemData.forEach((key, value) -> {
            if (value != null && !(value instanceof Map)) {
                sys.put(key, string(value));
            }
        });
        Map<String, String> symbols = new LinkedHashMap<>();
        map(systemData.get("symbols"), "system.symbols").forEach((key, value) -> symbols.put(upper(key), string(value)));
        symbols.forEach((key, value) -> sys.put("symbol." + key, value));
        this.system = Collections.unmodifiableMap(sys);

        Map<String, User> userMap = new LinkedHashMap<>();
        map(root.get("users"), "users").forEach((id, value) -> userMap.put(upper(id), user(id, value)));
        this.users = Collections.unmodifiableMap(userMap);

        Map<String, Map<String, Map<String, Access>>> profileMap = new LinkedHashMap<>();
        map(root.get("safAccess"), "safAccess").forEach((clazz, resources) -> {
            Map<String, Map<String, Access>> classProfiles = profileMap.computeIfAbsent(upper(clazz), x -> new LinkedHashMap<>());
            map(resources, "safAccess." + clazz).forEach((resource, levels) -> {
                Map<String, Access> permits = classProfiles.computeIfAbsent(upper(resource), x -> new LinkedHashMap<>());
                map(levels, "safAccess." + clazz + "." + resource).forEach((level, userIds) -> {
                    Access access = Access.valueOf(upper(level));
                    for (Object userId : list(userIds)) {
                        permits.merge(upper(string(userId)), access, Scenario::stronger);
                    }
                });
            });
        });
        this.profiles = Collections.unmodifiableMap(profileMap);

        Map<String, PassTicketApplication> applications = new LinkedHashMap<>();
        map(root.get("passTickets"), "passTickets").forEach((applId, value) -> {
            Map<String, Object> application = map(value, "passTickets." + applId);
            applications.put(upper(applId), new PassTicketApplication(
                string(application.getOrDefault("key", "mock-key-" + upper(applId))),
                Boolean.parseBoolean(string(application.getOrDefault("replayProtection", true)))
            ));
        });
        this.passTickets = Collections.unmodifiableMap(applications);

        Map<String, Object> audit = map(root.get("audit"), "audit");
        this.auditFile = audit.get("file") == null ? null : string(audit.get("file"));
        Object failWith = audit.get("failWith");
        if (failWith == null) {
            this.auditFailure = null;
        } else {
            Map<String, Object> codes = map(failWith, "audit.failWith");
            this.auditFailure = new ReturnCodes(
                integer(codes.getOrDefault("saf", 8), "audit.failWith.saf"),
                integer(codes.getOrDefault("racf", 8), "audit.failWith.racf"),
                integer(codes.getOrDefault("reason", 0), "audit.failWith.reason")
            );
        }
    }

    private static Access stronger(Access current, Access added) {
        if (current == Access.FAILURE || added == Access.FAILURE) {
            return Access.FAILURE;
        }
        return current.level() >= added.level() ? current : added;
    }

    private static User user(String id, Object value) {
        if (value instanceof Map) {
            Map<String, Object> definition = map(value, "users." + id);
            Object password = definition.get("password");
            return new User(
                password == null ? null : string(password),
                UserState.valueOf(upper(string(definition.getOrDefault("state", "ACTIVE"))))
            );
        }
        return new User(value == null ? null : string(value), UserState.ACTIVE);
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> map(Object value, String path) {
        if (value == null) {
            return Map.of();
        }
        if (value instanceof Map) {
            Map<String, Object> output = new LinkedHashMap<>();
            ((Map<Object, Object>) value).forEach((key, item) -> output.put(string(key), item));
            return output;
        }
        throw new IllegalArgumentException("z/OS mock scenario: '" + path + "' must be a map");
    }

    private static Collection<?> list(Object value) {
        if (value == null) {
            return List.of();
        }
        if (value instanceof Collection) {
            return (Collection<?>) value;
        }
        List<Object> single = new ArrayList<>();
        single.add(value);
        return single;
    }

    private static int integer(Object value, String path) {
        try {
            return Integer.parseInt(string(value).trim());
        } catch (NumberFormatException e) {
            throw new IllegalArgumentException("z/OS mock scenario: '" + path + "' must be a number", e);
        }
    }

    private static String string(Object value) {
        return String.valueOf(value);
    }

    static String upper(String value) {
        return value == null ? null : value.trim().toUpperCase(Locale.ROOT);
    }

    public String source() {
        return source;
    }

    public Esm esm() {
        return esm;
    }

    /**
     * @param name name of the system value, for example {@code sysname} or {@code jobname}
     * @return the value, or {@code null} when it is not defined
     */
    public String system(String name) {
        return system.get(name);
    }

    /**
     * @param symbol name of the system symbol without the leading ampersand and the trailing period
     * @return the value, or {@code null} when the symbol is not defined
     */
    public String symbol(String symbol) {
        String name = upper(symbol);
        if (name == null) {
            return null;
        }
        String custom = system.get("symbol." + name);
        if (custom != null) {
            return custom;
        }
        return switch (name) {
            case "SYSNAME" -> system.get("sysname");
            case "SYSCLONE" -> system.get("sysclone");
            case "SYSPLEX" -> system.get("sysplex");
            case "SMFID" -> system.get("smfid");
            case "OSLEVEL" -> system.get("oslevel");
            default -> null;
        };
    }

    public int revokeAfter() {
        return revokeAfter;
    }

    public boolean mixedCasePasswords() {
        return mixedCasePasswords;
    }

    public Map<String, User> users() {
        return users;
    }

    /**
     * @param resourceClass name of the class
     * @return profiles of the class with their permits, or {@code null} when the class has no profile
     */
    public Map<String, Map<String, Access>> profiles(String resourceClass) {
        return profiles.get(upper(resourceClass));
    }

    public PassTicketApplication passTicketApplication(String applId) {
        return passTickets.get(upper(applId));
    }

    public String auditFile() {
        return auditFile;
    }

    public ReturnCodes auditFailure() {
        return auditFailure;
    }

}
