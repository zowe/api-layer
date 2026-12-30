/*
 * This program and the accompanying materials are made available under the terms of the
 * Eclipse Public License v2.0 which accompanies this distribution, and is available at
 * https://www.eclipse.org/legal/epl-v20.html
 *
 * SPDX-License-Identifier: EPL-2.0
 *
 * Copyright Contributors to the Zowe Project.
 */

package org.zowe.apiml.acceptance;

import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.ApplicationContext;
import org.springframework.core.io.Resource;
import org.springframework.core.io.support.PathMatchingResourcePatternResolver;

import java.io.IOException;
import java.io.InputStream;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static io.restassured.RestAssured.given;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.equalTo;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The API ML root URL serves the packaged API Catalog index. The index is resolved on Reactor's JVM-wide
 * {@code boundedElastic} pool through the application context, which pins the application class loader. A
 * worker thread created while an earlier Tomcat web application was running keeps that application's
 * (stopped) class loader, which turned resolving the home page into a 500 with
 * {@code Illegal access: this web application instance has been stopped already} - intermittently, and
 * only when another context happened to have primed the pool first.
 *
 * <p>These tests pin the failure down deterministically instead of relying on that ordering.
 */
@AcceptanceTest
class HomePageTemplateResolutionTest extends AcceptanceTestWithBasePath {

    private static final String CATALOG_INDEX = "classpath:/static/index.html";
    private static final Pattern SCRIPT_SRC = Pattern.compile("src=\"(/[^\"]+\\.js)\"");

    @Autowired
    private ApplicationContext applicationContext;

    @Nested
    class GivenTheHomePageIsRequested {

        @Test
        void thenItIsRendered() throws IOException {
            given()
            .when()
                .get(basePath)
            .then()
                .statusCode(200)
                .contentType(containsString("text/html"))
                // Only the explicit controller mapping sets this header on the index. Spring Boot's own
                // welcome-page fallback serves the same packaged index at / with Spring Security's
                // "no-cache, no-store, max-age=0, must-revalidate", so without this assertion removing the
                // mapping would leave every test green while the framework took over the root URL.
                .header("Cache-Control", equalTo("no-store, must-revalidate, private"))
                .body(containsString("<div id=\"root\">"));

            Resource packaged = applicationContext.getResource(CATALOG_INDEX);
            assertTrue(packaged.exists(), "The API Catalog index has to be packaged on the application class path");
            assertEquals(packaged.getContentAsString(StandardCharsets.UTF_8), index());
        }

        @Test
        void thenTheScriptsItReferencesAreAvailableWithoutASession() {
            Matcher script = SCRIPT_SRC.matcher(index());
            assertTrue(script.find(), "The packaged index has to reference its bundled script");
            String scriptPath = script.group(1);

            given()
            .when()
                .get(basePath + scriptPath)
            .then()
                .statusCode(200)
                .contentType(containsString("javascript"));
        }

        @Test
        void thenOnlyOneIndexIsPackaged() throws IOException {
            Resource[] indexes = new PathMatchingResourcePatternResolver(applicationContext.getClassLoader())
                .getResources("classpath*:static/index.html");

            assertEquals(1, indexes.length, "The application class path has to carry exactly one API Catalog index");
        }

        private String index() {
            return given()
            .when()
                .get(basePath)
            .then()
                .statusCode(200)
                .extract()
                .asString();
        }

    }

    @Nested
    class GivenAStoppedWebApplicationClassLoaderOnTheCallingThread {

        /**
         * Resolving a classpath resource must not depend on the context class loader of the thread doing
         * it, otherwise any thread that outlives a Tomcat web application breaks resource resolution for
         * the rest of the JVM's life.
         */
        @Test
        void whenTheCatalogIndexIsResolved_thenItIsStillFound() {
            var original = Thread.currentThread().getContextClassLoader();
            Thread.currentThread().setContextClassLoader(new StoppedWebApplicationClassLoader(original));
            try {
                assertTrue(
                    applicationContext.getResource(CATALOG_INDEX).exists(),
                    "The Catalog index has to resolve regardless of the calling thread's context class loader"
                );
            } finally {
                Thread.currentThread().setContextClassLoader(original);
            }
        }

    }

    @Nested
    class GivenTheApplicationContext {

        @Test
        void thenItsClassLoaderIsPinnedToTheApplicationClassLoader() {
            assertEquals(
                HomePageTemplateResolutionTest.class.getClassLoader(),
                applicationContext.getClassLoader(),
                "The application context has to resolve its own resources with the application's class loader"
            );
        }

    }

    /**
     * Stands in for {@code org.apache.catalina.loader.WebappClassLoaderBase} of a stopped web
     * application, which rejects every resource lookup from another thread with an
     * {@link IllegalStateException}.
     */
    private static class StoppedWebApplicationClassLoader extends ClassLoader {

        StoppedWebApplicationClassLoader(ClassLoader parent) {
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

        @Override
        public URL findResource(String name) {
            throw new IllegalStateException(
                "Illegal access: this web application instance has been stopped already. Could not load [" + name + "]."
            );
        }

        @Override
        protected Class<?> findClass(String name) throws ClassNotFoundException {
            throw new ClassNotFoundException(name);
        }

        @Override
        public Class<?> loadClass(String name) throws ClassNotFoundException {
            throw new ClassNotFoundException(name);
        }

        @Override
        public String toString() {
            return "StoppedWebApplicationClassLoader";
        }

    }

}
