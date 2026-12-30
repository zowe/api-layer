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

const API_CATALOG_DESCRIPTION =
    'The API Mediation Layer for z/OS internal API services. The API Mediation Layer provides a single point of access to mainframe REST APIs and offers enterprise cloud-like features such as high-availability, scalability, dynamic API discovery, and documentation.';

describe('>>> Multi-tenancy deployment test', () => {
    it('Detail page test', () => {
        cy.login(Cypress.env('username'), Cypress.env('password'));

        cy.get('[data-testid="catalog-table"]').contains('a', 'API Gateway (apiml2)').click();

        cy.url().should('contain', '/service/apiml2');

        cy.get('#go-back-button').should('exist');

        cy.get('[data-testid="service-description"]').should('exist').should('contain', API_CATALOG_DESCRIPTION);

        // ContainerService registers basePath "/<apimlId>" for an additional gateway.
        cy.get('[data-testid="base-path"]').should('have.text', '/apiml2');

        cy.contains('Version: ');
    });

    it('Should display the additional API Gateway (apiml2) service title, URL and description in Swagger', () => {
        cy.login(Cypress.env('username'), Cypress.env('password'));

        cy.contains('Version: ');
        cy.get('[data-testid="catalog-table"]').contains('a', 'API Gateway (apiml2)').click();

        cy.visit(`${Cypress.env('catalogHomePage')}/index.html#/service/apiml2`);

        const baseUrl = `${Cypress.env('catalogHomePage')}`;

        cy.get(
            '#swaggerContainer > div > div:nth-child(2) > div.scheme-container > section > div:nth-child(1) > div > div > label > select > option'
        )
            .should('exist')
            .should('contain', `${baseUrl.match(/^https?:\/\/([^/?#]+)(?:[/?#]|$)/i)[1]}/apiml2/gateway/api/v1`);

        cy.get('.tabs-container').should('not.exist');
        cy.get('.serviceTab').should('exist');
        cy.get('[data-testid="service-title"]').should('contain', 'API Gateway');

        cy.get('[data-testid="service-homepage"]').should('exist');

        cy.contains('Swagger/OpenAPI JSON Document').should('exist');

        cy.get('.opblock-tag-section').should('have.length.gte', 1);
    });

    it('Should display the API Gateway service title, URL and description in Swagger', () => {
        cy.login(Cypress.env('username'), Cypress.env('password'));

        cy.contains('Version: ');
        cy.get('[data-testid="catalog-table"]').contains('a', 'API Gateway').click();

        cy.visit(`${Cypress.env('catalogHomePage')}/index.html#/service/gateway`);

        const baseUrl = `${Cypress.env('catalogHomePage')}`;

        cy.get(
            '#swaggerContainer > div > div:nth-child(2) > div.scheme-container > section > div:nth-child(1) > div > div > label > select > option'
        )
            .should('exist')
            .should('contain', `${baseUrl.match(/^https?:\/\/([^/?#]+)(?:[/?#]|$)/i)[1]}/`);

        cy.get('.tabs-container').should('not.exist');
        cy.get('.serviceTab').should('exist');
        cy.get('[data-testid="service-title"]').should('contain', 'API Gateway');

        cy.get('[data-testid="service-homepage"]').should('exist');

        cy.get('pre.version').should('contain', 'OAS');

        cy.contains('Swagger/OpenAPI JSON Document').should('exist');

        cy.get('.opblock-tag-section').should('have.length.gte', 1);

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

        cy.get('[data-testid="service-row"]').should('have.length', 2).should('contain', 'API Gateway');
    });
});
