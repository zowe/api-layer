/*
 * This program and the accompanying materials are made available under the terms of the
 * Eclipse Public License v2.0 which accompanies this distribution, and is available at
 * https://www.eclipse.org/legal/epl-v20.html
 *
 * SPDX-License-Identifier: EPL-2.0
 *
 * Copyright Contributors to the Zowe Project.
 */

import { dump } from 'js-yaml';
import type { CategoryConfig, FieldConfig, FieldValue, OnboardingMethod } from './methods';

/**
 * YAML output of the onboarding wizard (brief §5 "Wizard acceptance" 1 and 4).
 *
 * Each method keeps the output format its configuration declares: `indentation` nests the fields
 * (`apiml/service/...`), `multiple` groups repeated sets into a list, `noKey` writes the single
 * field as a list value, and `inArr` puts the categories inside `services[0]` (Static Onboarding).
 * Fields whose declared dependency is not met in their set are left out, fixed defaults (`hide`)
 * are written, and an empty string is never written.
 */
export type SetValues = Record<string, FieldValue>;

export function isDependencySatisfied(field: FieldConfig, values: SetValues): boolean {
    if (field.dependencies === undefined) {
        return true;
    }
    return Object.keys(field.dependencies).every((key) => {
        const expected = field.dependencies?.[key];
        const actual = values[key];
        return actual !== undefined && String(actual) === expected;
    });
}

function shouldEmit(field: FieldConfig, values: SetValues): boolean {
    if (!isDependencySatisfied(field, values)) {
        return false;
    }
    const { value } = field;
    return value !== '';
}

function placedValues(category: CategoryConfig, values: SetValues): SetValues {
    const result: SetValues = {};
    Object.keys(category.template).forEach((key) => {
        const field = category.template[key];
        const value = values[key];
        if (value === undefined) {
            return;
        }
        if (!shouldEmit({ ...field, value }, values)) {
            return;
        }
        result[key] = value;
    });
    return result;
}

function contentForSingle(category: CategoryConfig, sets: SetValues[]): unknown {
    if (category.multiple) {
        if (category.noKey) {
            const fieldKey = Object.keys(category.template)[0];
            const values: unknown[] = [];
            sets.forEach((set) => {
                const placed = placedValues(category, set);
                if (fieldKey !== undefined && placed[fieldKey] !== undefined) {
                    values.push(placed[fieldKey]);
                }
            });
            return values;
        }
        return sets.map((set) => placedValues(category, set));
    }
    return placedValues(category, sets[0] ?? {});
}

function isRecord(value: unknown): value is Record<string, unknown> {
    return typeof value === 'object' && value !== null && !Array.isArray(value);
}

/**
 * Merge a category's content into its parent (the behaviour the previous wizard's `insert`
 * helper had: existing parents are merged recursively and the first value wins on a leaf clash).
 */
function insertInto(parent: Record<string, unknown>, content: unknown): void {
    if (!isRecord(content)) {
        return;
    }
    Object.keys(content).forEach((key) => {
        const incoming = content[key];
        if (parent[key] === undefined) {
            parent[key] = incoming;
            return;
        }
        if (isRecord(parent[key]) && isRecord(incoming)) {
            insertInto(parent[key] as Record<string, unknown>, incoming);
        }
    });
}

function nest(path: string, content: unknown): unknown {
    const parts = path.split('/').filter((part) => part.length > 0);
    let result = content;
    parts.reverse().forEach((part) => {
        result = { [part]: result };
    });
    return result;
}

/**
 * Build the configuration object the wizard's YAML is generated from. For the Static Onboarding
 * method (`inArr`) the categories go into `services[0]`; every other method writes its categories
 * at the root (or under their declared indentation).
 */
export function buildYamlObject(method: OnboardingMethod, sets: Record<string, SetValues[]>): Record<string, unknown> {
    const servicesPart: Record<string, unknown> = {};
    const root: Record<string, unknown> = {};
    let hasInArr = false;

    method.categories.forEach((category) => {
        const categorySets = sets[category.text] ?? [{}];
        const content = contentForSingle(category, categorySets);
        const target = category.inArr ? servicesPart : root;
        if (category.inArr) {
            hasInArr = true;
        }
        if (category.indentation !== undefined) {
            insertInto(target, nest(category.indentation, content));
        } else {
            insertInto(target, content);
        }
    });

    if (hasInArr) {
        return { services: [servicesPart] };
    }
    return root;
}

/** Text form of the generated configuration (readable, copyable, sent unchanged on save). */
export function yamlTextFor(method: OnboardingMethod, sets: Record<string, SetValues[]>): string {
    return dump(buildYamlObject(method, sets), { noRefs: true, lineWidth: 120 });
}
