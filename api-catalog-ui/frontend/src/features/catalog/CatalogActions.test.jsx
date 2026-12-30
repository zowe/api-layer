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
import { Provider } from 'react-redux';
import { configureStore } from '@reduxjs/toolkit';
import { AppProviders } from '../../app/AppProviders';
import { createTestQueryClient } from '../../app/test-utils';
import { rootReducer } from '../../reducers';
import { effectiveGateway } from './catalogQueries';
import { SELECT_ENABLER } from '../../constants/wizard-constants';
import CatalogActions from './CatalogActions';

jest.mock('../../components/Wizard/WizardContainer', () => ({ __esModule: true, default: () => null }));
jest.mock('../../components/Wizard/ConfirmDialogContainer', () => ({ __esModule: true, default: () => null }));
jest.mock('../../components/Wizard/DialogDropdown', () => ({
    __esModule: true,
    default: ({ selectEnabler }) => (
        <button type="button" data-testid="pick-enabler" onClick={() => selectEnabler('Plain Java')}>
            Onboard new API
        </button>
    ),
}));

function createStore(recordedActions = []) {
    const recorder = () => (next) => (action) => {
        recordedActions.push(action);
        return next(action);
    };
    return configureStore({
        reducer: rootReducer,
        middleware: (getDefaultMiddleware) =>
            getDefaultMiddleware({ immutableCheck: false, serializableCheck: false }).concat(recorder),
    });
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

        render(
            <AppProviders client={client}>
                <Provider store={createStore()}>
                    <CatalogActions />
                </Provider>
            </AppProviders>
        );

        fireEvent.click(screen.getByRole('button', { name: 'Refresh Static APIs' }));

        await waitFor(() => expect(client.getQueryState(key)?.isInvalidated).toBe(true));
        expect(String(fetchMock.mock.calls[0][0])).toContain('/static-api/refresh');
    });

    it('keeps the catalog actions in the page flow instead of the legacy header overlay bar', () => {
        const client = createTestQueryClient();
        render(
            <AppProviders client={client}>
                <Provider store={createStore()}>
                    <CatalogActions />
                </Provider>
            </AppProviders>
        );

        const actions = screen.getByTestId('catalog-actions');
        expect(actions).toHaveClass('catalog-actions');
        expect(document.querySelector('#dash-buttons')).toBeNull();
        expect(screen.getByTestId('pick-enabler')).toBeInTheDocument();
        expect(screen.getByRole('button', { name: 'Refresh Static APIs' })).toBeInTheDocument();
    });

    it('passes the cached catalog tiles when an onboarding method is selected', () => {
        const client = createTestQueryClient();
        client.setQueryData([1, effectiveGateway(), 'containers'], [
            { id: 'static', title: 'Static API Services', description: '', version: '1.0.0', services: [] },
        ]);
        const recorded = [];
        const store = createStore(recorded);

        render(
            <AppProviders client={client}>
                <Provider store={store}>
                    <CatalogActions />
                </Provider>
            </AppProviders>
        );

        fireEvent.click(screen.getByTestId('pick-enabler'));

        const selectAction = recorded.find((action) => action.type === SELECT_ENABLER);
        expect(selectAction).toBeDefined();
        expect(selectAction.payload).toEqual({ enablerName: 'Plain Java', tiles: ['Static API Services'] });
        expect(store.getState().wizardReducer.enablerName).toEqual('Plain Java');
    });
});
