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

function openStaticReview() {
    cy.login(Cypress.env('username'), Cypress.env('password'));
    cy.url().should('contain', '/catalog');
    cy.get('#manage-apis-button').should('exist').click();
    cy.get('#onboard-wizard-button').should('exist').click();
    cy.url().should('contain', '/onboarding');

    cy.contains('label', 'Static Onboarding').click();
    cy.get('#yaml-upload').attachFile('enabler-test-files/testEnabler5.yaml');
    cy.get('[data-testid="import-status"]').should('contain', 'Loaded testEnabler5.yaml');

    // Method -> Basics -> URL -> Routes -> Authentication -> API Info -> Review
    cy.contains('button', 'Continue').click();
    cy.contains('button', 'Continue').click();
    cy.contains('button', 'Continue').click();
    cy.contains('button', 'Continue').click();
    cy.contains('button', 'Continue').click();
    cy.contains('button', 'Continue to review').click();

    cy.get('[data-testid="yaml-output"]').should('contain', 'serviceId: sampleservice');
}

describe('>>> Onboarding permission and static save', () => {
    it('keeps copying available and offers no save when the permission check does not return 204', () => {
        cy.intercept('POST', '**/gateway/auth/check', { statusCode: 403, body: {} }).as('authorization');
        cy.intercept('POST', '**/static-api/generate', { statusCode: 201 }).as('generate');

        openStaticReview();

        cy.wait('@authorization');
        cy.get('[data-testid="save-unavailable"]')
            .should('exist')
            .and('contain', 'Direct saving requires the ZOWE APIML.SERVICES READ permission');
        cy.contains('button', 'Save definition').should('not.exist');
        cy.contains('button', 'Copy YAML').should('exist');
        cy.get('@generate.all').should('have.length', 0);
    });

    it('asks for explicit confirmation on a conflict with the reviewed service ID and payload', () => {
        cy.intercept('POST', '**/gateway/auth/check', { statusCode: 204 }).as('authorization');
        cy.intercept('POST', '**/static-api/generate', { statusCode: 409, body: 'already exists' }).as('generate');
        cy.intercept('POST', '**/static-api/override', { statusCode: 201 }).as('override');

        openStaticReview();
        cy.contains('button', 'Save definition').should('not.be.disabled');
        cy.get('[data-testid="yaml-output"]')
            .invoke('text')
            .then((reviewedYaml) => {
                cy.contains('button', 'Save definition').click();
                cy.wait('@generate');

                cy.get('[data-testid="override-confirmation"]')
                    .should('exist')
                    .and('contain', 'sampleservice');
                cy.get('[data-testid="override-payload"]').should('have.text', reviewedYaml);

                cy.contains('button', 'Keep editing').click();
                cy.get('[data-testid="override-confirmation"]').should('not.exist');
                cy.get('[data-testid="save-success"]').should('not.exist');

                cy.contains('button', 'Save definition').click();
                cy.get('[data-testid="override-confirmation"]').should('exist');
                cy.contains('button', 'Overwrite definition').click();
                cy.wait('@override');
                cy.get('[data-testid="save-success"]')
                    .should('exist')
                    .and('contain', 'sampleservice')
                    .and('contain', 'Saving and reloading are separate');
            });
    });

    it('reports a generate permission refusal without overwriting the existing definition', () => {
        cy.intercept('POST', '**/gateway/auth/check', { statusCode: 204 }).as('authorization');
        cy.intercept('POST', '**/static-api/generate', { statusCode: 403, body: 'forbidden' }).as('generate');
        cy.intercept('POST', '**/static-api/override', { statusCode: 201 }).as('override');

        openStaticReview();
        cy.contains('button', 'Save definition').should('not.be.disabled').click();
        cy.wait('@generate');

        cy.get('[data-testid="save-permission-error"]').should('exist').and('contain', 'not permitted');
        cy.get('[data-testid="override-confirmation"]').should('not.exist');
        cy.get('[data-testid="yaml-output"]').should('contain', 'serviceId: sampleservice');
        cy.get('@override.all').should('have.length', 0);
    });

    it('keeps the saved definition pending until a refresh registers it', () => {
        cy.intercept('POST', '**/gateway/auth/check', { statusCode: 204 }).as('authorization');
        cy.intercept('POST', '**/static-api/generate', { statusCode: 201 }).as('generate');

        let refreshCalls = 0;
        cy.intercept('POST', '**/static-api/refresh', (request) => {
            refreshCalls += 1;
            if (refreshCalls === 1) {
                request.reply({
                    statusCode: 500,
                    body: { messages: [{ messageNumber: 'ZWEAM104E', messageContent: 'Reload failed' }] },
                });
            } else {
                request.reply({
                    statusCode: 200,
                    body: { registeredServices: ['STATIC-host:sampleservice:8080'], errors: [], warnings: [] },
                });
            }
        }).as('refresh');

        openStaticReview();
        cy.contains('button', 'Save definition').should('not.be.disabled').click();
        cy.wait('@generate');
        cy.get('[data-testid="save-success"]').should('contain', 'sampleservice');

        cy.contains('button', 'Cancel').click();
        cy.url().should('contain', '/catalog');
        cy.get('#manage-apis-button').click();
        cy.get('#refresh-api-button').click();
        cy.wait('@refresh');

        cy.get('[data-testid="manage-apis-error"]').should('exist');
        cy.get('[data-testid="pending-static-changes"]')
            .should('exist')
            .and('contain', 'sampleservice')
            .and('contain', 'not displayed yet');

        cy.get('[data-testid="manage-apis-retry"]').click();
        cy.wait('@refresh');
        cy.get('[data-testid="manage-apis-result"]')
            .should('exist')
            .and('contain', '1 static instance registered for 1 service');
        cy.get('[data-testid="pending-static-changes"]').should('not.exist');
    });
});
