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

describe('>>> Manage APIs menu and static refresh', () => {
    beforeEach(() => {
        cy.login(Cypress.env('username'), Cypress.env('password'));
        cy.url().should('contain', '/catalog');
    });

    it('opens the menu from the keyboard and restores focus on Escape', () => {
        cy.get('#manage-apis-button')
            .focus()
            .should('have.attr', 'aria-haspopup', 'menu')
            .and('have.attr', 'aria-expanded', 'false')
            .type('{downArrow}');

        cy.get('#manage-apis-button').should('have.attr', 'aria-expanded', 'true');
        cy.get('#manage-apis-menu').should('have.attr', 'role', 'menu');
        cy.focused().should('contain', 'Onboard new API');

        cy.focused().type('{downArrow}');
        cy.focused().should('contain', 'Refresh static APIs');
        cy.focused().type('{home}');
        cy.focused().should('contain', 'Onboard new API');
        cy.focused().type('{end}');
        cy.focused().should('contain', 'Refresh static APIs');

        cy.focused().type('{esc}');
        cy.get('#manage-apis-menu').should('not.exist');
        cy.focused().should('have.id', 'manage-apis-button');
    });

    it('reports a confirmed refresh with the registered static instances and reloads the list', () => {
        cy.intercept('GET', '**/apicatalog/api/v1/containers').as('containers');
        cy.intercept('POST', '**/static-api/refresh', {
            statusCode: 200,
            body: {
                registeredServices: ['STATIC-host:staticclient:10012'],
                errors: [],
                warnings: [],
            },
        }).as('refresh');

        cy.get('#manage-apis-button').click();
        cy.get('#refresh-api-button').should('have.attr', 'role', 'menuitem').click();
        cy.wait('@refresh');
        cy.wait('@containers');

        cy.get('[data-testid="manage-apis-result"]')
            .should('exist')
            .and('contain', 'Refreshed static API definitions.')
            .and('contain', '1 static instance registered for 1 service');
        cy.get('[data-testid="manage-apis-instances"]').should('contain', 'STATIC-host:staticclient:10012');
        cy.get('[data-testid="manage-apis-error"]').should('not.exist');
    });

    it('shows a partial reload with the registered instances and the reported errors', () => {
        cy.intercept('POST', '**/static-api/refresh', {
            statusCode: 200,
            body: {
                registeredServices: ['STATIC-host:staticclient:10012'],
                errors: [
                    {
                        messageTemplate: {
                            number: 'ZWEAM600',
                            type: 'ERROR',
                            text: 'Static definition file broken.yml could not be parsed',
                        },
                    },
                ],
                warnings: [],
            },
        }).as('refresh');

        cy.get('#manage-apis-button').click();
        cy.get('#refresh-api-button').click();
        cy.wait('@refresh');

        cy.get('[data-testid="manage-apis-result"]').should('exist').and('contain', 'Refreshed static API definitions.');
        cy.get('[data-testid="manage-apis-error"]')
            .should('exist')
            .and('have.attr', 'data-diagnostic-kind', 'request-failed');
        cy.get('[data-testid="manage-apis-error-message"]')
            .should('contain', 'The server reported errors')
            .and('contain', 'ZWEAM600E');
        cy.get('[data-testid="manage-apis-retry"]').should('exist');
    });

    it('keeps a permission refusal separate from an operation failure and retries safely', () => {
        let refreshCalls = 0;
        cy.intercept('POST', '**/static-api/refresh', (request) => {
            refreshCalls += 1;
            if (refreshCalls === 1) {
                request.reply({
                    statusCode: 403,
                    body: { messages: [{ messageNumber: 'ZWEAG102E', messageContent: 'Insufficient authority' }] },
                });
            } else {
                request.reply({ statusCode: 200, body: { registeredServices: [], errors: [], warnings: [] } });
            }
        }).as('refresh');

        cy.get('#manage-apis-button').click();
        cy.get('#refresh-api-button').click();
        cy.wait('@refresh');

        cy.get('[data-testid="manage-apis-error"]').should('have.attr', 'data-diagnostic-kind', 'permission');
        cy.get('[data-testid="manage-apis-error"] .diagnostic-title').should('have.text', 'Permission required');
        cy.get('[data-testid="manage-apis-error-message"]')
            .should('contain', 'The server refused the refresh with status 403')
            .and('contain', 'ZWEAG102E')
            .and('contain', 'Insufficient authority');
        cy.get('[data-testid="manage-apis-error"] .diagnostic-action').should(
            'contain',
            'Ask an administrator for permission'
        );
        cy.contains('button', 'Copy details').should('exist');

        cy.get('[data-testid="manage-apis-retry"]').click();
        cy.wait('@refresh').its('response.statusCode').should('eq', 200);
        cy.get('[data-testid="manage-apis-result"]')
            .should('exist')
            .and('contain', 'No static services are registered.');
        cy.get('[data-testid="manage-apis-error"]').should('not.exist');
    });

    it('reports a connectivity failure and retries only when asked', () => {
        // The failure is driven by a flag, not by a call count: the browser may retry a POST whose
        // connection was reset, so a count would let the transport retry consume the success reply.
        // That the app sends exactly one request per activation is asserted in the jest test
        // "calls the refresh exactly once when it rejects and only again after the retry is clicked".
        let networkDown = true;
        cy.intercept('POST', '**/static-api/refresh', (request) => {
            if (networkDown) {
                request.reply({ forceNetworkError: true });
            } else {
                request.reply({
                    statusCode: 200,
                    body: { registeredServices: ['STATIC-host:staticclient:10012'], errors: [], warnings: [] },
                });
            }
        }).as('refresh');

        cy.get('#manage-apis-button').click();
        cy.get('#refresh-api-button').click();
        cy.wait('@refresh');

        cy.get('[data-testid="manage-apis-error"]').should('have.attr', 'data-diagnostic-kind', 'connectivity');
        cy.get('[data-testid="manage-apis-result"]').should('not.exist');

        // The flag flips in the command queue, right before the retry is clicked.
        cy.then(() => {
            networkDown = false;
        });
        cy.get('[data-testid="manage-apis-retry"]').click();
        cy.wait('@refresh');
        cy.get('[data-testid="manage-apis-result"]')
            .should('exist')
            .and('contain', '1 static instance registered for 1 service');
    });
});
