/*
 * This program and the accompanying materials are made available under the terms of the
 * Eclipse Public License v2.0 which accompanies this distribution, and is available at
 * https://www.eclipse.org/legal/epl-v20.html
 *
 * SPDX-License-Identifier: EPL-2.0
 *
 * Copyright Contributors to the Zowe Project.
 */

package org.zowe.apiml.product.logging;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

class LogSanitizerTest {

    @Test
    void givenNull_thenTheTextNullIsReturned() {
        assertEquals("null", LogSanitizer.of(null));
    }

    @Test
    void givenTextWithoutControlCharacters_thenItIsNotChanged() {
        assertEquals("GATEWAY:localhost:10010", LogSanitizer.of("GATEWAY:localhost:10010"));
    }

    @Test
    void givenLineBreaksAndControlCharacters_thenEachRunBecomesOneSpace() {
        assertEquals("a b c d e f g", LogSanitizer.of("a\r\nb\nc\rd\te\u0000f\u2028g"));
    }

}
