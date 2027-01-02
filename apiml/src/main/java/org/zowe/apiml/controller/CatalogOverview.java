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

/**
 * Public, read-only summary of the running API ML, shown before a user signs in.
 *
 * <p>Every field is an observation made when the overview is requested, not a stored value: a reading the
 * application cannot make is {@code null} instead of a guess. {@code instanceCount} is {@code 0} for a
 * successful discovery lookup that found no instance and {@code null} when the lookup itself failed;
 * {@code authenticationReady} is {@code null} when the authentication provider could not be asked;
 * {@code apiMl} and {@code zowe} are {@code null} when the respective version is unknown, and the
 * {@code build} inside them is {@code null} when no build number is available.
 *
 * @param authenticationReady whether the authentication service can authenticate users right now
 * @param instanceCount number of registered API ML instances, or {@code null} when unknown
 * @param apiMl API ML version and build, or {@code null} when unknown
 * @param zowe Zowe version and build, or {@code null} when not available
 */
public record CatalogOverview(
    Boolean authenticationReady,
    Integer instanceCount,
    BuildInfo apiMl,
    BuildInfo zowe
) {

    /**
     * Version and build number of a product.
     *
     * @param version the product version
     * @param build the build number, or {@code null} when missing
     */
    public record BuildInfo(String version, String build) {
    }

}
