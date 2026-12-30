/*
 * This program and the accompanying materials are made available under the terms of the
 * Eclipse Public License v2.0 which accompanies this distribution, and is available at
 * https://www.eclipse.org/legal/epl-v20.html
 *
 * SPDX-License-Identifier: EPL-2.0
 *
 * Copyright Contributors to the Zowe Project.
 */

/**
 * Verbose message level block some client-side message constants carry
 * (`levelInt`, `levelStr`, `levelChar`). It is never what the server sends:
 * `org.zowe.apiml.message.core.MessageType` is a plain enum with no `@JsonValue`,
 * so Jackson writes the enum name as a plain string.
 */
export interface ApiMessageLevel {
    levelInt?: number;
    levelStr?: string;
    levelChar?: string;
}

/**
 * Message type of an APIML message. The wire form is the severity name
 * ("ERROR", "WARNING", "INFO", ...); the verbose object form is accepted as well
 * for client-side messages that carry the Java enum fields.
 */
export type ApiMessageType = string | ApiMessageLevel;

/**
 * One entry of the `messages` array returned by APIML error responses.
 * The message number (for example ZWEAT412E) is the user-facing contract; it is
 * preserved verbatim so existing error rendering keeps working.
 */
export interface ApiMessage {
    messageKey?: string;
    messageNumber: string;
    messageContent: string;
    messageType?: ApiMessageType;
    /** Optional server-reported instance information; only shown when the server returned it. */
    messageInstanceId?: string;
    messageComponent?: string;
    messageSource?: string;
}

/**
 * Body shape of an APIML error response. `message` is the fallback used by
 * non-message responses (for example a plain gateway error body).
 */
export interface ApiErrorBody {
    messages: ApiMessage[];
    message?: string;
}

export interface ApiErrorOptions {
    status: number;
    messages?: ApiMessage[];
    message?: string;
    bodyText?: string;
    cause?: unknown;
}

function isRecord(value: unknown): value is Record<string, unknown> {
    return typeof value === 'object' && value !== null;
}

/**
 * A blank string is not a message: HTTP/2 responses carry no status text and
 * servers sometimes answer with an empty message field, both of which must fall
 * through to the next fallback instead of rendering as an empty message.
 */
function nonBlank(value: string | undefined): string | undefined {
    return value === undefined || value.trim() === '' ? undefined : value;
}

function isApiMessage(value: unknown): value is ApiMessage {
    return (
        isRecord(value) &&
        typeof value.messageNumber === 'string' &&
        typeof value.messageContent === 'string' &&
        (value.messageKey === undefined || typeof value.messageKey === 'string') &&
        (value.messageType === undefined || typeof value.messageType === 'string' || isRecord(value.messageType)) &&
        (value.messageInstanceId === undefined || typeof value.messageInstanceId === 'string') &&
        (value.messageComponent === undefined || typeof value.messageComponent === 'string') &&
        (value.messageSource === undefined || typeof value.messageSource === 'string')
    );
}

/**
 * Error raised for any HTTP response that is not 2xx, or for a network failure
 * (`status` 0). The body keeps the APIML messages so callers can read the message
 * number and level instead of parsing the text again.
 */
export class ApiError extends Error {
    readonly status: number;

    /** APIML messages from the response body, in server order (empty when not provided). */
    readonly messages: readonly ApiMessage[];

    /** Raw response text, for diagnostics; never contains credentials. */
    readonly bodyText: string | null;

    /** Error body in the shape existing error renderers read (`response.messages`, `response.message`). */
    readonly response: ApiErrorBody;

    constructor(errorMessage: string, options: ApiErrorOptions) {
        super(errorMessage, options.cause === undefined ? undefined : { cause: options.cause });
        this.name = 'ApiError';
        this.status = options.status;
        this.messages = options.messages ?? [];
        this.bodyText = options.bodyText ?? null;
        this.response = {
            messages: [...this.messages],
            ...(options.message === undefined ? {} : { message: options.message }),
        };
    }

    /** Message number of the first APIML message, when the server returned one. */
    get messageNumber(): string | undefined {
        return this.messages[0]?.messageNumber;
    }

    /** Message type of the first APIML message, when the server returned one. */
    get messageType(): ApiMessageType | undefined {
        return this.messages[0]?.messageType;
    }

    /** Message content of the first APIML message, as existing renderers read it. */
    get messageContent(): string | undefined {
        return this.messages[0]?.messageContent;
    }
}

export function isApiError(value: unknown): value is ApiError {
    return value instanceof ApiError;
}

/**
 * Turn an error response body into the message list and fallback message.
 * JSON bodies are read per the APIML contract; anything else (HTML error pages,
 * plain text) keeps the trimmed text as the fallback message.
 */
export function parseApiErrorBody(bodyText: string, contentType: string | null): ApiErrorBody {
    const trimmed = bodyText.trim();
    const looksLikeJson =
        (contentType ?? '').toLowerCase().includes('json') || trimmed.startsWith('{') || trimmed.startsWith('[');

    if (looksLikeJson && trimmed !== '') {
        try {
            const parsed: unknown = JSON.parse(trimmed);
            if (isRecord(parsed)) {
                const messages = Array.isArray(parsed.messages) ? parsed.messages.filter(isApiMessage) : [];
                const fallback = nonBlank(typeof parsed.message === 'string' ? parsed.message : undefined);
                if (messages.length > 0 || fallback !== undefined) {
                    return {
                        messages,
                        ...(fallback === undefined ? {} : { message: fallback }),
                    };
                }
                if (typeof parsed.message === 'string') {
                    // A blank `message` field is absent, not a reason to echo the raw JSON as the message.
                    return { messages };
                }
            }
        } catch {
            // fall through to the plain-text mapping below
        }
    }

    return { messages: [], ...(trimmed === '' ? {} : { message: trimmed }) };
}

/**
 * Build the ApiError for a non-2xx response. The message string names the status and
 * the first APIML message number/content so logs stay useful without the body.
 */
export function createApiError(
    status: number,
    statusText: string,
    bodyText: string,
    contentType: string | null
): ApiError {
    const parsed = parseApiErrorBody(bodyText, contentType);
    const first = parsed.messages[0];
    const summary = first
        ? `${first.messageNumber}: ${first.messageContent}`
        : (parsed.message ?? nonBlank(statusText) ?? `Request failed with status ${status}`);
    return new ApiError(`${status} ${summary}`.trim(), {
        status,
        messages: parsed.messages,
        ...(parsed.message === undefined ? {} : { message: parsed.message }),
        bodyText,
    });
}

/** Network failure (no HTTP response at all). Status 0 mirrors XMLHttpRequest error shape. */
export function createNetworkError(cause: unknown): ApiError {
    return new ApiError('Network request failed', { status: 0, cause });
}
