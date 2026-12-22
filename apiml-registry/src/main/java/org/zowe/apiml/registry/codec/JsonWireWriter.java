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

import com.fasterxml.jackson.core.JsonFactory;
import com.fasterxml.jackson.core.JsonGenerator;
import org.zowe.apiml.registry.model.DataCenterInfo;
import org.zowe.apiml.registry.model.PortInfo;

import java.io.IOException;
import java.io.StringWriter;
import java.util.Map;

/** JSON, via Jackson's streaming generator. */
final class JsonWireWriter implements WireWriter {

    private final StringWriter out;
    private final JsonGenerator generator;

    JsonWireWriter(JsonFactory factory) throws IOException {
        this.out = new StringWriter();
        this.generator = factory.createGenerator(out);
    }

    /**
     * Writes into a generator someone else owns.
     * <p>
     * Used by the Jackson module, so that a {@code ServiceInstance} nested inside an unrelated response body
     * is encoded by this codec rather than by Jackson's bean introspection - which cannot see the model's
     * accessors and would otherwise emit an empty object.
     */
    JsonWireWriter(JsonGenerator generator) {
        this.out = null;
        this.generator = generator;
    }

    @Override
    public void beginObject(String name) throws IOException {
        if (name == null) {
            generator.writeStartObject();
        } else {
            generator.writeObjectFieldStart(name);
        }
    }

    @Override
    public void endObject(String name) throws IOException {
        generator.writeEndObject();
    }

    @Override
    public void optionalString(String name, String value) throws IOException {
        if (value != null) {
            generator.writeStringField(name, value);
        }
    }

    @Override
    public void number(String name, long value) throws IOException {
        generator.writeNumberField(name, value);
    }

    @Override
    public void bool(String name, boolean value) throws IOException {
        generator.writeBooleanField(name, value);
    }

    @Override
    public void port(String name, PortInfo port) throws IOException {
        generator.writeObjectFieldStart(name);
        generator.writeNumberField(WireConstants.PORT_VALUE_KEY, port.port());
        // Deliberately a string, not a boolean - Eureka encodes the flag as "true"/"false".
        generator.writeStringField(WireConstants.PORT_ENABLED_KEY, Boolean.toString(port.enabled()));
        generator.writeEndObject();
    }

    @Override
    public void dataCenterInfo(DataCenterInfo dataCenterInfo) throws IOException {
        generator.writeObjectFieldStart("dataCenterInfo");
        generator.writeStringField(WireConstants.TYPE_DISCRIMINATOR_JSON, WireConstants.DATA_CENTER_INFO_CLASS);
        generator.writeStringField("name", dataCenterInfo.name().wireName());
        generator.writeEndObject();
    }

    @Override
    public void metadata(Map<String, String> metadata) throws IOException {
        generator.writeObjectFieldStart("metadata");
        if (metadata == null || metadata.isEmpty()) {
            generator.writeStringField(WireConstants.TYPE_DISCRIMINATOR_JSON, WireConstants.EMPTY_METADATA_CLASS);
        } else {
            for (Map.Entry<String, String> entry : metadata.entrySet()) {
                generator.writeStringField(entry.getKey(), entry.getValue());
            }
        }
        generator.writeEndObject();
    }

    @Override
    public void beginArray(String name) throws IOException {
        generator.writeArrayFieldStart(name);
    }

    @Override
    public void endArray() throws IOException {
        generator.writeEndArray();
    }

    @Override
    public void beginArrayElement(String name) throws IOException {
        generator.writeStartObject();
    }

    @Override
    public void endArrayElement(String name) throws IOException {
        generator.writeEndObject();
    }

    @Override
    public boolean metadataBeforeTimestamps() {
        return false;
    }

    @Override
    public String result() throws IOException {
        if (out == null) {
            throw new IllegalStateException("This writer wraps a caller-owned generator and produces no string");
        }
        generator.flush();
        return out.toString();
    }

    @Override
    public void close() throws IOException {
        // Only close a generator we created; closing a borrowed one would truncate the caller's document.
        if (out != null) {
            generator.close();
        }
    }

}
