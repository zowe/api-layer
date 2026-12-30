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

import com.fasterxml.jackson.core.JsonPointer;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import io.swagger.parser.SwaggerParser;
import io.swagger.parser.util.SwaggerDeserializationResult;
import io.swagger.v3.oas.models.OpenAPI;
import io.swagger.v3.parser.OpenAPIV3Parser;
import io.swagger.v3.parser.core.models.ParseOptions;
import io.swagger.v3.parser.core.models.SwaggerParseResult;
import lombok.extern.slf4j.Slf4j;
import org.apache.commons.lang3.StringUtils;
import org.springframework.stereotype.Component;
import org.zowe.apiml.mcp.McpServiceMetadata;

import java.net.URI;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * Generates MCP tools from an OpenAPI document of a REST service (decision F8 of #5108).
 * <p>
 * OpenAPI 3.0, OpenAPI 3.1 and Swagger 2.0 documents in JSON or YAML are parsed with the
 * swagger2/swagger3 parsers already used by the API ML and are turned into one tool per
 * operation whose HTTP method is allowed by {@code apiml.mcp.openapi.methods} (default
 * {@code GET}).
 * <ul>
 *     <li>The name of a tool is the {@code operationId} mapped to {@code [A-Za-z0-9_-]} (any
 *     other character becomes {@code _}, at most {@value #MAX_NAME_LENGTH} characters); an
 *     operation without an {@code operationId} falls back to {@code <method>_<path>} mapped
 *     the same way. Duplicate names get the suffixes {@code _2}, {@code _3}, ...</li>
 *     <li>The description is the summary and the description of the operation joined by an
 *     empty line, at most {@value #MAX_DESCRIPTION_LENGTH} characters.</li>
 *     <li>The {@code inputSchema} is an object whose properties are the path, query and header
 *     parameters of the operation (header parameters {@code Authorization} and {@code Cookie}
 *     are never exposed) and the {@code body} of an {@code application/json} request body.
 *     {@code $ref} references are resolved against the document up to the depth
 *     {@value #MAX_REF_DEPTH}; a reference at the limit (a cycle) becomes an empty schema.</li>
 *     <li>A tool of a {@code GET} operation carries {@code annotations.readOnlyHint=true}.</li>
 * </ul>
 * The tools are returned with the aggregated name {@code <serviceId><separator><name>} (the
 * service ID lower-cased) and with the generated name before prefixing, which the SAF profile
 * uses. The generator never logs the document, a description or a schema.
 */
@Slf4j
@Component
public class McpOpenApiToolGenerator {

    /**
     * Largest length of the generated tool name before prefixing, in characters.
     */
    public static final int MAX_NAME_LENGTH = 64;

    /**
     * Largest length of the description of a generated tool, in characters.
     */
    public static final int MAX_DESCRIPTION_LENGTH = 1024;

    /**
     * Largest number of {@code $ref} references resolved on one path; a reference reached at
     * this depth becomes an empty schema, so cyclic references terminate.
     */
    public static final int MAX_REF_DEPTH = 10;

    private static final String FIELD_NAME = "name";
    private static final String FIELD_DESCRIPTION = "description";
    private static final String FIELD_SUMMARY = "summary";
    private static final String FIELD_OPERATION_ID = "operationId";
    private static final String FIELD_PARAMETERS = "parameters";
    private static final String FIELD_REQUEST_BODY = "requestBody";
    private static final String FIELD_CONTENT = "content";
    private static final String FIELD_SCHEMA = "schema";
    private static final String FIELD_CONSUMES = "consumes";
    private static final String FIELD_PATHS = "paths";
    private static final String FIELD_REF = "$ref";
    private static final String FIELD_INPUT_SCHEMA = "inputSchema";
    private static final String FIELD_ANNOTATIONS = "annotations";
    private static final String FIELD_READ_ONLY_HINT = "readOnlyHint";
    private static final String FIELD_TYPE = "type";
    private static final String FIELD_PROPERTIES = "properties";
    private static final String FIELD_REQUIRED = "required";
    private static final String FIELD_BODY = "body";
    private static final String FIELD_PARAM_IN = "in";
    private static final String PARAM_IN_PATH = "path";
    private static final String PARAM_IN_QUERY = "query";
    private static final String PARAM_IN_HEADER = "header";
    private static final String PARAM_IN_BODY = "body";
    private static final String MEDIA_TYPE_JSON = "application/json";
    private static final String FIELD_BASE_PATH = "basePath";
    private static final String FIELD_SERVERS = "servers";
    private static final String FIELD_URL = "url";
    private static final String METHOD_GET = "get";
    private static final String OBJECT_TYPE = "object";
    private static final String STRING_TYPE = "string";

    /**
     * HTTP methods of the operations of a path item, in the order they are generated.
     */
    private static final List<String> HTTP_METHODS = List.of(
        "get", "head", "post", "put", "delete", "patch", "options", "trace"
    );

    /**
     * Header parameters never exposed in the {@code inputSchema}, matched case-insensitively.
     */
    private static final Set<String> EXCLUDED_HEADERS = Set.of("authorization", "cookie");

    /**
     * Schema fields of a Swagger 2.0 non-body parameter copied into the {@code inputSchema}.
     */
    private static final List<String> SWAGGER2_SCHEMA_FIELDS = List.of(
        "type", "format", "items", "enum", "default", "minimum", "maximum", "minLength", "maxLength", "pattern"
    );

    private final ObjectMapper objectMapper;

    public McpOpenApiToolGenerator(ObjectMapper objectMapper) {
        this.objectMapper = objectMapper;
    }

    /**
     * Generates the MCP tools of the operations of an OpenAPI document.
     *
     * @param serviceId  ID of the service the document belongs to
     * @param separator  separator between the service ID and the tool name of the aggregated
     *                   endpoint
     * @param document   content of the OpenAPI or Swagger document
     * @param methods    HTTP methods (upper case) whose operations become tools; {@code GET}
     *                   when {@code null} or empty
     * @return the generated tools, empty when the document declares no matching operation
     * @throws OpenApiDocumentException when the document is empty, malformed or not an
     *                                  OpenAPI 3.x or Swagger 2.0 document
     */
    public List<GeneratedTool> generate(String serviceId, String separator, String document, Set<String> methods) {
        if (StringUtils.isBlank(serviceId)) {
            return List.of();
        }
        ParsedDocument parsed = parse(document);
        Set<String> allowedMethods = allowedMethods(methods);
        String normalizedServiceId = serviceId.toLowerCase(Locale.ROOT);
        String namePrefix = normalizedServiceId + StringUtils.defaultString(separator);

        JsonNode paths = parsed.root().get(FIELD_PATHS);
        if ((paths == null) || !paths.isObject()) {
            return List.of();
        }
        String basePath = basePath(parsed);
        List<GeneratedTool> tools = new ArrayList<>();
        Set<String> usedNames = new HashSet<>();
        Iterator<Map.Entry<String, JsonNode>> pathEntries = paths.fields();
        while (pathEntries.hasNext()) {
            Map.Entry<String, JsonNode> pathEntry = pathEntries.next();
            JsonNode pathItem = resolve(parsed.root(), pathEntry.getValue(), 0);
            if ((pathItem != null) && pathItem.isObject()) {
                addPathTools(tools, usedNames, pathEntry.getKey(), pathItem,
                    new PathContext(parsed, basePath, allowedMethods, namePrefix, normalizedServiceId));
            }
        }
        return tools;
    }

    private record PathContext(
        ParsedDocument parsed,
        String basePath,
        Set<String> allowedMethods,
        String namePrefix,
        String normalizedServiceId
    ) {
    }

    private void addPathTools(
        List<GeneratedTool> tools,
        Set<String> usedNames,
        String path,
        JsonNode pathItem,
        PathContext context
    ) {
        for (String method : HTTP_METHODS) {
            String httpMethod = method.toUpperCase(Locale.ROOT);
            JsonNode operation = pathItem.get(method);
            if (context.allowedMethods().contains(httpMethod) && (operation != null) && operation.isObject()) {
                String name = uniqueName(toolName(operation, method, path), usedNames);
                List<Parameter> parameters = new ArrayList<>();
                ObjectNode schema = inputSchema(operation, pathItem.get(FIELD_PARAMETERS), context.parsed(),
                    parameters);
                ObjectNode tool = tool(context.namePrefix(), name, httpMethod, operation, schema);
                Operation op = new Operation(httpMethod, joinPath(context.basePath(), path), List.copyOf(parameters),
                    hasBody(parameters));
                tools.add(new GeneratedTool(context.normalizedServiceId(), name, tool, op));
            }
        }
    }

    /**
     * Resolves the base path of the document: the {@code basePath} of a Swagger 2.0 document or
     * the path of the first {@code servers} entry of an OpenAPI 3.x document.
     *
     * @param parsed parsed document
     * @return the base path starting with {@code /} without a trailing {@code /}, empty when the
     *     document declares none
     */
    private static String basePath(ParsedDocument parsed) {
        if (parsed.swagger2()) {
            return normalizeBasePath(text(parsed.root(), FIELD_BASE_PATH));
        }
        JsonNode servers = parsed.root().get(FIELD_SERVERS);
        if ((servers != null) && servers.isArray() && !servers.isEmpty()) {
            return normalizeBasePath(urlPath(text(servers.get(0), FIELD_URL)));
        }
        return "";
    }

    private static String urlPath(String url) {
        if (StringUtils.isBlank(url)) {
            return "";
        }
        try {
            return StringUtils.defaultString(URI.create(url.trim()).getPath());
        } catch (IllegalArgumentException e) {
            return "";
        }
    }

    private static String normalizeBasePath(String basePath) {
        if (StringUtils.isBlank(basePath)) {
            return "";
        }
        String normalized = basePath.trim();
        while (normalized.contains("//")) {
            normalized = normalized.replace("//", "/");
        }
        if (!normalized.startsWith("/")) {
            normalized = "/" + normalized;
        }
        while (normalized.endsWith("/")) {
            normalized = normalized.substring(0, normalized.length() - 1);
        }
        return normalized;
    }

    private static String joinPath(String basePath, String path) {
        if (StringUtils.isBlank(basePath)) {
            return StringUtils.defaultString(path);
        }
        if (StringUtils.isBlank(path)) {
            return basePath;
        }
        return path.startsWith("/") ? (basePath + path) : (basePath + "/" + path);
    }

    private static boolean hasBody(List<Parameter> parameters) {
        for (Parameter parameter : parameters) {
            if (Operation.LOCATION_BODY.equals(parameter.location())) {
                return true;
            }
        }
        return false;
    }

    private static Set<String> allowedMethods(Set<String> methods) {
        if ((methods == null) || methods.isEmpty()) {
            return Set.of(McpServiceMetadata.DEFAULT_OPENAPI_METHOD);
        }
        Set<String> allowed = new HashSet<>();
        for (String method : methods) {
            if (StringUtils.isNotBlank(method)) {
                allowed.add(method.trim().toUpperCase(Locale.ROOT));
            }
        }
        return allowed.isEmpty() ? Set.of(McpServiceMetadata.DEFAULT_OPENAPI_METHOD) : allowed;
    }

    private ParsedDocument parse(String document) {
        if (StringUtils.isBlank(document)) {
            throw new OpenApiDocumentException("empty document");
        }
        OpenAPI openApi = parseOpenApi3(document);
        if ((openApi != null) && StringUtils.isNotBlank(openApi.getOpenapi())) {
            return new ParsedDocument(readTree(io.swagger.v3.core.util.Json31.pretty(openApi)), false);
        }
        io.swagger.models.Swagger swagger = parseSwagger2(document);
        if ((swagger != null) && StringUtils.isNotBlank(swagger.getSwagger())) {
            return new ParsedDocument(readTree(io.swagger.util.Json.pretty(swagger)), true);
        }
        throw new OpenApiDocumentException("not an OpenAPI 3.x or Swagger 2.0 document");
    }

    private static OpenAPI parseOpenApi3(String document) {
        try {
            ParseOptions options = new ParseOptions();
            options.setResolve(false);
            options.setResolveFully(false);
            SwaggerParseResult result = new OpenAPIV3Parser().readContents(document, null, options);
            return (result == null) ? null : result.getOpenAPI();
        } catch (RuntimeException e) {
            log.debug("Document cannot be parsed as OpenAPI 3.x: {}", e.getClass().getSimpleName());
            return null;
        }
    }

    private static io.swagger.models.Swagger parseSwagger2(String document) {
        try {
            SwaggerDeserializationResult result = new SwaggerParser().readWithInfo(document);
            return (result == null) ? null : result.getSwagger();
        } catch (RuntimeException e) {
            log.debug("Document cannot be parsed as Swagger 2.0: {}", e.getClass().getSimpleName());
            return null;
        }
    }

    private JsonNode readTree(String json) {
        try {
            return objectMapper.readTree(json);
        } catch (Exception e) {
            throw new OpenApiDocumentException("cannot read the parsed document");
        }
    }

    private static String toolName(JsonNode operation, String method, String path) {
        String operationId = text(operation, FIELD_OPERATION_ID);
        String candidate = StringUtils.isBlank(operationId) ? (method + "_" + path) : operationId;
        return sanitizeName(candidate);
    }

    /**
     * Maps a name onto the characters {@code [A-Za-z0-9_-]} and limits its length.
     *
     * @param value name to map
     * @return the mapped name, at most {@value #MAX_NAME_LENGTH} characters
     */
    static String sanitizeName(String value) {
        String mapped = StringUtils.defaultString(value);
        StringBuilder sanitized = new StringBuilder(mapped.length());
        for (int i = 0; (i < mapped.length()) && (sanitized.length() < MAX_NAME_LENGTH); i++) {
            char character = mapped.charAt(i);
            boolean allowed = ((character >= 'A') && (character <= 'Z'))
                || ((character >= 'a') && (character <= 'z'))
                || ((character >= '0') && (character <= '9'))
                || (character == '_') || (character == '-');
            sanitized.append(allowed ? character : '_');
        }
        return sanitized.toString();
    }

    private static String uniqueName(String base, Set<String> usedNames) {
        if (usedNames.add(base)) {
            return base;
        }
        int suffix = 2;
        while (true) {
            String candidate = withSuffix(base, "_" + suffix);
            if (usedNames.add(candidate)) {
                return candidate;
            }
            suffix++;
        }
    }

    private static String withSuffix(String base, String suffix) {
        int maxBaseLength = MAX_NAME_LENGTH - suffix.length();
        String shortened = (base.length() > maxBaseLength) ? base.substring(0, maxBaseLength) : base;
        return shortened + suffix;
    }

    private ObjectNode tool(
        String namePrefix,
        String name,
        String method,
        JsonNode operation,
        ObjectNode inputSchema
    ) {
        ObjectNode tool = objectMapper.createObjectNode();
        tool.put(FIELD_NAME, namePrefix + name);
        String description = description(operation);
        if (StringUtils.isNotBlank(description)) {
            tool.put(FIELD_DESCRIPTION, description);
        }
        tool.set(FIELD_INPUT_SCHEMA, inputSchema);
        if (METHOD_GET.equalsIgnoreCase(method)) {
            tool.putObject(FIELD_ANNOTATIONS).put(FIELD_READ_ONLY_HINT, true);
        }
        return tool;
    }

    private static String description(JsonNode operation) {
        StringBuilder description = new StringBuilder();
        String summary = text(operation, FIELD_SUMMARY);
        if (StringUtils.isNotBlank(summary)) {
            description.append(summary.trim());
        }
        String details = text(operation, FIELD_DESCRIPTION);
        if (StringUtils.isNotBlank(details)) {
            if (!description.isEmpty()) {
                description.append("\n\n");
            }
            description.append(details.trim());
        }
        if (description.length() > MAX_DESCRIPTION_LENGTH) {
            return description.substring(0, MAX_DESCRIPTION_LENGTH);
        }
        return description.toString();
    }

    private ObjectNode inputSchema(
        JsonNode operation,
        JsonNode pathParameters,
        ParsedDocument parsed,
        List<Parameter> collected
    ) {
        ObjectNode schema = objectMapper.createObjectNode();
        schema.put(FIELD_TYPE, OBJECT_TYPE);
        ObjectNode properties = objectMapper.createObjectNode();
        Set<String> requiredNames = new LinkedHashSet<>();

        for (JsonNode parameter : parameters(pathParameters, operation.get(FIELD_PARAMETERS), parsed.root())) {
            addParameter(parameter, operation, parsed, properties, requiredNames, collected);
        }

        if (!parsed.swagger2()) {
            addJsonRequestBody(properties, operation, parsed, requiredNames, collected);
        }

        schema.set(FIELD_PROPERTIES, properties);
        if (!requiredNames.isEmpty()) {
            ArrayNode required = schema.putArray(FIELD_REQUIRED);
            requiredNames.forEach(required::add);
        }
        return schema;
    }

    private void addParameter(
        JsonNode parameter,
        JsonNode operation,
        ParsedDocument parsed,
        ObjectNode properties,
        Set<String> requiredNames,
        List<Parameter> collected
    ) {
        String in = text(parameter, FIELD_PARAM_IN);
        String name = text(parameter, FIELD_NAME);
        if (PARAM_IN_BODY.equalsIgnoreCase(in)) {
            addBodyParameter(parameter, operation, parsed, properties, requiredNames, collected);
        } else if (isExposedParameter(in, name)) {
            ObjectNode propertySchema = parameterSchema(parameter, parsed);
            properties.set(name, propertySchema);
            boolean required = PARAM_IN_PATH.equalsIgnoreCase(in) || isTrue(parameter.get(FIELD_REQUIRED));
            if (required) {
                requiredNames.add(name);
            }
            collected.add(new Parameter(name, in.toLowerCase(Locale.ROOT), typeOf(propertySchema), required));
        }
    }

    private void addBodyParameter(
        JsonNode parameter,
        JsonNode operation,
        ParsedDocument parsed,
        ObjectNode properties,
        Set<String> requiredNames,
        List<Parameter> collected
    ) {
        if (!parsed.swagger2() || !jsonConsumed(operation, parsed.root())) {
            return;
        }
        ObjectNode bodySchema = schemaObject(resolve(parsed.root(), parameter.get(FIELD_SCHEMA), 0));
        properties.set(FIELD_BODY, bodySchema);
        boolean required = isTrue(parameter.get(FIELD_REQUIRED));
        if (required) {
            requiredNames.add(FIELD_BODY);
        }
        collected.add(new Parameter(FIELD_BODY, Operation.LOCATION_BODY, typeOf(bodySchema), required));
    }

    private void addJsonRequestBody(
        ObjectNode properties,
        JsonNode operation,
        ParsedDocument parsed,
        Set<String> requiredNames,
        List<Parameter> collected
    ) {
        JsonNode requestBody = resolve(parsed.root(), operation.get(FIELD_REQUEST_BODY), 0);
        if ((requestBody == null) || !requestBody.isObject()) {
            return;
        }
        JsonNode mediaType = jsonMediaType(requestBody.get(FIELD_CONTENT));
        if (mediaType == null) {
            return;
        }
        ObjectNode bodySchema = schemaObject(resolve(parsed.root(), mediaType.get(FIELD_SCHEMA), 0));
        properties.set(FIELD_BODY, bodySchema);
        boolean required = isTrue(requestBody.get(FIELD_REQUIRED));
        if (required) {
            requiredNames.add(FIELD_BODY);
        }
        collected.add(new Parameter(FIELD_BODY, Operation.LOCATION_BODY, typeOf(bodySchema), required));
    }

    private static String typeOf(JsonNode schema) {
        JsonNode type = (schema == null) ? null : schema.get(FIELD_TYPE);
        return ((type != null) && type.isTextual()) ? type.asText() : null;
    }

    private static boolean isExposedParameter(String in, String name) {
        if (StringUtils.isBlank(name)) {
            return false;
        }
        if (PARAM_IN_PATH.equalsIgnoreCase(in) || PARAM_IN_QUERY.equalsIgnoreCase(in)) {
            return true;
        }
        return PARAM_IN_HEADER.equalsIgnoreCase(in) && !EXCLUDED_HEADERS.contains(name.toLowerCase(Locale.ROOT));
    }

    private List<JsonNode> parameters(JsonNode pathParameters, JsonNode operationParameters, JsonNode root) {
        Map<String, JsonNode> merged = new LinkedHashMap<>();
        collect(merged, pathParameters, root);
        collect(merged, operationParameters, root);
        return new ArrayList<>(merged.values());
    }

    private void collect(Map<String, JsonNode> merged, JsonNode parameters, JsonNode root) {
        if ((parameters == null) || !parameters.isArray()) {
            return;
        }
        for (JsonNode parameter : parameters) {
            JsonNode resolved = resolve(root, parameter, 0);
            if ((resolved == null) || !resolved.isObject()) {
                continue;
            }
            String name = text(resolved, FIELD_NAME);
            if (StringUtils.isNotBlank(name)) {
                merged.put(name, resolved);
            }
        }
    }

    private ObjectNode parameterSchema(JsonNode parameter, ParsedDocument parsed) {
        ObjectNode schema;
        if (parsed.swagger2()) {
            schema = objectMapper.createObjectNode();
            for (String field : SWAGGER2_SCHEMA_FIELDS) {
                JsonNode value = parameter.get(field);
                if (value != null) {
                    schema.set(field, resolve(parsed.root(), value, 0));
                }
            }
            if (!schema.has(FIELD_TYPE) && !schema.has("items") && !schema.has("enum")) {
                schema.put(FIELD_TYPE, STRING_TYPE);
            }
        } else {
            schema = schemaObject(resolve(parsed.root(), parameter.get(FIELD_SCHEMA), 0));
        }
        String description = text(parameter, FIELD_DESCRIPTION);
        if (StringUtils.isNotBlank(description) && !schema.has(FIELD_DESCRIPTION)) {
            schema.put(FIELD_DESCRIPTION, description);
        }
        return schema;
    }

    private ObjectNode schemaObject(JsonNode node) {
        if (node instanceof ObjectNode objectNode) {
            return objectNode;
        }
        return objectMapper.createObjectNode();
    }

    private JsonNode jsonMediaType(JsonNode content) {
        if ((content == null) || !content.isObject()) {
            return null;
        }
        Iterator<Map.Entry<String, JsonNode>> mediaTypes = content.fields();
        while (mediaTypes.hasNext()) {
            Map.Entry<String, JsonNode> mediaType = mediaTypes.next();
            if (isJsonContentType(mediaType.getKey())) {
                return mediaType.getValue();
            }
        }
        return null;
    }

    private static boolean isJsonContentType(String mediaType) {
        if (mediaType == null) {
            return false;
        }
        int parameters = mediaType.indexOf(';');
        String base = ((parameters >= 0) ? mediaType.substring(0, parameters) : mediaType).trim();
        return MEDIA_TYPE_JSON.equalsIgnoreCase(base);
    }

    private static boolean jsonConsumed(JsonNode operation, JsonNode root) {
        JsonNode consumes = operation.get(FIELD_CONSUMES);
        if ((consumes == null) || !consumes.isArray()) {
            consumes = root.get(FIELD_CONSUMES);
        }
        if ((consumes == null) || !consumes.isArray() || consumes.isEmpty()) {
            return true;
        }
        for (JsonNode mediaType : consumes) {
            if (mediaType.isTextual() && isJsonContentType(mediaType.asText())) {
                return true;
            }
        }
        return false;
    }

    private JsonNode resolve(JsonNode root, JsonNode node, int depth) {
        if ((node == null) || node.isMissingNode() || node.isNull()) {
            return null;
        }
        if (node.isObject()) {
            return resolveObject(root, node, depth);
        }
        if (node.isArray()) {
            return resolveArray(root, node, depth);
        }
        return node.deepCopy();
    }

    private JsonNode resolveObject(JsonNode root, JsonNode node, int depth) {
        JsonNode ref = node.get(FIELD_REF);
        if ((ref != null) && ref.isTextual()) {
            if (depth >= MAX_REF_DEPTH) {
                return objectMapper.createObjectNode();
            }
            JsonNode target = reference(root, ref.asText());
            return (target == null) ? objectMapper.createObjectNode() : resolve(root, target, depth + 1);
        }
        ObjectNode copy = objectMapper.createObjectNode();
        Iterator<Map.Entry<String, JsonNode>> fields = node.fields();
        while (fields.hasNext()) {
            Map.Entry<String, JsonNode> field = fields.next();
            JsonNode resolved = resolve(root, field.getValue(), depth);
            if (resolved == null) {
                copy.putNull(field.getKey());
            } else {
                copy.set(field.getKey(), resolved);
            }
        }
        return copy;
    }

    private JsonNode resolveArray(JsonNode root, JsonNode node, int depth) {
        ArrayNode copy = objectMapper.createArrayNode();
        for (JsonNode element : node) {
            JsonNode resolved = resolve(root, element, depth);
            if (resolved == null) {
                copy.addNull();
            } else {
                copy.add(resolved);
            }
        }
        return copy;
    }

    private static JsonNode reference(JsonNode root, String ref) {
        if ((ref == null) || !ref.startsWith("#/")) {
            return null;
        }
        try {
            JsonNode target = root.at(JsonPointer.compile(ref.substring(1)));
            return ((target == null) || target.isMissingNode()) ? null : target;
        } catch (IllegalArgumentException e) {
            return null;
        }
    }

    private static String text(JsonNode node, String field) {
        if (node == null) {
            return null;
        }
        JsonNode value = node.get(field);
        return ((value != null) && value.isTextual()) ? value.asText() : null;
    }

    private static boolean isTrue(JsonNode node) {
        if (node == null) {
            return false;
        }
        if (node.isBoolean()) {
            return node.booleanValue();
        }
        return node.isTextual() && Boolean.parseBoolean(node.asText());
    }

    /**
     * One MCP tool generated from an operation of an OpenAPI document.
     *
     * @param serviceId ID of the service in lower case
     * @param name      generated name of the tool before prefixing, the name the SAF profile uses
     * @param tool      JSON of the tool as it appears in the aggregated {@code tools/list}, with
     *                  the name {@code <serviceId><separator><name>}
     * @param operation HTTP operation the tool executes (decision F9 of #5108)
     */
    public record GeneratedTool(String serviceId, String name, ObjectNode tool, Operation operation) {
    }

    /**
     * HTTP operation behind a generated tool: the description a {@code tools/call} of the tool is
     * executed with (decision F9 of #5108).
     *
     * @param method     HTTP method of the operation in upper case
     * @param path       path template of the operation as the service expects it (the base path of
     *                   the document included) with the {@code {name}} placeholders of the path
     *                   parameters
     * @param parameters the arguments of the tool as they appear in its {@code inputSchema}
     * @param hasBody    {@code true} when the operation accepts an {@code application/json} body
     */
    public record Operation(String method, String path, List<Parameter> parameters, boolean hasBody) {

        /** Location of a path parameter in the {@code inputSchema} of a generated tool. */
        public static final String LOCATION_PATH = "path";
        /** Location of a query parameter in the {@code inputSchema} of a generated tool. */
        public static final String LOCATION_QUERY = "query";
        /** Location of a header parameter in the {@code inputSchema} of a generated tool. */
        public static final String LOCATION_HEADER = "header";
        /** Location of the JSON request body in the {@code inputSchema} of a generated tool. */
        public static final String LOCATION_BODY = "body";
    }

    /**
     * One argument of a generated tool.
     *
     * @param name     name of the argument in the {@code inputSchema}
     * @param location one of the {@code LOCATION_*} constants of {@link Operation}
     * @param type     JSON schema type declared by the document ({@code string}, {@code integer},
     *                 {@code number}, {@code boolean}, ...), {@code null} when the document
     *                 declares none
     * @param required {@code true} when the argument must be present in a {@code tools/call}
     */
    public record Parameter(String name, String location, String type, boolean required) {
    }

    /**
     * The document cannot be read as an OpenAPI 3.x or Swagger 2.0 document.
     */
    public static class OpenApiDocumentException extends RuntimeException {

        public OpenApiDocumentException(String message) {
            super(message);
        }

    }

    private record ParsedDocument(JsonNode root, boolean swagger2) {
    }

}
