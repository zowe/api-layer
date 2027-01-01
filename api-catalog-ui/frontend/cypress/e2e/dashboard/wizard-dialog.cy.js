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

const SERVICE_ID_LABEL = 'A unique identifier for the API (service ID):';

function openOnboarding() {
    cy.login(Cypress.env('username'), Cypress.env('password'));
    cy.url().should('contain', '/catalog');
    cy.get('#manage-apis-button').should('exist').click();
    cy.get('#onboard-wizard-button').should('exist').click();
    cy.url().should('contain', '/onboarding');
    cy.get('input[type="radio"][name="onboarding-method"]').should('have.length', 1);
    cy.contains('label', 'Static Onboarding').should('exist');
    ['Plain Java Enabler', 'Spring Enabler', 'Node JS Enabler', 'Python Enabler', 'Direct Call to Eureka'].forEach(
        (label) => cy.contains('label', label).should('not.exist')
    );
}

function importFixture(methodName, file) {
    cy.contains('label', methodName).click();
    cy.get('#yaml-upload').attachFile(`enabler-test-files/${file}`);
    cy.get('[data-testid="import-status"]').should('contain', `Loaded ${file}`);
}

function cancelToCatalog() {
    cy.contains('button', 'Cancel').click();
    cy.url().should('contain', '/catalog');
}

describe('>>> Onboarding wizard', () => {
    it('reviews the generated Static Onboarding configuration from the fixture', () => {
        openOnboarding();
        importFixture('Static Onboarding', 'testEnabler5.yaml');
        cy.contains('button', 'Continue').click();
        cy.contains('label', SERVICE_ID_LABEL).next('input').should('have.value', 'sampleservice');
        cy.contains('button', 'Continue').click();
        cy.contains('button', 'Continue').click();
        cy.contains('button', 'Continue').click();
        cy.contains('button', 'Continue').click();
        cy.contains('button', 'Continue to review').click();
        cy.get('[data-testid="yaml-output"]').should('contain', 'serviceId: sampleservice');
        cy.contains('button', 'Copy YAML').should('exist');
        cancelToCatalog();
    });

});
