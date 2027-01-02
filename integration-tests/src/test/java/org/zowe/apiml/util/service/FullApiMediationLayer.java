/*
 * This program and the accompanying materials are made available under the terms of the
 * Eclipse Public License v2.0 which accompanies this distribution, and is available at
 * https://www.eclipse.org/legal/epl-v20.html
 *
 * SPDX-License-Identifier: EPL-2.0
 *
 * Copyright Contributors to the Zowe Project.
 */

package org.zowe.apiml.util.service;

import lombok.Getter;
import lombok.extern.slf4j.Slf4j;
import org.apache.commons.lang3.StringUtils;
import org.zowe.apiml.startup.impl.ApiMediationLayerStartupChecker;
import org.zowe.apiml.util.config.ConfigReader;

import java.io.File;
import java.io.IOException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;


//TODO this class doesn't lend itself well to switching of configurations.
//attls is integrated in a kludgy way, and deserves a rewrite

@Slf4j
public class FullApiMediationLayer {

    /**
     * Off z/OS the z/OS classes (SAF, PassTickets) come from the z/OS platform mock. It is loaded the way
     * IRRRacf.jar is loaded on z/OS, through loader.path. The path is relative to the root of the repository,
     * the working directory of the started services.
     */
    private static final String ZOS_PLATFORM_MOCK_JAR = "zos-platform-mock/build/libs/zos-platform-mock.jar";

    private RunningService mockZosmfService;
    private RunningService discoverableClientService;
    private RunningService apimlService;

    private ProcessBuilder nodeJsBuilder;
    private Process nodeJsSampleApp;

    private boolean firstCheck = true;
    private final Map<String, String> env;

    @Getter
    private static final FullApiMediationLayer instance = new FullApiMediationLayer();

    private FullApiMediationLayer() {
        env = ConfigReader.environmentConfiguration().getInstanceEnv();

        prepareApiml();
        prepareMockServices();
        prepareDiscoverableClient();
        prepareNodeJsSampleApp();
    }

    private void prepareNodeJsSampleApp() {
        List<String> parameters = new ArrayList<>();

        // If NODE_HOME is defined in environment variable, use it, otherwise assume in PATH
        String path = Optional.ofNullable(System.getenv("NODE_HOME"))
                .map(javaHome -> javaHome + "/bin/")
                .orElse("");
        parameters.add(path + "node");
        parameters.add("src/index.js");

        ProcessBuilder builder1 = new ProcessBuilder(parameters);
        builder1.directory(new File("../onboarding-enabler-nodejs-sample-app/"));
        nodeJsBuilder = builder1.inheritIO();
    }

    public void prepareApiml() {
        apimlService = new RunningService("apiml", "apiml/build/libs", null, null);
    }

    private void prepareMockServices() {
        Map<String, String> before = new HashMap<>();
        Map<String, String> after = new HashMap<>();
        after.put("-Dmanagement.endpoints.web.exposure.include", "*");

        mockZosmfService = new RunningService("ibmzosmf", "mock-services/build/libs/mock-services.jar", before, after);
    }

    private void prepareDiscoverableClient() {
        Map<String, String> before = new HashMap<>();
        // the client validates the PassTickets it receives
        before.put("-Dloader.path", ZOS_PLATFORM_MOCK_JAR);
        Map<String, String> after = new HashMap<>();
        after.put("--spring.config.additional-location", "file:./config/local/discoverable-client.yml");
        after.put("-Dmanagement.endpoints.web.exposure.include", "*");

        discoverableClientService = new RunningService("discoverableclient", "discoverable-client/build/libs/discoverable-client.jar", before, after);
    }

    public void start() {
        try {
            var apimlEnv = new HashMap<>(env);
            apimlEnv.put("ZWE_configs_port", "10010");
            apimlEnv.put("ZWE_configs_internal_discovery_port", "10011");
            apimlEnv.putIfAbsent("ZWE_configs_jvm_Dloader_path", ZOS_PLATFORM_MOCK_JAR);
            apimlService.startWithScript("apiml-package/src/main/resources/bin", apimlEnv);
            System.setProperty("centralGateway.instances", "0");

            nodeJsSampleApp = nodeJsBuilder.start();

            discoverableClientService.start();
            mockZosmfService.start();
            log.info("Services started");
        } catch (IOException ex) {
            log.error("error while starting services: {}", ex.getMessage(), ex.getCause());
        }
    }

    @SuppressWarnings("unused")
    // This method would need to handle situations where there are too many environment variables
    private String formatEnv() {
        StringBuilder out = new StringBuilder();
        for (Map.Entry<String, String> entry : env.entrySet()) {
            out.append(entry.getKey())
                .append("=")
                .append("\"").append(entry.getValue()).append("\"")
                .append(" ");
        }
        return out.toString();
    }

    public void stop() {
        try {
            mockZosmfService.stop();
            discoverableClientService.stop();

            if (startServices()) {
                nodeJsSampleApp.destroy();
            }

            apimlService.stop();
        } catch (Exception e) {
            e.printStackTrace();
        }
    }

    public static boolean startServices() {
        String startServices = System.getProperty("environment.startServices");
        return StringUtils.isNotEmpty(startServices) && Boolean.parseBoolean(startServices);
    }

    public void waitUntilReady() {
        if (firstCheck) {
            new ApiMediationLayerStartupChecker().waitUntilReady();

            firstCheck = false;
        }
    }
}
