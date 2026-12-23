/*
 * This program and the accompanying materials are made available under the terms of the
 * Eclipse Public License v2.0 which accompanies this distribution, and is available at
 * https://www.eclipse.org/legal/epl-v20.html
 *
 * SPDX-License-Identifier: EPL-2.0
 *
 * Copyright Contributors to the Zowe Project.
 */
import { act, fireEvent, render, screen, waitFor, within } from '@testing-library/react';
import '@testing-library/jest-dom';
import { Provider } from 'react-redux';
import configureStore from 'redux-mock-store';
import { applyMiddleware, createStore } from 'redux';
import { createEpicMiddleware } from 'redux-observable';
import { of, Subject } from 'rxjs';
import DashboardContainer from './DashboardContainer';
import { searchEpic } from '../../epics/search';
import { rootReducer } from '../../reducers';
import { fetchTilesSuccess } from '../../actions/catalog-tile-actions';
import {HashRouter} from "react-router";

const mockStore = configureStore();
jest.mock(
    '../Wizard/ConfirmDialogContainer.jsx',
    () =>
        // eslint-disable-next-line react/display-name
        function () {
            const ConfirmDialogContainer = 'ConfirmDialogContainerMock';
            return <ConfirmDialogContainer />;
        }
);

jest.mock(
    '../Wizard/WizardContainer.jsx',
    () =>
        // eslint-disable-next-line react/display-name
        function () {
            const WizardContainer = 'WizardContainerMock';
            return <WizardContainer />;
        }
);

it('filters the dashboard using an endpoint description returned by the Catalog', async () => {
    const description = 'Will evict all the invalidated tokens which are not relevant anymore';
    const path = '/auth/access-token/evict';
    const service = { serviceId: 'gateway', title: 'API Gateway', description: 'Routes requests' };
    const otherService = { serviceId: 'discovery', title: 'Discovery Service' };
    const ajax = jest.fn(() =>
        of({
            response: [
                {
                    serviceId: service.serviceId,
                    operations: [{ path, method: 'delete', summary: 'Remove invalidated tokens and rules' }],
                },
            ],
        })
    );
    const epic = createEpicMiddleware({ dependencies: { ajax } });
    const store = createStore(rootReducer, { authenticationReducer: { user: 'test-user' } }, applyMiddleware(epic));
    epic.run(searchEpic);

    render(
        <HashRouter>
            <Provider store={store}>
                <DashboardContainer />
            </Provider>
        </HashRouter>
    );

    act(() => {
        store.dispatch(fetchTilesSuccess([{ title: 'API Mediation Layer', services: [service, otherService] }]));
    });
    fireEvent.change(screen.getByRole('combobox'), { target: { value: description } });

    const tile = await screen.findByTestId('tile');
    expect(ajax).toHaveBeenCalledWith(
        expect.objectContaining({ url: expect.stringContaining(`/search?query=${encodeURIComponent(description)}`) })
    );
    expect(within(tile).getByText(service.title)).toBeInTheDocument();
    expect(within(tile).getByText(path)).toBeInTheDocument();
    expect(within(screen.getByTestId('search-suggestions')).getByText(path)).toBeInTheDocument();
    expect(screen.queryByText(otherService.title)).toBeNull();

    fireEvent.click(screen.getByRole('button', { name: 'Clear search' }));
    expect(screen.getByRole('combobox').value).toBe('');
    expect(screen.queryByText(path)).toBeNull();
});

it('distinguishes a pending search, an empty reply, and an unavailable endpoint search', async () => {
    const emptyReply = new Subject();
    const failedReply = new Subject();
    const ajax = jest.fn().mockReturnValueOnce(emptyReply).mockReturnValueOnce(failedReply);
    const epic = createEpicMiddleware({ dependencies: { ajax } });
    const store = createStore(rootReducer, { authenticationReducer: { user: 'test-user' } }, applyMiddleware(epic));
    epic.run(searchEpic);

    render(
        <HashRouter>
            <Provider store={store}>
                <DashboardContainer />
            </Provider>
        </HashRouter>
    );

    const service = { serviceId: 'gateway', title: 'API Gateway' };
    act(() => store.dispatch(fetchTilesSuccess([{ title: 'API Mediation Layer', services: [service] }])));
    const input = screen.getByRole('combobox');
    fireEvent.change(input, { target: { value: 'unknown operation' } });
    expect(screen.getByRole('status')).toHaveTextContent('Searching endpoints…');
    await waitFor(() => expect(ajax).toHaveBeenCalledTimes(1));
    act(() => emptyReply.next({ response: [] }));
    expect(screen.getByRole('status')).toHaveTextContent('No services found matching search criteria');

    fireEvent.change(input, { target: { value: 'gateway' } });
    expect(screen.getByRole('status')).toHaveTextContent('Searching endpoints…');
    expect(emptyReply.observed).toBe(false);
    await waitFor(() => expect(ajax).toHaveBeenCalledTimes(2));
    act(() => failedReply.error(new Error('Catalog unavailable')));
    expect(screen.getByRole('status')).toHaveTextContent('Endpoint search is unavailable.');
    expect(within(screen.getByTestId('tile')).getByText(service.title)).toBeInTheDocument();

    fireEvent.change(input, { target: { value: '' } });
    expect(screen.queryByText('Endpoint search is unavailable.')).not.toBeInTheDocument();
});

describe('Dashboard Container', () => {
    let store;
    let container;
    beforeEach(() => {
        const tiles = [{ title: 'test', id: '2', description: 'test', services: [{ title: 'test' }] }];
        store = mockStore({
            filtersReducer: {
                text: 'test',
            },
            tilesReducer: {
                tiles,
                services: tiles,
                error: null,
            },
            refreshStaticApisReducer: {
                error: {},
                refreshTimestamp: '',
            },
            authenticationReducer: {
                error: null,
            },
        });
        container = render(
            <HashRouter>
                <Provider store={store}>
                    <DashboardContainer />
                </Provider>
            </HashRouter>

        );
    });

    it('should render the container', () => {
        expect(container).not.toBeNull();
    });
});
