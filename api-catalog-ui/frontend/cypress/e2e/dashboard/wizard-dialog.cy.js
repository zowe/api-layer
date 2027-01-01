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

function openOnboarding() {
    cy.login(Cypress.env('username'), Cypress.env('password'));
    cy.url().should('contain', '/catalog');
    cy.get('#manage-apis-button').should('exist').click();
    cy.get('#onboard-wizard-button').should('exist').click();
    cy.url().should('contain', '/onboarding');
    // Static Onboarding is the only method: the wizard starts on the service step.
    cy.contains('h2', 'Service details').should('exist');
    cy.get('input[type="radio"]').should('not.exist');
    ['Plain Java Enabler', 'Spring Enabler', 'Node JS Enabler', 'Python Enabler', 'Direct Call to Eureka'].forEach(
        (label) => cy.contains(label).should('not.exist')
    );
}

function importFixture(file) {
    // The file input is visually hidden behind the "Import YAML" button.
    cy.get('#yaml-upload').attachFile(`enabler-test-files/${file}`, { force: true });
    cy.get('[data-testid="import-status"]').should('contain', `Loaded ${file}`);
}

function cancelToCatalog() {
    cy.contains('button', 'Cancel').click();
    cy.url().should('contain', '/catalog');
}

describe('>>> Onboarding wizard', () => {
    it('reviews the generated Static Onboarding configuration from the fixture', () => {
        openOnboarding();
        importFixture('testEnabler5.yaml');
        cy.get('#onboarding-basic-info-0-serviceid').should('have.value', 'sampleservice');
        cy.contains('button', 'Continue to Routes & APIs').click();
        cy.get('[data-testid="route-preview"]').should('contain', '/sampleservice/api/v1');
        cy.contains('button', 'Continue to Authentication').click();
        cy.contains('button', 'Continue to review').click();
        cy.get('[data-testid="yaml-output"]').should('contain', 'serviceId: sampleservice');
        cy.get('[data-testid="review-summary"]').should('contain', 'test.test.test');
        cy.contains('button', 'Copy YAML').should('exist');
        cy.contains('button', 'Download YAML').should('exist');
        cancelToCatalog();
    });

    it('keeps the user on a step with missing values and focuses the first one', () => {
        openOnboarding();
        cy.contains('button', 'Continue to Routes & APIs').click();
        cy.get('[data-testid="step-errors"]').should('contain', 'highlighted fields');
        cy.focused().should('have.attr', 'id', 'onboarding-basic-info-0-serviceid');
        cy.contains('h2', 'Service details').should('exist');
        cancelToCatalog();
    });
});
