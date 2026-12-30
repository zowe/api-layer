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

import org.junit.jupiter.api.Test;
import org.zowe.apiml.registry.model.Applications;
import org.zowe.apiml.registry.model.PortInfo;
import org.zowe.apiml.registry.model.ServiceInstance;

import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Lenient decoding branches in the wire mapper: port shapes that are not the canonical object, metadata that
 * contains the encoding discriminators or nested non-text nodes, and missing or unparseable optional fields.
 */
class WireMapperTest {

    private final RegistryCodec codec = new RegistryCodec();

    @Test
    void readsCountryIdOnlyWhenItCarriesText() {
        ServiceInstance numeric = codec.decodeInstance(
            "{\"instance\":{\"instanceId\":\"i\",\"countryId\":\"5\"}}");
        assertEquals(5, numeric.countryId());

        ServiceInstance emptyXml = codec.decodeInstance(
            "<instance><instanceId>i</instanceId><countryId/></instance>");
        assertEquals(ServiceInstance.DEFAULT_COUNTRY_ID, emptyXml.countryId());
        assertEquals(ServiceInstance.DEFAULT_COUNTRY_ID,
            codec.decodeInstance("{\"instance\":{\"instanceId\":\"i\"}}").countryId());
    }

    @Test
    void readsPortsInObjectElementAndBareNumberShapes() {
        ServiceInstance invalidNumber = codec.decodeInstance(
            "{\"instance\":{\"instanceId\":\"i\",\"port\":{\"$\":\"not-a-number\",\"@enabled\":\"true\"}}}");
        assertEquals(PortInfo.DEFAULT_PORT, invalidNumber.port().port());
        assertTrue(invalidNumber.port().enabled(), "the declared flag still enables the defaulted port");

        ServiceInstance blankNumber = codec.decodeInstance(
            "{\"instance\":{\"instanceId\":\"i\",\"port\":{\"$\":\"  \",\"@enabled\":\"false\"}}}");
        assertEquals(PortInfo.DEFAULT_PORT, blankNumber.port().port());
        assertEquals(false, blankNumber.port().enabled());

        ServiceInstance emptyObject = codec.decodeInstance(
            "{\"instance\":{\"instanceId\":\"i\",\"port\":{}}}");
        assertEquals(PortInfo.DEFAULT_PORT, emptyObject.port().port());
        assertEquals(false, emptyObject.port().enabled(), "no value and no flag means a disabled default");

        ServiceInstance xml = codec.decodeInstance(
            "<instance><instanceId>i</instanceId><port enabled=\"true\">9090</port></instance>");
        assertEquals(new PortInfo(9090, true), xml.port());
    }

    @Test
    void metadataIgnoresDiscriminatorsAndNestedNonTextValues() {
        ServiceInstance fromJson = codec.decodeInstance("""
            {"instance":{"instanceId":"i","metadata":{
              "plain":"v",
              "nested":{"x":"y"},
              "@class":"java.util.Collections$EmptyMap"
            }}}""");
        assertEquals(Map.of("plain", "v"), fromJson.metadata(),
            "a nested object is not a metadata entry; the encoding discriminator is not a key");

        ServiceInstance fromXml = codec.decodeInstance("""
            <instance><instanceId>i</instanceId>
              <metadata class="java.util.Collections$EmptyMap"/>
            </instance>""");
        assertTrue(fromXml.metadata().isEmpty(),
            "the XML type discriminator on metadata must not become a metadata entry");

        ServiceInstance xmlMetadata = codec.decodeInstance("""
            <instance><instanceId>i</instanceId>
              <metadata><a>1</a><b>2</b></metadata>
            </instance>""");
        assertEquals(Map.of("a", "1", "b", "2"), xmlMetadata.metadata());
    }

    @Test
    void parsesTheVersionOnlyWhenItIsANumber() {
        Applications invalid = codec.decodeApplications("""
            {"applications":{"versions__delta":"not-a-number","apps__hashcode":"H"}}""");
        assertNull(invalid.version());
        assertEquals("H", invalid.appsHashCode());
        assertTrue(invalid.empty());

        Applications blank = codec.decodeApplications("""
            {"applications":{"versions__delta":"   ","apps__hashcode":"H"}}""");
        assertNull(blank.version());

        Applications absent = codec.decodeApplications("{\"applications\":{}}");
        assertNull(absent.version());
        assertEquals("", absent.appsHashCode(), "an absent hash is reported as the empty string");

        Applications valid = codec.decodeApplications("""
            {"applications":{"versions__delta":"12","apps__hashcode":"H"}}""");
        assertEquals(12L, valid.version());
    }
}
