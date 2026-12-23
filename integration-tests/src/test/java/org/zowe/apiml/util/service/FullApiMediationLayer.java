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
import java.net.URISyntaxException;
import java.net.URL;
import java.nio.file.Path;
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
     * Merged zowe.yaml the thin start.sh launcher no longer translates from ZWE_configs_*
     * variables (#5168 design D1/D3); the apiml process reads it through
     * ZWE_CLI_PARAMETER_CONFIG.
     */
    private static final String CLI_CONFIG_VARIABLE = "ZWE_CLI_PARAMETER_CONFIG";
    private static final String MERGED_CONFIG_RESOURCE = "/zowe-yaml-merged-registration.yaml";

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
        Map<String, String> after = new HashMap<>();
        after.put("--spring.config.additional-location", "file:./config/local/discoverable-client.yml");
        after.put("-Dmanagement.endpoints.web.exposure.include", "*");

        discoverableClientService = new RunningService("discoverableclient", "discoverable-client/build/libs/discoverable-client.jar", before, after);
    }

    public void start() {
        try {
            var apimlEnv = new HashMap<>(env);
            apimlEnv.put(CLI_CONFIG_VARIABLE, mergedConfigPath());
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

    private static String mergedConfigPath() {
        URL resource = FullApiMediationLayer.class.getResource(MERGED_CONFIG_RESOURCE);
        if (resource == null) {
            throw new IllegalStateException("Missing merged zowe.yaml fixture " + MERGED_CONFIG_RESOURCE
                + " on the test classpath");
        }
        try {
            return Path.of(resource.toURI()).toString();
        } catch (URISyntaxException e) {
            throw new IllegalStateException("Cannot resolve the merged zowe.yaml fixture " + resource, e);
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
