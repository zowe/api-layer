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

            cy.get('@swaggerContainer')
                .get('div.swagger-ui > div:nth-child(2) > div.information-container')
                .should('exist');

            cy.get('@swaggerContainer').get('div.information-container > section div.info .main').as('mainInfo');

            cy.get('@mainInfo').should('exist');

            cy.get('@mainInfo').get('h1').should('have.class', 'title');

            cy.get('@mainInfo').get('h1').find('pre.version').should('exist');

            cy.get('@swaggerContainer').get('div.swagger-ui > div:nth-child(2) > div.wrapper').should('exist');

            cy.get('@swaggerContainer')
                .get('div.wrapper > section > div > div.apiInfo-item > p > label')
                .as('instanceUrlLabel');

            cy.get('@instanceUrlLabel').should('exist').should('contain', 'Instance URL:');

            cy.get('@swaggerContainer').get('div.swagger-ui > div:nth-child(2) > div.wrapper').should('exist');

            cy.get('@swaggerContainer')
                .get('div.wrapper > section > div > div > div.opblock-tag-section')
                .as('operationBlock');

            cy.get('@operationBlock').should('exist');

            cy.get('@operationBlock').find('.operation-tag-content').should('exist');

            cy.get('@operationBlock').get('.operation-tag-content').find('.opblock').should('exist');

            cy.get('@operationBlock')
                .get('.operation-tag-content > .opblock > .opblock-summary > button:first-child')
                .should('exist');
            cy.get('@operationBlock').get('button:first-child').should('have.class', 'opblock-summary-control');

            cy.get('[data-testid="swagger-credentials-note"]').should(
                'contain.text',
                'separate from your API Catalog session'
            );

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
