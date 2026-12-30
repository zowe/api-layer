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

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.junit.jupiter.api.Test;
import org.zowe.apiml.gateway.mcp.McpOpenApiToolGenerator.GeneratedTool;
import org.zowe.apiml.gateway.mcp.McpOpenApiToolGenerator.OpenApiDocumentException;
import org.zowe.apiml.gateway.mcp.McpOpenApiToolGenerator.Operation;
import org.zowe.apiml.gateway.mcp.McpOpenApiToolGenerator.Parameter;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class McpOpenApiToolGeneratorTest {

    private static final String SERVICE_ID = "Persons";
    private static final String SEPARATOR = "__";
    private static final String GET = "GET";
    private static final String POST = "POST";

    private final ObjectMapper objectMapper = new ObjectMapper();
    private final McpOpenApiToolGenerator generator = new McpOpenApiToolGenerator(objectMapper);

    private static String fixture(String name) {
        try (InputStream input = McpOpenApiToolGeneratorTest.class.getResourceAsStream("/mcp/openapi/" + name)) {
            assertNotNull(input, "missing fixture " + name);
            return new String(input.readAllBytes(), StandardCharsets.UTF_8);
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
    }

    private static Map<String, JsonNode> byName(List<GeneratedTool> tools) {
        Map<String, JsonNode> toolsByName = new LinkedHashMap<>();
        for (GeneratedTool tool : tools) {
            toolsByName.put(tool.name(), tool.tool());
        }
        return toolsByName;
    }

    private static List<String> names(List<GeneratedTool> tools) {
        List<String> names = new ArrayList<>();
        for (GeneratedTool tool : tools) {
            names.add(tool.name());
        }
        return names;
    }

    private static String json(JsonNode node) {
        return node.toString();
    }

    private static int occurrences(String text, String token) {
        int count = 0;
        int index = text.indexOf(token);
        while (index >= 0) {
            count++;
            index = text.indexOf(token, index + token.length());
        }
        return count;
    }

    @Test
    void givenOpenApi30Json_whenGeneratedWithDefaultMethods_thenOnlyGetOperationsBecomeTools() {
        List<GeneratedTool> tools = generator.generate(
            SERVICE_ID, SEPARATOR, fixture("openapi30.json"), Set.of(GET));

        assertEquals(List.of("getPersons", "getPerson", "get__persons__id__tags"), names(tools));
        Map<String, JsonNode> toolsByName = byName(tools);
        JsonNode getPersons = toolsByName.get("getPersons");
        assertEquals("persons__getPersons", getPersons.path("name").asText());
        assertEquals("List persons\n\nReturns all persons of the directory.", getPersons.path("description").asText());
        assertTrue(getPersons.path("annotations").path("readOnlyHint").asBoolean());
        assertEquals(SERVICE_ID.toLowerCase(), tools.get(0).serviceId());

        JsonNode inputSchema = getPersons.path("inputSchema");
        assertEquals("object", inputSchema.path("type").asText());
        assertTrue(inputSchema.path("properties").has("limit"));
        assertEquals("integer", inputSchema.path("properties").path("limit").path("type").asText());
        assertTrue(inputSchema.path("properties").has("X-Request-Id"));
        assertFalse(inputSchema.path("properties").has("Authorization"));
        assertFalse(inputSchema.path("properties").has("Cookie"));
        assertEquals("[\"X-Request-Id\"]", inputSchema.path("required").toString());

        JsonNode getPerson = toolsByName.get("getPerson");
        assertEquals("persons__getPerson", getPerson.path("name").asText());
        assertEquals("Get person", getPerson.path("description").asText());
        assertTrue(getPerson.path("inputSchema").path("properties").has("id"));
        assertTrue(getPerson.path("inputSchema").path("properties").has("include"));
        assertEquals("[\"id\"]", getPerson.path("inputSchema").path("required").toString());

        JsonNode tags = toolsByName.get("get__persons__id__tags");
        assertEquals("persons__get__persons__id__tags", tags.path("name").asText());
        assertEquals("List tags", tags.path("description").asText());
        assertTrue(tags.path("inputSchema").path("properties").has("id"));
    }

    @Test
    void givenOpenApi30Json_whenPostOptedIn_thenBodySchemaIsResolvedWithoutRefs() {
        List<GeneratedTool> tools = generator.generate(
            SERVICE_ID, SEPARATOR, fixture("openapi30.json"), Set.of(GET, POST));

        Map<String, JsonNode> toolsByName = byName(tools);
        JsonNode createPerson = toolsByName.get("createPerson");
        assertNotNull(createPerson);
        assertEquals("persons__createPerson", createPerson.path("name").asText());
        assertEquals("Create person", createPerson.path("description").asText());
        assertFalse(createPerson.has("annotations"));

        JsonNode inputSchema = createPerson.path("inputSchema");
        assertEquals("[\"body\"]", inputSchema.path("required").toString());
        JsonNode body = inputSchema.path("properties").path("body");
        assertEquals("object", body.path("type").asText());
        assertEquals("string", body.path("properties").path("name").path("type").asText());
        JsonNode address = body.path("properties").path("address");
        assertEquals("object", address.path("type").asText());
        assertEquals("string", address.path("properties").path("city").path("type").asText());
        assertEquals("string", address.path("properties").path("zip").path("type").asText());
        assertFalse(json(inputSchema).contains("$ref"));
        assertFalse(json(inputSchema).contains("components"));
    }

    @Test
    void givenOpenApi31Yaml_whenGenerated_thenToolsAreGeneratedAndCyclicRefStopsAtDepth() {
        List<GeneratedTool> tools = generator.generate(
            SERVICE_ID, SEPARATOR, fixture("openapi31.yaml"), Set.of(GET, POST));

        assertEquals(List.of("listItems", "createItem"), names(tools));
        Map<String, JsonNode> toolsByName = byName(tools);
        JsonNode listItems = toolsByName.get("listItems");
        assertEquals("List items\n\nLists the items of the inventory.", listItems.path("description").asText());
        assertEquals("string", listItems.path("inputSchema").path("properties").path("filter").path("type").asText());

        JsonNode body = toolsByName.get("createItem").path("inputSchema").path("properties").path("body");
        assertEquals("object", body.path("type").asText());
        assertEquals("string", body.path("properties").path("name").path("type").asText());
        String bodyJson = json(body);
        assertFalse(bodyJson.contains("$ref"));
        assertEquals(McpOpenApiToolGenerator.MAX_REF_DEPTH, occurrences(bodyJson, "\"child\""));
    }

    @Test
    void givenSwagger20Json_whenGenerated_thenParametersAndBodyAreMapped() {
        List<GeneratedTool> getOnly = generator.generate(
            SERVICE_ID, SEPARATOR, fixture("swagger20.json"), Set.of(GET));

        assertEquals(List.of("listPersons", "getPerson"), names(getOnly));
        Map<String, JsonNode> toolsByName = byName(getOnly);
        JsonNode listPersons = toolsByName.get("listPersons").path("inputSchema");
        assertEquals("string", listPersons.path("properties").path("id").path("type").asText());
        assertEquals("string", listPersons.path("properties").path("X-Request-Id").path("type").asText());
        assertFalse(listPersons.path("properties").has("Authorization"));
        assertFalse(listPersons.has("required"));

        JsonNode getPerson = toolsByName.get("getPerson").path("inputSchema");
        assertEquals("string", getPerson.path("properties").path("id").path("type").asText());
        assertEquals("boolean", getPerson.path("properties").path("expand").path("type").asText());
        assertEquals("[\"id\"]", getPerson.path("required").toString());

        List<GeneratedTool> withPost = generator.generate(
            SERVICE_ID, SEPARATOR, fixture("swagger20.json"), Set.of(GET, POST));

        Map<String, JsonNode> withPostByName = byName(withPost);
        assertTrue(withPostByName.containsKey("updatePerson"));
        JsonNode updatePerson = withPostByName.get("updatePerson").path("inputSchema");
        assertEquals("[\"id\",\"body\"]", updatePerson.path("required").toString());
        assertFalse(updatePerson.path("properties").has("person"));
        JsonNode body = updatePerson.path("properties").path("body");
        assertEquals("object", body.path("type").asText());
        assertEquals("string", body.path("properties").path("name").path("type").asText());
        assertEquals("string", body.path("properties").path("address").path("properties").path("city").path("type").asText());
        assertFalse(json(updatePerson).contains("$ref"));
    }

    @Test
    void givenNamingEdgeCases_whenGenerated_thenNamesAreMappedDedupedAndTruncated() {
        String longName = "a".repeat(80);
        ObjectNode document = objectMapper.createObjectNode();
        document.put("openapi", "3.0.3");
        ObjectNode paths = document.putObject("paths");
        addOperation(paths, "/one", "get", "get\u00dcbersicht");
        addOperation(paths, "/two", "get", "a b/c.d:e");
        addOperation(paths, "/three", "get", "same");
        addOperation(paths, "/four", "get", "same");
        addOperation(paths, "/five", "get", "same");
        addOperation(paths, "/six", "get", "same_2");
        addOperation(paths, "/seven", "get", longName);
        addOperation(paths, "/eight", "get", longName);
        addOperation(paths, "/nine/{id}", "post", null);

        List<GeneratedTool> tools = generator.generate(
            SERVICE_ID, SEPARATOR, document.toString(), Set.of(GET, POST));

        assertEquals(List.of(
            "get_bersicht",
            "a_b_c_d_e",
            "same",
            "same_2",
            "same_3",
            "same_2_2",
            "a".repeat(McpOpenApiToolGenerator.MAX_NAME_LENGTH),
            "a".repeat(McpOpenApiToolGenerator.MAX_NAME_LENGTH - 2) + "_2",
            "post__nine__id_"
        ), names(tools));
        assertTrue(names(tools).stream().allMatch(name -> name.length() <= McpOpenApiToolGenerator.MAX_NAME_LENGTH));
        assertEquals("persons__post__nine__id_", tools.get(tools.size() - 1).tool().path("name").asText());
    }

    @Test
    void givenLongDescription_whenGenerated_thenDescriptionIsCappedAt1024Characters() {
        String summary = "S".repeat(600);
        String description = "D".repeat(600);
        ObjectNode document = objectMapper.createObjectNode();
        document.put("openapi", "3.0.3");
        ObjectNode operation = document.putObject("paths").putObject("/long").putObject("get");
        operation.put("operationId", "longDescription");
        operation.put("summary", summary);
        operation.put("description", description);

        List<GeneratedTool> tools = generator.generate(
            SERVICE_ID, SEPARATOR, document.toString(), Set.of(GET));

        String generated = tools.get(0).tool().path("description").asText();
        assertEquals(McpOpenApiToolGenerator.MAX_DESCRIPTION_LENGTH, generated.length());
        assertTrue(generated.startsWith(summary));
    }

    @Test
    void givenRequestBodyWithoutJson_whenGenerated_thenNoBodyPropertyIsAdded() {
        ObjectNode document = objectMapper.createObjectNode();
        document.put("openapi", "3.0.3");
        ObjectNode operation = document.putObject("paths").putObject("/items").putObject("post");
        operation.put("operationId", "createText");
        ObjectNode requestBody = operation.putObject("requestBody");
        requestBody.put("required", true);
        requestBody.putObject("content").putObject("text/plain")
            .putObject("schema").put("type", "string");

        List<GeneratedTool> tools = generator.generate(
            SERVICE_ID, SEPARATOR, document.toString(), Set.of(POST));

        JsonNode inputSchema = tools.get(0).tool().path("inputSchema");
        assertFalse(inputSchema.path("properties").has("body"));
        assertFalse(inputSchema.has("required"));
    }

    @Test
    void givenMutuallyRecursiveSchemas_whenGenerated_thenResolutionTerminatesAtDepth() {
        ObjectNode document = objectMapper.createObjectNode();
        document.put("openapi", "3.0.3");
        ObjectNode requestBody = document.putObject("paths").putObject("/nodes").putObject("post")
            .putObject("requestBody");
        requestBody.putObject("content").putObject("application/json").putObject("schema")
            .put("$ref", "#/components/schemas/A");
        ObjectNode schemas = document.putObject("components").putObject("schemas");
        schemas.putObject("A").putObject("properties").putObject("next").put("$ref", "#/components/schemas/B");
        schemas.putObject("B").putObject("properties").putObject("next").put("$ref", "#/components/schemas/A");

        List<GeneratedTool> tools = generator.generate(
            SERVICE_ID, SEPARATOR, document.toString(), Set.of(POST));

        String bodyJson = json(tools.get(0).tool().path("inputSchema").path("properties").path("body"));
        assertFalse(bodyJson.contains("$ref"));
        assertEquals(McpOpenApiToolGenerator.MAX_REF_DEPTH, occurrences(bodyJson, "\"next\""));
    }

    @Test
    void givenMissingOrExternalRef_whenGenerated_thenTheSchemaIsEmpty() {
        ObjectNode document = objectMapper.createObjectNode();
        document.put("openapi", "3.0.3");
        ObjectNode paths = document.putObject("paths");
        paths.putObject("/persons").putObject("post")
            .putObject("requestBody").putObject("content").putObject("application/json")
            .putObject("schema").put("$ref", "#/components/schemas/Missing");
        paths.putObject("/external").putObject("post")
            .putObject("requestBody").putObject("content").putObject("application/json")
            .putObject("schema").put("$ref", "other.json#/components/schemas/Missing");

        List<GeneratedTool> tools = generator.generate(
            SERVICE_ID, SEPARATOR, document.toString(), Set.of(POST));

        assertEquals(2, tools.size());
        for (GeneratedTool tool : tools) {
            assertEquals("{}", tool.tool().path("inputSchema").path("properties").path("body").toString());
        }
    }

    @Test
    void givenInvalidDocument_whenGenerating_thenOpenApiDocumentExceptionIsThrown() {
        Set<String> get = Set.of(GET);
        assertThrows(OpenApiDocumentException.class, () -> generator.generate("svc", SEPARATOR, "", get));
        assertThrows(OpenApiDocumentException.class, () -> generator.generate("svc", SEPARATOR, "   ", get));
        assertThrows(OpenApiDocumentException.class, () -> generator.generate("svc", SEPARATOR, "not a document", get));
        assertThrows(OpenApiDocumentException.class, () -> generator.generate("svc", SEPARATOR, "{\"foo\": 1}", get));
    }

    @Test
    void givenBlankServiceId_whenGenerating_thenNoToolIsGenerated() {
        assertTrue(generator.generate(" ", SEPARATOR, fixture("openapi30.json"), Set.of(GET)).isEmpty());
    }

    @Test
    void givenOpenApiDocument_whenGenerated_thenTheOperationCarriesTheMethodPathAndParameters() {
        List<GeneratedTool> tools = generator.generate(
            SERVICE_ID, SEPARATOR, fixture("openapi-mapped.json"), Set.of(GET, POST));

        Operation person = operation(tools, "getPersonV1");
        assertEquals(GET, person.method());
        assertEquals("/api/v1/persons/{id}", person.path());
        assertFalse(person.hasBody());
        assertEquals(List.of(
            new Parameter("id", Operation.LOCATION_PATH, "string", true),
            new Parameter("include", Operation.LOCATION_QUERY, "string", false),
            new Parameter("X-Request-Id", Operation.LOCATION_HEADER, "string", true)
        ), person.parameters());

        Operation create = operation(tools, "createPerson");
        assertEquals(POST, create.method());
        assertEquals("/api/v1/persons", create.path());
        assertTrue(create.hasBody());
        assertEquals(List.of(new Parameter("body", Operation.LOCATION_BODY, "object", true)),
            create.parameters());

        Operation quota = operation(tools, "getQuota");
        assertEquals(List.of(new Parameter("day", Operation.LOCATION_PATH, "integer", true)),
            quota.parameters());
    }

    @Test
    void givenDocumentWithBasePathInServers_whenGenerated_thenTheBasePathIsPartOfTheOperationPath() {
        ObjectNode document = objectMapper.createObjectNode();
        document.put("openapi", "3.0.3");
        document.putArray("servers").addObject().put("url", "https://host.example.com:1000/base/v1/");
        addOperation(document.putObject("paths"), "/items", "get", "listItems");

        List<GeneratedTool> tools = generator.generate(SERVICE_ID, SEPARATOR, document.toString(), Set.of(GET));

        assertEquals("/base/v1/items", operation(tools, "listItems").path());
    }

    @Test
    void givenSwagger2DocumentWithBasePath_whenGenerated_thenTheBasePathIsPartOfTheOperationPath() {
        ObjectNode document = objectMapper.createObjectNode();
        document.put("swagger", "2.0");
        document.putObject("info").put("title", "items").put("version", "1.0");
        document.put("basePath", "/api/v2");
        addOperation(document.putObject("paths"), "/items", "get", "listItems");

        List<GeneratedTool> tools = generator.generate(SERVICE_ID, SEPARATOR, document.toString(), Set.of(GET));

        assertEquals("/api/v2/items", operation(tools, "listItems").path());
    }

    @Test
    void givenParameterWithoutDeclaredType_whenGenerated_thenTheParameterHasNoType() {
        ObjectNode document = objectMapper.createObjectNode();
        document.put("openapi", "3.0.3");
        ObjectNode path = document.putObject("paths").putObject("/items/{id}");
        path.putArray("parameters").addObject()
            .put("name", "id").put("in", "path").put("required", true)
            .putObject("schema").put("description", "no type");
        path.putObject("get").put("operationId", "getItem");

        List<GeneratedTool> tools = generator.generate(SERVICE_ID, SEPARATOR, document.toString(), Set.of(GET));

        assertEquals(List.of(new Parameter("id", Operation.LOCATION_PATH, null, true)),
            operation(tools, "getItem").parameters());
    }

    private static Operation operation(List<GeneratedTool> tools, String name) {
        return tools.stream()
            .filter(tool -> name.equals(tool.name()))
            .map(GeneratedTool::operation)
            .findFirst()
            .orElseThrow();
    }

    private static void addOperation(ObjectNode paths, String path, String method, String operationId) {
        ObjectNode operation = paths.putObject(path).putObject(method);
        if (operationId != null) {
            operation.put("operationId", operationId);
        }
    }

}
