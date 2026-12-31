/*
 * This program and the accompanying materials are made available under the terms of the
 * Eclipse Public License v2.0 which accompanies this distribution, and is available at
 * https://www.eclipse.org/legal/epl-v20.html
 *
 * SPDX-License-Identifier: EPL-2.0
 *
 * Copyright Contributors to the Zowe Project.
 */

package org.zowe.apiml.client.configuration;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Import;
import org.springframework.security.authentication.dao.DaoAuthenticationProvider;
import org.springframework.security.config.annotation.method.configuration.EnableMethodSecurity;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configuration.EnableWebSecurity;
import org.springframework.security.config.annotation.web.configuration.WebSecurityCustomizer;
import org.springframework.security.config.annotation.web.configurers.AbstractHttpConfigurer;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.userdetails.User;
import org.springframework.security.core.userdetails.UserDetails;
import org.springframework.security.core.userdetails.UserDetailsService;
import org.springframework.security.provisioning.InMemoryUserDetailsManager;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.authentication.UsernamePasswordAuthenticationFilter;
import org.springframework.security.web.firewall.StrictHttpFirewall;
import org.zowe.apiml.filter.AttlsFilter;
import org.zowe.apiml.passticket.PassTicketService;

import static org.springframework.security.config.Customizer.withDefaults;

@Configuration
@EnableWebSecurity
@EnableMethodSecurity
// The PassTicket provider needs the PassTicketService bean; importing its configuration keeps this class self-contained.
@Import(PassTicketConfiguration.class)
public class SecurityConfiguration {

    @Value("${server.attlsServer.enabled:false}")
    private boolean isServerAttlsEnabled;

    @Value("${apiml.service.applId:ZOWEAPPL}")
    private String applicationId;

    @Bean
    SecurityFilterChain filterChain(HttpSecurity http, PassTicketService passTicketService,
                                     UserDetailsService userDetailsService) throws Exception {
        HttpSecurity newConf = http.csrf(AbstractHttpConfigurer::disable) // NOSONAR
            .authorizeHttpRequests(requests -> requests
//                .requestMatchers("/api/v3/graphql/**").authenticated()
                .requestMatchers("/ws/**").authenticated()
                .requestMatchers("/**").permitAll())
            .httpBasic(withDefaults());

        // The sample's in-memory user keeps working; the Gateway additionally presents the identity it authenticated as
        // a PassTicket (httpBasicPassTicket scheme) in the form Basic <userId>:<passTicket>.
        newConf.authenticationProvider(new DaoAuthenticationProvider(userDetailsService))
            .authenticationProvider(new PassTicketAuthenticationProvider(passTicketService, applicationId));

        if (isServerAttlsEnabled) {
            newConf.addFilterBefore(new AttlsFilter(), UsernamePasswordAuthenticationFilter.class);
        }
        return newConf.build();
    }


    @Bean
    InMemoryUserDetailsManager userDetailsService() {
        UserDetails user = User.withDefaultPasswordEncoder()
            .username("user").password("pass").authorities(new SimpleGrantedAuthority("ADMIN"))
            .build();
        return new InMemoryUserDetailsManager(user);
    }


    @Bean
    WebSecurityCustomizer webSecurityCustomizer() {
        StrictHttpFirewall firewall = new StrictHttpFirewall();
        firewall.setAllowUrlEncodedSlash(true);
        firewall.setAllowUrlEncodedDoubleSlash(true);
        firewall.setAllowBackSlash(true);
        firewall.setAllowUrlEncodedPercent(true);
        firewall.setAllowUrlEncodedPeriod(true);
        firewall.setAllowSemicolon(true);

        return web -> {
            web.httpFirewall(firewall);
            web.ignoring().requestMatchers("/api/v1/**");
        };

    }

}
