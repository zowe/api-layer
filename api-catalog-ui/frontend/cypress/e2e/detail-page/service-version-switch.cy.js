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

describe('>>> Service version change Test', () => {
    beforeEach(() => {
        cy.login(Cypress.env('username'), Cypress.env('password'));

        cy.contains('Version: ');

        cy.contains('Service Spring Onboarding Enabler sample application API').click();

        cy.visit(`${Cypress.env('catalogHomePage')}/index.html#/service/discoverableclient`);
    });

    it('Should contain version controls', () => {
        cy.get('.tabs-container').should('not.exist');
        cy.get('#version-menu').should('exist');
        cy.get('#version-menu option').should('have.length', 3);
        cy.get('#version-menu option').eq(0).should('have.text', 'zowe.apiml.discoverableclient.ws v1.0.0');
        cy.get('#version-menu option').eq(1).should('have.text', 'zowe.apiml.discoverableclient.rest v1.0.0');
        cy.get('#version-menu option').eq(2).should('have.text', 'zowe.apiml.discoverableclient.rest v2.0.0');
        cy.get('#compare-button').should('exist').and('contain.text', 'Compare API Versions');
    });

    it('Should change version when selecting version 2 and keep it in the URL', () => {
        cy.get('.servers').contains('discoverableclient/api/v1');

        cy.get('#version-menu').select('zowe.apiml.discoverableclient.rest v2.0.0');

        cy.location('hash').should('contain', 'version=zowe.apiml.discoverableclient.rest%20v2.0.0');
        cy.get('.servers', { timeout: 10000 }).contains('/discoverableclient/api/v2');
        cy.get('#version-menu').should('have.value', 'zowe.apiml.discoverableclient.rest v2.0.0');
    });

    it('Should open the API version selected in the URL', () => {
        const version = 'zowe.apiml.discoverableclient.rest v2.0.0';
        cy.visit(
            `${Cypress.env('catalogHomePage')}/index.html#/service/discoverableclient?version=${encodeURIComponent(
                version
            )}`
        );

        cy.get('#version-menu').should('have.value', version);
        cy.get('.servers', { timeout: 10000 }).contains('/discoverableclient/api/v2');
    });

    it('Should fall back to the default document for an unknown version in the URL', () => {
        cy.visit(`${Cypress.env('catalogHomePage')}/index.html#/service/discoverableclient?version=unknown%20v9`);

        cy.location('hash').should('not.contain', 'version=');
        cy.get('#version-menu').should('have.value', 'zowe.apiml.discoverableclient.rest v1.0.0');
        cy.get('.servers', { timeout: 10000 }).contains('/discoverableclient/api/v1');
    });
});
