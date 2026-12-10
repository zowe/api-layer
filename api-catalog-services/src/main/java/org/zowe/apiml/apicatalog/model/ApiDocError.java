/*
 * This program and the accompanying materials are made available under the terms of the
 * Eclipse Public License v2.0 which accompanies this distribution, and is available at
 * https://www.eclipse.org/legal/epl-v20.html
 *
 * SPDX-License-Identifier: EPL-2.0
 *
 * Copyright Contributors to the Zowe Project.
 */

package org.zowe.apiml.apicatalog.model;

import com.fasterxml.jackson.annotation.JsonInclude;
import io.swagger.v3.oas.annotations.media.Schema;
import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.io.Serializable;

/**
 * Why the API documentation of a service could not be retrieved, in a form the API Catalog UI can show to the user.
 * <p>
 * Every field is authored text taken from the message catalog, keyed by a documented message number. The text of the
 * underlying exception is deliberately absent: it can carry internal host names and file paths. That text is written
 * to the API Catalog log instead, under the same {@code messageInstanceId}, which is how an administrator correlates
 * what the UI shows with what the log holds.
 */
@Data
@NoArgsConstructor
@AllArgsConstructor
@JsonInclude(JsonInclude.Include.NON_EMPTY)
public class ApiDocError implements Serializable {

    private static final long serialVersionUID = 7554371921913061420L;

    @Schema(description = "The message number, including the type suffix, for example ZWEAC107W")
    private String messageNumber;

    @Schema(description = "The message key, for example org.zowe.apiml.apicatalog.apiDocTlsNotTrusted")
    private String messageKey;

    @Schema(description = "A readable summary of what happened")
    private String messageContent;

    @Schema(description = "Why the API documentation could not be retrieved")
    private String messageReason;

    @Schema(description = "What to do to resolve it")
    private String messageAction;

    @Schema(description = "Correlates this message with the underlying error in the API Catalog log")
    private String messageInstanceId;

}
