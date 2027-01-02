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

describe('>>> Startup fallback and root entry', () => {
    const origin = new URL(Cypress.env('catalogHomePage')).origin;

    it('keeps the startup fallback and the reload link when the application bundle fails', () => {
        // The bundled entry script never loads, so React never mounts: the static index fallback stays.
        cy.intercept('GET', /\/static\/index-[^/]+\.js$/, { forceNetworkError: true }).as('entryBundle');

        cy.visit(`${origin}/`);

        cy.wait('@entryBundle');
        cy.get('#app-startup')
            .should('be.visible')
            .and('contain', 'Loading the API Catalog')
            .find('a')
            .should('have.attr', 'href', '/apicatalog/ui/v1/')
            .and('contain', 'reload the API Catalog');
        cy.get('.header').should('not.exist');
    });

    it('serves the no-JavaScript message in the packaged index', () => {
        cy.request(`${origin}/`).then((response) => {
            expect(response.status).to.eq(200);
            expect(response.headers['content-type']).to.contain('text/html');
            expect(response.body).to.contain('The API Catalog needs JavaScript to run');
            expect(response.body).to.contain('id="app-startup"');
            expect(response.body).to.contain('href="/apicatalog/ui/v1/"');
        });
    });

    it('shows the public overview for a bare #/ hash at the root URL', () => {
        cy.visit(`${origin}/#/`);

        cy.get('[data-testid="overview-page"]').should('exist');
        cy.get('.header').should('exist');
        cy.get('[data-testid="sign-in-link"]').should('exist');
    });

    it('keeps the legacy index entry on the catalog or login page, not the overview', () => {
        cy.visit(`${Cypress.env('catalogHomePage')}/index.html`);

        cy.url().should('contain', '/login');
        cy.get('#login-form').should('exist');
        cy.get('[data-testid="overview-page"]').should('not.exist');
    });
});
