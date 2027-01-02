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

describe('Swagger rendering', () => {
    beforeEach('Login to API Catalog', () => {
        cy.login(Cypress.env('username'), Cypress.env('password'));
        cy.contains('Version: ');
    });

    [
        {
            serviceName: 'API Gateway',
            serviceId: 'gateway',
            serviceHomepage: `${Cypress.env('catalogHomePage')}`.split('/apicatalog')[0],
        },
        {
            serviceName: 'API Catalog',
            serviceId: 'apicatalog',
            serviceHomepage: `${Cypress.env('catalogHomePage')}`.split('/apicatalog')[0],
        },
        {
            serviceName: 'Mock zOSMF',
            serviceId: 'mockzosmf',
            serviceHomepage: ':10013/',
        },
    ].forEach((service) => {
        it(`Rendering Swagger for ${service.serviceName}`, () => {
            cy.get('[data-testid="catalog-table"]').contains('a', service.serviceName).click();

            cy.get('.serviceTab').should('exist');

            cy.get('[data-testid="service-title"]').should('contain', service.serviceName);

            cy.get('[data-testid="service-homepage"]').as('serviceHomepage').should('contain', 'Service homepage');

            cy.get('[data-testid="base-path"]').as('basePath');

            let regexContent = `^/${service.serviceId}/api`;
            if (service.serviceId === 'gateway') {
                regexContent = '/';
            }
            const regex = new RegExp(regexContent);

            cy.get('@basePath')
                .invoke('text')
                .should((text) => {
                    expect(text).to.match(regex);
                });

            cy.get('[data-testid="service-id"]').should('contain', service.serviceId);

            cy.get('#swagger-label').should('exist').should('contain', 'Swagger');

            cy.get('#swaggerContainer').as('swaggerContainer');

            cy.get('@swaggerContainer').should('exist');

            // The OpenAPI Explorer layout: header, API details disclosure, navigation and detail.
            cy.get('[data-testid="explorer"]').as('explorer').should('exist');

            cy.get('@explorer').find('[data-testid="explorer-title"]').should('not.be.empty');

            cy.get('@explorer').find('[data-testid="explorer-version"]').should('exist');

            cy.get('@explorer').find('[data-testid="explorer-format"]').should('exist');

            cy.get('@explorer').find('[data-testid="explorer-api-details"]').as('apiDetails').should('exist').click();

            cy.get('@explorer').find('[data-testid="explorer-description"]').should('exist');

            cy.get('label[for="instanceUrl"]').should('exist').should('contain', 'Instance URL:');

            cy.get('@explorer').find('[data-testid="explorer-nav"]').as('explorerNav').should('exist');

            cy.get('@explorerNav').find('[data-testid="explorer-operation"]').should('have.length.gte', 1);

            cy.get('@explorer').find('[data-testid="explorer-detail"]').should('exist');

            // The Explorer's own operation detail (E5): heading, route box and the responses by
            // status code, not a Swagger UI opblock.
            cy.get('[data-testid="explorer-operation-heading"]').should('not.be.empty');

            cy.get('[data-testid="explorer-route"]').should('exist');

            cy.get('[data-testid="explorer-status"]').should('have.length.gte', 1);

            // The Try it out trigger of the operation detail, and the credentials note inside the
            // side sheet it opens (E6): the note is not repeated on the page around the Explorer.
            cy.get('[data-testid="swagger-credentials-note"]').should('not.exist');

            cy.get('[data-testid="explorer-try"]').should('exist').click();

            cy.get('[data-testid="explorer-sheet"]')
                .should('be.visible')
                .find('[data-testid="swagger-credentials-note"]')
                .should('contain.text', 'separate from your API Catalog session');

            cy.get('body').type('{esc}');
            cy.get('[data-testid="explorer-sheet"]').should('not.exist');

            // The homepage opens in a new tab so the catalog stays in place; a click would leave the
            // window on the catalog page, so assert the destination and the new-tab contract instead.
            cy.get('@serviceHomepage').should('have.prop', 'tagName', 'A');
            cy.get('@serviceHomepage')
                .invoke('attr', 'href')
                .should('include', service.serviceHomepage);
            cy.get('@serviceHomepage').should('have.attr', 'target', '_blank');
            cy.get('@serviceHomepage')
                .invoke('attr', 'rel')
                .should('include', 'noopener')
                .and('include', 'noreferrer');
        });
    });
});
