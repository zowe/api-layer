/*
 * This program and the accompanying materials are made available under the terms of the
 * Eclipse Public License v2.0 which accompanies this distribution, and is available at
 * https://www.eclipse.org/legal/epl-v20.html
 *
 * SPDX-License-Identifier: EPL-2.0
 *
 * Copyright Contributors to the Zowe Project.
 */

import { JSON_SCHEMA, load } from 'js-yaml';
import type { CategoryConfig, FieldValue, OnboardingMethod } from './methods';
import type { SetValues } from './yamlOutput';
import type { UnsupportedField } from './wizardState';

/**
 * Local YAML import for the onboarding wizard (brief §5 "Wizard acceptance" 3).
 *
 * The file is parsed in the browser with `js-yaml`'s `load` and `JSON_SCHEMA`: only data values
 * are produced (no constructors, no timestamps, no custom tags). Supported fields are mapped onto
 * the method's categories, keeping placeholders verbatim; anything the method cannot represent is
 * reported with its path instead of being silently dropped, and a structural mismatch names the
 * field it belongs to.
 */
export interface ImportSuccess {
    ok: true;
    /** Imported values per category (`category text` -> sets); only fields present in the file. */
    sets: Record<string, SetValues[]>;
    unsupported: UnsupportedField[];
}

export interface ImportFailure {
    ok: false;
    error: string;
}

export type ImportOutcome = ImportSuccess | ImportFailure;

function isRecord(value: unknown): value is Record<string, unknown> {
    return typeof value === 'object' && value !== null && !Array.isArray(value);
}

function hasOwn(record: Record<string, unknown>, key: string): boolean {
    return Object.prototype.hasOwnProperty.call(record, key);
}

/** Concrete path of a category (indentation and the `services[0]` wrapper included). */
function categoryPath(category: CategoryConfig): string {
    const prefix = category.inArr ? 'services[0]' : '';
    const segments = category.indentation === undefined ? [] : category.indentation.split('/').filter((s) => s !== '');
    return [prefix, ...segments].filter((part) => part !== '').join('.');
}

/** `[0]`-style array indexes collapse to `[*]` so a pattern matches every repeated entry. */
function normalizeArrayPath(path: string): string {
    return path.replace(/\[\d+\]/g, '[*]');
}

function supportedPatterns(method: OnboardingMethod): Set<string> {
    const patterns = new Set<string>();
    method.categories.forEach((category) => {
        const base = normalizeArrayPath(categoryPath(category));
        const fieldKeys = Object.keys(category.template);
        if (category.multiple) {
            if (category.noKey) {
                patterns.add(`${base}[*]`);
            } else {
                fieldKeys.forEach((key) => patterns.add(`${base}[*].${key}`));
            }
        } else {
            fieldKeys.forEach((key) => patterns.add(base === '' ? key : `${base}.${key}`));
        }
    });
    return patterns;
}

interface Leaf {
    path: string;
    value: unknown;
}

function flattenLeaves(node: unknown, path: string, out: Leaf[]): void {
    if (Array.isArray(node)) {
        node.forEach((entry, index) => flattenLeaves(entry, `${path}[${index}]`, out));
        return;
    }
    if (isRecord(node)) {
        Object.keys(node).forEach((key) => flattenLeaves(node[key], path === '' ? key : `${path}.${key}`, out));
        return;
    }
    out.push({ path, value: node });
}

function parseDocument(text: string): { ok: true; root: Record<string, unknown> } | ImportFailure {
    if (text.trim() === '') {
        return { ok: false, error: 'The file is empty. Choose a YAML configuration file.' };
    }
    let parsed: unknown;
    try {
        parsed = load(text, { schema: JSON_SCHEMA });
    } catch (error) {
        const message = error instanceof Error ? error.message : String(error);
        return { ok: false, error: `The YAML file is not valid: ${message}` };
    }
    if (!isRecord(parsed)) {
        return { ok: false, error: 'The YAML file must contain a mapping of settings.' };
    }
    return { ok: true, root: parsed };
}

/**
 * Import a YAML configuration for one onboarding method.
 *
 * A malformed file (parse failure, non-mapping root, empty file) fails as a whole and leaves the
 * current inputs untouched. A wrong shape inside a supported branch (for example a single value
 * where a list belongs) and every field outside the method's configuration are reported in
 * `unsupported` with the path of the field; supported values are still imported.
 */
export function importYaml(text: string, method: OnboardingMethod): ImportOutcome {
    const parsed = parseDocument(text);
    if (!parsed.ok) {
        return parsed;
    }
    const { root } = parsed;
    const unsupported = new Map<string, string>();
    const addUnsupported = (path: string, message: string): void => {
        if (!unsupported.has(path)) {
            unsupported.set(path, message);
        }
    };

    if (hasOwn(root, 'services') && Array.isArray(root.services)) {
        root.services.forEach((_entry, index) => {
            if (index > 0) {
                addUnsupported(`services[${index}]`, 'Only the first service definition is handled by the wizard.');
            }
        });
    }

    const sets: Record<string, SetValues[]> = {};

    const record = (category: CategoryConfig, setIndex: number, key: string, value: FieldValue): void => {
        const list = sets[category.text] ?? [];
        while (list.length <= setIndex) {
            list.push({});
        }
        list[setIndex] = { ...list[setIndex], [key]: value };
        sets[category.text] = list;
    };

    const coerce = (category: CategoryConfig, setIndex: number, key: string, path: string, raw: unknown): void => {
        const field = category.template[key];
        if (field === undefined || raw === null || raw === undefined) {
            return;
        }
        if (typeof field.value === 'boolean') {
            if (typeof raw === 'boolean') {
                record(category, setIndex, key, raw);
            } else {
                addUnsupported(path, 'Expected true or false.');
            }
            return;
        }
        if (typeof raw === 'string' || typeof raw === 'number') {
            record(category, setIndex, key, raw);
        } else {
            addUnsupported(path, 'Expected a single value.');
        }
    };

    method.categories.forEach((category) => {
        const basePath = categoryPath(category);
        let value: unknown = root;
        let prefix = '';
        if (category.inArr) {
            const { services } = root;
            if (services === undefined) {
                return;
            }
            if (!Array.isArray(services)) {
                addUnsupported('services', 'Expected a list of service definitions.');
                return;
            }
            if (services.length === 0) {
                return;
            }
            [value] = services;
            prefix = 'services[0]';
            if (!isRecord(value)) {
                addUnsupported(prefix, 'Expected a mapping of service settings.');
                return;
            }
        }
        if (category.indentation !== undefined) {
            const segments = category.indentation.split('/').filter((segment) => segment !== '');
            for (let index = 0; index < segments.length; index += 1) {
                const segment = segments[index];
                if (!isRecord(value) || !hasOwn(value, segment)) {
                    return;
                }
                value = value[segment];
                prefix = prefix === '' ? segment : `${prefix}.${segment}`;
            }
        }
        if (value === undefined) {
            return;
        }
        const at = prefix === '' ? categoryPath(category) : prefix;
        if (category.multiple) {
            if (!Array.isArray(value)) {
                addUnsupported(basePath === '' ? category.text : basePath, 'Expected a list for this repeated group.');
                return;
            }
            if (category.noKey) {
                const fieldKey = Object.keys(category.template)[0];
                if (fieldKey === undefined) {
                    return;
                }
                value.forEach((entry, setIndex) => {
                    coerce(category, setIndex, fieldKey, `${basePath}[${setIndex}]`, entry);
                });
                return;
            }
            value.forEach((entry, setIndex) => {
                const entryPath = `${basePath}[${setIndex}]`;
                if (!isRecord(entry)) {
                    addUnsupported(entryPath, 'Expected a mapping of fields.');
                    return;
                }
                Object.keys(category.template).forEach((key) => {
                    if (hasOwn(entry, key)) {
                        coerce(category, setIndex, key, `${entryPath}.${key}`, entry[key]);
                    }
                });
            });
            return;
        }
        if (!isRecord(value)) {
            addUnsupported(at === '' ? category.text : at, 'Expected a mapping of fields.');
            return;
        }
        Object.keys(category.template).forEach((key) => {
            if (hasOwn(value, key)) {
                coerce(category, 0, key, at === '' ? key : `${at}.${key}`, value[key]);
            }
        });
    });

    // Report every value in the file the method's configuration cannot carry.
    const patterns = supportedPatterns(method);
    const leaves: Leaf[] = [];
    flattenLeaves(root, '', leaves);
    leaves.forEach((leaf) => {
        if (normalizeArrayPath(leaf.path) === 'services' && Array.isArray(leaf.value)) {
            return;
        }
        if (!patterns.has(normalizeArrayPath(leaf.path))) {
            addUnsupported(
                leaf.path,
                'Not supported by this onboarding method; it is not part of the generated definition.'
            );
        }
    });

    return {
        ok: true,
        sets,
        unsupported: [...unsupported.entries()].map(([path, message]) => ({ path, message })),
    };
}
