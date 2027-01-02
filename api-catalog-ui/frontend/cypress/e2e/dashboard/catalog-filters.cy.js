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

describe('>>> Catalog filters in the URL', () => {
    const catalogHomePage = Cypress.env('catalogHomePage');

    function signIn() {
        cy.url().should('contain', '/login');
        cy.get('#username').type(Cypress.env('username'));
        cy.get('input[name="password"]').type(Cypress.env('password'));
        cy.get('button[type="submit"]').click();
        cy.url().should('contain', '/catalog');
    }

    // The query string is written with URLSearchParams, which encodes a space as `+` or `%20`.
    // Both are the same value once decoded, so the filter assertions read the decoded parameters.
    function filterParams(hash) {
        const queryStart = hash.indexOf('?');
        return new URLSearchParams(queryStart === -1 ? '' : hash.slice(queryStart + 1));
    }

    function expectFilterParam(name, value) {
        return (hash) => {
            expect(filterParams(hash).get(name)).to.eq(value);
        };
    }

    it('restores shareable filters from a deep link after sign-in and clears them', () => {
        cy.visit(`${catalogHomePage}/index.html#/catalog?q=API%20Gateway&status=UP&sso=true`);
        signIn();

        cy.get('#catalog-search').should('have.value', 'API Gateway');
        cy.get('#catalog-status').should('have.value', 'UP');
        cy.get('#catalog-sso').should('be.checked');
        cy.location('hash').should((hash) => {
            const params = filterParams(hash);
            expect(params.get('q')).to.eq('API Gateway');
            expect(params.get('status')).to.eq('UP');
            expect(params.get('sso')).to.eq('true');
        });
        cy.get('#clear-filters').should('exist');

        // The result count always describes the rows the table shows.
        cy.get('[data-testid="catalog-count"]')
            .should('contain', 'of')
            .invoke('text')
            .then((text) => {
                const shown = Number.parseInt(text.trim(), 10);
                expect(shown).to.be.greaterThan(0);
                cy.get('[data-testid="service-row"]').should('have.length', shown);
            });

        cy.get('#clear-filters').click();
        cy.location('hash').should('eq', '#/catalog');
        cy.get('#catalog-search').should('have.value', '');
        cy.get('#catalog-status').should('have.value', '');
        cy.get('#catalog-sso').should('not.be.checked');
        cy.get('#clear-filters').should('not.exist');
    });

    it('keeps the filters when returning from a service and across a reload', () => {
        cy.login(Cypress.env('username'), Cypress.env('password'));
        cy.get('#catalog-search').type('API Gateway');
        cy.location('hash').should(expectFilterParam('q', 'API Gateway'));

        cy.get('[data-testid="catalog-table"] a').first().click();
        cy.url().should('contain', '/service/');
        cy.get('#go-back-button').should('exist').click();

        cy.url().should('contain', '/catalog');
        cy.location('hash').should(expectFilterParam('q', 'API Gateway'));
        cy.get('#catalog-search').should('have.value', 'API Gateway');

        cy.reload();
        cy.get('#catalog-search').should('have.value', 'API Gateway');
        cy.get('[data-testid="catalog-table"]').should('exist');
    });

    it('filters by status and exposes it in the URL without adding history entries', () => {
        cy.login(Cypress.env('username'), Cypress.env('password'));
        cy.get('#catalog-status').select('UP');

        cy.location('hash').should('contain', 'status=UP');
        cy.get('[data-testid="service-row"]').should('have.length.gte', 1);
        cy.get('[data-testid="service-status"]').each((cell) => {
            expect(cell.text().trim()).to.eq('Running');
        });

        cy.get('#catalog-status').select('All statuses');
        cy.location('hash').should('not.contain', 'status=');
    });
});
