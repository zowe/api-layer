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

const expectedKeyWords = ['name', 'getAllBooks', 'Effective Java', "Hitchhiker's Guide to the Galaxy", 'Down Under'];

function login() {
    cy.visit(`${Cypress.env('catalogHomePage')}/index.html#/login`);

    const username = Cypress.env('username');
    const password = Cypress.env('password');

    cy.get('button[type="submit"]').as('submitButton');

    cy.get('#username').type(username);
    cy.get('input[name="password"]').type(password);

    cy.get('@submitButton').click();
}

describe('>>> GraphiQL Playground page test', () => {
    it('Detail page test', () => {
        login();

        cy.get('[data-testid="catalog-table"]').contains('a', 'Discoverable client with GraphQL').click();

        cy.url().should('contain', '/service/graphqlclient');

        cy.get('#go-back-button').should('exist');

        cy.get('[data-testid="service-description"]').should('exist');
    });

    it('Should display the service information in the detail page', () => {
        login();

        cy.contains('Discoverable client with GraphQL').click();

        cy.visit(`${Cypress.env('catalogHomePage')}/index.html#/service/graphqlclient`);

        cy.get('.tabs-container').should('not.exist');

        cy.get('.serviceTab').should('exist');
        cy.get('[data-testid="service-title"]').should('contain', 'Discoverable client with GraphQL');

        cy.get('[data-testid="service-homepage"]').should('exist').should('contain', 'Service homepage');

        cy.contains('Swagger/OpenAPI JSON Document').should('not.exist');

        cy.contains('Service ID and Version').should('not.exist');

        cy.get('#version-div').should('not.exist');

        cy.contains('Sample for data demonstration using GraphiQL Playround.');

        cy.get('#swagger-label').should('contain', 'GraphQL');

        cy.get('nav[aria-label="Services"] a[href="#/service/graphqlclient"]').should(
            'have.attr',
            'aria-current',
            'page'
        );
    });

    it('Should display the GraphiQL Playground', () => {
        login();

        cy.contains('Discoverable client with GraphQL').click();

        cy.get('#graphiql-container').should('exist');

        const query = '{ "query": "{ hello }" }';

        cy.contains('# Write your query here!')                // clear out the placeholder/default text
            .type(query, {parseSpecialCharSequences: false});

    });

    it('Should run query', () => {
        login();

        cy.contains('Discoverable client with GraphQL').click();
        cy.contains('# Write your query here!').click()
            .type('{ctrl}a')
            .type('{del}')
        const query = 'query {' + 'getAllBooks{' + 'name' + ' }';
        cy.get('.graphiql-editor').first()
            .type(query, {parseSpecialCharSequences: false})
        cy.get('.graphiql-execute-button').click();
        cy.get('span.cm-def').should('contain.text', 'data');

        cy.get('.result-window').then(($container) => {
            const text = $container.text().trim();
            expectedKeyWords.forEach((word) => {
                expect(text).to.include(word);
            });
        });

    });

    it('Should add and remove a tab in the playground', () => {
        login();

        cy.contains('Discoverable client with GraphQL').click();

        cy.get('.graphiql-tabs .graphiql-tab').then(($tabs) => {
            const existing = $tabs.length;

            cy.get('.graphiql-un-styled.graphiql-tab-add').click();

            cy.get('.graphiql-tabs .graphiql-tab').should('have.length', existing + 1);
            cy.get(`#graphiql-session-tab-${existing}`).should('exist').should('be.visible');

            cy.get('.graphiql-un-styled.graphiql-tab-close').last().click();

            cy.get('.graphiql-tabs .graphiql-tab').should('have.length', existing);
            cy.get(`#graphiql-session-tab-${existing}`).should('not.exist');
        });
    });

    it('Gives the query editor room and stacks the result below it on a narrow screen', () => {
        cy.viewport(480, 800);
        login();

        cy.contains('Discoverable client with GraphQL').click();

        cy.get('#graphiql-session .graphiql-editors').then(($editors) => {
            const editorBox = $editors[0].getBoundingClientRect();
            expect(editorBox.height).to.be.greaterThan(180);

            cy.get('.graphiql-response').should(($response) => {
                const responseBox = $response[0].getBoundingClientRect();
                expect(responseBox.top).to.be.at.least(editorBox.bottom - 1);
            });
        });
    });

    it('Should open the Documentation Explorer', () => {
        login();
        cy.contains('Discoverable client with GraphQL').click();

        cy.get('[aria-label="Show Documentation Explorer"]').click();

        cy.get('.graphiql-doc-explorer').should('be.visible');

        cy.get('.graphiql-markdown-description').should(
            'contain',
            'A GraphQL schema provides a root type for each kind of operation.'
        );
    });

    it('Should open the History window', () => {
        login();
        cy.contains('Discoverable client with GraphQL').click();

        cy.get('[aria-label="Show History"]').click();

        cy.get('.graphiql-history').should('be.visible').should('contain', 'History');
    });

    it('Refetch button re-introspects the schema', () => {
        // The Catalog rewrites graphqlclient's advertised instance address
        // (https://discoverable-client:10012/discoverableclient/api/v3/graphql in
        // config/docker/api-defs/staticclient.yml) to the service's own Gateway route; the playground calls
        // that route on the Catalog origin.
        cy.intercept('POST', '**/graphqlclient/api/v3/graphql').as('graphqlRequest');

        login();
        cy.contains('Discoverable client with GraphQL').click();

        cy.wait('@graphqlRequest').then(({ request }) => {
            expect(JSON.stringify(request.body)).to.include('__schema');
        });

        cy.get('[aria-label="Re-fetch GraphQL schema"]').should('be.visible').should('not.be.disabled').click();

        cy.wait('@graphqlRequest').then(({ request }) => {
            expect(JSON.stringify(request.body)).to.include('__schema');
        });
    });

    it('Should open the short keys dialog', () => {
        login();
        cy.contains('Discoverable client with GraphQL').click();

        cy.get('[aria-label="Open short keys dialog"]').click();

        cy.get('.graphiql-dialog-header h2').should('be.visible').should('contain', 'Short Keys');
    });

    it('Should open the settings keys dialog', () => {
        login();
        cy.contains('Discoverable client with GraphQL').click();

        cy.get('[aria-label="Open settings dialog"]').click();

        cy.get('.graphiql-dialog-header h2').should('be.visible').should('contain', 'Settings');
    });

    it('Variable usage', () => {
        login();
        cy.contains('Discoverable client with GraphQL').click();

        cy.get('[data-name="variables"]').click();

        cy.get('.graphiql-editor-tool').should('be.visible');

        const variable = '{"id" :"book-1"}';

        cy.get('.graphiql-editor-tool .cm-s-graphiql').first().as('variablesInput').click();

        cy.get('@variablesInput').first()
            .type(variable, {parseSpecialCharSequences: false});

        cy.get('.graphiql-editor-tool').then(($container) => {
            const text = $container.text().trim();
            expect(text).to.include(variable);
        });
    });

    it('Variable usage', () => {
        login();
        cy.contains('Discoverable client with GraphQL').click();

        cy.get('[data-name="headers"]').click();

        cy.get('.graphiql-editor-tool').should('be.visible');

        const header = '{"X-Custom-Header": "CustomValue"}';

        cy.get('.graphiql-editor-tool .cm-s-graphiql').last().as('headersInput').click();

        cy.get('@headersInput').first()
            .type(header, {parseSpecialCharSequences: false});

        cy.get('.graphiql-editor-tool').then(($container) => {
            const text = $container.text().trim();
            expect(text).to.include(header);
        });
    });

});
