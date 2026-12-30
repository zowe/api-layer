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

import org.apache.commons.lang3.StringUtils;
import org.yaml.snakeyaml.LoaderOptions;
import org.yaml.snakeyaml.Yaml;
import org.yaml.snakeyaml.constructor.SafeConstructor;
import org.yaml.snakeyaml.error.Mark;
import org.yaml.snakeyaml.error.YAMLException;
import org.yaml.snakeyaml.nodes.MappingNode;
import org.yaml.snakeyaml.nodes.Node;
import org.yaml.snakeyaml.nodes.NodeTuple;
import org.yaml.snakeyaml.nodes.ScalarNode;
import org.yaml.snakeyaml.nodes.SequenceNode;
import org.yaml.snakeyaml.nodes.Tag;

import java.io.StringReader;
import java.util.ArrayList;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Loader and validator of the YAML policy file of the embedded policy engine (decision G5 of
 * #5108). The file is parsed with the YAML library the Gateway already uses (SnakeYAML) into a
 * {@link McpPolicy}; no regular expression is supported anywhere.
 * <p>
 * The format is:
 * <pre>
 * version: 1
 * defaultEffect: allow | deny          # optional, allow when omitted
 * rules:
 *   - id: &lt;unique, non-blank&gt;
 *     effect: allow | deny
 *     match:                           # optional, every field is a case-insensitive glob
 *       service: &lt;glob&gt;
 *       tool: &lt;glob&gt;
 *       method: &lt;glob&gt;
 *       user: &lt;glob&gt;
 *       agent: "&lt;glob&gt;" | "-"       # "-" matches calls without an agent ID
 *     when:                            # optional, every condition must hold
 *       - pointer: &lt;JSON Pointer&gt;
 *         equals: &lt;text&gt; | glob: &lt;glob&gt; | prefix: &lt;prefix&gt; | absent: true
 * </pre>
 * Every error names the offending rule (or its position) and the line; the first error stops the
 * load so that a broken policy never replaces a working one.
 */
public final class McpPolicyLoader {

    /**
     * Only format version of the policy file.
     */
    public static final int SUPPORTED_VERSION = 1;

    /**
     * Longest compared value of a matcher or a condition.
     */
    public static final int MAX_VALUE_LENGTH = McpPolicyGlob.MAX_COMPARE_LENGTH;

    private static final Set<String> ROOT_FIELDS = Set.of("version", "defaultEffect", "rules");
    private static final Set<String> RULE_FIELDS = Set.of("id", "effect", "match", "when");
    private static final Set<String> MATCH_FIELDS = Set.of("service", "tool", "method", "user", "agent");
    private static final String OPERATOR_EQUALS = "equals";
    private static final String OPERATOR_GLOB = "glob";
    private static final String OPERATOR_PREFIX = "prefix";
    private static final String OPERATOR_ABSENT = "absent";
    private static final String FILE_CONTEXT_PREFIX = "the policy file (line ";
    private static final Set<String> CONDITION_FIELDS = Set.of("pointer", OPERATOR_EQUALS, OPERATOR_GLOB, OPERATOR_PREFIX,
        OPERATOR_ABSENT);
    private static final List<String> OPERATORS = List.of(OPERATOR_EQUALS, OPERATOR_GLOB, OPERATOR_PREFIX, OPERATOR_ABSENT);
    private static final int MAX_CODE_POINTS = 1_048_576;
    private static final int MAX_ALIASES = 50;

    private McpPolicyLoader() {
        throw new IllegalStateException("Utility class");
    }

    /**
     * Loads and validates the content of a policy file. Pure: no I/O.
     *
     * @param content YAML of the policy file
     * @return the policy
     * @throws McpPolicyException when the content is empty, is not valid YAML or does not
     *                            describe a valid policy
     */
    public static McpPolicy load(String content) {
        if (StringUtils.isBlank(content)) {
            throw new McpPolicyException("the policy file is empty");
        }
        Node root = compose(content);
        return parse(root);
    }

    private static Node compose(String content) {
        LoaderOptions options = new LoaderOptions();
        options.setAllowDuplicateKeys(false);
        options.setMaxAliasesForCollections(MAX_ALIASES);
        options.setCodePointLimit(MAX_CODE_POINTS);
        try {
            Iterator<Node> documents = new Yaml(new SafeConstructor(options))
                .composeAll(new StringReader(content))
                .iterator();
            Node root = documents.hasNext() ? documents.next() : null;
            if (root == null) {
                throw new McpPolicyException("the policy file is empty");
            }
            if (documents.hasNext()) {
                throw new McpPolicyException("the policy file contains more than one YAML document");
            }
            return root;
        } catch (YAMLException e) {
            throw new McpPolicyException("the policy file is not valid YAML: " + describe(e), e);
        }
    }

    private static String describe(YAMLException e) {
        String message = StringUtils.defaultString(e.getMessage()).replace('\r', ' ').replace('\n', ' ');
        return message.trim();
    }

    private static String context(Node node) {
        return FILE_CONTEXT_PREFIX + line(node) + ")";
    }

    private static McpPolicy parse(Node rootNode) {
        if (!(rootNode instanceof MappingNode root)) {
            throw new McpPolicyException("the policy file is not a YAML mapping (line " + line(rootNode) + ")");
        }
        String context = context(rootNode);
        Map<String, Node> fields = fields(root, "the policy file");
        requireKnownFields(fields, ROOT_FIELDS, context);
        Node versionNode = fields.get("version");
        if (versionNode == null) {
            throw new McpPolicyException(context + ": missing field 'version'");
        }
        int version = parseVersion(versionNode);
        McpPolicyEffect defaultEffect = parseDefaultEffect(fields.get("defaultEffect"));
        List<McpPolicyRule> rules = parseRules(fields.get("rules"));
        return new McpPolicy(version, defaultEffect, rules);
    }

    private static int parseVersion(Node node) {
        String context = context(node);
        if (!(node instanceof ScalarNode scalar) || !Tag.INT.equals(scalar.getTag())) {
            throw new McpPolicyException(context + ": 'version' must be the integer " + SUPPORTED_VERSION);
        }
        int version;
        try {
            version = Integer.parseInt(scalar.getValue());
        } catch (NumberFormatException e) {
            version = -1;
        }
        if (version != SUPPORTED_VERSION) {
            throw new McpPolicyException(context + ": unsupported version '" + scalar.getValue()
                + "', expected " + SUPPORTED_VERSION);
        }
        return version;
    }

    private static McpPolicyEffect parseDefaultEffect(Node node) {
        if (node == null) {
            return McpPolicyEffect.ALLOW;
        }
        String context = context(node);
        String value = stringValue(node, context, "'defaultEffect'");
        McpPolicyEffect effect = McpPolicyEffect.parse(value);
        if (effect == null) {
            throw new McpPolicyException(context + ": unknown defaultEffect '" + value
                + "', expected 'allow' or 'deny'");
        }
        return effect;
    }

    private static List<McpPolicyRule> parseRules(Node node) {
        if (node == null) {
            return List.of();
        }
        if (!(node instanceof SequenceNode sequence)) {
            throw new McpPolicyException(context(node) + ": 'rules' must be a list of rules");
        }
        List<McpPolicyRule> rules = new ArrayList<>();
        Set<String> ids = new LinkedHashSet<>();
        int index = 0;
        for (Node item : sequence.getValue()) {
            index++;
            rules.add(parseRule(item, index, ids));
        }
        return rules;
    }

    private static McpPolicyRule parseRule(Node node, int index, Set<String> ids) {
        String label = "rule #" + index;
        if (!(node instanceof MappingNode mapping)) {
            throw new McpPolicyException(label + " (line " + line(node) + "): the rule is not a mapping");
        }
        Map<String, Node> fields = fields(mapping, label);
        String id = ruleId(fields.get("id"), node, label);
        String context = "rule '" + id + "' (line " + line(node) + ")";
        requireKnownFields(fields, RULE_FIELDS, context);
        if (!ids.add(id)) {
            throw new McpPolicyException(context + ": duplicate id '" + id + "'");
        }
        Node effectNode = fields.get("effect");
        if (effectNode == null) {
            throw new McpPolicyException(context + ": missing field 'effect'");
        }
        String effectValue = stringValue(effectNode, context, "'effect'");
        McpPolicyEffect effect = McpPolicyEffect.parse(effectValue);
        if (effect == null) {
            throw new McpPolicyException(context + ": unknown effect '" + effectValue
                + "', expected 'allow' or 'deny'");
        }
        McpPolicyMatch match = parseMatch(fields.get("match"), context);
        List<McpPolicyCondition> conditions = parseConditions(fields.get("when"), context);
        return new McpPolicyRule(id, effect, match, conditions);
    }

    private static String ruleId(Node node, Node ruleNode, String label) {
        String context = label + " (line " + line(ruleNode) + ")";
        if (node == null) {
            throw new McpPolicyException(context + ": missing field 'id'");
        }
        String id = stringValue(node, context, "'id'");
        if (StringUtils.isBlank(id)) {
            throw new McpPolicyException(context + ": missing field 'id'");
        }
        return id;
    }

    private static McpPolicyMatch parseMatch(Node node, String context) {
        if (node == null) {
            return McpPolicyMatch.ANY;
        }
        if (!(node instanceof MappingNode mapping)) {
            throw new McpPolicyException(context + ": 'match' must be a mapping");
        }
        Map<String, Node> fields = fields(mapping, context + ", 'match'");
        for (String name : fields.keySet()) {
            if (!MATCH_FIELDS.contains(name)) {
                throw new McpPolicyException(context + ": unknown match field '" + name + "'");
            }
        }
        return new McpPolicyMatch(
            globValue(fields.get("service"), context, "match field 'service'"),
            globValue(fields.get("tool"), context, "match field 'tool'"),
            globValue(fields.get("method"), context, "match field 'method'"),
            globValue(fields.get("user"), context, "match field 'user'"),
            globValue(fields.get("agent"), context, "match field 'agent'")
        );
    }

    private static String globValue(Node node, String context, String name) {
        if (node == null) {
            return null;
        }
        String value = stringValue(node, context, name);
        if (value.length() > MAX_VALUE_LENGTH) {
            throw new McpPolicyException(context + ": " + name + " is longer than " + MAX_VALUE_LENGTH
                + " characters");
        }
        return value;
    }

    private static List<McpPolicyCondition> parseConditions(Node node, String context) {
        if (node == null) {
            return List.of();
        }
        if (!(node instanceof SequenceNode sequence)) {
            throw new McpPolicyException(context + ": 'when' must be a list of conditions");
        }
        List<McpPolicyCondition> conditions = new ArrayList<>();
        int index = 0;
        for (Node item : sequence.getValue()) {
            index++;
            conditions.add(parseCondition(item, context + ", condition #" + index));
        }
        return conditions;
    }

    private static McpPolicyCondition parseCondition(Node node, String context) {
        if (!(node instanceof MappingNode mapping)) {
            throw new McpPolicyException(context + ": the condition is not a mapping");
        }
        Map<String, Node> fields = fields(mapping, context);
        for (String name : fields.keySet()) {
            if (!CONDITION_FIELDS.contains(name)) {
                throw new McpPolicyException(context + ": unknown field '" + name + "'");
            }
        }
        Node pointerNode = fields.get("pointer");
        if (pointerNode == null) {
            throw new McpPolicyException(context + ": missing field 'pointer'");
        }
        String pointer = stringValue(pointerNode, context, "'pointer'");
        try {
            McpPolicyCondition.pointerSegments(pointer);
        } catch (IllegalArgumentException e) {
            throw new McpPolicyException(context + ": " + e.getMessage());
        }
        List<String> operators = new ArrayList<>();
        for (String name : OPERATORS) {
            if (fields.containsKey(name)) {
                operators.add(name);
            }
        }
        if (operators.size() != 1) {
            throw new McpPolicyException(context + ": exactly one of equals, glob, prefix, absent is required");
        }
        String operatorName = operators.get(0);
        if (OPERATOR_ABSENT.equals(operatorName)) {
            if (!booleanValue(fields.get(operatorName), context, "'absent'")) {
                throw new McpPolicyException(context + ": 'absent' must be true");
            }
            return new McpPolicyCondition(McpPolicyCondition.Operator.ABSENT, pointer, null);
        }
        String value = stringValue(fields.get(operatorName), context, "the value of '" + operatorName + "'");
        if (value.length() > MAX_VALUE_LENGTH) {
            throw new McpPolicyException(context + ": '" + operatorName + "' is longer than " + MAX_VALUE_LENGTH
                + " characters");
        }
        return new McpPolicyCondition(operator(operatorName), pointer, value);
    }

    private static McpPolicyCondition.Operator operator(String name) {
        switch (name) {
            case OPERATOR_EQUALS:
                return McpPolicyCondition.Operator.EQUALS;
            case OPERATOR_GLOB:
                return McpPolicyCondition.Operator.GLOB;
            case OPERATOR_PREFIX:
                return McpPolicyCondition.Operator.PREFIX;
            default:
                throw new IllegalStateException("Unknown policy operator '" + name + "'");
        }
    }

    private static Map<String, Node> fields(MappingNode mapping, String context) {
        Map<String, Node> fields = new LinkedHashMap<>();
        for (NodeTuple tuple : mapping.getValue()) {
            Node keyNode = tuple.getKeyNode();
            if (!(keyNode instanceof ScalarNode)) {
                throw new McpPolicyException(context + ": a field name is not a scalar");
            }
            String name = ((ScalarNode) keyNode).getValue();
            if (fields.containsKey(name)) {
                throw new McpPolicyException(context + " (line " + line(keyNode) + "): duplicate field '"
                    + name + "'");
            }
            fields.put(name, tuple.getValueNode());
        }
        return fields;
    }

    private static void requireKnownFields(Map<String, Node> fields, Set<String> known, String context) {
        for (String name : fields.keySet()) {
            if (!known.contains(name)) {
                throw new McpPolicyException(context + ": unknown field '" + name + "'");
            }
        }
    }

    private static String stringValue(Node node, String context, String name) {
        if (!(node instanceof ScalarNode scalar) || !Tag.STR.equals(scalar.getTag())) {
            throw new McpPolicyException(context + ": " + name + " must be a string");
        }
        return scalar.getValue();
    }

    private static boolean booleanValue(Node node, String context, String name) {
        if (!(node instanceof ScalarNode scalar) || !Tag.BOOL.equals(scalar.getTag())) {
            throw new McpPolicyException(context + ": " + name + " must be true or false");
        }
        String value = scalar.getValue();
        if ("true".equalsIgnoreCase(value)) {
            return true;
        }
        if ("false".equalsIgnoreCase(value)) {
            return false;
        }
        throw new McpPolicyException(context + ": " + name + " must be true or false");
    }

    private static int line(Node node) {
        Mark mark = node.getStartMark();
        return (mark == null) ? 0 : mark.getLine() + 1;
    }

}
