/*
 * This program and the accompanying materials are made available under the terms of the
 * Eclipse Public License v2.0 which accompanies this distribution, and is available at
 * https://www.eclipse.org/legal/epl-v20.html
 *
 * SPDX-License-Identifier: EPL-2.0
 *
 * Copyright Contributors to the Zowe Project.
 */

package org.zowe.apiml.registry.codec;

import org.zowe.apiml.registry.model.DataCenterInfo;
import org.zowe.apiml.registry.model.PortInfo;

import java.io.IOException;
import java.util.Map;

/**
 * The primitives the two syntaxes differ on.
 * <p>
 * Everything about <em>which</em> fields are written and in <em>what order</em> lives in {@link RegistryCodec};
 * this interface only covers how a single value is spelled. Keeping the ordering in one place matters because the
 * order is byte-compared against golden fixtures - duplicating it per syntax would guarantee they eventually drift.
 * <p>
 * Implementations: {@link JsonWireWriter} and {@link XmlWireWriter}.
 */
interface WireWriter extends AutoCloseable {

    void beginObject(String name) throws IOException;

    /** {@code name} is required by XML to emit the closing tag; JSON ignores it. */
    void endObject(String name) throws IOException;

    /** Writes a string field, or nothing at all when {@code value} is null. */
    void optionalString(String name, String value) throws IOException;

    void number(String name, long value) throws IOException;

    void bool(String name, boolean value) throws IOException;

    /** A port plus its enabled flag - an object in JSON, element text with an attribute in XML. */
    void port(String name, PortInfo port) throws IOException;

    void dataCenterInfo(DataCenterInfo dataCenterInfo) throws IOException;

    void metadata(Map<String, String> metadata) throws IOException;

    void beginArray(String name) throws IOException;

    void endArray() throws IOException;

    /** Starts an element/object that is a member of the enclosing array. */
    void beginArrayElement(String name) throws IOException;

    void endArrayElement(String name) throws IOException;

    /**
     * Where {@code metadata} falls in the field order.
     * <p>
     * This is the single structural difference between the two syntaxes: XML emits metadata immediately after
     * {@code isCoordinatingDiscoveryServer}, JSON emits it last, after {@code securePort}. Verified against the
     * instance-all-fields fixtures.
     */
    boolean metadataBeforeTimestamps();

    String result() throws IOException;

    @Override
    void close() throws IOException;

}
