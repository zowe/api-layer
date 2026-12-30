/*
 * This program and the accompanying materials are made available under the terms of the
 * Eclipse Public License v2.0 which accompanies this distribution, and is available at
 * https://www.eclipse.org/legal/epl-v20.html
 *
 * SPDX-License-Identifier: EPL-2.0
 *
 * Copyright Contributors to the Zowe Project.
 */

import { toast } from 'react-toastify';
import { isApiError } from '../../api/errors';

/** Polling configuration of the catalog status requests (brief §4 "State and lifecycle"). */
export interface PollingConfig {
    /** Interval between two polls, in milliseconds. */
    period: number;
    /** Coalescing window before the first request of a mounted screen, in milliseconds. */
    debounce: number;
    /** How many times a failed request is retried before the failure is shown and polling stops. */
    maxRetries: number;
    /** Base delay of the linear retry backoff, in milliseconds. */
    scalingDuration: number;
}

/**
 * Production defaults: 30 s poll period, 300 ms debounce, ten retries, 1000 ms linear backoff.
 * The deployment can override each value through the `VITE_STATUS_UPDATE_*` variables.
 */
export const DEFAULT_POLLING: PollingConfig = {
    period: 30000,
    debounce: 300,
    maxRetries: 10,
    scalingDuration: 1000,
};

/**
 * HTTP statuses that end the retry loop at once: a refused session (401), a refusal (403), a
 * server failure (500) and a missing service (404 — brief §4 "Handle 404 distinctly and stop
 * that poll") are not transient.
 */
export const TERMINATING_STATUS_CODES: readonly number[] = [500, 401, 403, 404];

/** APIML message codes that override the termination rule, as the legacy polling epic did. */
export const EXCLUDED_MESSAGE_CODES: readonly string[] = ['ZWEAM104'];

/** Toast id of the retry notice, shared so a successful request can dismiss it. */
export const RETRY_TOAST_ID = 9998;

function numberAtLeast(raw: unknown, minimum: number, fallback: number): number {
    if (raw === undefined || raw === null || raw === '') {
        return fallback;
    }
    const value = Number(raw);
    return Number.isFinite(value) && value >= minimum ? value : fallback;
}

/**
 * Resolve the polling configuration from the build environment. A missing or non-numeric value
 * keeps the production default instead of disabling polling with `NaN`.
 */
export function readPollingConfig(
    env: Record<string, unknown> = import.meta.env as unknown as Record<string, unknown>
): PollingConfig {
    return {
        period: numberAtLeast(env.VITE_STATUS_UPDATE_PERIOD, 1, DEFAULT_POLLING.period),
        debounce: numberAtLeast(env.VITE_STATUS_UPDATE_DEBOUNCE, 0, DEFAULT_POLLING.debounce),
        maxRetries: numberAtLeast(env.VITE_STATUS_UPDATE_MAX_RETRIES, 0, DEFAULT_POLLING.maxRetries),
        scalingDuration: numberAtLeast(env.VITE_STATUS_UPDATE_SCALING_DURATION, 1, DEFAULT_POLLING.scalingDuration),
    };
}

/**
 * Whether an error ends the retry loop. A terminating status code stops it, unless the server
 * answered with an excluded APIML message number (ZWEAM104), which keeps the request retrying.
 */
export function shouldStopRetrying(error: unknown): boolean {
    if (!isApiError(error)) {
        return false;
    }
    if (!TERMINATING_STATUS_CODES.includes(error.status)) {
        return false;
    }
    const code = error.messageNumber;
    return !(code !== undefined && EXCLUDED_MESSAGE_CODES.includes(code));
}

/** Linear backoff: 1× scaling on the first retry, 2× on the second, … */
export function retryDelayMs(attemptIndex: number, config: PollingConfig): number {
    return config.scalingDuration * (attemptIndex + 1);
}

/** Called for every scheduled retry with the 1-based attempt number and the retry ceiling. */
export type RetryListener = (attempt: number, maxRetries: number) => void;

export interface RetryPolicy {
    retry: (failureCount: number, error: unknown) => boolean;
    retryDelay: (attemptIndex: number) => number;
}

/**
 * TanStack Query `retry`/`retryDelay` options matching the legacy polling epic: the request runs
 * once plus up to `maxRetries` retries, each waiting `scalingDuration × attempt`, and a terminal
 * error ends the loop without a retry. TanStack passes the number of failures so far (zero-based),
 * so the ceiling is `failureCount >= maxRetries`; the listener reports the 1-based attempt number.
 */
export function createRetryPolicy(config: PollingConfig, onRetry?: RetryListener): RetryPolicy {
    return {
        retry: (failureCount: number, error: unknown): boolean => {
            if (shouldStopRetrying(error) || failureCount >= config.maxRetries) {
                return false;
            }
            onRetry?.(failureCount + 1, config.maxRetries);
            return true;
        },
        retryDelay: (attemptIndex: number): number => retryDelayMs(attemptIndex, config),
    };
}

/** User-facing retry notice, worded as the legacy polling toast. */
export function notifyRetryToast(attempt: number, maxRetries: number): void {
    toast.warn(`Could not get a response when fetching tile info, retrying (attempt ${attempt} of ${maxRetries})`, {
        autoClose: false,
        toastId: RETRY_TOAST_ID,
    });
}

export function dismissRetryToast(): void {
    toast.dismiss(RETRY_TOAST_ID);
}
