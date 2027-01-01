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

import org.yaml.snakeyaml.LoaderOptions;
import org.yaml.snakeyaml.Yaml;
import org.yaml.snakeyaml.constructor.SafeConstructor;

import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;
import java.util.function.LongSupplier;

/**
 * Entry point of the z/OS platform mock. The classes in the {@code com.ibm} packages of this library have
 * the names and signatures of the z/OS Java classes API ML calls and delegate here.
 * <p>
 * The scenario is read from the file named by the system property {@value #SCENARIO_PROPERTY} or the
 * environment variable {@value #SCENARIO_ENV}; without them the bundled default scenario is used. A
 * scenario file is read again when it changes, which also resets the run-time state (changed passwords,
 * revoked users, evaluated PassTickets, audit records).
 * <p>
 * This library is a test double. It must never be on the class path of a production system.
 */
public final class ZosMock {

    public static final String SCENARIO_PROPERTY = "zos.mock.scenario";
    public static final String SCENARIO_ENV = "ZOS_MOCK_SCENARIO";
    static final String DEFAULT_SCENARIO = "zos-mock-default.yml";

    private static ZosMock instance;
    private static LongSupplier clockSeconds = () -> System.currentTimeMillis() / 1000L;

    private final Path file;
    private final long lastModified;
    private final Scenario scenario;
    private final SecurityDatabase security;
    private final PassTicketEngine passTickets;
    private final AuditLog audit;

    private ZosMock(Path file) {
        refuseOnRealSystem();
        this.file = file;
        try {
            this.lastModified = file == null ? 0 : Files.getLastModifiedTime(file).toMillis();
            try (InputStream input = file == null
                ? ZosMock.class.getClassLoader().getResourceAsStream(DEFAULT_SCENARIO)
                : Files.newInputStream(file)) {
                String source = file == null ? "classpath:" + DEFAULT_SCENARIO : file.toAbsolutePath().toString();
                Map<String, Object> data = new Yaml(new SafeConstructor(new LoaderOptions())).load(input);
                this.scenario = new Scenario(source, data);
            }
        } catch (IOException e) {
            throw new UncheckedIOException("Cannot read the z/OS mock scenario " + file, e);
        }
        this.security = new SecurityDatabase(scenario);
        this.passTickets = new PassTicketEngine(scenario, () -> clockSeconds.getAsLong());
        this.audit = new AuditLog(scenario);
        System.err.println("WARNING: z/OS platform mock is active, scenario " + scenario.source() // NOSONAR
            + ". SAF, PassTicket and system calls are answered by a test double.");
    }

    private static void refuseOnRealSystem() {
        if ("s390x".equals(System.getProperty("os.arch")) && "z/OS".equals(System.getProperty("os.name"))) {
            throw new IllegalStateException("The z/OS platform mock must not be used on z/OS");
        }
    }

    private static Path configuredFile() {
        String location = System.getProperty(SCENARIO_PROPERTY);
        if (location == null || location.isBlank()) {
            location = System.getenv(SCENARIO_ENV);
        }
        return location == null || location.isBlank() ? null : Path.of(location);
    }

    private boolean isCurrent(Path configured) {
        if (configured == null) {
            return file == null;
        }
        try {
            return configured.equals(file) && Files.getLastModifiedTime(configured).toMillis() == lastModified;
        } catch (IOException e) {
            throw new UncheckedIOException("Cannot read the z/OS mock scenario " + configured, e);
        }
    }

    /**
     * @return the mock for the configured scenario
     */
    public static synchronized ZosMock get() {
        Path configured = configuredFile();
        if (instance == null || !instance.isCurrent(configured)) {
            instance = new ZosMock(configured);
        }
        return instance;
    }

    /**
     * Drops the loaded scenario together with its run-time state and restores the system clock.
     */
    public static synchronized void reset() {
        instance = null;
        clockSeconds = () -> System.currentTimeMillis() / 1000L;
    }

    /**
     * Replaces the clock PassTickets are derived from. Intended for tests.
     */
    public static synchronized void setClock(LongSupplier seconds) {
        clockSeconds = seconds;
    }

    public Scenario scenario() {
        return scenario;
    }

    public SecurityDatabase security() {
        return security;
    }

    public PassTicketEngine passTickets() {
        return passTickets;
    }

    public AuditLog audit() {
        return audit;
    }

}
