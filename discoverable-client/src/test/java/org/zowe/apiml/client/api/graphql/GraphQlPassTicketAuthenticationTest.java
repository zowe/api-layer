/*
 * This program and the accompanying materials are made available under the terms of the
 * Eclipse Public License v2.0 which accompanies this distribution, and is available at
 * https://www.eclipse.org/legal/epl-v20.html
 *
 * SPDX-License-Identifier: EPL-2.0
 *
 * Copyright Contributors to the Zowe Project.
 */

package org.zowe.apiml.client.api.graphql;

import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.autoconfigure.ImportAutoConfiguration;
import org.springframework.boot.graphql.autoconfigure.GraphQlAutoConfiguration;
import org.springframework.boot.graphql.autoconfigure.servlet.GraphQlWebMvcAutoConfiguration;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.zowe.apiml.client.configuration.PassTicketConfiguration;
import org.zowe.apiml.client.configuration.SecurityConfiguration;
import org.zowe.apiml.passticket.PassTicketService;
import org.zowe.apiml.util.config.TestConfig;

import java.nio.charset.StandardCharsets;
import java.util.Base64;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * The Gateway reaches graphqlclient's route with a PassTicket: the gateway authenticates the caller and replaces the
 * credentials with {@code Authorization: Basic <userId>:<passTicket>}. The sample has to accept that ticket on the
 * GraphQL endpoint, while the sample's own credentials and every invalid credential keep being rejected.
 */
@WebMvcTest(controllers = BookController.class)
@Import({
    SecurityConfiguration.class,
    PassTicketConfiguration.class,
    GraphQLExceptionResolver.class,
    TestConfig.class
})
@ImportAutoConfiguration({
    GraphQlAutoConfiguration.class,
    GraphQlWebMvcAutoConfiguration.class
})
@ActiveProfiles("test")
class GraphQlPassTicketAuthenticationTest {

    private static final String GRAPHQL_ENDPOINT = "/api/v3/graphql";
    private static final String APPLICATION_ID = "ZOWEAPPL";
    private static final String QUERY = "{\"query\":\"{ getAllBooks { name } }\"}";

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private PassTicketService passTicketService;

    private static String basic(String userId, String password) {
        return "Basic " + Base64.getEncoder()
            .encodeToString((userId + ":" + password).getBytes(StandardCharsets.UTF_8));
    }

    private ResultActions postQuery(String authorization) throws Exception {
        var request = post(GRAPHQL_ENDPOINT)
            .contentType(MediaType.APPLICATION_JSON)
            .content(QUERY);
        if (authorization != null) {
            request = request.header("Authorization", authorization);
        }
        return mockMvc.perform(request);
    }

    @Nested
    class GivenAPassTicketFromTheGateway {

        @Test
        void givenAValidPassTicket_whenQueryingGraphQl_thenTheQueryIsServed() throws Exception {
            String passTicket = passTicketService.generate("USER", APPLICATION_ID);

            postQuery(basic("USER", passTicket))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.getAllBooks").isArray());
        }

        @Test
        void givenAnInvalidPassTicket_whenQueryingGraphQl_thenTheRequestIsRejected() throws Exception {
            postQuery(basic("USER", "INVALID_PASS_TICKET"))
                .andExpect(status().isUnauthorized());
        }

        @Test
        void givenAPassTicketIssuedForAnotherUser_whenQueryingGraphQl_thenTheRequestIsRejected() throws Exception {
            String passTicket = passTicketService.generate("JOHN", APPLICATION_ID);

            postQuery(basic("MARY", passTicket))
                .andExpect(status().isUnauthorized());
        }
    }

    @Nested
    class GivenTheSampleCredentials {

        @Test
        void givenTheConfiguredUserAndPassword_whenQueryingGraphQl_thenTheQueryIsServed() throws Exception {
            postQuery(basic("user", "pass"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.getAllBooks").isArray());
        }

        @Test
        void givenAWrongPassword_whenQueryingGraphQl_thenTheRequestIsRejected() throws Exception {
            postQuery(basic("user", "wrong"))
                .andExpect(status().isUnauthorized());
        }

        @Test
        void givenAnUnknownUser_whenQueryingGraphQl_thenTheRequestIsRejected() throws Exception {
            postQuery(basic("nobody", "pass"))
                .andExpect(status().isUnauthorized());
        }

        @Test
        void givenNoCredentials_whenQueryingGraphQl_thenTheQueryIsServed() throws Exception {
            postQuery(null)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.getAllBooks").isArray());
        }
    }
}
