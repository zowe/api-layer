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
import { createApiError } from '../../api/errors';
import DiagnosticAlert, { copyDiagnosticText } from './DiagnosticAlert';
import { diagnose } from './diagnose';

function forbidden() {
    return diagnose(
        createApiError(
            403,
            'Forbidden',
            JSON.stringify({
                messages: [
                    {
                        messageNumber: 'ZWEAS102E',
                        messageContent: 'The request was refused',
                        messageComponent: 'apiml-gateway',
                        messageInstanceId: 'gateway-1',
                    },
                ],
            }),
            'application/json'
        ),
        { subject: 'catalog', lead: 'The service list could not be retrieved.' }
    );
}

describe('DiagnosticAlert', () => {
    const originalClipboard = navigator.clipboard;

    afterEach(() => {
        Object.defineProperty(navigator, 'clipboard', { configurable: true, value: originalClipboard });
    });

    it('renders an accessible alert with cause, action, message number and permitted instance information', () => {
        render(<DiagnosticAlert diagnostic={forbidden()} testId="probe" messageTestId="probe-message" />);

        const alert = screen.getByRole('alert');
        expect(alert).toHaveAttribute('data-diagnostic-kind', 'permission');
        expect(screen.getByTestId('probe-message')).toHaveTextContent('The service list could not be retrieved.');
        expect(screen.getByTestId('probe-message')).toHaveTextContent('ZWEAS102E');
        expect(screen.getByTestId('probe-number')).toHaveTextContent('ZWEAS102E');
        expect(screen.getByTestId('probe-instance')).toHaveTextContent('apiml-gateway · gateway-1');
        expect(alert).toHaveTextContent('Ask an administrator for access');
        expect(screen.getByRole('heading', { name: 'Permission required' })).toBeInTheDocument();
    });

    it('offers an explicit retry when the diagnosis is retryable and the screen passes a handler', () => {
        const onRetry = jest.fn();
        const { rerender } = render(
            <DiagnosticAlert diagnostic={forbidden()} testId="probe" onRetry={onRetry} retryTestId="probe-retry" />
        );

        fireEvent.click(screen.getByTestId('probe-retry'));
        expect(onRetry).toHaveBeenCalledTimes(1);

        rerender(
            <DiagnosticAlert
                diagnostic={{ ...forbidden(), retryable: false }}
                testId="probe"
                onRetry={onRetry}
                retryTestId="probe-retry"
            />
        );
        expect(screen.queryByTestId('probe-retry')).not.toBeInTheDocument();
    });

    it('copies redacted details and announces that the copy happened', async () => {
        const writeText = jest.fn(() => Promise.resolve());
        Object.defineProperty(navigator, 'clipboard', { configurable: true, value: { writeText } });
        const diagnostic = diagnose(
            createApiError(
                500,
                '',
                JSON.stringify({
                    messages: [
                        {
                            messageNumber: 'ZWEAM101E',
                            messageContent: 'Failed with Authorization: Basic dXNlcjpwYXNz',
                        },
                    ],
                }),
                'application/json'
            ),
            { subject: 'service', serviceId: 'svc' }
        );
        render(<DiagnosticAlert diagnostic={diagnostic} testId="probe" />);

        fireEvent.click(screen.getByTestId('probe-copy'));

        await waitFor(() => expect(screen.getByTestId('probe-copied')).toBeInTheDocument());
        expect(writeText).toHaveBeenCalledTimes(1);
        const copied = String((writeText as jest.Mock).mock.calls[0][0]);
        expect(copied).toContain('Message number: ZWEAM101E');
        expect(copied).not.toContain('dXNlcjpwYXNz');
        expect(copied).toContain('[redacted]');
    });

    it('reports a failed copy instead of claiming it succeeded', async () => {
        type DocumentWithExecCommand = {
            execCommand?: (commandId: string, showUI?: boolean, value?: string) => boolean;
        };
        const writeText = jest.fn(() => Promise.reject(new Error('denied')));
        Object.defineProperty(navigator, 'clipboard', { configurable: true, value: { writeText } });
        const executeCommand = jest.fn(() => false);
        const doc = document as unknown as DocumentWithExecCommand;
        const original = doc.execCommand;
        doc.execCommand = executeCommand;
        render(<DiagnosticAlert diagnostic={forbidden()} testId="probe" />);

        fireEvent.click(screen.getByTestId('probe-copy'));

        await waitFor(() => expect(executeCommand).toHaveBeenCalledWith('copy'));
        expect(screen.queryByTestId('probe-copied')).not.toBeInTheDocument();
        doc.execCommand = original;
    });

    it('keeps the same alert element when a poll repeats the same diagnosis', () => {
        const diagnostic = forbidden();
        const { rerender } = render(<DiagnosticAlert diagnostic={diagnostic} testId="probe" />);
        const first = screen.getByRole('alert');

        rerender(<DiagnosticAlert diagnostic={forbidden()} testId="probe" />);

        expect(screen.getByRole('alert')).toBe(first);
        expect(first).toHaveTextContent('The service list could not be retrieved.');
    });

    it('returns false from the copy helper when the browser has no clipboard at all', async () => {
        type DocumentWithExecCommand = {
            execCommand?: (commandId: string, showUI?: boolean, value?: string) => boolean;
        };
        Object.defineProperty(navigator, 'clipboard', { configurable: true, value: undefined });
        const doc = document as unknown as DocumentWithExecCommand;
        const original = doc.execCommand;
        doc.execCommand = undefined;

        await expect(copyDiagnosticText('text')).resolves.toBe(false);
        doc.execCommand = original;
    });
});
