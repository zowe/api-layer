/*
 * This program and the accompanying materials are made available under the terms of the
 * Eclipse Public License v2.0 which accompanies this distribution, and is available at
 * https://www.eclipse.org/legal/epl-v20.html
 *
 * SPDX-License-Identifier: EPL-2.0
 *
 * Copyright Contributors to the Zowe Project.
 */

package org.zowe.apiml.controller;

import org.junit.jupiter.api.Test;
import org.springframework.context.ApplicationContext;
import org.springframework.context.support.GenericApplicationContext;
import org.springframework.core.io.ClassPathResource;
import org.springframework.core.io.Resource;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.server.ResponseStatusException;
import reactor.test.StepVerifier;

import java.io.IOException;
import java.io.InputStream;
import java.net.URL;
import java.nio.charset.StandardCharsets;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class ApimlHomepageControllerTest {

    private static ApplicationContext applicationContext() {
        GenericApplicationContext applicationContext = new GenericApplicationContext();
        applicationContext.setClassLoader(ApimlHomepageControllerTest.class.getClassLoader());
        return applicationContext;
    }

    @Test
    void whenTheIndexIsPackaged_thenItIsServedAsHtml() throws IOException {
        ApimlHomepageController controller = new ApimlHomepageController(applicationContext());

        ResponseEntity<byte[]> response = controller.home().block();

        assertNotNull(response);
        assertEquals(HttpStatus.OK, response.getStatusCode());
        assertEquals("text/html;charset=UTF-8", response.getHeaders().getContentType().toString());
        assertEquals("no-store, must-revalidate, private", response.getHeaders().getCacheControl());

        Resource packaged = applicationContext().getResource(ApimlHomepageController.CATALOG_INDEX);
        assertTrue(packaged.exists(), "The API Catalog index has to be on the application class path");
        String body = new String(response.getBody(), StandardCharsets.UTF_8);
        assertEquals(packaged.getContentAsString(StandardCharsets.UTF_8), body);
        assertTrue(body.contains("<div id=\"root\">"), "The body has to be the API Catalog single-page application");
    }

    @Test
    void whenTheIndexIsNotPackaged_thenTheRequestFailsAsAServerError() {
        ApplicationContext applicationContext = mock(ApplicationContext.class);
        when(applicationContext.getResource(ApimlHomepageController.CATALOG_INDEX))
            .thenReturn(new ClassPathResource("static/no-such-index.html", getClass().getClassLoader()));
        ApimlHomepageController controller = new ApimlHomepageController(applicationContext);

        StepVerifier.create(controller.home())
            .expectErrorSatisfies(error -> {
                assertTrue(error instanceof ResponseStatusException, "was " + error.getClass());
                assertEquals(HttpStatus.INTERNAL_SERVER_ERROR, ((ResponseStatusException) error).getStatusCode());
            })
            .verify();
    }

    @Test
    void whenTheCallingThreadCarriesAStoppedClassLoader_thenTheIndexIsStillResolved() {
        ClassLoader original = Thread.currentThread().getContextClassLoader();
        Thread.currentThread().setContextClassLoader(new StoppedClassLoader(original));
        try {
            // Driven on this thread on purpose: a worker thread's context class loader is fixed when its
            // pool creates it, so this is the only way to put a stopped loader behind the resolution.
            ResponseEntity<byte[]> response = new ApimlHomepageController(applicationContext()).catalogIndex();

            assertNotNull(response);
            assertEquals(HttpStatus.OK, response.getStatusCode());
            assertTrue(response.getBody().length > 0);
        } finally {
            Thread.currentThread().setContextClassLoader(original);
        }
    }

    /**
     * Stands in for the class loader of a stopped web application, which rejects every resource lookup from
     * another thread.
     */
    private static class StoppedClassLoader extends ClassLoader {

        StoppedClassLoader(ClassLoader parent) {
            super(parent);
        }

        @Override
        public URL getResource(String name) {
            throw new IllegalStateException(
                "Illegal access: this web application instance has been stopped already. Could not load [" + name + "]."
            );
        }

        @Override
        public InputStream getResourceAsStream(String name) {
            throw new IllegalStateException(
                "Illegal access: this web application instance has been stopped already. Could not load [" + name + "]."
            );
        }

    }

}
