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

import io.swagger.v3.oas.annotations.Hidden;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import org.springframework.context.ApplicationContext;
import org.springframework.core.io.Resource;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;
import reactor.core.publisher.Mono;
import reactor.core.scheduler.Schedulers;

import java.io.IOException;
import java.nio.charset.StandardCharsets;

/**
 * Main page for API ML: serves the packaged API Catalog single-page application at the root URL.
 *
 * <p>Only the root URL is mapped here. Gateway routes, missing assets and API errors keep their own
 * handlers, so nothing other than the application shell is answered with HTML.
 */
@Tag(name = "Home page")
@RestController
@RequiredArgsConstructor
public class ApimlHomepageController {

    /** Class path location of the built API Catalog index, packaged with the API Catalog module. */
    static final String CATALOG_INDEX = "classpath:/static/index.html";

    private static final MediaType TEXT_HTML_UTF8 = new MediaType(MediaType.TEXT_HTML, StandardCharsets.UTF_8);

    private final ApplicationContext applicationContext;

    @Hidden
    @GetMapping(value = "/", produces = MediaType.TEXT_HTML_VALUE)
    public Mono<ResponseEntity<byte[]>> home() {
        return Mono.fromCallable(this::catalogIndex)
            .subscribeOn(Schedulers.boundedElastic());
    }

    /**
     * Resolves the index through the application context, which resolves with the application's own class
     * loader. Reading it through the calling thread's context class loader is not safe: a worker thread
     * created while an earlier web application was running still carries that stopped application's class
     * loader.
     *
     * <p>Package-private so that a test can drive the resolution on a thread whose context class loader is
     * a stopped one.
     */
    ResponseEntity<byte[]> catalogIndex() {
        Resource index = applicationContext.getResource(CATALOG_INDEX);
        if (!index.exists()) {
            throw new ResponseStatusException(HttpStatus.INTERNAL_SERVER_ERROR, "The API Catalog index is not available");
        }
        try {
            return ResponseEntity.ok()
                .contentType(TEXT_HTML_UTF8)
                .cacheControl(CacheControl.noStore().cachePrivate().mustRevalidate())
                .body(index.getContentAsByteArray());
        } catch (IOException e) {
            throw new ResponseStatusException(HttpStatus.INTERNAL_SERVER_ERROR, "The API Catalog index cannot be read", e);
        }
    }

}
