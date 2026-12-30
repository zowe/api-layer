/*
 * This program and the accompanying materials are made available under the terms of the
 * Eclipse Public License v2.0 which accompanies this distribution, and is available at
 * https://www.eclipse.org/legal/epl-v20.html
 *
 * SPDX-License-Identifier: EPL-2.0
 *
 * Copyright Contributors to the Zowe Project.
 */

import { ApiError } from '../../api/errors';
import { DEFAULT_POLLING, createRetryPolicy, readPollingConfig, retryDelayMs, shouldStopRetrying } from './polling';

const MESSAGE_104 = new ApiError('500 ZWEAM104E: Updating the service registry', {
    status: 500,
    messages: [
        {
            messageNumber: 'ZWEAM104',
            messageContent: 'Updating the service registry',
            messageType: 'ERROR',
        },
    ],
});

describe('polling configuration', () => {
    it('documents the production defaults: 30 s, 300 ms debounce, ten retries, 1000 ms scaling', () => {
        expect(DEFAULT_POLLING).toEqual({ period: 30000, debounce: 300, maxRetries: 10, scalingDuration: 1000 });
    });

    it('reads the configured values from the build environment', () => {
        expect(
            readPollingConfig({
                VITE_STATUS_UPDATE_PERIOD: '30000',
                VITE_STATUS_UPDATE_DEBOUNCE: '300',
                VITE_STATUS_UPDATE_MAX_RETRIES: '10',
                VITE_STATUS_UPDATE_SCALING_DURATION: '1000',
            })
        ).toEqual({ period: 30000, debounce: 300, maxRetries: 10, scalingDuration: 1000 });
    });

    it('keeps the production defaults for missing or non-numeric values', () => {
        expect(readPollingConfig({})).toEqual(DEFAULT_POLLING);
        expect(
            readPollingConfig({
                VITE_STATUS_UPDATE_PERIOD: 'soon',
                VITE_STATUS_UPDATE_DEBOUNCE: '',
                VITE_STATUS_UPDATE_MAX_RETRIES: 'NaN',
                VITE_STATUS_UPDATE_SCALING_DURATION: '0',
            })
        ).toEqual(DEFAULT_POLLING);
    });

    it('accepts a zero debounce and zero retries (no retry at all)', () => {
        expect(
            readPollingConfig({
                VITE_STATUS_UPDATE_DEBOUNCE: '0',
                VITE_STATUS_UPDATE_MAX_RETRIES: '0',
            })
        ).toMatchObject({ debounce: 0, maxRetries: 0 });
    });
});

describe('retry policy', () => {
    it('stops at once on the terminating status codes 500, 401 and 403', () => {
        expect(shouldStopRetrying(new ApiError('unauthorized', { status: 401 }))).toBe(true);
        expect(shouldStopRetrying(new ApiError('forbidden', { status: 403 }))).toBe(true);
        expect(shouldStopRetrying(new ApiError('server error', { status: 500 }))).toBe(true);
        // A missing service ends that poll too (brief §4 "Service query").
        expect(shouldStopRetrying(new ApiError('not found', { status: 404 }))).toBe(true);
    });

    it('keeps retrying transient failures and network errors', () => {
        expect(shouldStopRetrying(new ApiError('gateway timeout', { status: 504 }))).toBe(false);
        expect(shouldStopRetrying(new ApiError('unavailable', { status: 503 }))).toBe(false);
        expect(shouldStopRetrying(new ApiError('network', { status: 0 }))).toBe(false);
        expect(shouldStopRetrying(new Error('plain'))).toBe(false);
        expect(shouldStopRetrying(undefined)).toBe(false);
    });

    it('overrides the termination for the ZWEAM104 message number', () => {
        expect(shouldStopRetrying(MESSAGE_104)).toBe(false);
    });

    it('uses a linear delay of scalingDuration x attempt', () => {
        const config = { ...DEFAULT_POLLING, scalingDuration: 1000 };
        expect(retryDelayMs(0, config)).toEqual(1000);
        expect(retryDelayMs(1, config)).toEqual(2000);
        expect(retryDelayMs(9, config)).toEqual(10000);
    });

    it('retries up to the ceiling, reports each attempt and refuses a terminal error', () => {
        const onRetry = jest.fn();
        const policy = createRetryPolicy(
            { period: 30000, debounce: 300, maxRetries: 2, scalingDuration: 1000 },
            onRetry
        );
        const transient = new ApiError('unavailable', { status: 503 });

        expect(policy.retry(0, transient)).toBe(true);
        expect(policy.retry(1, transient)).toBe(true);
        expect(policy.retry(2, transient)).toBe(false);
        expect(onRetry.mock.calls).toEqual([
            [1, 2],
            [2, 2],
        ]);

        onRetry.mockClear();
        expect(policy.retry(0, new ApiError('forbidden', { status: 403 }))).toBe(false);
        expect(policy.retry(0, MESSAGE_104)).toBe(true);
        expect(onRetry).toHaveBeenCalledWith(1, 2);
    });
});
