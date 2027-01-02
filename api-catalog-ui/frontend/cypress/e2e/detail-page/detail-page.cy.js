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

// The details page shows the service's own description (`/services/{id}` `description`); the
// container tile description is only the fallback when a service registers none.
const API_CATALOG_DESCRIPTION =
    'API Catalog service to display service details and API documentation for discovered API services.';

describe('>>> Detail page test', () => {
    it('Detail page test', () => {
        cy.login(Cypress.env('username'), Cypress.env('password'));

        cy.get('[data-testid="catalog-table"]').contains('a', 'API Catalog').click();

        cy.url().should('contain', '/service/apicatalog');

        cy.get('#go-back-button').should('exist').should('contain', 'Back to catalog');

        cy.get('[data-testid="service-description"]').should('exist').should('contain', API_CATALOG_DESCRIPTION);

        cy.get('nav[aria-label="Services"]').should('exist');

        cy.contains('Version: ');
    });

    it('Should display the API Catalog service title, URL and description in Swagger', () => {
        cy.login(Cypress.env('username'), Cypress.env('password'));

        cy.contains('Version: ');
        cy.get('[data-testid="catalog-table"]').contains('a', 'API Catalog').click();

        cy.visit(`${Cypress.env('catalogHomePage')}/index.html#/service/apicatalog`);

        const baseUrl = `${Cypress.env('catalogHomePage')}`;

        cy.get('[data-testid="explorer-api-details"]').click();
        cy.get('[data-testid="explorer-servers"] select option')
            .should('exist')
            .should('contain', `${baseUrl.match(/^https?:\/\/([^/?#]+)(?:[/?#]|$)/i)[1]}/apicatalog/api/v1`);

        cy.get('.tabs-container').should('not.exist');
        cy.get('.serviceTab').should('exist');
        cy.get('[data-testid="service-title"]').should('contain', 'API Catalog');

        cy.get('[data-testid="service-homepage"]')
            .should('contain', 'Service homepage')
            .should('have.attr', 'href')
            .should('contain', `${baseUrl.match(/^https?:\/\/([^/?#]+)(?:[/?#]|$)/i)[1]}/apicatalog/ui/v1`);

        cy.get('[data-testid="explorer-version"]').should('contain', '1.0.0');

        // The API Catalog registers its own document through springdoc (/apicatalog/v3/api-docs),
        // so the format label reads OpenAPI 3.x even though the mocked backend fixture is Swagger 2.
        cy.get('[data-testid="explorer-format"]').should('contain', 'OpenAPI');

        cy.contains('Swagger/OpenAPI JSON Document').should('exist');

        cy.get('[data-testid="explorer-operation"]').should('have.length.gte', 1);
    });

    it('Should display the Gateway information in the detail page', () => {
        cy.login(Cypress.env('username'), Cypress.env('password'));

        cy.contains('Version: ');
        cy.get('[data-testid="catalog-table"]').contains('a', 'API Gateway').click();

        cy.visit(`${Cypress.env('catalogHomePage')}/index.html#/service/gateway`);

        const baseUrl = `${Cypress.env('catalogHomePage')}`;

        cy.get('[data-testid="explorer-api-details"]').click();
        cy.get('[data-testid="explorer-servers"] select option')
            .should('exist')
            .should('contain', `${baseUrl.match(/^https?:\/\/([^/?#]+)(?:[/?#]|$)/i)[1]}/`);

        cy.get('.tabs-container').should('not.exist');
        cy.get('.serviceTab').should('exist');
        cy.get('[data-testid="service-title"]').should('contain', 'API Gateway');

        cy.get('[data-testid="service-homepage"]').should('exist');

        cy.get('[data-testid="explorer-format"]').should('contain', 'OpenAPI');

        cy.contains('Swagger/OpenAPI JSON Document').should('exist');

        cy.get('[data-testid="explorer-operation"]').should('have.length.gte', 1);

        cy.get('[data-testid="service-description"]').should(
            'contain',
            'API Gateway service to route requests to services registered in the API Mediation Layer and provides an API for mainframe security.'
        );
    });

    it('Should go to the detail page, go back to the dashboard page and check if the search bar works', () => {
        cy.login(Cypress.env('username'), Cypress.env('password'));

        cy.contains('Version: ');
        cy.get('[data-testid="catalog-table"]').contains('a', 'API Gateway').click();

        cy.url().should('contain', '/service/gateway');

        cy.get('#go-back-button').should('exist').click();

        cy.get('#catalog-search').should('exist');
        cy.should('not.contain', 'Available API Services'); // Removed in last version

        cy.get('#catalog-search').as('search').type('API Gateway');

        const expectedGatewaysCount = 2;

        cy.get('[data-testid="service-row"]')
            .should('have.length', expectedGatewaysCount)
            .should('contain', 'API Gateway'); // FIXME multi-tenancy is not working
    });
});
