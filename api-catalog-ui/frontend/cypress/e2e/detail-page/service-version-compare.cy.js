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

const REST_V1 = 'zowe.apiml.discoverableclient.rest v1.0.0';
const REST_V2 = 'zowe.apiml.discoverableclient.rest v2.0.0';

describe('>>> Service version compare Test', () => {
    beforeEach(() => {
        cy.login(Cypress.env('username'), Cypress.env('password'));

        cy.contains('Version: ');

        cy.contains('Service Spring Onboarding Enabler sample application API').click(); // discoverable client

        cy.visit(`${Cypress.env('catalogHomePage')}/index.html#/service/discoverableclient`);
    });

    it('Should show the comparison entry on the service page', () => {
        // Location of the compare has changed, it's no longer a specific tab
        cy.get('.tabs-container').should('not.exist');
        cy.get('nav[aria-label="Services"]').should('exist');

        const expectedServicesCount = 18;

        cy.get('nav[aria-label="Services"]') // The searchable service navigation
            .find('a') // Find all the service links
            .should('have.length', expectedServicesCount);
        cy.contains('Compare API Versions').should('exist');
    });

    it('Should open the comparison route with the default pair and show the diff', () => {
        cy.get('.api-diff-container').should('not.exist');
        cy.get('#compare-button').click();

        cy.location('hash').should('match', /#\/service\/discoverableclient\/compare\?from=.*&to=.*/);
        cy.get('.api-diff-container').should('exist');
        cy.get('#compare-from').should('have.value', REST_V1);
        cy.get('#compare-to').should('have.value', REST_V2);

        cy.get('#compare-from option').should('have.length', 3);
        cy.get('#compare-from option').eq(0).should('have.text', 'zowe.apiml.discoverableclient.ws v1.0.0');
        cy.get('#compare-from option').eq(1).should('have.text', REST_V1);
        cy.get('#compare-from option').eq(2).should('have.text', REST_V2);

        cy.get('.api-diff-content', { timeout: 10000 }).should('exist');
        cy.get('.api-diff-content > header > h1').should('contain.text', 'Api Change Log');
        cy.get('.api-diff-content > div > div > h2').should('contain.text', "What's New");
        cy.get('.api-diff-content > div > div > ol > li > span').should('include.text', 'Get a greeting');
    });

    it('Should validate distinct selections and compare a newly chosen pair', () => {
        cy.get('#compare-button').click();
        cy.get('#compare-to').select(REST_V1);

        cy.get('[data-testid="compare-validation"]').should('contain.text', 'Select two different API versions');
        cy.get('.api-diff-content').should('not.exist');

        cy.get('#compare-to').select(REST_V2);
        cy.get('[data-testid="compare-validation"]').should('not.exist');
        cy.get('.api-diff-content', { timeout: 10000 }).should('exist');
    });

    it('Should reverse the ordered comparison pair', () => {
        cy.get('#compare-button').click();
        cy.get('#compare-from').should('have.value', REST_V1);
        cy.get('#compare-to').should('have.value', REST_V2);

        cy.get('[data-testid="compare-reverse"]').click();

        cy.get('#compare-from').should('have.value', REST_V2);
        cy.get('#compare-to').should('have.value', REST_V1);
        cy.location('hash').should(
            'contain',
            `from=${encodeURIComponent(REST_V2)}&to=${encodeURIComponent(REST_V1)}`
        );
        cy.get('.api-diff-content', { timeout: 10000 }).should('exist');
    });

    it('Should restore the selected version when the comparison is closed', () => {
        cy.visit(
            `${Cypress.env('catalogHomePage')}/index.html#/service/discoverableclient?version=${encodeURIComponent(
                REST_V2
            )}`
        );
        cy.get('#version-menu').should('have.value', REST_V2);

        cy.get('#compare-button').click();
        cy.get('.api-diff-content', { timeout: 10000 }).should('exist');
        cy.get('[data-testid="compare-close"]').click();

        cy.location('hash').should('eq', `#/service/discoverableclient?version=${encodeURIComponent(REST_V2)}`);
        cy.get('#version-menu').should('have.value', REST_V2);
        cy.get('.servers', { timeout: 10000 }).contains('/discoverableclient/api/v2');
    });
});
