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

describe('>>> Login and session', () => {
    const catalogHomePage = Cypress.env('catalogHomePage');
    const origin = new URL(catalogHomePage).origin;

    it('offers a way back to the public overview from the login page', () => {
        cy.visit(`${origin}/#/login`);
        cy.get('.header').should('not.exist');

        cy.get('[data-testid="login-back-link"]').should('have.attr', 'href', '#/').click();

        cy.get('[data-testid="overview-page"]').should('exist');
        cy.get('.header').should('exist');
    });

    it('resumes a protected service deep link after sign-in', () => {
        cy.visit(`${catalogHomePage}/index.html#/service/apicatalog`);
        cy.url().should('contain', '/login');

        cy.get('#username').type(Cypress.env('username'));
        cy.get('input[name="password"]').type(Cypress.env('password'));
        cy.get('button[type="submit"]').click();

        cy.url().should('contain', '/service/apicatalog');
        cy.get('[data-testid="service-title"]').should('contain', 'API Catalog');
        cy.logoutFromHeader();
        cy.url().should('contain', '/login');
    });

    it('resumes the session when an authenticated visitor opens the login route', () => {
        cy.login(Cypress.env('username'), Cypress.env('password'));
        cy.url().should('contain', '/catalog');

        cy.visit(`${catalogHomePage}/index.html#/login`);

        cy.url().should('contain', '/catalog');
        cy.get('#catalog-search').should('exist');
        cy.logoutFromHeader();
    });

    it('signs out when another tab announces a logout on the auth channel', () => {
        cy.login(Cypress.env('username'), Cypress.env('password'));
        cy.url().should('contain', '/catalog');

        cy.window().then((win) => {
            const channel = new win.BroadcastChannel('auth_channel');
            channel.postMessage('logout');
            channel.close();
        });

        cy.url().should('contain', '/login');
        cy.get('#login-form').should('exist');
    });

    it('returns to a remembered internal destination after an OIDC-style round trip', () => {
        cy.login(Cypress.env('username'), Cypress.env('password'));
        // cy.login returns as soon as the form is submitted. Wait for that sign-in to land: a
        // destination seeded while it is still in flight is used up by the page load that signs in,
        // and the visit to the root URL then finds nothing left to return to.
        cy.url().should('contain', '/catalog');
        cy.window().then((win) => {
            win.sessionStorage.setItem('apiml.session.destination', '/service/apicatalog');
        });

        cy.visit(`${origin}/`);

        cy.url().should('contain', '/service/apicatalog');
        cy.get('[data-testid="service-title"]').should('contain', 'API Catalog');
        cy.logoutFromHeader();
    });

    it('ignores a remembered destination outside the application', () => {
        cy.login(Cypress.env('username'), Cypress.env('password'));
        // Wait for the sign-in to land before seeding, as in the remembered-destination round trip.
        cy.url().should('contain', '/catalog');
        cy.window().then((win) => {
            win.sessionStorage.setItem('apiml.session.destination', 'https://evil.example/phish');
        });

        cy.visit(`${origin}/`);

        cy.get('[data-testid="overview-page"]').should('exist');
        cy.location().should((location) => {
            expect(location.origin).to.eq(origin);
            expect(location.hash).to.not.contain('evil.example');
        });
        cy.logoutFromHeader();
    });

    it('shows the configured OIDC provider button and hides it when no provider is configured', () => {
        cy.intercept('GET', '**/apicatalog/api/v1/oidc/provider', {
            statusCode: 200,
            body: ['auth0'],
        }).as('providers');

        cy.visit(`${origin}/#/login`);
        cy.wait('@providers');
        cy.contains('button', 'Login with auth0').should('exist');

        cy.intercept('GET', '**/apicatalog/api/v1/oidc/provider', { statusCode: 204 }).as('noProviders');
        // A visit to the same URL with only a hash difference does not reload the page, so the
        // providers would not be fetched again; reload the page to exercise the boot with 204.
        cy.reload();
        cy.wait('@noProviders');
        cy.get('#login-form').should('exist');
        cy.contains('button', 'Login with auth0').should('not.exist');
    });
});
