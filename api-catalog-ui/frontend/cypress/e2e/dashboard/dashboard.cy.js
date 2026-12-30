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

describe('>>> Dashboard test', () => {
    it('dashboard test', () => {
        cy.login(Cypress.env('username'), Cypress.env('password'));

        cy.contains('Version: ');

        cy.get('.header').should('exist');

        cy.url().should('contain', '/catalog');

        // Compact alphabetical rows: the first column is a link named by the service title.
        cy.get('[data-testid="catalog-table"] tbody tr').should('have.length.gte', 1);
        cy.get('[data-testid="catalog-table"] a').first().should('exist');
        cy.get('[data-testid="service-status"]').should('contain', 'Running');
        cy.get('[data-testid="catalog-count"]').should('contain', 'of');

        cy.get('.header').should('exist');

        cy.get('#catalog-search').should('exist');
        cy.get('#refresh-api-button').should('exist').click();
        cy.get('.Toastify').should('have.length.gte', 1);
        cy.get('.Toastify > div> div')
            .should('have.length', 1)
            .should('contain', 'The refresh of static APIs was successful!');

        cy.get('#catalog-search').as('search').type('Oh freddled gruntbuggly, Thy micturations are to me, (with big yawning)');

        cy.get('[data-testid="catalog-table"]').should('not.exist');

        cy.get('[data-testid="catalog-no-match"]').should('exist').should('have.text', 'No services match these filters.');
        cy.get('[data-testid="catalog-count"]').should('contain', '0 of');

        cy.get('@search').clear();

        cy.get('@search').type('API Gateway');

        const expectedGatewaysCount = 2;

        cy.get('[data-testid="service-row"]').should('have.length', expectedGatewaysCount);

        cy.contains('button', 'Clear filters').click();

        cy.get('[data-testid="service-row"]').should('have.length.gte', 2);
        cy.get('@search').should('have.value', '');

        // The "API Catalog" link in the product header navigation keeps the Catalog open (the brand
        // link next to it opens the Overview), then the account menu logs out. Logging out opens the
        // login page without the product header; waiting on the logout call ends the server session
        // before this spec finishes.
        cy.get('nav[aria-label="Primary"]').contains('a', 'API Catalog').click();
        cy.url().should('contain', '/catalog');
        cy.intercept('POST', '**/auth/logout').as('logout');
        cy.logoutFromHeader();
        cy.wait('@logout');
        cy.url().should('contain', '/login');
        cy.get('.header').should('not.exist');
        cy.get('#login-form').should('exist');
    });

    it('should keep session persistent by navigating to dashboard if valid token is provided', () => {
        const requestBody = {
            username: Cypress.env('username'),
            password: Cypress.env('password'),
        };

        cy.request({
            method: 'POST',
            url: `${Cypress.env('loginUrl')}`,
            body: requestBody,
        }).then((resp) => {
            expect(resp.status).to.eq(204);
            expect(resp.headers).to.have.property('set-cookie');

            const rawCookie = resp.headers['set-cookie'].find((cookie) =>
                cookie.startsWith('apimlAuthenticationToken=')
            );
            // eslint-disable-next-line no-unused-expressions
            expect(rawCookie).to.not.be.empty;

            const cookieValue = rawCookie.split(';')[0].split('=')[1];

            // Set the cookie in the Cypress browser
            cy.setCookie('apimlAuthenticationToken', cookieValue);

            // The old #/dashboard link is kept as an alias of the catalog route.
            cy.visit(`${Cypress.env('catalogHomePage')}/index.html#/dashboard`);

            cy.get('.header').should('exist');
            cy.url().should('contain', '/catalog');
            cy.get('[data-testid="catalog-table"]').should('exist');
            cy.get('[data-testid="service-status"]').should('contain', 'Running');
        });
    });
});
