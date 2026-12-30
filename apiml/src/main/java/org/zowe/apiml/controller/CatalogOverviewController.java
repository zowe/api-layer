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
import lombok.RequiredArgsConstructor;
import org.springframework.http.CacheControl;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import reactor.core.publisher.Mono;
import reactor.core.scheduler.Schedulers;

/**
 * Public, read-only view of the running API ML: the information the API Catalog overview shows before a
 * user signs in. It exposes nothing that is not already on the public home page.
 *
 * <p>The discovery lookup behind the overview blocks, so it runs on a worker thread instead of the event
 * loop. The response is never cached, because readiness changes while the process runs.
 */
@Hidden
@RestController
@RequestMapping("/apicatalog/api/v1")
@RequiredArgsConstructor
public class CatalogOverviewController {

    private final CatalogOverviewService overviewService;

    @GetMapping(value = "/overview", produces = MediaType.APPLICATION_JSON_VALUE)
    public Mono<ResponseEntity<CatalogOverview>> overview() {
        return Mono.fromCallable(overviewService::overview)
            .subscribeOn(Schedulers.boundedElastic())
            .map(overview -> ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(overview));
    }

}
