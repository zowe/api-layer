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
    cy.get('input[type="radio"][name="onboarding-method"]').should('have.length', 6);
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
    it('onboards with the Plain Java fixture', () => {
        openOnboarding();
        importFixture('Plain Java Enabler', 'testEnabler1.yaml');
        cy.contains('button', 'Continue').click();
        cy.contains('label', SERVICE_ID_LABEL).next('input').should('have.value', 'enablerjavasampleapp');
        cancelToCatalog();
    });

    it('onboards with the Spring fixture', () => {
        openOnboarding();
        importFixture('Spring Enabler', 'testEnabler2.yaml');
        cy.contains('button', 'Continue').click();
        cy.contains('label', SERVICE_ID_LABEL).next('input').should('have.value', 'test');
        cancelToCatalog();
    });

    it('onboards with the Node JS fixture', () => {
        openOnboarding();
        importFixture('Node JS Enabler', 'testEnabler3.yaml');
        cy.contains('button', 'Continue').click();
        cy.contains('label', 'The host to be used:').next('input').should('have.value', 'localhost');
        cancelToCatalog();
    });

    it('onboards with the Python fixture', () => {
        openOnboarding();
        importFixture('Python Enabler', 'testEnabler4.yaml');
        cy.contains('button', 'Continue').click();
        cy.contains('label', 'The host to be used:').next('input').should('have.value', 'localhost');
        cancelToCatalog();
    });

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

    it('keeps the Direct Call to Eureka handoff as a copyable request example', () => {
        openOnboarding();
        cy.contains('label', 'Direct Call to Eureka').click();
        cy.contains('button', 'Continue').click();
        cy.get('[data-testid="direct-eureka-example"]').should('contain', '<serviceId>');
        cy.contains('button', 'Copy request example').should('exist');
        cy.contains('button', 'Save definition').should('not.exist');
        cancelToCatalog();
    });
});
