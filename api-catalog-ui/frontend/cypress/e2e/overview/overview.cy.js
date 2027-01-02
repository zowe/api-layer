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

describe('>>> Overview and navigation', () => {
    const catalogHomePage = Cypress.env('catalogHomePage');
    const overviewUrl = `${new URL(catalogHomePage).origin}/`;

    it('shows the public overview at the root URL without a session', () => {
        cy.intercept('GET', '**/apicatalog/api/v1/containers*').as('containers');

        cy.visit(overviewUrl);

        cy.get('.header').should('exist');
        cy.get('nav[aria-label="Primary"]').within(() => {
            cy.contains('a', 'Overview').should('have.attr', 'aria-current', 'page');
            cy.contains('a', 'API Catalog').should('exist');
        });
        cy.contains('h1', 'API Catalog').should('exist');
        cy.contains('System overview').should('exist');
        cy.get('[data-testid="overview-readiness"]').should('exist');
        cy.get('[data-testid="overview-instance-count"]').should('exist');
        cy.get('[data-testid="overview-observed"]').should('contain', 'Observed at');
        cy.get('[data-testid="overview-refresh"]').should('exist');
        cy.get('[data-testid="sign-in-link"]').should('exist').should('contain', 'Sign in');

        // Anonymous visitors see no protected data: the catalog endpoint is never requested.
        cy.get('@containers.all').should('have.length', 0);
    });

    it('sends an anonymous catalog link to login and resumes it after sign-in', () => {
        cy.visit(`${catalogHomePage}/index.html#/catalog`);

        cy.url().should('contain', '/login');
        cy.get('#login-form').should('exist');
        cy.get('.header').should('not.exist');

        cy.get('#username').type(Cypress.env('username'));
        cy.get('input[name="password"]').type(Cypress.env('password'));
        cy.get('button[type="submit"]').click();

        cy.url().should('contain', '/catalog');
        cy.get('.header').should('exist');
        cy.get('#catalog-search').should('exist');
        cy.logoutFromHeader();
        cy.url().should('contain', '/login');
    });

    it('replaces the legacy #/dashboard alias with the catalog', () => {
        cy.login(Cypress.env('username'), Cypress.env('password'));

        cy.visit(`${catalogHomePage}/index.html#/dashboard`);

        cy.url().should('contain', '/catalog');
        cy.url().should('not.contain', '/dashboard');
        cy.get('#catalog-search').should('exist');
        cy.logoutFromHeader();
    });

    it('shows an overview link that stays on the overview from the legacy entry point', () => {
        cy.login(Cypress.env('username'), Cypress.env('password'));

        cy.visit(`${catalogHomePage}/index.html`);

        cy.url().should('contain', '/catalog');
        cy.get('#catalog-search').should('exist');

        cy.get('nav[aria-label="Primary"]').contains('a', 'Overview').click();

        cy.get('[data-testid="overview-page"]').should('exist');
        cy.url().should('match', /#\/$/);
        cy.logoutFromHeader();
    });

    it('shows a page not found page for an unknown route and keeps the navigation usable', () => {
        cy.visit(`${catalogHomePage}/index.html#/no-such-page`);

        cy.contains('h1', 'Page not found').should('exist');
        cy.get('.header').should('exist');

        cy.get('nav[aria-label="Primary"]').contains('a', 'API Catalog').click();

        cy.url().should('contain', '/login');
        cy.get('#login-form').should('exist');
    });
});
