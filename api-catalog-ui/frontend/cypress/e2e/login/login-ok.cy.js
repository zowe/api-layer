/*
 * This program and the accompanying materials are made available under the terms of the
 * Eclipse Public License v2.0 which accompanies this distribution, and is available at
 * https://www.eclipse.org/legal/epl-v20.html
 *
 * SPDX-License-Identifier: EPL-2.0
 *
 * Copyright Contributors to the Zowe Project.
 */
/* eslint-disable no-undef */
/// <reference types="Cypress" />

describe('>>> Login ok page test', () => {
    it('should not display the product header on the login entry', () => {
        // Legacy entry point with a bare #/ keeps the login/catalog entry behaviour:
        // an anonymous visitor lands on the login page, which has no product header.
        cy.visit(`${Cypress.env('catalogHomePage')}/index.html#/`);
        cy.get('#login-form').should('exist');
        cy.get('.header').should('not.exist');
    });

    it('should log in user and check session cookie', () => {
        cy.login(Cypress.env('username'), Cypress.env('password'));

        cy.url().should('contain', '/catalog');
        cy.get('.header').should('exist');

        cy.getCookie('apimlAuthenticationToken').should('exist');
        cy.logoutFromHeader();

        cy.url().should('contain', '/login');

        // Scope to the login form: the page also carries the invisible no-script startup fallback,
        // which contains the product name too and is not the rendered page.
        cy.get('#login-form').contains('API Catalog');

        cy.contains('Please enter your mainframe username and password');

        cy.getCookie('apimlAuthenticationToken').should('not.exist');
    });
});
