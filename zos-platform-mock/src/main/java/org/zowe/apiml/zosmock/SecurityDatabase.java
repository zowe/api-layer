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

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * In-memory security database of the mocked system. It answers the questions the z/OS UNIX services
 * {@code __passwd} and {@code __check_resource_auth_np} answer on a real system and keeps the state that
 * changes at run time: changed passwords, failed attempts and revoked users.
 */
public final class SecurityDatabase {

    private static final int MAX_USERID_LENGTH = 8;
    private static final int MAX_PASSWORD_LENGTH = 8;
    private static final int MAX_PASSPHRASE_LENGTH = 100;

    private static final class UserEntry {
        private String password;
        private Scenario.UserState state;
        private int failedAttempts;

        private UserEntry(Scenario.User user) {
            this.password = user.password();
            this.state = user.state();
        }
    }

    private final Scenario scenario;
    private final Map<String, UserEntry> users = new ConcurrentHashMap<>();

    SecurityDatabase(Scenario scenario) {
        this.scenario = scenario;
        scenario.users().forEach((id, user) -> users.put(id, new UserEntry(user)));
    }

    /**
     * Verifies the password of a user.
     *
     * @return {@code null} on success, otherwise the failure
     */
    public Outcome authenticate(String userId, String password) {
        if (isBlank(userId) || isBlank(password) || userId.trim().length() > MAX_USERID_LENGTH) {
            return Outcome.of(Errno.EINVAL);
        }
        UserEntry user = users.get(Scenario.upper(userId));
        if (user == null) {
            return Outcome.of(Errno.ESRCH);
        }
        synchronized (user) {
            Outcome failure = verifyPassword(user, password);
            if (failure != null) {
                return failure;
            }
            if (user.state == Scenario.UserState.EXPIRED) {
                return Outcome.of(Errno.EMVSEXPIRE);
            }
            return null;
        }
    }

    /**
     * Changes the password of a user. An expired password can be changed.
     *
     * @return {@code null} on success, otherwise the failure
     */
    public Outcome changePassword(String userId, String password, String newPassword) {
        if (isBlank(userId) || isBlank(password) || isBlank(newPassword) || userId.trim().length() > MAX_USERID_LENGTH) {
            return Outcome.of(Errno.EINVAL);
        }
        UserEntry user = users.get(Scenario.upper(userId));
        if (user == null) {
            return Outcome.of(Errno.ESRCH);
        }
        synchronized (user) {
            Outcome failure = verifyPassword(user, password);
            if (failure != null) {
                return failure;
            }
            if (newPassword.length() > MAX_PASSPHRASE_LENGTH || matches(user.password, newPassword)) {
                return Outcome.of(Errno.EMVSPASSWORD);
            }
            user.password = newPassword;
            user.state = Scenario.UserState.ACTIVE;
            return null;
        }
    }

    private Outcome verifyPassword(UserEntry user, String password) {
        if (user.state == Scenario.UserState.REVOKED) {
            return Outcome.of(Errno.EMVSSAFEXTRERR);
        }
        if (user.password == null || !matches(user.password, password)) {
            user.failedAttempts++;
            if (scenario.revokeAfter() > 0 && user.failedAttempts >= scenario.revokeAfter()) {
                user.state = Scenario.UserState.REVOKED;
            }
            return Outcome.of(Errno.EACCES);
        }
        user.failedAttempts = 0;
        return null;
    }

    /**
     * Passwords (up to eight characters) are folded to upper case unless mixed-case passwords are enabled.
     * Password phrases are always case-sensitive.
     */
    private boolean matches(String expected, String provided) {
        boolean passPhrase = expected.length() > MAX_PASSWORD_LENGTH || provided.length() > MAX_PASSWORD_LENGTH;
        if (passPhrase || scenario.mixedCasePasswords()) {
            return expected.equals(provided);
        }
        return expected.equalsIgnoreCase(provided);
    }

    /**
     * Checks the access of a user to a resource profile.
     *
     * @param accessLevel 1 = READ, 2 = UPDATE, 3 = CONTROL, 4 = ALTER
     * @return {@code null} when the user has the access, otherwise the failure
     */
    public Outcome checkPermission(String userId, String resourceClass, String resourceName, int accessLevel) {
        if (isBlank(userId) || isBlank(resourceClass) || isBlank(resourceName)
            || accessLevel < Scenario.Access.READ.level() || accessLevel > Scenario.Access.ALTER.level()) {
            return Outcome.of(Errno.EINVAL);
        }
        String user = Scenario.upper(userId);
        if (!users.containsKey(user)) {
            // RACF reports an undefined user, Top Secret reports an undefined resource
            int reason = scenario.esm() == Scenario.Esm.TSS ? Errno.JR_SAF_RESOURCE_UNDEFINED : Errno.JR_SAF_NO_USER;
            return Outcome.of(Errno.ESRCH, reason);
        }
        Map<String, Map<String, Scenario.Access>> classProfiles = scenario.profiles(resourceClass);
        Map<String, Scenario.Access> permits = classProfiles == null ? null : classProfiles.get(Scenario.upper(resourceName));
        if (permits == null) {
            return Outcome.of(Errno.ESRCH, Errno.JR_SAF_RESOURCE_UNDEFINED);
        }
        Scenario.Access access = permits.getOrDefault(user, Scenario.Access.NONE);
        if (access == Scenario.Access.FAILURE) {
            return Outcome.of(Errno.EMVSSAF2ERR, Errno.JR_SAF_INTERNAL);
        }
        if (access.level() < accessLevel) {
            return Outcome.of(Errno.EPERM, Errno.JR_NO_RESOURCE_ACCESS);
        }
        return null;
    }

    /**
     * @return current state of the user, or {@code null} when the user is not defined
     */
    public Scenario.UserState state(String userId) {
        UserEntry user = users.get(Scenario.upper(userId));
        return user == null ? null : user.state;
    }

    private static boolean isBlank(String value) {
        return value == null || value.isBlank();
    }

}
