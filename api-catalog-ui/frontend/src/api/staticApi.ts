/*
 * This program and the accompanying materials are made available under the terms of the
 * Eclipse Public License v2.0 which accompanies this distribution, and is available at
 * https://www.eclipse.org/legal/epl-v20.html
 *
 * SPDX-License-Identifier: EPL-2.0
 *
 * Copyright Contributors to the Zowe Project.
 */

import { isApiError } from './errors';
import type { ApiMessage } from './errors';
import { apiClient } from './http';
import type { ApiClient } from './http';

/**
 * Static API refresh contract (brief §4 "Refresh mutation"): `POST /static-api/refresh` answers
 * the service's own `StaticRegistrationResult` - `errors`, `instances`, `additionalServiceMetadata`
 * and `registeredServices` - or an APIML error body with `messages`. The refresh is only confirmed
 * when the answer is JSON, carries no errors and is not empty; anything else is reported as it
 * came, including non-JSON failures of the gateway or the proxy in front of it.
 */
export interface RefreshMessage {
    messageNumber?: string;
    messageContent: string;
    messageType?: string;
    messageKey?: string;
    messageInstanceId?: string;
    messageComponent?: string;
    messageSource?: string;
}

export type RefreshResult =
    | {
          kind: 'success';
          status: number;
          registeredServices: string[];
          messages: RefreshMessage[];
          warnings: RefreshMessage[];
      }
    | {
          kind: 'reported-errors';
          status: number;
          registeredServices: string[];
          errors: RefreshMessage[];
          warnings: RefreshMessage[];
      }
    | { kind: 'permission'; status: number; errors: RefreshMessage[] }
    | { kind: 'unauthenticated'; status: number; errors: RefreshMessage[] }
    | { kind: 'failed'; status: number; errors: RefreshMessage[]; summary: string }
    | { kind: 'unreachable'; summary: string };

export interface ParsedRefreshBody {
    errors: RefreshMessage[];
    messages: RefreshMessage[];
    warnings: RefreshMessage[];
    registeredServices: string[];
}

function isRecord(value: unknown): value is Record<string, unknown> {
    return typeof value === 'object' && value !== null && !Array.isArray(value);
}

function text(value: unknown): string | undefined {
    return typeof value === 'string' && value.trim() !== '' ? value : undefined;
}

function list(value: unknown): unknown[] {
    return Array.isArray(value) ? value : [];
}

function typeName(value: unknown): string | undefined {
    if (typeof value === 'string') {
        return value;
    }
    if (isRecord(value) && typeof value.levelStr === 'string') {
        return value.levelStr;
    }
    return undefined;
}

/** Letter suffix of an APIML message number, taken from the message type. */
function typeLetter(type: string | undefined): string {
    if (type === 'ERROR') {
        return 'E';
    }
    if (type === 'WARNING') {
        return 'W';
    }
    if (type === 'INFO') {
        return 'I';
    }
    return '';
}

/**
 * Read one message from either wire shape the server produces: an APIML `ApiMessage`
 * (`messages` in error bodies) or a serialized `Message` (`errors` of the registration result:
 * `convertedText` plus `messageTemplate`). Returns null for entries that carry no text at all.
 */
export function normaliseRefreshMessage(raw: unknown): RefreshMessage | null {
    if (typeof raw === 'string') {
        return raw.trim() === '' ? null : { messageContent: raw };
    }
    if (!isRecord(raw)) {
        return null;
    }
    const template = isRecord(raw.messageTemplate) ? raw.messageTemplate : undefined;
    const messageType = typeName(raw.messageType) ?? typeName(template?.type);
    const templateNumber = text(template?.number);
    const messageNumber =
        text(raw.messageNumber) ??
        (templateNumber === undefined ? undefined : `${templateNumber}${typeLetter(messageType)}`);
    const messageContent =
        text(raw.convertedText) ?? text(template?.text) ?? text(raw.messageContent) ?? text(raw.text) ?? undefined;
    if (messageNumber === undefined && messageContent === undefined) {
        return null;
    }
    return {
        ...(messageNumber === undefined ? {} : { messageNumber }),
        messageContent: messageContent ?? '',
        ...(messageType === undefined ? {} : { messageType }),
        ...((text(template?.key) ?? text(raw.messageKey))
            ? { messageKey: text(template?.key) ?? text(raw.messageKey) }
            : {}),
        ...(text(raw.messageInstanceId) ? { messageInstanceId: text(raw.messageInstanceId) } : {}),
        ...(text(raw.messageComponent) ? { messageComponent: text(raw.messageComponent) } : {}),
        ...(text(raw.messageSource) ? { messageSource: text(raw.messageSource) } : {}),
    };
}

function normaliseMessages(raw: unknown): RefreshMessage[] {
    return list(raw)
        .map(normaliseRefreshMessage)
        .filter((message): message is RefreshMessage => message !== null);
}

function apiMessageToRefresh(message: ApiMessage): RefreshMessage {
    return {
        messageNumber: message.messageNumber,
        messageContent: message.messageContent,
        ...(message.messageType === undefined
            ? {}
            : {
                  messageType:
                      typeof message.messageType === 'string' ? message.messageType : message.messageType.levelStr,
              }),
        ...(message.messageKey === undefined ? {} : { messageKey: message.messageKey }),
        ...(message.messageInstanceId === undefined ? {} : { messageInstanceId: message.messageInstanceId }),
        ...(message.messageComponent === undefined ? {} : { messageComponent: message.messageComponent }),
        ...(message.messageSource === undefined ? {} : { messageSource: message.messageSource }),
    };
}

/** Parse the response body of `POST /static-api/refresh` without trusting any single shape. */
export function parseRefreshBody(body: unknown): ParsedRefreshBody {
    if (!isRecord(body)) {
        return { errors: [], messages: [], warnings: [], registeredServices: [] };
    }
    const registeredServices = list(body.registeredServices).filter(
        (entry): entry is string => typeof entry === 'string' && entry.trim() !== ''
    );
    return {
        errors: normaliseMessages(body.errors),
        messages: normaliseMessages(body.messages),
        warnings: normaliseMessages(body.warnings),
        registeredServices,
    };
}

function parseErrorBodyText(bodyText: string | null): ParsedRefreshBody {
    if (bodyText === null || bodyText.trim() === '') {
        return { errors: [], messages: [], warnings: [], registeredServices: [] };
    }
    try {
        return parseRefreshBody(JSON.parse(bodyText));
    } catch {
        return { errors: [], messages: [], warnings: [], registeredServices: [] };
    }
}

/**
 * Run the refresh once. No automatic retry and no replay: every failure is returned as a result
 * so the caller can show it and let the user decide to retry.
 */
export async function refreshStaticApis(
    client: ApiClient = apiClient,
    options: { signal?: AbortSignal } = {}
): Promise<RefreshResult> {
    try {
        const result = await client.postEmpty<unknown>('/static-api/refresh', {
            ...(options.signal === undefined ? {} : { signal: options.signal }),
        });
        const { status } = result;
        if (result.kind === 'no-content' || result.data === null || result.data === undefined) {
            return {
                kind: 'failed',
                status,
                errors: [],
                summary: `The server answered ${status} without a result, so the refresh is not confirmed.`,
            };
        }
        const parsed = parseRefreshBody(result.data);
        const reportedErrors = [
            ...parsed.errors,
            ...parsed.messages.filter((message) => message.messageType === 'ERROR'),
        ];
        const informative = parsed.messages.filter((message) => message.messageType !== 'ERROR');
        if (reportedErrors.length > 0) {
            return {
                kind: 'reported-errors',
                status,
                registeredServices: parsed.registeredServices,
                errors: reportedErrors,
                warnings: [...parsed.warnings, ...informative],
            };
        }
        return {
            kind: 'success',
            status,
            registeredServices: parsed.registeredServices,
            messages: informative,
            warnings: parsed.warnings,
        };
    } catch (error) {
        if (!isApiError(error)) {
            return { kind: 'unreachable', summary: 'The request could not be sent.' };
        }
        const { status } = error;
        if (status === 0) {
            return {
                kind: 'unreachable',
                summary: 'The request could not be sent. Check your network connection or VPN.',
            };
        }
        const parsed = parseErrorBodyText(error.bodyText);
        const messages = error.messages.map(apiMessageToRefresh);
        const errors = messages.length > 0 ? messages : parsed.errors;
        if (status === 401) {
            return { kind: 'unauthenticated', status, errors };
        }
        if (status === 403) {
            return { kind: 'permission', status, errors };
        }
        if (status >= 200 && status < 300) {
            return {
                kind: 'failed',
                status,
                errors,
                summary: `The server answered ${status} but the response was not a JSON result, so the refresh is not confirmed.`,
            };
        }
        const first = errors[0];
        let summary = error.message;
        if (first !== undefined) {
            summary =
                first.messageNumber === undefined
                    ? first.messageContent
                    : `${first.messageNumber}: ${first.messageContent}`;
        }
        return { kind: 'failed', status, errors, summary };
    }
}
