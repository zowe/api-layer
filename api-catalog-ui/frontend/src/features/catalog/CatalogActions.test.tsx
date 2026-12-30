/*
 * This program and the accompanying materials are made available under the terms of the
 * Eclipse Public License v2.0 which accompanies this distribution, and is available at
 * https://www.eclipse.org/legal/epl-v20.html
 *
 * SPDX-License-Identifier: EPL-2.0
 *
 * Copyright Contributors to the Zowe Project.
 */

import { fireEvent, render, screen } from '@testing-library/react';
import '@testing-library/jest-dom';
import { MemoryRouter } from 'react-router';
import { AppProviders } from '../../app/AppProviders';
import { createTestQueryClient } from '../../app/test-utils';
import { useSession } from '../auth/session';
import CatalogActions from './CatalogActions';

jest.mock('../auth/session', () => ({ useSession: jest.fn() }));

const sessionMock = useSession as jest.Mock;

function renderActions(sessionOverrides: Record<string, unknown> = {}) {
    sessionMock.mockReturnValue({
        generation: 1,
        markSessionExpired: jest.fn(),
        status: 'authenticated',
        authentication: { showUpdatePassSuccess: false },
        clearUpdatePassSuccess: jest.fn(),
        ...sessionOverrides,
    });
    return render(
        <MemoryRouter initialEntries={['/catalog']}>
            <AppProviders client={createTestQueryClient()}>
                <CatalogActions />
            </AppProviders>
        </MemoryRouter>
    );
}

describe('Catalog actions', () => {
    it('keeps the Manage APIs menu in the page flow instead of the legacy header overlay bar', () => {
        renderActions();

        const actions = screen.getByTestId('catalog-actions');
        expect(actions).toHaveClass('catalog-actions');
        expect(document.querySelector('#dash-buttons')).toBeNull();
        const trigger = screen.getByRole('button', { name: 'Manage APIs' });
        expect(trigger).toHaveAttribute('aria-haspopup', 'menu');
        expect(screen.queryByRole('menu')).toBeNull();
    });

    it('opens onboarding from the menu without a wizard dialog', () => {
        renderActions();

        fireEvent.click(screen.getByRole('button', { name: 'Manage APIs' }));

        const link = screen.getByRole('menuitem', { name: /Onboard new API/ });
        expect(link).toHaveAttribute('href', '/onboarding');
        expect(link).toHaveAttribute('id', 'onboard-wizard-button');
        expect(screen.getByRole('menuitem', { name: /Refresh static APIs/ })).toHaveAttribute(
            'id',
            'refresh-api-button'
        );
        expect(screen.queryByRole('dialog')).toBeNull();
    });

    it('shows the password-changed notice reported by the session and dismisses it through the session', () => {
        const clearUpdatePassSuccess = jest.fn();
        renderActions({
            authentication: { showUpdatePassSuccess: true },
            clearUpdatePassSuccess,
        });

        expect(screen.getByText('Your mainframe password was successfully changed.')).toBeInTheDocument();

        fireEvent.click(screen.getByRole('button', { name: /close/i }));

        expect(clearUpdatePassSuccess).toHaveBeenCalledTimes(1);
    });

    it('shows no password-changed notice in an ordinary session', () => {
        renderActions();

        expect(screen.queryByText('Your mainframe password was successfully changed.')).toBeNull();
    });
});
