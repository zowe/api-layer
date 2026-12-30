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
import { MemoryRouter } from 'react-router';
import { SessionProvider } from '../../features/auth/session';
import LoginContainer from './LoginContainer';

jest.mock('../../services/user.service');

describe('Login Container', () => {
    let container;
    beforeEach(() => {
        container = render(
            <SessionProvider>
                <MemoryRouter initialEntries={['/login']}>
                    <LoginContainer />
                </MemoryRouter>
            </SessionProvider>
        );
    });

    it('should render the container', async () => {
        expect(container).not.toBeNull();
        expect(await screen.findByText('LOG IN')).toBeInTheDocument();
    });
});
