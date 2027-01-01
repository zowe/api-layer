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

// Try it out of the OpenAPI Explorer (E6). Swagger UI stays the engine: the Explorer's operation
// detail offers `explorer-try`, which opens the side sheet (`explorer-sheet`) hosting Swagger UI's
// own try it out (parameters, body editor, Execute / Clear, live response) and the Catalog's
// request code (E13) between Execute and the live response.
describe('>>> Swagger Try Out and Code Snippets Test', () => {
    beforeEach(() => {
        cy.login(Cypress.env('username'), Cypress.env('password'));
        cy.contains('Version: ');
    });

    [
        {
            tile: 'API Gateway',
            id: 'gateway',
            // E4 operation keys (`data-operation-id`) are the document's operationId, the id the
            // Swagger UI opblock carried before the Explorer layout.
            tryOutOp: 'VersionInfoUsingGET',
            protectedOp: 'loginUsingPOST',
            auth: true,
        },
    ].forEach((test) => {
        const openTrySheet = (operationId) => {
            cy.get(`[data-testid="explorer-operation"][data-operation-id="${operationId}"]`).should('exist').click();
            cy.location('hash').should('contain', `op=${operationId}`);
            cy.get('[data-testid="explorer-try"]').should('exist').click();
            cy.get('[data-testid="explorer-sheet"]').as('trySheet').should('be.visible');
        };

        it('Should contain try-out button', () => {
            cy.log(`Visiting ${test.tile}, ${test.id}`);
            cy.contains(test.tile).click();
            cy.visit(`${Cypress.env('catalogHomePage')}/index.html#/service/${test.id}`);

            // The Try it out trigger is the operation detail's button; the note about the separate
            // endpoint credentials lives in the sheet it opens, not on the page around it.
            cy.get('[data-testid="explorer-try"]').should('exist');
            cy.get('[data-testid="swagger-credentials-note"]').should('not.exist');
            cy.get('[data-testid="explorer-try"]').click();

            cy.get('[data-testid="explorer-sheet"]').as('trySheet').should('be.visible');
            cy.get('@trySheet').find('.try-out').should('exist');
            cy.get('@trySheet')
                .find('[data-testid="swagger-credentials-note"]')
                .should('contain.text', 'separate from your API Catalog session')
                .and('contain.text', 'a 401 from Try it out does not sign you out of the Catalog');

            // Esc closes the sheet and returns focus to the trigger that opened it (E6).
            cy.get('body').type('{esc}');
            cy.get('[data-testid="explorer-sheet"]').should('not.exist');
            cy.get('[data-testid="explorer-try"]').should('have.focus');
        });

        it('Should protect endpoint and keep the documentation usable after a 401', () => {
            if (test.auth) {
                cy.log(`Visiting ${test.tile}, ${test.id}`);
                cy.contains(test.tile).click();
                cy.visit(`${Cypress.env('catalogHomePage')}/index.html#/service/${test.id}`);

                // Authorize with invalid credentials through Swagger UI's own auth dialog, opened
                // from the Authorize button of the API details disclosure.
                cy.get('[data-testid="explorer-api-details"]').click();
                cy.get('[data-testid="explorer-authorize"] button.authorize').should('exist').click();

                cy.get('input[name=username]').type('non-valid');
                cy.get('input[name=password]').type('non-valid');

                cy.contains('LoginBasicAuth').parent().parent().parent().submit();

                cy.get('.close-modal').click();

                // Try it out of the protected operation inside the side sheet.
                openTrySheet(test.protectedOp);

                cy.get('@trySheet').find('button.execute').click();

                cy.get('@trySheet')
                    .find('table.live-responses-table')
                    .find('.response-col_status')
                    .should('contain', '401');

                // A Try it out 401 is the service endpoint refusing the request, not the Catalog session
                // expiring: the service page and its documentation stay in place.
                cy.location('hash').should('contain', `/service/${test.id}`);
                cy.get('#swaggerContainer').should('exist');
                cy.get('[data-testid="explorer-operation"]').should('have.length.gte', 1);
                cy.get('#login-form').should('not.exist');
            }
        });

        it('Should preview the request code and execute the request', () => {
            cy.log(`Visiting ${test.tile}, ${test.id}`);
            cy.contains(test.tile).click();
            cy.visit(`${Cypress.env('catalogHomePage')}/index.html#/service/${test.id}`);

            openTrySheet(test.tryOutOp);

            // The request code previews the request before Execute, starting on cURL (bash).
            cy.get('@trySheet').find('[data-testid="explorer-request-code"]').as('requestCode').should('exist');
            cy.get('@requestCode')
                .find('[data-testid="explorer-request-code-language"]')
                .should('have.value', 'curl_bash');
            cy.get('@requestCode').find('[data-testid="explorer-request-code-output"]').should('contain', 'curl -X');

            cy.get('@trySheet').find('button.execute').click();

            cy.get('@trySheet')
                .find('table.live-responses-table')
                .find('.response-col_status')
                .should('contain', '200');
            // Swagger UI's snippet tabs give way to the request code; another language is one select away.
            cy.get('@trySheet').find('div.curl-command').should('not.exist');
            cy.get('@requestCode').find('[data-testid="explorer-request-code-language"]').select('python');
            cy.get('@requestCode')
                .find('[data-testid="explorer-request-code-output"]')
                .should('contain', 'import http.client');
        });
    });
});
