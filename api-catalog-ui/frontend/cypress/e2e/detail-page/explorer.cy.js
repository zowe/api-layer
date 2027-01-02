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

// OpenAPI Explorer (E2-E12): navigation and filtering, the `?op=` URL contract, the narrow layout,
// the response status buttons and the Schemas tab. Everything is addressed through the E10 test
// ids and the E4 operation key (`data-operation-id`): the Explorer renders its own operation list
// and detail, Swagger UI stays the engine only.
describe('>>> OpenAPI Explorer Test', () => {
    const GATEWAY = {
        tile: 'API Gateway',
        id: 'gateway',
        // Operations of the gateway document: a POST with a documented 204 and 401 response and a
        // GET, so the method filter, the ?op= key and the response status buttons are exercised.
        loginOp: 'loginUsingPOST',
        versionOp: 'VersionInfoUsingGET',
    };

    beforeEach(() => {
        cy.login(Cypress.env('username'), Cypress.env('password'));
        cy.contains('Version: ');
    });

    const visitGateway = () => {
        cy.contains(GATEWAY.tile).click();
        cy.visit(`${Cypress.env('catalogHomePage')}/index.html#/service/${GATEWAY.id}`);
        cy.get('[data-testid="explorer"]').should('exist');
        cy.get('[data-testid="explorer-operation"]').should('have.length.gte', 1);
    };

    it('filters the operation list by search text and HTTP method', () => {
        visitGateway();

        cy.get('[data-testid="explorer-operation"]').then(($rows) => {
            const total = $rows.length;

            cy.get('[data-testid="explorer-search"]').type('login');
            cy.get('[data-testid="explorer-operation"]').should('have.length.lt', total);
            cy.get(`[data-testid="explorer-operation"][data-operation-id="${GATEWAY.loginOp}"]`).should('exist');
            cy.get('[data-testid="explorer-result"]').should('contain', 'match');

            cy.get('[data-testid="explorer-search"]').clear().type('zzz-no-operation-matches');
            cy.get('[data-testid="explorer-operation"]').should('have.length', 0);
            cy.get('[data-testid="explorer-empty"]').should('be.visible');

            // Clear filters returns the whole list.
            cy.get('[data-testid="explorer-empty"] button').click();
            cy.get('[data-testid="explorer-search"]').should('have.value', '');
            cy.get('[data-testid="explorer-operation"]').should('have.length', total);

            // Method filter: only the operations of that method remain. Each check is a retrying
            // assertion on the document, so it settles after the re-render the selection triggers,
            // and the status line must count exactly the rows the list renders: a row left behind
            // (for example an orphaned row from two operations sharing a React key) fails the
            // count and the method check.
            cy.get('[data-testid="explorer-method-filter"]').select('post');
            cy.get('[data-testid="explorer-result"]').should(($status) => {
                const count = Number(/\d+/.exec($status.text())[0]);
                expect(count).to.be.at.least(1);
                const $rows = $status.closest('.explorer-panel').find('[data-testid="explorer-operation"]');
                expect($rows.length).to.equal(count);
                $rows.each((_index, row) => {
                    expect(row.querySelector('.explorer-method').textContent.trim()).to.equal('POST');
                });
            });
            cy.get(`[data-testid="explorer-operation"][data-operation-id="${GATEWAY.loginOp}"]`).should('exist');
            cy.get(`[data-testid="explorer-operation"][data-operation-id="${GATEWAY.versionOp}"]`).should('not.exist');

            cy.get('[data-testid="explorer-method-filter"]').select('get');
            cy.get('[data-testid="explorer-result"]').should(($status) => {
                const count = Number(/\d+/.exec($status.text())[0]);
                expect(count).to.be.at.least(1);
                const $rows = $status.closest('.explorer-panel').find('[data-testid="explorer-operation"]');
                expect($rows.length).to.equal(count);
                $rows.each((_index, row) => {
                    expect(row.querySelector('.explorer-method').textContent.trim()).to.equal('GET');
                });
            });
            cy.get(`[data-testid="explorer-operation"][data-operation-id="${GATEWAY.versionOp}"]`).should('exist');
            cy.get(`[data-testid="explorer-operation"][data-operation-id="${GATEWAY.loginOp}"]`).should('not.exist');
        });
    });

    it('selects the operation named in the URL and keeps each selection in the URL', () => {
        visitGateway();

        cy.visit(
            `${Cypress.env('catalogHomePage')}/index.html#/service/${GATEWAY.id}?op=${encodeURIComponent(
                GATEWAY.loginOp
            )}`
        );

        cy.get(`[data-testid="explorer-operation"][data-operation-id="${GATEWAY.loginOp}"]`).should(
            'have.attr',
            'aria-current',
            'true'
        );
        cy.get('[data-testid="explorer-operation-heading"]').should('not.be.empty');
        cy.get('[data-testid="explorer-route"]').should('contain', 'login');

        // Selecting another operation pushes it into the URL (E4/Q6).
        cy.get(`[data-testid="explorer-operation"][data-operation-id="${GATEWAY.versionOp}"]`).click();

        cy.location('hash').should('contain', `op=${encodeURIComponent(GATEWAY.versionOp)}`);
        cy.get(`[data-testid="explorer-operation"][data-operation-id="${GATEWAY.versionOp}"]`).should(
            'have.attr',
            'aria-current',
            'true'
        );
        cy.get(`[data-testid="explorer-operation"][data-operation-id="${GATEWAY.loginOp}"]`).should(
            'not.have.attr',
            'aria-current'
        );
    });

    it('shows one pane on a phone viewport and returns to the list on Back', () => {
        cy.viewport(390, 844);
        visitGateway();

        cy.get('[data-testid="explorer-nav"]').should('be.visible');
        cy.get('[data-testid="explorer-detail"]').should('not.be.visible');

        cy.get('[data-testid="explorer-operation"]').first().click();

        cy.get('[data-testid="explorer-detail"]').should('be.visible');
        cy.get('[data-testid="explorer-nav"]').should('not.be.visible');
        cy.location('hash').should('contain', 'op=');

        cy.get('[data-testid="explorer-back"]').click();

        cy.get('[data-testid="explorer-nav"]').should('be.visible');
        cy.get('[data-testid="explorer-detail"]').should('not.be.visible');
        cy.location('hash').should('not.contain', 'op=');
    });

    it('switches the shown response with the response status buttons', () => {
        visitGateway();

        cy.get(`[data-testid="explorer-operation"][data-operation-id="${GATEWAY.loginOp}"]`).click();

        // The login operation documents 204 and 401; the first 2xx response is preselected.
        cy.get('[data-testid="explorer-status"]').should('have.length.gte', 2);
        cy.get('[data-testid="explorer-status"][data-status="204"]').should('have.attr', 'aria-pressed', 'true');
        cy.get('[data-testid="explorer-response"]').should('have.attr', 'data-status', '204');

        cy.get('[data-testid="explorer-status"][data-status="401"]').click();

        cy.get('[data-testid="explorer-status"][data-status="401"]').should('have.attr', 'aria-pressed', 'true');
        cy.get('[data-testid="explorer-status"][data-status="204"]').should('have.attr', 'aria-pressed', 'false');
        cy.get('[data-testid="explorer-response"]').should('have.attr', 'data-status', '401');
        cy.get('[data-testid="explorer-response"]').should('contain', 'Invalid credentials');
    });

    it('lists the document schemas and selects an operation from Used by', () => {
        visitGateway();

        cy.get('[data-testid="explorer-schemas-tab"]').click();
        cy.get('[data-testid="explorer-schema"]').should('have.length.gte', 1);

        cy.get('[data-testid="explorer-schema"]').then(($schemas) => {
            const count = $schemas.length;
            // A document may declare schemas no operation references; select the schemas in turn
            // until one lists the operations that use it, then follow its first Used by entry.
            const selectSchemaUsedByOperation = (index) => {
                cy.get('[data-testid="explorer-schema"]').eq(index).click();
                cy.get('[data-testid="explorer-schema-detail"]').should('exist');
                cy.get('[data-testid="explorer-schema-model"]').should('exist');
                cy.get('[data-testid="explorer-schema-used-by-section"]').should('exist');
                cy.get('[data-testid="explorer-schema-detail"]').then(($detail) => {
                    if ($detail.find('[data-testid="explorer-schema-used-by"]').length > 0) {
                        cy.wrap($detail).find('[data-testid="explorer-schema-used-by"]').first().click();
                        cy.get('[data-testid="explorer-operations-tab"]').should('have.attr', 'aria-selected', 'true');
                        cy.get('[data-testid="explorer-operation"][aria-current="true"]').should('have.length', 1);
                        cy.get('[data-testid="explorer-operation-heading"]').should('not.be.empty');
                        return;
                    }
                    if (index + 1 < count) {
                        selectSchemaUsedByOperation(index + 1);
                        return;
                    }
                    throw new Error('no schema of the document is referenced by an operation');
                });
            };
            selectSchemaUsedByOperation(0);
        });
    });
});
