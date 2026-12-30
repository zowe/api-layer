/*
 * This program and the accompanying materials are made available under the terms of the
 * Eclipse Public License v2.0 which accompanies this distribution, and is available at
 * https://www.eclipse.org/legal/epl-v20.html
 *
 * SPDX-License-Identifier: EPL-2.0
 *
 * Copyright Contributors to the Zowe Project.
 */

package org.zowe.apiml.security.common.auth;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.apache.hc.client5.http.utils.Base64;
import org.apache.hc.core5.http.HttpHeaders;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Profile;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.config.Customizer;
import org.springframework.security.config.annotation.authentication.builders.AuthenticationManagerBuilder;
import org.springframework.security.config.annotation.method.configuration.EnableMethodSecurity;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.ContextConfiguration;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.zowe.apiml.message.core.MessageService;
import org.zowe.apiml.message.yaml.YamlMessageService;
import org.zowe.apiml.security.common.auth.saf.SafMethodSecurityExpressionRoot;
import org.zowe.apiml.security.common.auth.saf.SafResourceAccessDummy;
import org.zowe.apiml.security.common.auth.saf.SafResourceAccessVerifying;
import org.zowe.apiml.security.common.config.SafSecurityConfigurationProperties;

import java.io.IOException;
import java.nio.charset.StandardCharsets;

import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.not;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@WebMvcTest(controllers = SafMethodSecurityExpressionControllerTest.TestController.class)
@ContextConfiguration(classes = {
    SecurityControllerExceptionHandler.class,
    SafMethodSecurityExpressionControllerTest.SecurityConfiguration.class,
    SafSecurityConfigurationProperties.class,
    SafMethodSecurityExpressionControllerTest.TestController.class
})
@ActiveProfiles("SafMethodSecurityExpressionControllerTest")
class SafMethodSecurityExpressionControllerTest {

    private final static String PASSWORD = "user";
    private final static String USERNAME = "user";

    private final static String AUTHORIZATION_HEADER = "Basic " + Base64.encodeBase64String((
        USERNAME + ":" + PASSWORD).getBytes(StandardCharsets.UTF_8)
    );

    @Autowired
    private MockMvc mockMvc;

    @ParameterizedTest
    @ValueSource(strings = {"hasSafResourceAccess", "hasSafServiceResourceAccess"})
    void testHasSafResourceAccess_whenHaveSafResourceAccess_thenReturn200(String testPrefix) throws Exception {
        mockMvc
            .perform(
                get("/gateway/" + testPrefix + "Read")
                    .header(HttpHeaders.AUTHORIZATION, AUTHORIZATION_HEADER))
            .andExpect(status().isOk());
    }

    @ParameterizedTest
    @ValueSource(strings = {"hasSafResourceAccess", "hasSafServiceResourceAccess"})
    void testHasSafResourceAccess_whenDontHaveSafResourceAccess_thenReturn403(String testPrefix) throws Exception {
        mockMvc
            .perform(
                get("/gateway/" + testPrefix + "Update")
                    .header(HttpHeaders.AUTHORIZATION, AUTHORIZATION_HEADER))
            .andExpect(status().isForbidden())
            .andExpect(content().string(containsString("ZWEAT403E")))
            .andExpect(content().string(containsString("/gateway/" + testPrefix + "Update")))
            .andExpect(content().string(not(containsString("Access Denied"))));
    }

    @Test
    void testSecurityAccess_whenWrongCredentials_thenReturn401() throws Exception {
        mockMvc
            .perform(
                get("/gateway/test")
                    .header(HttpHeaders.AUTHORIZATION, AUTHORIZATION_HEADER + "xxx"))
            .andExpect(status().isUnauthorized());
    }

    @TestConfiguration
    @EnableMethodSecurity
    @Profile("SafMethodSecurityExpressionControllerTest")
    public static class SecurityConfiguration {


        @Bean
        SafResourceAccessVerifying safResourceAccessVerifying() throws IOException {
            return new SafResourceAccessDummy();
        }

        @Bean
        ObjectMapper objectMapper() {
            return new ObjectMapper();
        }

        @Bean
        MessageService messageService() {
            return new YamlMessageService("/security-service-messages.yml");
        }

        @Bean
        SecurityFilterChain filterChain(HttpSecurity http) throws Exception {
            return http
                .authorizeHttpRequests(requests -> requests.anyRequest().authenticated())
                .httpBasic(Customizer.withDefaults())
                .build();
        }

        @Bean
        SafMethodSecurityExpressionRoot safMethodSecurityExpressionRoot(
            SafSecurityConfigurationProperties safSecurityConfigurationProperties,
            SafResourceAccessVerifying safResourceAccessVerifying
        ) {
            return new SafMethodSecurityExpressionRoot(safSecurityConfigurationProperties, safResourceAccessVerifying);
        }

        @Autowired
        public void configureGlobal(AuthenticationManagerBuilder auth) {
            auth.inMemoryAuthentication().withUser(USERNAME).password("{noop}" + PASSWORD).roles("TEST");
        }

    }

    @RestController
    @RequestMapping("/gateway")
    @PreAuthorize("isAuthenticated()")
    public static class TestController {

        private ResponseEntity<String> getResponse() {
            return new ResponseEntity<>("It is OK", HttpStatus.OK);
        }

        @GetMapping(value = "/hasSafResourceAccessRead", produces = MediaType.APPLICATION_JSON_VALUE)
        @PreAuthorize("@safMethodSecurityExpressionRoot.hasSafResourceAccess('CLASS', 'RESOURCE', 'READ', #root)")
        public ResponseEntity<String> test1read() {
            return getResponse();
        }

        @GetMapping(value = "/hasSafResourceAccessUpdate", produces = MediaType.APPLICATION_JSON_VALUE)
        @PreAuthorize("@safMethodSecurityExpressionRoot.hasSafResourceAccess('CLASS', 'RESOURCE', 'UPDATE', #root)")
        public ResponseEntity<String> test1update() {
            return getResponse();
        }

        @GetMapping(value = "/hasSafServiceResourceAccessRead", produces = MediaType.APPLICATION_JSON_VALUE)
        @PreAuthorize("@safMethodSecurityExpressionRoot.hasSafServiceResourceAccess('RESOURCE', 'READ', #root)")
        public ResponseEntity<String> test2read() {
            return getResponse();
        }

        @GetMapping(value = "/hasSafServiceResourceAccessUpdate", produces = MediaType.APPLICATION_JSON_VALUE)
        @PreAuthorize("@safMethodSecurityExpressionRoot.hasSafServiceResourceAccess('RESOURCE', 'UPDATE', #root)")
        public ResponseEntity<String> test2update() {
            return getResponse();
        }

    }

}
