/*
 * This program and the accompanying materials are made available under the terms of the
 * Eclipse Public License v2.0 which accompanies this distribution, and is available at
 * https://www.eclipse.org/legal/epl-v20.html
 *
 * SPDX-License-Identifier: EPL-2.0
 *
 * Copyright Contributors to the Zowe Project.
 */
import { fireEvent, render, screen, waitFor } from '@testing-library/react';
import '@testing-library/jest-dom';
import { MemoryRouter } from 'react-router';
import { Provider } from 'react-redux';
import { configureStore } from '@reduxjs/toolkit';
import { AppProviders } from '../../app/AppProviders';
import { createTestQueryClient } from '../../app/test-utils';
import { rootReducer } from '../../reducers';
import { effectiveGateway } from './catalogQueries';
import CatalogActions from './CatalogActions';

function createStore() {
    return configureStore({
        reducer: rootReducer,
        middleware: (getDefaultMiddleware) =>
            getDefaultMiddleware({ immutableCheck: false, serializableCheck: false }),
    });
}

function renderActions(store = createStore(), client = createTestQueryClient()) {
    return render(
        <MemoryRouter initialEntries={['/catalog']}>
            <AppProviders client={client}>
                <Provider store={store}>
                    <CatalogActions />
                </Provider>
            </AppProviders>
        </MemoryRouter>
    );
}

describe('Catalog actions', () => {
    it('refreshes static APIs and invalidates the cached catalog tiles', async () => {
        const client = createTestQueryClient();
        const key = [1, effectiveGateway(), 'containers'];
        client.setQueryData(key, []);
        const response = {
            ok: true,
            status: 200,
            statusText: 'OK',
            json: () => Promise.resolve({ errors: [] }),
            text: () => Promise.resolve('{"errors":[]}'),
        };
        const fetchMock = jest.fn(() => Promise.resolve(response));
        global.fetch = fetchMock;

        renderActions(createStore(), client);

        fireEvent.click(screen.getByRole('button', { name: 'Refresh Static APIs' }));

        await waitFor(() => expect(client.getQueryState(key)?.isInvalidated).toBe(true));
        expect(String(fetchMock.mock.calls[0][0])).toContain('/static-api/refresh');
    });

    it('keeps the catalog actions in the page flow instead of the legacy header overlay bar', () => {
        renderActions();

        const actions = screen.getByTestId('catalog-actions');
        expect(actions).toHaveClass('catalog-actions');
        expect(document.querySelector('#dash-buttons')).toBeNull();
        expect(screen.getByRole('link', { name: 'Onboard New API' })).toBeInTheDocument();
        expect(screen.getByRole('button', { name: 'Refresh Static APIs' })).toBeInTheDocument();
    });

    it('links onboarding to the protected onboarding route without a wizard dialog', () => {
        renderActions();

        const link = screen.getByRole('link', { name: 'Onboard New API' });
        expect(link).toHaveAttribute('href', '/onboarding');
        expect(link).toHaveAttribute('id', 'onboard-wizard-button');
        expect(screen.queryByRole('dialog')).toBeNull();
    });
});
