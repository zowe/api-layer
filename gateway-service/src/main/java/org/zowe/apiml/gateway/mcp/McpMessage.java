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

import java.util.Objects;

/**
 * Immutable view of one parsed JSON-RPC 2.0 message observed on a POST request to an
 * MCP-enabled service, together with the MCP transport context of the request that carried it.
 *
 * @param kind            kind of the message
 * @param method          JSON-RPC method of a request or notification, {@code null} for a response
 * @param rawId           JSON value of the request id (a quoted string, a number or {@code null}
 *                        as JSON text), {@code null} when the message has no id (notification)
 * @param toolName        value of {@code params.name} of a {@code tools/call} request,
 *                        {@code null} when the message is not a {@code tools/call} request or has no name
 * @param sessionId       value of the {@value #SESSION_ID_HEADER} request header, {@code null} when absent
 * @param protocolVersion value of the {@value #PROTOCOL_VERSION_HEADER} request header, {@code null} when absent
 * @param cursor          value of {@code params.cursor} of a {@code tools/list} request, {@code null}
 *                        when absent or when the message is not a {@code tools/list} request
 * @param target          target the request is authorized against (see {@link McpTarget}),
 *                        {@code null} when the method is not authorized (for example
 *                        {@code resources/unsubscribe} or {@code completion/complete} for a
 *                        resource reference). A {@code tools/call} message always carries its
 *                        tool as the target.
 */
public record McpMessage(
    Kind kind,
    String method,
    String rawId,
    String toolName,
    String sessionId,
    String protocolVersion,
    String cursor,
    McpTarget target
) {

    /**
     * Creates a message without an explicit authorization target; a {@code tools/call} message
     * gets its tool name as the target.
     */
    public McpMessage(
        Kind kind,
        String method,
        String rawId,
        String toolName,
        String sessionId,
        String protocolVersion,
        String cursor
    ) {
        this(kind, method, rawId, toolName, sessionId, protocolVersion, cursor, null);
    }

    /**
     * Creates a message without a pagination cursor and without an explicit authorization target.
     */
    public McpMessage(
        Kind kind,
        String method,
        String rawId,
        String toolName,
        String sessionId,
        String protocolVersion
    ) {
        this(kind, method, rawId, toolName, sessionId, protocolVersion, null);
    }

    /**
     * Attribute of the exchange holding the parsed {@link McpMessage} of the request.
     */
    public static final String EXCHANGE_ATTRIBUTE = McpMessage.class.getName();

    /**
     * Request header carrying the MCP session id.
     */
    public static final String SESSION_ID_HEADER = "Mcp-Session-Id";

    /**
     * Request header carrying the version of the MCP protocol the client negotiates.
     */
    public static final String PROTOCOL_VERSION_HEADER = "MCP-Protocol-Version";

    public McpMessage {
        Objects.requireNonNull(kind, "kind");
        if ((target == null) && McpMessageParser.METHOD_TOOLS_CALL.equals(method)) {
            target = new McpTarget(McpSafProfile.Kind.TOOL, toolName);
        }
    }

    /**
     * @return {@code true} when the message is a request (it has a method and an id)
     */
    public boolean isRequest() {
        return kind == Kind.REQUEST;
    }

    /**
     * @return {@code true} when the message is a notification (it has a method and no id)
     */
    public boolean isNotification() {
        return kind == Kind.NOTIFICATION;
    }

    /**
     * @return {@code true} when the message is a response (it has no method)
     */
    public boolean isResponse() {
        return kind == Kind.RESPONSE;
    }

    /**
     * @param sessionId       value of the session id request header, may be {@code null}
     * @param protocolVersion value of the MCP protocol version request header, may be {@code null}
     * @return copy of this message delivered with the given transport headers
     */
    public McpMessage withDelivery(String sessionId, String protocolVersion) {
        return new McpMessage(kind, method, rawId, toolName, sessionId, protocolVersion, cursor, target);
    }

    /**
     * Kind of a JSON-RPC 2.0 message.
     */
    public enum Kind {
        /** Request: a method and an id. */
        REQUEST,
        /** Notification: a method and no id. */
        NOTIFICATION,
        /** Response: a result or an error with the id of the request. */
        RESPONSE
    }

}
