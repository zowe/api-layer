/*
 * This program and the accompanying materials are made available under the terms of the
 * Eclipse Public License v2.0 which accompanies this distribution, and is available at
 * https://www.eclipse.org/legal/epl-v20.html
 *
 * SPDX-License-Identifier: EPL-2.0
 *
 * Copyright Contributors to the Zowe Project.
 */

import getBaseUrl from '../helpers/urls';
import { ApiError, createApiError, createNetworkError } from './errors';

/** How the response body is decoded for a given contract (brief §4). */
export type BodyDecoder = 'json' | 'html' | 'text';

/**
 * Result of a request. `no-content` is the explicit 204 outcome; nothing is parsed in
 * that case, so callers cannot accidentally treat an empty 204 body as JSON.
 * For the JSON decoder `data` is `null` when a 2xx response carried an empty body.
 */
export type ApiResult<T> = { kind: 'data'; status: number; data: T } | { kind: 'no-content'; status: 204 };

export interface HttpRequestOptions {
    /** Overrides the base resolved by the client for this one request. */
    baseUrl?: string;
    signal?: AbortSignal;
    headers?: Record<string, string>;
    credentials?: RequestCredentials;
}

export interface HttpBodyOptions extends HttpRequestOptions {
    /** Raw request body, sent unchanged. */
    body?: string;
}

export interface HttpJsonBodyOptions extends HttpRequestOptions {
    /** Serialized as JSON with `Content-Type: application/json`. */
    json: unknown;
}

export interface HttpClientOptions {
    /** Resolves the API base URL. Called per request so location changes are honoured. */
    baseUrl?: () => string;
    /** Fetch implementation; injectable for tests. Defaults to the global fetch. */
    fetchImpl?: typeof fetch;
}

const ACCEPT_BY_DECODER: Record<BodyDecoder, string> = {
    json: 'application/json',
    html: 'text/html',
    text: 'text/plain',
};

function isAbortError(error: unknown): boolean {
    return error instanceof Error && error.name === 'AbortError';
}

function createAbortError(): Error {
    const error = new Error('The operation was aborted.');
    error.name = 'AbortError';
    return error;
}

function joinUrl(base: string, path: string): string {
    const trimmedBase = base.replace(/\/+$/, '');
    const trimmedPath = path.startsWith('/') ? path : `/${path}`;
    return `${trimmedBase}${trimmedPath}`;
}

function decodeBody<T>(decoder: BodyDecoder, responseText: string, status: number): T {
    if (decoder !== 'json') {
        return responseText as unknown as T;
    }
    if (responseText.trim() === '') {
        return null as unknown as T;
    }
    try {
        return JSON.parse(responseText) as T;
    } catch (error) {
        throw new ApiError('Invalid JSON response body', { status, bodyText: responseText, cause: error });
    }
}

/**
 * Typed HTTP client for the API Catalog REST contracts.
 *
 * Behaviour shared by every request: credentials are included (session cookie),
 * `X-Requested-With` matches the existing Catalog requests, abort signals are honoured
 * and not wrapped, 204 is reported before any parsing, and non-2xx responses become
 * {@link ApiError} carrying the APIML message numbers.
 */
export class ApiClient {
    private readonly resolveBaseUrl: () => string;

    private readonly fetchImpl: typeof fetch;

    constructor(options: HttpClientOptions = {}) {
        this.resolveBaseUrl = options.baseUrl ?? (() => getBaseUrl(undefined, undefined) as string);
        this.fetchImpl = options.fetchImpl ?? ((...args) => fetch(...args));
    }

    getJson<T>(path: string, options: HttpRequestOptions = {}): Promise<ApiResult<T | null>> {
        return this.send<T | null>(path, 'GET', { decoder: 'json', ...options });
    }

    getHtml(path: string, options: HttpRequestOptions = {}): Promise<ApiResult<string>> {
        return this.send<string>(path, 'GET', { decoder: 'html', ...options });
    }

    getText(path: string, options: HttpRequestOptions = {}): Promise<ApiResult<string>> {
        return this.send<string>(path, 'GET', { decoder: 'text', ...options });
    }

    postJson<T>(path: string, options: HttpJsonBodyOptions): Promise<ApiResult<T | null>> {
        return this.send<T | null>(path, 'POST', {
            decoder: 'json',
            ...options,
            body: JSON.stringify(options.json),
            contentType: 'application/json',
        });
    }

    /** POST with a raw text body (for example YAML) and the caller's content type. */
    postRaw<T>(path: string, options: HttpBodyOptions & { contentType: string }): Promise<ApiResult<T | null>> {
        return this.send<T | null>(path, 'POST', { decoder: 'json', ...options });
    }

    /** POST without a body (for example the static API refresh) that reads a JSON answer. */
    postEmpty<T>(path: string, options: HttpRequestOptions = {}): Promise<ApiResult<T | null>> {
        return this.send<T | null>(path, 'POST', { decoder: 'json', ...options });
    }

    private async send<T>(
        path: string,
        method: string,
        options: HttpRequestOptions & { decoder: BodyDecoder; body?: string; contentType?: string }
    ): Promise<ApiResult<T>> {
        const { signal, decoder, body, contentType } = options;

        if (signal?.aborted) {
            throw createAbortError();
        }

        const headers: Record<string, string> = {
            Accept: ACCEPT_BY_DECODER[decoder],
            'X-Requested-With': 'XMLHttpRequest',
            ...(contentType === undefined ? {} : { 'Content-Type': contentType }),
            ...(options.headers ?? {}),
        };

        const url = joinUrl(options.baseUrl ?? this.resolveBaseUrl(), path);

        let response: Response;
        try {
            response = await this.fetchImpl(url, {
                method,
                headers,
                body,
                credentials: options.credentials ?? 'include',
                ...(signal === undefined ? {} : { signal }),
            });
        } catch (error) {
            if (isAbortError(error)) {
                throw error;
            }
            throw createNetworkError(error);
        }

        if (response.status === 204) {
            return { kind: 'no-content', status: 204 };
        }

        const responseText = await response.text();

        if (!response.ok) {
            throw createApiError(
                response.status,
                response.statusText,
                responseText,
                response.headers.get('Content-Type')
            );
        }

        return { kind: 'data', status: response.status, data: decodeBody<T>(decoder, responseText, response.status) };
    }
}

/** Default client; the base URL is resolved from the Catalog configuration per request. */
export const apiClient = new ApiClient();
