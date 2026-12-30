/*
 * This program and the accompanying materials are made available under the terms of the
 * Eclipse Public License v2.0 which accompanies this distribution, and is available at
 * https://www.eclipse.org/legal/epl-v20.html
 *
 * SPDX-License-Identifier: EPL-2.0
 *
 * Copyright Contributors to the Zowe Project.
 */
import { render } from '@testing-library/react';
import '@testing-library/jest-dom';
import { Provider } from 'react-redux';
import configureStore from 'redux-mock-store';
import { AppProviders } from '../../../app/AppProviders';
import { createTestQueryClient } from '../../../app/test-utils';
import { effectiveGateway } from '../../../features/catalog/catalogQueries';
import WizardInputsContainer from './WizardInputsContainer';

const mockStore = configureStore();

describe('WizardInputs Container', () => {
    it('should render the container with the cached catalog tiles', () => {
        const client = createTestQueryClient();
        client.setQueryData([1, effectiveGateway(), 'containers'], [
            { id: 'static', title: 'Static API Services', description: 'Static', version: '1.0.0', services: [] },
        ]);
        const store = mockStore({
            wizardReducer: {
                inputData: [],
            },
        });
        const data = {
            multiple: true,
            isMinion: false,
        };
        const container = render(
            <AppProviders client={client}>
                <Provider store={store}>
                    <WizardInputsContainer data={data} />
                </Provider>
            </AppProviders>
        );

        expect(container).not.toBeNull();
    });
});
