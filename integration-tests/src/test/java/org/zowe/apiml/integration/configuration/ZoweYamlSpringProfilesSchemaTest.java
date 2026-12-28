/*
 * This program and the accompanying materials are made available under the terms of the
 * Eclipse Public License v2.0 which accompanies this distribution, and is available at
 * https://www.eclipse.org/legal/epl-v20.html
 *
 * SPDX-License-Identifier: EPL-2.0
 *
 * Copyright Contributors to the Zowe Project.
 */

package org.zowe.apiml.integration.configuration;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.fasterxml.jackson.dataformat.yaml.YAMLFactory;
import com.networknt.schema.JsonSchema;
import com.networknt.schema.JsonSchemaFactory;
import com.networknt.schema.SchemaLocation;
import com.networknt.schema.SpecVersion;
import com.networknt.schema.ValidationMessage;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * zowe.yaml validation of {@code components.<component>.spring.profiles.active} (#5136).
 * <p>
 * Every API ML package declares its zowe.yaml schemas in {@code manifest.yaml} under {@code schemas.configs}
 * ({@code zowe-schema.json} plus the component config schema). The test loads exactly those files, builds a zowe.yaml
 * document that sets {@code spring.profiles.active} for the component, and validates it with a JSON Schema
 * draft 2019-09 validator - the same composition the Zowe launcher validates at startup.
 * <p>
 * The platform schema {@code https://zowe.org/schemas/v2/server-base} is owned by zowe-install-packaging and is not
 * part of this repository, so it is replaced with a permissive stub. The test therefore checks only what the API ML
 * component schemas contribute.
 * <p>
 * The test needs no running services. It reads the schema files from the repository checkout.
 */
class ZoweYamlSpringProfilesSchemaTest {

    private static final String SERVER_BASE_ID = "https://zowe.org/schemas/v2/server-base";
    private static final String SERVER_BASE_STUB = """
        {
            "$schema": "https://json-schema.org/draft/2019-09/schema",
            "$id": "https://zowe.org/schemas/v2/server-base",
            "type": "object",
            "$defs": {
                "component": {
                    "$anchor": "zoweComponent",
                    "type": "object"
                }
            }
        }
        """;

    /**
     * Components whose config schema restricts {@code spring.profiles.active}. Listed explicitly so that a failure in
     * discovering the schemas cannot turn the parameterized tests into a vacuous pass.
     */
    private static final Set<String> EXPECTED_COMPONENTS = Set.of(
        "apiml", "gateway", "discovery", "api-catalog", "caching-service", "zaas"
    );

    private static final ObjectMapper JSON = new ObjectMapper();
    private static final ObjectMapper YAML = new ObjectMapper(new YAMLFactory());

    private static List<ComponentSchema> componentSchemas;

    private record ComponentSchema(String component, String manifest, JsonSchema zoweYamlSchema) {

        @Override
        public String toString() {
            return component;
        }

    }

    static synchronized List<ComponentSchema> componentSchemas() {
        if (componentSchemas == null) {
            componentSchemas = loadComponentSchemas();
        }
        return componentSchemas;
    }

    private static List<ComponentSchema> loadComponentSchemas() {
        Path root = repositoryRoot();
        List<ComponentSchema> result = new ArrayList<>();
        try (Stream<Path> packages = Files.list(root)) {
            for (Path manifest : packages
                .filter(dir -> dir.getFileName().toString().endsWith("-package"))
                .map(dir -> dir.resolve("src/main/resources/manifest.yaml"))
                .filter(Files::isRegularFile)
                .sorted()
                .toList()) {
                ComponentSchema componentSchema = loadComponentSchema(root, manifest);
                if (componentSchema != null) {
                    result.add(componentSchema);
                }
            }
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        return result;
    }

    /**
     * @return the component's zowe.yaml schema, or null when none of its config schemas declares
     * {@code spring.profiles.active}
     */
    private static ComponentSchema loadComponentSchema(Path root, Path manifest) throws IOException {
        // the build replaces {{build.*}} tokens in the manifest; unquoted tokens are not valid YAML before that
        String manifestContent = Files.readString(manifest).replaceAll("\\{\\{[^}]*}}", "token");
        JsonNode manifestNode = YAML.readTree(manifestContent);
        JsonNode configs = manifestNode.path("schemas").path("configs");
        if (!configs.isArray() || configs.isEmpty()) {
            return null;
        }

        Map<String, String> schemasById = new HashMap<>();
        schemasById.put(SERVER_BASE_ID, SERVER_BASE_STUB);
        String zoweYamlSchemaId = null;
        boolean declaresSpringProfiles = false;
        for (JsonNode config : configs) {
            Path schemaFile = manifest.getParent().resolve(config.asText());
            String content = Files.readString(schemaFile);
            JsonNode schemaNode = JSON.readTree(content);
            String id = schemaNode.path("$id").asText();
            schemasById.put(id, content);
            if (schemaNode.at("/properties/components").isMissingNode() && schemaNode.has("allOf")) {
                zoweYamlSchemaId = id;
            }
            if (!schemaNode.at("/properties/spring/properties/profiles/properties/active").isMissingNode()) {
                declaresSpringProfiles = true;
            }
        }
        if (!declaresSpringProfiles) {
            return null;
        }
        if (zoweYamlSchemaId == null) {
            throw new IllegalStateException("No zowe-schema.json (allOf + components) listed in " + root.relativize(manifest));
        }

        JsonSchemaFactory factory = JsonSchemaFactory.getInstance(SpecVersion.VersionFlag.V201909,
            builder -> builder.schemaLoaders(loaders -> loaders.schemas(schemasById)));
        JsonSchema schema = factory.getSchema(SchemaLocation.of(zoweYamlSchemaId));
        return new ComponentSchema(manifestNode.path("name").asText(), root.relativize(manifest).toString(), schema);
    }

    private static Path repositoryRoot() {
        Path dir = Paths.get("").toAbsolutePath();
        while (dir != null && !Files.isRegularFile(dir.resolve("settings.gradle"))) {
            dir = dir.getParent();
        }
        if (dir == null) {
            throw new IllegalStateException("Cannot find the repository root (settings.gradle) from " + Paths.get("").toAbsolutePath());
        }
        return dir;
    }

    private static JsonNode zoweYaml(String component, String activeProfiles) {
        ObjectNode document = JSON.createObjectNode();
        document.putObject("components")
            .putObject(component)
            .putObject("spring")
            .putObject("profiles")
            .put("active", activeProfiles);
        return document;
    }

    private static Set<String> validate(ComponentSchema componentSchema, String activeProfiles) {
        return componentSchema.zoweYamlSchema().validate(zoweYaml(componentSchema.component(), activeProfiles)).stream()
            .map(ValidationMessage::getMessage)
            .collect(Collectors.toCollection(TreeSet::new));
    }

    private static Stream<Arguments> combine(String... values) {
        return componentSchemas().stream()
            .flatMap(componentSchema -> Stream.of(values).map(value -> Arguments.of(componentSchema, value)));
    }

    static Stream<Arguments> hyphenatedProfiles() {
        return combine(
            "debug-control",
            "debug-control,other",
            "debug,debug-control",
            "debug,diag,debug-control"
        );
    }

    static Stream<Arguments> alphanumericProfiles() {
        return combine(
            "debug",
            "debug,diag",
            "https,debug,diag"
        );
    }

    static Stream<Arguments> malformedProfiles() {
        return combine(
            "debug control",
            "debug,,diag",
            ",debug-control",
            "debug-control,",
            "debug-control;id",
            "debug-control $(id)"
        );
    }

    @Test
    void everyApimlComponentSchemaIsChecked() {
        Set<String> discovered = componentSchemas().stream()
            .map(ComponentSchema::component)
            .collect(Collectors.toCollection(TreeSet::new));
        assertEquals(new TreeSet<>(EXPECTED_COMPONENTS), discovered,
            "Components whose zowe.yaml schema declares spring.profiles.active");
    }

    @Nested
    class GivenHyphenatedProfileName {

        @ParameterizedTest(name = "components.{0}.spring.profiles.active: {1} is valid")
        @MethodSource("org.zowe.apiml.integration.configuration.ZoweYamlSpringProfilesSchemaTest#hyphenatedProfiles")
        void thenZoweYamlIsValid(ComponentSchema componentSchema, String activeProfiles) {
            Set<String> errors = validate(componentSchema, activeProfiles);
            assertTrue(errors.isEmpty(), () -> "components." + componentSchema.component()
                + ".spring.profiles.active: \"" + activeProfiles + "\" is rejected by " + componentSchema.manifest()
                + " schemas: " + errors);
        }

    }

    @Nested
    class GivenAlphanumericProfileNames {

        @ParameterizedTest(name = "components.{0}.spring.profiles.active: {1} is valid")
        @MethodSource("org.zowe.apiml.integration.configuration.ZoweYamlSpringProfilesSchemaTest#alphanumericProfiles")
        void thenZoweYamlIsValid(ComponentSchema componentSchema, String activeProfiles) {
            Set<String> errors = validate(componentSchema, activeProfiles);
            assertTrue(errors.isEmpty(), () -> "components." + componentSchema.component()
                + ".spring.profiles.active: \"" + activeProfiles + "\" is rejected: " + errors);
        }

    }

    /**
     * The value reaches the java command line through start.sh, so relaxing the pattern must keep rejecting
     * whitespace, shell metacharacters and empty list items.
     */
    @Nested
    class GivenMalformedProfileList {

        @ParameterizedTest(name = "components.{0}.spring.profiles.active: {1} is rejected")
        @MethodSource("org.zowe.apiml.integration.configuration.ZoweYamlSpringProfilesSchemaTest#malformedProfiles")
        void thenZoweYamlIsInvalid(ComponentSchema componentSchema, String activeProfiles) {
            Set<String> errors = validate(componentSchema, activeProfiles);
            assertFalse(errors.isEmpty(), () -> "components." + componentSchema.component()
                + ".spring.profiles.active: \"" + activeProfiles + "\" is accepted by " + componentSchema.manifest());
            assertTrue(errors.stream().allMatch(error -> error.contains(".spring.profiles.active")),
                () -> "Unexpected validation errors: " + errors);
        }

    }

}
