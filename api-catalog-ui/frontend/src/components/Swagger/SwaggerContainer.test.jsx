/*
 * This program and the accompanying materials are made available under the terms of the
 * Eclipse Public License v2.0 which accompanies this distribution, and is available at
 * https://www.eclipse.org/legal/epl-v20.html
 *
 * SPDX-License-Identifier: EPL-2.0
 *
 * Copyright Contributors to the Zowe Project.
 */
import { render, screen } from '@testing-library/react';
import '@testing-library/jest-dom';
import SwaggerContainer from './SwaggerContainer';

jest.mock('./SwaggerUIApiml', () => ({
    __esModule: true,
    default: ({ service, tiles, selectedVersion }) => (
        <div
            data-testid="swagger-ui"
            data-service={service?.serviceId}
            data-tiles={String(tiles?.length)}
            data-version={String(selectedVersion)}
        />
    ),
}));

describe('Swagger Container', () => {
    it('forwards the Query-owned service, catalog tiles and selected version to Swagger', () => {
        const tiles = [{ id: 'static', services: [] }];
        render(
            <SwaggerContainer
                service={{ serviceId: 'apicatalog', apis: [] }}
                tiles={tiles}
                selectedVersion="v1"
            />
        );

        const ui = screen.getByTestId('swagger-ui');
        expect(ui).toHaveAttribute('data-service', 'apicatalog');
        expect(ui).toHaveAttribute('data-tiles', '1');
        expect(ui).toHaveAttribute('data-version', 'v1');
    });
});
