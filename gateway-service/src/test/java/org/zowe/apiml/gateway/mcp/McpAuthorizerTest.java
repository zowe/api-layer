/*
 * This program and the accompanying materials are made available under the terms of the
 * Eclipse Public License v2.0 which accompanies this distribution, and is available at
 * https://www.eclipse.org/legal/epl-v20.html
 *
 * SPDX-License-Identifier: EPL-2.0
 *
 * Copyright Contributors to the Zowe Project.
 */

package org.zowe.apiml.gateway.mcp;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.security.core.Authentication;
import org.zowe.apiml.gateway.mcp.McpSafProfile.Kind;
import org.zowe.apiml.security.common.auth.saf.SafResourceAccessVerifying;
import org.zowe.apiml.security.common.auth.saf.UnsupportedResourceClassException;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class McpAuthorizerTest {

    private static final String SERVICE_ID = "mcpservice";
    private static final String USER_ID = "USER1";
    private static final String PROFILE = "APIML.MCP.MCPSERVICE.WEATHER";

    private SafResourceAccessVerifying safResourceAccessVerifying;
    private McpAuthorizer authorizer;

    @BeforeEach
    void setUp() {
        safResourceAccessVerifying = mock(SafResourceAccessVerifying.class);
        authorizer = new McpAuthorizer(safResourceAccessVerifying, "ZOWE", "APIML.");
    }

    @Test
    void givenAllowedProfile_whenAuthorized_thenTheMappedUserIsVerifiedAtReadLevel() {
        when(safResourceAccessVerifying.hasSafResourceAccess(any(), eq("ZOWE"), eq(PROFILE), eq("READ")))
            .thenReturn(true);

        assertTrue(authorizer.isAllowed(SERVICE_ID, Kind.TOOL, "weather", USER_ID));

        ArgumentCaptor<Authentication> authentication = ArgumentCaptor.forClass(Authentication.class);
        verify(safResourceAccessVerifying).hasSafResourceAccess(authentication.capture(), eq("ZOWE"), eq(PROFILE), eq("READ"));
        assertEquals(USER_ID, authentication.getValue().getName());
    }

    @Test
    void givenDeniedProfile_whenAuthorized_thenDenied() {
        when(safResourceAccessVerifying.hasSafResourceAccess(any(), anyString(), anyString(), anyString()))
            .thenReturn(false);

        assertFalse(authorizer.isAllowed(SERVICE_ID, Kind.TOOL, "weather", USER_ID));
    }

    @Test
    void givenConfiguredResourceClassAndPrefix_whenAuthorized_thenTheyAreUsed() {
        McpAuthorizer configured = new McpAuthorizer(safResourceAccessVerifying, "OTHER", "CUSTOM.");
        when(safResourceAccessVerifying.hasSafResourceAccess(any(), eq("OTHER"), eq("CUSTOM.MCP.SVC.WEATHER"), eq("READ")))
            .thenReturn(true);

        assertTrue(configured.isAllowed("svc", Kind.TOOL, "weather", USER_ID));
    }

    @Test
    void givenResourceTarget_whenAuthorized_thenResourceProfileIsChecked() {
        when(safResourceAccessVerifying.hasSafResourceAccess(any(), eq("ZOWE"),
            eq("APIML.MCP.MCPSERVICE.RESOURCE.ZOSMF_RESTFILES_DS_X_1"), eq("READ")))
            .thenReturn(true);

        assertTrue(authorizer.isAllowed(SERVICE_ID, Kind.RESOURCE, "zosmf/restfiles/ds?x=1", USER_ID));
    }

    @Test
    void givenMissingUserId_whenAuthorized_thenDeniedWithoutSafCall() {
        assertFalse(authorizer.isAllowed(SERVICE_ID, Kind.TOOL, "weather", null));
        assertFalse(authorizer.isAllowed(SERVICE_ID, Kind.TOOL, "weather", "  "));

        verifyNoInteractions(safResourceAccessVerifying);
    }

    @Test
    void givenMissingTarget_whenAuthorized_thenDeniedWithoutSafCall() {
        assertFalse(authorizer.isAllowed(SERVICE_ID, Kind.TOOL, null, USER_ID));
        assertFalse(authorizer.isAllowed(SERVICE_ID, Kind.TOOL, "  ", USER_ID));
        assertFalse(authorizer.isAllowed(SERVICE_ID, null, "weather", USER_ID));
        assertFalse(authorizer.isAllowed(null, Kind.TOOL, "weather", USER_ID));
        assertFalse(authorizer.isAllowed("  ", Kind.TOOL, "weather", USER_ID));
        assertFalse(authorizer.isAllowed(SERVICE_ID, null, "weather", USER_ID));

        verifyNoInteractions(safResourceAccessVerifying);
    }

    @Test
    void givenProfileLongerThanMaximumLength_whenAuthorized_thenDeniedWithoutSafCall() {
        assertFalse(authorizer.isAllowed(SERVICE_ID, Kind.TOOL, "a".repeat(233), USER_ID));

        verifyNoInteractions(safResourceAccessVerifying);
    }

    @Test
    void givenSafException_whenAuthorized_thenDenied() {
        when(safResourceAccessVerifying.hasSafResourceAccess(any(), anyString(), anyString(), anyString()))
            .thenThrow(new RuntimeException("SAF failure"));

        assertFalse(authorizer.isAllowed(SERVICE_ID, Kind.TOOL, "weather", USER_ID));
    }

    @Test
    void givenUnsupportedResourceClass_whenAuthorized_thenDenied() {
        when(safResourceAccessVerifying.hasSafResourceAccess(any(), anyString(), anyString(), anyString()))
            .thenThrow(new UnsupportedResourceClassException("ZOWE", "unsupported"));

        assertFalse(authorizer.isAllowed(SERVICE_ID, Kind.TOOL, "weather", USER_ID));
    }

}
