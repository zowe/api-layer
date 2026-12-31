/*
 * This program and the accompanying materials are made available under the terms of the
 * Eclipse Public License v2.0 which accompanies this distribution, and is available at
 * https://www.eclipse.org/legal/epl-v20.html
 *
 * SPDX-License-Identifier: EPL-2.0
 *
 * Copyright Contributors to the Zowe Project.
 */

package org.zowe.registrytest;

import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

/**
 * Test double for the modulith's catch-all advice ({@code ApimlExceptionHandler}): it answers 500 for every exception
 * no earlier advice claimed. Lives outside {@code org.zowe.apiml} on purpose - the acceptance test context component
 * scans that package and must not pick this advice up.
 */
@RestControllerAdvice
public class GenericExceptionAdvice {

    @ExceptionHandler(Exception.class)
    public ResponseEntity<String> handleGeneric(Exception exception) {
        return ResponseEntity.status(500).body("handled by the generic advice: " + exception.getClass().getSimpleName());
    }

}
